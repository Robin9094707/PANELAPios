package eu.simplexsmp.adminsuite;

import com.sun.net.httpserver.HttpExchange;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.*;

import static eu.simplexsmp.adminsuite.SimplexAdminSuite.appMap;

/** Live adapter to the synchronized storage of the optional SimplexHomes plugin. */
final class HomesAdmin {
    static final String FEATURE = "simplex-homes-admin-v1";
    static final String VIEW = "data.homes", EDIT = "homes.edit", DELETE = "homes.delete", LIMIT = "homes.limit";
    private static final String GAME = "simplexadminsuite.homes";
    private final SimplexAdminSuite plugin;
    private volatile Adapter cached;

    HomesAdmin(SimplexAdminSuite plugin) { this.plugin = plugin; }

    private record Adapter(Plugin homes, Object storage, Class<?> identity, Method folder, Method resolve, Method summaries,
                           Method countLimit, Method customLimit, Method setLimit, Method save, Method delete, Method favorite) {
        static Adapter connect(Plugin homes) throws ReflectiveOperationException {
            Object storage = homes.getClass().getMethod("storage").invoke(homes);
            Class<?> type = storage.getClass();
            Class<?> identity = Class.forName("de.simplex.homes.PlayerIdentity", false, homes.getClass().getClassLoader());
            Method folder = type.getDeclaredMethod("currentFolder", UUID.class);
            if (!folder.trySetAccessible()) throw new IllegalAccessException("SimplexHomes currentFolder");
            return new Adapter(homes, storage, identity, folder, type.getMethod("resolveExact", String.class),
                type.getMethod("playerSummaries", String.class), type.getMethod("homeLimit", identity),
                type.getMethod("customHomeLimit", identity), type.getMethod("setHomeLimit", identity, Integer.class),
                type.getMethod("saveHome", identity, String.class, Location.class, String.class),
                type.getMethod("deleteHome", identity, String.class), type.getMethod("toggleFavorite", identity, String.class));
        }

        Object call(Method method, Object... args) throws ReflectiveOperationException { return method.invoke(storage, args); }
    }

    private Adapter adapter() {
        Plugin homes = Bukkit.getPluginManager().getPlugin("SimplexHomes");
        if (homes == null || !homes.isEnabled()) { cached = null; return null; }
        Adapter previous = cached;
        if (previous != null && previous.homes() == homes) return previous;
        try { return cached = Adapter.connect(homes); }
        catch (ReflectiveOperationException | LinkageError incompatible) { return null; }
    }

    boolean available() { return adapter() != null; }

    private Adapter requireAdapter() {
        Adapter result = adapter();
        if (result == null) throw new AppApiManager.ApiError(503, "Kompatibles SimplexHomes ist nicht aktiv.");
        return result;
    }

    private record Target(UUID uuid, String name, Object identity, Path file) { }

    private Target target(Adapter a, String raw) throws ReflectiveOperationException, IOException {
        Object identity = ((Optional<?>) a.call(a.resolve(), raw)).orElseThrow(
            () -> new AppApiManager.ApiError(404, "Spieler ist im SimplexHomes-Index nicht vorhanden."));
        UUID uuid = (UUID) a.identity().getMethod("uuid").invoke(identity);
        String name = (String) a.identity().getMethod("name").invoke(identity);
        return new Target(uuid, name, identity, homesFile(a, uuid));
    }

    /** The verified homes.yml of a player folder inside SimplexHomes/player-homes, or null without a folder. */
    private static Path homesFile(Adapter a, UUID uuid) throws ReflectiveOperationException, IOException {
        File folder = (File) ((Optional<?>) a.call(a.folder(), uuid)).orElse(null);
        Path file = null;
        if (folder != null) {
            Path root = a.homes().getDataFolder().toPath().resolve("player-homes").toRealPath();
            Path path = folder.toPath();
            if (Files.isSymbolicLink(path) || !root.equals(path.toRealPath().getParent())) throw new IOException("Spielerordner liegt außerhalb von SimplexHomes/player-homes.");
            file = path.resolve("homes.yml");
            if (Files.isSymbolicLink(file)) throw new IOException("Verknüpfte Home-Datei wird nicht bearbeitet.");
            Path profileFile = path.resolve("profile.yml");
            String profileId = Files.isRegularFile(profileFile, LinkOption.NOFOLLOW_LINKS) ? yaml(profileFile).getString("uuid", "") : "";
            if ((!profileId.isEmpty() && !profileId.equals(uuid.toString())) || profileId.isEmpty() && !path.getFileName().toString().endsWith(uuid.toString())) {
                throw new IOException("Spielerindex und Ordner-UUID stimmen nicht überein.");
            }
        }
        return file;
    }

    // ---- Account transfer (10.31.0): direct, journaled homes.yml changes under the SimplexHomes storage lock ----

    /** Optional SimplexHomes methods the transfer needs on top of the admin adapter. */
    private record TransferAccess(Method ensure, Method legacy, Method load, Method count) {
        static TransferAccess of(Adapter a) {
            try {
                Class<?> type = a.storage().getClass();
                Method count = type.getDeclaredMethod("updateHomeCount", a.identity(), org.bukkit.configuration.file.FileConfiguration.class);
                if (!count.trySetAccessible()) return null;
                return new TransferAccess(type.getMethod("ensurePlayer", UUID.class, String.class), type.getMethod("hasLegacyHomes", UUID.class),
                    type.getMethod("loadHomes", a.identity()), count);
            } catch (ReflectiveOperationException | LinkageError | SecurityException incompatible) { return null; }
        }
    }

    record HomeSide(UUID uuid, String name, Path file, byte[] bytes, boolean indexed) {}
    record HomeSnapshot(HomeSide source, HomeSide target, int targetLimit, String version) {}

    private TransferAccess transferAccess(Adapter a) { return a == null ? null : TransferAccess.of(a); }

    /** True when the running SimplexHomes exposes everything a journaled transfer needs. */
    boolean transferAvailable() { return transferAccess(adapter()) != null; }

    /** The storage monitor of SimplexHomes: every SimplexHomes write is synchronized on it. */
    Object transferLock() { return requireAdapter().storage(); }

    /** Reads both homes.yml files. With {@code prepare} the target gets its SimplexHomes folder and legacy homes are migrated first. */
    HomeSnapshot transferSnapshot(UUID old, String oldName, UUID current, String currentName, boolean prepare) throws Exception {
        Adapter a = requireAdapter();
        TransferAccess access = transferAccess(a);
        if (access == null) throw new AppApiManager.ApiError(503, "Diese SimplexHomes-Version unterstützt keine Home-Übertragung.");
        synchronized (a.storage()) {
            HomeSide source = side(a, access, old, oldName, false);
            HomeSide target = side(a, access, current, currentName, prepare);
            Object identity = ((Optional<?>) a.call(a.resolve(), current.toString())).orElse(null);
            int limit = ((Number) a.call(a.countLimit(), identity)).intValue();
            return new HomeSnapshot(source, target, limit, a.homes().getDescription().getVersion());
        }
    }

    private HomeSide side(Adapter a, TransferAccess access, UUID uuid, String fallback, boolean prepare) throws Exception {
        Object identity = ((Optional<?>) a.call(a.resolve(), uuid.toString())).orElse(null);
        if (identity == null && prepare) identity = access.ensure().invoke(a.storage(), uuid, fallback);
        if (identity != null && Boolean.TRUE.equals(access.legacy().invoke(a.storage(), uuid))) access.load().invoke(a.storage(), identity);
        String name = identity == null ? fallback : (String) a.identity().getMethod("name").invoke(identity);
        Path file = identity == null ? null : homesFile(a, uuid);
        if (file == null && prepare) {
            access.ensure().invoke(a.storage(), uuid, name);
            file = homesFile(a, uuid);
            if (file == null) throw new IOException("SimplexHomes hat keinen Ordner für " + name + " angelegt.");
        }
        byte[] bytes = null;
        if (file != null && Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 16L * 1024 * 1024) throw new IOException("Home-Datei ungültig oder zu groß.");
            bytes = Files.readAllBytes(file);
        }
        return new HomeSide(uuid, name, file, bytes, identity != null);
    }

    /** Lets SimplexHomes recount both players after the files were replaced (its index caches the count). */
    void transferRefresh(UUID... players) {
        Adapter a = adapter();
        TransferAccess access = transferAccess(a);
        if (access == null) return;
        synchronized (a.storage()) {
            for (UUID uuid : players) {
                try {
                    Object identity = ((Optional<?>) a.call(a.resolve(), uuid.toString())).orElse(null);
                    Path file = identity == null ? null : homesFile(a, uuid);
                    if (file == null) continue;
                    access.count().invoke(a.storage(), identity, org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file.toFile()));
                } catch (Exception error) { plugin.getLogger().warning("SimplexHomes-Zähler für " + uuid + " wird beim nächsten Start korrigiert: " + error); }
            }
        }
    }

    private static YamlConfiguration yaml(Path file) throws IOException {
        YamlConfiguration result = new YamlConfiguration();
        if (file != null && Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 16L * 1024 * 1024) throw new IOException("Home-Datei ungültig oder zu groß.");
            try (var reader = Files.newBufferedReader(file)) { result.load(reader); }
            catch (org.bukkit.configuration.InvalidConfigurationException invalid) { throw new IOException("Home-Datei enthält ungültiges YAML.", invalid); }
        }
        return result;
    }

    Map<String, Object> players(String search, int offset) throws ReflectiveOperationException { return players(search, offset, ""); }
    Map<String, Object> players(String search, int offset, String sort) throws ReflectiveOperationException {
        Adapter a = adapter();
        if (a == null) return appMap("available", false, "items", List.of(), "total", 0);
        List<?> matches = (List<?>) a.call(a.summaries(), search);
        if (sort.equals("count") && !matches.isEmpty()) {
            var amount = matches.get(0).getClass().getMethod("homeCount"); Map<Object, Integer> counts = new IdentityHashMap<>();
            for (Object player : matches) counts.put(player, ((Number) amount.invoke(player)).intValue());
            matches = new ArrayList<>(matches); matches.sort(Comparator.comparingInt((Object player) -> -counts.get(player)));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object player : matches.subList(Math.min(offset, matches.size()), Math.min(offset + 50, matches.size()))) {
            Class<?> record = player.getClass();
            rows.add(appMap("uuid", record.getMethod("uuid").invoke(player).toString(), "name", record.getMethod("name").invoke(player),
                "count", record.getMethod("homeCount").invoke(player), "online", record.getMethod("online").invoke(player)));
        }
        return appMap("available", true, "version", a.homes().getDescription().getVersion(), "items", rows, "total", matches.size(),
            "next", offset + 50 < matches.size() ? offset + 50 : -1);
    }

    private static Map<String, Object> home(ConfigurationSection row, String name, Target target, List<String> favorites) {
        String world = row.getString("world", row.getString("World", "world"));
        boolean favorite = favorites.stream().anyMatch(name::equalsIgnoreCase);
        var out = appMap("name", name, "world", world, "x", number(row, "x"), "y", number(row, "y"), "z", number(row, "z"),
            "yaw", number(row, "yaw"), "pitch", number(row, "pitch"), "favorite", favorite, "source", row.getString("source", ""),
            "created", row.getLong("created-at"), "updated", row.getLong("updated-at"), "worldLoaded", Bukkit.getWorld(world) != null,
            "ownerMismatch", !row.getString("owner-uuid", target.uuid().toString()).equals(target.uuid().toString()));
        out.put("revision", AppApiSecurity.hash(DiscordBotManager.Json.stringify(out)));
        return out;
    }

    private static double number(ConfigurationSection row, String key) {
        double n = row.getDouble(key, row.getDouble(key.toUpperCase(Locale.ROOT)));
        return Double.isFinite(n) ? n : 0;
    }

    private Map<String, Object> data(Adapter a, Target target, String filter) throws IOException, ReflectiveOperationException {
        YamlConfiguration file = yaml(target.file());
        var section = file.getConfigurationSection("homes");
        List<String> favorites = file.getStringList("meta.favorites");
        List<String> order = file.getStringList("meta.order");
        Set<String> names = section == null ? Set.of() : section.getKeys(false);
        var sorted = new LinkedHashSet<>(order);
        sorted.addAll(names);
        List<Map<String, Object>> list = new ArrayList<>();
        for (String name : sorted) {
            if (!names.contains(name) || !name.toLowerCase(Locale.ROOT).contains(filter.toLowerCase(Locale.ROOT))) continue;
            var row = section.getConfigurationSection(name);
            if (row != null) list.add(home(row, name, target, favorites));
        }
        Object effective = a.call(a.countLimit(), target.identity());
        Object custom = a.call(a.customLimit(), target.identity());
        return appMap("available", true, "uuid", target.uuid().toString(), "name", target.name(), "items", list, "count", names.size(),
            "limit", effective, "customLimit", custom, "limitCap", cap(a), "limitRevision", Objects.toString(custom, "default") + ":" + effective);
    }

    private static int cap(Adapter a) { return Math.max(100, a.homes().getConfig().getInt("settings.max-homes-admin-cap", 10_000)); }

    Map<String, Object> detail(String player, String filter) throws IOException, ReflectiveOperationException {
        Adapter a = requireAdapter();
        synchronized (a.storage()) { return data(a, target(a, player), filter); }
    }

    private static String text(Map<String, Object> input, String key) { return Objects.toString(input.get(key), "").trim(); }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Map<String, Object> data) { return (List<Map<String, Object>>) data.get("items"); }

    private Map<String, Object> apply(String actor, Map<String, Object> input) throws Exception {
        Adapter a = requireAdapter();
        synchronized (a.storage()) {
            Target t = target(a, UUID.fromString(text(input, "player")).toString());
            Map<String, Object> before = data(a, t, "");
            String op = text(input, "operation");
            String name = text(input, "home");
            String expected = text(input, "expected");
            if (op.equals("limit")) {
                if (!expected.equals(before.get("limitRevision"))) throw stale();
                String raw = text(input, "limit");
                Integer value = raw.isEmpty() ? null : Integer.valueOf(raw);
                if (value != null && (value < 0 || value > cap(a))) throw new IllegalArgumentException("Limit zwischen 0 und " + cap(a) + " eingeben.");
                a.call(a.setLimit(), t.identity(), value);
            } else {
                var old = rows(before).stream().filter(row -> name.equals(row.get("name"))).findFirst().orElseThrow(HomesAdmin::stale);
                if (!expected.equals(old.get("revision"))) throw stale();
                switch (op) {
                    case "delete" -> a.call(a.delete(), t.identity(), name);
                    case "favorite" -> a.call(a.favorite(), t.identity(), name);
                    case "move" -> {
                        var world = Bukkit.getWorld(text(input, "world"));
                        if (world == null) throw new IllegalArgumentException("Zielwelt ist nicht geladen.");
                        double x = coordinate(input, "x", -30_000_000, 30_000_000);
                        double y = coordinate(input, "y", world.getMinHeight(), world.getMaxHeight() - .0001);
                        double z = coordinate(input, "z", -30_000_000, 30_000_000);
                        float yaw = (float) coordinate(input, "yaw", -360, 360);
                        float pitch = (float) coordinate(input, "pitch", -90, 90);
                        a.call(a.save(), t.identity(), name, new Location(world, x, y, z, yaw, pitch), "simplex-admin-suite");
                    }
                    default -> throw new IllegalArgumentException("Unbekannte Home-Aktion.");
                }
            }
            Map<String, Object> after = data(a, target(a, t.uuid().toString()), "");
            if (op.equals("delete") && rows(after).stream().anyMatch(row -> name.equals(row.get("name")))) throw new IOException("Löschen in SimplexHomes nicht bestätigt.");
            if (!op.equals("delete") && !op.equals("limit") && rows(after).stream().noneMatch(row -> name.equals(row.get("name")) && !expected.equals(row.get("revision")))) {
                throw new IOException("Änderung in SimplexHomes nicht bestätigt.");
            }
            if (op.equals("limit") && !Objects.equals(after.get("customLimit"), text(input, "limit").isEmpty() ? null : Integer.valueOf(text(input, "limit")))) {
                throw new IOException("Limit in SimplexHomes nicht bestätigt.");
            }
            plugin.suiteAudit(actor, "SimplexHomes " + op, t.name() + " · " + (name.isBlank() ? "Limit" : name));
            return after;
        }
    }

    String discord(String player) throws IOException, ReflectiveOperationException {
        var data = detail(player, "");
        var summary = new StringBuilder(text(data, "name")).append(" · ").append(data.get("count"))
            .append(" Homes · Limit ").append(data.get("limit"));
        for (var row : rows(data).stream().limit(20).toList()) {
            summary.append('\n').append(ServerStatistics.label(text(row, "name"))).append(" · ")
                .append(ServerStatistics.label(text(row, "world"))).append(" · ").append(point(row));
        }
        if (rows(data).size() > 20) summary.append("\nWeitere Homes im Panel.");
        return summary.toString();
    }

    private static double coordinate(Map<String, Object> input, String key, double min, double max) {
        double value = Double.parseDouble(text(input, key));
        if (!Double.isFinite(value) || value < min || value > max) throw new IllegalArgumentException("Koordinate außerhalb des erlaubten Bereichs: " + key);
        return value;
    }

    private static AppApiManager.ApiError stale() { return new AppApiManager.ApiError(409, "Dieses Home wurde geändert. Bitte neu laden."); }
    private static String right(String op) {
        return switch (op) {
            case "delete" -> DELETE;
            case "favorite", "move" -> EDIT;
            case "limit" -> LIMIT;
            default -> throw new IllegalArgumentException("Unbekannte Home-Aktion.");
        };
    }

    boolean route(AppApiManager api, HttpExchange exchange, AppApiSecurity.Key key, String path, String method, long revision) throws Exception {
        if (!Set.of("/v1/homes", "/v1/homes/player").contains(path)) return false;
        api.requirePermission(key, VIEW);
        var query = AppApiManager.query(exchange.getRequestURI());
        Object result;
        if (method.equals("GET")) {
            int offset = Math.min(1_000_000, Math.max(0, Integer.parseInt(query.getOrDefault("offset", "0"))));
            result = api.onMain(revision, () -> {
                Map<String, Object> data;
                if (path.endsWith("/player")) data = detail(query.getOrDefault("player", ""), query.getOrDefault("q", ""));
                else data = players(query.getOrDefault("q", ""), offset, query.getOrDefault("sort", ""));
                data.put("mayEdit", may(api, key, EDIT));
                data.put("mayDelete", may(api, key, DELETE));
                data.put("mayLimit", may(api, key, LIMIT));
                return data;
            });
        } else if (method.equals("POST") && path.equals("/v1/homes")) {
            var input = AppApiManager.body(exchange, 8192);
            if (!Boolean.TRUE.equals(input.get("confirmed"))) throw new IllegalArgumentException("Bestätigung fehlt.");
            result = api.onMain(revision, () -> {
                api.requirePermission(key, VIEW);
                if (!may(api, key, right(text(input, "operation")))) throw new AppApiManager.ApiError(403, "Keine Berechtigung für diese Home-Aktion.");
                return apply(api.actorName(key), input);
            });
        } else throw new AppApiManager.ApiError(405, "Methode nicht erlaubt.");
        AppApiManager.send(exchange, 200, result);
        return true;
    }

    private static boolean may(AppApiManager api, AppApiSecurity.Key key, String right) {
        return AppApiSecurity.permitted(key, "manage") && api.allows(key, right);
    }

    boolean gameAllowed(Player player) { return plugin.adminSessionUsable(player) && (plugin.appApi == null || !plugin.appApi.remote(player)) && (plugin.adminAccess.master(player) || plugin.has(player, GAME)) && available(); }

    private boolean gameRight(Player player, String right) {
        return right.equals(VIEW) ? gameAllowed(player) : gameAllowed(player) && (plugin.adminAccess.master(player) || plugin.has(player, "simplexadminsuite." + right));
    }

    void menu(Player player, String query, int offset) {
        if (!gameAllowed(player)) { plugin.menuError(player, "SimplexHomes oder das Leserecht fehlt."); return; }
        try {
            var data = players(query, offset);
            var menu = new ArrayList<AdminUpdateMenu.Button>();
            menu.add(button("Spieler suchen", "Name oder Teilname", Material.COMPASS, () -> plugin.adminUpdate.prompt(player, "Spieler suchen", query, name -> menu(player, name, 0))));
            for (var row : rows(data)) menu.add(button(text(row, "name"), row.get("count") + " Homes", Material.PLAYER_HEAD, () -> playerMenu(player, text(row, "uuid"), "")));
            if (offset > 0) menu.add(button("Vorige Ergebnisse", query, Material.ARROW, () -> menu(player, query, offset - 50)));
            if ((int) data.get("next") >= 0) menu.add(button("Weitere Ergebnisse", query, Material.ARROW, () -> menu(player, query, offset + 50)));
            menu.add(button("Zurück", "Spieler", Material.ARROW, () -> plugin.unifiedMenu.category(player, "Spieler")));
            plugin.adminUpdate.show(player, "Spieler-Homes", menu, 0);
        } catch (Exception failure) { plugin.menuError(player, Objects.toString(failure.getMessage(), "Homes nicht verfügbar.")); }
    }

    void playerMenu(Player player, String target, String query) {
        if (!gameAllowed(player)) { plugin.menuError(player, "SimplexHomes oder das Leserecht fehlt."); return; }
        try {
            var data = detail(target, query);
            String uuid = text(data, "uuid");
            var menu = new ArrayList<AdminUpdateMenu.Button>();
            menu.add(button("Homes durchsuchen", data.get("count") + " Homes · Limit " + data.get("limit"), Material.COMPASS,
                () -> plugin.adminUpdate.prompt(player, "Home suchen", query, name -> playerMenu(player, uuid, name))));
            if (gameRight(player, LIMIT)) menu.add(button("Limit ändern", "Leer = Standard · aktuell " + data.get("limit"), Material.CLOCK,
                () -> plugin.adminUpdate.prompt(player, "Home-Limit", text(data, "customLimit"), value -> confirm(player, "Limit ändern", value.isBlank() ? "Standardlimit" : value,
                    () -> gameApply(player, uuid, "", "limit", text(data, "limitRevision"), Map.of("limit", value)), () -> playerMenu(player, uuid, query)))));
            for (var row : rows(data)) menu.add(button(text(row, "name"), text(row, "world") + " · " + point(row),
                Boolean.TRUE.equals(row.get("favorite")) ? Material.NETHER_STAR : Material.OAK_DOOR, () -> homeMenu(player, uuid, row)));
            menu.add(button("Zurück", "Spieler-Homes", Material.ARROW, () -> menu(player, "", 0)));
            plugin.adminUpdate.show(player, text(data, "name") + " · Homes", menu, 0);
        } catch (Exception failure) { plugin.menuError(player, Objects.toString(failure.getMessage(), "Homes nicht verfügbar.")); }
    }

    private void homeMenu(Player player, String uuid, Map<String, Object> row) {
        if (!gameAllowed(player)) return;
        String name = text(row, "name"), expected = text(row, "revision");
        var back = (Runnable) () -> playerMenu(player, uuid, "");
        var menu = new ArrayList<AdminUpdateMenu.Button>();
        menu.add(AdminUpdateMenu.info(text(row, "world"), point(row) + (Boolean.TRUE.equals(row.get("ownerMismatch")) ? " · Alte Besitzer-Metadaten" : ""), Material.COMPASS));
        if (gameRight(player, EDIT)) {
            menu.add(button("Favorit umschalten", name, Material.NETHER_STAR, () -> gameApply(player, uuid, name, "favorite", expected, Map.of())));
            menu.add(button("An aktuelle Position verschieben", name, Material.ENDER_PEARL, () -> {
                var l = player.getLocation();
                confirm(player, "Home verschieben", l.getWorld().getName() + " · " + l.getBlockX() + " / " + l.getBlockY() + " / " + l.getBlockZ(),
                    () -> gameApply(player, uuid, name, "move", expected, appMap("world", l.getWorld().getName(), "x", l.getX(), "y", l.getY(), "z", l.getZ(), "yaw", l.getYaw(), "pitch", l.getPitch())), back);
            }));
        }
        if (gameRight(player, DELETE)) menu.add(button("Home löschen", name, Material.BARRIER,
            () -> confirm(player, "Home löschen", name, () -> gameApply(player, uuid, name, "delete", expected, Map.of()), back)));
        menu.add(button("Zurück", "Homes", Material.ARROW, back));
        plugin.adminUpdate.show(player, name, menu, 0);
    }

    private void gameApply(Player who, String uuid, String home, String op, String revision, Map<String, Object> values) {
        if (!gameRight(who, right(op))) return;
        var input = appMap("player", uuid, "home", home, "operation", op, "expected", revision);
        input.putAll(values);
        try { apply(who.getName(), input); plugin.menuNotice(who, "Homes gespeichert."); }
        catch (Exception failure) { plugin.menuError(who, Objects.toString(failure.getMessage(), "Homes konnten nicht gespeichert werden.")); }
        playerMenu(who, uuid, "");
    }

    private void confirm(Player player, String title, String detail, Runnable apply, Runnable back) {
        if (NativeTextDialogs.confirm(plugin, player, title, detail, "Bestätigen", () -> gameAllowed(player), apply)) return;
        plugin.adminUpdate.show(player, title, List.of(button("Bestätigen", detail, Material.LIME_DYE, apply), button("Abbrechen", "", Material.BARRIER, back)), 0);
    }

    private static String point(Map<String, Object> row) { return row.get("x") + " / " + row.get("y") + " / " + row.get("z"); }
    private static AdminUpdateMenu.Button button(String title, String detail, Material icon, Runnable action) {
        return new AdminUpdateMenu.Button(title, detail, icon, action);
    }
}
