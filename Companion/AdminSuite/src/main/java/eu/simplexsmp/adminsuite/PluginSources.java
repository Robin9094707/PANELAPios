package eu.simplexsmp.adminsuite;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 11.0.0: looks up plugins on Modrinth, Hangar, SpigotMC (Spiget), GitHub and GeyserMC. Every site is optional:
 * a failing site is reported and skipped, the others still answer. No Bukkit here, so the harness can replay replies.
 */
final class PluginSources {
    interface Fetcher { Object json(String url, Object body) throws Exception; }
    /** How sure we are that the project really is this plugin. */
    enum Trust { HASH, FIXED, LINK, NAME }
    record Installed(String name, String version, String website, List<String> authors, String sha1, String sha256, String filename) { }
    record Release(String source, String project, String title, String page, Trust trust, String version, long published, String changelog, List<String> gameVersions,
                   boolean prerelease, String url, String algorithm, String checksum, String filename, long size, boolean manualOnly, String hint) {
        Release trusted(Trust t) { return new Release(source, project, title, page, t, version, published, changelog, gameVersions, prerelease, url, algorithm, checksum, filename, size, manualOnly, hint); }
    }
    static final List<String> SOURCES = List.of("modrinth", "hangar", "spigot", "github", "geysermc");
    private static final Set<String> HOSTS = Set.of("cdn.modrinth.com", "cdn-raw.modrinth.com", "hangar.papermc.io", "hangarcdn.papermc.io", "api.spiget.org", "cdn.spiget.org", "github.com", "objects.githubusercontent.com",
        "release-assets.githubusercontent.com", "api.github.com", "download.geysermc.org");
    /** Well-known plugins whose plugin.yml names no usable project page. */
    private static final Map<String, String> KNOWN = Map.ofEntries(Map.entry("vault", "github:MilkBowl/Vault"), Map.entry("protocollib", "github:dmulloy2/ProtocolLib"), Map.entry("essentials", "modrinth:essentialsx"),
        Map.entry("essentialschat", "github:EssentialsX/Essentials"), Map.entry("essentialsspawn", "github:EssentialsX/Essentials"), Map.entry("luckperms", "modrinth:luckperms"), Map.entry("viaversion", "hangar:ViaVersion"), Map.entry("viabackwards", "hangar:ViaBackwards"),
        Map.entry("viarewind", "hangar:ViaRewind"), Map.entry("worldedit", "modrinth:worldedit"), Map.entry("worldguard", "modrinth:worldguard"), Map.entry("placeholderapi", "hangar:PlaceholderAPI"), Map.entry("coreprotect", "modrinth:coreprotect"),
        Map.entry("bluemap", "modrinth:bluemap"), Map.entry("chunky", "modrinth:chunky"), Map.entry("spark", "modrinth:spark"), Map.entry("voicechat", "modrinth:simple-voice-chat"), Map.entry("geyserspigot", "geysermc:geyser"),
        Map.entry("floodgate", "geysermc:floodgate"), Map.entry("lands", "spigot:53313"), Map.entry("votifier", "github:NuVotifier/NuVotifier"), Map.entry("discordsrv", "modrinth:discordsrv"), Map.entry("skinsrestorer", "modrinth:skinsrestorer"),
        Map.entry("citizens", "spigot:13811"), Map.entry("holographicdisplays", "github:filoghost/HolographicDisplays"), Map.entry("decentholograms", "modrinth:decentholograms"), Map.entry("grimac", "modrinth:grimac"));

    private final Fetcher http;
    private final String server;
    final Map<String, String> errors = new LinkedHashMap<>();
    PluginSources(Fetcher http, String server) { this.http = http; this.server = server; }

    static boolean allowedHost(URI uri) { return "https".equals(uri.getScheme()) && uri.getUserInfo() == null && uri.getHost() != null && (uri.getPort() == -1 || uri.getPort() == 443) && HOSTS.contains(uri.getHost().toLowerCase(Locale.ROOT)); }

    /** Validates "source:project" entered by an admin. */
    static String[] parseLink(String text) {
        String t = text == null ? "" : text.strip();
        String[][] pages = {{"https?://(?:www\\.)?modrinth\\.com/(?:plugin|mod|project|datapack)/([A-Za-z0-9_-]{1,100})", "modrinth"}, {"https?://hangar\\.papermc\\.io/[A-Za-z0-9_-]+/([A-Za-z0-9_.-]{1,100})", "hangar"},
            {"https?://(?:www\\.)?spigotmc\\.org/resources/(?:[^/]*?\\.)?([0-9]{1,15})", "spigot"}, {"https?://(?:www\\.)?github\\.com/([A-Za-z0-9_.-]{1,39}/[A-Za-z0-9_.-]{1,100}?)(?:\\.git)?(?=/|$|#|\\?)", "github"}};
        for (String[] p : pages) { Matcher m = Pattern.compile("^" + p[0]).matcher(t); if (m.find()) return new String[]{p[1], m.group(1)}; }
        int colon = t.indexOf(':');
        if (colon > 0) {
            String source = t.substring(0, colon).toLowerCase(Locale.ROOT), id = t.substring(colon + 1);
            boolean ok = switch (source) { case "modrinth" -> id.matches("[A-Za-z0-9_-]{1,100}"); case "hangar" -> id.matches("[A-Za-z0-9_.-]{1,100}"); case "spigot" -> id.matches("[0-9]{1,15}");
                case "github" -> id.matches("[A-Za-z0-9_.-]{1,39}/[A-Za-z0-9_.-]{1,100}"); case "geysermc" -> id.matches("geyser|floodgate"); default -> false; };
            if (ok) return new String[]{source, id};
        }
        return null;
    }

    /** Modrinth can identify files by checksum, so all plugins are asked in one request. */
    Map<String, Release> byHash(Collection<Installed> plugins) {
        Map<String, Release> out = new HashMap<>();
        List<String> hashes = plugins.stream().map(Installed::sha1).filter(h -> h != null && !h.isEmpty()).distinct().toList();
        if (hashes.isEmpty()) return out;
        try {
            Map<?, ?> known = map(http.json("https://api.modrinth.com/v2/version_files", Map.of("hashes", hashes, "algorithm", "sha1")));
            if (known.isEmpty()) return out;
            Map<String, String> project = new HashMap<>();
            known.forEach((hash, version) -> project.put(String.valueOf(hash), text(map(version), "project_id")));
            Map<String, Map<?, ?>> projects = new HashMap<>();
            String ids = DiscordBotManager.Json.stringify(new ArrayList<>(new TreeSet<>(project.values())));
            for (Object p : list(http.json("https://api.modrinth.com/v2/projects?ids=" + enc(ids), null))) projects.put(text(map(p), "id"), map(p));
            for (var e : project.entrySet()) {
                Release r = modrinthLatest(e.getValue(), projects.get(e.getValue()), Trust.HASH);
                if (r != null) out.put(e.getKey(), r);
            }
        } catch (Exception e) { fail("modrinth", e); }
        return out;
    }

    /** All matching projects of one plugin, best first. {@code fixed}: a link chosen by the admin wins alone. */
    List<Release> find(Installed plugin, Release hashed, String fixed) {
        List<Release> out = new ArrayList<>();
        String[] link = parseLink(fixed);
        if (link != null) { add(out, link[0], link[1], Trust.FIXED, plugin); return sort(out, plugin); }
        if (hashed != null) out.add(hashed);
        String[] known = parseLink(KNOWN.getOrDefault(UpdateLogic.identity(plugin.name()), ""));
        if (known != null && (hashed == null || !hashed.source().equals(known[0]))) add(out, known[0], known[1], Trust.LINK, plugin);
        String[] website = parseLink(plugin.website());
        if (website != null && out.stream().noneMatch(r -> r.source().equals(website[0]))) add(out, website[0], website[1], Trust.LINK, plugin);
        for (String source : List.of("modrinth", "hangar", "spigot")) {
            if (out.stream().anyMatch(r -> r.source().equals(source))) continue;
            try { String id = search(source, plugin); if (id != null) add(out, source, id, Trust.NAME, plugin); }
            catch (Exception e) { fail(source, e); }
        }
        return sort(out, plugin);
    }
    private void add(List<Release> out, String source, String id, Trust trust, Installed plugin) {
        try { Release r = latest(source, id, trust, plugin); if (r != null) out.add(r); }
        catch (Exception e) { fail(source, e); }
    }
    /** Confirmed projects first, then the newest version for this server, then the ones that can be verified. */
    private List<Release> sort(List<Release> rows, Installed plugin) {
        rows.sort(Comparator.comparing((Release r) -> r.trust() == Trust.NAME).thenComparing(r -> Boolean.FALSE.equals(UpdateLogic.supports(r.gameVersions(), server)))
            .thenComparing((a, b) -> UpdateLogic.compare(b.version(), a.version())).thenComparing(Release::manualOnly).thenComparing(r -> r.checksum().isEmpty()));
        return rows;
    }

    String search(String source, Installed plugin) throws Exception {
        String q = plugin.name();
        switch (source) {
            case "modrinth" -> {
                Object reply = http.json("https://api.modrinth.com/v2/search?limit=10&query=" + enc(q) + "&facets=" + enc("[[\"project_type:plugin\"]]"), null);
                for (Object hit : list(map(reply).get("hits"))) { Map<?, ?> m = map(hit); if (UpdateLogic.sameName(q, text(m, "title")) || UpdateLogic.sameName(q, text(m, "slug"))) return text(m, "project_id"); }
            }
            case "hangar" -> {
                Object reply = http.json("https://hangar.papermc.io/api/v1/projects?limit=10&query=" + enc(q), null);
                for (Object hit : list(map(reply).get("result"))) { Map<?, ?> m = map(hit); if (UpdateLogic.sameName(q, text(m, "name"))) return text(map(m.get("namespace")), "slug"); }
            }
            case "spigot" -> {
                Object reply = http.json("https://api.spiget.org/v2/search/resources/" + enc(q).replace("+", "%20") + "?field=name&size=20&sort=-downloads&fields=id,name,downloads", null);
                for (Object hit : list(reply)) { Map<?, ?> m = map(hit); if (UpdateLogic.sameName(q, text(m, "name").split("\\s[|•–-]\\s|[|➤»★⭐]")[0])) return Long.toString(number(m.get("id"))); }
            }
            default -> { }
        }
        return null;
    }

    Release latest(String source, String id, Trust trust, Installed plugin) throws Exception {
        return switch (source) {
            case "modrinth" -> modrinthLatest(id, map(http.json("https://api.modrinth.com/v2/project/" + enc(id), null)), trust);
            case "hangar" -> hangar(id, trust);
            case "spigot" -> spigot(id, trust);
            case "github" -> github(id, trust, plugin);
            case "geysermc" -> geyser(id, trust);
            default -> null;
        };
    }

    private Release modrinthLatest(String id, Map<?, ?> project, Trust trust) throws Exception {
        List<?> versions = list(http.json("https://api.modrinth.com/v2/project/" + enc(id) + "/version?loaders=" + enc("[\"paper\",\"folia\",\"purpur\",\"spigot\",\"bukkit\"]"), null));
        Map<?, ?> best = null; boolean bestFits = false, bestStable = false;
        for (Object o : versions) {
            Map<?, ?> v = map(o);
            boolean fits = Boolean.TRUE.equals(UpdateLogic.supports(strings(v.get("game_versions")), server)), stable = text(v, "version_type").equals("release");
            // The API answers newest first; a stable build for this server always wins.
            if (best == null || fits && !bestFits || fits == bestFits && stable && !bestStable) { best = v; bestFits = fits; bestStable = stable; }
        }
        if (best == null) return null;
        Map<?, ?> file = Map.of();
        for (Object f : list(best.get("files"))) if (text(map(f), "filename").endsWith(".jar") && (file.isEmpty() || Boolean.TRUE.equals(map(f).get("primary")))) file = map(f);
        String slug = project == null ? id : text(project, "slug").isEmpty() ? id : text(project, "slug");
        return new Release("modrinth", id, project == null ? "" : text(project, "title"), "https://modrinth.com/plugin/" + slug, trust, text(best, "version_number"), time(best.get("date_published")), cut(text(best, "changelog")),
            strings(best.get("game_versions")), !bestStable, text(file, "url"), "SHA-512", text(map(file.get("hashes")), "sha512").toLowerCase(Locale.ROOT), text(file, "filename"), number(file.get("size")), file.isEmpty(), file.isEmpty() ? "Kein JAR hinterlegt" : "");
    }

    private Release hangar(String slug, Trust trust) throws Exception {
        Map<?, ?> reply = map(http.json("https://hangar.papermc.io/api/v1/projects/" + enc(slug) + "/versions?limit=15&platform=PAPER", null));
        Map<?, ?> best = null; boolean bestFits = false, bestStable = false;
        for (Object o : list(reply.get("result"))) {
            Map<?, ?> v = map(o); List<String> games = strings(map(v.get("platformDependencies")).get("PAPER"));
            boolean fits = Boolean.TRUE.equals(UpdateLogic.supports(games, server)), stable = text(map(v.get("channel")), "name").equalsIgnoreCase("Release");
            if (best == null || fits && !bestFits || fits == bestFits && stable && !bestStable) { best = v; bestFits = fits; bestStable = stable; }
        }
        if (best == null) return null;
        Map<?, ?> file = map(map(best.get("downloads")).get("PAPER")), info = map(file.get("fileInfo"));
        String url = text(file, "downloadUrl"), owner = "";
        try { owner = text(map(map(http.json("https://hangar.papermc.io/api/v1/projects/" + enc(slug), null)).get("namespace")), "owner"); } catch (Exception ignored) { /* only for the link */ }
        return new Release("hangar", slug, slug, "https://hangar.papermc.io/" + (owner.isEmpty() ? "?query=" + enc(slug) : owner + "/" + slug), trust, text(best, "name"), time(best.get("createdAt")), cut(text(best, "description")), strings(map(best.get("platformDependencies")).get("PAPER")),
            !bestStable, url, "SHA-256", text(info, "sha256Hash").toLowerCase(Locale.ROOT), text(info, "name"), number(info.get("sizeBytes")), url.isEmpty(), url.isEmpty() ? "Der Autor verlinkt auf eine externe Seite" : "");
    }

    private Release spigot(String id, Trust trust) throws Exception {
        Map<?, ?> resource = map(http.json("https://api.spiget.org/v2/resources/" + id + "?fields=id,name,testedVersions,external,premium,file,updateDate", null));
        Map<?, ?> version = map(http.json("https://api.spiget.org/v2/resources/" + id + "/versions/latest", null));
        if (text(version, "name").isEmpty()) return null;
        boolean premium = Boolean.TRUE.equals(resource.get("premium")), external = Boolean.TRUE.equals(resource.get("external"));
        String changelog = "";
        try { Object update = http.json("https://api.spiget.org/v2/resources/" + id + "/updates/latest?fields=title,description", null);
            String html = text(map(update), "description"); if (!html.isEmpty()) html = new String(Base64.getMimeDecoder().decode(html), StandardCharsets.UTF_8);
            changelog = cut(text(map(update), "title") + "\n" + html.replaceAll("(?i)<br\\s*/?>|</li>|</p>", "\n").replaceAll("<[^>]+>", "").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")); }
        catch (Exception ignored) { /* change notes are optional */ }
        return new Release("spigot", id, text(resource, "name"), "https://www.spigotmc.org/resources/" + id + "/", trust, text(version, "name"), number(version.get("releaseDate")) * 1000L, changelog, families(strings(resource.get("testedVersions"))),
            UpdateLogic.prerelease(text(version, "name")), premium || external ? "" : "https://api.spiget.org/v2/resources/" + id + "/download", "", "", "", 0, premium || external,
            premium ? "Kaufplugin: bei SpigotMC anmelden und herunterladen" : external ? "Der Autor verlinkt auf eine externe Seite" : "");
    }
    /** SpigotMC only knows "26" or "26.3" as a family; patch releases belong to it. */
    private static List<String> families(List<String> versions) { List<String> out = new ArrayList<>(versions); for (String v : versions) if (v.matches("[0-9]+(\\.[0-9]+)?")) out.add(v + ".x"); return out; }

    private Release github(String repo, Trust trust, Installed plugin) throws Exception {
        Map<?, ?> r = map(http.json("https://api.github.com/repos/" + repo + "/releases/latest", null));
        if (text(r, "tag_name").isEmpty()) return null;
        Map<?, ?> file = asset(list(r.get("assets")), plugin);
        String digest = text(file, "digest");
        return new Release("github", repo, repo, "https://github.com/" + repo + "/releases", trust, text(r, "tag_name"), time(r.get("published_at")), cut(text(r, "body")), List.of(), Boolean.TRUE.equals(r.get("prerelease")),
            text(file, "browser_download_url"), digest.startsWith("sha256:") ? "SHA-256" : "", digest.startsWith("sha256:") ? digest.substring(7) : "", text(file, "name"), number(file.get("size")), file.isEmpty(), file.isEmpty() ? "Mehrere oder keine passenden Dateien" : "");
    }
    /** Exactly one server JAR has to match; sources, API and other platforms are left out. */
    static Map<?, ?> asset(List<?> assets, Installed plugin) {
        List<Map<?, ?>> jars = new ArrayList<>();
        for (Object a : assets) { String n = text(map(a), "name").toLowerCase(Locale.ROOT); if (n.endsWith(".jar") && !n.matches(".*(sources|javadoc|-api|fabric|neoforge|forge|velocity|bungee|sponge|mod-).*")) jars.add(map(a)); }
        if (jars.size() == 1) return jars.get(0);
        String want = plugin == null ? "" : UpdateLogic.identity(plugin.name());
        List<Map<?, ?>> named = jars.stream().filter(j -> UpdateLogic.identity(text(j, "name").replaceAll("(?i)[-_ ]?v?[0-9].*$|\\.jar$", "")).equals(want)).toList();
        if (named.size() == 1) return named.get(0);
        List<Map<?, ?>> paper = jars.stream().filter(j -> text(j, "name").toLowerCase(Locale.ROOT).matches(".*(paper|bukkit|spigot).*")).toList();
        return paper.size() == 1 ? paper.get(0) : Map.of();
    }

    private Release geyser(String id, Trust trust) throws Exception {
        Map<?, ?> r = map(http.json("https://download.geysermc.org/v2/projects/" + id + "/versions/latest/builds/latest", null));
        Map<?, ?> file = map(map(r.get("downloads")).get("spigot"));
        StringBuilder log = new StringBuilder();
        for (Object c : list(r.get("changes"))) log.append("• ").append(text(map(c), "summary")).append('\n');
        return new Release("geysermc", id, id.equals("geyser") ? "Geyser" : "Floodgate", "https://geysermc.org/download", trust, text(r, "version") + " Build " + number(r.get("build")), time(r.get("time")), cut(log.toString()), List.of(), false,
            "https://download.geysermc.org/v2/projects/" + id + "/versions/latest/builds/latest/downloads/spigot", "SHA-256", text(file, "sha256").toLowerCase(Locale.ROOT), text(file, "name"), 0, false, "");
    }

    /** Newest release of a Maven library (for libraries a plugin declares in plugin.yml). */
    static String mavenRelease(String metadata) {
        Matcher m = Pattern.compile("<release>([^<]{1,80})</release>").matcher(metadata == null ? "" : metadata);
        if (m.find() && !UpdateLogic.prerelease(m.group(1))) return m.group(1);
        String best = ""; m = Pattern.compile("<version>([^<]{1,80})</version>").matcher(metadata == null ? "" : metadata);
        while (m.find()) if (!UpdateLogic.prerelease(m.group(1)) && !m.group(1).matches("(?i).*(m[0-9]+|cr[0-9]*|ea).*") && (best.isEmpty() || UpdateLogic.compare(m.group(1), best) > 0)) best = m.group(1);
        return best;
    }

    private void fail(String source, Exception e) { synchronized (errors) { errors.putIfAbsent(source, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()); } }
    static Map<?, ?> map(Object o) { return o instanceof Map<?, ?> m ? m : Map.of(); }
    static List<?> list(Object o) { return o instanceof List<?> l ? l : List.of(); }
    static String text(Map<?, ?> m, String key) { Object v = m.get(key); return v == null ? "" : String.valueOf(v); }
    static long number(Object o) { return o instanceof Number n ? n.longValue() : 0; }
    static List<String> strings(Object o) { List<String> out = new ArrayList<>(); for (Object v : list(o)) out.add(String.valueOf(v)); return out; }
    private static long time(Object o) { try { return Instant.parse(String.valueOf(o)).toEpochMilli(); } catch (RuntimeException e) { try { return java.time.OffsetDateTime.parse(String.valueOf(o)).toInstant().toEpochMilli(); } catch (RuntimeException again) { return 0; } } }
    private static String cut(String s) { String t = s.strip(); return t.length() > 4000 ? t.substring(0, 3999) + "…" : t; }
    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
