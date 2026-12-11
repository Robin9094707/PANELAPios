package eu.simplexsmp.adminsuite;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** 10.30.0: neuer Link-Filter (LinkGuard), Chat-Bereinigung (ChatCleaner), eigene Muster, Formatcodes, Web-Seite. */
final class Release1300Harness {
    public static void main(String[] args) throws Exception {
        normalChatIsNotALink();
        linksAndEvasionsAreBlocked();
        allowLists();
        customRules();
        store();
        cleaner();
        duplicatesAndFormatting();
        resources();
        System.out.println("PASS 10.30.0 link filter, chat cleaning, custom patterns, allow lists, formatting and web page");
    }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static LinkGuard.Settings defaults() { return LinkGuard.Settings.defaults(); }

    static void normalChatIsNotALink() {
        String[] ok = {"Hallo.", ".", "...", "gut. Online gehen wir später", "Das ist gut. Info: morgen Event", "Ich bin in. Me too", "Nein. De facto nicht",
                "z.B. so", "d.h. ja", "i.e. no", "Dr.Med Müller", "ok.Danke", "Bin gleich da.Bis dann", "Ich auch.Me", "gut.So geht das", "Version 1.21.4 ist da",
                "Um 12:30:45 treffen", "welt.zip hochladen", "test.py", "Ich komme aus Berlin. DE", "Ich mag Minecraft. De facto", "Do.Fr frei", "Mo.Di.Mi",
                "Preis 1,20,30,40", "Ich habe 1. 2. 3. Platz", "Was geht.ab", "Na ja. So ist es halt", "Hey...wie gehts", "lol.", "gg", "gg wp", "Wer ist online?",
                "Server ist online", "Ist Endrasmp online?", "Der Punkt in der Mitte", "Ich spiele Bedwars", "Craft. In", "ja.ne", "Uhr.Ja", "3.de Kapitel",
                "Tschüss.Bis morgen", "Super:) bis gleich", "x.x", "o.O", "^.^", "-.-", "T.T", "Wie gehts?Gut.", "Hallo :D", "Mein Haus ist bei 100 64 200",
                "Koords: -120, 64, 300", "Ich hab 2.5k Diamanten", "1.5 Stunden", "Es ist 5.30 Uhr", "Na. Info gibts später", "Komm zu mir. Ich bin am Spawn",
                "Kauf dir das. Net schlecht", "ok. eu fang an", "Привет, как дела?", "Καλημέρα", "Ich bin 2.Platz", "Bis gleich.Ich geh essen", "Das kostet 5.De"};
        for (String message : ok) {
            LinkGuard.Verdict v = LinkGuard.inspect(message, defaults());
            check(!v.blocked(), "normal chat must pass: \"" + message + "\" -> " + v.firstBlocked());
        }
    }

    static void linksAndEvasionsAreBlocked() {
        String[] bad = {"endrasmp.eu", "Join endrasmp.eu!", "ENDRASMP.EU", "endrasmp . eu", "endrasmp(dot)eu", "endrasmp [.] eu", "endrasmp punkt eu",
                "e n d r a s m p . e u", "endrasmp。eu", "endrasmp eu", "spielt auf endrasmp eu", "еndrasmp.eu", "ｅｎｄｒａｓｍｐ．ｅｕ", "end​rasmp.eu",
                "endra&asmp.eu", "<b>endrasmp</b>.eu", "https://example.org/x", "hxxp://bad.xyz", "www.bad-site", "discord.gg/abcdef", "discord gg/abcdef",
                "discord . gg / abcdef", "192.168.0.1", "play on 45.13.227.10:25565", "45 . 13 . 227 . 10", "2001:db8::1", "[2001:db8::1]:25565", "bad.de/join",
                "endra . de", "mc.hypixel.net", "hypixel.net", "join play.bestcraft.de now", "𝐞𝐧𝐝𝐫𝐚𝐬𝐦𝐩.𝐞𝐮", "ᴇɴᴅʀᴀsᴍᴘ.ᴇᴜ", "endrasmp•eu", "endrasmp,eu",
                "<click:open_url:https://x.de>klick</click>", "max@gmx.de", "endrasmp . eu kommt alle", "🇪🇳🇩🇷🇦🇸🇲🇵.🇪🇺", "nice.gg", "bestcraft . net jetzt",
                "endra.de", "t.me/joinchannel", "dsc.gg/xyz", "ok.de", "endrasmp⁠.eu", "endrasmp‮.eu", "e̷n̷d̷r̷a̷s̷m̷p̷.̷e̷u̷", "ⓔⓝⓓⓡⓐⓢⓜⓟ.ⓔⓤ",
                "endrasmp{dot}eu", "endrasmp DOT eu", "endrasmp ． eu", "&#ff0000endrasmp.eu", "endrasmp.eu:25565", "ip: 5.9.84.12", "endrasmp. EU kommt"};
        for (String message : bad) {
            LinkGuard.Verdict v = LinkGuard.inspect(message, defaults());
            check(v.blocked(), "must be blocked: \"" + message + "\" skeleton=" + v.skeleton() + " findings=" + v.findings());
        }
        LinkGuard.Verdict ip = LinkGuard.inspect("join 45.13.227.10:25565", defaults());
        check(ip.firstBlocked().kind().equals("ip") && ip.firstBlocked().canonical().equals("45.13.227.10:25565"), "ip canonical with port: " + ip.findings());
        LinkGuard.Verdict invite = LinkGuard.inspect("discord gg/AbCdEf", defaults());
        check(invite.firstBlocked().kind().equals("invite") && invite.firstBlocked().canonical().equals("discord.gg/abcdef"), "invite canonical: " + invite.findings());
        LinkGuard.Settings noIps = new LinkGuard.Settings(false, true, true, true, List.of(), List.of(), List.of());
        check(!LinkGuard.inspect("45.13.227.10", noIps).blocked(), "IP detection can be switched off");
        LinkGuard.Settings plain = new LinkGuard.Settings(true, false, false, true, List.of(), List.of(), List.of());
        check(!LinkGuard.inspect("endrasmp (dot) eu", plain).blocked() && LinkGuard.inspect("endrasmp.eu", plain).blocked(), "obfuscation detection can be switched off");
        check(!LinkGuard.inspect("spielt auf endrasmp eu", plain).blocked(), "server-name detection can be switched off");
        check(LinkGuard.ipv6("2001:db8::1") && LinkGuard.ipv6("2001:0db8:0000:0000:0000:ff00:0042:8329") && !LinkGuard.ipv6("12:30:45") && !LinkGuard.ipv6("a::b::c"), "ipv6 validation");
        check(LinkGuard.joinSpacedLetters("j o i n endra s m p").equals("join endra smp") && LinkGuard.joinSpacedLetters("a b c d xy").equals("abcd xy"), "spaced letters joined");
    }

    static void allowLists() {
        LinkGuard.Settings s = defaults();
        check(!LinkGuard.inspect("komm auf https://discord.gg/2gAsymnXfd", s).blocked(), "default discord invite stays allowed");
        check(!LinkGuard.inspect("discord.gg/2gAsymnXfd", s).blocked(), "default invite without scheme allowed");
        check(LinkGuard.inspect("discord.gg/other", s).blocked(), "other invites blocked in strict mode");
        LinkGuard.Settings loose = new LinkGuard.Settings(true, true, true, false, List.of(), List.of("https://discord.gg/2gAsymnXfd"), List.of());
        check(!LinkGuard.inspect("discord.gg/other", loose).blocked(), "non-strict mode allows the whole allowed site");
        LinkGuard.Settings domains = new LinkGuard.Settings(true, true, true, true, List.of("simplexsmp.eu"), List.of(), List.of());
        check(!LinkGuard.inspect("www.simplexsmp.eu/regeln", domains).blocked() && !LinkGuard.inspect("shop.simplexsmp.eu", domains).blocked(), "allowed domain incl. subdomains");
        check(LinkGuard.inspect("simplexsmp.eu.evil.de", domains).blocked(), "allowed domain is not a prefix match");
        LinkGuard.Verdict v = LinkGuard.inspect("simplexsmp.eu und endrasmp.eu", domains);
        check(v.blocked() && v.findings().stream().anyMatch(LinkGuard.Finding::allowed), "mixed message: allowed and blocked finding listed");
        check(LinkGuard.normalizeAllowed("HTTPS://www.Example.org/").equals("example.org"), "normalize allowed url");

        LinkGuard.Settings strict = new LinkGuard.Settings(true, true, true, true, List.of(),
                List.of("https://example.org/x", "https://example.org/watch?v=example.net"), List.of());
        check(!LinkGuard.inspect("https://www.example.org/x", strict).blocked(), "www host inside an allowed URL is not checked twice");
        check(!LinkGuard.inspect("https://example.org/watch?v=example.net", strict).blocked(), "allowed URL includes the full query");
        check(!LinkGuard.inspect("www.example.org/watch?v=example.net", strict).blocked(), "www link includes the full query");
        LinkGuard.Verdict separate = LinkGuard.inspect("https://example.org/watch?v=example.net other.de", strict);
        check(separate.blocked() && separate.firstBlocked().canonical().equals("other.de"), "a separate unapproved domain is still blocked");
    }

    static void customRules() {
        check(LinkGuard.validate("((a+)+)+b") != null, "catastrophic regex rejected");
        check(LinkGuard.validate("(.*?,){11}P") != null, "exponential lazy repetition rejected");
        check(LinkGuard.validate("") != null && LinkGuard.validate("a*") != null, "empty/always-matching regex rejected");
        check(LinkGuard.validate("[") != null && LinkGuard.validate("[").startsWith("Ungültiges Muster"), "syntax error explained");
        check(LinkGuard.validate("x".repeat(301)) != null, "too long regex rejected");
        check(LinkGuard.validate("\\bendra\\w*\\b") == null, "normal regex accepted");
        LinkGuard.Rule block = new LinkGuard.Rule(1, "\\bendra\\w*", "block", "Endra-Werbung", true, "T", 0, LinkGuard.compile("\\bendra\\w*"));
        LinkGuard.Rule allow = new LinkGuard.Rule(2, "^youtube\\.com/", "allow", "YouTube", true, "T", 0, LinkGuard.compile("^youtube\\.com/"));
        LinkGuard.Rule off = new LinkGuard.Rule(3, "hallo", "block", "", false, "T", 0, LinkGuard.compile("hallo"));
        LinkGuard.Settings s = new LinkGuard.Settings(true, true, true, true, List.of(), List.of(), List.of(block, allow, off));
        LinkGuard.Verdict v = LinkGuard.inspect("Kommt alle zu Endraland", s);
        check(v.blocked() && v.firstBlocked().kind().equals("custom") && v.ruleHits().contains(1L), "custom block rule hits: " + v.findings());
        LinkGuard.Verdict yt = LinkGuard.inspect("schau youtube.com/watch?v=abc", s);
        check(!yt.blocked() && yt.ruleHits().contains(2L), "allow rule permits a detected link: " + yt.findings());
        check(!LinkGuard.inspect("hallo zusammen", s).blocked(), "disabled rule ignored");
        LinkGuard.Rule slow = new LinkGuard.Rule(4, "((a+)+)+b", "block", "", true, "T", 0, LinkGuard.compile("((a+)+)+b"));
        long started = System.nanoTime();
        LinkGuard.inspect("a".repeat(90) + "!", new LinkGuard.Settings(true, true, true, true, List.of(), List.of(), List.of(slow)));
        check(System.nanoTime() - started < 2_000_000_000L, "time budget stops slow rule");
    }

    static void store() throws Exception {
        Path dir = Files.createTempDirectory("linkguard");
        java.io.File file = dir.resolve("link-filter.yml").toFile();
        LinkGuard.Store store = new LinkGuard.Store(file);
        check(store.rules().isEmpty(), "no file → no rules (existing installs unaffected)");
        store.add("Admin", "\\bendra\\w*", "block", "Endra");
        store.add("Admin", "^youtube\\.com/", "allow", "YouTube");
        try { store.add("Admin", "\\bendra\\w*", "block", "dup"); check(false, "duplicate rule rejected"); } catch (IllegalArgumentException expected) { }
        try { store.add("Admin", "((a+)+)+b", "block", ""); check(false, "unsafe rule rejected"); } catch (IllegalArgumentException expected) { }
        long id = store.rules().get(0).id();
        store.count(List.of(id, id));
        check(store.hits(id) == 1, "hits counted once per message");
        store.update(id, false, "Endra (aus)", null, null);
        store.saveIfDirty();
        LinkGuard.Store reloaded = new LinkGuard.Store(file);
        check(reloaded.rules().size() == 2 && !reloaded.rules().get(0).enabled() && reloaded.rules().get(0).label().equals("Endra (aus)"), "rules persisted");
        check(reloaded.rules().get(1).allow() && reloaded.hits(id) == 1, "mode and hits persisted");
        check(reloaded.delete(id) && reloaded.rules().size() == 1, "delete rule");
        reloaded.add("Admin", "neu", "block", "");
        check(reloaded.rules().get(1).id() > store.rules().get(1).id(), "ids keep increasing");
        check(reloaded.views().get(0).get("pattern").equals("^youtube\\.com/"), "views expose pattern");
    }

    static void cleaner() {
        check(ChatCleaner.clean("Hallo Welt, wie geht's? Ä Ö Ü ß ä").equals("Hallo Welt, wie geht's? Ä Ö Ü ß ä"), "normal German text unchanged");
        check(ChatCleaner.clean("Привет мир").equals("Привет мир"), "pure Cyrillic text kept");
        check(ChatCleaner.clean("Hеllo").equals("Hello"), "mixed-script word folded to Latin");
        check(ChatCleaner.clean("H​all‌o").equals("Hallo"), "zero-width removed");
        check(ChatCleaner.clean("abc‮def").equals("abcdef"), "bidi override removed");
        check(ChatCleaner.clean("aㅤb").equals("a b") && ChatCleaner.clean("⠀⠀").isEmpty(), "invisible fillers become space / empty");
        check(ChatCleaner.clean("𝐇𝐚𝐥𝐥𝐨 ｗｅｌｔ ⓗⓘ ᴛᴇsᴛ 🅷🅸").equals("Hallo welt hi test HI"), "fancy fonts normalized: " + ChatCleaner.clean("𝐇𝐚𝐥𝐥𝐨 ｗｅｌｔ ⓗⓘ ᴛᴇsᴛ 🅷🅸"));
        check(ChatCleaner.clean("W̷̢̛e̵l̸t").equals("Welt"), "zalgo/strike marks removed on Latin");
        check(ChatCleaner.clean("a\u0000b\nc\td").equals("a b c d"), "controls become spaces");
        check(ChatCleaner.clean("xy").equals("xy"), "private-use glyph removed");
        check(ChatCleaner.clean("Hallo 😀 👨‍👩‍👧 ❤️").equals("Hallo 😀 👨‍👩‍👧 ❤️"), "emoji incl. ZWJ sequences kept");
        check(ChatCleaner.clean("a    b").equals("a b"), "spaces collapsed");
        ChatCleaner.Result r = ChatCleaner.clean("H​allo", ChatCleaner.Options.ALL);
        check(r.changed() && r.changes().contains("unsichtbare Zeichen"), "changes reported");
        check(ChatCleaner.clean("Hallo 😀", new ChatCleaner.Options(true, true, true, true, true, false)).text().equals("Hallo"), "emoji can be removed");
        check(ChatCleaner.clean("H​allo", ChatCleaner.Options.OFF).text().equals("H​allo"), "cleaning can be switched off");
        check(ChatCleaner.clean("नमस्ते").equals("नमस्ते"), "Devanagari marks kept");
    }

    static void duplicatesAndFormatting() {
        check(SimplexAdminSuite.AntiSpamManager.normalizeMessage("Hallo!!").equals(SimplexAdminSuite.AntiSpamManager.normalizeMessage("h​a l l o")), "duplicates ignore hidden chars and spacing");
        check(SimplexAdminSuite.AntiSpamManager.normalizeMessage("hаllo").equals("hallo"), "duplicates fold lookalikes");
        String cleaned = SimplexAdminSuite.sanitizePlayerChatFormatting("<!bold>a</!bold><pride>b</pride>{#ff0000}c<#f00>d&#00ff00e<rainbow:!>f", true, true, false);
        check(cleaned.equals("abcdef"), "extended MiniMessage/hex formats removed: " + cleaned);
        check(SimplexAdminSuite.sanitizePlayerChatFormatting("ich <3 dich <> ok", true, true, false).equals("ich <3 dich <> ok"), "harmless angle brackets stay");
    }

    static void resources() throws Exception {
        String config = Files.readString(Path.of("src/main/resources/config.yml"));
        check(config.contains("detect-obfuscated: true") && config.contains("clean-chat:") && config.contains("check-private-messages: true"), "config defaults present");
        check(config.contains("'https://discord.gg/2gAsymnXfd'"), "existing allowed invite kept");
        String web = Files.readString(Path.of("src/main/resources/web/antispam.js"));
        check(web.contains("P[\"anti-spam\"]") && web.contains("anti-spam/test") && web.contains("rule-add"), "web page registered");
        String index = Files.readString(Path.of("src/main/resources/web/index.html"));
        check(index.contains("/assets/antispam.js"), "web page loaded");
        String app = Files.readString(Path.of("src/main/resources/web/app.js"));
        check(app.contains("id: \"anti-spam\"") && app.contains(LinkGuard.FEATURE), "web navigation entry");
        check(!Files.readString(Path.of("src/main/resources/plugin.yml")).contains("version: 10.29"), "plugin version bumped");
    }
}
