package eu.simplexsmp.adminsuite;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 10.30.0: Link-Filter für den lokalen Anti-Spam.
 *
 * Statt eines einzigen gierigen Musters (das „gut. Online“ als gut.online las) wird die Nachricht zuerst auf ein
 * „Skelett“ gebracht (Formatcodes weg, Lookalikes gefaltet, Punkt-Ersatz wie „(dot)“, „[.]“, „ punkt “, „。“ zu „.“,
 * g e s p e r r t e Buchstaben zusammengezogen). Danach werden Kandidaten gesucht und mit Kontextregeln bewertet:
 * echte Endung aus der Liste, Abstand um den Punkt, folgendes Wort, Groß-/Kleinschreibung, Abkürzungen, Dateinamen und
 * typische Servernamen („…smp“, „…craft“, „…mc“). IP-Adressen (v4/v6, auch mit Port), Discord-Einladungen und Links
 * mit Schema werden immer erkannt. Eigene Regex-Muster können blockieren oder Treffer erlauben; jedes Muster hat ein
 * Zeitbudget, damit kein Muster den Server ausbremst. Reine Logik ohne Bukkit-Ereignisse – direkt testbar.
 */
final class LinkGuard {
    private LinkGuard() { }

    static final String FEATURE = "anti-spam-v2";

    // ------------------------------------------------------------------ Modelle

    record Rule(long id, String pattern, String mode, String label, boolean enabled, String createdBy, long createdAt, Pattern compiled) {
        boolean allow() { return "allow".equals(mode); }
    }

    record Settings(boolean ips, boolean obfuscated, boolean serverNames, boolean strictUrls,
                    List<String> allowedDomains, List<String> allowedUrls, List<Rule> rules) {
        static Settings defaults() {
            return new Settings(true, true, true, true, List.of(), List.of("https://discord.gg/2gAsymnXfd"), List.of());
        }
    }

    record Finding(String kind, String text, String canonical, boolean allowed, String reason) {
        Map<String, Object> view() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", kind); m.put("kindLabel", kindLabel(kind)); m.put("text", text); m.put("canonical", canonical);
            m.put("allowed", allowed); m.put("reason", reason);
            return m;
        }
    }

    record Verdict(String skeleton, List<Finding> findings, List<Long> ruleHits) {
        boolean blocked() { return findings.stream().anyMatch(f -> !f.allowed()); }
        Finding firstBlocked() { return findings.stream().filter(f -> !f.allowed()).findFirst().orElse(null); }
    }

    static String kindLabel(String kind) {
        return switch (kind) {
            case "url" -> "Link";
            case "domain" -> "Domain";
            case "ip" -> "IP-Adresse";
            case "invite" -> "Discord-Einladung";
            case "server-name" -> "Servername";
            case "custom" -> "Eigenes Muster";
            default -> kind;
        };
    }

    // ------------------------------------------------------------------ Endungen

    private static final Set<String> CC = words("ac ad ae af ag ai al am ao aq ar as at au aw ax az ba bb bd be bf bg bh bi bj bm bn bo br bs bt bw by bz "
            + "ca cc cd cf cg ch ci ck cl cm cn co cr cu cv cw cx cy cz de dj dk dm do dz ec ee eg er es et eu fi fj fk fm fo fr ga gd ge gf gg gh gi gl gm gn gp gq gr gs gt gu gw gy "
            + "hk hm hn hr ht hu id ie il im in io iq ir is it je jm jo jp ke kg kh ki km kn kp kr kw ky kz la lb lc li lk lr ls lt lu lv ly ma mc md me mg mh mk ml mm mn mo mp mq mr ms mt mu mv mw mx my mz "
            + "na nc ne nf ng ni nl no np nr nu nz om pa pe pf pg ph pk pl pm pn pr ps pt pw py qa re ro rs ru rw sa sb sc sd se sg sh si sk sl sm sn so sr ss st su sv sx sy sz "
            + "tc td tf tg th tj tk tl tm tn to tr tt tv tw tz ua ug uk us uy uz va vc ve vg vi vn vu wf ws ye yt za zm zw");

    private static final Set<String> GENERIC = words("com net org info biz xyz online site website app dev top club fun live pro shop store tech space world cloud host hosting games game "
            + "network one link click icu vip wiki blog news life today ninja email digital media zone group team center plus best cool lol win bet art fit page land city codes systems "
            + "services solutions studio design agency company finance money cash mobi name tel asia cat jobs travel museum party trade review stream download racing date faith science "
            + "loan men work rocks run gold social chat community gay sex porn xxx adult bar pub tips guide guru video music film movie photo pics pictures bot red pink blue black green "
            + "love help buy sale now new wtf fail global earth ltd inc llc gmbh berlin hamburg koeln cologne bayern nrw wien swiss tirol saarland ruhr lgbt kim cyou sbs cfd bond quest rest "
            + "monster beauty fans fyi forum bio eco edu gov mil int arpa server servers gratis free play mov zip pw ws kids family style plus casa haus immo");

    /** Endungen, die als normales Wort im Satz vorkommen (DE/EN) – mit Abstand um den Punkt oder vor einem Wort kein Link. */
    private static final Set<String> WORDLIKE_CC = words("am an as at be by do es et id im in is it me mo my no so to us ad ag al ar au er je la ma na ne nu re gg ok hi ja");
    private static final Set<String> STRONG_GENERIC = Set.of("com", "net", "org", "xyz", "biz", "icu", "cyou", "sbs", "cfd");
    /** Dateiendungen, die zufällig auch Domain-Endungen sind (welt.zip, test.py, readme.md). */
    private static final Set<String> FILE_LIKE = Set.of("zip", "mov", "md", "py", "sh", "rs", "cs", "ps", "pl", "so", "jar");
    /** Abkürzungen, die mit Punkt direkt vor einer Endung stehen können (Dr.Med, St.Gallen, Nr.De …). */
    private static final Set<String> ABBREVIATIONS = words("dr st nr ca bzw usw evtl ggf inkl max min mio mrd etc vs mr mrs ms prof str abs vgl jh jhd bsp zb uvm ua dh od "
            + "sog tel lt ff mind gem ehem allg std hr hrn fr frl mo di mi do sa so jan feb mär apr jun jul aug sep sept okt nov dez bd nr ver");
    /** Endungen, die bei Servernamen ohne Punkt („endrasmp eu“) geprüft werden. */
    private static final Set<String> SERVER_NAME_TLDS = words("de eu net com org io ch nl fr uk xyz su ru pl cz tk cc dk se fi hu ro tr lt lv ee sk si hr gr pt");
    private static final Pattern SERVERISH = Pattern.compile("(?i)(smp|mc|craft|server|netzwerk|network|pvp|realm|survival|skyblock|bedwars|citybuild|minecraft|mcpe|bedrock|hosting|gaming|games|cloud|play|hub)");
    private static final Set<String> SERVER_WORDS = words("smp mc craft server netzwerk network pvp realm survival skyblock bedwars citybuild minecraft mcpe bedrock hosting gaming games "
            + "cloud play hub mine mines servers player spieler");

    private static Set<String> words(String list) { return Set.copyOf(new HashSet<>(List.of(list.trim().split("\\s+")))); }

    static boolean tld(String value) {
        String v = value.toLowerCase(Locale.ROOT);
        return CC.contains(v) || GENERIC.contains(v) || v.startsWith("xn--");
    }
    static boolean wordlike(String tld) {
        String v = tld.toLowerCase(Locale.ROOT);
        return WORDLIKE_CC.contains(v) || (GENERIC.contains(v) && !STRONG_GENERIC.contains(v));
    }
    /** Sieht ein Namensteil wie ein Servername aus („endrasmp“, „bestcraft“) – aber nicht das bloße Wort „Minecraft“? */
    static boolean serverName(String label) {
        String v = label.toLowerCase(Locale.ROOT).replace("-", "");
        if (v.length() < 4 || SERVER_WORDS.contains(v)) return false;
        return SERVERISH.matcher(v).find();
    }

    // ------------------------------------------------------------------ Skelett

    private static final Pattern CODES = Pattern.compile("(?i)[&§](?:x(?:[&§][0-9a-f]){6}|#[0-9a-f]{6}|[0-9a-fk-orx])|\\{#[0-9a-f]{6}}|<#[0-9a-f]{6}>|&#[0-9a-f]{6}");
    private static final Pattern TAGS = Pattern.compile("(?i)</?!?[a-z_][a-z0-9_\\-]{0,24}(?::[^<>]{0,300})?>");
    private static final Pattern BRACKET_DOT = Pattern.compile("(?i)\\s*[(\\[{<]\\s*(?:dot|punkt|point|\\.)\\s*[)\\]}>]\\s*");
    private static final Pattern WORD_DOT = Pattern.compile("(?i)(?<=[\\p{L}\\p{N}])\\s+(?:dot|punkt)\\s+(?=[\\p{L}\\p{N}])");
    private static final String DOTS = "。｡．․‧·•∙⋅●˙⸱ꓸ";
    private static final String SLASHES = "⁄∕／⧸";
    private static final String COLONS = "：˸꞉∶";

    /** Skelett der Nachricht. {@code tags}: MiniMessage-Tags entfernen (true) oder nur die spitzen Klammern (false). */
    static String skeleton(String message, boolean tags, boolean obfuscated) {
        String text = ChatCleaner.clean(message == null ? "" : message, ChatCleaner.Options.ALL).text();
        if (obfuscated) text = BRACKET_DOT.matcher(text).replaceAll(".");
        text = CODES.matcher(text).replaceAll("");
        text = tags ? TAGS.matcher(text).replaceAll("") : text.replace('<', ' ').replace('>', ' ');
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (cp >= 0x1F1E6 && cp <= 0x1F1FF) { out.append((char) ('a' + (cp - 0x1F1E6))); continue; }   // 🇩🇪 → de
            char c = cp <= 0xFFFF ? (char) cp : 0;
            if (c != 0 && DOTS.indexOf(c) >= 0) out.append('.');
            else if (c != 0 && SLASHES.indexOf(c) >= 0) out.append('/');
            else if (c != 0 && COLONS.indexOf(c) >= 0) out.append(':');
            else if (c != 0) out.append(ChatCleaner.confusable(c));
            else out.appendCodePoint(cp);
        }
        text = out.toString();
        if (obfuscated) {
            text = WORD_DOT.matcher(text).replaceAll(" . ");
            text = joinSpacedLetters(text);
        }
        return text.replaceAll("\\s+", " ").strip();
    }

    /** „e n d r a s m p . e u“ → „endrasmp.eu“ (ab drei einzelnen Zeichen in Folge). */
    static String joinSpacedLetters(String text) {
        String[] tokens = text.split(" ", -1);
        StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < tokens.length) {
            int j = i;
            while (j < tokens.length && tokens[j].codePointCount(0, tokens[j].length()) == 1) j++;
            if (j - i >= 3) {
                if (out.length() > 0) out.append(' ');
                for (int k = i; k < j; k++) out.append(tokens[k]);
                i = j;
            } else {
                if (out.length() > 0) out.append(' ');
                out.append(tokens[i]);
                i++;
            }
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ Erkennung

    private static final Pattern SCHEME = Pattern.compile("(?i)(?<![\\p{L}\\p{N}])(?:h[tx]{2}ps?|ftp|wss?|steam|minecraft)\\s*:\\s*/\\s*/\\s*([^\\s<>\"']+)");
    private static final Pattern WWW = Pattern.compile("(?i)(?<![\\p{L}\\p{N}.])www\\s*\\.\\s*([^\\s<>\"']+)");
    private static final Pattern INVITE = Pattern.compile("(?i)(?<![\\p{L}\\p{N}])(discord(?:app)?|dsc)\\s*[.,\\s]?\\s*(gg|io|me|li|link|com\\s*/\\s*invite)\\s*/\\s*([a-z0-9-]{2,32})");
    private static final String OCTET = "(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)";
    private static final Pattern IPV4 = Pattern.compile("(?<![\\d.])" + OCTET + "\\s{0,2}\\.\\s{0,2}" + OCTET + "\\s{0,2}\\.\\s{0,2}" + OCTET + "\\s{0,2}\\.\\s{0,2}" + OCTET
            + "(?:\\s{0,2}:\\s{0,2}(\\d{1,5}))?(?!\\d|\\s{0,2}\\.\\s{0,2}\\d)");
    private static final Pattern IPV6 = Pattern.compile("(?i)(?<![0-9a-z:])\\[?((?:[0-9a-f]{0,4}:){2,7}[0-9a-f]{0,4})\\]?(?::(\\d{1,5}))?(?![0-9a-z:])");
    private static final Pattern CHAIN = Pattern.compile("(?<![\\p{L}\\p{N}_\\-])([\\p{L}\\p{N}][\\p{L}\\p{N}\\-]{0,62}(?:\\s{0,2}\\.\\s{0,2}[\\p{L}\\p{N}][\\p{L}\\p{N}\\-]{0,62}){1,8})");
    private static final Pattern PATH = Pattern.compile("^(?::\\d{1,5})?(?:/[^\\s]*)?");
    private static final Pattern SERVER_NAME = Pattern.compile("(?<![\\p{L}\\p{N}])([\\p{L}\\p{N}][\\p{L}\\p{N}\\-]{3,40})[\\s_,*~+|\\\\/-]{1,3}([a-zA-Z]{2,7})(?![\\p{L}\\p{N}])");

    static Verdict inspect(String message, Settings s) {
        String stripped = skeleton(message, true, s.obfuscated());
        String raw = skeleton(message, false, s.obfuscated());
        Map<String, Finding> found = new LinkedHashMap<>();
        List<Long> hits = new ArrayList<>();
        detect(stripped, s, found);
        if (!raw.equals(stripped)) detect(raw, s, found);
        String cleaned = ChatCleaner.clean(message == null ? "" : message);
        for (Rule rule : s.rules()) {
            if (!rule.enabled() || rule.allow() || rule.compiled() == null) continue;
            String match = find(rule.compiled(), cleaned);
            if (match == null) match = find(rule.compiled(), stripped);
            if (match != null) {
                hits.add(rule.id());
                String label = rule.label() == null || rule.label().isBlank() ? "Muster #" + rule.id() : rule.label();
                found.putIfAbsent("custom:" + rule.id(), new Finding("custom", match, match.toLowerCase(Locale.ROOT), false, "Eigenes Muster: " + label));
            }
        }
        List<Finding> out = new ArrayList<>();
        for (Finding f : found.values()) {
            if (f.kind().equals("custom")) { out.add(f); continue; }
            String allowedBy = allowedBy(f, s, hits);
            out.add(allowedBy == null ? f : new Finding(f.kind(), f.text(), f.canonical(), true, allowedBy));
        }
        return new Verdict(stripped, List.copyOf(out), List.copyOf(hits));
    }

    private static void detect(String text, Settings s, Map<String, Finding> found) {
        char[] remaining = text.toCharArray();
        // A delimiter keeps later scans from reclassifying URL parts or matching across a URL.
        Matcher m = SCHEME.matcher(text);
        while (m.find()) {
            add(found, "url", m.group(), canonicalUrl(m.group(1)), "Link mit Adresse");
            Arrays.fill(remaining, m.start(), m.end(), '<');
        }
        m = WWW.matcher(new String(remaining));
        while (m.find()) {
            add(found, "url", m.group(), canonicalUrl(m.group(1)), "Link mit www.");
            Arrays.fill(remaining, m.start(), m.end(), '<');
        }
        String outsideUrls = new String(remaining);
        m = INVITE.matcher(outsideUrls);
        while (m.find()) {
            String host = m.group(2).toLowerCase(Locale.ROOT).replaceAll("\\s", "");
            String base = host.startsWith("com") ? "discord.com/invite" : (m.group(1).equalsIgnoreCase("dsc") ? "dsc." : "discord.") + host;
            add(found, "invite", m.group(), base + "/" + m.group(3).toLowerCase(Locale.ROOT), "Discord-Einladung");
        }
        if (s.ips()) {
            m = IPV4.matcher(outsideUrls);
            while (m.find()) {
                boolean spaced = m.group().chars().anyMatch(Character::isWhitespace);
                int big = 0;
                for (int g = 1; g <= 4; g++) if (Integer.parseInt(m.group(g)) >= 10) big++;
                if (spaced && (!s.obfuscated() || big < 2)) continue;
                String ip = m.group(1) + "." + m.group(2) + "." + m.group(3) + "." + m.group(4) + (m.group(5) == null ? "" : ":" + m.group(5));
                add(found, "ip", m.group(), ip, spaced ? "IP-Adresse mit Abständen" : "IP-Adresse");
            }
            m = IPV6.matcher(outsideUrls);
            while (m.find()) if (ipv6(m.group(1))) add(found, "ip", m.group(), m.group(1).toLowerCase(Locale.ROOT), "IPv6-Adresse");
        }
        m = CHAIN.matcher(outsideUrls);
        while (m.find()) domain(text, m, s, found);
        if (s.serverNames()) {
            m = SERVER_NAME.matcher(outsideUrls);
            while (m.find()) {
                String label = m.group(1), end = m.group(2).toLowerCase(Locale.ROOT);
                if (!SERVER_NAME_TLDS.contains(end) || !serverName(label) || followedByWord(text, m.end())) continue;
                add(found, "server-name", m.group(), label.toLowerCase(Locale.ROOT) + "." + end, "Servername mit Endung „" + end + "“");
            }
        }
    }

    private static final Pattern LABEL = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}\\-]{0,62}");

    private static void domain(String text, Matcher m, Settings s, Map<String, Finding> found) {
        String chain = m.group(1);
        List<int[]> spans = new ArrayList<>();
        Matcher lm = LABEL.matcher(chain);
        while (lm.find()) spans.add(new int[]{lm.start(), lm.end()});
        if (spans.size() < 2) return;
        String[] parts = new String[spans.size()];
        for (int i = 0; i < parts.length; i++) parts[i] = chain.substring(spans.get(i)[0], spans.get(i)[1]);
        int t = -1;
        for (int i = parts.length - 1; i >= 1; i--) {
            boolean letters = parts[i].chars().allMatch(Character::isLetter);
            if ((letters && tld(parts[i])) || parts[i].toLowerCase(Locale.ROOT).startsWith("xn--")) { t = i; break; }
        }
        if (t < 1) return;
        // Abstand um den Punkt vor der Endung?
        String separator = chain.substring(spans.get(t - 1)[1], spans.get(t)[0]);
        boolean spaced = separator.chars().anyMatch(Character::isWhitespace);
        if (spaced && !s.obfuscated()) return;
        String tld = parts[t];
        String label = parts[t - 1];
        boolean server = false;
        for (int i = 0; i < t; i++) if (serverName(parts[i])) { server = true; break; }
        boolean last = t == parts.length - 1;
        int after = m.start(1) + spans.get(t)[1];
        boolean nextWord = last && followedByWord(text, after);
        String path = "";
        if (last) {
            Matcher p = PATH.matcher(text.substring(after));
            if (p.find()) path = p.group();
        }
        boolean hasPath = !path.isEmpty();
        String reason;
        if (!spaced) {
            if (t == 1 && label.codePointCount(0, label.length()) == 1 && !hasPath) return;                 // z.B., i.e., d.h.
            if (t == 1 && ABBREVIATIONS.contains(label.toLowerCase(Locale.ROOT)) && !hasPath) return;       // Dr.Med, St.Gallen
            if (t == 1 && label.chars().allMatch(Character::isDigit) && !hasPath) return;                   // „Kapitel 3.de“
            if (FILE_LIKE.contains(tld.toLowerCase(Locale.ROOT)) && !server && !hasPath) return;            // welt.zip, test.py
            if (wordlike(tld) && !server && !hasPath) {
                if (nextWord) return;                                                                        // „gut.So geht's“
                boolean sentence = Character.isUpperCase(tld.charAt(0)) && Character.isLowerCase(label.charAt(label.length() - 1));
                if (sentence) return;                                                                        // „Ich auch.Me“
                if (t == 1 && tld.length() == 2 && label.length() <= 3) return;                             // „ja.ne“, „ok.so“
            }
            reason = "Domain mit Endung „." + tld.toLowerCase(Locale.ROOT) + "“";
        } else {
            boolean sentence = Character.isUpperCase(tld.charAt(0)) && Character.isLowerCase(label.charAt(label.length() - 1));
            boolean ok = server || (!wordlike(tld) && !nextWord && !sentence) || hasPath;
            if (!ok) return;                                                                                 // „gut. Online“, „Nein. De facto“, „aus Berlin. DE“
            reason = "Getarnte Domain mit Abständen";
        }
        StringBuilder host = new StringBuilder();
        for (int i = 0; i <= t; i++) { if (i > 0) host.append('.'); host.append(parts[i].toLowerCase(Locale.ROOT)); }
        String canonical = host + path.toLowerCase(Locale.ROOT).replaceAll("/+$", "");
        add(found, "domain", chain + path, canonical, reason);
    }

    private static boolean followedByWord(String text, int index) {
        int i = index;
        boolean space = false;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) { i++; space = true; }
        return space && i < text.length() && Character.isLetter(text.charAt(i));
    }

    static boolean ipv6(String value) {
        String v = value.toLowerCase(Locale.ROOT);
        if (v.chars().filter(c -> c == ':').count() < 2) return false;
        boolean compressed = v.contains("::");
        if (compressed && v.indexOf("::") != v.lastIndexOf("::")) return false;
        String[] groups = v.split(":", -1);
        int filled = 0;
        for (String g : groups) {
            if (g.length() > 4) return false;
            if (!g.isEmpty()) filled++;
        }
        if (compressed) return filled >= 2 && filled <= 7;
        return groups.length == 8 && filled == 8;
    }

    private static void add(Map<String, Finding> found, String kind, String text, String canonical, String reason) {
        String key = canonical.toLowerCase(Locale.ROOT);
        Finding existing = found.get(key);
        // Spezifischere Art gewinnt (Einladung/Link vor Domain).
        if (existing != null && !(existing.kind().equals("domain") && !kind.equals("domain"))) return;
        found.put(key, new Finding(kind, text.strip(), canonical, false, reason));
    }

    static String canonicalUrl(String rest) {
        String v = rest.toLowerCase(Locale.ROOT).replaceAll("\\s", "").replaceFirst("^www\\.", "");
        v = v.replaceAll("[.,!?;:)\\]]+$", "").replaceAll("/+$", "");
        return v;
    }

    static String normalizeAllowed(String value) {
        if (value == null) return "";
        return value.toLowerCase(Locale.ROOT).trim().replaceFirst("^[a-z][a-z0-9+.-]*://", "").replaceFirst("^www\\.", "").replaceAll("/+$", "");
    }

    private static String host(String canonical) { return canonical.split("[/?#]", 2)[0].replaceFirst(":\\d+$", ""); }

    private static String allowedBy(Finding f, Settings s, List<Long> hits) {
        String canonical = f.canonical().toLowerCase(Locale.ROOT);
        String host = host(canonical);
        for (String url : s.allowedUrls()) {
            String allowed = normalizeAllowed(url);
            if (allowed.isBlank()) continue;
            if (canonical.equals(allowed)) return "Erlaubter Link";
            if (!s.strictUrls() && host.equals(host(allowed))) return "Erlaubter Link (gleiche Seite)";
        }
        for (String domain : s.allowedDomains()) {
            String allowed = host(normalizeAllowed(domain));
            if (!allowed.isBlank() && (host.equals(allowed) || host.endsWith("." + allowed))) return "Erlaubte Domain " + allowed;
        }
        for (Rule rule : s.rules()) {
            if (!rule.enabled() || !rule.allow() || rule.compiled() == null) continue;
            if (find(rule.compiled(), f.canonical()) != null || find(rule.compiled(), f.text()) != null) {
                hits.add(rule.id());
                return "Erlaubt durch " + (rule.label() == null || rule.label().isBlank() ? "Muster #" + rule.id() : rule.label());
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ Eigene Muster mit Zeitbudget

    static final int MAX_PATTERN = 300, MAX_RULES = 100;
    private static final long BUDGET_NANOS = 4_000_000L;

    static final class RegexTimeout extends RuntimeException {
        RegexTimeout() { super("Regex-Zeitlimit", null, false, false); }
    }

    private static final class Timed implements CharSequence {
        private final CharSequence s; private final long deadline; private int reads;
        Timed(CharSequence s, long deadline) { this.s = s; this.deadline = deadline; }
        @Override public int length() { return s.length(); }
        @Override public char charAt(int index) {
            if ((++reads & 0x3FF) == 0 && System.nanoTime() > deadline) throw new RegexTimeout();
            return s.charAt(index);
        }
        @Override public CharSequence subSequence(int start, int end) { return new Timed(s.subSequence(start, end), deadline); }
        @Override public String toString() { return s.toString(); }
    }

    /** Erster Treffer oder null; ein Muster, das sein Zeitbudget sprengt, gilt als kein Treffer. */
    static String find(Pattern pattern, String text) {
        if (pattern == null || text == null) return null;
        try {
            Matcher m = pattern.matcher(new Timed(text.length() > 600 ? text.substring(0, 600) : text, System.nanoTime() + BUDGET_NANOS));
            return m.find() ? m.group() : null;
        } catch (RegexTimeout | StackOverflowError slow) { return null; }
    }

    /** Prüft ein eigenes Muster. Gibt die Fehlermeldung zurück oder null, wenn es sicher ist. */
    static String validate(String pattern) {
        if (pattern == null || pattern.isBlank()) return "Das Muster ist leer.";
        if (pattern.length() > MAX_PATTERN) return "Das Muster ist zu lang (höchstens " + MAX_PATTERN + " Zeichen).";
        Pattern compiled;
        try { compiled = compile(pattern); }
        catch (PatternSyntaxException e) { return "Ungültiges Muster: " + e.getDescription() + (e.getIndex() >= 0 ? " (Stelle " + (e.getIndex() + 1) + ")" : ""); }
        if (compiled.matcher("").matches()) return "Das Muster trifft auch eine leere Nachricht und würde alles blockieren.";
        // Leistungstest gegen typische Problemfälle (verschachtelte Wiederholungen).
        String[] probes = { "a".repeat(400) + "!", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.", "1.1.1.1.1.1.1.1.1.1.1.1.1.1.1.1.1.1.1.1.1.1.1.1.1.1.1x", "x ".repeat(200), "1,".repeat(60) };
        for (String probe : probes) {
            try {
                Matcher m = compiled.matcher(new Timed(probe, System.nanoTime() + 25_000_000L));
                while (m.find()) if (m.end() == m.start() && m.end() >= probe.length()) break;
            } catch (RegexTimeout | StackOverflowError slow) { return "Das Muster ist zu langsam (verschachtelte Wiederholungen?) und wurde aus Sicherheitsgründen abgelehnt."; }
        }
        return null;
    }

    static Pattern compile(String pattern) { return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE); }

    // ------------------------------------------------------------------ Speicher für eigene Muster (link-filter.yml)

    static final class Store {
        private final File file;
        private final List<Rule> rules = new ArrayList<>();
        private final Map<Long, Long> hits = new LinkedHashMap<>();
        private final AtomicLong sequence = new AtomicLong(1L);
        private volatile List<Rule> snapshot = List.of();
        private boolean dirty;

        Store(File file) { this.file = file; load(); }

        synchronized void load() {
            rules.clear(); hits.clear();
            long next = 1L;
            if (file != null && file.isFile()) {
                YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
                int count = Math.max(0, y.getInt("count", 0));
                for (int i = 0; i < count && rules.size() < MAX_RULES; i++) {
                    String p = "rules." + i;
                    String pattern = y.getString(p + ".pattern", "");
                    long id = y.getLong(p + ".id", i + 1L);
                    Pattern compiled = null;
                    try { compiled = compile(pattern); } catch (PatternSyntaxException ignored) { }
                    String mode = "allow".equalsIgnoreCase(y.getString(p + ".mode", "block")) ? "allow" : "block";
                    rules.add(new Rule(id, pattern, mode, y.getString(p + ".label", ""), y.getBoolean(p + ".enabled", true),
                            y.getString(p + ".created-by", "System"), y.getLong(p + ".created-at", 0L), compiled));
                    hits.put(id, y.getLong(p + ".hits", 0L));
                    next = Math.max(next, id + 1L);
                }
            }
            sequence.set(next);
            snapshot = List.copyOf(rules);
        }

        List<Rule> rules() { return snapshot; }

        synchronized long hits(long id) { return hits.getOrDefault(id, 0L); }

        synchronized void count(List<Long> ids) {
            if (ids.isEmpty()) return;
            for (Long id : new HashSet<>(ids)) hits.merge(id, 1L, Long::sum);
            dirty = true;
        }

        synchronized String add(String actor, String pattern, String mode, String label) {
            String clean = pattern == null ? "" : pattern.strip();
            String problem = validate(clean);
            if (problem != null) throw new IllegalArgumentException(problem);
            if (rules.size() >= MAX_RULES) throw new IllegalArgumentException("Höchstens " + MAX_RULES + " eigene Muster.");
            String m = "allow".equals(mode) ? "allow" : "block";
            for (Rule r : rules) if (r.pattern().equals(clean) && r.mode().equals(m)) throw new IllegalArgumentException("Dieses Muster gibt es schon (#" + r.id() + ").");
            Rule rule = new Rule(sequence.getAndIncrement(), clean, m, label(label), true, actor == null ? "System" : actor, System.currentTimeMillis(), compile(clean));
            rules.add(rule);
            save();
            return "Muster #" + rule.id() + " gespeichert.";
        }

        synchronized boolean update(long id, Boolean enabled, String label, String pattern, String mode) {
            for (int i = 0; i < rules.size(); i++) {
                Rule r = rules.get(i);
                if (r.id() != id) continue;
                String p = r.pattern();
                Pattern compiled = r.compiled();
                if (pattern != null && !pattern.strip().equals(r.pattern())) {
                    String problem = validate(pattern.strip());
                    if (problem != null) throw new IllegalArgumentException(problem);
                    p = pattern.strip(); compiled = compile(p);
                }
                rules.set(i, new Rule(id, p, mode == null ? r.mode() : ("allow".equals(mode) ? "allow" : "block"), label == null ? r.label() : label(label),
                        enabled == null ? r.enabled() : enabled, r.createdBy(), r.createdAt(), compiled));
                save();
                return true;
            }
            return false;
        }

        synchronized boolean delete(long id) {
            boolean removed = rules.removeIf(r -> r.id() == id);
            if (removed) { hits.remove(id); save(); }
            return removed;
        }

        synchronized void saveIfDirty() { if (dirty) save(); }

        synchronized void save() {
            snapshot = List.copyOf(rules);
            dirty = false;
            if (file == null) return;
            try {
                YamlConfiguration y = new YamlConfiguration();
                y.options().setHeader(List.of("Eigene Muster des Link-Filters (Admin Suite 10.30.0). mode: block = Nachricht blockieren, allow = gefundenen Link erlauben."));
                y.set("count", rules.size());
                for (int i = 0; i < rules.size(); i++) {
                    Rule r = rules.get(i);
                    String p = "rules." + i;
                    y.set(p + ".id", r.id()); y.set(p + ".pattern", r.pattern()); y.set(p + ".mode", r.mode()); y.set(p + ".label", r.label());
                    y.set(p + ".enabled", r.enabled()); y.set(p + ".created-by", r.createdBy()); y.set(p + ".created-at", r.createdAt());
                    y.set(p + ".hits", hits.getOrDefault(r.id(), 0L));
                }
                SimplexAdminSuite.saveAtomic(y, file);
            } catch (Exception e) {
                java.util.logging.Logger.getLogger("SimplexAdminSuite").warning("Link-Filter-Muster konnten nicht gespeichert werden: " + e.getMessage());
            }
        }

        synchronized List<Map<String, Object>> views() {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Rule r : rules) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", r.id()); m.put("pattern", r.pattern()); m.put("mode", r.mode()); m.put("label", r.label()); m.put("enabled", r.enabled());
                m.put("createdBy", r.createdBy()); m.put("createdAt", r.createdAt()); m.put("hits", hits.getOrDefault(r.id(), 0L)); m.put("valid", r.compiled() != null);
                out.add(m);
            }
            return Collections.unmodifiableList(out);
        }

        private static String label(String value) {
            String v = value == null ? "" : value.replaceAll("[\\p{Cntrl}§]", "").strip();
            return v.length() > 60 ? v.substring(0, 60) : v;
        }
    }
}
