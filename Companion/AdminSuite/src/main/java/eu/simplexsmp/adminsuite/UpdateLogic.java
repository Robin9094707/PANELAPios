package eu.simplexsmp.adminsuite;

import java.math.BigInteger;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 11.0.0: pure rules for versions and importance. No Bukkit, no network – covered by the regression harness. */
final class UpdateLogic {
    enum Step { NONE, PATCH, MINOR, MAJOR }
    private static final Pattern NUMBERS = Pattern.compile("[0-9]+(?:\\.[0-9]+)*");
    private static final Pattern PRE = Pattern.compile("(?i)(?:^|[^a-z])(alpha|beta|snapshot|pre|rc|dev|a(?=\\d)|b(?=\\d))(?:[^a-z]*)([0-9]*)");
    private static final Pattern SECURITY = Pattern.compile("(?i)\\b(security|vulnerab\\w*|exploit\\w*|cve-\\d+|sicherheit\\w*|dupe|duplication|duplizier\\w*|rce|backdoor|token leak|data loss|datenverlust)\\b");
    private static final Pattern STABILITY = Pattern.compile("(?i)\\b(crash\\w*|absturz\\w*|abstürz\\w*|memory leak|deadlock|corrupt\\w*|critical|kritisch\\w*|hotfix)\\b");
    private UpdateLogic() { }

    /** "v5.4.1-bukkit" → 5.4.1; an attached Minecraft range ("mc26.3-2.1", "2.1+26.3") is not part of the version. */
    static String core(String version) {
        String v = version == null ? "" : version.strip().replaceFirst("(?i)^(version|release|build|ver)[ ._-]*", "").replaceFirst("(?i)^v(?=\\d)", "");
        v = v.replaceAll("(?i)\\+.*$", "").replaceAll("(?i)[-_ ](mc|minecraft)[-_ ]?[0-9.x]+", "").replaceAll("(?i)^(mc|minecraft)[-_ ]?[0-9.x]+[-_ ]", "");
        Matcher m = NUMBERS.matcher(v);
        return m.find() ? m.group() : "";
    }
    static boolean prerelease(String version) { return version != null && PRE.matcher(version).find(); }
    private static int rank(String version) {
        Matcher m = PRE.matcher(version == null ? "" : version);
        if (!m.find()) return 4;
        return switch (m.group(1).toLowerCase(Locale.ROOT)) { case "alpha", "a", "dev", "snapshot" -> 1; case "beta", "b" -> 2; default -> 3; };
    }
    private static BigInteger preNumber(String version) {
        Matcher m = PRE.matcher(version == null ? "" : version);
        return m.find() && !m.group(2).isEmpty() ? new BigInteger(m.group(2)) : BigInteger.ZERO;
    }
    /** Positive when a is newer. Two versions without any number are only equal when the text is equal. */
    static int compare(String a, String b) {
        String x = core(a), y = core(b);
        if (x.isEmpty() || y.isEmpty()) return x.isEmpty() && y.isEmpty() ? 0 : x.isEmpty() ? -1 : 1;
        String[] p = x.split("\\."), q = y.split("\\.");
        for (int i = 0; i < Math.max(p.length, q.length); i++) {
            int c = new BigInteger(i < p.length ? p[i] : "0").compareTo(new BigInteger(i < q.length ? q[i] : "0"));
            if (c != 0) return c;
        }
        int r = Integer.compare(rank(a), rank(b));
        return r != 0 ? r : rank(a) < 4 ? preNumber(a).compareTo(preNumber(b)) : 0;
    }
    static Step step(String installed, String latest) {
        if (compare(latest, installed) <= 0) return Step.NONE;
        String[] a = core(installed).split("\\."), b = core(latest).split("\\.");
        if (core(installed).isEmpty()) return Step.MINOR;
        if (!strip(part(a, 0)).equals(strip(part(b, 0)))) return Step.MAJOR;
        return strip(part(a, 1)).equals(strip(part(b, 1))) ? Step.PATCH : Step.MINOR;
    }
    private static String part(String[] parts, int i) { return i < parts.length ? parts[i] : "0"; }
    private static String strip(String s) { String out = s.replaceFirst("^0+", ""); return out.isEmpty() ? "0" : out; }

    /** critical = security/data, important = crash fixes or needed for the running server version, normal, major. */
    static String importance(Step step, String changelog, boolean installedSupportsServer) {
        String text = changelog == null ? "" : changelog;
        if (SECURITY.matcher(text).find()) return "critical";
        if (!installedSupportsServer || STABILITY.matcher(text).find()) return "important";
        return step == Step.MAJOR ? "major" : "normal";
    }
    static int importanceRank(String importance) { return switch (importance) { case "critical" -> 0; case "important" -> 1; case "normal" -> 2; case "major" -> 3; default -> 4; }; }

    /** Exact version or a stated family ("26.3.x", "26"). An empty list means the site does not say. */
    static Boolean supports(Collection<String> versions, String server) {
        if (versions == null || versions.isEmpty()) return null;
        String s = server.strip();
        for (String raw : versions) {
            String v = raw.strip().toLowerCase(Locale.ROOT);
            if (v.equals(s)) return true;
            if (v.endsWith(".x") && (s + ".").startsWith(v.substring(0, v.length() - 1))) return true;
            int dash = v.indexOf('-');
            if (dash > 0 && NUMBERS.matcher(v.substring(0, dash)).matches() && NUMBERS.matcher(v.substring(dash + 1)).matches()
                && compare(s, v.substring(0, dash)) >= 0 && compare(s, v.substring(dash + 1)) <= 0) return true;
        }
        return false;
    }
    static String identity(String name) {
        return name == null ? "" : name.toLowerCase(Locale.ROOT).replaceAll("\\(.*?\\)|\\[.*?]", "").replaceAll("[^a-z0-9]", "");
    }
    /** A search hit is only trusted when the plugin name is really the same – never because of a partial match. */
    static boolean sameName(String plugin, String candidate) {
        String a = identity(plugin), b = identity(candidate);
        return a.length() >= 3 && (a.equals(b) || (a + "plugin").equals(b) || a.equals(b + "plugin"));
    }
}
