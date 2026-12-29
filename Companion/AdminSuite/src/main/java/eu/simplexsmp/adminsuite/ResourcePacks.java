package eu.simplexsmp.adminsuite;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/**
 * 11.0.0: resource packs for Java and Bedrock in one place. Java packs are offered over plain HTTP (website port,
 * then an own port) and, when that is blocked and the main admin agreed, over an external file host. The first
 * route that really works for players is kept. Bedrock packs go through the Sentinel bridge (new on every rejoin)
 * or, without it, through Geyser's own pack folder (new after a restart).
 */
final class ResourcePacks implements Listener {
    static final String FEATURE = "resource-packs-v1", VIEW = "data.resource-packs", MANAGE = "resource-packs.manage";
    private static final List<String> ROUTES = List.of("website", "port", "external", "manual");
    static final class Pack {
        String id, type, name, file, sha1, title = "", description = "", version = "", uuid = "", manualUrl = "", externalUrl = "", externalHost = "", prompt = "", promptEN = "";
        long size, created, updated; int order; boolean enabled, required;
    }
    private final SimplexAdminSuite plugin;
    private final Path folder;
    private final LinkedHashMap<String, Pack> packs = new LinkedHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "SimplexAdminSuite-Packs"); t.setDaemon(true); return t; });
    private final Map<UUID, Map<String, String>> playerStatus = new ConcurrentHashMap<>();
    private final Map<String, int[]> routeResult = new ConcurrentHashMap<>();
    private final Map<UUID, Set<String>> tried = new ConcurrentHashMap<>();
    private HttpServer server; private ExecutorService pool;
    private volatile String portStatus = "Aus", preferred = "", externalStatus = "";

    ResourcePacks(SimplexAdminSuite plugin) throws Exception {
        this.plugin = plugin; folder = plugin.getDataFolder().toPath().resolve("resource-packs");
        Files.createDirectories(folder.resolve("files")); load();
    }

    // ------------------------------------------------------------------ storage

    private synchronized void load() throws Exception {
        Path f = folder.resolve("packs.yml"); if (!Files.isRegularFile(f)) return;
        YamlConfiguration y = new YamlConfiguration(); y.load(f.toFile()); preferred = y.getString("preferred-route", "");
        var section = y.getConfigurationSection("packs"); if (section == null) return;
        for (String id : section.getKeys(false)) {
            var s = section.getConfigurationSection(id); if (s == null) continue;
            Pack p = new Pack(); p.id = id; p.type = s.getString("type", "java"); p.name = s.getString("name", id); p.file = s.getString("file", ""); p.sha1 = s.getString("sha1", ""); p.title = s.getString("title", ""); p.description = s.getString("description", ""); p.version = s.getString("version", ""); p.uuid = s.getString("uuid", "");
            p.manualUrl = s.getString("manual-url", ""); p.externalUrl = s.getString("external-url", ""); p.externalHost = s.getString("external-host", ""); p.prompt = s.getString("prompt", ""); p.promptEN = s.getString("prompt-en", ""); p.size = s.getLong("size"); p.created = s.getLong("created"); p.updated = s.getLong("updated"); p.order = s.getInt("order"); p.enabled = s.getBoolean("enabled"); p.required = s.getBoolean("required");
            packs.put(id, p);
        }
        sort();
    }
    private synchronized void save() throws IOException {
        YamlConfiguration y = new YamlConfiguration(); y.set("preferred-route", preferred);
        for (Pack p : packs.values()) {
            String k = "packs." + p.id + "."; y.set(k + "type", p.type); y.set(k + "name", p.name); y.set(k + "file", p.file); y.set(k + "sha1", p.sha1); y.set(k + "title", p.title); y.set(k + "description", p.description); y.set(k + "version", p.version); y.set(k + "uuid", p.uuid);
            y.set(k + "manual-url", p.manualUrl); y.set(k + "external-url", p.externalUrl); y.set(k + "external-host", p.externalHost); y.set(k + "prompt", p.prompt); y.set(k + "prompt-en", p.promptEN); y.set(k + "size", p.size); y.set(k + "created", p.created); y.set(k + "updated", p.updated); y.set(k + "order", p.order); y.set(k + "enabled", p.enabled); y.set(k + "required", p.required);
        }
        Path f = folder.resolve("packs.yml"), tmp = folder.resolve("packs.yml.tmp"); Files.writeString(tmp, y.saveToString()); Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
    }
    private void sort() { List<Pack> l = new ArrayList<>(packs.values()); l.sort(Comparator.comparingInt((Pack p) -> p.order).thenComparing(p -> p.name.toLowerCase(Locale.ROOT))); packs.clear(); for (Pack p : l) packs.put(p.id, p); }
    private Path path(Pack p) { return folder.resolve("files").resolve(p.file); }
    private synchronized Pack pack(String id) { Pack p = packs.get(id); if (p == null) throw new AppApiManager.ApiError(404, "Ressourcenpaket nicht gefunden."); return p; }
    private synchronized List<Pack> active(String type) { return packs.values().stream().filter(p -> p.enabled && p.type.equals(type)).toList(); }

    // ------------------------------------------------------------------ delivery routes

    void start() { startPort(); try { syncBedrock(); } catch (IOException e) { plugin.getLogger().warning("Bedrock-Pakete: " + e.getMessage()); } }
    void stop() { worker.shutdownNow(); stopPort(); }
    private int port() { return plugin.getConfig().getInt("resource-packs.port", 0); }
    private void stopPort() { if (server != null) server.stop(0); if (pool != null) pool.shutdownNow(); server = null; pool = null; }
    private void startPort() {
        stopPort(); int port = port();
        if (port <= 0) { portStatus = "Aus"; return; }
        try {
            if (port < 1024 || port > 65535 || port == Bukkit.getPort() || port == plugin.getConfig().getInt("app-api.port", 39093)) throw new IOException("Port ist belegt oder ungültig");
            HttpServer s = HttpServer.create(new InetSocketAddress(plugin.getConfig().getString("resource-packs.bind", "0.0.0.0"), port), 32);
            pool = new ThreadPoolExecutor(2, 8, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64), r -> { Thread t = new Thread(r, "SimplexAdminSuite-PackHttp"); t.setDaemon(true); return t; }, new ThreadPoolExecutor.AbortPolicy());
            s.setExecutor(pool); s.createContext("/", x -> { try { if (!serve(x)) { x.sendResponseHeaders(404, -1); } } finally { x.close(); } });
            s.start(); server = s; portStatus = "Bereit · Port " + port;
        } catch (Exception e) { stopPort(); portStatus = "Nicht aktiv: " + e.getMessage(); plugin.getLogger().warning("Ressourcenpaket-Port: " + e.getMessage()); }
    }
    /** Shared by the own port and the public website. Only active packs, addressed by their checksum. */
    boolean serve(HttpExchange x) throws IOException {
        String p = x.getRequestURI().getPath();
        if (!p.matches("/packs/[0-9a-f]{40}\\.zip") || !Set.of("GET", "HEAD").contains(x.getRequestMethod())) return false;
        String sha = p.substring(7, 47); Pack found = active("java").stream().filter(k -> k.sha1.equals(sha)).findFirst().orElse(null);
        if (found == null || !Files.isRegularFile(path(found))) return false;
        long size = Files.size(path(found));
        x.getResponseHeaders().set("Content-Type", "application/zip"); x.getResponseHeaders().set("Cache-Control", "public, max-age=31536000, immutable"); x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        if (x.getRequestMethod().equals("HEAD")) { x.getResponseHeaders().set("Content-Length", Long.toString(size)); x.sendResponseHeaders(200, -1); return true; }
        x.sendResponseHeaders(200, size);
        try (InputStream in = Files.newInputStream(path(found)); OutputStream out = x.getResponseBody()) { in.transferTo(out); }
        return true;
    }
    private String host() {
        String h = plugin.getConfig().getString("resource-packs.public-host", "").trim();
        if (h.isEmpty()) h = plugin.getConfig().getString("app-api.public-address", "").trim().replaceFirst("^https?://", "").replaceFirst("/.*$", "").replaceFirst(":[0-9]+$", "");
        if (h.isEmpty()) { String env = System.getenv("SERVER_IP"); h = env == null || env.isBlank() || env.equals("0.0.0.0") ? "" : env.trim(); }
        if (h.isEmpty() && !Bukkit.getIp().isBlank() && !Bukkit.getIp().equals("0.0.0.0")) h = Bukkit.getIp();
        return h.matches("[A-Za-z0-9.-]{1,253}|\\[[0-9a-fA-F:]+]") ? h : "";
    }
    private String url(Pack p, String route) {
        return switch (route) {
            case "website" -> {
                if (plugin.website == null || !plugin.website.running()) yield "";
                String base = plugin.getConfig().getString("website.public-url", "").trim().replaceAll("/+$", "");
                if (base.isEmpty()) { if (host().isEmpty()) yield ""; base = "http://" + host() + ":" + plugin.getConfig().getInt("website.port", 8080); }
                yield base + "/packs/" + p.sha1 + ".zip";
            }
            case "port" -> server == null || host().isEmpty() ? "" : "http://" + host() + ":" + port() + "/packs/" + p.sha1 + ".zip";
            case "external" -> external() ? p.externalUrl : "";
            default -> p.manualUrl;
        };
    }
    private boolean external() { return plugin.getConfig().getBoolean("resource-packs.external-hosts", false); }
    private String route(Pack p, Set<String> exclude) {
        List<String> order = new ArrayList<>(ROUTES); String fixed = plugin.getConfig().getString("resource-packs.route", "auto");
        if (ROUTES.contains(fixed)) { order.remove(fixed); order.add(0, fixed); } else if (ROUTES.contains(preferred)) { order.remove(preferred); order.add(0, preferred); }
        for (String r : order) if (!exclude.contains(r) && !url(p, r).isEmpty()) return r;
        return "";
    }

    // ------------------------------------------------------------------ Java players

    @EventHandler(priority = EventPriority.MONITOR) public void join(PlayerJoinEvent e) {
        Player p = e.getPlayer(); playerStatus.remove(p.getUniqueId()); tried.remove(p.getUniqueId());
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) send(p, active("java"), Set.of()); }, 30L);
    }
    @EventHandler public void quit(PlayerQuitEvent e) { playerStatus.remove(e.getPlayer().getUniqueId()); tried.remove(e.getPlayer().getUniqueId()); }

    private int send(Player p, List<Pack> list, Set<String> exclude) {
        if (plugin.isBedrockClient(p)) return 0;
        int sent = 0; boolean de = plugin.playerText(p, "de", "en").equals("de");
        for (Pack pack : list) {
            String route = route(pack, exclude), url = route.isEmpty() ? "" : url(pack, route);
            if (url.isEmpty()) { status(p, pack.id, "no-route", ""); continue; }
            String prompt = RestartBar.pick(de, pack.prompt, pack.promptEN);
            try { p.addResourcePack(UUID.fromString(pack.id), url, HexFormat.of().parseHex(pack.sha1), prompt.isEmpty() ? null : prompt, pack.required); status(p, pack.id, "sent", route); sent++; }
            catch (RuntimeException e) { status(p, pack.id, "failed", route); }
        }
        return sent;
    }
    private void status(Player p, String pack, String state, String route) { playerStatus.computeIfAbsent(p.getUniqueId(), k -> new ConcurrentHashMap<>()).put(pack, state + "|" + route); }

    @EventHandler(priority = EventPriority.MONITOR) public void answer(PlayerResourcePackStatusEvent e) {
        Pack pack; synchronized (this) { pack = packs.get(e.getID().toString()); }
        if (pack == null) return;
        Player p = e.getPlayer(); String before = playerStatus.getOrDefault(p.getUniqueId(), Map.of()).getOrDefault(pack.id, "|"), route = before.substring(before.indexOf('|') + 1);
        String state = switch (e.getStatus()) { case SUCCESSFULLY_LOADED -> "loaded"; case DECLINED -> "declined"; case ACCEPTED -> "accepted"; case DOWNLOADED -> "downloaded"; case FAILED_DOWNLOAD, INVALID_URL -> "download-failed"; case FAILED_RELOAD -> "reload-failed"; case DISCARDED -> "discarded"; };
        status(p, pack.id, state, route);
        if (route.isEmpty()) return;
        int[] n = routeResult.computeIfAbsent(route, k -> new int[2]);
        if (state.equals("loaded")) { n[0]++; if (!route.equals(preferred) && plugin.getConfig().getString("resource-packs.route", "auto").equals("auto")) { preferred = route; saveQuietly(); } }
        if (state.equals("download-failed")) {
            n[1]++;
            Set<String> t = tried.computeIfAbsent(p.getUniqueId(), k -> ConcurrentHashMap.newKeySet()); t.add(pack.id + "|" + route);
            Set<String> exclude = new HashSet<>(); for (String r : ROUTES) if (t.contains(pack.id + "|" + r)) exclude.add(r);
            // The next route is tried at once, so a blocked port costs the player a moment and not the whole session.
            if (!route(pack, exclude).isEmpty()) Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) send(p, List.of(pack), exclude); }, 20L);
        }
    }
    private void saveQuietly() { try { save(); } catch (IOException e) { plugin.getLogger().warning("Ressourcenpakete: " + e.getMessage()); } }

    private int push(Collection<? extends Player> targets) { tried.clear(); int n = 0; for (Player p : targets) if (send(p, active("java"), Set.of()) > 0) n++; return n; }
    private void remove(Pack pack) { if (pack.type.equals("java")) for (Player p : Bukkit.getOnlinePlayers()) if (!plugin.isBedrockClient(p)) try { p.removeResourcePack(UUID.fromString(pack.id)); } catch (RuntimeException ignored) { } }

    // ------------------------------------------------------------------ Bedrock through the bridge or Geyser

    private Path geyser() { for (String n : List.of("Geyser-Spigot", "Geyser-Paper", "Geyser")) { Path p = plugin.getDataFolder().toPath().toAbsolutePath().getParent().resolve(n); if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) return p; } return null; }
    /** The bridge writes this file after it registered its pack listener; without it the classic folder is used. */
    private Properties bridge() {
        Properties p = new Properties(); Path g = geyser(); if (g == null) return p;
        Path f = g.resolve("extensions/simplexsentinelbridge/packs/status.properties");
        if (Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)) try (Reader r = Files.newBufferedReader(f)) { p.load(r); } catch (IOException ignored) { }
        return p;
    }
    private boolean bridgeReady() { Properties p = bridge(); try { return Long.parseLong(p.getProperty("heartbeat", "0")) > System.currentTimeMillis() - 180_000 && "true".equals(p.getProperty("ready")); } catch (NumberFormatException e) { return false; } }
    private synchronized String syncBedrock() throws IOException {
        Path g = geyser(); if (g == null) return "Geyser ist nicht installiert.";
        Path live = g.resolve("extensions/simplexsentinelbridge/packs"), classic = g.resolve("packs");
        boolean useBridge = Files.isDirectory(live, LinkOption.NOFOLLOW_LINKS);
        Path target = useBridge ? live : classic; Files.createDirectories(target);
        Set<String> wanted = new HashSet<>();
        for (Pack p : packs.values()) if (p.enabled && p.type.equals("bedrock")) {
            String name = "simplex-" + String.format("%03d", Math.max(0, Math.min(999, p.order))) + "-" + p.id + ".mcpack"; wanted.add(name);
            Path out = target.resolve(name);
            if (Files.isRegularFile(out) && Files.size(out) == p.size && sha1(out).equals(p.sha1)) continue;
            Path tmp = target.resolve("." + name + ".tmp"); Files.copy(path(p), tmp, StandardCopyOption.REPLACE_EXISTING); Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
        }
        // Only files written by the suite are ever removed; packs an admin placed there stay.
        for (Path dir : List.of(live, classic)) if (Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) try (var files = Files.list(dir)) {
            for (Path f : files.filter(f -> f.getFileName().toString().matches("simplex-[0-9]{3}-[0-9a-f-]{36}\\.mcpack")).toList()) if (!dir.equals(target) || !wanted.contains(f.getFileName().toString())) Files.deleteIfExists(f);
        }
        return useBridge ? "Bedrock-Spieler laden das Paket beim nächsten Beitritt." : "Bedrock-Pakete werden nach dem nächsten Serverneustart aktiv.";
    }

    // ------------------------------------------------------------------ external hosts (opt-in)

    /** Uploads are public. The result is downloaded again and compared, so a changed file never reaches players. */
    private void upload(Pack p) throws Exception {
        List<String> errors = new ArrayList<>();
        for (String host : List.of("catbox", "0x0")) {
            externalStatus = p.name + " wird zu " + (host.equals("catbox") ? "catbox.moe" : "0x0.st") + " geladen …";
            try {
                String url = host.equals("catbox") ? multipart("https://catbox.moe/user/api.php", Map.of("reqtype", "fileupload"), "fileToUpload", p) : multipart("https://0x0.st", Map.of(), "file", p);
                if (!url.matches(host.equals("catbox") ? "https://files\\.catbox\\.moe/[A-Za-z0-9._-]+" : "https://0x0\\.st/[A-Za-z0-9._/-]+")) throw new IOException("unerwartete Antwort");
                if (!remoteSha1(url).equals(p.sha1)) throw new IOException("Kontrolldownload stimmt nicht überein");
                synchronized (this) { p.externalUrl = url; p.externalHost = host; save(); }
                externalStatus = p.name + " ist über " + (host.equals("catbox") ? "catbox.moe" : "0x0.st") + " erreichbar."; return;
            } catch (Exception e) { errors.add(host + ": " + e.getMessage()); }
        }
        externalStatus = "Externer Upload nicht möglich (" + String.join(" · ", errors) + ").";
        throw new IOException(externalStatus);
    }
    private String multipart(String url, Map<String, String> fields, String fileField, Pack p) throws Exception {
        String boundary = "simplex" + UUID.randomUUID().toString().replace("-", ""); StringBuilder head = new StringBuilder();
        fields.forEach((k, v) -> head.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"").append(k).append("\"\r\n\r\n").append(v).append("\r\n"));
        head.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"").append(fileField).append("\"; filename=\"pack.zip\"\r\nContent-Type: application/zip\r\n\r\n");
        var body = HttpRequest.BodyPublishers.concat(HttpRequest.BodyPublishers.ofString(head.toString()), HttpRequest.BodyPublishers.ofFile(path(p)), HttpRequest.BodyPublishers.ofString("\r\n--" + boundary + "--\r\n"));
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(8)).header("User-Agent", "SimplexAdminSuite/" + plugin.getDescription().getVersion()).header("Content-Type", "multipart/form-data; boundary=" + boundary).POST(body).build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() / 100 != 2) throw new IOException("HTTP " + r.statusCode());
        return r.body().strip();
    }
    private String remoteSha1(String url) throws Exception {
        HttpResponse<InputStream> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(8)).header("User-Agent", "SimplexAdminSuite/" + plugin.getDescription().getVersion()).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = r.body()) {
            if (r.statusCode() != 200) throw new IOException("HTTP " + r.statusCode());
            MessageDigest d = MessageDigest.getInstance("SHA-1"); byte[] b = new byte[65536]; long size = 0; int n;
            while ((n = in.read(b)) >= 0) { size += n; if (size > PackFiles.MAX) throw new IOException("Datei zu groß"); d.update(b, 0, n); }
            return HexFormat.of().formatHex(d.digest());
        }
    }
    static String sha1(Path f) throws IOException {
        try (InputStream in = Files.newInputStream(f)) { MessageDigest d = MessageDigest.getInstance("SHA-1"); byte[] b = new byte[65536]; int n; while ((n = in.read(b)) >= 0) d.update(b, 0, n); return HexFormat.of().formatHex(d.digest()); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
    }

    // ------------------------------------------------------------------ API

    private Pack store(InputStream in, String name, String replace) throws Exception {
        Path tmp = Files.createTempFile(folder, "upload-", ".part");
        try {
            long size = 0;
            try (OutputStream out = Files.newOutputStream(tmp)) { byte[] b = new byte[65536]; int n; while ((n = in.read(b)) >= 0) { size += n; if (size > PackFiles.MAX) throw new AppApiManager.ApiError(413, "Ein Ressourcenpaket darf höchstens 250 MB groß sein."); out.write(b, 0, n); } }
            return adopt(tmp, name, replace);
        } finally { Files.deleteIfExists(tmp); }
    }
    private synchronized Pack adopt(Path tmp, String name, String replace) throws Exception {
        PackFiles.Info info = PackFiles.inspect(tmp); String sha = sha1(tmp);
        Pack p = replace.isEmpty() ? new Pack() : pack(replace);
        if (!replace.isEmpty() && !p.type.equals(info.type())) throw new IllegalArgumentException("Dieses Paket ist für " + (info.type().equals("java") ? "Java" : "Bedrock") + ". Lade es als neues Paket hoch.");
        if (info.type().equals("bedrock")) {
            for (Pack o : packs.values()) if (o != p && o.uuid.equalsIgnoreCase(info.uuid())) throw new IllegalArgumentException("Dieselbe Paket-UUID nutzt schon: " + o.name);
            String manifest = !replace.isEmpty() && !p.sha1.equals(sha) && p.uuid.equalsIgnoreCase(info.uuid()) && p.version.equals(info.version()) ? PackFiles.bumped(tmp) : null;
            if (manifest != null) {
                Path fresh = Files.createTempFile(folder, "bump-", ".part");
                try { PackFiles.replaceText(tmp, fresh, "manifest.json", manifest); return adopt(fresh, name, replace); } finally { Files.deleteIfExists(fresh); }
            }
        }
        for (Pack o : packs.values()) if (o != p && o.sha1.equals(sha)) throw new IllegalArgumentException("Dieses Paket gibt es schon: " + o.name);
        if (replace.isEmpty()) { if (packs.size() >= 40) throw new IllegalArgumentException("Höchstens 40 Pakete."); p.id = UUID.randomUUID().toString(); p.created = System.currentTimeMillis(); p.order = packs.values().stream().mapToInt(k -> k.order).max().orElse(0) + 1; p.name = clean(name.isBlank() ? info.title().isBlank() ? "Neues Paket" : info.title() : name.replaceAll("(?i)\\.(zip|mcpack)$", ""), 80); }
        String file = p.id + "-" + sha.substring(0, 12) + (info.type().equals("java") ? ".zip" : ".mcpack");
        Files.copy(tmp, folder.resolve("files").resolve(file), StandardCopyOption.REPLACE_EXISTING);
        String old = p.file; p.file = file; p.type = info.type(); p.sha1 = sha; p.size = Files.size(tmp); p.title = info.title(); p.description = info.description(); p.version = info.version(); p.uuid = info.uuid(); p.updated = System.currentTimeMillis(); p.externalUrl = ""; p.externalHost = ""; if (old != null) p.manualUrl = "";
        packs.put(p.id, p); save();
        // The previous file stays as the one rollback copy.
        try (var files = Files.list(folder.resolve("files"))) { for (Path f : files.filter(f -> f.getFileName().toString().startsWith(p.id + "-")).toList()) if (!f.getFileName().toString().equals(file) && !f.getFileName().toString().equals(old)) Files.deleteIfExists(f); }
        return p;
    }
    private static String clean(String s, int max) { String t = s.replaceAll("[\\p{Cntrl}§]", " ").strip(); return t.length() > max ? t.substring(0, max) : t; }

    private synchronized Map<String, Object> data(boolean manage) {
        List<Object> items = new ArrayList<>(); Map<String, int[]> totals = new HashMap<>();
        for (var perPlayer : playerStatus.values()) for (var e : perPlayer.entrySet()) { String s = e.getValue().substring(0, e.getValue().indexOf('|')); int[] n = totals.computeIfAbsent(e.getKey(), k -> new int[3]); if (s.equals("loaded")) n[0]++; else if (Set.of("download-failed", "reload-failed", "failed", "no-route").contains(s)) n[1]++; else n[2]++; }
        for (Pack p : packs.values()) {
            int[] n = totals.getOrDefault(p.id, new int[3]); List<Object> routes = new ArrayList<>();
            if (p.type.equals("java")) for (String r : ROUTES) { String u = url(p, r); if (!u.isEmpty()) routes.add(SimplexAdminSuite.appMap("id", r, "url", u)); }
            items.add(SimplexAdminSuite.appMap("id", p.id, "type", p.type, "name", p.name, "title", p.title, "description", p.description, "version", p.version, "size", p.size, "sha1", p.sha1, "enabled", p.enabled, "required", p.required, "prompt", p.prompt, "promptEN", p.promptEN, "order", p.order,
                "manualUrl", p.manualUrl, "externalUrl", p.externalUrl, "updated", p.updated, "loaded", n[0], "failed", n[1], "waiting", n[2], "routes", routes, "route", p.type.equals("java") ? route(p, Set.of()) : bridgeReady() ? "bridge" : "geyser"));
        }
        List<Object> players = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) players.add(SimplexAdminSuite.appMap("id", p.getUniqueId().toString(), "name", p.getName(), "bedrock", plugin.isBedrockClient(p), "packs", new LinkedHashMap<>(playerStatus.getOrDefault(p.getUniqueId(), Map.of()))));
        List<Object> found = new ArrayList<>(); Path g = geyser();
        if (g != null && Files.isDirectory(g.resolve("packs"))) try (var files = Files.list(g.resolve("packs"))) { files.filter(f -> f.getFileName().toString().matches("(?i).*\\.(zip|mcpack)") && !f.getFileName().toString().startsWith("simplex-")).limit(50).forEach(f -> found.add(f.getFileName().toString())); } catch (IOException ignored) { }
        Properties b = bridge(); Map<String, Object> results = new LinkedHashMap<>(); routeResult.forEach((k, v) -> results.put(k, SimplexAdminSuite.appMap("ok", v[0], "failed", v[1])));
        return SimplexAdminSuite.appMap("items", items, "players", players, "manage", manage, "serverPack", Objects.toString(Bukkit.getServer().getResourcePack(), ""), "geyserPacks", found, "geyser", g != null,
            "bridge", SimplexAdminSuite.appMap("ready", bridgeReady(), "version", b.getProperty("version", ""), "geyserVersion", b.getProperty("geyser", ""), "packs", b.getProperty("packs", "0"), "sessions", b.getProperty("sessions", "0"), "error", b.getProperty("error", "")),
            "delivery", SimplexAdminSuite.appMap("route", plugin.getConfig().getString("resource-packs.route", "auto"), "preferred", preferred, "port", port(), "portStatus", portStatus, "website", plugin.website != null && plugin.website.running(), "host", host(), "publicHost", plugin.getConfig().getString("resource-packs.public-host", ""), "external", external(), "externalStatus", externalStatus, "results", results));
    }

    boolean route(AppApiManager api, HttpExchange x, AppApiSecurity.Key key, String path, String method, long rev) throws Exception {
        if (!path.startsWith("/v1/resource-packs")) return false;
        api.requirePermission(key, VIEW); boolean manage = api.allows(key, MANAGE) && AppApiSecurity.permitted(key, "full");
        Map<String, String> q = AppApiManager.query(x.getRequestURI());
        if (method.equals("GET")) {
            switch (path) {
                case "/v1/resource-packs" -> AppApiManager.send(x, 200, api.onMain(rev, () -> data(manage)));
                case "/v1/resource-packs/entries" -> AppApiManager.send(x, 200, SimplexAdminSuite.appMap("items", PackFiles.entries(path(pack(q.getOrDefault("id", ""))), q.getOrDefault("q", ""), 500)));
                case "/v1/resource-packs/entry" -> { Pack p = pack(q.getOrDefault("id", "")); AppApiManager.send(x, 200, SimplexAdminSuite.appMap("name", q.get("name"), "text", PackFiles.readText(path(p), q.getOrDefault("name", "")), "sha1", p.sha1)); }
                case "/v1/resource-packs/icon" -> { byte[] png = PackFiles.icon(path(pack(q.getOrDefault("id", "")))); if (png == null) throw new AppApiManager.ApiError(404, "Kein Paketbild vorhanden."); x.getResponseHeaders().set("Content-Type", "image/png"); x.getResponseHeaders().set("X-Content-Type-Options", "nosniff"); x.getResponseHeaders().set("Cache-Control", "private, max-age=300"); x.sendResponseHeaders(200, png.length); try (var out = x.getResponseBody()) { out.write(png); } }
                default -> throw new AppApiManager.ApiError(404, "Endpunkt nicht gefunden");
            }
            return true;
        }
        if (!method.equals("POST")) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
        if (!manage) throw new AppApiManager.ApiError(403, "Ressourcenpakete ändern benötigt " + MANAGE + " und Vollzugriff.");
        String actor = api.actorName(key);
        if (path.equals("/v1/resource-packs/upload")) {
            Pack p = store(x.getRequestBody(), q.getOrDefault("name", ""), q.getOrDefault("replace", ""));
            AppApiManager.send(x, 200, api.onMain(rev, () -> { plugin.suiteAudit(actor, "Ressourcenpaket hochgeladen", p.name + " · " + p.type); String notice = p.enabled ? applied(p) : "Hochgeladen. Zum Verteilen aktivieren."; return SimplexAdminSuite.appMap("id", p.id, "type", p.type, "notice", notice); }));
            return true;
        }
        if (path.equals("/v1/resource-packs/entry")) {
            Map<String, Object> body = AppApiManager.body(x, 700_000); Pack p = pack(String.valueOf(body.getOrDefault("id", "")));
            if (!p.sha1.equals(body.get("sha1"))) throw new AppApiManager.ApiError(409, "Das Paket wurde inzwischen geändert. Bitte neu laden.");
            Path tmp = Files.createTempFile(folder, "edit-", ".part");
            try { PackFiles.replaceText(path(p), tmp, String.valueOf(body.get("name")), String.valueOf(body.getOrDefault("text", ""))); adopt(tmp, p.name, p.id); } finally { Files.deleteIfExists(tmp); }
            AppApiManager.send(x, 200, api.onMain(rev, () -> { plugin.suiteAudit(actor, "Ressourcenpaket bearbeitet", p.name + " · " + body.get("name")); return SimplexAdminSuite.appMap("notice", p.enabled ? applied(p) : "Gespeichert.", "sha1", p.sha1); }));
            return true;
        }
        if (!path.equals("/v1/resource-packs")) throw new AppApiManager.ApiError(404, "Endpunkt nicht gefunden");
        Map<String, Object> body = AppApiManager.body(x, 16_384); String op = String.valueOf(body.getOrDefault("operation", "")), id = String.valueOf(body.getOrDefault("id", ""));
        String manual = String.valueOf(body.getOrDefault("manualUrl", "")).strip();
        if (op.equals("update") && !manual.isEmpty() && !manual.equals(pack(id).manualUrl)) {
            URI u = URI.create(manual); if (!Set.of("http", "https").contains(String.valueOf(u.getScheme())) || u.getHost() == null || u.getUserInfo() != null || manual.length() > 1000 || !PublicWebsiteHosts.publicHost(u.getHost())) throw new IllegalArgumentException("Eine öffentliche http- oder https-Adresse eingeben.");
            if (!remoteSha1(manual).equals(pack(id).sha1)) throw new IllegalArgumentException("Unter dieser Adresse liegt eine andere Datei. Bitte genau dieses Paket dort hochladen.");
        }
        if (op.equals("external")) {
            Pack p = pack(id); if (!external()) throw new IllegalArgumentException("Externe Hosts sind in den Einstellungen ausgeschaltet.");
            worker.execute(() -> { try { upload(p); } catch (Exception e) { plugin.getLogger().warning("Ressourcenpaket: " + e.getMessage()); } });
            externalStatus = "Upload gestartet …"; AppApiManager.send(x, 200, SimplexAdminSuite.appMap("notice", externalStatus)); return true;
        }
        AppApiManager.send(x, 200, api.onMain(rev, () -> SimplexAdminSuite.appMap("notice", change(actor, op, id, body))));
        return true;
    }
    private String applied(Pack p) throws IOException {
        if (p.type.equals("bedrock")) return syncBedrock();
        int n = push(Bukkit.getOnlinePlayers()); return route(p, Set.of()).isEmpty() ? "Gespeichert. Es fehlt noch ein Auslieferungsweg: Port, Website oder externen Host einrichten." : "Gespeichert und an " + n + " Java-Spieler gesendet.";
    }
    private synchronized String change(String actor, String op, String id, Map<String, Object> b) throws Exception {
        switch (op) {
            case "update" -> {
                Pack p = pack(id); boolean was = p.enabled;
                if (b.get("name") instanceof String s && !s.isBlank()) p.name = clean(s, 80);
                if (b.get("prompt") instanceof String s) p.prompt = clean(s, 200); if (b.get("promptEN") instanceof String s) p.promptEN = clean(s, 200);
                if (b.get("enabled") instanceof Boolean v) p.enabled = v; if (b.get("required") instanceof Boolean v) p.required = v;
                if (b.get("order") instanceof Number v) p.order = Math.max(0, Math.min(999, v.intValue())); if (b.get("manualUrl") instanceof String s) p.manualUrl = s.strip();
                sort(); save(); plugin.suiteAudit(actor, "Ressourcenpaket geändert", p.name + (p.enabled ? " · aktiv" : " · aus"));
                if (was && !p.enabled) { remove(p); return p.type.equals("bedrock") ? syncBedrock() : "Paket deaktiviert und bei Java-Spielern entfernt."; }
                return p.enabled ? applied(p) : "Gespeichert.";
            }
            case "delete" -> {
                Pack p = pack(id); if (!Boolean.TRUE.equals(b.get("confirmed"))) throw new IllegalArgumentException("Bestätigung fehlt");
                remove(p); packs.remove(id); save(); try (var files = Files.list(folder.resolve("files"))) { for (Path f : files.filter(f -> f.getFileName().toString().startsWith(id + "-")).toList()) Files.deleteIfExists(f); }
                if (p.type.equals("bedrock")) syncBedrock(); plugin.suiteAudit(actor, "Ressourcenpaket gelöscht", p.name); return "Paket gelöscht.";
            }
            case "push" -> { UUID one = String.valueOf(b.getOrDefault("player", "")).isBlank() ? null : UUID.fromString(String.valueOf(b.get("player"))); Player p = one == null ? null : Bukkit.getPlayer(one); int n = push(one == null ? Bukkit.getOnlinePlayers() : p == null ? List.of() : List.of(p)); return "An " + n + " Java-Spieler gesendet. " + (active("bedrock").isEmpty() ? "" : syncBedrock()); }
            case "settings" -> {
                var c = plugin.getConfig();
                if (b.get("route") instanceof String s) { if (!s.equals("auto") && !ROUTES.contains(s)) throw new IllegalArgumentException("Unbekannter Weg"); c.set("resource-packs.route", s); }
                if (b.get("port") instanceof Number n) { int v = n.intValue(); if (v != 0 && (v < 1024 || v > 65535)) throw new IllegalArgumentException("Port 1024–65535 oder 0 zum Ausschalten"); c.set("resource-packs.port", v); }
                if (b.get("publicHost") instanceof String s) { if (!s.isBlank() && !s.strip().matches("[A-Za-z0-9.-]{1,253}")) throw new IllegalArgumentException("Nur Domain oder IP ohne Port eingeben"); c.set("resource-packs.public-host", s.strip()); }
                if (b.get("external") instanceof Boolean v) c.set("resource-packs.external-hosts", v);
                plugin.saveConfig(); preferred = ""; save(); startPort(); plugin.suiteAudit(actor, "Ressourcenpakete eingestellt", portStatus); return "Einstellungen gespeichert. " + portStatus;
            }
            default -> throw new IllegalArgumentException("Unbekannte Aktion");
        }
    }
    void command(CommandSender s, String[] args) {
        if (!plugin.adminAccess.master(s) && !plugin.has(s, "simplexadminsuite.resourcepacks")) { s.sendMessage(plugin.prefix() + "Dir fehlt das Recht für Ressourcenpakete."); return; }
        if (args.length > 0 && args[0].equalsIgnoreCase("push")) { s.sendMessage(plugin.prefix() + "An " + push(Bukkit.getOnlinePlayers()) + " Java-Spieler gesendet."); return; }
        s.sendMessage(plugin.prefix() + "Ressourcenpakete · " + portStatus + " · Bedrock-Brücke " + (bridgeReady() ? "bereit" : "nicht aktiv"));
        for (Pack p : List.copyOf(packs.values())) s.sendMessage("§7- §f" + p.name + " §7(" + p.type + ") · " + (p.enabled ? "§aaktiv" : "§8aus"));
        s.sendMessage("§7/sas packs push · Verwaltung in App und Webpanel");
    }
}
