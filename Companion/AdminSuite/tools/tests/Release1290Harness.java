package eu.simplexsmp.adminsuite;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.*;

/** 10.29.0: öffentliche Website – Vorlage, Bereinigung, Adressen, Links, Bildtypen, Köpfe, Sprache, Katalog. */
final class Release1290Harness {
    public static void main(String[] args) throws Exception {
        template();
        slugsAndLimits();
        values();
        urls();
        media();
        heads();
        languageAndDevices();
        catalog();
        System.out.println("PASS 10.29.0 website template, cleaning, slugs, urls, media sniffing, heads, language and catalog");
    }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> pages(Map<String, Object> site) { return (List<Map<String, Object>>) site.get("pages"); }

    @SuppressWarnings("unchecked")
    static void template() {
        Map<String, Object> site = PublicWebsite.template();
        check("Simplex SMP".equals(site.get("name")), "template name");
        check("simplexsmp.eu".equals(site.get("address")), "template address");
        List<Map<String, Object>> pages = pages(site);
        check(pages.size() == 8, "template has 8 pages: " + pages.size());
        check("".equals(pages.get(0).get("slug")), "first page is the start page");
        Set<String> slugs = new HashSet<>();
        for (Map<String, Object> page : pages) check(slugs.add((String) page.get("slug")), "unique slug " + page.get("slug"));
        check(slugs.containsAll(List.of("spieler", "geschichte", "regeln", "team", "beitreten", "impressum", "datenschutz")), "template slugs");
        Map<String, Object> imprint = pages.stream().filter(p -> "impressum".equals(p.get("slug"))).findFirst().orElseThrow();
        check(Boolean.TRUE.equals(imprint.get("hidden")), "imprint hidden from menu");
        int blocks = 0;
        for (Map<String, Object> page : pages) blocks += ((List<Object>) page.get("blocks")).size();
        check(blocks == 17, "template blocks survive cleaning: " + blocks);
        // Cleaning is idempotent.
        String once = DiscordBotManager.Json.stringify(site);
        check(once.equals(DiscordBotManager.Json.stringify(PublicWebsite.clean(PublicWebsite.deepCopy(site)))), "clean(clean(x)) == clean(x)");
    }

    @SuppressWarnings("unchecked")
    static void slugsAndLimits() {
        List<Object> raw = new ArrayList<>();
        raw.add(map("slug", "willkommen", "title", Map.of("de", "Start")));
        raw.add(map("slug", "Über uns!", "title", Map.of("de", "Über")));
        raw.add(map("slug", "über-uns"));
        raw.add(map("slug", "über-uns"));
        raw.add(map("slug", "api"));
        raw.add(map("slug", ""));
        for (int i = 0; i < 20; i++) raw.add(map("slug", "extra-" + i));
        Map<String, Object> site = PublicWebsite.clean(map("pages", raw));
        List<Map<String, Object>> pages = pages(site);
        check(pages.size() == 16, "at most 16 pages");
        check("".equals(pages.get(0).get("slug")), "first slug forced empty");
        check("ueber-uns".equals(pages.get(1).get("slug")), "umlauts transliterated: " + pages.get(1).get("slug"));
        check("ueber-uns-2".equals(pages.get(2).get("slug")), "duplicate gets -2: " + pages.get(2).get("slug"));
        check("ueber-uns-3".equals(pages.get(3).get("slug")), "third duplicate gets -3: " + pages.get(3).get("slug"));
        check("seite-5".equals(pages.get(4).get("slug")), "reserved slug replaced: " + pages.get(4).get("slug"));
        check("seite-6".equals(pages.get(5).get("slug")), "empty slug replaced: " + pages.get(5).get("slug"));
        // Unknown blocks dropped, at most 40 blocks, ids kept or generated.
        List<Object> blocks = new ArrayList<>();
        blocks.add(map("type", "nope"));
        blocks.add(map("type", "text", "id", "keep_me", "hidden", true));
        blocks.add(map("type", "text", "id", "<bad>"));
        for (int i = 0; i < 50; i++) blocks.add(map("type", "divider"));
        Map<String, Object> page = pages(PublicWebsite.clean(map("pages", List.of(map("blocks", blocks))))).get(0);
        List<Map<String, Object>> cleaned = (List<Map<String, Object>>) page.get("blocks");
        check(cleaned.size() == 40, "at most 40 blocks");
        check("keep_me".equals(cleaned.get(0).get("id")) && Boolean.TRUE.equals(cleaned.get(0).get("hidden")), "valid id and hidden kept");
        check(String.valueOf(cleaned.get(1).get("id")).matches("[A-Za-z0-9_-]{4,24}"), "bad id replaced");
        // No pages at all → a start page.
        check(pages(PublicWebsite.clean(Map.of())).size() == 1, "empty site gets a start page");
    }

    @SuppressWarnings("unchecked")
    static void values() {
        Map<String, Object> block = map("type", "news", "limit", true, "items", List.of(
            map("title", Map.of("de", "A\u0000\nB", "en", "x".repeat(500)), "tag", "hack", "date", "2026-13", "pinned", 1, "image", "../../etc/passwd")));
        Map<String, Object> site = PublicWebsite.clean(map("bedrockPort", 99999, "accent", "#ABCDEF", "mood", "evil", "pages", List.of(map("blocks", List.of(block)))));
        check(((Number) site.get("bedrockPort")).longValue() == 65535, "number clamped");
        check("#abcdef".equals(site.get("accent")), "color normalised");
        check("auto".equals(site.get("mood")), "unknown choice falls back to first option");
        Map<String, Object> news = ((List<Map<String, Object>>) pages(site).get(0).get("blocks")).get(0);
        check(((Number) news.get("limit")).longValue() == 1, "bool true in a number field counts as 1");
        Map<String, Object> item = ((List<Map<String, Object>>) news.get("items")).get(0);
        Map<String, Object> title = (Map<String, Object>) item.get("title");
        check("AB".equals(title.get("de")), "control chars and newlines removed in single-line text: " + title.get("de"));
        check(((String) title.get("en")).length() == 200, "single-line text capped at 200");
        check("update".equals(item.get("tag")), "tag falls back");
        check("".equals(item.get("date")), "invalid date dropped");
        check(Boolean.TRUE.equals(item.get("pinned")), "number 1 in a bool field counts as true");
        check("".equals(item.get("image")), "media names must match the library pattern");
        check(PublicWebsite.plain("a\r\nb\tc", 10, true).equals("a\nb\tc"), "multiline keeps newlines and tabs");
        check(PublicWebsite.number(false, 9) == 0 && PublicWebsite.number("12.7", 0) == 12 && PublicWebsite.number("x", 5) == 5, "number parsing");
    }

    static void urls() {
        check(PublicWebsite.url("simplexsmp.eu").equals("https://simplexsmp.eu"), "bare domain → https");
        check(PublicWebsite.url("https://discord.gg/abc").equals("https://discord.gg/abc"), "https kept");
        check(PublicWebsite.url("/regeln").equals("/regeln"), "relative path kept");
        check(PublicWebsite.url("#news").equals("#news"), "anchor kept");
        check(PublicWebsite.url("mailto:team@example.org").equals("mailto:team@example.org"), "mailto kept");
        check(PublicWebsite.url("javascript:alert(1)").isEmpty(), "javascript: rejected");
        check(PublicWebsite.url("//evil.example").isEmpty(), "protocol-relative rejected");
        check(PublicWebsite.url("https://x.example/\"onmouseover=").isEmpty(), "quotes rejected");
        check(PublicWebsite.url("data:text/html,hi").isEmpty(), "data: rejected");
    }

    static void media() {
        check("png".equals(PublicWebsite.sniff(new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0})), "png");
        check("jpg".equals(PublicWebsite.sniff(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0})), "jpg");
        check("gif".equals(PublicWebsite.sniff(new byte[]{'G', 'I', 'F', '8', '9', 'a', 0})), "gif");
        check("webp".equals(PublicWebsite.sniff(new byte[]{'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 0})), "webp");
        check(PublicWebsite.sniff("<svg onload=alert(1)>".getBytes()) == null, "svg/html rejected");
        check(PublicWebsite.MEDIA_NAME.matcher("0123456789abcdef01234567.png").matches(), "media name pattern");
        check(!PublicWebsite.MEDIA_NAME.matcher("../0123456789abcdef01234567.png").matches(), "no traversal in media names");
        Map<String, Object> site = PublicWebsite.clean(map("logo", "0123456789abcdef01234567.png",
            "pages", List.of(map("blocks", List.of(map("type", "gallery", "items", List.of(map("image", "abcdefabcdefabcdefabcdef.webp"))))))));
        Set<String> used = PublicWebsite.mediaUsed(site);
        check(used.equals(Set.of("0123456789abcdef01234567.png", "abcdefabcdefabcdefabcdef.webp")), "media usage found: " + used);
    }

    static void heads() throws Exception {
        BufferedImage skin = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 8; y < 16; y++) for (int x = 8; x < 16; x++) skin.setRGB(x, y, 0xFF336699);
        skin.setRGB(40, 8, 0xFFFF0000); // one hat pixel over the top-left face pixel
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(skin, "png", out);
        BufferedImage face = ImageIO.read(new ByteArrayInputStream(PublicWebsite.face(out.toByteArray())));
        check(face.getWidth() == 64 && face.getHeight() == 64, "face is 64 px");
        check((face.getRGB(4, 4) & 0xFFFFFF) == 0xFF0000, "hat layer drawn over face");
        check((face.getRGB(40, 40) & 0xFFFFFF) == 0x336699, "face colour");
        boolean failed = false;
        try { PublicWebsite.face(new byte[]{1, 2, 3}); } catch (java.io.IOException e) { failed = true; }
        check(failed, "invalid skin rejected");
    }

    static void languageAndDevices() {
        check(PublicWebsite.language("de-DE,de;q=0.9,en;q=0.8").equals("de"), "german browser");
        check(PublicWebsite.language("en-US,en;q=0.9").equals("en"), "english browser");
        check(PublicWebsite.language("fr-FR").equals("en"), "other languages get english");
        check(PublicWebsite.language(null).equals("de"), "no header → german");
        check(SimplexAdminSuite.websiteSystem("IOS").equals("iOS"), "iOS");
        check(SimplexAdminSuite.websiteSystem("ANDROID").equals("Android"), "Android");
        check(SimplexAdminSuite.websiteSystem("XBOX").equals("Xbox"), "Xbox");
        check(SimplexAdminSuite.websiteSystem("WINDOWS_10").equals("Windows"), "Windows");
    }

    @SuppressWarnings("unchecked")
    static void catalog() {
        Map<String, Object> catalog = PublicWebsite.CATALOG;
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) catalog.get("blocks");
        Set<String> types = new HashSet<>();
        for (Map<String, Object> block : blocks) {
            types.add((String) block.get("type"));
            check(block.get("defaults") instanceof Map, "defaults for " + block.get("type"));
            // Defaults survive cleaning unchanged in meaning (a new block is valid as-is).
            Map<String, Object> raw = new LinkedHashMap<>((Map<String, Object>) block.get("defaults"));
            raw.put("type", block.get("type"));
            Map<String, Object> page = pages(PublicWebsite.clean(map("pages", List.of(map("blocks", List.of(raw)))))).get(0);
            check(((List<Object>) page.get("blocks")).size() == 1, "default block valid: " + block.get("type"));
        }
        check(types.containsAll(List.of("hero", "status", "players", "stats", "news", "text", "features", "timeline", "gallery", "banner",
            "countdown", "rules", "faq", "team", "join", "discord", "video", "html", "divider")), "all 19 block types: " + types);
        check(PublicWebsite.FEATURE.equals("website-v1"), "feature flag");
        String json = DiscordBotManager.Json.stringify(catalog);
        check(json.length() > 4000 && json.contains("\"i18n-html\""), "catalog serialises");
    }

    static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }
}
