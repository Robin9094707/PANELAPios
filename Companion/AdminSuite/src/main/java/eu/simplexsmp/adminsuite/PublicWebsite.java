package eu.simplexsmp.adminsuite;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/**
 * 10.29.0: Öffentliche Server-Website.
 *
 * <p>Ein eigener, schlanker HTTP-Server auf einem frei wählbaren Port (Standard 8080) liefert eine vollständige
 * Website im Minecraft-Stil aus: Reiter, Bausteine (Hero, Live-Status, Spieler mit Geräten, Statistiken, News,
 * Geschichte, Galerie, Regeln, FAQ, Team, eigenes HTML …), Deutsch/Englisch je nach Besucher und eigene Bilder.</p>
 *
 * <p>Bearbeitet wird ausschließlich über die authentifizierte App-API ({@code /v1/website…}) aus App und Webpanel:
 * Entwurf speichern, Vorschau, veröffentlichen. Die öffentliche Seite liest nur den veröffentlichten Stand und einen
 * Live-Schnappschuss, der alle 5 Sekunden auf dem Server-Thread entsteht – öffentliche Anfragen berühren nie den
 * Server-Thread. Dateien: {@code website/site.json}, {@code website/media/}, {@code website/history.json}.</p>
 */
final class PublicWebsite {
    static final String FEATURE = "website-v1";
    static final String VIEW = "data.website";
    static final String MANAGE = "website.manage";
    static final String HIDDEN_PERMISSION = "simplexadminsuite.website.hidden";
    static final String ROOT = "website.";
    static final int MAX_MEDIA_BYTES = 8 * 1024 * 1024;
    static final int MAX_MEDIA_FILES = 300;
    static final long MAX_MEDIA_TOTAL = 400L * 1024 * 1024;
    static final Pattern MEDIA_NAME = Pattern.compile("[a-f0-9]{24}\\.(png|jpg|webp|gif)");
    static final Pattern SLUG = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])?");
    private static final long HISTORY_STEP = 5 * 60_000L;
    private static final int HISTORY_POINTS = 7 * 24 * 12;

    private final SimplexAdminSuite plugin;
    private final Path dir, mediaDir, siteFile, historyFile;
    private static final SecureRandom random = new SecureRandom();
    private final Object lock = new Object();
    private Map<String, Object> draft, published;
    private long revision, publishedAt, savedAt;
    private String publishedBy = "", savedBy = "";
    private volatile byte[] publishedJson = "{}".getBytes(StandardCharsets.UTF_8);
    private volatile String publishedEtag = "\"0\"";
    private volatile Set<String> slugs = Set.of("");
    private volatile Map<String, Object> live = Map.of();
    private volatile byte[] liveJson = "{}".getBytes(StandardCharsets.UTF_8);
    private volatile Map<String, String> textures = Map.of();
    private final Map<String, String> teamUuids = new ConcurrentHashMap<>();
    private final Deque<long[]> history = new ArrayDeque<>();
    private int peak;
    private long peakAt;
    private volatile Map<String, Object> community = Map.of();
    private final Map<String, Preview> previews = new ConcurrentHashMap<>();
    private final Map<String, byte[]> heads = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, byte[]> e) { return size() > 400; }
    });
    private final Map<String, long[]> rates = new HashMap<>();
    private final Map<String, byte[]> assets = new ConcurrentHashMap<>();
    private final List<BukkitTask> tasks = new ArrayList<>();
    private volatile HttpServer server;
    private volatile ExecutorService pool;
    private volatile String status = "Ausgeschaltet";
    private final ExecutorService setup = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "SimplexWebsiteSetup"); t.setDaemon(true); return t; });
    private long generation;

    record Preview(Map<String, Object> site, String page, long expires) { }

    PublicWebsite(SimplexAdminSuite plugin) throws IOException {
        this.plugin = plugin;
        this.dir = plugin.getDataFolder().toPath().resolve("website");
        this.mediaDir = dir.resolve("media");
        this.siteFile = dir.resolve("site.json");
        this.historyFile = dir.resolve("history.json");
        Files.createDirectories(mediaDir);
        load();
    }

    // ================================================================ lifecycle

    void start() {
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::snapshot, 40L, 100L));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::sample, 200L, HISTORY_STEP / 50));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::refreshCommunity, 60L, 6000L));
        reload();
    }

    void stop() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
        stopServer();
        setup.shutdownNow();
        saveHistory();
    }

    boolean enabled() { return plugin.getConfig().getBoolean(ROOT + "enabled", false); }
    int port() { return plugin.getConfig().getInt(ROOT + "port", 8080); }
    String bind() { return plugin.getConfig().getString(ROOT + "bind", "0.0.0.0"); }
    boolean trustProxy() { return plugin.getConfig().getBoolean(ROOT + "trust-proxy", false); }
    String publicUrl() { String u = plugin.getConfig().getString(ROOT + "public-url", ""); return u == null ? "" : u.strip().replaceAll("/+$", ""); }
    String status() { return status; }
    boolean running() { return server != null; }

    /** (Re)starts the public listener from config. Never blocks the server thread. */
    void reload() {
        stopServer();
        long rev;
        synchronized (this) { rev = ++generation; }
        if (!enabled()) { status = "Ausgeschaltet"; return; }
        String bind = bind();
        int port = port();
        status = "Startet …";
        setup.submit(() -> {
            HttpServer candidate = null;
            ExecutorService executor = null;
            try {
                validatePort(port);
                candidate = HttpServer.create(new InetSocketAddress(InetAddress.getByName(bind), port), 64);
                executor = new ThreadPoolExecutor(6, 6, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(128),
                    r -> { Thread t = new Thread(r, "SimplexWebsite"); t.setDaemon(true); return t; }, new ThreadPoolExecutor.DiscardPolicy());
                candidate.setExecutor(executor);
                candidate.createContext("/", this::handle);
                synchronized (this) {
                    if (generation != rev) { candidate.stop(0); executor.shutdownNow(); return; }
                    server = candidate; pool = executor; candidate.start();
                    status = "Online · " + bind + ":" + port;
                }
                plugin.getLogger().info("Öffentliche Website aktiv auf Port " + port + " (" + bind + ").");
            } catch (Exception e) {
                if (candidate != null) candidate.stop(0);
                if (executor != null) executor.shutdownNow();
                synchronized (this) { if (generation == rev) status = "Nicht aktiv: " + e.getMessage(); }
                plugin.getLogger().warning("Website: " + e.getMessage());
            }
        });
    }

    void validatePort(int port) {
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Port muss zwischen 1 und 65535 liegen.");
        if (port == Bukkit.getPort()) throw new IllegalArgumentException("Port " + port + " ist der Minecraft-Port.");
        if (plugin.getConfig().getBoolean("app-api.enabled", false) && port == plugin.getConfig().getInt("app-api.port", 39093))
            throw new IllegalArgumentException("Port " + port + " nutzt bereits die App-API.");
    }

    private synchronized void stopServer() {
        generation++;
        HttpServer old = server;
        server = null;
        if (old != null) old.stop(0);
        if (pool != null) pool.shutdownNow();
        pool = null;
    }

    // ================================================================ storage

    private void load() throws IOException {
        Map<String, Object> template = template();
        Map<String, Object> stored = null;
        if (Files.isRegularFile(siteFile)) {
            try { stored = AppApiManager.object(DiscordBotManager.Json.parse(Files.readString(siteFile))); }
            catch (RuntimeException broken) {
                Path backup = dir.resolve("site.broken-" + System.currentTimeMillis() + ".json");
                Files.copy(siteFile, backup, StandardCopyOption.REPLACE_EXISTING);
                plugin.getLogger().warning("Website: site.json war beschädigt, Sicherung unter " + backup.getFileName() + ". Vorlage wird genutzt.");
            }
        }
        synchronized (lock) {
            if (stored != null) {
                draft = clean(stored.get("draft") instanceof Map<?, ?> d ? AppApiManager.object(d) : template);
                published = clean(stored.get("published") instanceof Map<?, ?> p ? AppApiManager.object(p) : draft);
                revision = number(stored.get("revision"), 1);
                publishedAt = number(stored.get("publishedAt"), 0);
                savedAt = number(stored.get("savedAt"), 0);
                publishedBy = String.valueOf(stored.getOrDefault("publishedBy", ""));
                savedBy = String.valueOf(stored.getOrDefault("savedBy", ""));
            } else {
                draft = template;
                published = deepCopy(template);
                revision = 1;
                persist();
            }
            refreshPublished();
        }
        if (Files.isRegularFile(historyFile)) {
            try {
                Map<String, Object> h = AppApiManager.object(DiscordBotManager.Json.parse(Files.readString(historyFile)));
                peak = (int) number(h.get("peak"), 0);
                peakAt = number(h.get("peakAt"), 0);
                if (h.get("points") instanceof List<?> points) for (Object o : points)
                    if (o instanceof List<?> pair && pair.size() == 2) history.add(new long[]{number(pair.get(0), 0), number(pair.get(1), 0)});
                while (history.size() > HISTORY_POINTS) history.removeFirst();
            } catch (RuntimeException ignored) { }
        }
    }

    static Map<String, Object> template() {
        try (InputStream in = PublicWebsite.class.getResourceAsStream("/site/template.json")) {
            if (in == null) throw new IllegalStateException("Vorlage fehlt im JAR");
            return clean(AppApiManager.object(DiscordBotManager.Json.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8))));
        } catch (IOException e) { throw new IllegalStateException(e); }
    }

    /** Must hold {@link #lock}. */
    private void persist() {
        Map<String, Object> data = SimplexAdminSuite.appMap("format", 1, "revision", revision, "savedAt", savedAt, "savedBy", savedBy,
            "publishedAt", publishedAt, "publishedBy", publishedBy, "draft", draft, "published", published);
        try {
            Path tmp = dir.resolve("site.json.tmp");
            Files.writeString(tmp, DiscordBotManager.Json.stringify(data));
            Files.move(tmp, siteFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new IllegalStateException("Website konnte nicht gespeichert werden: " + e.getMessage());
        }
    }

    /** Must hold {@link #lock}. */
    private void refreshPublished() {
        byte[] json = DiscordBotManager.Json.stringify(published).getBytes(StandardCharsets.UTF_8);
        publishedJson = json;
        publishedEtag = "\"" + sha256(json).substring(0, 20) + "\"";
        Set<String> s = new HashSet<>();
        for (Map<String, Object> page : list(published.get("pages"))) s.add(String.valueOf(page.getOrDefault("slug", "")));
        s.add("");
        slugs = Set.copyOf(s);
    }

    private void saveHistory() {
        List<Object> points = new ArrayList<>();
        synchronized (history) { for (long[] p : history) points.add(List.of(p[0], p[1])); }
        Map<String, Object> data = SimplexAdminSuite.appMap("peak", peak, "peakAt", peakAt, "points", points);
        try {
            Path tmp = dir.resolve("history.json.tmp");
            Files.writeString(tmp, DiscordBotManager.Json.stringify(data));
            Files.move(tmp, historyFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ignored) { }
    }

    // ================================================================ catalog & validation

    /** Field description shared with app and web editor; the editors render their forms from it. */
    static Map<String, Object> f(String id, String kind, String label, Object... extra) {
        Map<String, Object> m = SimplexAdminSuite.appMap("id", id, "kind", kind, "label", label);
        for (int i = 0; i + 1 < extra.length; i += 2) m.put(String.valueOf(extra[i]), extra[i + 1]);
        return m;
    }

    static List<Object> options(String... valueLabel) {
        List<Object> out = new ArrayList<>();
        for (int i = 0; i + 1 < valueLabel.length; i += 2) out.add(SimplexAdminSuite.appMap("value", valueLabel[i], "label", valueLabel[i + 1]));
        return out;
    }

    static final List<String> ICONS = List.of("sword", "pickaxe", "heart", "shield", "star", "diamond", "home", "fire", "clock", "trophy",
        "chat", "book", "map", "users", "crown", "bolt", "globe", "calendar", "gift", "leaf", "potion", "music", "camera", "rocket");

    private static Map<String, Object> buildCatalog() {
        List<Object> icon = options(ICONS.stream().flatMap(i -> java.util.stream.Stream.of(i, i)).toArray(String[]::new));
        List<Object> tone = options("info", "Info", "success", "Erfolg", "warning", "Achtung", "event", "Event", "danger", "Wichtig");
        List<Object> site = List.of(
            f("name", "text", "Servername", "max", 60),
            f("tagline", "i18n", "Slogan"),
            f("description", "i18n-long", "Kurzbeschreibung (Suchmaschinen & Vorschaubilder)", "max", 300),
            f("logo", "media", "Logo (quadratisch, PNG)"),
            f("address", "text", "Java-Adresse", "max", 120, "hint", "z. B. simplexsmp.eu"),
            f("bedrockAddress", "text", "Bedrock-Adresse", "max", 120),
            f("bedrockPort", "number", "Bedrock-Port", "min", 1, "max", 65535),
            f("discord", "url", "Discord-Einladung"),
            f("accent", "color", "Akzentfarbe"),
            f("mood", "choice", "Himmel im Header", "options", options("auto", "Tageszeit des Besuchers", "server", "Ingame-Zeit & Wetter live", "day", "Immer Tag", "sunset", "Sonnenuntergang", "night", "Nacht", "nether", "Nether", "end", "End")),
            f("background", "media", "Hintergrundbild (optional)"),
            f("announcement", "group", "Ankündigungsleiste", "fields", List.of(
                f("enabled", "bool", "Anzeigen"),
                f("tone", "choice", "Art", "options", tone),
                f("text", "i18n", "Text"),
                f("link", "url", "Link (optional)"))),
            f("socials", "list", "Social Media", "max", 12, "title", "type", "fields", List.of(
                f("type", "choice", "Plattform", "options", options("discord", "Discord", "youtube", "YouTube", "tiktok", "TikTok", "instagram", "Instagram", "twitch", "Twitch", "x", "X", "website", "Website", "store", "Shop")),
                f("url", "url", "Link"))),
            f("footer", "i18n-long", "Fußzeile", "max", 600),
            f("privacy", "group", "Datenschutz & Live-Daten", "fields", List.of(
                f("playerNames", "bool", "Namen der Online-Spieler zeigen"),
                f("heads", "bool", "Spielerköpfe (Skins) zeigen"),
                f("devices", "choice", "Geräte anzeigen", "options", options("off", "Nicht anzeigen", "platform", "Nur Java/Bedrock", "system", "System (iOS, Android, Xbox …)", "model", "Gerätemodell (z. B. iPhone 16)")),
                f("ping", "bool", "Verbindungsqualität (Balken) zeigen"),
                f("history", "bool", "Verlauf der Spielerzahl zeigen"))));
        List<Object> page = List.of(
            f("title", "i18n", "Reitername"),
            f("slug", "text", "Adresse (z. B. regeln, leer = Startseite)", "max", 40),
            f("icon", "choice", "Symbol", "options", icon),
            f("hidden", "bool", "Im Menü ausblenden"));
        List<Object> blocks = new ArrayList<>();
        blocks.add(block("hero", "Titelbereich", "Großer Kopfbereich mit animierter Pixel-Landschaft, Server-IP zum Kopieren und Live-Status.", "rocket", List.of(
            f("title", "i18n", "Überschrift"), f("subtitle", "i18n-long", "Untertitel", "max", 400), f("image", "media", "Eigenes Bild statt Landschaft"),
            f("pixelTitle", "bool", "Überschrift in Pixelschrift"), f("showStatus", "bool", "Live-Status zeigen"), f("showAddress", "bool", "Server-IP zum Kopieren"),
            f("buttonText", "i18n", "Button-Text"), f("buttonUrl", "url", "Button-Link"),
            f("height", "choice", "Höhe", "options", options("normal", "Normal", "tall", "Groß", "full", "Ganzer Bildschirm")))));
        blocks.add(block("status", "Live-Status", "Online/Offline, Spieler, Server-Gesundheit als Herzen, Version und Betriebszeit.", "heart", List.of(
            f("title", "i18n", "Überschrift"), f("showPerformance", "bool", "Leistung (TPS) als Herzen"), f("showVersion", "bool", "Version & Betriebszeit"))));
        blocks.add(block("players", "Online-Spieler", "Wer gerade spielt – mit Kopf, Plattform und Gerät.", "users", List.of(
            f("title", "i18n", "Überschrift"), f("showDevices", "bool", "Geräteverteilung zeigen"), f("emptyText", "i18n", "Text wenn niemand online"))));
        blocks.add(block("stats", "Statistiken", "Spielerzahlen, Rekord, Spielzeit und Verlauf als Diagramm.", "trophy", List.of(
            f("title", "i18n", "Überschrift"), f("showChart", "bool", "Verlauf der letzten Tage"),
            f("founded", "date", "Server gegründet am (optional)"))));
        blocks.add(block("news", "News & Updates", "Ankündigungen, Updates und Events mit Bild und Kategorie.", "bolt", List.of(
            f("title", "i18n", "Überschrift"), f("limit", "number", "Höchstens anzeigen", "min", 1, "max", 50),
            f("items", "list", "Beiträge", "max", 60, "title", "title", "fields", List.of(
                f("date", "date", "Datum"), f("tag", "choice", "Kategorie", "options", options("update", "Update", "event", "Event", "info", "Info", "important", "Wichtig", "patch", "Fix")),
                f("title", "i18n", "Titel"), f("text", "i18n-long", "Text", "max", 6000), f("image", "media", "Bild"), f("pinned", "bool", "Oben anheften"))))));
        blocks.add(block("text", "Text & Bild", "Freier Text mit Überschrift und optionalem Bild.", "book", List.of(
            f("title", "i18n", "Überschrift"), f("text", "i18n-long", "Text (**fett**, *kursiv*, [Link](https://…), - Liste)", "max", 12000),
            f("image", "media", "Bild"), f("imageSide", "choice", "Bildposition", "options", options("right", "Rechts", "left", "Links", "top", "Oben")),
            f("style", "choice", "Darstellung", "options", options("card", "Karte", "plain", "Ohne Rahmen", "highlight", "Hervorgehoben")))));
        blocks.add(block("features", "Besonderheiten", "Kacheln mit Pixel-Symbolen – was euren Server ausmacht.", "star", List.of(
            f("title", "i18n", "Überschrift"), f("intro", "i18n-long", "Einleitung", "max", 800),
            f("items", "list", "Kacheln", "max", 24, "title", "title", "fields", List.of(
                f("icon", "choice", "Symbol", "options", icon), f("title", "i18n", "Titel"), f("text", "i18n-long", "Text", "max", 800))))));
        blocks.add(block("timeline", "Geschichte", "Zeitleiste eurer Server-Geschichte.", "clock", List.of(
            f("title", "i18n", "Überschrift"),
            f("items", "list", "Ereignisse", "max", 80, "title", "title", "fields", List.of(
                f("date", "text", "Datum / Season", "max", 40), f("title", "i18n", "Titel"), f("text", "i18n-long", "Text", "max", 2000), f("image", "media", "Bild"))))));
        blocks.add(block("gallery", "Galerie", "Screenshots und Bauwerke mit Großansicht.", "camera", List.of(
            f("title", "i18n", "Überschrift"),
            f("items", "list", "Bilder", "max", 80, "title", "caption", "fields", List.of(f("image", "media", "Bild"), f("caption", "i18n", "Bildunterschrift"))))));
        blocks.add(block("banner", "Banner", "Breites Bild-Banner mit Text und Button – ideal für Events.", "gift", List.of(
            f("image", "media", "Bild"), f("title", "i18n", "Titel"), f("text", "i18n-long", "Text", "max", 600), f("tone", "choice", "Farbe", "options", tone),
            f("buttonText", "i18n", "Button-Text"), f("buttonUrl", "url", "Button-Link"))));
        blocks.add(block("countdown", "Countdown", "Zählt bis zu einem Event oder Season-Start herunter.", "calendar", List.of(
            f("title", "i18n", "Titel"), f("target", "datetime", "Zeitpunkt"), f("text", "i18n-long", "Text", "max", 600), f("doneText", "i18n", "Text nach Ablauf"))));
        blocks.add(block("rules", "Regeln", "Nummerierte Regeln mit Erklärung.", "shield", List.of(
            f("title", "i18n", "Überschrift"), f("intro", "i18n-long", "Einleitung", "max", 800),
            f("items", "list", "Regeln", "max", 60, "title", "title", "fields", List.of(f("title", "i18n", "Regel"), f("text", "i18n-long", "Erklärung", "max", 1500))))));
        blocks.add(block("faq", "Fragen & Antworten", "Aufklappbare häufige Fragen.", "chat", List.of(
            f("title", "i18n", "Überschrift"),
            f("items", "list", "Fragen", "max", 60, "title", "question", "fields", List.of(f("question", "i18n", "Frage"), f("answer", "i18n-long", "Antwort", "max", 3000))))));
        blocks.add(block("team", "Team", "Euer Team mit Minecraft-Köpfen und Rollen.", "crown", List.of(
            f("title", "i18n", "Überschrift"),
            f("items", "list", "Mitglieder", "max", 60, "title", "name", "fields", List.of(
                f("name", "text", "Minecraft-Name", "max", 40), f("role", "i18n", "Rolle"), f("color", "color", "Rollenfarbe"), f("text", "i18n", "Kurzinfo"))))));
        blocks.add(block("join", "So trittst du bei", "Anleitung für Java und Bedrock mit kopierbarer Adresse.", "map", List.of(
            f("title", "i18n", "Überschrift"), f("javaText", "i18n-long", "Hinweis Java", "max", 1000), f("bedrockText", "i18n-long", "Hinweis Bedrock", "max", 1000))));
        blocks.add(block("discord", "Discord", "Einladung zu eurem Discord-Server.", "chat", List.of(
            f("title", "i18n", "Überschrift"), f("text", "i18n-long", "Text", "max", 600), f("buttonText", "i18n", "Button-Text"))));
        blocks.add(block("video", "Video", "YouTube-Video – lädt erst nach Klick (datenschutzfreundlich).", "camera", List.of(
            f("title", "i18n", "Überschrift"), f("url", "url", "YouTube-Link"), f("caption", "i18n", "Beschreibung"))));
        blocks.add(block("html", "Eigenes HTML", "Freies HTML (gefiltert, ohne Skripte) – z. B. von einer KI erzeugt.", "sparkles", List.of(
            f("title", "i18n", "Überschrift (optional)"), f("html", "i18n-html", "HTML", "max", 60000), f("framed", "bool", "In einer Karte anzeigen"))));
        blocks.add(block("divider", "Trenner", "Pixel-Trennlinie oder Abstand.", "leaf", List.of(
            f("style", "choice", "Art", "options", options("grass", "Grasblöcke", "stone", "Stein", "space", "Nur Abstand")))));
        return SimplexAdminSuite.appMap("site", site, "page", page, "blocks", blocks, "icons", ICONS,
            "limits", SimplexAdminSuite.appMap("pages", 16, "blocks", 40, "mediaBytes", MAX_MEDIA_BYTES, "mediaFiles", MAX_MEDIA_FILES));
    }

    private static Map<String, Object> block(String type, String label, String description, String icon, List<Object> fields) {
        return SimplexAdminSuite.appMap("type", type, "label", label, "description", description, "icon", icon, "fields", fields, "defaults", DEFAULTS.getOrDefault(type, Map.of()));
    }

    private static Map<String, Object> t(String de, String en) { return SimplexAdminSuite.appMap("de", de, "en", en); }

    /** Values a freshly added block starts with (the editors copy them). */
    static final Map<String, Map<String, Object>> DEFAULTS = Map.ofEntries(
        Map.entry("hero", SimplexAdminSuite.appMap("title", t("Willkommen", "Welcome"), "pixelTitle", true, "showStatus", true, "showAddress", true, "height", "tall")),
        Map.entry("status", SimplexAdminSuite.appMap("title", t("Server-Status", "Server status"), "showPerformance", true, "showVersion", true)),
        Map.entry("players", SimplexAdminSuite.appMap("title", t("Gerade online", "Online now"), "showDevices", true, "emptyText", t("Gerade ist niemand online – sei der Erste!", "Nobody is online right now – be the first!"))),
        Map.entry("stats", SimplexAdminSuite.appMap("title", t("Statistiken", "Statistics"), "showChart", true)),
        Map.entry("news", SimplexAdminSuite.appMap("title", t("Neuigkeiten", "News"), "limit", 6, "items", List.of())),
        Map.entry("text", SimplexAdminSuite.appMap("title", t("Überschrift", "Heading"), "imageSide", "right", "style", "card")),
        Map.entry("features", SimplexAdminSuite.appMap("title", t("Das erwartet dich", "What awaits you"), "items", List.of())),
        Map.entry("timeline", SimplexAdminSuite.appMap("title", t("Unsere Geschichte", "Our story"), "items", List.of())),
        Map.entry("gallery", SimplexAdminSuite.appMap("title", t("Galerie", "Gallery"), "items", List.of())),
        Map.entry("banner", SimplexAdminSuite.appMap("title", t("Event am Wochenende", "Event this weekend"), "tone", "event")),
        Map.entry("countdown", SimplexAdminSuite.appMap("title", t("Nächstes Event", "Next event"), "doneText", t("Es geht los!", "It has started!"))),
        Map.entry("rules", SimplexAdminSuite.appMap("title", t("Regeln", "Rules"), "items", List.of())),
        Map.entry("faq", SimplexAdminSuite.appMap("title", t("Häufige Fragen", "FAQ"), "items", List.of())),
        Map.entry("team", SimplexAdminSuite.appMap("title", t("Unser Team", "Our team"), "items", List.of())),
        Map.entry("join", SimplexAdminSuite.appMap("title", t("So trittst du bei", "How to join"))),
        Map.entry("discord", SimplexAdminSuite.appMap("title", t("Komm in unseren Discord", "Join our Discord"), "buttonText", t("Discord beitreten", "Join Discord"))),
        Map.entry("video", SimplexAdminSuite.appMap("title", t("Video", "Video"))),
        Map.entry("html", SimplexAdminSuite.appMap("framed", true)),
        Map.entry("divider", SimplexAdminSuite.appMap("style", "grass")));

    /** Declared after {@link #DEFAULTS}: static initializers run in source order. */
    static final Map<String, Object> CATALOG = buildCatalog();

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> blockTypes() {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Object o : (List<Object>) CATALOG.get("blocks")) { Map<String, Object> b = (Map<String, Object>) o; out.put((String) b.get("type"), b); }
        return out;
    }

    /** Validates and normalizes a whole site. Unknown keys and block types are dropped; strings are bounded. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> clean(Map<String, Object> raw) {
        Map<String, Object> out = cleanFields((List<Object>) CATALOG.get("site"), raw, 0);
        List<Object> pages = new ArrayList<>();
        Set<String> seenSlugs = new HashSet<>();
        Map<String, Map<String, Object>> types = blockTypes();
        for (Map<String, Object> rawPage : list(raw.get("pages"))) {
            if (pages.size() >= 16) break;
            Map<String, Object> page = cleanFields((List<Object>) CATALOG.get("page"), rawPage, 0);
            String slug = String.valueOf(page.getOrDefault("slug", "")).toLowerCase(Locale.ROOT).strip();
            slug = slug.replaceAll("[äÄ]", "ae").replaceAll("[öÖ]", "oe").replaceAll("[üÜ]", "ue").replace("ß", "ss").replaceAll("[^a-z0-9-]+", "-").replaceAll("^-+|-+$", "");
            if (slug.length() > 40) slug = slug.substring(0, 40).replaceAll("-+$", "");
            if (pages.isEmpty()) slug = "";
            else if (slug.isEmpty() || Set.of("api", "assets", "media", "preview", "favicon.ico", "robots.txt", "sitemap.xml").contains(slug)) slug = "seite-" + (pages.size() + 1);
            String baseSlug = slug;
            for (int n = 2; seenSlugs.contains(slug); n++) slug = baseSlug + "-" + n;
            seenSlugs.add(slug);
            page.put("slug", slug);
            page.put("id", id(rawPage.get("id")));
            List<Object> blocks = new ArrayList<>();
            for (Map<String, Object> rawBlock : list(rawPage.get("blocks"))) {
                if (blocks.size() >= 40) break;
                Map<String, Object> type = types.get(String.valueOf(rawBlock.get("type")));
                if (type == null) continue;
                Map<String, Object> block = new LinkedHashMap<>();
                block.put("id", id(rawBlock.get("id")));
                block.put("type", type.get("type"));
                block.putAll(cleanFields((List<Object>) type.get("fields"), rawBlock, 0));
                if (Boolean.TRUE.equals(rawBlock.get("hidden"))) block.put("hidden", true);
                blocks.add(block);
            }
            page.put("blocks", blocks);
            pages.add(page);
        }
        if (pages.isEmpty()) pages.add(SimplexAdminSuite.appMap("id", id(null), "slug", "", "title", Map.of("de", "Start", "en", "Home"), "icon", "home", "hidden", false, "blocks", new ArrayList<>()));
        out.put("pages", pages);
        out.put("format", 1);
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cleanFields(List<Object> fields, Map<String, Object> raw, int depth) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Object o : fields) {
            Map<String, Object> field = (Map<String, Object>) o;
            String id = (String) field.get("id");
            Object value = raw == null ? null : raw.get(id);
            Object cleaned = cleanValue(field, value, depth);
            if (cleaned != null) out.put(id, cleaned);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Object cleanValue(Map<String, Object> field, Object value, int depth) {
        String kind = (String) field.get("kind");
        int max = field.get("max") instanceof Number n ? n.intValue() : -1;
        return switch (kind) {
            case "text" -> plain(value, max > 0 ? max : 200, false);
            case "i18n" -> i18n(value, max > 0 ? max : 200, false);
            case "i18n-long" -> i18n(value, max > 0 ? max : 8000, true);
            case "i18n-html" -> i18n(value, max > 0 ? max : 60000, true);
            case "media" -> { String m = plain(value, 40, false); yield MEDIA_NAME.matcher(m).matches() ? m : ""; }
            case "url" -> url(value);
            case "color" -> { String c = plain(value, 7, false).toLowerCase(Locale.ROOT); yield c.matches("#[0-9a-f]{6}") ? c : ""; }
            case "bool" -> Boolean.TRUE.equals(value) || "true".equals(value) || (value instanceof Number n && n.intValue() == 1);
            case "number" -> {
                long min = field.get("min") instanceof Number n ? n.longValue() : 0, mx = field.get("max") instanceof Number n ? n.longValue() : Long.MAX_VALUE;
                if (value == null || String.valueOf(value).isBlank()) yield null;
                long v = number(value, min);
                yield Math.max(min, Math.min(mx, v));
            }
            case "choice" -> {
                String v = plain(value, 40, false);
                List<Object> options = (List<Object>) field.get("options");
                boolean ok = options.stream().anyMatch(op -> v.equals(((Map<String, Object>) op).get("value")));
                yield ok ? v : ((Map<String, Object>) options.get(0)).get("value");
            }
            case "date" -> { String d = plain(value, 10, false); yield d.matches("\\d{4}-\\d{2}-\\d{2}") ? d : ""; }
            case "datetime" -> { String d = plain(value, 16, false); yield d.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}") ? d : ""; }
            case "group" -> cleanFields((List<Object>) field.get("fields"), value instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of(), depth + 1);
            case "list" -> {
                List<Object> items = new ArrayList<>();
                int limit = max > 0 ? max : 50;
                for (Map<String, Object> item : list(value)) {
                    if (items.size() >= limit || depth > 3) break;
                    Map<String, Object> cleanItem = cleanFields((List<Object>) field.get("fields"), item, depth + 1);
                    cleanItem.put("id", id(item.get("id")));
                    items.add(cleanItem);
                }
                yield items;
            }
            default -> null;
        };
    }

    static String plain(Object value, int max, boolean multiline) {
        if (value == null) return "";
        String s = String.valueOf(value).replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder b = new StringBuilder(Math.min(s.length(), max));
        for (int i = 0; i < s.length() && b.length() < max; i++) {
            char c = s.charAt(i);
            if (c == '\n' && multiline) b.append(c);
            else if (c == '\t') b.append(multiline ? '\t' : ' ');
            else if (c >= 32 && c != 127) b.append(c);
        }
        return multiline ? b.toString() : b.toString().strip();
    }

    private static Map<String, Object> i18n(Object value, int max, boolean multiline) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> m) {
            out.put("de", plain(m.get("de"), max, multiline));
            out.put("en", plain(m.get("en"), max, multiline));
        } else {
            String s = plain(value, max, multiline);
            out.put("de", s); out.put("en", "");
        }
        return out;
    }

    static String url(Object value) {
        String u = plain(value, 500, false);
        if (u.isEmpty()) return "";
        if (u.startsWith("/") && !u.startsWith("//")) return u.matches("/[A-Za-z0-9/_#?=&.%-]*") ? u : "";
        if (u.startsWith("#")) return u.matches("#[A-Za-z0-9_-]*") ? u : "";
        String lower = u.toLowerCase(Locale.ROOT);
        if (lower.startsWith("https://") || lower.startsWith("http://") || lower.startsWith("mailto:")) return u.matches("[^\\s\"'<>`]+") ? u : "";
        if (lower.matches("[a-z0-9.-]+\\.[a-z]{2,}(/[^\\s\"'<>`]*)?")) return "https://" + u;
        return "";
    }

    private static String id(Object raw) {
        String s = raw == null ? "" : String.valueOf(raw);
        if (s.matches("[A-Za-z0-9_-]{4,24}")) return s;
        byte[] b = new byte[6];
        random.nextBytes(b);
        return "b" + HexFormat.of().formatHex(b);
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Object value) {
        if (!(value instanceof List<?> l)) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : l) if (o instanceof Map<?, ?> m) out.add((Map<String, Object>) m);
        return out;
    }

    static long number(Object value, long fallback) {
        if (value instanceof Number n) return n.longValue();
        // Clients that decode 0/1 as booleans send them back as true/false.
        if (value instanceof Boolean b) return b ? 1 : 0;
        try { return (long) Double.parseDouble(String.valueOf(value).strip()); } catch (RuntimeException e) { return fallback; }
    }

    static Map<String, Object> deepCopy(Map<String, Object> value) {
        return AppApiManager.object(DiscordBotManager.Json.parse(DiscordBotManager.Json.stringify(value)));
    }

    /** Every media name used anywhere in a site. */
    static Set<String> mediaUsed(Object value) {
        Set<String> out = new LinkedHashSet<>();
        collectMedia(value, out);
        return out;
    }

    private static void collectMedia(Object value, Set<String> out) {
        if (value instanceof String s) { if (MEDIA_NAME.matcher(s).matches()) out.add(s); }
        else if (value instanceof Map<?, ?> m) m.values().forEach(v -> collectMedia(v, out));
        else if (value instanceof List<?> l) l.forEach(v -> collectMedia(v, out));
    }

    // ================================================================ live data

    /** Server thread, every 5 s: one immutable snapshot that public requests serve without touching Bukkit. */
    void snapshot() {
        try {
            Map<String, Object> site;
            synchronized (lock) { site = published; }
            Map<String, Object> privacy = site.get("privacy") instanceof Map<?, ?> p ? AppApiManager.object(p) : Map.of();
            boolean names = !Boolean.FALSE.equals(privacy.get("playerNames"));
            String deviceMode = String.valueOf(privacy.getOrDefault("devices", "system"));
            boolean ping = Boolean.TRUE.equals(privacy.get("ping"));
            List<Object> players = new ArrayList<>();
            Map<String, Integer> devices = new TreeMap<>();
            Map<String, String> tex = new HashMap<>();
            int javaCount = 0, bedrock = 0, visible = 0;
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (hidden(p)) continue;
                visible++;
                Map<String, String> d = plugin.websiteDevice(p);
                boolean isBedrock = "bedrock".equals(d.get("platform"));
                if (isBedrock) bedrock++; else javaCount++;
                String system = isBedrock ? d.getOrDefault("system", "Bedrock") : "Java";
                devices.merge(system, 1, Integer::sum);
                if (!names) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("name", p.getName());
                row.put("uuid", p.getUniqueId().toString());
                row.put("platform", isBedrock ? "bedrock" : "java");
                switch (deviceMode) {
                    case "system" -> row.put("device", system);
                    case "model" -> { row.put("device", system); String model = d.getOrDefault("model", ""); if (!model.isBlank()) row.put("model", model); }
                    default -> { }
                }
                if (ping) { int ms = p.getPing(); row.put("signal", ms < 0 ? 0 : ms < 60 ? 4 : ms < 120 ? 3 : ms < 220 ? 2 : 1); }
                if (plugin.playerSkins != null && !Boolean.FALSE.equals(privacy.get("heads"))) {
                    String t = plugin.playerSkins.info(p.getUniqueId()).texture();
                    if (!t.isEmpty()) { tex.put(p.getUniqueId().toString(), t); row.put("head", true); }
                }
                players.add(row);
            }
            // Team heads: names from the published team blocks.
            Map<String, String> team = new LinkedHashMap<>();
            for (Map<String, Object> page : list(site.get("pages"))) for (Map<String, Object> b : list(page.get("blocks")))
                if ("team".equals(b.get("type"))) for (Map<String, Object> member : list(b.get("items"))) {
                    String name = String.valueOf(member.getOrDefault("name", ""));
                    if (!name.matches("\\.?[A-Za-z0-9_]{2,17}")) continue;
                    String uuid = teamUuids.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> { UUID u = plugin.resolveProfileUuid(name); return u == null ? "" : u.toString(); });
                    if (uuid.isEmpty() || plugin.playerSkins == null || plugin.identitySignals == null) continue;
                    String t = tex.containsKey(uuid) ? tex.get(uuid) : plugin.identitySignals.lastTexture(UUID.fromString(uuid));
                    if (t != null && !t.isEmpty()) { tex.put(uuid, t); team.put(name.toLowerCase(Locale.ROOT), uuid); }
                }
            if (!devices.isEmpty() && "off".equals(deviceMode)) devices.clear();
            double tps = tps(), mspt = mspt();
            World overworld = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("online", true);
            data.put("at", System.currentTimeMillis());
            data.put("players", SimplexAdminSuite.appMap("online", visible, "max", plugin.serverMaxPlayers(), "java", javaCount, "bedrock", bedrock, "list", players));
            if (!"off".equals(deviceMode)) data.put("devices", devices);
            data.put("performance", SimplexAdminSuite.appMap("tps", Math.round(tps * 10) / 10.0, "mspt", Math.round(mspt * 10) / 10.0, "state", tps >= 19.2 ? "excellent" : tps >= 17 ? "good" : tps >= 13 ? "busy" : "strained"));
            data.put("version", Bukkit.getMinecraftVersion());
            data.put("uptime", java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime());
            if (overworld != null) data.put("world", SimplexAdminSuite.appMap("time", overworld.getTime(), "day", overworld.getFullTime() / 24000, "storm", overworld.hasStorm(), "thunder", overworld.isThundering()));
            if (plugin.serverEvents != null && !plugin.serverEvents.active().isBlank()) data.put("event", plugin.serverEvents.active());
            Map<String, Object> stats = new LinkedHashMap<>(community);
            stats.put("peak", peak);
            stats.put("peakAt", peakAt);
            data.put("stats", stats);
            if (!Boolean.FALSE.equals(privacy.get("history"))) data.put("history", historyPoints());
            if (!team.isEmpty() && !Boolean.FALSE.equals(privacy.get("heads"))) data.put("team", team);
            if (visible > peak) { peak = visible; peakAt = System.currentTimeMillis(); }
            live = data;
            liveJson = DiscordBotManager.Json.stringify(data).getBytes(StandardCharsets.UTF_8);
            textures = Map.copyOf(tex);
            previews.values().removeIf(p -> p.expires < System.currentTimeMillis());
        } catch (RuntimeException e) {
            plugin.getLogger().fine("Website-Schnappschuss: " + e.getMessage());
        }
    }

    private boolean hidden(Player p) {
        if (plugin.adminRuntime != null && plugin.adminRuntime.vanished(p)) return true;
        for (var meta : p.getMetadata("vanished")) if (meta.asBoolean()) return true;
        return p.hasPermission(HIDDEN_PERMISSION);
    }

    private void sample() {
        int count = 0;
        for (Player p : Bukkit.getOnlinePlayers()) if (!hidden(p)) count++;
        long now = System.currentTimeMillis();
        synchronized (history) {
            history.addLast(new long[]{now, count});
            while (history.size() > HISTORY_POINTS || !history.isEmpty() && history.peekFirst()[0] < now - 7L * 86_400_000) history.removeFirst();
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, this::saveHistory);
    }

    private List<Object> historyPoints() {
        List<Object> out = new ArrayList<>();
        synchronized (history) { for (long[] p : history) out.add(List.of(p[0], p[1])); }
        return out;
    }

    private void refreshCommunity() { community = plugin.websiteCommunityStats(); }

    private static double tps() {
        try { Object v = Bukkit.class.getMethod("getTPS").invoke(null); if (v instanceof double[] a && a.length > 0) return Math.min(20, a[0]); } catch (Throwable ignored) { }
        return 20;
    }

    private static double mspt() {
        try { Object v = Bukkit.class.getMethod("getAverageTickTime").invoke(null); if (v instanceof Number n) return n.doubleValue(); } catch (Throwable ignored) { }
        return 0;
    }

    // ================================================================ public HTTP

    private void handle(HttpExchange x) {
        try {
            String ip = clientIp(x);
            if (!rate(ip)) { text(x, 429, "Zu viele Anfragen – bitte kurz warten. / Too many requests."); return; }
            String method = x.getRequestMethod();
            if (!method.equals("GET") && !method.equals("HEAD")) { x.getResponseHeaders().set("Allow", "GET, HEAD"); text(x, 405, "Method not allowed"); return; }
            String path = x.getRequestURI().getPath();
            if (path.length() > 200) { text(x, 414, "URI too long"); return; }
            switch (path) {
                case "/api/site" -> { bytes(x, 200, "application/json; charset=utf-8", publishedJson, "no-cache", publishedEtag); return; }
                case "/api/live" -> { bytes(x, 200, "application/json; charset=utf-8", liveJson, "no-cache, max-age=4", null); return; }
                case "/assets/site.css" -> { asset(x, "site.css", "text/css; charset=utf-8"); return; }
                case "/assets/site.js" -> { asset(x, "site.js", "text/javascript; charset=utf-8"); return; }
                case "/favicon.ico", "/favicon.svg" -> { favicon(x); return; }
                case "/robots.txt" -> { text(x, 200, "User-agent: *\nAllow: /\n" + (publicUrl().isEmpty() ? "" : "Sitemap: " + publicUrl() + "/sitemap.xml\n")); return; }
                case "/sitemap.xml" -> { sitemap(x); return; }
                case "/healthz" -> { text(x, 200, "ok"); return; }
                default -> { }
            }
            if (path.startsWith("/packs/") && plugin.resourcePacks != null && plugin.resourcePacks.serve(x)) return;
            if (path.startsWith("/media/")) { media(x, path.substring(7)); return; }
            if (path.startsWith("/api/head/")) { head(x, path.substring(10)); return; }
            String slug = path.equals("/") ? "" : path.substring(1).replaceAll("/+$", "").toLowerCase(Locale.ROOT);
            if (!slug.isEmpty() && !SLUG.matcher(slug).matches()) slug = "\u0000";
            Map<String, Object> site;
            synchronized (lock) { site = published; }
            String lang = language(x.getRequestHeaders().getFirst("Accept-Language"));
            byte[] html = document(site, slug.equals("\u0000") ? "" : slug, lang, false, null).getBytes(StandardCharsets.UTF_8);
            bytes(x, slugs.contains(slug) ? 200 : 404, "text/html; charset=utf-8", html, "no-cache", null);
        } catch (Exception e) {
            plugin.getLogger().fine("Website-Anfrage: " + e.getMessage());
        } finally {
            x.close();
        }
    }

    static String language(String acceptLanguage) {
        if (acceptLanguage == null) return "de";
        String first = acceptLanguage.split(",")[0].strip().toLowerCase(Locale.ROOT);
        return first.startsWith("de") || first.isEmpty() ? "de" : "en";
    }

    String clientIp(HttpExchange x) {
        InetAddress remote = x.getRemoteAddress().getAddress();
        String ip = remote.getHostAddress();
        if (trustProxy()) {
            String forwarded = x.getRequestHeaders().getFirst("CF-Connecting-IP");
            if (forwarded == null) forwarded = x.getRequestHeaders().getFirst("X-Forwarded-For");
            if (forwarded != null) { String first = forwarded.split(",")[0].strip(); if (first.matches("[0-9A-Fa-f:.]{2,45}")) ip = first; }
        }
        return ip;
    }

    private boolean rate(String ip) {
        synchronized (rates) {
            long now = System.currentTimeMillis();
            rates.values().removeIf(v -> now - v[0] > 60_000);
            if (rates.size() > 5000 && !rates.containsKey(ip)) return false;
            long[] v = rates.computeIfAbsent(ip, k -> new long[]{now, 0});
            return ++v[1] <= 600;
        }
    }

    static void securityHeaders(HttpExchange x) {
        var h = x.getResponseHeaders();
        h.set("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data: https:; connect-src 'self'; "
            + "frame-src https://www.youtube-nocookie.com; manifest-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
        h.set("X-Content-Type-Options", "nosniff");
        h.set("Referrer-Policy", "strict-origin-when-cross-origin");
        h.set("X-Frame-Options", "DENY");
        h.set("Permissions-Policy", "camera=(), geolocation=(), microphone=(), payment=(), usb=(), interest-cohort=()");
        h.set("Server", "Simplex");
    }

    private void bytes(HttpExchange x, int code, String type, byte[] body, String cache, String etag) throws IOException {
        var h = x.getResponseHeaders();
        securityHeaders(x);
        h.set("Content-Type", type);
        if (cache != null) h.set("Cache-Control", cache);
        if (etag != null) {
            h.set("ETag", etag);
            if (etag.equals(x.getRequestHeaders().getFirst("If-None-Match"))) { x.sendResponseHeaders(304, -1); return; }
        }
        if (x.getRequestMethod().equals("HEAD")) { x.sendResponseHeaders(code, -1); return; }
        x.sendResponseHeaders(code, body.length);
        try (var out = x.getResponseBody()) { out.write(body); }
    }

    private void text(HttpExchange x, int code, String text) throws IOException {
        bytes(x, code, "text/plain; charset=utf-8", text.getBytes(StandardCharsets.UTF_8), "no-store", null);
    }

    private void asset(HttpExchange x, String name, String type) throws IOException {
        byte[] body = resource(name);
        if (body == null) { text(x, 404, "Not found"); return; }
        bytes(x, 200, type, body, "public, max-age=604800", "\"" + sha256(body).substring(0, 20) + "\"");
    }

    byte[] resource(String name) {
        return assets.computeIfAbsent(name, n -> {
            try (InputStream in = PublicWebsite.class.getResourceAsStream("/site/" + n)) { return in == null ? null : in.readAllBytes(); }
            catch (IOException e) { return null; }
        });
    }

    private void favicon(HttpExchange x) throws IOException {
        String logo;
        synchronized (lock) { logo = String.valueOf(published.getOrDefault("logo", "")); }
        if (MEDIA_NAME.matcher(logo).matches() && Files.isRegularFile(mediaDir.resolve(logo))) { media(x, logo); return; }
        byte[] svg = resource("favicon.svg");
        if (svg == null) { text(x, 404, "Not found"); return; }
        bytes(x, 200, "image/svg+xml", svg, "public, max-age=86400", null);
    }

    private void sitemap(HttpExchange x) throws IOException {
        String base = publicUrl();
        if (base.isEmpty()) { text(x, 404, "Sitemap: website.public-url fehlt."); return; }
        StringBuilder b = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        for (String slug : new TreeSet<>(slugs)) b.append("  <url><loc>").append(escape(base + "/" + slug)).append("</loc></url>\n");
        b.append("</urlset>\n");
        bytes(x, 200, "application/xml; charset=utf-8", b.toString().getBytes(StandardCharsets.UTF_8), "public, max-age=3600", null);
    }

    private void media(HttpExchange x, String name) throws IOException {
        if (!MEDIA_NAME.matcher(name).matches()) { text(x, 404, "Not found"); return; }
        Path file = mediaDir.resolve(name);
        if (!Files.isRegularFile(file)) { text(x, 404, "Not found"); return; }
        bytes(x, 200, mediaType(name), Files.readAllBytes(file), "public, max-age=31536000, immutable", "\"" + name.substring(0, 20) + "\"");
    }

    private void head(HttpExchange x, String file) throws Exception {
        String uuid = file.endsWith(".png") ? file.substring(0, file.length() - 4) : file;
        String texture = textures.get(uuid);
        if (texture == null || plugin.playerSkins == null) { text(x, 404, "Not found"); return; }
        byte[] png = heads.get(texture);
        if (png == null) {
            png = face(plugin.playerSkins.image(texture));
            heads.put(texture, png);
        }
        bytes(x, 200, "image/png", png, "public, max-age=3600", "\"" + texture.substring(0, 20) + "\"");
    }

    /** 8×8 face plus hat layer of a skin, scaled to 64×64 with hard pixels. */
    static byte[] face(byte[] skin) throws IOException {
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(skin));
        if (img == null || img.getWidth() < 64 || img.getHeight() < 32) throw new IOException("Kein Skin");
        BufferedImage out = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 8; y++) for (int px = 0; px < 8; px++) {
            int base = img.getRGB(8 + px, 8 + y) | 0xFF000000;
            int hat = img.getRGB(40 + px, 8 + y);
            int a = hat >>> 24;
            int color = a == 0 ? base : blend(base, hat, a);
            for (int dy = 0; dy < 8; dy++) for (int dx = 0; dx < 8; dx++) out.setRGB(px * 8 + dx, y * 8 + dy, color);
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(out, "png", bytes);
        return bytes.toByteArray();
    }

    private static int blend(int base, int top, int alpha) {
        int r = (((top >> 16) & 255) * alpha + ((base >> 16) & 255) * (255 - alpha)) / 255;
        int g = (((top >> 8) & 255) * alpha + ((base >> 8) & 255) * (255 - alpha)) / 255;
        int b = ((top & 255) * alpha + (base & 255) * (255 - alpha)) / 255;
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    // ================================================================ document

    /**
     * The HTML shell. Public: external, cacheable CSS/JS (strict CSP). Inline (preview in app and web panel): CSS, JS,
     * live data and images inside one document, so it works without a reachable public port.
     */
    String document(Map<String, Object> site, String slug, String lang, boolean inline, Map<String, Object> extra) {
        Map<String, Object> page = null;
        for (Map<String, Object> p : list(site.get("pages"))) if (slug.equals(p.get("slug"))) page = p;
        String name = String.valueOf(site.getOrDefault("name", "Minecraft-Server"));
        String pageTitle = page == null || slug.isEmpty() ? "" : text(page.get("title"), lang);
        String title = pageTitle.isEmpty() ? name + (text(site.get("tagline"), lang).isEmpty() ? "" : " – " + text(site.get("tagline"), lang)) : pageTitle + " · " + name;
        String description = text(site.get("description"), lang);
        String accent = String.valueOf(site.getOrDefault("accent", "#5bd65b"));
        String logo = String.valueOf(site.getOrDefault("logo", ""));
        String base = publicUrl();
        String version = plugin.getDescription().getVersion();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("mode", inline ? "preview" : "public");
        data.put("lang", lang);
        data.put("page", slug);
        data.put("site", site);
        if (extra != null) data.putAll(extra);
        String json = DiscordBotManager.Json.stringify(data).replace("<", "\\u003c").replace(">", "\\u003e").replace("&", "\\u0026");
        StringBuilder b = new StringBuilder(inline ? 400_000 : 4096);
        b.append("<!DOCTYPE html>\n<html lang=\"").append(lang).append("\" class=\"no-js\">\n<head>\n<meta charset=\"utf-8\">\n")
            .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, viewport-fit=cover\">\n")
            .append("<title>").append(escape(title)).append("</title>\n")
            .append("<meta name=\"description\" content=\"").append(escape(description)).append("\">\n")
            .append("<meta name=\"theme-color\" content=\"").append(escape(accent)).append("\">\n")
            .append("<meta property=\"og:type\" content=\"website\">\n")
            .append("<meta property=\"og:title\" content=\"").append(escape(title)).append("\">\n")
            .append("<meta property=\"og:description\" content=\"").append(escape(description)).append("\">\n")
            .append("<meta name=\"twitter:card\" content=\"summary_large_image\">\n");
        if (!base.isEmpty()) {
            b.append("<link rel=\"canonical\" href=\"").append(escape(base + "/" + slug)).append("\">\n");
            b.append("<meta property=\"og:url\" content=\"").append(escape(base + "/" + slug)).append("\">\n");
            String image = ogImage(site, logo);
            if (!image.isEmpty()) b.append("<meta property=\"og:image\" content=\"").append(escape(base + "/media/" + image)).append("\">\n");
        }
        if (inline) {
            b.append("<style>").append(new String(Objects.requireNonNullElse(resource("site.css"), new byte[0]), StandardCharsets.UTF_8)).append("</style>\n");
        } else {
            b.append("<link rel=\"icon\" href=\"/favicon.ico\">\n");
            b.append("<link rel=\"stylesheet\" href=\"/assets/site.css?v=").append(escape(version)).append("\">\n");
            b.append("<script src=\"/assets/site.js?v=").append(escape(version)).append("\" defer></script>\n");
        }
        b.append("</head>\n<body>\n<noscript><div class=\"noscript\"><h1>").append(escape(name)).append("</h1><p>").append(escape(description))
            .append("</p><p>").append(escape(String.valueOf(site.getOrDefault("address", "")))).append("</p></div></noscript>\n")
            .append("<div id=\"site\" aria-live=\"off\"></div>\n")
            .append("<script type=\"application/json\" id=\"simplex-site\">").append(json).append("</script>\n");
        if (inline) {
            String js = new String(Objects.requireNonNullElse(resource("site.js"), new byte[0]), StandardCharsets.UTF_8).replace("</script", "<\\/script");
            b.append("<script>").append(js).append("</script>\n");
        }
        b.append("</body>\n</html>\n");
        return b.toString();
    }

    private static String ogImage(Map<String, Object> site, String logo) {
        for (Map<String, Object> page : list(site.get("pages"))) for (Map<String, Object> block : list(page.get("blocks")))
            if ("hero".equals(block.get("type")) && MEDIA_NAME.matcher(String.valueOf(block.getOrDefault("image", ""))).matches()) return String.valueOf(block.get("image"));
        String bg = String.valueOf(site.getOrDefault("background", ""));
        if (MEDIA_NAME.matcher(bg).matches()) return bg;
        return MEDIA_NAME.matcher(logo).matches() ? logo : "";
    }

    static String text(Object i18n, String lang) {
        if (i18n instanceof Map<?, ?> m) {
            String v = String.valueOf(Objects.requireNonNullElse(m.get(lang), ""));
            if (v.isBlank()) v = String.valueOf(Objects.requireNonNullElse(m.get(lang.equals("de") ? "en" : "de"), ""));
            return v;
        }
        return i18n == null ? "" : String.valueOf(i18n);
    }

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    /** Preview document: all images inline (up to 24 MB) so the app's WebView and the sandboxed web frame need no network. */
    String previewDocument(Map<String, Object> site, String slug, String lang) throws IOException {
        Map<String, Object> media = new LinkedHashMap<>();
        long budget = 10L * 1024 * 1024; // base64 (+33 %) must stay below the app's 16 MiB transfer limit
        for (String name : mediaUsed(site)) {
            Path file = mediaDir.resolve(name);
            if (!Files.isRegularFile(file)) continue;
            long size = Files.size(file);
            if (size > budget) continue;
            budget -= size;
            media.put(name, "data:" + mediaType(name) + ";base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(file)));
        }
        Map<String, Object> headData = new LinkedHashMap<>();
        Map<String, String> tex = textures;
        int count = 0;
        for (var e : tex.entrySet()) {
            if (count++ > 60) break;
            try {
                byte[] png = heads.get(e.getValue());
                if (png == null && plugin.playerSkins != null) { png = face(plugin.playerSkins.image(e.getValue())); heads.put(e.getValue(), png); }
                if (png != null) headData.put(e.getKey(), "data:image/png;base64," + Base64.getEncoder().encodeToString(png));
            } catch (Exception ignored) { }
        }
        return document(site, slug, lang, true, SimplexAdminSuite.appMap("live", live, "media", media, "heads", headData));
    }

    // ================================================================ media

    static String mediaType(String name) {
        return name.endsWith(".png") ? "image/png" : name.endsWith(".jpg") ? "image/jpeg" : name.endsWith(".webp") ? "image/webp" : "image/gif";
    }

    /** Detects the real image type from its first bytes; uploads with any other content are refused. */
    static String sniff(byte[] data) {
        if (data.length > 8 && (data[0] & 0xff) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') return "png";
        if (data.length > 3 && (data[0] & 0xff) == 0xFF && (data[1] & 0xff) == 0xD8 && (data[2] & 0xff) == 0xFF) return "jpg";
        if (data.length > 12 && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F' && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') return "webp";
        if (data.length > 6 && data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8') return "gif";
        return null;
    }

    Map<String, Object> storeMedia(byte[] data, String original, String actor) throws IOException {
        if (data.length == 0) throw new IllegalArgumentException("Leere Datei.");
        if (data.length > MAX_MEDIA_BYTES) throw new AppApiManager.ApiError(413, "Bild zu groß (höchstens 8 MB).");
        String type = sniff(data);
        if (type == null) throw new AppApiManager.ApiError(415, "Nur PNG, JPG, WebP oder GIF.");
        String name = sha256(data).substring(0, 24) + "." + type;
        Path file = mediaDir.resolve(name);
        if (!Files.exists(file)) {
            List<Map<String, Object>> existing = mediaList();
            long total = existing.stream().mapToLong(m -> number(m.get("size"), 0)).sum();
            if (existing.size() >= MAX_MEDIA_FILES) throw new AppApiManager.ApiError(409, "Mediathek ist voll (" + MAX_MEDIA_FILES + " Bilder). Bitte alte Bilder löschen.");
            if (total + data.length > MAX_MEDIA_TOTAL) throw new AppApiManager.ApiError(409, "Mediathek ist voll (400 MB). Bitte alte Bilder löschen.");
            Path tmp = mediaDir.resolve(name + ".tmp");
            Files.write(tmp, data);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            String label = plain(original, 80, false);
            if (!label.isEmpty()) Files.writeString(mediaDir.resolve(name + ".name"), label);
            plugin.expansionAudit(actor, null, "Website-Bild hochgeladen", name + " · " + label + " · " + data.length + " B");
        }
        return mediaEntry(file);
    }

    List<Map<String, Object>> mediaList() throws IOException {
        List<Map<String, Object>> out = new ArrayList<>();
        try (var stream = Files.list(mediaDir)) {
            for (Path p : stream.filter(p -> MEDIA_NAME.matcher(p.getFileName().toString()).matches()).toList()) out.add(mediaEntry(p));
        }
        out.sort(Comparator.comparingLong((Map<String, Object> m) -> number(m.get("modified"), 0)).reversed());
        return out;
    }

    private Map<String, Object> mediaEntry(Path file) throws IOException {
        String name = file.getFileName().toString();
        Path label = mediaDir.resolve(name + ".name");
        int w = 0, h = 0;
        try {
            var reader = ImageIO.getImageReadersBySuffix(name.substring(name.lastIndexOf('.') + 1));
            if (reader.hasNext()) {
                var r = reader.next();
                try (var in = ImageIO.createImageInputStream(file.toFile())) { r.setInput(in); w = r.getWidth(0); h = r.getHeight(0); } finally { r.dispose(); }
            }
        } catch (Exception ignored) { }
        return SimplexAdminSuite.appMap("name", name, "label", Files.isRegularFile(label) ? Files.readString(label) : "", "size", Files.size(file),
            "modified", Files.getLastModifiedTime(file).toMillis(), "width", w, "height", h, "type", mediaType(name));
    }

    // ================================================================ admin API

    Map<String, Object> state(boolean manage) throws IOException {
        Map<String, Object> out = new LinkedHashMap<>();
        synchronized (lock) {
            out.put("revision", revision);
            out.put("draft", draft);
            out.put("published", published);
            out.put("dirty", !DiscordBotManager.Json.stringify(draft).equals(DiscordBotManager.Json.stringify(published)));
            out.put("savedAt", savedAt); out.put("savedBy", savedBy);
            out.put("publishedAt", publishedAt); out.put("publishedBy", publishedBy);
        }
        out.put("feature", FEATURE);
        out.put("manage", manage);
        out.put("server", serverInfo());
        out.put("catalog", CATALOG);
        out.put("media", mediaList());
        out.put("ai", plugin.openAiIntegration() != null && plugin.openAiIntegration().configured());
        out.put("live", SimplexAdminSuite.appMap("online", live.getOrDefault("players", Map.of())));
        return out;
    }

    Map<String, Object> serverInfo() {
        List<Object> urls = new ArrayList<>();
        int port = port();
        if (!publicUrl().isEmpty()) urls.add(publicUrl());
        String address = plugin.getConfig().getString("app-api.public-address", "");
        if (address != null && !address.isBlank()) urls.add("http://" + address.replaceAll(":\\d+$", "").replaceAll("^https?://", "") + (port == 80 ? "" : ":" + port));
        return SimplexAdminSuite.appMap("enabled", enabled(), "running", running(), "status", status, "port", port, "bind", bind(), "trustProxy", trustProxy(),
            "publicUrl", publicUrl(), "urls", urls, "minecraftPort", Bukkit.getPort(),
            "cloudflarePorts", List.of(80, 8080, 8880, 2052, 2082, 2086, 2095));
    }

    boolean route(AppApiManager api, HttpExchange x, AppApiSecurity.Key key, String path, String method, long rev) throws Exception {
        if (!path.equals("/v1/website") && !path.startsWith("/v1/website/")) return false;
        api.requirePermission(key, VIEW);
        boolean manage = api.allows(key, MANAGE) && AppApiSecurity.permitted(key, "manage");
        String actor = api.actorName(key);
        switch (path) {
            case "/v1/website" -> {
                if (method.equals("GET")) { AppApiManager.send(x, 200, state(manage)); return true; }
                if (!method.equals("POST")) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
                requireManage(manage);
                Map<String, Object> body = AppApiManager.body(x, 2 * 1024 * 1024);
                String op = String.valueOf(body.getOrDefault("operation", "save"));
                Object result = switch (op) {
                    case "save" -> save(body, actor, false);
                    case "publish" -> save(body, actor, true);
                    case "discard" -> discard(actor);
                    case "template" -> resetToTemplate(actor);
                    case "server" -> { api.onMain(rev, () -> { serverSettings(body, actor); return null; }); yield serverInfo(); }
                    case "media-delete" -> deleteMedia(String.valueOf(body.getOrDefault("name", "")), actor);
                    case "media-label" -> labelMedia(String.valueOf(body.getOrDefault("name", "")), String.valueOf(body.getOrDefault("label", "")));
                    default -> throw new IllegalArgumentException("Unbekannte Aktion");
                };
                if (result instanceof Map<?, ?> m && !m.containsKey("draft") && !op.equals("server")) result = state(manage);
                AppApiManager.send(x, 200, result);
                return true;
            }
            case "/v1/website/media" -> {
                if (method.equals("GET")) {
                    Map<String, String> q = AppApiManager.query(x.getRequestURI());
                    String name = q.getOrDefault("name", "");
                    if (!MEDIA_NAME.matcher(name).matches() || !Files.isRegularFile(mediaDir.resolve(name))) throw new AppApiManager.ApiError(404, "Bild nicht gefunden");
                    byte[] data = Files.readAllBytes(mediaDir.resolve(name));
                    x.getResponseHeaders().set("Content-Type", mediaType(name));
                    x.getResponseHeaders().set("Cache-Control", "private, max-age=86400");
                    x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
                    x.sendResponseHeaders(200, data.length);
                    try (var out = x.getResponseBody()) { out.write(data); }
                    return true;
                }
                if (!method.equals("POST")) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
                requireManage(manage);
                String ct = Objects.requireNonNullElse(x.getRequestHeaders().getFirst("Content-Type"), "").toLowerCase(Locale.ROOT);
                if (!ct.startsWith("image/") && !ct.startsWith("application/octet-stream")) throw new AppApiManager.ApiError(415, "Bilddatei erwartet");
                byte[] data = x.getRequestBody().readNBytes(MAX_MEDIA_BYTES + 1);
                Map<String, String> q = AppApiManager.query(x.getRequestURI());
                AppApiManager.send(x, 200, storeMedia(data, q.getOrDefault("label", ""), actor));
                return true;
            }
            case "/v1/website/preview" -> {
                if (method.equals("GET")) {
                    // App preview: the token from the POST below, fetched as a raw HTML document (images inlined).
                    Map<String, String> q = AppApiManager.query(x.getRequestURI());
                    String token = q.getOrDefault("token", "");
                    Preview preview = token.matches("[0-9a-f]{36}") ? previews.get(token) : null;
                    if (preview == null || preview.expires < System.currentTimeMillis()) throw new AppApiManager.ApiError(404, "Vorschau abgelaufen – bitte neu laden.");
                    byte[] html = previewDocument(preview.site, preview.page, "en".equals(q.get("lang")) ? "en" : "de").getBytes(StandardCharsets.UTF_8);
                    x.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                    x.getResponseHeaders().set("Cache-Control", "no-store");
                    x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
                    x.sendResponseHeaders(200, html.length);
                    try (var out = x.getResponseBody()) { out.write(html); }
                    return true;
                }
                if (!method.equals("POST")) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
                Map<String, Object> body = AppApiManager.body(x, 2 * 1024 * 1024);
                Map<String, Object> site = body.get("site") instanceof Map<?, ?> s ? clean(AppApiManager.object(s)) : currentDraft();
                String page = plain(body.get("page"), 40, false);
                String lang = "en".equals(body.get("lang")) ? "en" : "de";
                if (previews.size() > 200) previews.clear();
                byte[] tokenBytes = new byte[18];
                random.nextBytes(tokenBytes);
                String token = HexFormat.of().formatHex(tokenBytes);
                previews.put(token, new Preview(site, page, System.currentTimeMillis() + 30 * 60_000L));
                Map<String, Object> out = SimplexAdminSuite.appMap("token", token, "url", "/site-preview/" + token + "?lang=" + lang);
                if (Boolean.TRUE.equals(body.get("document"))) out.put("document", previewDocument(site, page, lang));
                AppApiManager.send(x, 200, out);
                return true;
            }
            case "/v1/website/ai" -> {
                if (!method.equals("POST")) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
                requireManage(manage);
                if (!api.rate("website-ai:" + key.id(), 6)) throw new AppApiManager.ApiError(429, "Bitte kurz warten (höchstens 6 KI-Entwürfe pro Minute).");
                Map<String, Object> body = AppApiManager.body(x, 32 * 1024);
                AppApiManager.send(x, 200, ai(body));
                return true;
            }
            default -> throw new AppApiManager.ApiError(404, "Unbekannter Website-Endpunkt");
        }
    }

    private static void requireManage(boolean manage) {
        if (!manage) throw new AppApiManager.ApiError(403, "Website bearbeiten benötigt " + MANAGE + " und Verwaltungszugriff.");
    }

    Map<String, Object> currentDraft() { synchronized (lock) { return draft; } }
    Map<String, Object> currentPublished() { synchronized (lock) { return published; } }
    long revision() { synchronized (lock) { return revision; } }

    Map<String, Object> save(Map<String, Object> body, String actor, boolean publish) {
        synchronized (lock) {
            long expected = number(body.get("expected"), -1);
            if (expected >= 0 && expected != revision)
                throw new AppApiManager.ApiError(409, "Die Website wurde inzwischen von " + (savedBy.isEmpty() ? "jemand anderem" : savedBy) + " geändert. Bitte neu laden.");
            if (body.get("site") instanceof Map<?, ?> s) {
                draft = clean(AppApiManager.object(s));
                revision++;
                savedAt = System.currentTimeMillis();
                savedBy = actor;
            }
            if (publish) {
                published = deepCopy(draft);
                publishedAt = System.currentTimeMillis();
                publishedBy = actor;
                revision++;
                refreshPublished();
                teamUuids.clear();
            }
            persist();
        }
        plugin.expansionAudit(actor, null, publish ? "Website veröffentlicht" : "Website-Entwurf gespeichert", "Stand " + revision);
        return Map.of();
    }

    private Map<String, Object> discard(String actor) {
        synchronized (lock) {
            draft = deepCopy(published);
            revision++; savedAt = System.currentTimeMillis(); savedBy = actor;
            persist();
        }
        plugin.expansionAudit(actor, null, "Website-Entwurf verworfen", "");
        return Map.of();
    }

    private Map<String, Object> resetToTemplate(String actor) {
        synchronized (lock) {
            draft = template();
            revision++; savedAt = System.currentTimeMillis(); savedBy = actor;
            persist();
        }
        plugin.expansionAudit(actor, null, "Website-Entwurf auf Vorlage gesetzt", "Veröffentlichte Seite bleibt bis zum Veröffentlichen.");
        return Map.of();
    }

    private Map<String, Object> deleteMedia(String name, String actor) throws IOException {
        if (!MEDIA_NAME.matcher(name).matches()) throw new IllegalArgumentException("Ungültiger Bildname");
        synchronized (lock) {
            if (mediaUsed(published).contains(name)) throw new AppApiManager.ApiError(409, "Das Bild wird auf der veröffentlichten Website verwendet. Erst entfernen und veröffentlichen.");
            if (mediaUsed(draft).contains(name)) throw new AppApiManager.ApiError(409, "Das Bild wird im Entwurf verwendet. Erst aus dem Baustein entfernen.");
        }
        Files.deleteIfExists(mediaDir.resolve(name));
        Files.deleteIfExists(mediaDir.resolve(name + ".name"));
        plugin.expansionAudit(actor, null, "Website-Bild gelöscht", name);
        return Map.of();
    }

    private Map<String, Object> labelMedia(String name, String label) throws IOException {
        if (!MEDIA_NAME.matcher(name).matches() || !Files.isRegularFile(mediaDir.resolve(name))) throw new IllegalArgumentException("Bild nicht gefunden");
        String clean = plain(label, 80, false);
        if (clean.isEmpty()) Files.deleteIfExists(mediaDir.resolve(name + ".name"));
        else Files.writeString(mediaDir.resolve(name + ".name"), clean);
        return Map.of();
    }

    /** Server thread. */
    void serverSettings(Map<String, Object> body, String actor) {
        boolean on = body.containsKey("enabled") ? Boolean.TRUE.equals(body.get("enabled")) : enabled();
        int port = body.containsKey("port") ? (int) number(body.get("port"), port()) : port();
        validatePort(port);
        String bind = body.containsKey("bind") ? plain(body.get("bind"), 64, false) : bind();
        if (bind.isEmpty()) bind = "0.0.0.0";
        if (!bind.matches("[0-9A-Fa-f:.]{2,45}")) throw new IllegalArgumentException("Bind-Adresse muss eine IP sein (0.0.0.0 = alle).");
        boolean proxy = body.containsKey("trustProxy") ? Boolean.TRUE.equals(body.get("trustProxy")) : trustProxy();
        String publicUrl = body.containsKey("publicUrl") ? url(body.get("publicUrl")).replaceAll("/+$", "") : publicUrl();
        if (!publicUrl.isEmpty() && !publicUrl.matches("https?://[^/]+")) throw new IllegalArgumentException("Öffentliche Adresse nur als https://domain (ohne Pfad).");
        plugin.getConfig().set(ROOT + "enabled", on);
        plugin.getConfig().set(ROOT + "port", port);
        plugin.getConfig().set(ROOT + "bind", bind);
        plugin.getConfig().set(ROOT + "trust-proxy", proxy);
        plugin.getConfig().set(ROOT + "public-url", publicUrl);
        plugin.saveConfig();
        plugin.expansionAudit(actor, null, "Website-Server eingestellt", (on ? "an" : "aus") + " · Port " + port + " · " + bind + (publicUrl.isEmpty() ? "" : " · " + publicUrl));
        reload();
    }

    // ================================================================ preview on the admin port

    boolean servesPreview(String path) { return path.startsWith("/site-preview/"); }

    /** Sandboxed preview document for the web panel frame. The token is the capability; it expires after 30 minutes. */
    void servePreview(HttpExchange x, String path) throws Exception {
        String token = path.substring("/site-preview/".length());
        Preview preview = token.matches("[0-9a-f]{36}") ? previews.get(token) : null;
        byte[] body;
        int code = 200;
        if (preview == null || preview.expires < System.currentTimeMillis()) {
            code = 404;
            body = "<!DOCTYPE html><meta charset=utf-8><p style=\"font-family:sans-serif;color:#888\">Vorschau abgelaufen – bitte neu laden.</p>".getBytes(StandardCharsets.UTF_8);
        } else {
            String lang = "en".equals(AppApiManager.query(x.getRequestURI()).get("lang")) ? "en" : "de";
            body = previewDocument(preview.site, preview.page, lang).getBytes(StandardCharsets.UTF_8);
        }
        var h = x.getResponseHeaders();
        h.set("Content-Type", "text/html; charset=utf-8");
        h.set("Cache-Control", "no-store");
        h.set("X-Content-Type-Options", "nosniff");
        h.set("Referrer-Policy", "no-referrer");
        h.set("Content-Security-Policy", "sandbox allow-scripts allow-popups allow-popups-to-escape-sandbox; default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; "
            + "img-src data: https:; frame-src https://www.youtube-nocookie.com; base-uri 'none'; form-action 'none'; frame-ancestors 'self'");
        x.sendResponseHeaders(code, body.length);
        try (var out = x.getResponseBody()) { out.write(body); }
    }

    // ================================================================ AI

    @SuppressWarnings("unchecked")
    private Map<String, Object> ai(Map<String, Object> body) throws Exception {
        OpenAiIntegration ai = plugin.openAiIntegration();
        if (ai == null || !ai.configured()) throw new AppApiManager.ApiError(409, "KI ist nicht eingerichtet (OpenAI-Schlüssel in den KI-Einstellungen).");
        String kind = String.valueOf(body.getOrDefault("kind", "text"));
        String prompt = plain(body.get("prompt"), 2000, true);
        if (prompt.length() < 4) throw new IllegalArgumentException("Bitte beschreiben, was entstehen soll.");
        Map<String, Object> site = currentDraft();
        String context = "Server: " + site.getOrDefault("name", "") + "\nAdresse: " + site.getOrDefault("address", "") + "\nSlogan: " + text(site.get("tagline"), "de");
        Map<String, Object> str = Map.of("type", "string");
        Map<String, Object> schema;
        String instructions;
        if (kind.equals("html")) {
            schema = SimplexAdminSuite.appMap("type", "object", "additionalProperties", false, "required", List.of("titleDE", "titleEN", "htmlDE", "htmlEN"),
                "properties", SimplexAdminSuite.appMap("titleDE", str, "titleEN", str, "htmlDE", str, "htmlEN", str));
            instructions = "Du gestaltest Inhalte für die Website eines Minecraft-Servers im hochwertigen Minecraft-Stil. Erzeuge HTML-Fragmente (kein <html>, <head>, <body>, "
                + "keine Skripte, keine Event-Attribute, keine style-Attribute, keine externen Schriftarten). Erlaubt: h2,h3,h4,p,ul,ol,li,strong,em,a,img,blockquote,"
                + "table,thead,tbody,tr,th,td,div,span,section,figure,figcaption,hr,br,details,summary,code,kbd,mark. Nutze diese CSS-Klassen der Seite: "
                + "mc-card (Karte), mc-grid (Raster), mc-badge (Plakette), mc-button (Button-Link), mc-pixel (Pixelschrift), mc-muted (gedämpft), mc-center, "
                + "mc-accent (Akzentfarbe), mc-gold, mc-red, mc-aqua (Minecraft-Farben). Liefere deutsche und englische Fassung mit gleichem Aufbau. Erfinde keine "
                + "Fakten über den Server (Zahlen, Daten, Namen), die nicht im Kontext stehen – nutze sonst neutrale Platzhalter in eckigen Klammern.";
        } else {
            schema = SimplexAdminSuite.appMap("type", "object", "additionalProperties", false, "required", List.of("titleDE", "titleEN", "textDE", "textEN"),
                "properties", SimplexAdminSuite.appMap("titleDE", str, "titleEN", str, "textDE", str, "textEN", str));
            instructions = "Du schreibst Texte für die Website eines Minecraft-Servers. Lebendig, freundlich, präzise, nicht kitschig. Formatierung nur: **fett**, *kursiv*, "
                + "[Linktext](https://…), Zeilen mit '- ' als Liste, Leerzeile für Absätze. Liefere Titel und Text auf Deutsch und Englisch. Erfinde keine Fakten über "
                + "den Server (Zahlen, Daten, Namen), die nicht im Kontext stehen – nutze sonst Platzhalter in eckigen Klammern.";
        }
        Map<String, Object> answer = ai.assistantStructured(instructions, context + "\n\nAuftrag:\n" + prompt, schema, kind.equals("html") ? 3000 : 1400);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("title", SimplexAdminSuite.appMap("de", plain(answer.get("titleDE"), 200, false), "en", plain(answer.get("titleEN"), 200, false)));
        if (kind.equals("html")) out.put("html", SimplexAdminSuite.appMap("de", plain(answer.get("htmlDE"), 60000, true), "en", plain(answer.get("htmlEN"), 60000, true)));
        else out.put("text", SimplexAdminSuite.appMap("de", plain(answer.get("textDE"), 8000, true), "en", plain(answer.get("textEN"), 8000, true)));
        out.put("kind", kind);
        return out;
    }

    // ================================================================ command

    boolean command(CommandSender sender, String[] args) {
        if (!plugin.has(sender, "simplexadminsuite.website")) { sender.sendMessage(plugin.prefix() + "Keine Berechtigung (simplexadminsuite.website)."); return true; }
        String op = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        try {
            switch (op) {
                case "an", "on", "start" -> { serverSettings(SimplexAdminSuite.appMap("enabled", true), sender.getName()); sender.sendMessage(plugin.prefix() + "§aWebsite wird auf Port " + port() + " gestartet."); }
                case "aus", "off", "stop" -> { serverSettings(SimplexAdminSuite.appMap("enabled", false), sender.getName()); sender.sendMessage(plugin.prefix() + "§aWebsite ausgeschaltet. Inhalte bleiben erhalten."); }
                case "port" -> {
                    if (args.length < 2) { sender.sendMessage(plugin.prefix() + "/sas website port <1–65535>"); return true; }
                    serverSettings(SimplexAdminSuite.appMap("port", Integer.parseInt(args[1])), sender.getName());
                    sender.sendMessage(plugin.prefix() + "§aWebsite-Port ist jetzt " + port() + ". Port beim Hoster freigeben (bei UltraServers: Allocation mit HTTP-Haken).");
                }
                case "veröffentlichen", "veroeffentlichen", "publish" -> { save(Map.of(), sender.getName(), true); sender.sendMessage(plugin.prefix() + "§aEntwurf veröffentlicht."); }
                default -> {
                    sender.sendMessage(plugin.prefix() + "§fWebsite §7· " + (running() ? "§a" : "§c") + status);
                    sender.sendMessage("§7Port §f" + port() + " §7· Bind §f" + bind() + (publicUrl().isEmpty() ? "" : " §7· §f" + publicUrl()));
                    sender.sendMessage("§8Bearbeiten in App oder Webpanel → Website. /sas website an|aus|port <Port>|veröffentlichen");
                }
            }
        } catch (RuntimeException e) { sender.sendMessage(plugin.prefix() + "§c" + e.getMessage()); }
        return true;
    }

    List<String> complete(String[] args) {
        if (args.length == 1) return SimplexAdminSuite.filterStatic(List.of("status", "an", "aus", "port", "veröffentlichen"), args[0]);
        if (args.length == 2 && args[0].equalsIgnoreCase("port")) return SimplexAdminSuite.filterStatic(List.of("8080", "8880", "2052", "2082", "80"), args[1]);
        return List.of();
    }

    // ================================================================ util

    static String sha256(byte[] data) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
