package eu.simplexsmp.adminsuite;

import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * 11.0.0 update centre: compares every plugin JAR with the public plugin sites once a day, sorts the result by
 * importance and stages verified downloads in Paper's update folder. Nothing running is ever overwritten; Paper
 * swaps the files at the next start. The Simplex files themselves (suite, launcher, Geyser bridges) come from the
 * project's own GitHub release with SHA-256 checks.
 */
final class PluginUpdates implements Listener {
    static final String FEATURE = "plugin-updates-v1", VIEW = "data.plugins", MANAGE = "action.plugins.stage";
    /** The numeric id keeps working when the repository is renamed. */
    static final String RELEASES = "https://api.github.com/repositories/1426148953/releases/latest";
    private static final long MAX = 128L * 1024 * 1024;
    private final SimplexAdminSuite plugin;
    private final Path folder, stateFile;
    private final YamlConfiguration state = new YamlConfiguration();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(12)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "SimplexAdminSuite-Updates"); t.setDaemon(true); return t; });
    private final AppPluginFiles files;
    private volatile List<Map<String, Object>> rows = List.of();
    private volatile List<Map<String, Object>> libraries = List.of();
    private volatile Map<String, Object> self = Map.of();
    private volatile Map<String, String> sourceErrors = Map.of();
    private volatile Map<String, Object> job = Map.of("phase", "idle", "running", false, "message", "", "done", 0, "total", 0);
    private volatile long checkedAt;
    private volatile boolean stopped;
    private final Map<String, PluginSources.Release> releases = new HashMap<>();
    private final Set<UUID> greeted = new HashSet<>();

    PluginUpdates(SimplexAdminSuite plugin) throws Exception {
        this.plugin = plugin;
        folder = plugin.getDataFolder().toPath().resolve("plugin-updates");
        Files.createDirectories(folder);
        stateFile = folder.resolve("state.yml");
        if (Files.isRegularFile(stateFile)) state.load(stateFile.toFile());
        files = new AppPluginFiles(plugin.getDataFolder().toPath().toAbsolutePath().getParent());
        checkedAt = state.getLong("checked-at", 0);
        try (var old = Files.list(folder)) { old.filter(p -> p.toString().endsWith(".part")).forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignored) { } }); }
    }

    private boolean enabled() { return plugin.getConfig().getBoolean("plugin-updates.enabled", true); }
    private boolean includePrerelease() { return plugin.getConfig().getBoolean("plugin-updates.include-prerelease", false); }
    /** notify (default) only reports; stage prepares safe updates for the next restart. */
    String mode() { return "stage".equals(plugin.getConfig().getString("plugin-updates.mode", "notify")) ? "stage" : "notify"; }

    void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long hours = Math.max(6, plugin.getConfig().getInt("plugin-updates.interval-hours", 24));
            if (enabled() && !running() && System.currentTimeMillis() - checkedAt >= hours * 3_600_000L) check("System", true);
        }, 20L * 150, 20L * 1800);
        // The list of the last check is not stored; a quiet refresh fills it a few minutes after the start.
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (enabled() && rows.isEmpty() && !running()) check("System", true); }, 20L * 240);
    }
    void stop() { stopped = true; worker.shutdownNow(); }
    private boolean running() { return Boolean.TRUE.equals(job.get("running")); }
    private void job(String phase, String message, int done, int total, boolean running) { job = SimplexAdminSuite.appMap("phase", phase, "message", message, "done", done, "total", total, "running", running, "time", System.currentTimeMillis()); }

    // ------------------------------------------------------------------ network

    private Object json(String url, Object body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).header("User-Agent", "SimplexAdminSuite/" + plugin.getDescription().getVersion()).header("Accept", "application/json");
        if (body == null) b.GET(); else b.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(DiscordBotManager.Json.stringify(body)));
        HttpResponse<InputStream> response = open(b, url, 4);
        try (InputStream in = response.body()) {
            if (response.statusCode() == 404) return Map.of();
            if (response.statusCode() == 429 || response.statusCode() == 403 && url.contains("api.github.com")) throw new IOException("Anfragelimit erreicht, später erneut");
            if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
            byte[] data = in.readNBytes(12_000_001);
            if (data.length > 12_000_000) throw new IOException("Antwort zu groß");
            return DiscordBotManager.Json.parse(new String(data, java.nio.charset.StandardCharsets.UTF_8));
        }
    }
    /** Follows redirects by hand so that every hop stays on a known download host. */
    private HttpResponse<InputStream> open(HttpRequest.Builder builder, String url, int hops) throws Exception {
        URI uri = URI.create(url);
        for (int i = 0; ; i++) {
            if (!PluginSources.allowedHost(uri) && !"api.modrinth.com".equals(uri.getHost()) && !"repo1.maven.org".equals(uri.getHost())) throw new IOException("Unbekannter Download-Server: " + uri.getHost());
            if (!"https".equals(uri.getScheme())) throw new IOException("Nur HTTPS-Downloads sind erlaubt");
            HttpResponse<InputStream> r = http.send(builder.uri(uri).build(), HttpResponse.BodyHandlers.ofInputStream());
            if (r.statusCode() < 300 || r.statusCode() >= 400 || r.headers().firstValue("Location").isEmpty()) return r;
            r.body().close();
            if (i >= hops) throw new IOException("Zu viele Weiterleitungen");
            uri = uri.resolve(r.headers().firstValue("Location").get());
        }
    }
    /** Downloads to a temporary file and checks the published checksum when the site offers one. */
    private Path download(String url, String algorithm, String checksum, String label) throws Exception {
        Path part = Files.createTempFile(folder, "download-", ".part");
        boolean ok = false;
        try {
            HttpResponse<InputStream> r = open(HttpRequest.newBuilder().timeout(Duration.ofMinutes(6)).header("User-Agent", "SimplexAdminSuite/" + plugin.getDescription().getVersion()).GET(), url, 5);
            if (r.statusCode() != 200) { r.body().close(); throw new IOException(label + ": Download nicht möglich (HTTP " + r.statusCode() + ")"); }
            MessageDigest digest = MessageDigest.getInstance(algorithm.isEmpty() ? "SHA-256" : algorithm);
            long size = 0;
            try (InputStream in = r.body(); OutputStream out = Files.newOutputStream(part)) {
                byte[] buffer = new byte[65536]; int n;
                while ((n = in.read(buffer)) >= 0) {
                    if (stopped) throw new IOException("Server wird beendet");
                    size += n; if (size > MAX) throw new IOException(label + ": Datei ist größer als 128 MiB");
                    out.write(buffer, 0, n); digest.update(buffer, 0, n);
                }
            }
            if (!checksum.isEmpty() && !HexFormat.of().formatHex(digest.digest()).equals(checksum)) throw new IOException(label + ": Prüfsumme stimmt nicht, Download verworfen");
            ok = true;
            return part;
        } finally { if (!ok) Files.deleteIfExists(part); }
    }

    // ------------------------------------------------------------------ check

    boolean check(String actor, boolean automatic) {
        if (running() || stopped) return false;
        Map<String, String[]> loaded = new HashMap<>();
        Map<String, Object[]> meta = new HashMap<>();
        for (org.bukkit.plugin.Plugin p : Bukkit.getPluginManager().getPlugins()) {
            loaded.put(p.getName().toLowerCase(Locale.ROOT), new String[]{p.getPluginMeta().getVersion(), String.valueOf(p.isEnabled()), "", p.getName()});
            meta.put(p.getName().toLowerCase(Locale.ROOT), new Object[]{Objects.toString(p.getPluginMeta().getWebsite(), ""), new ArrayList<>(p.getPluginMeta().getAuthors())});
        }
        String minecraft = Bukkit.getMinecraftVersion();
        job("check", "Plugins werden gelesen …", 0, 0, true);
        try { worker.execute(() -> scan(actor, automatic, loaded, meta, minecraft)); } catch (java.util.concurrent.RejectedExecutionException e) { return false; }
        return true;
    }

    private void scan(String actor, boolean automatic, Map<String, String[]> loaded, Map<String, Object[]> meta, String minecraft) {
        try {
            Map<String, Object> overview = files.overview(loaded);
            List<PluginSources.Installed> installed = new ArrayList<>();
            Map<String, Map<String, Object>> rowsByName = new LinkedHashMap<>();
            Map<String, Set<String>> coordinates = new TreeMap<>();
            for (Object item : (List<?>) overview.get("items")) {
                Map<?, ?> d = (Map<?, ?>) item; String name = PluginSources.text(d, "name"), filename = PluginSources.text(d, "filename");
                if (name.isEmpty() || Boolean.TRUE.equals(d.get("disabled"))) continue;
                Map<String, Object> full = files.inspect(filename, false);
                YamlConfiguration yaml = new YamlConfiguration(); yaml.loadFromString(PluginSources.text(full, "yaml"));
                Object[] m = meta.getOrDefault(name.toLowerCase(Locale.ROOT), new Object[]{"", List.of()});
                String website = !String.valueOf(m[0]).isEmpty() ? String.valueOf(m[0]) : yaml.getString("website", "");
                installed.add(new PluginSources.Installed(name, PluginSources.text(full, "version"), website, (List<String>) m[1], PluginSources.text(full, "sha1"), PluginSources.text(full, "sha256"), filename));
                Map<String, Object> row = SimplexAdminSuite.appMap("name", name, "filename", filename, "version", PluginSources.text(full, "version"), "loadedVersion", PluginSources.text(d, "loadedVersion"), "enabled", Boolean.TRUE.equals(d.get("enabled")),
                    "loaded", Boolean.TRUE.equals(d.get("loaded")), "sha256", PluginSources.text(full, "sha256"), "main", PluginSources.text(full, "main"), "authors", m[1], "website", website);
                if (d.get("pending") instanceof Map<?, ?> pending) row.put("staged", PluginSources.text(pending, "version"));
                rowsByName.put(name, row);
                for (String c : yaml.getStringList("libraries")) if (c.matches("[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[A-Za-z0-9_.+-]+")) coordinates.computeIfAbsent(c, k -> new TreeSet<>()).add(name);
            }
            PluginSources sources = new PluginSources(this::json, minecraft);
            job("check", "Modrinth vergleicht Prüfsummen …", 0, installed.size(), true);
            Map<String, PluginSources.Release> hashed = sources.byHash(installed);
            Map<String, PluginSources.Release> found = new HashMap<>();
            int done = 0;
            for (PluginSources.Installed p : installed) {
                if (stopped) return;
                job("check", p.name() + " wird gesucht …", done++, installed.size(), true);
                Map<String, Object> row = rowsByName.get(p.name());
                if (p.name().equals(plugin.getName())) { row.put("status", "self"); row.put("sites", List.of()); continue; }
                String key = key(p.name());
                List<PluginSources.Release> hits = sources.find(p, hashed.get(p.sha1()), state.getString("plugins." + key + ".link", ""));
                fill(row, p, hits, minecraft, key);
                if (!hits.isEmpty()) found.put(p.name(), choose(hits, p, minecraft));
            }
            synchronized (releases) { releases.clear(); releases.putAll(found); }
            job("check", "Bibliotheken werden verglichen …", done, installed.size(), true);
            libraries = libraries(coordinates);
            try { self = selfStatus(); } catch (Exception e) { sources.errors.put("simplex", Objects.toString(e.getMessage(), "nicht erreichbar")); }
            if (plugin.serverUpdater != null) plugin.serverUpdater.daily(actor);
            List<Map<String, Object>> result = new ArrayList<>(rowsByName.values());
            result.sort(Comparator.comparingInt((Map<String, Object> r) -> order(r)).thenComparing(r -> String.valueOf(r.get("name")).toLowerCase(Locale.ROOT)));
            // Requests read these rows while staging changes them.
            result.replaceAll(r -> { r.values().removeIf(Objects::isNull); return new java.util.concurrent.ConcurrentHashMap<>(r); });
            rows = List.copyOf(result); sourceErrors = new LinkedHashMap<>(sources.errors);
            checkedAt = System.currentTimeMillis();
            synchronized (state) { state.set("checked-at", checkedAt); save(); }
            long updates = rows.stream().filter(r -> "update".equals(r.get("status"))).count();
            job("done", updates == 0 ? "Alle erkannten Plugins sind aktuell." : updates + (updates == 1 ? " Update verfügbar." : " Updates verfügbar."), done, done, false);
            if (automatic) after(actor);
        } catch (Exception e) {
            job("failed", "Prüfung nicht abgeschlossen: " + Objects.toString(e.getMessage(), e.getClass().getSimpleName()), 0, 0, false);
        }
    }
    private static int order(Map<String, Object> r) {
        return switch (String.valueOf(r.get("status"))) { case "update" -> UpdateLogic.importanceRank(String.valueOf(r.get("importance"))); case "staged" -> 5; case "incompatible" -> 6; case "unknown" -> 7; default -> 8; };
    }
    private PluginSources.Release choose(List<PluginSources.Release> hits, PluginSources.Installed p, String minecraft) {
        for (PluginSources.Release r : hits) if ((includePrerelease() || !r.prerelease() || UpdateLogic.prerelease(p.version())) && !Boolean.FALSE.equals(UpdateLogic.supports(r.gameVersions(), minecraft))) return r;
        return hits.get(0);
    }

    private void fill(Map<String, Object> row, PluginSources.Installed p, List<PluginSources.Release> hits, String minecraft, String key) {
        List<Object> sites = new ArrayList<>();
        for (PluginSources.Release r : hits) sites.add(SimplexAdminSuite.appMap("source", r.source(), "project", r.project(), "title", r.title(), "page", r.page(), "version", r.version(), "trust", r.trust().name(), "published", r.published(), "manual", r.manualOnly()));
        row.put("sites", sites);
        boolean ignored = state.getBoolean("plugins." + key + ".ignored", false);
        row.put("ignored", ignored); row.put("link", state.getString("plugins." + key + ".link", ""));
        if (hits.isEmpty()) { row.put("status", "unknown"); return; }
        PluginSources.Release best = choose(hits, p, minecraft);
        Boolean fits = UpdateLogic.supports(best.gameVersions(), minecraft);
        String settled = state.getString("plugins." + key + ".settled", "");
        boolean sameFile = "SHA-256".equals(best.algorithm()) && best.checksum().equals(p.sha256());
        UpdateLogic.Step step = best.source().equals("geysermc") ? sameFile ? UpdateLogic.Step.NONE : UpdateLogic.Step.MINOR : UpdateLogic.step(p.version(), best.version());
        boolean newer = step != UpdateLogic.Step.NONE && !sameFile && !settled.equals(p.version() + "|" + best.version());
        row.put("latest", best.version()); row.put("source", best.source()); row.put("page", best.page()); row.put("published", best.published()); row.put("changelog", best.changelog());
        row.put("gameVersions", best.gameVersions()); row.put("fits", fits == null ? "unknown" : fits ? "yes" : "no"); row.put("step", step.name()); row.put("prerelease", best.prerelease()); row.put("size", best.size());
        row.put("verified", !best.checksum().isEmpty()); row.put("manual", best.manualOnly()); row.put("hint", best.hint()); row.put("trust", best.trust().name());
        // The newest Geyser speaks the newest Minecraft version; an older server needs ViaVersion or Bedrock players cannot join.
        boolean via = best.source().equals("geysermc") && best.project().equals("geyser") && Bukkit.getPluginManager().getPlugin("ViaVersion") == null;
        if (via) row.put("hint", "Das neueste Geyser erwartet die neueste Minecraft-Version. Läuft dein Server mit einer älteren, installiere vorher ViaVersion, sonst können Bedrock-Spieler nicht beitreten.");
        String staged = String.valueOf(row.getOrDefault("staged", ""));
        row.put("status", !staged.isEmpty() ? "staged" : !newer || ignored ? "current" : Boolean.FALSE.equals(fits) ? "incompatible" : "update");
        row.put("importance", newer ? UpdateLogic.importance(step, best.changelog(), !Boolean.FALSE.equals(fits)) : "none");
        row.put("automatic", newer && !ignored && !via && best.trust() != PluginSources.Trust.NAME && !best.manualOnly() && !best.checksum().isEmpty() && !Boolean.FALSE.equals(fits) && !best.prerelease() && step != UpdateLogic.Step.MAJOR);
    }
    private static String key(String name) { return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_"); }

    private List<Map<String, Object>> libraries(Map<String, Set<String>> coordinates) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (var e : coordinates.entrySet()) {
            if (out.size() >= 60 || stopped) break;
            String[] c = e.getKey().split(":"); String latest = "";
            String url = "https://repo1.maven.org/maven2/" + c[0].replace('.', '/') + "/" + c[1] + "/maven-metadata.xml";
            try {
                HttpResponse<InputStream> r = open(HttpRequest.newBuilder().timeout(Duration.ofSeconds(12)).header("User-Agent", "SimplexAdminSuite/" + plugin.getDescription().getVersion()).GET(), url, 2);
                try (InputStream in = r.body()) { if (r.statusCode() == 200) latest = PluginSources.mavenRelease(new String(in.readNBytes(2_000_000), java.nio.charset.StandardCharsets.UTF_8)); }
            } catch (Exception ignored) { /* optional information */ }
            out.add(SimplexAdminSuite.appMap("id", c[0] + ":" + c[1], "version", c[2], "latest", latest, "outdated", !latest.isEmpty() && UpdateLogic.compare(latest, c[2]) > 0, "plugins", List.copyOf(e.getValue())));
        }
        out.sort(Comparator.comparing((Map<String, Object> r) -> !Boolean.TRUE.equals(r.get("outdated"))));
        return out;
    }

    /** After the daily check: optional staging, then one short notice for admins. */
    private void after(String actor) {
        int staged = 0;
        if (mode().equals("stage")) for (Map<String, Object> r : rows) {
            if (!"update".equals(r.get("status")) || !Boolean.TRUE.equals(r.get("automatic")) || "geysermc".equals(r.get("source"))) continue;
            try { stage(String.valueOf(r.get("name")), actor); staged++; } catch (Exception e) { r.put("error", Objects.toString(e.getMessage(), "Fehler")); }
        }
        if (plugin.getConfig().getBoolean("plugin-updates.self.automatic", false) && Boolean.TRUE.equals(self.get("available")))
            try { installSelf(actor, Set.of()); staged++; } catch (Exception e) { plugin.getLogger().warning("Simplex-Update: " + e.getMessage()); }
        final int count = staged;
        Bukkit.getScheduler().runTask(plugin, () -> {
            greeted.clear();
            String summary = summary();
            if (summary.isEmpty() && count == 0) return;
            String text = (count > 0 ? count + " Updates für den nächsten Neustart vorgemerkt. " : "") + summary;
            String mark = Integer.toHexString(text.hashCode());
            if (mark.equals(state.getString("notified", ""))) return;
            synchronized (state) { state.set("notified", mark); save(); }
            plugin.getLogger().info("Updates: " + text + " Übersicht: /sas updates");
            for (Player p : Bukkit.getOnlinePlayers()) greet(p);
            if (plugin.appEvents != null && plugin.getConfig().getBoolean("plugin-updates.notify-app", true)) plugin.appEvents.record("plugin-updates", null, "Updates verfügbar", text, false);
        });
    }
    private String summary() {
        long critical = count("critical"), important = count("important"), other = rows.stream().filter(r -> "update".equals(r.get("status"))).count() - critical - important;
        List<String> parts = new ArrayList<>();
        if (critical > 0) parts.add(critical + " sicherheitsrelevant");
        if (important > 0) parts.add(important + " wichtig");
        if (other > 0) parts.add(other + (other == 1 ? " weiteres Update" : " weitere Updates"));
        if (Boolean.TRUE.equals(self.get("available"))) parts.add("Simplex " + PluginSources.text(self, "version"));
        return parts.isEmpty() ? "" : String.join(", ", parts) + ".";
    }
    private long count(String importance) { return rows.stream().filter(r -> "update".equals(r.get("status")) && importance.equals(r.get("importance"))).count(); }
    private boolean mayManage(CommandSender s) { return plugin.adminAccess.master(s) || plugin.has(s, "simplexadminsuite.updates"); }
    private void greet(Player p) {
        if (!mayManage(p) || greeted.contains(p.getUniqueId()) || !plugin.getConfig().getBoolean("plugin-updates.notify-ingame", true)) return;
        String s = summary(); if (s.isEmpty()) return;
        greeted.add(p.getUniqueId());
        p.sendMessage("§b§lUpdates §8» §f" + s + " §7Ansehen: §b/sas updates");
    }
    @EventHandler(priority = EventPriority.MONITOR) public void join(PlayerJoinEvent e) { Bukkit.getScheduler().runTaskLater(plugin, () -> { if (e.getPlayer().isOnline()) greet(e.getPlayer()); }, 160L); }

    // ------------------------------------------------------------------ stage

    /** Worker thread. Uses the same verified staging as uploads from the app. */
    private Map<String, Object> stage(String name, String actor) throws Exception {
        Map<String, Object> row = rows.stream().filter(r -> name.equals(r.get("name"))).findFirst().orElseThrow(() -> new IllegalArgumentException("Plugin nicht in der Liste. Bitte neu prüfen."));
        PluginSources.Release r; synchronized (releases) { r = releases.get(name); }
        if (r == null) throw new IllegalArgumentException(name + ": keine Quelle bekannt.");
        if (r.manualOnly() || r.url().isEmpty()) throw new IllegalArgumentException(name + ": " + (r.hint().isEmpty() ? "nur auf der Anbieterseite erhältlich" : r.hint()) + ".");
        if (r.source().equals("geysermc")) {
            Bukkit.getScheduler().runTask(plugin, () -> { try { plugin.appCrossplayAction("crossplay.update", Map.of(), actor); } catch (RuntimeException e) { plugin.getLogger().warning("Geyser-Update: " + e.getMessage()); } });
            row.put("status", "staged"); row.put("staged", r.version());
            return row;
        }
        Path part = download(r.url(), r.algorithm(), r.checksum(), name);
        try {
            Map<String, Object> next = AppPluginFiles.descriptor(part);
            if (!name.equals(next.get("name"))) throw new IOException(name + ": Die Datei enthält ein anderes Plugin (" + next.get("name") + "). Bitte die Quelle prüfen.");
            Map<String, Object> current = files.identity(String.valueOf(row.get("filename")));
            String version = String.valueOf(next.get("version"));
            if (version.equals(current.get("version"))) {
                synchronized (state) { state.set("plugins." + key(name) + ".settled", version + "|" + r.version()); save(); }
                row.put("status", "current"); row.put("importance", "none");
                throw new IllegalArgumentException(name + ": Die angebotene Datei hat dieselbe Version " + version + ". Als aktuell markiert.");
            }
            if (!next.get("main").equals(current.get("main"))) throw new IOException(name + ": Die Hauptklasse hat sich geändert. Dieses Update bitte bewusst von Hand einspielen: " + r.page());
            Map<String, Object> values = SimplexAdminSuite.appMap("filename", row.get("filename"), "expected", current.get("sha256"), "sha256", AppPluginFiles.hash(part), "name", name, "main", next.get("main"), "version", version);
            files.prepare(values);
            Map<String, Object> result;
            try (InputStream in = Files.newInputStream(part)) { result = files.stage(values, in); }
            row.put("status", "staged"); row.put("staged", version); row.put("stagedFile", result.get("filename")); row.remove("error");
            Bukkit.getScheduler().runTask(plugin, () -> plugin.suiteAudit(actor, "Plugin-Update vorgemerkt", name + " " + current.get("version") + " → " + version + " · " + r.source()));
            return row;
        } finally { Files.deleteIfExists(part); }
    }
    private boolean stageMany(List<String> names, String actor) {
        if (running() || names.isEmpty()) return false;
        job("download", "Updates werden geladen …", 0, names.size(), true);
        worker.execute(() -> {
            int ok = 0, i = 0; List<String> errors = new ArrayList<>();
            for (String name : names) {
                job("download", name + " wird geladen und geprüft …", i++, names.size(), true);
                try { stage(name, actor); ok++; }
                catch (Exception e) { String m = Objects.toString(e.getMessage(), e.getClass().getSimpleName()); errors.add(m); rows.stream().filter(r -> name.equals(r.get("name"))).forEach(r -> r.put("error", m)); }
            }
            Map<String, Object> done = SimplexAdminSuite.appMap("phase", errors.isEmpty() ? "done" : ok > 0 ? "partial" : "failed", "message", ok + " von " + names.size() + " Updates vorgemerkt. Aktiv nach dem nächsten Neustart.", "errors", errors, "done", ok, "total", names.size(), "running", false, "time", System.currentTimeMillis());
            job = done;
        });
        return true;
    }
    private String unstage(String name, String actor) throws Exception {
        Path update = files.updateDirectory(false); int removed = 0;
        if (Files.isDirectory(update, LinkOption.NOFOLLOW_LINKS)) try (var list = Files.list(update)) {
            for (Path p : list.filter(f -> f.getFileName().toString().endsWith(".jar") && Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)).toList()) {
                try { if (name.equals(AppPluginFiles.descriptor(p).get("name"))) { Files.delete(p); removed++; } } catch (IOException unreadable) { throw unreadable; } catch (Exception ignored) { }
            }
        }
        if (removed == 0) throw new IllegalArgumentException("Für dieses Plugin ist nichts vorgemerkt.");
        for (Map<String, Object> r : rows) if (name.equals(r.get("name"))) { r.remove("staged"); r.put("status", "update"); }
        plugin.suiteAudit(actor, "Vorgemerktes Update entfernt", name);
        return name + ": Vormerkung entfernt.";
    }

    // ------------------------------------------------------------------ Simplex files

    private Path serverRoot() { return plugin.getDataFolder().toPath().toAbsolutePath().getParent().getParent(); }
    private Path extensions() {
        for (String name : List.of("Geyser-Spigot", "Geyser-Paper", "Geyser")) { Path p = serverRoot().resolve("plugins").resolve(name).resolve("extensions"); if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) return p; }
        return null;
    }
    /** id → installed file and version; a component that is not installed is reported, never installed on its own. */
    private Map<String, Object[]> components() {
        Map<String, Object[]> out = new LinkedHashMap<>();
        out.put("suite", new Object[]{"Simplex Admin Suite", null, plugin.getDescription().getVersion()});
        Path launcher = serverRoot().resolve("SimplexStart.jar");
        if (Files.isRegularFile(launcher, LinkOption.NOFOLLOW_LINKS)) out.put("launcher", new Object[]{"SimplexStart", launcher, manifest(launcher)});
        Path ext = extensions();
        if (ext != null) try (var list = Files.list(ext)) {
            for (Path p : list.filter(f -> f.getFileName().toString().endsWith(".jar") && Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)).toList()) {
                String[] id = extension(p);
                if (id[0].equals("simplexsentinelbridge")) out.put("sentinel-bridge", new Object[]{"Sentinel-Brücke", p, id[1]});
                if (id[0].equals("simplexnamebridge")) out.put("name-bridge", new Object[]{"Namensbrücke", p, id[1]});
            }
        } catch (IOException ignored) { /* reported as missing */ }
        return out;
    }
    private static String manifest(Path jar) { try (var f = new java.util.jar.JarFile(jar.toFile())) { var m = f.getManifest(); return m == null ? "" : Objects.toString(m.getMainAttributes().getValue("Implementation-Version"), ""); } catch (IOException e) { return ""; } }
    static String[] extension(Path jar) {
        try (var f = new java.util.jar.JarFile(jar.toFile())) {
            var e = f.getJarEntry("extension.yml"); if (e == null || e.getSize() > 65536) return new String[]{"", ""};
            YamlConfiguration y = new YamlConfiguration();
            try (InputStream in = f.getInputStream(e)) { y.loadFromString(new String(in.readNBytes(65536), java.nio.charset.StandardCharsets.UTF_8)); }
            return new String[]{y.getString("id", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""), y.getString("version", "")};
        } catch (Exception e) { return new String[]{"", ""}; }
    }
    private Map<String, Object> selfStatus() throws Exception {
        Map<?, ?> release = PluginSources.map(json(RELEASES, null));
        Map<String, Map<?, ?>> assets = new HashMap<>();
        for (Object a : PluginSources.list(release.get("assets"))) assets.put(PluginSources.text(PluginSources.map(a), "name"), PluginSources.map(a));
        Map<?, ?> index = assets.get("update.json");
        Map<?, ?> manifest = index == null ? Map.of() : PluginSources.map(json(PluginSources.text(index, "browser_download_url"), null));
        Map<?, ?> offered = PluginSources.map(manifest.get("components"));
        List<Object> items = new ArrayList<>(); boolean any = false;
        for (var e : components().entrySet()) {
            Map<?, ?> o = PluginSources.map(offered.get(e.getKey())); String latest = PluginSources.text(o, "version"), current = String.valueOf(e.getValue()[2]);
            Map<?, ?> asset = assets.getOrDefault(PluginSources.text(o, "file"), Map.of());
            boolean newer = !latest.isEmpty() && UpdateLogic.compare(latest, current) > 0 && !asset.isEmpty() && PluginSources.text(o, "sha256").matches("[0-9a-f]{64}");
            any |= newer;
            items.add(SimplexAdminSuite.appMap("id", e.getKey(), "name", e.getValue()[0], "installed", current, "latest", latest, "newer", newer, "staged", state.getString("self." + e.getKey() + ".staged", "").equals(latest) && newer,
                "url", PluginSources.text(asset, "browser_download_url"), "sha256", PluginSources.text(o, "sha256")));
        }
        Map<?, ?> app = PluginSources.map(manifest.get("app"));
        return SimplexAdminSuite.appMap("available", any, "version", PluginSources.text(PluginSources.map(offered.get("suite")), "version"), "items", items, "page", PluginSources.text(release, "html_url"), "changelog", PluginSources.text(release, "body"),
            "published", PluginSources.text(release, "published_at"), "app", SimplexAdminSuite.appMap("version", PluginSources.text(app, "version"), "minimum", PluginSources.text(app, "minimum")));
    }
    /** Suite JAR through Paper's update folder; launcher and bridges by a verified, atomic file swap with backup. */
    private String installSelf(String actor, Set<String> wanted) throws Exception {
        List<String> done = new ArrayList<>();
        Map<String, Object[]> components = components();
        for (Object o : PluginSources.list(self.get("items"))) {
            Map<?, ?> item = PluginSources.map(o); String id = PluginSources.text(item, "id"), version = PluginSources.text(item, "latest");
            if (!Boolean.TRUE.equals(item.get("newer")) || !wanted.isEmpty() && !wanted.contains(id) || state.getString("self." + id + ".staged", "").equals(version)) continue;
            Path part = download(PluginSources.text(item, "url"), "SHA-256", PluginSources.text(item, "sha256"), PluginSources.text(item, "name"));
            try {
                if (id.equals("suite")) {
                    Map<String, Object> next = AppPluginFiles.descriptor(part);
                    if (!plugin.getName().equals(next.get("name"))) throw new IOException("Die Datei ist nicht die Admin Suite.");
                    String filename = "";
                    for (Object f : (List<?>) files.overview(Map.of()).get("items")) if (plugin.getName().equals(PluginSources.map(f).get("name"))) filename = PluginSources.text(PluginSources.map(f), "filename");
                    Map<String, Object> current = files.identity(filename);
                    Map<String, Object> values = SimplexAdminSuite.appMap("filename", filename, "expected", current.get("sha256"), "sha256", item.get("sha256"), "name", next.get("name"), "main", next.get("main"), "version", next.get("version"));
                    files.prepare(values);
                    try (InputStream in = Files.newInputStream(part)) { files.stage(values, in); }
                } else {
                    Path target = (Path) components.get(id)[1];
                    if (id.equals("launcher") ? !manifest(part).equals(version) : !extension(part)[1].equals(version)) throw new IOException(item.get("name") + ": Version in der Datei stimmt nicht.");
                    Path backups = folder.resolve("backups"); Files.createDirectories(backups);
                    Files.copy(target, backups.resolve(id + "-" + components.get(id)[2] + ".jar"), StandardCopyOption.REPLACE_EXISTING);
                    Path fresh = target.resolveSibling("." + id + ".simplex-new"); Files.copy(part, fresh, StandardCopyOption.REPLACE_EXISTING);
                    // The old name stays, so there is never a second copy of the same extension.
                    try { Files.move(fresh, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                    catch (AtomicMoveNotSupportedException e) { Files.move(fresh, target, StandardCopyOption.REPLACE_EXISTING); }
                    if (!AppPluginFiles.hash(target).equals(item.get("sha256"))) { Files.copy(backups.resolve(id + "-" + components.get(id)[2] + ".jar"), target, StandardCopyOption.REPLACE_EXISTING); throw new IOException(item.get("name") + ": Austausch nicht bestätigt, alte Datei wiederhergestellt."); }
                }
                synchronized (state) { state.set("self." + id + ".staged", version); save(); }
                done.add(item.get("name") + " " + version);
            } finally { Files.deleteIfExists(part); }
        }
        if (done.isEmpty()) throw new IllegalArgumentException("Keine neuen Simplex-Dateien verfügbar.");
        self = selfStatus();
        String text = String.join(", ", done);
        Bukkit.getScheduler().runTask(plugin, () -> plugin.suiteAudit(actor, "Simplex-Update vorgemerkt", text));
        return text + " bereit. Aktiv nach dem nächsten Neustart.";
    }

    private void save() { try { Path tmp = stateFile.resolveSibling("state.yml.tmp"); Files.writeString(tmp, state.saveToString()); Files.move(tmp, stateFile, StandardCopyOption.REPLACE_EXISTING); } catch (IOException e) { plugin.getLogger().warning("Update-Zentrale: " + e.getMessage()); } }

    // ------------------------------------------------------------------ command and in-game menu

    void command(CommandSender sender, String[] args) {
        if (!mayManage(sender)) { sender.sendMessage(plugin.prefix() + "Dir fehlt das Recht für Updates."); return; }
        String op = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (op.equals("check") || op.equals("prüfen")) { sender.sendMessage(plugin.prefix() + (check(sender.getName(), false) ? "Updates werden geprüft …" : "Es läuft bereits eine Prüfung.")); return; }
        if (op.equals("all") || op.equals("alle")) { sender.sendMessage(plugin.prefix() + (stageMany(safe(), sender.getName()) ? "Sichere Updates werden vorgemerkt." : "Keine sicheren Updates offen oder eine Prüfung läuft.")); return; }
        if (op.equals("simplex")) { runSelf(sender.getName(), Set.of(), sender); return; }
        if (sender instanceof Player p) { menu(p); return; }
        sender.sendMessage("Updates · " + job.get("message") + (checkedAt == 0 ? "" : " · geprüft " + plugin.time(checkedAt)));
        for (Map<String, Object> r : rows) if ("update".equals(r.get("status")) || "staged".equals(r.get("status"))) sender.sendMessage("  " + r.get("name") + " " + r.get("version") + " → " + r.get("latest") + " · " + ("staged".equals(r.get("status")) ? "vorgemerkt" : label(r)) + " · " + r.get("source"));
        if (Boolean.TRUE.equals(self.get("available"))) sender.sendMessage("  Simplex " + self.get("version") + " verfügbar: /sas updates simplex");
        sender.sendMessage("  /sas updates check | all | simplex");
    }
    private static String label(Map<String, Object> r) { return switch (String.valueOf(r.get("importance"))) { case "critical" -> "sicherheitsrelevant"; case "important" -> "wichtig"; case "major" -> "großer Versionssprung"; default -> "Update"; }; }
    private List<String> safe() { return rows.stream().filter(r -> "update".equals(r.get("status")) && Boolean.TRUE.equals(r.get("automatic"))).map(r -> String.valueOf(r.get("name"))).toList(); }
    private void runSelf(String actor, Set<String> ids, CommandSender feedback) {
        if (running()) { if (feedback != null) feedback.sendMessage(plugin.prefix() + "Es läuft bereits ein Vorgang."); return; }
        job("download", "Simplex-Dateien werden geladen …", 0, 1, true);
        worker.execute(() -> {
            String text; boolean ok = true;
            try { if (self.isEmpty()) self = selfStatus(); text = installSelf(actor, ids); } catch (Exception e) { ok = false; text = Objects.toString(e.getMessage(), e.getClass().getSimpleName()); }
            job(ok ? "done" : "failed", text, ok ? 1 : 0, 1, false);
            String message = text; if (feedback != null) Bukkit.getScheduler().runTask(plugin, () -> feedback.sendMessage(plugin.prefix() + message));
        });
    }
    private void menu(Player p) {
        if (!mayManage(p) || !plugin.adminSessionUsable(p)) return;
        List<AdminUpdateMenu.Button> b = new ArrayList<>();
        b.add(new AdminUpdateMenu.Button("Jetzt prüfen", String.valueOf(job.get("message")), Material.SPYGLASS, () -> { check(p.getName(), false); p.sendMessage(plugin.prefix() + "Prüfung gestartet. Danach /sas updates erneut öffnen."); }));
        if (Boolean.TRUE.equals(self.get("available"))) b.add(new AdminUpdateMenu.Button("Simplex " + self.get("version"), "Suite und zugehörige JARs vormerken", Material.NETHER_STAR, () -> runSelf(p.getName(), Set.of(), p)));
        if (!safe().isEmpty()) b.add(new AdminUpdateMenu.Button("Alle sicheren Updates vormerken", safe().size() + " geprüfte Updates ohne großen Versionssprung", Material.EMERALD, () -> { stageMany(safe(), p.getName()); p.sendMessage(plugin.prefix() + "Updates werden geladen."); }));
        for (Map<String, Object> r : rows) if ("update".equals(r.get("status"))) b.add(new AdminUpdateMenu.Button(String.valueOf(r.get("name")), r.get("version") + " → " + r.get("latest") + " • " + label(r) + " • " + r.get("source"),
            "critical".equals(r.get("importance")) ? Material.REDSTONE_BLOCK : Material.PAPER, () -> { stageMany(List.of(String.valueOf(r.get("name"))), p.getName()); p.sendMessage(plugin.prefix() + r.get("name") + " wird geladen und geprüft."); }));
        b.add(new AdminUpdateMenu.Button("Zurück", "Adminmenü", Material.ARROW, () -> plugin.unifiedMenu.open(p)));
        plugin.adminUpdate.show(p, "Updates", b, 0);
    }

    // ------------------------------------------------------------------ API

    private Map<String, Object> data(boolean manage) {
        return SimplexAdminSuite.appMap("items", rows, "libraries", libraries, "self", self, "job", job, "checkedAt", checkedAt, "minecraft", Bukkit.getMinecraftVersion(), "sourceErrors", sourceErrors, "manage", manage,
            "summary", summary(), "safe", safe().size(), "settings", SimplexAdminSuite.appMap("enabled", enabled(), "mode", mode(), "includePrerelease", includePrerelease(), "intervalHours", plugin.getConfig().getInt("plugin-updates.interval-hours", 24),
                "notifyIngame", plugin.getConfig().getBoolean("plugin-updates.notify-ingame", true), "selfAutomatic", plugin.getConfig().getBoolean("plugin-updates.self.automatic", false)));
    }
    boolean route(AppApiManager api, HttpExchange x, AppApiSecurity.Key key, String path, String method, long rev) throws Exception {
        if (!path.equals("/v1/plugin-updates")) return false;
        api.requirePermission(key, VIEW);
        boolean manage = api.allows(key, MANAGE) && AppApiSecurity.permitted(key, "full");
        if (method.equals("GET")) {
            if ("true".equals(AppApiManager.query(x.getRequestURI()).get("job"))) AppApiManager.send(x, 200, SimplexAdminSuite.appMap("job", job));
            else AppApiManager.send(x, 200, data(manage));
            return true;
        }
        if (!method.equals("POST")) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
        Map<String, Object> body = AppApiManager.body(x, 32_768);
        String op = String.valueOf(body.getOrDefault("operation", "")), actor = api.actorName(key), name = String.valueOf(body.getOrDefault("plugin", ""));
        if (!op.equals("check") && !manage) throw new AppApiManager.ApiError(403, "Updates vormerken benötigt " + MANAGE + " und Vollzugriff.");
        if (!op.equals("check") && !Boolean.TRUE.equals(body.get("confirmed"))) throw new IllegalArgumentException("Bestätigung fehlt");
        Object result = switch (op) {
            case "check" -> { boolean ok = api.onMain(rev, () -> check(actor, false)); yield SimplexAdminSuite.appMap("notice", ok ? "Prüfung gestartet." : "Es läuft bereits eine Prüfung.", "job", job); }
            case "stage" -> {
                List<String> names = PluginSources.strings(body.get("plugins")); if (names.size() > 200) throw new IllegalArgumentException("Zu viele Plugins");
                if (names.stream().anyMatch(n -> rows.stream().noneMatch(r -> n.equals(r.get("name"))))) throw new IllegalArgumentException("Plugin nicht in der Liste. Bitte neu prüfen.");
                if (!stageMany(names, actor)) throw new IllegalStateException("Es läuft bereits ein Vorgang.");
                yield SimplexAdminSuite.appMap("notice", "Download gestartet.", "job", job);
            }
            case "stage-safe" -> { if (!stageMany(safe(), actor)) throw new IllegalStateException("Keine sicheren Updates offen oder ein Vorgang läuft."); yield SimplexAdminSuite.appMap("notice", "Download gestartet.", "job", job); }
            case "unstage" -> { String text = api.onMain(rev, () -> unstage(name, actor)); yield SimplexAdminSuite.appMap("notice", text); }
            case "ignore" -> { set(name, "ignored", Boolean.TRUE.equals(body.get("enabled")) ? true : null); yield SimplexAdminSuite.appMap("notice", Boolean.TRUE.equals(body.get("enabled")) ? "Updates für " + name + " werden nicht mehr gemeldet." : name + " wird wieder geprüft."); }
            case "link" -> {
                String link = String.valueOf(body.getOrDefault("link", "")).strip(); String[] parsed = PluginSources.parseLink(link);
                if (!link.isEmpty() && parsed == null) throw new IllegalArgumentException("Link zu Modrinth, Hangar, SpigotMC oder GitHub eingeben.");
                set(name, "link", parsed == null ? null : parsed[0] + ":" + parsed[1]);
                api.onMain(rev, () -> check(actor, false));
                yield SimplexAdminSuite.appMap("notice", parsed == null ? "Quelle wird wieder automatisch gesucht." : "Quelle gespeichert. Prüfung läuft.", "job", job);
            }
            case "self" -> { if (running()) throw new IllegalStateException("Es läuft bereits ein Vorgang."); runSelf(actor, new HashSet<>(PluginSources.strings(body.get("components"))), null); yield SimplexAdminSuite.appMap("notice", "Simplex-Dateien werden geladen.", "job", job); }
            case "restart" -> {
                int seconds = body.get("seconds") instanceof Number n ? n.intValue() : 60;
                if (!api.onMain(rev, () -> plugin.updateRestart(actor, seconds, "Updates"))) throw new IllegalStateException("Es läuft bereits ein Neustart.");
                yield SimplexAdminSuite.appMap("notice", "Neustart in " + seconds + " Sekunden geplant.");
            }
            case "settings" -> api.onMain(rev, () -> settings(actor, body));
            default -> throw new IllegalArgumentException("Unbekannte Aktion");
        };
        AppApiManager.send(x, 200, result);
        return true;
    }
    private void set(String name, String field, Object value) {
        if (rows.stream().noneMatch(r -> name.equals(r.get("name")))) throw new IllegalArgumentException("Plugin nicht gefunden.");
        synchronized (state) { state.set("plugins." + key(name) + "." + field, value); save(); }
        for (Map<String, Object> r : rows) if (name.equals(r.get("name")) && field.equals("ignored")) { r.put("ignored", value != null); r.put("status", value != null ? "current" : "NONE".equals(r.get("step")) ? "current" : "no".equals(r.get("fits")) ? "incompatible" : "update"); }
    }
    private Object settings(String actor, Map<String, Object> body) {
        var c = plugin.getConfig();
        if (body.get("enabled") instanceof Boolean v) c.set("plugin-updates.enabled", v);
        if (body.get("mode") instanceof String v) { if (!Set.of("notify", "stage").contains(v)) throw new IllegalArgumentException("Unbekannter Modus"); c.set("plugin-updates.mode", v); }
        if (body.get("includePrerelease") instanceof Boolean v) c.set("plugin-updates.include-prerelease", v);
        if (body.get("notifyIngame") instanceof Boolean v) c.set("plugin-updates.notify-ingame", v);
        if (body.get("selfAutomatic") instanceof Boolean v) c.set("plugin-updates.self.automatic", v);
        if (body.get("intervalHours") instanceof Number v) c.set("plugin-updates.interval-hours", Math.max(6, Math.min(168, v.intValue())));
        plugin.saveConfig(); plugin.suiteAudit(actor, "Update-Zentrale eingestellt", "Modus " + mode() + " · Simplex automatisch " + c.getBoolean("plugin-updates.self.automatic", false));
        return SimplexAdminSuite.appMap("notice", "Einstellungen gespeichert.");
    }
}
