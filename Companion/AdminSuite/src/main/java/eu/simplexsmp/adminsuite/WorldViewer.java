package eu.simplexsmp.adminsuite;

import com.sun.net.httpserver.HttpExchange;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 10.28.0: Weltansicht für App und Webpanel – 2D-Karte, 3D-Welt zum Durchlaufen und Live-Positionen.
 *
 * <pre>
 * GET  /v1/world/info                         Welten, Spieler, Texturstatus, Grenzen
 * GET  /v1/world/players?world=               Live-Positionen (Admins im Vanish nur mit Recht)
 * GET  /v1/world/tile?world=&amp;tx=&amp;tz=          2D-Kachel (PNG, 128×128 Blöcke = 8×8 Chunks)
 * GET  /v1/world/chunk?world=&amp;cx=&amp;cz=          3D-Chunk (gzip, Palette + Abschnitte)
 * GET  /v1/world/blocks                       Blockformen, Texturkacheln, Färbung (JSON)
 * GET  /v1/world/atlas                        Texturatlas (PNG)
 * POST /v1/world                              {operation: textures|teleport}
 * </pre>
 *
 * <p>Speicher bleibt klein: Kacheln liegen auf der Platte, Chunks nur kurz in einem kleinen LRU-Cache. Nicht geladene
 * Chunks werden nur von der Platte gelesen (nie neu generiert) und global begrenzt. Die Minecraft-Texturen stammen aus
 * dem offiziellen Client von Mojang und werden erst nach ausdrücklicher Zustimmung eines Admins geladen; ohne sie
 * zeigt die Ansicht die Kartenfarben der Blöcke.</p>
 */
final class WorldViewer {
    static final String FEATURE = "world-viewer-v1";
    static final String VIEW = "data.world-viewer";
    static final String TELEPORT = "world-viewer.teleport";
    static final String TEXTURES = "world-viewer.textures";
    private static final int TILE_CHUNKS = 8, TILE_BLOCKS = TILE_CHUNKS * 16, TILE = 16, ATLAS_COLUMNS = 64;

    private final SimplexAdminSuite plugin;
    private final Path folder;
    private final Semaphore diskLoads = new Semaphore(4);
    private final Map<String, CachedChunk> chunkCache = Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, CachedChunk> eldest) { return size() > 192; }
    });
    private final Map<String, Deque<Long>> rate = new ConcurrentHashMap<>();
    private final ExecutorService worker = Executors.newFixedThreadPool(2, r -> { Thread t = new Thread(r, "SimplexWorldViewer"); t.setDaemon(true); return t; });
    private volatile byte[] atlasPng;
    private volatile byte[] blocksJson;
    private volatile String textureState = "colors";
    private volatile String textureMessage = "";
    private final AtomicInteger building = new AtomicInteger();

    private record CachedChunk(byte[] data, long at) { }

    WorldViewer(SimplexAdminSuite plugin) {
        this.plugin = plugin;
        this.folder = plugin.getDataFolder().toPath().resolve("world-viewer");
    }

    void start() throws IOException {
        Files.createDirectories(folder.resolve("tiles"));
        worker.submit(() -> { try { loadOrBuildAtlas(false); } catch (Throwable error) { textureMessage = String.valueOf(error.getMessage()); } });
    }

    void stop() { worker.shutdownNow(); }

    boolean enabled() { return plugin.getConfig().getBoolean("world-viewer.enabled", true); }
    int maxRadius() { return Math.max(2, Math.min(16, plugin.getConfig().getInt("world-viewer.max-render-distance", 8))); }

    // ================================================================ info / players

    Map<String, Object> info(boolean seeVanished) {
        List<Map<String, Object>> worlds = new ArrayList<>();
        for (World w : Bukkit.getWorlds()) {
            Location spawn = w.getSpawnLocation();
            worlds.add(SimplexAdminSuite.appMap("name", w.getName(), "environment", w.getEnvironment().name().toLowerCase(Locale.ROOT),
                    "minY", w.getMinHeight(), "maxY", w.getMaxHeight(), "seaLevel", w.getSeaLevel(),
                    "spawn", SimplexAdminSuite.appMap("x", spawn.getBlockX(), "y", spawn.getBlockY(), "z", spawn.getBlockZ()),
                    "players", (int) w.getPlayers().stream().filter(p -> seeVanished || !plugin.discordAdminHidden(p)).count(),
                    "time", w.getTime()));
        }
        return SimplexAdminSuite.appMap("feature", FEATURE, "worlds", worlds, "players", players(null, seeVanished),
                "textures", SimplexAdminSuite.appMap("state", textureState, "message", textureMessage, "version", minecraftVersion(),
                        "building", building.get() > 0, "consent", plugin.getConfig().getBoolean("world-viewer.textures.download-client", false)),
                "maxRenderDistance", maxRadius(), "tileBlocks", TILE_BLOCKS, "batch", BATCH);
    }

    List<Map<String, Object>> players(String world, boolean seeVanished) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (world != null && !world.isBlank() && !p.getWorld().getName().equals(world)) continue;
            boolean hidden = plugin.discordAdminHidden(p);
            if (hidden && !seeVanished) continue;
            Location l = p.getLocation();
            out.add(SimplexAdminSuite.appMap("uuid", p.getUniqueId().toString(), "name", p.getName(), "world", p.getWorld().getName(),
                    "x", round(l.getX()), "y", round(l.getY()), "z", round(l.getZ()), "yaw", round(l.getYaw()), "pitch", round(l.getPitch()),
                    "health", round(p.getHealth()), "gameMode", p.getGameMode().name().toLowerCase(Locale.ROOT), "bedrock", plugin.isBedrockClient(p),
                    "vanished", hidden, "sneaking", p.isSneaking(), "flying", p.isFlying()));
        }
        return out;
    }

    private static double round(double v) { return Math.round(v * 100.0) / 100.0; }

    // ================================================================ chunk access

    /** Takes a snapshot of a chunk – loaded chunks directly, others from disk only (never generated). */
    private ChunkSnapshot snapshot(World world, int cx, int cz, long timeoutMillis) throws Exception {
        CompletableFuture<ChunkSnapshot> result = new CompletableFuture<>();
        boolean permit = false;
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                try {
                    if (world.isChunkLoaded(cx, cz)) { result.complete(world.getChunkAt(cx, cz).getChunkSnapshot(true, false, false)); return; }
                    if (!world.isChunkGenerated(cx, cz)) { result.complete(null); return; }
                    result.complete(null);
                } catch (Throwable error) { result.completeExceptionally(error); }
            });
            ChunkSnapshot loaded = result.get(timeoutMillis, TimeUnit.MILLISECONDS);
            if (loaded != null) return loaded;
        } catch (TimeoutException timeout) { throw new AppApiManager.ApiError(503, "Server ist gerade ausgelastet – gleich erneut versuchen."); }
        // Not loaded: read from disk without generating – globally limited so walking around never lags the server.
        if (!plugin.getConfig().getBoolean("world-viewer.load-unloaded-chunks", true)) return null;
        CompletableFuture<ChunkSnapshot> disk = new CompletableFuture<>();
        try {
            permit = diskLoads.tryAcquire(timeoutMillis, TimeUnit.MILLISECONDS);
            if (!permit) throw new AppApiManager.ApiError(429, "Zu viele Chunks gleichzeitig – kurz warten.");
            Bukkit.getScheduler().runTask(plugin, () -> {
                try {
                    if (!world.isChunkGenerated(cx, cz)) { disk.complete(null); return; }
                    world.getChunkAtAsync(cx, cz, false).whenComplete((Chunk chunk, Throwable error) -> {
                        if (error != null) { disk.completeExceptionally(error); return; }
                        try { disk.complete(chunk == null ? null : chunk.getChunkSnapshot(true, false, false)); }
                        catch (Throwable failure) { disk.completeExceptionally(failure); }
                    });
                } catch (Throwable error) { disk.completeExceptionally(error); }
            });
            return disk.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            throw new AppApiManager.ApiError(503, "Chunk konnte nicht rechtzeitig geladen werden.");
        } finally { if (permit) diskLoads.release(); }
    }

    // ================================================================ 3D chunk encoding

    /**
     * Binary layout (little endian, gzip): "SXW1", int cx, int cz, short minY, short sections, short paletteSize,
     * palette entries (byte len, utf8 key, 3 bytes RGB map colour), then per section a kind byte:
     * 0 = only air, 1 = one block (short index), 2 = 4096 indices (byte if palette ≤ 256, else short).
     * Index 0 is air, index 1 is cave air (the viewer may treat it as rock to hide caves). Order y·256 + z·16 + x.
     */
    byte[] chunk(World world, int cx, int cz) throws Exception {
        String key = world.getName() + "/" + cx + "/" + cz;
        CachedChunk cached = chunkCache.get(key);
        long ttl = Math.max(5, plugin.getConfig().getInt("world-viewer.chunk-cache-seconds", 30)) * 1000L;
        if (cached != null && System.currentTimeMillis() - cached.at < ttl) return cached.data;
        ChunkSnapshot snap = snapshot(world, cx, cz, 8000);
        byte[] data = encode(snap, world.getMinHeight(), world.getMaxHeight(), cx, cz);
        chunkCache.put(key, new CachedChunk(data, System.currentTimeMillis()));
        return data;
    }

    static byte[] encode(ChunkSnapshot snap, int minY, int maxY, int cx, int cz) throws IOException {
        Map<String, Integer> palette = new LinkedHashMap<>();
        List<int[]> colors = new ArrayList<>();
        palette.put("air", 0); colors.add(new int[]{0, 0, 0});
        palette.put("cave_air", 1); colors.add(new int[]{0, 0, 0});
        int sections = snap == null ? 0 : (maxY - minY + 15) / 16;
        int[][] blocks = new int[sections][];
        int top = -1;
        for (int s = 0; s < sections; s++) {
            int baseY = minY + s * 16;
            if (snap.isSectionEmpty((baseY - minY) >> 4)) continue;
            int[] ids = new int[4096];
            boolean any = false;
            for (int y = 0; y < 16; y++) {
                int wy = baseY + y;
                if (wy >= maxY) break;
                for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    Material m = snap.getBlockType(x, wy, z);
                    int id;
                    if (m == Material.AIR || m == Material.VOID_AIR) id = 0;
                    else if (m == Material.CAVE_AIR) id = 1;
                    else {
                        String name = paletteKey(snap, x, wy, z, m);
                        Integer known = palette.get(name);
                        if (known == null) {
                            known = palette.size(); palette.put(name, known);
                            colors.add(rgb(snap, x, wy, z, m));
                        }
                        id = known;
                    }
                    ids[(y << 8) | (z << 4) | x] = id;
                    if (id > 1) any = true;
                }
            }
            if (any) { blocks[s] = ids; top = s; }
        }
        sections = top + 1;
        ByteArrayOutputStream raw = new ByteArrayOutputStream(16384);
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(raw, 8192))) {
            out.write("SXW1".getBytes(StandardCharsets.US_ASCII));
            le32(out, cx); le32(out, cz); le16(out, minY); le16(out, Math.max(0, sections)); le16(out, palette.size());
            int i = 0;
            for (String name : palette.keySet()) {
                byte[] b = name.getBytes(StandardCharsets.UTF_8);
                out.writeByte(Math.min(255, b.length)); out.write(b, 0, Math.min(255, b.length));
                int[] c = colors.get(i++);
                out.writeByte(c[0]); out.writeByte(c[1]); out.writeByte(c[2]);
            }
            boolean wide = palette.size() > 256;
            for (int s = 0; s < sections; s++) {
                int[] ids = blocks[s];
                if (ids == null) { out.writeByte(0); continue; }
                int first = ids[0]; boolean uniform = true;
                for (int v : ids) if (v != first) { uniform = false; break; }
                if (uniform) { out.writeByte(1); le16(out, first); continue; }
                out.writeByte(2);
                if (wide) for (int v : ids) le16(out, v); else for (int v : ids) out.writeByte(v);
            }
        }
        return raw.toByteArray();
    }

    /** Material name plus the few states that change the shape a lot (top/double slabs, snow layers). */
    private static String paletteKey(ChunkSnapshot snap, int x, int y, int z, Material m) {
        String name = m.getKey().getKey();
        if (name.endsWith("_slab") || m == Material.SNOW) {
            try {
                var data = snap.getBlockData(x, y, z);
                if (data instanceof org.bukkit.block.data.type.Slab slab) {
                    if (slab.getType() == org.bukkit.block.data.type.Slab.Type.TOP) return name + "|top";
                    if (slab.getType() == org.bukkit.block.data.type.Slab.Type.DOUBLE) return name + "|double";
                } else if (data instanceof org.bukkit.block.data.type.Snow snow) return name + "|" + Math.max(1, Math.min(8, snow.getLayers()));
            } catch (RuntimeException ignored) { }
        }
        return name;
    }

    private static int[] rgb(ChunkSnapshot snap, int x, int y, int z, Material m) {
        try {
            Color c = snap.getBlockData(x, y, z).getMapColor();
            if (c != null && (c.getRed() | c.getGreen() | c.getBlue()) != 0) return new int[]{c.getRed(), c.getGreen(), c.getBlue()};
        } catch (RuntimeException ignored) { }
        return fallbackColor(m);
    }

    static int[] fallbackColor(Material m) {
        String n = m.getKey().getKey();
        if (n.contains("water")) return new int[]{64, 100, 220};
        if (n.contains("lava")) return new int[]{230, 100, 20};
        if (n.contains("leaves") || n.contains("grass") || n.contains("fern")) return new int[]{80, 150, 60};
        if (n.contains("sand")) return new int[]{220, 210, 160};
        if (n.contains("log") || n.contains("plank") || n.contains("wood")) return new int[]{140, 105, 65};
        return new int[]{128, 128, 128};
    }

    private static void le16(DataOutputStream out, int v) throws IOException { out.writeByte(v & 0xff); out.writeByte((v >> 8) & 0xff); }
    private static void le32(DataOutputStream out, int v) throws IOException { le16(out, v & 0xffff); le16(out, (v >>> 16) & 0xffff); }

    // ================================================================ 2D tiles

    byte[] tile(World world, int tx, int tz, boolean refresh) throws Exception {
        Path file = folder.resolve("tiles").resolve(safe(world.getName())).resolve(tx + "_" + tz + ".png");
        long maxAge = Math.max(1, plugin.getConfig().getInt("world-viewer.tile-refresh-minutes", 20)) * 60_000L;
        if (!refresh && Files.isRegularFile(file) && System.currentTimeMillis() - Files.getLastModifiedTime(file).toMillis() < maxAge) return Files.readAllBytes(file);
        BufferedImage image = new BufferedImage(TILE_BLOCKS, TILE_BLOCKS, BufferedImage.TYPE_INT_ARGB);
        boolean any = false;
        for (int dz = 0; dz < TILE_CHUNKS; dz++) for (int dx = 0; dx < TILE_CHUNKS; dx++) {
            int cx = tx * TILE_CHUNKS + dx, cz = tz * TILE_CHUNKS + dz;
            ChunkSnapshot snap;
            try { snap = snapshot(world, cx, cz, 6000); } catch (AppApiManager.ApiError busy) { snap = null; }
            if (snap == null) continue;
            any = true;
            int[] previousRow = new int[16];
            for (int x = 0; x < 16; x++) previousRow[x] = Integer.MIN_VALUE;
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int y = snap.getHighestBlockYAt(x, z);
                Material m = y < world.getMinHeight() ? Material.AIR : snap.getBlockType(x, y, z);
                int guard = 0;
                while (y > world.getMinHeight() && (m.isAir() || m == Material.LIGHT || m == Material.BARRIER) && guard++ < 8) { y--; m = snap.getBlockType(x, y, z); }
                int[] c = rgb(snap, x, y, z, m);
                // Height shading like a vanilla map: brighter when higher than the block to the north.
                int north = z > 0 ? previousRow[x] : y;
                double shade = y > north ? 1.12 : y < north ? 0.82 : 1.0;
                if (m == Material.WATER) { int depth = 0; int yy = y; while (yy > world.getMinHeight() && snap.getBlockType(x, yy, z) == Material.WATER && depth < 12) { yy--; depth++; } shade = 1.08 - depth * 0.035; }
                previousRow[x] = y;
                int r = clamp((int) (c[0] * shade)), g = clamp((int) (c[1] * shade)), b = clamp((int) (c[2] * shade));
                image.setRGB(dx * 16 + x, dz * 16 + z, 0xff000000 | (r << 16) | (g << 8) | b);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(24_000);
        ImageIO.write(image, "png", out);
        byte[] png = out.toByteArray();
        if (any) { Files.createDirectories(file.getParent()); Path tmp = file.resolveSibling(file.getFileName() + ".tmp"); Files.write(tmp, png); Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        return png;
    }

    private static int clamp(int v) { return Math.max(0, Math.min(255, v)); }
    private static String safe(String world) { return world.replaceAll("[^A-Za-z0-9_.-]", "_"); }

    // ================================================================ textures

    static String minecraftVersion() {
        try { return Bukkit.getMinecraftVersion(); } catch (Throwable ignored) { return Bukkit.getBukkitVersion().split("-")[0]; }
    }

    private void loadOrBuildAtlas(boolean force) throws Exception {
        String version = minecraftVersion();
        Path atlas = folder.resolve("atlas-" + safe(version) + ".png"), blocks = folder.resolve("blocks-" + safe(version) + ".json");
        boolean consent = plugin.getConfig().getBoolean("world-viewer.textures.download-client", false);
        if (!force && Files.isRegularFile(atlas) && Files.isRegularFile(blocks)) {
            byte[] json = Files.readAllBytes(blocks);
            boolean textured = new String(json, 0, Math.min(json.length, 200), StandardCharsets.UTF_8).contains("\"textured\":true");
            if (textured || !consent) { atlasPng = Files.readAllBytes(atlas); blocksJson = json; textureState = textured ? "minecraft" : "colors"; return; }
        }
        building.incrementAndGet();
        try {
            Path client = null;
            if (consent) {
                try { client = downloadClient(version); }
                catch (Exception error) { textureMessage = "Minecraft-Texturen konnten nicht geladen werden: " + error.getMessage() + " – Kartenfarben werden genutzt."; }
            }
            AtlasBuilder builder = new AtlasBuilder();
            if (client != null) try (ZipFile zip = new ZipFile(client.toFile())) { builder.textured(zip); }
            else builder.colors();
            byte[] png = builder.png();
            byte[] json = builder.json(client != null).getBytes(StandardCharsets.UTF_8);
            Files.createDirectories(folder);
            Files.write(atlas, png); Files.write(blocks, json);
            if (client != null) Files.deleteIfExists(client);
            atlasPng = png; blocksJson = json; textureState = client != null ? "minecraft" : "colors";
            if (client != null) textureMessage = "Minecraft-Texturen " + version + " geladen (" + builder.tiles.size() + " Texturen).";
        } finally { building.decrementAndGet(); }
    }

    /** Downloads the official client JAR from Mojang (only after an admin accepted it in app/web). */
    private Path downloadClient(String version) throws Exception {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build();
        String manifest = http.send(HttpRequest.newBuilder(URI.create("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")).timeout(Duration.ofSeconds(30)).build(), HttpResponse.BodyHandlers.ofString()).body();
        Object parsed = DiscordBotManager.Json.parse(manifest);
        String url = null;
        if (parsed instanceof Map<?, ?> root && root.get("versions") instanceof List<?> versions)
            for (Object o : versions) if (o instanceof Map<?, ?> v && version.equals(String.valueOf(v.get("id")))) { url = String.valueOf(v.get("url")); break; }
        if (url == null || !url.startsWith("https://piston-meta.mojang.com/")) throw new IOException("Version " + version + " nicht im Mojang-Verzeichnis");
        Object meta = DiscordBotManager.Json.parse(http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).build(), HttpResponse.BodyHandlers.ofString()).body());
        String jar = null, sha1 = null;
        if (meta instanceof Map<?, ?> m && m.get("downloads") instanceof Map<?, ?> d && d.get("client") instanceof Map<?, ?> c) { jar = String.valueOf(c.get("url")); sha1 = String.valueOf(c.get("sha1")); }
        if (jar == null || !jar.startsWith("https://piston-data.mojang.com/")) throw new IOException("Kein Client-Download gefunden");
        Path target = folder.resolve("client-" + safe(version) + ".jar.part");
        http.send(HttpRequest.newBuilder(URI.create(jar)).timeout(Duration.ofMinutes(5)).build(), HttpResponse.BodyHandlers.ofFile(target));
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-1");
        try (InputStream in = Files.newInputStream(target)) { byte[] b = new byte[65536]; int n; while ((n = in.read(b)) > 0) digest.update(b, 0, n); }
        if (sha1 != null && !HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(sha1)) { Files.deleteIfExists(target); throw new IOException("Prüfsumme des Clients stimmt nicht"); }
        return target;
    }

    /** Builds the texture atlas and the block description for every block material. */
    static final class AtlasBuilder {
        final Map<String, Integer> tiles = new LinkedHashMap<>();
        final List<BufferedImage> images = new ArrayList<>();
        final Map<String, Map<String, Object>> blocks = new TreeMap<>();
        private ZipFile zip;
        private final Map<String, Map<String, Object>> modelCache = new HashMap<>();

        int tile(String key, BufferedImage image) {
            Integer known = tiles.get(key);
            if (known != null) return known;
            int index = images.size();
            tiles.put(key, index); images.add(image);
            return index;
        }

        int colorTile(int[] rgb) {
            String key = "#" + rgb[0] + "," + rgb[1] + "," + rgb[2];
            Integer known = tiles.get(key);
            if (known != null) return known;
            BufferedImage img = new BufferedImage(TILE, TILE, BufferedImage.TYPE_INT_ARGB);
            Random noise = new Random(key.hashCode());
            for (int y = 0; y < TILE; y++) for (int x = 0; x < TILE; x++) {
                double f = 0.9 + noise.nextDouble() * 0.16;
                img.setRGB(x, y, 0xff000000 | (clamp((int) (rgb[0] * f)) << 16) | (clamp((int) (rgb[1] * f)) << 8) | clamp((int) (rgb[2] * f)));
            }
            return tile(key, img);
        }

        void colors() {
            for (Material m : Material.values()) {
                if (!usable(m)) continue;
                int[] c;
                try { Color color = m.createBlockData().getMapColor(); c = color == null ? fallbackColor(m) : new int[]{color.getRed(), color.getGreen(), color.getBlue()}; }
                catch (RuntimeException e) { c = fallbackColor(m); }
                if ((c[0] | c[1] | c[2]) == 0) c = fallbackColor(m);
                int t = colorTile(c);
                put(m, t, t, t, shape(m, null), 0);
            }
        }

        void textured(ZipFile zip) throws IOException {
            this.zip = zip;
            for (Material m : Material.values()) {
                if (!usable(m)) continue;
                String name = m.getKey().getKey();
                Map<String, String> textures = resolve(name);
                String top = pick(textures, "top", "end", "up", "all", "texture", "cross", "plant", "particle", "side");
                String side = pick(textures, "side", "all", "texture", "cross", "plant", "front", "particle", "north", "top");
                String bottom = pick(textures, "bottom", "end", "down", "all", "texture", "particle", "side");
                if (name.equals("water")) { top = side = bottom = "block/water_still"; }
                if (name.equals("lava")) { top = side = bottom = "block/lava_still"; }
                if (name.equals("grass_block")) { top = "block/grass_block_top"; side = "block/grass_block_side"; bottom = "block/dirt"; }
                int tt = texture(top, m), ts = texture(side, m), tb = texture(bottom, m);
                put(m, tt, ts, tb, shape(m, textures.get("#parent")), tint(name));
            }
        }

        private int texture(String ref, Material m) {
            if (ref != null) {
                String path = "assets/minecraft/textures/" + ref.replaceFirst("^minecraft:", "") + ".png";
                Integer known = tiles.get(path);
                if (known != null) return known;
                try {
                    ZipEntry entry = zip.getEntry(path);
                    if (entry != null) try (InputStream in = zip.getInputStream(entry)) {
                        BufferedImage source = ImageIO.read(in);
                        if (source != null) {
                            int size = Math.min(source.getWidth(), source.getHeight());
                            BufferedImage img = new BufferedImage(TILE, TILE, BufferedImage.TYPE_INT_ARGB);
                            var g = img.createGraphics();
                            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
                            g.drawImage(source, 0, 0, TILE, TILE, 0, 0, size, size, null); // first animation frame
                            g.dispose();
                            return tile(path, img);
                        }
                    }
                } catch (IOException ignored) { }
            }
            int[] c;
            try { Color color = m.createBlockData().getMapColor(); c = new int[]{color.getRed(), color.getGreen(), color.getBlue()}; } catch (RuntimeException e) { c = fallbackColor(m); }
            return colorTile(c);
        }

        /** Follows blockstate → model → parent models and merges the texture variables. */
        private Map<String, String> resolve(String block) {
            String model = "block/" + block;
            Object state = json("assets/minecraft/blockstates/" + block + ".json");
            if (state instanceof Map<?, ?> s) {
                Object first = null;
                if (s.get("variants") instanceof Map<?, ?> variants && !variants.isEmpty()) first = variants.values().iterator().next();
                else if (s.get("multipart") instanceof List<?> parts && !parts.isEmpty() && parts.get(0) instanceof Map<?, ?> part) first = part.get("apply");
                if (first instanceof List<?> list && !list.isEmpty()) first = list.get(0);
                if (first instanceof Map<?, ?> v && v.get("model") != null) model = String.valueOf(v.get("model")).replaceFirst("^minecraft:", "");
            }
            Map<String, String> textures = new LinkedHashMap<>();
            String parentChain = "";
            for (int depth = 0; depth < 8 && model != null; depth++) {
                Object parsed = json("assets/minecraft/models/" + model + ".json");
                if (!(parsed instanceof Map<?, ?> m)) break;
                parentChain += " " + model;
                if (m.get("textures") instanceof Map<?, ?> t) for (var e : t.entrySet()) textures.putIfAbsent(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
                model = m.get("parent") == null ? null : String.valueOf(m.get("parent")).replaceFirst("^minecraft:", "");
            }
            // Resolve "#variable" references.
            for (int pass = 0; pass < 4; pass++) for (var e : textures.entrySet()) {
                String v = e.getValue();
                if (v.startsWith("#")) { String target = textures.get(v.substring(1)); if (target != null) e.setValue(target); }
            }
            textures.put("#parent", parentChain);
            return textures;
        }

        private Object json(String path) {
            if (modelCache.containsKey(path)) return modelCache.get(path);
            Object parsed = null;
            try {
                ZipEntry e = zip.getEntry(path);
                if (e != null) try (InputStream in = zip.getInputStream(e)) { parsed = DiscordBotManager.Json.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)); }
            } catch (IOException | RuntimeException ignored) { }
            modelCache.put(path, parsed instanceof Map<?, ?> m ? castMap(m) : null);
            return modelCache.get(path);
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> castMap(Map<?, ?> m) { return (Map<String, Object>) m; }

        private static String pick(Map<String, String> t, String... keys) {
            for (String k : keys) { String v = t.get(k); if (v != null && !v.startsWith("#")) return v; }
            return null;
        }

        static boolean usable(Material m) {
            try { return m.isBlock() && !m.isAir() && !m.isLegacy() && m != Material.LIGHT && m != Material.BARRIER && m != Material.STRUCTURE_VOID && m != Material.MOVING_PISTON; }
            catch (RuntimeException e) { return false; }
        }

        /** cube | cross | slab | flat | liquid | leaves | glass */
        static String shape(Material m, String parents) {
            String n = m.getKey().getKey(), p = parents == null ? "" : parents;
            if (n.equals("water") || n.equals("lava") || n.equals("bubble_column")) return "liquid";
            if (n.endsWith("_slab")) return "slab";
            if (n.endsWith("leaves")) return "leaves";
            if (n.endsWith("carpet") || n.endsWith("rail") || n.endsWith("pressure_plate") || n.equals("lily_pad") || n.equals("snow") || n.endsWith("_trapdoor") || n.equals("redstone_wire")) return "flat";
            if (p.contains("cross") || p.contains("crop") || p.contains("flower_pot_cross")) return "cross";
            if (n.contains("glass") || n.equals("ice") || n.contains("_bars") || n.equals("slime_block") || n.equals("honey_block")) return "glass";
            boolean solid, occluding;
            try { solid = m.isSolid(); occluding = m.isOccluding(); } catch (RuntimeException e) { solid = true; occluding = true; }
            if (!solid) return n.contains("torch") || n.contains("sapling") || n.contains("flower") || n.contains("grass") || n.contains("fern") || n.contains("bush") || n.contains("mushroom") || n.contains("vine") || n.contains("sign") || n.contains("button") || n.contains("lever") ? "cross" : "flat";
            return occluding ? "cube" : "glass";
        }

        /** 0 none, 1 grass, 2 foliage, 3 water, 4 spruce, 5 birch */
        static int tint(String n) {
            if (n.equals("water") || n.equals("bubble_column")) return 3;
            if (n.equals("spruce_leaves")) return 4;
            if (n.equals("birch_leaves")) return 5;
            if (n.endsWith("leaves") && !n.startsWith("cherry") && !n.startsWith("azalea") && !n.startsWith("flowering")) return 2;
            if (n.equals("vine") || n.equals("lily_pad")) return 2;
            if (n.equals("grass_block") || n.equals("short_grass") || n.equals("tall_grass") || n.equals("fern") || n.equals("large_fern") || n.equals("sugar_cane") || n.equals("grass")) return 1;
            return 0;
        }

        void put(Material m, int top, int side, int bottom, String shape, int tint) {
            blocks.put(m.getKey().getKey(), SimplexAdminSuite.appMap("t", List.of(top, side, bottom), "s", shape, "c", tint));
        }

        byte[] png() throws IOException {
            int count = Math.max(1, images.size());
            int rows = (count + ATLAS_COLUMNS - 1) / ATLAS_COLUMNS;
            int height = Integer.highestOneBit(Math.max(1, rows * TILE - 1)) << 1;
            BufferedImage atlas = new BufferedImage(ATLAS_COLUMNS * TILE, Math.max(TILE, height), BufferedImage.TYPE_INT_ARGB);
            var g = atlas.createGraphics();
            for (int i = 0; i < images.size(); i++) g.drawImage(images.get(i), (i % ATLAS_COLUMNS) * TILE, (i / ATLAS_COLUMNS) * TILE, null);
            g.dispose();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(atlas, "png", out);
            return out.toByteArray();
        }

        String json(boolean textured) {
            int rows = (Math.max(1, images.size()) + ATLAS_COLUMNS - 1) / ATLAS_COLUMNS;
            int height = Math.max(TILE, Integer.highestOneBit(Math.max(1, rows * TILE - 1)) << 1);
            return DiscordBotManager.Json.stringify(SimplexAdminSuite.appMap("textured", textured, "tile", TILE, "columns", ATLAS_COLUMNS,
                    "width", ATLAS_COLUMNS * TILE, "height", height, "count", images.size(), "blocks", blocks));
        }
    }

    // ================================================================ API

    private volatile byte[] viewerScript;

    boolean route(AppApiManager api, HttpExchange x, AppApiSecurity.Key key, String path, String method, long rev) throws Exception {
        if (!path.equals("/v1/world") && !path.startsWith("/v1/world/")) return false;
        if (!enabled()) throw new AppApiManager.ApiError(503, "Weltansicht ist in der config.yml deaktiviert (world-viewer.enabled).");
        api.requirePermission(key, VIEW);
        Map<String, String> q = AppApiManager.query(x.getRequestURI());
        boolean seeVanished = api.allows(key, "data.vanish") || api.allows(key, "*") || AppApiSecurity.permitted(key, "full");
        if (method.equals("POST") && path.equals("/v1/world")) {
            Map<String, Object> body = AppApiManager.body(x, 2048);
            String op = String.valueOf(body.getOrDefault("operation", ""));
            String actor = api.actorName(key);
            if (op.equals("textures")) {
                if (!api.allows(key, TEXTURES) || !AppApiSecurity.permitted(key, "manage")) throw new AppApiManager.ApiError(403, "Benötigt " + TEXTURES);
                boolean accept = Boolean.TRUE.equals(body.get("accept"));
                api.onMain(rev, () -> { plugin.getConfig().set("world-viewer.textures.download-client", accept); plugin.saveConfig(); plugin.expansionAudit(actor, null, "Weltansicht-Texturen", accept ? "Mojang-Client-Texturen erlaubt" : "nur Kartenfarben"); return null; });
                worker.submit(() -> { try { loadOrBuildAtlas(true); } catch (Throwable error) { textureMessage = "Fehler: " + error.getMessage(); } });
                AppApiManager.send(x, 200, SimplexAdminSuite.appMap("ok", true, "state", "building"));
                return true;
            }
            if (op.equals("teleport")) {
                if (!api.allows(key, TELEPORT) || !AppApiSecurity.permitted(key, "manage")) throw new AppApiManager.ApiError(403, "Benötigt " + TELEPORT);
                UUID target = UUID.fromString(String.valueOf(body.get("player")));
                String worldName = String.valueOf(body.getOrDefault("world", ""));
                double tx = number(body.get("x")), ty = number(body.get("y")), tz = number(body.get("z"));
                Object result = api.onMain(rev, () -> {
                    Player p = Bukkit.getPlayer(target);
                    World w = Bukkit.getWorld(worldName);
                    if (p == null) throw new IllegalArgumentException("Spieler ist nicht online.");
                    if (w == null) throw new IllegalArgumentException("Welt nicht gefunden.");
                    p.teleportAsync(new Location(w, tx, ty, tz, p.getLocation().getYaw(), p.getLocation().getPitch()));
                    plugin.expansionAudit(actor, target, "Weltansicht-Teleport", w.getName() + " " + (int) tx + " " + (int) ty + " " + (int) tz);
                    return SimplexAdminSuite.appMap("ok", true);
                });
                AppApiManager.send(x, 200, result);
                return true;
            }
            throw new AppApiManager.ApiError(400, "Unbekannte Aktion");
        }
        if (!method.equals("GET")) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
        switch (path) {
            case "/v1/world/info" -> AppApiManager.send(x, 200, api.onMain(rev, () -> info(seeVanished)));
            case "/v1/world/players" -> AppApiManager.send(x, 200, api.onMain(rev, () -> SimplexAdminSuite.appMap("players", players(q.getOrDefault("world", ""), seeVanished), "time", System.currentTimeMillis())));
            case "/v1/world/blocks" -> { waitForAtlas(); bytes(x, blocksJson, "application/json; charset=utf-8", 3600); }
            case "/v1/world/atlas" -> { waitForAtlas(); bytes(x, atlasPng, "image/png", 3600); }
            case "/v1/world/viewer.js" -> {
                // The iOS app embeds the same renderer as the web panel; it is served through the authenticated API.
                if (viewerScript == null) try (var in = plugin.getResource("web/world.js")) {
                    if (in == null) throw new AppApiManager.ApiError(404, "Renderer fehlt im Plugin.");
                    viewerScript = in.readAllBytes();
                }
                bytes(x, viewerScript, "text/javascript; charset=utf-8", 300);
            }
            case "/v1/world/tile" -> {
                World w = world(q);
                limit(key, 48);
                int tx = integer(q.get("tx")), tz = integer(q.get("tz"));
                bytes(x, tile(w, tx, tz, "true".equals(q.get("refresh"))), "image/png", 60);
            }
            case "/v1/world/chunk" -> {
                World w = world(q);
                limit(key, 240);
                bytes(x, chunk(w, integer(q.get("cx")), integer(q.get("cz"))), "application/octet-stream", 15);
            }
            case "/v1/world/chunks" -> {
                // 10.28.1: several chunks per request (the app bridge pays per request). Each chunk still counts for the window.
                World w = world(q);
                List<int[]> wanted = batchList(q.get("list"));
                limit(key, 240, wanted.size());
                bytes(x, batch(w, wanted), "application/octet-stream", 15);
            }
            default -> throw new AppApiManager.ApiError(404, "Unbekannte Weltansicht-Route");
        }
        return true;
    }

    private void waitForAtlas() throws Exception {
        for (int i = 0; i < 100 && (atlasPng == null || blocksJson == null); i++) Thread.sleep(100);
        if (atlasPng == null || blocksJson == null) throw new AppApiManager.ApiError(503, "Texturen werden vorbereitet – gleich erneut versuchen.");
    }

    static final int BATCH = 12;

    /** "cx,cz;cx,cz" – at most {@link #BATCH} distinct pairs. */
    static List<int[]> batchList(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 400) throw new AppApiManager.ApiError(400, "Chunkliste fehlt");
        List<int[]> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String part : raw.split(";")) {
            String[] xz = part.split(",");
            if (xz.length != 2) throw new AppApiManager.ApiError(400, "Chunkliste ungültig");
            int cx = integer(xz[0]), cz = integer(xz[1]);
            if (seen.add(cx + "," + cz)) out.add(new int[]{cx, cz});
            if (out.size() > BATCH) throw new AppApiManager.ApiError(400, "Höchstens " + BATCH + " Chunks pro Anfrage");
        }
        return out;
    }

    /** Frame "SXWB", count, then per chunk cx, cz, length and the gzip chunk (length 0 = failed, the client retries it). Big-endian. */
    byte[] batch(World world, List<int[]> wanted) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeBytes("SXWB");
        out.writeInt(wanted.size());
        for (int[] c : wanted) {
            byte[] data;
            try { data = chunk(world, c[0], c[1]); } catch (Exception error) { data = new byte[0]; }
            out.writeInt(c[0]); out.writeInt(c[1]); out.writeInt(data.length); out.write(data);
        }
        out.flush();
        return bytes.toByteArray();
    }

    private void limit(AppApiSecurity.Key key, int perWindow) { limit(key, perWindow, 1); }

    /** Per key and 10 s window – a phone walking around needs about 30 chunks per step, a full start about 200. */
    private void limit(AppApiSecurity.Key key, int perWindow, int cost) {
        Deque<Long> times = rate.computeIfAbsent(key.id(), k -> new ArrayDeque<>());
        long now = System.currentTimeMillis();
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() > 10_000) times.removeFirst();
            if (times.size() + cost > perWindow) throw new AppApiManager.ApiError(429, "Zu viele Anfragen – kurz warten.");
            for (int i = 0; i < cost; i++) times.addLast(now);
        }
    }

    private static World world(Map<String, String> q) {
        World w = Bukkit.getWorld(q.getOrDefault("world", ""));
        if (w == null) throw new AppApiManager.ApiError(404, "Welt nicht gefunden");
        return w;
    }

    private static int integer(String raw) {
        try { return Integer.parseInt(raw == null ? "" : raw.strip()); } catch (NumberFormatException e) { throw new AppApiManager.ApiError(400, "Koordinate fehlt"); }
    }

    private static double number(Object raw) {
        if (raw instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(String.valueOf(raw)); } catch (NumberFormatException e) { throw new AppApiManager.ApiError(400, "Koordinate fehlt"); }
    }

    private static void bytes(HttpExchange x, byte[] body, String type, int maxAge) throws IOException {
        x.getResponseHeaders().set("Content-Type", type);
        x.getResponseHeaders().set("Cache-Control", "private, max-age=" + maxAge);
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        x.sendResponseHeaders(200, body.length);
        try (OutputStream out = x.getResponseBody()) { out.write(body); }
    }
}
