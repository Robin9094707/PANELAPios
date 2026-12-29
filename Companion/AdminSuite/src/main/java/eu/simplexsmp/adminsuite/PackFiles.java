package eu.simplexsmp.adminsuite;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** 11.0.0: reading, checking and editing pack archives. Never extracts to disk; pure Java for the harness. */
final class PackFiles {
    static final long MAX = 250L * 1024 * 1024;
    private static final long MAX_UNPACKED = 1500L * 1024 * 1024;
    private static final int MAX_ENTRIES = 60_000, MAX_TEXT = 512 * 1024;
    private static final Set<String> TEXT = Set.of("json", "mcmeta", "lang", "txt", "properties", "fsh", "vsh", "glsl", "material", "md");
    record Info(String type, String title, String description, String version, String uuid, int entries, long unpacked, List<String> warnings) { }
    private PackFiles() { }

    static boolean safeName(String name) {
        return name != null && !name.isEmpty() && name.length() <= 512 && !name.startsWith("/") && !name.contains("\\") && !name.contains("\0") && !name.matches("(^|.*/)\\.\\.(/.*|$)") && !name.matches("^[A-Za-z]:.*");
    }
    static boolean editable(String name) { int dot = name.lastIndexOf('.'); return dot > 0 && TEXT.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT)); }

    /** Recognises Java (pack.mcmeta) and Bedrock (manifest.json) and rejects archives a client would not accept. */
    static Info inspect(Path file) throws IOException {
        if (Files.size(file) > MAX) throw new IOException("Ein Ressourcenpaket darf höchstens 250 MB groß sein.");
        List<String> warnings = new ArrayList<>();
        try (ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
            if (zip.size() == 0 || zip.size() > MAX_ENTRIES) throw new IOException("Das Archiv ist leer oder enthält zu viele Dateien.");
            long unpacked = 0; String java = null, bedrock = null; Set<String> seen = new HashSet<>();
            for (var all = zip.entries(); all.hasMoreElements(); ) {
                ZipEntry e = all.nextElement(); String name = e.getName();
                if (!safeName(name) || !seen.add(name)) throw new IOException("Das Archiv enthält ungültige oder doppelte Pfade.");
                unpacked += Math.max(0, e.getSize());
                if (unpacked > MAX_UNPACKED) throw new IOException("Das Archiv ist entpackt zu groß.");
                if (name.equals("pack.mcmeta")) java = name;
                if (name.equals("manifest.json") || name.endsWith("/manifest.json") && name.indexOf('/') == name.lastIndexOf('/') && bedrock == null) bedrock = name;
                if (name.endsWith("/pack.mcmeta") && java == null) warnings.add("pack.mcmeta liegt in einem Unterordner. Das Paket muss direkt gezippt werden.");
            }
            if (java != null) {
                Map<?, ?> pack = map(map(json(zip, java)).get("pack"));
                if (pack.isEmpty()) throw new IOException("pack.mcmeta ist ungültig.");
                String format = pack.containsKey("max_format") ? value(pack.get("min_format")) + "–" + value(pack.get("max_format")) : value(pack.get("pack_format"));
                return new Info("java", "", text(pack.get("description")), format, "", zip.size(), unpacked, List.of());
            }
            if (bedrock != null) {
                Map<?, ?> root = map(json(zip, bedrock)), header = map(root.get("header"));
                String uuid = String.valueOf(header.get("uuid"));
                try { UUID.fromString(uuid); } catch (IllegalArgumentException e) { throw new IOException("manifest.json enthält keine gültige UUID."); }
                boolean resources = false;
                for (Object m : list(root.get("modules"))) resources |= "resources".equals(map(m).get("type"));
                if (!resources) throw new IOException("Dieses Bedrock-Paket ist kein Ressourcenpaket (Modul „resources“ fehlt).");
                List<String> v = new ArrayList<>(); for (Object n : list(header.get("version"))) v.add(value(n));
                return new Info("bedrock", text(header.get("name")), text(header.get("description")), v.isEmpty() ? value(header.get("version")) : String.join(".", v), uuid, zip.size(), unpacked, List.of());
            }
            throw new IOException(warnings.isEmpty() ? "Weder pack.mcmeta (Java) noch manifest.json (Bedrock) gefunden." : warnings.get(0));
        } catch (ZipException e) { throw new IOException("Die Datei ist kein lesbares ZIP- oder MCPACK-Archiv."); }
    }
    private static Object json(ZipFile zip, String name) throws IOException {
        try { return DiscordBotManager.Json.parse(read(zip, name).replaceFirst("^\uFEFF", "")); }
        catch (RuntimeException e) { throw new IOException(name + " ist kein gültiges JSON."); }
    }
    private static String read(ZipFile zip, String name) throws IOException {
        ZipEntry e = zip.getEntry(name); if (e == null || e.isDirectory()) throw new FileNotFoundException("Datei im Paket nicht gefunden.");
        try (InputStream in = zip.getInputStream(e)) {
            byte[] data = in.readNBytes(MAX_TEXT + 1); if (data.length > MAX_TEXT) throw new IOException("Datei ist für den Editor zu groß.");
            return new String(data, StandardCharsets.UTF_8);
        }
    }
    static String readText(Path file, String name) throws IOException {
        if (!safeName(name) || !editable(name)) throw new IOException("Diese Datei kann nicht als Text geöffnet werden.");
        try (ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) { return read(zip, name); }
    }
    static List<Map<String, Object>> entries(Path file, String query, int limit) throws IOException {
        String q = query == null ? "" : query.toLowerCase(Locale.ROOT); List<Map<String, Object>> out = new ArrayList<>();
        try (ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
            for (var all = zip.entries(); all.hasMoreElements() && out.size() < limit; ) {
                ZipEntry e = all.nextElement();
                if (!e.isDirectory() && (q.isEmpty() || e.getName().toLowerCase(Locale.ROOT).contains(q))) out.add(SimplexAdminSuite.appMap("name", e.getName(), "size", Math.max(0, e.getSize()), "editable", editable(e.getName()) && e.getSize() <= MAX_TEXT));
            }
        }
        out.sort(Comparator.comparing((Map<String, Object> r) -> !String.valueOf(r.get("name")).matches("pack\\.mcmeta|manifest\\.json")).thenComparing(r -> String.valueOf(r.get("name"))));
        return out;
    }
    static byte[] icon(Path file) {
        try (ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
            for (String n : List.of("pack.png", "pack_icon.png")) { ZipEntry e = zip.getEntry(n); if (e != null && e.getSize() <= 2_000_000) try (InputStream in = zip.getInputStream(e)) { byte[] b = in.readNBytes(2_000_000); return b.length > 8 && (b[0] & 255) == 0x89 && b[1] == 'P' ? b : null; } }
        } catch (IOException ignored) { }
        return null;
    }
    /** Writes a complete new archive; the caller replaces the old one only after a successful check. */
    static void replaceText(Path source, Path target, String name, String content) throws IOException {
        if (!safeName(name) || !editable(name)) throw new IOException("Diese Datei kann nicht bearbeitet werden.");
        byte[] fresh = content.getBytes(StandardCharsets.UTF_8); if (fresh.length > MAX_TEXT) throw new IOException("Der Text ist zu lang.");
        if (name.matches(".*\\.(json|mcmeta)$")) try { DiscordBotManager.Json.parse(content); } catch (RuntimeException e) { throw new IOException("Kein gültiges JSON: " + e.getMessage()); }
        boolean found = false;
        try (ZipFile zip = new ZipFile(source.toFile(), StandardCharsets.UTF_8); ZipOutputStream out = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(target)), StandardCharsets.UTF_8)) {
            for (var all = zip.entries(); all.hasMoreElements(); ) {
                ZipEntry e = all.nextElement(), copy = new ZipEntry(e.getName()); copy.setTime(e.getTime() < 0 ? 0 : e.getTime());
                out.putNextEntry(copy);
                if (e.getName().equals(name)) { out.write(fresh); found = true; } else if (!e.isDirectory()) try (InputStream in = zip.getInputStream(e)) { in.transferTo(out); }
                out.closeEntry();
            }
        }
        if (!found) throw new FileNotFoundException("Datei im Paket nicht gefunden.");
    }
    /** Bedrock clients cache packs by UUID and version, so changed content needs a new version number. */
    static String bumped(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
            if (zip.getEntry("manifest.json") == null) return null;
            Map<String, Object> root = new LinkedHashMap<>(); map(json(zip, "manifest.json")).forEach((k, v) -> root.put(String.valueOf(k), v));
            Map<String, Object> header = new LinkedHashMap<>(); map(root.get("header")).forEach((k, v) -> header.put(String.valueOf(k), v));
            if (!(header.get("version") instanceof List<?> l) || l.size() != 3 || !(l.get(2) instanceof Number n)) return null;
            header.put("version", List.of(l.get(0), l.get(1), n.longValue() + 1)); root.put("header", header);
            return DiscordBotManager.Json.stringify(root);
        }
    }
    private static Map<?, ?> map(Object o) { return o instanceof Map<?, ?> m ? m : Map.of(); }
    private static List<?> list(Object o) { return o instanceof List<?> l ? l : List.of(); }
    private static String value(Object o) { return o == null ? "" : o instanceof List<?> l ? String.join(".", l.stream().map(PackFiles::value).toList()) : o instanceof Number n && n.doubleValue() == n.longValue() ? Long.toString(n.longValue()) : String.valueOf(o); }
    private static String text(Object o) {
        String t = o == null ? "" : o instanceof Map<?, ?> m ? text(m.get("text") != null ? m.get("text") : m.get("translate")) : o instanceof List<?> l ? String.join("", l.stream().map(PackFiles::text).toList()) : String.valueOf(o);
        t = t.replaceAll("§.", "").strip(); return t.length() > 300 ? t.substring(0, 299) + "…" : t;
    }
}
