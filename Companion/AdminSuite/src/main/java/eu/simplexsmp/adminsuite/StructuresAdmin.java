package eu.simplexsmp.adminsuite;

import com.sun.net.httpserver.HttpExchange;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

import static eu.simplexsmp.adminsuite.SimplexAdminSuite.appMap;

final class StructuresAdmin implements Listener {
    static final String FEATURE = "build-structures-v1", VIEW = "data.structures", UPLOAD = "structures.upload",
        PLACE = "structures.place", UNDO = "structures.undo", PROTECT = "structures.protect";
    private static final String GAME = "simplexadminsuite.structures";
    private static final int MAX_PLACEMENTS = 128;
    private static final int MAX_HISTORY_BLOCKS = 1_048_576;
    private static final int MAX_JOURNAL_BYTES = 64 * 1024 * 1024;
    private static final int BLOCKS_PER_TICK = 256;
    private static final long EDIT_NANOS_PER_TICK = 3_000_000L;
    private static final long PREVIEW_MILLIS = 120_000L;
    private final SimplexAdminSuite plugin;
    private final Map<UUID, Preview> previews = new HashMap<>();
    private final Map<UUID, Selection> selections = new HashMap<>();
    private final Map<String, Placement> placements = new LinkedHashMap<>();
    private final Map<Point, Integer> protectedBlocks = new HashMap<>();

    private final ExecutorService journalWriter = Executors.newSingleThreadExecutor(action -> {
        Thread thread = new Thread(action, "Simplex-Strukturjournal");
        thread.setDaemon(true);
        return thread;
    });
    private Edit edit;
    private Map<String, Object> lastEdit = Map.of();

    private record ChunkPosition(int x, int z) {
        static ChunkPosition at(Point p) { return new ChunkPosition(p.x() >> 4, p.z() >> 4); }
    }

    private record Point(UUID world, int x, int y, int z) {
        static Point at(Block block) { return new Point(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ()); }
        Block block(World w) { return w.getBlockAt(x, y, z); }
        boolean loaded(World w) { return w.isChunkLoaded(x >> 4, z >> 4); }
        Point add(StructureFiles.Cell c) { return new Point(world, x + c.x(), y + c.y(), z + c.z()); }
    }
    private record Selection(Point first, Point second) { }
    private record Change(Point point, String before, String after) { }
    private record Preview(Player player, String name, Point origin, List<StructureFiles.Cell> blocks, boolean shield,
                           long expires, String actor, BooleanSupplier valid, List<Point> fake) { }
    private record Placement(String id, String name, String actor, String worldName, long time, boolean shield,
                             boolean completed, List<Change> changes) { }

    StructuresAdmin(SimplexAdminSuite plugin) { this.plugin = plugin; }

    private Path root() { return plugin.getDataFolder().toPath().resolve("structures"); }
    private Path files() { return root().resolve("files"); }
    private Path history() { return root().resolve("placements"); }
    private Path journal(String id) { return history().resolve(id + ".json"); }

    void start() {
        try {
            Files.createDirectories(files());
            Files.createDirectories(history());
            try (var paths = Files.list(history())) {
                for (Path path : paths.filter(p -> p.getFileName().toString().matches("[a-f0-9-]{36}\\.json")).sorted().limit(MAX_PLACEMENTS * 2L).toList()) {
                    try {
                        Placement p = readPlacement(path);
                        placements.put(p.id(), p);
                        if (p.shield()) addProtection(p, 1);
                    } catch (Exception invalid) { plugin.getLogger().warning("Strukturjournal konnte nicht geladen werden: " + path.getFileName()); }
                }
            }
        } catch (IOException failure) { plugin.getLogger().warning("Strukturordner nicht verfügbar: " + failure.getMessage()); }
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tickEdit, 1L, 1L);
    }

    void stop() {
        List.copyOf(previews.keySet()).forEach(this::cancel);
        selections.clear();
        if (edit != null) {
            edit.releaseChunks();
            edit = null;
        }
        journalWriter.shutdown();
    }

    private static String filename(String raw) {
        if (!raw.matches("[A-Za-z0-9][A-Za-z0-9_. -]{0,95}") || raw.contains("..") || !StructureFiles.EXTENSIONS.contains(StructureFiles.extension(raw))) {
            throw new IllegalArgumentException("Dateiname oder Strukturformat ungültig.");
        }
        return raw;
    }

    private Path existing(String raw) throws IOException {
        Path path = files().resolve(filename(raw));
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > StructureFiles.MAX_BYTES) {
            throw new IOException("Keine gültige Strukturdatei gefunden.");
        }
        return path;
    }

    private List<StructureFiles.Cell> read(String name) throws Exception {
        Path path = existing(name);
        if (StructureFiles.extension(name).equals("schematic")) return worldEdit(path);
        return StructureFiles.read(name, readBytes(path));
    }

    private static byte[] readBytes(Path path) throws IOException {
        try (var in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) { return in.readNBytes(StructureFiles.MAX_BYTES + 1); }
    }

    private Plugin worldEditPlugin() {
        for (String name : List.of("WorldEdit", "FastAsyncWorldEdit")) {
            Plugin provider = Bukkit.getPluginManager().getPlugin(name);
            if (provider != null && provider.isEnabled()) return provider;
        }
        return null;
    }

    /** Legacy numeric Java formats use the installed WorldEdit/FAWE mapping tables. */
    private List<StructureFiles.Cell> worldEdit(Path path) throws Exception {
        Plugin provider = worldEditPlugin();
        if (provider == null) throw new IllegalArgumentException("Alte .schematic-Dateien benötigen WorldEdit oder FAWE.");
        byte[] bytes = readBytes(path);
        if (bytes.length > StructureFiles.MAX_BYTES) throw new IOException("Schematic-Datei zu groß.");
        var root = NbtTree.read(bytes).compound();
        int w = legacyDimension(root, "Width"), h = legacyDimension(root, "Height"), d = legacyDimension(root, "Length");
        StructureFiles.volume(w, h, d);
        ClassLoader loader = provider.getClass().getClassLoader();
        Class<?> formats = Class.forName("com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats", false, loader);
        Class<?> formatType = Class.forName("com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat", false, loader);
        Class<?> readerType = Class.forName("com.sk89q.worldedit.extent.clipboard.io.ClipboardReader", false, loader);
        Class<?> clipboardType = Class.forName("com.sk89q.worldedit.extent.clipboard.Clipboard", false, loader);
        Class<?> vector = Class.forName("com.sk89q.worldedit.math.BlockVector3", false, loader);
        Class<?> stateType = Class.forName("com.sk89q.worldedit.world.block.BlockState", false, loader);
        Object format = formats.getMethod("findByFile", java.io.File.class).invoke(null, path.toFile());
        if (format == null) throw new IOException("WorldEdit erkennt das Schematic-Format nicht.");
        List<StructureFiles.Cell> cells = new ArrayList<>();
        try (var in = new java.io.ByteArrayInputStream(bytes);
             var reader = (AutoCloseable) formatType.getMethod("getReader", java.io.InputStream.class).invoke(format, in)) {
            Object clipboard = readerType.getMethod("read").invoke(reader);
            Object first = clipboardType.getMethod("getMinimumPoint").invoke(clipboard);
            Object last = clipboardType.getMethod("getMaximumPoint").invoke(clipboard);
            Method vx = vector.getMethod("x"), vy = vector.getMethod("y"), vz = vector.getMethod("z");
            int x = (int) vx.invoke(first), y = (int) vy.invoke(first), z = (int) vz.invoke(first);
            if ((int) vx.invoke(last) - x + 1 != w || (int) vy.invoke(last) - y + 1 != h || (int) vz.invoke(last) - z + 1 != d) {
                throw new IOException("WorldEdit meldet abweichende Strukturabmessungen.");
            }
            Method point = vector.getMethod("at", int.class, int.class, int.class);
            Method block = clipboardType.getMethod("getBlock", vector), asString = stateType.getMethod("getAsString");
            for (int dy = 0; dy < h; dy++) for (int dz = 0; dz < d; dz++) for (int dx = 0; dx < w; dx++) {
                Object state = block.invoke(clipboard, point.invoke(null, x + dx, y + dy, z + dz));
                String value = (String) asString.invoke(state);
                if (!StructureFiles.air(value)) cells.add(new StructureFiles.Cell(dx, dy, dz, value));
                if (cells.size() > StructureFiles.MAX_BLOCKS) throw new IOException("Zu viele nicht-leere Blöcke.");
            }
        }
        return StructureFiles.validate(cells);
    }

    private static int legacyDimension(Map<String, NbtTree.Tag> data, String name) throws IOException {
        var tag = data.get(name);
        return StructureFiles.positive(tag == null ? 0 : tag.number());
    }

    private List<String> fileNames() throws IOException {
        if (!Files.isDirectory(files())) return List.of();
        try (var stream = Files.list(files())) {
            return stream.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).map(p -> p.getFileName().toString())
                .filter(name -> StructureFiles.EXTENSIONS.contains(StructureFiles.extension(name))).sorted(String.CASE_INSENSITIVE_ORDER).limit(1000).toList();
        }
    }

    private static Point atPlayer(Player p) {
        Location l = p.getLocation();
        return new Point(p.getWorld().getUID(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    private static Point lookingAt(Player p) {
        Block block = p.getTargetBlockExact(80);
        return block == null ? atPlayer(p) : Point.at(block);
    }

    private boolean gameAllowed(Player p, String right) {
        return plugin.adminSessionUsable(p) && (plugin.appApi == null || !plugin.appApi.remote(p))
            && (plugin.adminAccess.master(p) || plugin.has(p, GAME + "." + right));
    }

    boolean menuAllowed(Player p) { return gameAllowed(p, "view"); }

    private void preview(Player p, String name, Point origin, List<StructureFiles.Cell> blocks, boolean shield, String actor, BooleanSupplier allowed) throws IOException {
        if (!allowed.getAsBoolean() || !p.getWorld().getUID().equals(origin.world())) throw new IllegalArgumentException("Minecraft-Sitzung oder Berechtigung fehlt.");
        cancel(p.getUniqueId());
        World world = p.getWorld();
        List<Point> fake = new ArrayList<>();
        Set<String> states = new HashSet<>();
        Set<ChunkPosition> chunks = new HashSet<>();
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (var c : blocks) {
            int x = origin.x() + c.x(), y = origin.y() + c.y(), z = origin.z() + c.z();
            minX = Math.min(minX, x); minY = Math.min(minY, y); minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x); maxY = Math.max(maxY, y); maxZ = Math.max(maxZ, z);
            var chunk = new ChunkPosition(x >> 4, z >> 4);
            if (chunks.add(chunk) && !world.isChunkLoaded(chunk.x(), chunk.z())) {
                throw new IllegalArgumentException("Der Zielbereich enthält ungeladene Chunks.");
            }
            if (states.add(c.state())) Bukkit.createBlockData(c.state());
        }
        checkBounds(world, new Point(origin.world(), minX, minY, minZ));
        checkBounds(world, new Point(origin.world(), maxX, maxY, maxZ));
        if (!plugin.isBedrockClient(p) && blocks.size() <= 512) {
            try {
                for (var c : blocks) {
                    Point pos = origin.add(c);
                    if (pos.loaded(world) && pos.block(world).getState(false) instanceof TileState) continue;
                    p.sendBlockChange(new Location(world, pos.x(), pos.y(), pos.z()), Bukkit.createBlockData(c.state()));
                    fake.add(pos);
                }
            } catch (RuntimeException failure) {
                restorePreview(p, fake);
                throw failure;
            }
        }
        previews.put(p.getUniqueId(), new Preview(p, name, origin, blocks, shield, System.currentTimeMillis() + PREVIEW_MILLIS, actor, allowed, fake));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, .7f, 1.25f);
        p.sendMessage(plugin.prefix() + "Vorschau · " + name + " · " + blocks.size() + " Blöcke. /sas struktur bestätigen oder abbrechen · 2 Minuten.");
        showOutline(previews.get(p.getUniqueId()));
    }

    private static void checkPoint(World world, Point point) {
        if (!point.loaded(world)) throw new IllegalArgumentException("Der Zielbereich enthält ungeladene Chunks.");
        checkBounds(world, point);
    }

    private static void checkBounds(World world, Point point) {
        if (point.y() < world.getMinHeight() || point.y() >= world.getMaxHeight() ||
            !world.getWorldBorder().isInside(new Location(world, point.x(), point.y(), point.z()))) {
            throw new IllegalArgumentException("Ziel liegt außerhalb der Weltgrenze oder Bauhöhe.");
        }
    }

    private void showOutline(Preview preview) {
        int step = Math.max(1, preview.blocks().size() / 100);
        for (int i = 0; i < preview.blocks().size(); i += step) {
            Point point = preview.origin().add(preview.blocks().get(i));
            preview.player().spawnParticle(Particle.END_ROD, point.x() + .5, point.y() + 1.02, point.z() + .5, 1, 0, 0, 0, 0);
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (var preview : List.copyOf(previews.values())) {
            Player p = preview.player();
            if (preview.expires() < now || !p.isOnline() || !preview.origin().world().equals(p.getWorld().getUID()) || !preview.valid().getAsBoolean()) {
                cancel(p.getUniqueId());
            } else showOutline(preview);
        }
    }

    private void restorePreview(Player p, List<Point> fake) {
        if (!p.isOnline()) return;
        World world = p.getWorld();
        for (var point : fake) if (point.world().equals(world.getUID()) && point.loaded(world)) {
            Block block = point.block(world);
            p.sendBlockChange(block.getLocation(), block.getBlockData());
        }
    }

    private void cancel(UUID player) {
        Preview preview = previews.remove(player);
        if (preview != null) restorePreview(preview.player(), preview.fake());
    }

    @EventHandler public void quit(PlayerQuitEvent event) { previews.remove(event.getPlayer().getUniqueId()); selections.remove(event.getPlayer().getUniqueId()); }
    @EventHandler public void changedWorld(PlayerChangedWorldEvent event) { cancel(event.getPlayer().getUniqueId()); }

    private void confirm(Player who) {
        Preview preview = previews.get(who.getUniqueId());
        if (preview == null || preview.player() != who || preview.expires() < System.currentTimeMillis() || !preview.valid().getAsBoolean()) {
            cancel(who.getUniqueId());
            throw new IllegalArgumentException("Keine gültige Strukturvorschau vorhanden.");
        }
        requireIdle();
        int historyBlocks = placements.values().stream().mapToInt(p -> p.changes().size()).sum();
        if (placements.size() >= MAX_PLACEMENTS || historyBlocks + preview.blocks().size() > MAX_HISTORY_BLOCKS) {
            throw new IllegalArgumentException("Strukturverlauf ist voll. Mache eine Platzierung rückgängig oder entferne sie aus der Verwaltung.");
        }
        World world = who.getWorld();
        if (!world.getUID().equals(preview.origin().world())) throw new IllegalArgumentException("Vorschau gehört zu einer anderen Welt.");
        cancel(who.getUniqueId());
        String id = UUID.randomUUID().toString();
        var staged = new Placement(id, preview.name(), preview.actor(), world.getName(), System.currentTimeMillis(),
            preview.shield(), false, new ArrayList<>(preview.blocks().size()));
        edit = new Edit(staged, world, preview.blocks(), preview.origin(), who, preview.actor(),
            () -> who.isOnline() && who.getWorld().equals(world) && preview.valid().getAsBoolean());
        who.sendMessage(plugin.prefix() + "Platzierung gestartet · " + preview.blocks().size() + " Blöcke.");
    }

    private void undo(String actor, String id, Player player, BooleanSupplier valid) {
        requireIdle();
        Placement placement = placements.get(id);
        if (placement == null) throw new IllegalArgumentException("Platzierung nicht gefunden.");
        World world = Bukkit.getWorld(placement.changes().get(0).point().world());
        if (world == null) throw new IllegalArgumentException("Welt ist nicht geladen.");
        edit = new Edit(placement, world, null, null, player, actor, valid);
    }

    private void requireIdle() {
        if (edit != null) throw new IllegalArgumentException("Eine Struktur wird gerade bearbeitet. Warte, bis der Vorgang abgeschlossen ist.");
    }

    private enum Phase { CHECKING, SAVING, APPLYING, FINISHING, ROLLING_BACK, CLEANUP }

    private final class Edit {
        private Placement placement;
        private final World world;
        private final List<StructureFiles.Cell> source;
        private final Point origin;
        private final Player player;
        private final String actor;
        private final BooleanSupplier valid;
        private final Set<ChunkPosition> checkedChunks = new HashSet<>();
        private final Set<ChunkPosition> tickets = new HashSet<>();
        private final Map<String, BlockData> blockStates = new HashMap<>();
        private final BitSet changed = new BitSet();
        private Phase phase = Phase.CHECKING;
        private int index;
        private CompletableFuture<Void> io;
        private boolean rollbackConflict;
        private String error = "";

        Edit(Placement placement, World world, List<StructureFiles.Cell> source, Point origin, Player player, String actor, BooleanSupplier valid) {
            this.placement = placement;
            this.world = world;
            this.source = source;
            this.origin = origin;
            this.player = player;
            this.actor = actor;
            this.valid = valid;
        }

        boolean placing() { return source != null; }
        int total() { return placing() ? source.size() : placement.changes().size(); }
        String id() { return placement.id(); }

        Map<String, Object> status(String stage, String message) {
            return appMap("id", id(), "name", placement.name(), "operation", placing() ? "place" : "undo",
                "stage", stage, "processed", Math.max(0, Math.min(total(), index)), "total", total(), "message", message);
        }

        String caption() {
            return placement.name() + " · " + switch (phase) {
                case CHECKING -> "Ziel wird geprüft";
                case SAVING -> "Rückgängig-Daten werden gespeichert";
                case APPLYING -> placing() ? "Blöcke werden gesetzt" : "Blöcke werden wiederhergestellt";
                case FINISHING -> "Vorgang wird abgeschlossen";
                case ROLLING_BACK, CLEANUP -> "Vorgang wird zurückgesetzt";
            } + " · " + Math.max(0, Math.min(total(), index)) + " / " + total();
        }

        BlockData state(String key) { return blockStates.computeIfAbsent(key, Bukkit::createBlockData); }

        void pin(Point point) {
            checkBounds(world, point);
            var chunk = ChunkPosition.at(point);
            if (!checkedChunks.add(chunk)) return;
            if (!point.loaded(world)) throw new IllegalArgumentException("Der Zielbereich enthält ungeladene Chunks.");
            if (world.addPluginChunkTicket(chunk.x(), chunk.z(), plugin)) tickets.add(chunk);
        }

        void releaseChunks() {
            for (var chunk : tickets) world.removePluginChunkTicket(chunk.x(), chunk.z(), plugin);
            tickets.clear();
        }

        void check(int entry) {
            if (placing()) {
                var cell = source.get(entry);
                Point point = origin.add(cell);
                pin(point);
                Block block = point.block(world);
                if (isProtected(block) || block.getState(false) instanceof TileState) throw blockedTarget();
                placement.changes().add(new Change(point, block.getBlockData().getAsString(), state(cell.state()).getAsString()));
            } else {
                Change change = placement.changes().get(entry);
                pin(change.point());
                validateChange(change, change.point().block(world));
                state(change.before());
            }
        }

        String expected(Change change) { return placing() ? change.before() : change.after(); }
        String target(Change change) { return placing() ? change.after() : change.before(); }

        boolean validateChange(Change change, Block block) {
            String current = block.getBlockData().getAsString();
            if (placing() && isProtected(block)) throw blockedTarget();
            if (!placing() && current.equals(target(change))) return false;
            if (!current.equals(expected(change)) || block.getState(false) instanceof TileState) throw blockedTarget();
            return !current.equals(target(change));
        }

        void apply(int entry) {
            Change change = placement.changes().get(entry);
            checkBounds(world, change.point());
            Block block = change.point().block(world);
            if (!validateChange(change, block)) return;
            block.setBlockData(state(target(change)), false);
            changed.set(entry);
        }

        void rollback(int entry) {
            Change change = placement.changes().get(entry);
            Block block = change.point().block(world);
            String current = block.getBlockData().getAsString();
            if (current.equals(expected(change))) return;
            if (!current.equals(target(change)) || block.getState(false) instanceof TileState) {
                rollbackConflict = true;
                return;
            }
            block.setBlockData(state(expected(change)), false);
        }

        void write(Placement snapshot) {
            io = CompletableFuture.runAsync(() -> {
                try { save(snapshot); }
                catch (IOException failure) { throw new java.io.UncheckedIOException(failure); }
            }, journalWriter);
        }

        void deleteJournal() {
            String fileId = id();
            io = CompletableFuture.runAsync(() -> {
                try { Files.deleteIfExists(journal(fileId)); }
                catch (IOException failure) { throw new java.io.UncheckedIOException(failure); }
            }, journalWriter);
        }

        void progress() {
            if (io != null) {
                if (!io.isDone()) return;
                CompletableFuture<Void> finished = io;
                io = null;
                finished.join();
                if (phase == Phase.SAVING) {
                    placements.put(id(), placement);
                    phase = Phase.APPLYING;
                } else if (phase == Phase.FINISHING) {
                    success();
                    return;
                } else if (phase == Phase.CLEANUP) {
                    placements.remove(id());
                    finishEdit(false);
                    return;
                }
            }

            if (phase == Phase.CHECKING || phase == Phase.APPLYING) {
                if (!valid.getAsBoolean()) throw new IllegalArgumentException("Sitzung oder Berechtigung ist nicht mehr gültig.");
                long deadline = System.nanoTime() + EDIT_NANOS_PER_TICK;
                int end = Math.min(total(), index + BLOCKS_PER_TICK);
                do {
                    if (phase == Phase.CHECKING) check(index);
                    else apply(index);
                    index++;
                } while (index < end && System.nanoTime() < deadline);
                if (index != total()) return;
                if (phase == Phase.CHECKING) {
                    index = 0;
                    if (placing()) {
                        phase = Phase.SAVING;
                        write(placement);
                    } else phase = Phase.APPLYING;
                } else {
                    phase = Phase.FINISHING;
                    if (placing()) write(completed());
                    else deleteJournal();
                }
            } else if (phase == Phase.ROLLING_BACK) {
                long deadline = System.nanoTime() + EDIT_NANOS_PER_TICK;
                for (int count = 0; index >= 0 && count < BLOCKS_PER_TICK && System.nanoTime() < deadline; count++) {
                    try { rollback(index); }
                    catch (RuntimeException failure) { rollbackConflict = true; }
                    index = changed.previousSetBit(index - 1);
                }
                if (index < 0) cleanupAfterFailure();
            }
        }

        Placement completed() {
            return new Placement(id(), placement.name(), placement.actor(), placement.worldName(), placement.time(),
                placement.shield(), true, placement.changes());
        }

        void success() {
            if (placing()) {
                placement = completed();
                placements.put(id(), placement);
                if (placement.shield()) addProtection(placement, 1);
            } else {
                placements.remove(id());
                if (placement.shield()) addProtection(placement, -1);
            }
            finishEdit(true);
        }

        void fail(RuntimeException failure) {
            if (phase == Phase.CLEANUP) {
                error += " Das Journal konnte nicht entfernt werden.";
                finishEdit(false);
                return;
            }
            if (failure instanceof IllegalArgumentException) error = failure.getMessage();
            else {
                error = "Die Strukturaktion konnte nicht abgeschlossen werden.";
                plugin.getLogger().warning("Struktur " + id() + ": " + failure);
            }
            index = changed.length() - 1;
            phase = Phase.ROLLING_BACK;
        }

        void cleanupAfterFailure() {
            if (rollbackConflict) {
                if (placing() && placement.shield()) addProtection(placement, 1);
                error += " Konflikt beim Zurücksetzen. Das Journal bleibt verfügbar.";
                finishEdit(false);
            } else if (placing() && placements.containsKey(id())) {
                phase = Phase.CLEANUP;
                deleteJournal();
            } else finishEdit(false);
        }

        void finishEdit(boolean success) {
            releaseChunks();
            String message = success ? (placing() ? "Struktur platziert" : "Platzierung rückgängig gemacht") : error;
            lastEdit = status(success ? "done" : "failed", message);
            edit = null;
            plugin.suiteAudit(actor, message, placement.name() + " · " + id() + " · " + total() + " Blöcke");
            if (player != null && player.isOnline()) {
                if (success && placing()) player.playSound(player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, .9f, .8f);
                player.sendMessage(plugin.prefix() + message + " · " + id());
            }
        }
    }

    private static IllegalArgumentException blockedTarget() {
        return new IllegalArgumentException("Ziel enthält geänderte Blöcke, gespeicherte Blockdaten oder eine geschützte Struktur.");
    }

    private void tickEdit() {
        Edit current = edit;
        if (current == null) return;
        try { current.progress(); }
        catch (RuntimeException failure) {
            if (edit == current) current.fail(failure);
            else plugin.getLogger().warning("Strukturabschluss: " + failure);
        }
    }

    private void forget(String actor, Placement placement, String action) throws IOException {
        Files.deleteIfExists(journal(placement.id()));
        placements.remove(placement.id());
        if (placement.shield()) addProtection(placement, -1);
        plugin.suiteAudit(actor, action, placement.name() + " · " + placement.id());
    }

    private void protection(String actor, Placement placement, boolean enabled) throws IOException {
        requireIdle();
        if (placement.shield() == enabled) return;
        Placement next = new Placement(placement.id(), placement.name(), placement.actor(), placement.worldName(), placement.time(), enabled, placement.completed(), placement.changes());
        save(next);
        placements.put(next.id(), next);
        addProtection(next, enabled ? 1 : -1);
        plugin.suiteAudit(actor, "Strukturschutz geändert", placement.name() + " · " + enabled);
    }

    private void addProtection(Placement placement, int delta) {
        for (Change c : placement.changes()) {
            protectedBlocks.compute(c.point(), (point, count) -> {
                int next = (count == null ? 0 : count) + delta;
                return next > 0 ? next : null;
            });
        }
    }

    private boolean isProtected(Block block) { return !protectedBlocks.isEmpty() && protectedBlocks.containsKey(Point.at(block)); }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void breakBlock(BlockBreakEvent e) {
        if (isProtected(e.getBlock()) && !gameAllowed(e.getPlayer(), "bypass")) e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void placeBlock(BlockPlaceEvent e) {
        if (isProtected(e.getBlock()) && !gameAllowed(e.getPlayer(), "bypass")) e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void burn(BlockBurnEvent e) { if (isProtected(e.getBlock())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void entity(EntityChangeBlockEvent e) { if (isProtected(e.getBlock())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void fluid(BlockFromToEvent e) { if (isProtected(e.getToBlock())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void explode(EntityExplodeEvent e) { e.blockList().removeIf(this::isProtected); }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void explode(BlockExplodeEvent e) { e.blockList().removeIf(this::isProtected); }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void piston(BlockPistonExtendEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> isProtected(b) || isProtected(b.getRelative(e.getDirection())))) e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void piston(BlockPistonRetractEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> isProtected(b) || isProtected(b.getRelative(e.getDirection())))) e.setCancelled(true);
    }

    private static Map<String, Object> summary(Placement p) {
        var point = p.changes().get(0).point();
        return appMap("id", p.id(), "name", p.name(), "actor", p.actor(), "world", p.worldName(), "time", p.time(),
            "x", point.x(), "y", point.y(), "z", point.z(), "protected", p.shield(), "complete", p.completed(), "count", p.changes().size());
    }

    private void save(Placement placement) throws IOException {
        Map<String, Object> record = summary(placement);
        record.put("changes", placement.changes().stream().map(c -> List.of(c.point().x(), c.point().y(), c.point().z(), c.before(), c.after())).toList());
        record.put("worldId", placement.changes().get(0).point().world().toString());
        atomicWrite(journal(placement.id()), DiscordBotManager.Json.stringify(record).getBytes(StandardCharsets.UTF_8));
    }

    private Placement readPlacement(Path path) throws IOException {
        if (Files.size(path) > MAX_JOURNAL_BYTES || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Journal zu groß.");
        var data = AppApiManager.object(DiscordBotManager.Json.parse(Files.readString(path)));
        String id = text(data, "id");
        if (!path.equals(journal(id)) || !id.matches("[a-f0-9-]{36}")) throw new IOException("Journal-ID ungültig.");
        UUID world = UUID.fromString(text(data, "worldId"));
        List<Change> changes = new ArrayList<>();
        if (!(data.get("changes") instanceof List<?> rows) || rows.isEmpty() || rows.size() > StructureFiles.MAX_BLOCKS) throw new IOException("Journal ist unvollständig.");
        for (Object raw : rows) {
            if (!(raw instanceof List<?> row) || row.size() != 5) throw new IOException("Ungültiger Journal-Eintrag.");
            Point p = new Point(world, ((Number) row.get(0)).intValue(), ((Number) row.get(1)).intValue(), ((Number) row.get(2)).intValue());
            changes.add(new Change(p, (String) row.get(3), (String) row.get(4)));
        }
        return new Placement(id, text(data, "name"), text(data, "actor"), text(data, "world"), AdminActivityLog.number(data.get("time")),
            Boolean.TRUE.equals(data.get("protected")), Boolean.TRUE.equals(data.get("complete")), List.copyOf(changes));
    }

    private static void atomicWrite(Path target, byte[] bytes) throws IOException {
        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), ".staged-", ".tmp");
        try {
            Files.write(temporary, bytes, StandardOpenOption.TRUNCATE_EXISTING);
            try (var channel = java.nio.channels.FileChannel.open(temporary, StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temporary); }
    }

    String discord() throws IOException {
        var out = new StringBuilder(fileNames().size() + " Strukturdateien · " + placements.size() + " Platzierungen");
        for (Placement entry : placements.values().stream().sorted(Comparator.comparingLong(Placement::time).reversed()).limit(10).toList()) {
            out.append('\n').append(ServerStatistics.label(entry.name())).append(" · ").append(ServerStatistics.label(entry.worldName()))
                .append(" · ").append(entry.changes().size()).append(" Blöcke").append(entry.shield() ? " · geschützt" : "");
        }
        return out.toString();
    }

    private static String text(Map<String, Object> data, String key) { return Objects.toString(data.get(key), "").trim(); }

    private boolean may(AppApiManager api, AppApiSecurity.Key key, String right) {
        return api.allows(key, VIEW) && AppApiSecurity.permitted(key, "manage") && api.allows(key, right);
    }

    private Player linkedPlayer(AppApiManager api, AppApiSecurity.Key key) {
        UUID uuid = key.id().startsWith("user:") ? api.security.users.minecraft(key.label()) : null;
        Player p = uuid == null ? null : Bukkit.getPlayer(uuid);
        if (p == null || !plugin.adminSessionUsable(p)) throw new IllegalArgumentException("Verknüpftes Minecraft-Konto muss auf diesem Server online sein.");
        return p;
    }

    boolean route(AppApiManager api, HttpExchange exchange, AppApiSecurity.Key key, String path, String method, long revision) throws Exception {
        if (!Set.of("/v1/structures", "/v1/structures/upload").contains(path)) return false;
        api.requirePermission(key, VIEW);
        var query = AppApiManager.query(exchange.getRequestURI());
        Object result;
        if (method.equals("GET") && path.equals("/v1/structures")) {
            List<String> names = fileNames();
            result = api.onMain(revision, () -> {
                UUID linked = key.id().startsWith("user:") ? api.security.users.minecraft(key.label()) : null;
                Player p = linked == null ? null : Bukkit.getPlayer(linked);
                return appMap("files", names, "placements", placements.values().stream().sorted(Comparator.comparingLong(Placement::time).reversed()).map(StructuresAdmin::summary).toList(),
                    "mayUpload", may(api, key, UPLOAD), "mayPlace", may(api, key, PLACE), "mayUndo", may(api, key, UNDO),
                    "mayProtect", may(api, key, PROTECT), "online", p != null && plugin.adminSessionUsable(p), "legacy", worldEditPlugin() != null,
                    "maxBlocks", StructureFiles.MAX_BLOCKS, "job", edit == null ? lastEdit : edit.status(edit.phase.name().toLowerCase(Locale.ROOT), edit.caption()));
            });
        } else if (method.equals("POST") && path.endsWith("/upload")) {
            if (!may(api, key, UPLOAD)) throw new AppApiManager.ApiError(403, "Struktur-Upload ist gesperrt.");
            String name = filename(query.getOrDefault("name", ""));
            byte[] content = exchange.getRequestBody().readNBytes(StructureFiles.MAX_BYTES + 1);
            if (content.length == 0 || content.length > StructureFiles.MAX_BYTES) throw new IOException("Datei muss zwischen 1 Byte und 8 MiB groß sein.");
            List<StructureFiles.Cell> cells = StructureFiles.extension(name).equals("schematic") ? null : StructureFiles.read(name, content);
            String actor = api.actorName(key);
            result = api.onMain(revision, () -> {
                if (!may(api, key, UPLOAD)) throw new AppApiManager.ApiError(403, "Struktur-Upload ist gesperrt.");
                if (cells == null && worldEditPlugin() == null) throw new IllegalArgumentException("Alte .schematic-Dateien benötigen WorldEdit oder FAWE.");
                store(name, content);
                if (cells == null) {
                    try { worldEdit(existing(name)); }
                    catch (Exception invalid) { Files.deleteIfExists(files().resolve(name)); throw invalid; }
                }
                plugin.suiteAudit(actor, "Struktur hochgeladen", name);
                return appMap("ok", true, "title", "Struktur hochgeladen", "name", name);
            });
        } else if (method.equals("POST") && path.equals("/v1/structures")) {
            var input = AppApiManager.body(exchange, 8192);
            String op = text(input, "operation");
            String name = text(input, "name");
            if (op.equals("preview") && !may(api, key, PLACE)) throw new AppApiManager.ApiError(403, "Vorschau ist gesperrt.");
            List<StructureFiles.Cell> parsed = op.equals("preview") && !StructureFiles.extension(name).equals("schematic") ? read(name) : null;
            result = api.onMain(revision, () -> {
                String actor = api.actorName(key);
                switch (op) {
                    case "preview" -> {
                        if (!may(api, key, PLACE)) throw new AppApiManager.ApiError(403, "Vorschau ist gesperrt.");
                        Player p = linkedPlayer(api, key);
                        boolean shield = Boolean.TRUE.equals(input.get("protected"));
                        if (shield && !may(api, key, PROTECT)) throw new AppApiManager.ApiError(403, "Strukturschutz ist gesperrt.");
                        List<StructureFiles.Cell> cells = parsed == null ? read(name) : parsed;
                        preview(p, name, atPlayer(p), cells, shield, actor, () -> api.security.valid(key) && !api.security.locked(key) &&
                            api.delegation.usable(key) && plugin.adminSessionUsable(p) && may(api, key, PLACE) && (!shield || may(api, key, PROTECT)) &&
                            p.getUniqueId().equals(api.security.users.minecraft(key.label())));
                        return appMap("ok", true, "title", "Vorschau läuft", "description", "Bestätige die Vorschau innerhalb von zwei Minuten in Minecraft.");
                    }
                    case "undo", "forget", "protect" -> {
                        if (!Boolean.TRUE.equals(input.get("confirmed"))) throw new IllegalArgumentException("Bestätigung fehlt.");
                        String id = text(input, "id");
                        var placement = placements.get(id);
                        if (placement == null) throw new IllegalArgumentException("Platzierung nicht gefunden.");
                        if (op.equals("protect")) {
                            if (!may(api, key, PROTECT)) throw new AppApiManager.ApiError(403, "Strukturschutz ist gesperrt.");
                            protection(actor, placement, Boolean.TRUE.equals(input.get("protected")));
                        } else {
                            if (!may(api, key, UNDO)) throw new AppApiManager.ApiError(403, "Rückgängig ist gesperrt.");
                            requireIdle();
                            if (op.equals("undo")) {
                                undo(actor, id, null, () -> api.security.valid(key) && !api.security.locked(key) && api.delegation.usable(key) && may(api, key, UNDO));
                            } else forget(actor, placement, "Struktur aus Verwaltung entfernt");
                        }
                        return appMap("ok", true, "title", op.equals("undo") ? "Rückgängig gestartet" : "Gespeichert");
                    }
                    default -> throw new IllegalArgumentException("Unbekannte Strukturaktion.");
                }
            });
        } else throw new AppApiManager.ApiError(405, "Methode nicht erlaubt.");
        AppApiManager.send(exchange, 200, result);
        return true;
    }

    private void store(String name, byte[] bytes) throws IOException {
        Path target = files().resolve(filename(name));
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IllegalArgumentException("Datei existiert bereits.");
        if (fileNames().size() >= 1000) throw new IllegalArgumentException("Die Strukturbibliothek hat 1000 Dateien.");
        atomicWrite(target, bytes);
    }

    List<String> complete(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) return List.of();
        List<String> values = List.of();
        if (args.length == 1) {
            if (menuAllowed(p)) values = List.of("vorschau", "bestätigen", "abbrechen", "ecke1", "ecke2", "kopieren", "plattform", "rückgängig", "status");
            else if (previews.containsKey(p.getUniqueId())) values = List.of("bestätigen", "abbrechen");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("vorschau") && menuAllowed(p)) {
            try { values = fileNames(); } catch (IOException ignored) { }
        }
        if (args.length == 0) return values;
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        return values.stream().filter(v -> v.toLowerCase(Locale.ROOT).startsWith(typed)).limit(50).toList();
    }

    boolean command(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p) || !plugin.adminSessionUsable(p)) return true;
        String op = args.length == 0 ? "menü" : args[0].toLowerCase(Locale.ROOT);
        try {
            switch (op) {
                case "bestätigen", "confirm" -> confirm(p);
                case "abbrechen", "cancel" -> { cancel(p.getUniqueId()); p.sendMessage(plugin.prefix() + "Vorschau beendet."); }
                case "menü" -> open(p);
                case "status" -> {
                    requireGame(p, "view");
                    p.sendMessage(plugin.prefix() + (edit != null ? edit.caption() : lastEdit.getOrDefault("message", "Keine laufende Strukturaktion.")));
                }
                case "vorschau", "preview" -> {
                    requireGame(p, "place");
                    String name = filename(arg(args, 1));
                    boolean shield = args.length > 2 && args[2].equalsIgnoreCase("schutz");
                    if (shield) requireGame(p, "protect");
                    beginGame(p, name, shield);
                }
                case "ecke1", "ecke2" -> {
                    requireGame(p, "upload");
                    var old = selections.getOrDefault(p.getUniqueId(), new Selection(null, null));
                    Point here = lookingAt(p);
                    selections.put(p.getUniqueId(), op.equals("ecke1") ? new Selection(here, old.second()) : new Selection(old.first(), here));
                    p.sendMessage(plugin.prefix() + op + " gesetzt · " + here.x() + " / " + here.y() + " / " + here.z());
                }
                case "kopieren" -> {
                    requireGame(p, "upload");
                    String name = filename(arg(args, 1) + ".sasbuild");
                    var cells = copy(p);
                    store(name, StructureFiles.encode(cells));
                    plugin.suiteAudit(p.getName(), "Struktur kopiert", name + " · " + cells.size());
                    p.sendMessage(plugin.prefix() + name + " gespeichert · " + cells.size() + " Blöcke.");
                }
                case "plattform" -> {
                    requireGame(p, "place");
                    int width = Integer.parseInt(arg(args, 1)), length = Integer.parseInt(arg(args, 2));
                    var hand = p.getInventory().getItemInMainHand().getType();
                    String block = args.length > 3 ? args[3] : hand.isBlock() ? hand.getKey().toString() : "minecraft:stone";
                    platform(p, width, length, block);
                }
                case "rückgängig", "undo" -> {
                    requireGame(p, "undo");
                    Placement placement = placements.get(arg(args, 1));
                    if (placement == null) throw new IllegalArgumentException("Platzierung nicht gefunden.");
                    askUndo(p, placement);
                }
                default -> throw new IllegalArgumentException("/sas struktur [vorschau|bestätigen|abbrechen|ecke1|ecke2|kopieren|plattform|rückgängig]");
            }
        } catch (Exception failure) { plugin.menuError(p, Objects.toString(failure.getMessage(), "Strukturaktion fehlgeschlagen.")); }
        return true;
    }

    private void beginGame(Player p, String name, boolean shield) throws Exception {
        preview(p, name, atPlayer(p), read(name), shield, p.getName(), () -> gameAllowed(p, "place") && (!shield || gameAllowed(p, "protect")));
    }

    private void requireGame(Player p, String right) {
        if (!gameAllowed(p, right)) throw new IllegalArgumentException("Strukturrecht fehlt: " + right);
    }
    private static String arg(String[] args, int i) {
        if (args.length <= i || args[i].isBlank()) throw new IllegalArgumentException("Argument fehlt.");
        return args[i];
    }

    private List<StructureFiles.Cell> copy(Player p) throws IOException {
        Selection selected = selections.get(p.getUniqueId());
        if (selected == null || selected.first() == null || selected.second() == null ||
            !selected.first().world().equals(p.getWorld().getUID()) || !selected.second().world().equals(p.getWorld().getUID())) {
            throw new IllegalArgumentException("Setze beide Ecken in derselben Welt.");
        }
        Point a = selected.first(), b = selected.second();
        int x = Math.min(a.x(), b.x()), y = Math.min(a.y(), b.y()), z = Math.min(a.z(), b.z());
        int w = StructureFiles.positive(Math.abs(a.x() - b.x()) + 1);
        int h = StructureFiles.positive(Math.abs(a.y() - b.y()) + 1);
        int d = StructureFiles.positive(Math.abs(a.z() - b.z()) + 1);
        if (StructureFiles.volume(w,h,d) > 32768) throw new IllegalArgumentException("Kopierbereich maximal 32.768 Blöcke Volumen.");
        var world = p.getWorld();
        List<StructureFiles.Cell> result = new ArrayList<>();
        for (int dx = 0; dx < w; dx++) for (int dy = 0; dy < h; dy++) for (int dz = 0; dz < d; dz++) {
            Point point = new Point(world.getUID(), x + dx, y + dy, z + dz);
            checkPoint(world, point);
            Block block = point.block(world);
            if (!block.getType().isAir()) result.add(new StructureFiles.Cell(dx,dy,dz,block.getBlockData().getAsString()));
            if (result.size() > StructureFiles.MAX_BLOCKS) throw new IOException("Zu viele nicht-leere Blöcke.");
        }
        return StructureFiles.validate(result);
    }

    private void platform(Player p, int w, int d, String block) throws IOException {
        StructureFiles.positive(w); StructureFiles.positive(d);
        if ((long) w * d > StructureFiles.MAX_BLOCKS) throw new IllegalArgumentException("Plattform hat zu viele Blöcke.");
        var state = Bukkit.createBlockData(block).getAsString();
        var cells = new ArrayList<StructureFiles.Cell>();
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) cells.add(new StructureFiles.Cell(x, 0, z, state));
        Point pos = atPlayer(p);
        preview(p, "Plattform " + w + " × " + d, new Point(pos.world(), pos.x(), pos.y() - 1, pos.z()),
            StructureFiles.validate(cells), false, p.getName(), () -> gameAllowed(p, "place"));
    }

    void open(Player p) {
        if (!menuAllowed(p)) return;
        try {
            var menu = new ArrayList<AdminUpdateMenu.Button>();
            if (edit != null) menu.add(new AdminUpdateMenu.Button("Laufende Strukturaktion", edit.caption(), Material.CLOCK, () -> open(p)));
            if (previews.containsKey(p.getUniqueId())) {
                menu.add(new AdminUpdateMenu.Button("Vorschau bestätigen", "Blöcke jetzt platzieren", Material.LIME_DYE, () -> command(p,new String[]{"bestätigen"})));
                menu.add(new AdminUpdateMenu.Button("Vorschau abbrechen", "Vorschau entfernen", Material.BARRIER, () -> {cancel(p.getUniqueId()); open(p);}));
            }
            menu.add(new AdminUpdateMenu.Button("Dateien", "Verfügbare Strukturdateien", Material.BOOK, () -> library(p, "")));
            menu.add(new AdminUpdateMenu.Button("Platzierungen", "Standort, Schutz und Rückgängig", Material.COMPASS, () -> placed(p)));
            if (gameAllowed(p, "place")) menu.add(new AdminUpdateMenu.Button("Plattform", "Breite, Länge und Block aus der Hand oder per ID", Material.STONE,
                () -> plugin.adminUpdate.prompt(p, "Breite Länge [Block-ID]", "16 16", input -> {
                    String[] values = input.trim().split("\\s+");
                    var cmd = new ArrayList<String>();cmd.add("plattform");cmd.addAll(List.of(values));command(p, cmd.toArray(String[]::new));
                })));
            if (gameAllowed(p, "upload")) {
                menu.add(new AdminUpdateMenu.Button("Erste Ecke setzen", "Anvisierten Block markieren", Material.RED_WOOL, () -> command(p,new String[]{"ecke1"})));
                menu.add(new AdminUpdateMenu.Button("Zweite Ecke setzen", "Anvisierten Block markieren", Material.BLUE_WOOL, () -> command(p,new String[]{"ecke2"})));
                menu.add(new AdminUpdateMenu.Button("Auswahl kopieren", "Als Struktur in die Bibliothek speichern", Material.MAP,
                    () -> plugin.adminUpdate.prompt(p, "Name der Kopie", "", name -> command(p,new String[]{"kopieren",name}))));
            }
            menu.add(new AdminUpdateMenu.Button("Zurück", "Welt", Material.ARROW, () -> plugin.unifiedMenu.category(p,"Welt")));
            plugin.adminUpdate.show(p, "Bauwerkzeuge", menu, 0);
        } catch (Exception failure) { plugin.menuError(p, "Strukturen nicht verfügbar."); }
    }

    private void library(Player p, String search) {
        if (!menuAllowed(p)) return;
        try {
            var menu = new ArrayList<AdminUpdateMenu.Button>();
            menu.add(new AdminUpdateMenu.Button("Datei suchen", "Teil des Dateinamens", Material.COMPASS,
                () -> plugin.adminUpdate.prompt(p, "Dateiname", search, value -> library(p,value))));
            for (String name : fileNames()) if (name.toLowerCase(Locale.ROOT).contains(search.toLowerCase(Locale.ROOT))) {
                menu.add(new AdminUpdateMenu.Button(name, "Vorschau an deiner Position", Material.STRUCTURE_BLOCK, () -> {
                    if (!gameAllowed(p, "place")) { plugin.menuError(p, "Platzierungsrecht fehlt."); return; }
                    var choices = new ArrayList<AdminUpdateMenu.Button>();
                    choices.add(new AdminUpdateMenu.Button("Normale Vorschau", name, Material.LIME_DYE, () -> command(p,new String[]{"vorschau",name})));
                    if (gameAllowed(p,"protect")) choices.add(new AdminUpdateMenu.Button("Mit Strukturschutz", name, Material.SHIELD,
                        () -> command(p,new String[]{"vorschau",name,"schutz"})));
                    choices.add(new AdminUpdateMenu.Button("Zurück", "Dateien", Material.ARROW, () -> library(p,search)));
                    plugin.adminUpdate.show(p, name, choices,0);
                }));
            }
            menu.add(new AdminUpdateMenu.Button("Zurück", "Bauwerkzeuge", Material.ARROW, () -> open(p)));
            plugin.adminUpdate.show(p, "Strukturdateien", menu, 0);
        } catch (IOException failure) { plugin.menuError(p, "Strukturordner nicht verfügbar."); }
    }

    private void placed(Player p) {
        if (!menuAllowed(p)) return;
        var menu = new ArrayList<AdminUpdateMenu.Button>();
        for (Placement entry : placements.values()) {
            menu.add(new AdminUpdateMenu.Button(entry.name(), entry.worldName() + " · " + entry.changes().size() + " Blöcke" +
                (edit != null && edit.id().equals(entry.id()) ? " · in Arbeit" : entry.shield() ? " · geschützt" : ""),
                Material.BRICKS, () -> placementMenu(p, entry)));
        }
        menu.add(new AdminUpdateMenu.Button("Zurück", "Bauwerkzeuge", Material.ARROW, () -> open(p)));
        plugin.adminUpdate.show(p, "Platzierte Strukturen", menu, 0);
    }

    private void placementMenu(Player p, Placement entry) {
        if (!menuAllowed(p) || placements.get(entry.id()) != entry) return;
        var menu = new ArrayList<AdminUpdateMenu.Button>();
        if (gameAllowed(p, "undo")) menu.add(new AdminUpdateMenu.Button("Rückgängig machen", "Vorherige Blöcke wiederherstellen", Material.BARRIER, () -> askUndo(p,entry)));
        if (gameAllowed(p, "protect")) menu.add(new AdminUpdateMenu.Button(entry.shield() ? "Schutz deaktivieren" : "Schutz aktivieren", entry.name(), Material.SHIELD, () -> {
            if (!gameAllowed(p,"protect") || placements.get(entry.id()) != entry) return;
            try { protection(p.getName(),entry,!entry.shield()); placed(p); } catch (Exception error) { plugin.menuError(p,error.getMessage()); }
        }));
        menu.add(new AdminUpdateMenu.Button("Zurück", "Platzierungen", Material.ARROW, () -> placed(p)));
        plugin.adminUpdate.show(p, entry.name(), menu, 0);
    }

    private void askUndo(Player p, Placement entry) {
        Runnable action = () -> {
            if (!gameAllowed(p,"undo") || placements.get(entry.id()) != entry) return;
            try {
                undo(p.getName(), entry.id(), p, () -> gameAllowed(p, "undo"));
                plugin.menuNotice(p, "Rückgängig gestartet.");
            }
            catch (Exception error) { plugin.menuError(p,error.getMessage()); }
        };
        String title = "Platzierung rückgängig machen?";
        if (!NativeTextDialogs.confirm(plugin,p,title,entry.name(),"Rückgängig",() -> gameAllowed(p,"undo"),action)) {
            plugin.adminUpdate.show(p,title,List.of(
                new AdminUpdateMenu.Button("Rückgängig",entry.name(),Material.LIME_DYE,action),
                new AdminUpdateMenu.Button("Abbrechen","Platzierungen",Material.BARRIER,() -> placed(p))),0);
        }
    }
}
