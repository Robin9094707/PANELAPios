package eu.simplexsmp.adminsuite;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

import static eu.simplexsmp.adminsuite.SimplexAdminSuite.appMap;

/**
 * Pure planning of a SimplexHomes transfer between two homes.yml files (no Bukkit server needed).
 * Homes are copied or moved from the old to the new account; the new account keeps its own homes
 * (merge) or gets exactly the transferred ones (replace).
 */
final class HomeTransfer {
    static final String OFF = "off", COPY = "copy", MOVE = "move", MERGE = "merge", REPLACE = "replace";
    static final int MAX_NAMES = 512;
    private static final Pattern VALID = Pattern.compile("^[A-Za-z0-9_-]{1,32}$");

    record Request(String mode, String target, List<String> names) {
        Request {
            mode = Set.of(COPY, MOVE).contains(mode) ? mode : OFF;
            target = REPLACE.equals(target) ? REPLACE : MERGE;
            names = names == null ? List.of() : names.stream().filter(Objects::nonNull).map(String::strip)
                .filter(name -> !name.isEmpty() && name.length() <= 64).distinct().limit(MAX_NAMES).toList();
        }
        boolean active() { return !mode.equals(OFF); }
        boolean selected(String name) { return names.isEmpty() || names.stream().anyMatch(name::equalsIgnoreCase); }
        Map<String,Object> json() { return appMap("mode", mode, "target", target, "names", names); }
    }

    record Plan(byte[] sourceAfter, byte[] targetAfter, List<Map<String,Object>> source, List<Map<String,Object>> target,
                int transferred, int renamed, int removed, int resultCount) {}

    private HomeTransfer() {}

    static YamlConfiguration yaml(byte[] bytes) {
        var yaml = new YamlConfiguration();
        if (bytes == null || bytes.length == 0) return yaml;
        try { yaml.loadFromString(new String(bytes, StandardCharsets.UTF_8)); }
        catch (InvalidConfigurationException invalid) { throw new IllegalArgumentException("Home-Datei enthält ungültiges YAML."); }
        return yaml;
    }

    /** Names in the stored order: meta.order first, then the remaining keys. */
    static List<String> names(YamlConfiguration yaml) {
        var homes = yaml.getConfigurationSection("homes");
        if (homes == null) return List.of();
        var keys = new ArrayList<>(homes.getKeys(false));
        var sorted = new ArrayList<String>();
        for (String entry : yaml.getStringList("meta.order")) {
            keys.stream().filter(entry::equalsIgnoreCase).findFirst().ifPresent(key -> { if (!contains(sorted, key)) sorted.add(key); });
        }
        for (String key : keys) if (!contains(sorted, key)) sorted.add(key);
        return sorted;
    }

    static Map<String,Object> describe(ConfigurationSection row, String name, boolean favorite) {
        return appMap("name", name, "world", row.getString("world", row.getString("World", "world")),
            "x", round(number(row, "x")), "y", round(number(row, "y")), "z", round(number(row, "z")), "favorite", favorite);
    }

    static Plan plan(byte[] sourceBytes, byte[] targetBytes, UUID targetId, String targetName, UUID sourceId, Request request) {
        if (!request.active()) throw new IllegalArgumentException("Keine Home-Übertragung gewählt.");
        YamlConfiguration source = yaml(sourceBytes), target = yaml(targetBytes);
        List<String> sourceNames = names(source), targetNames = names(target);
        List<String> sourceFavorites = source.getStringList("meta.favorites"), targetFavorites = target.getStringList("meta.favorites");
        for (String wanted : request.names()) {
            if (!contains(sourceNames, wanted)) throw new IllegalArgumentException("Home " + wanted + " gibt es auf dem alten Account nicht mehr.");
        }
        List<String> moving = sourceNames.stream().filter(request::selected).toList();
        if (moving.isEmpty()) throw new IllegalArgumentException("Der alte Account hat keine Homes zum Übertragen.");

        boolean replace = request.target().equals(REPLACE);
        List<String> taken = new ArrayList<>(replace ? List.of() : targetNames);
        List<String> order = new ArrayList<>(replace ? List.of() : targetNames);
        List<String> favorites = new ArrayList<>();
        if (!replace) for (String f : targetFavorites) if (contains(targetNames, f) && !contains(favorites, f)) favorites.add(f);
        if (replace) target.set("homes", null);

        long now = System.currentTimeMillis();
        int renamed = 0;
        List<Map<String,Object>> sourceRows = new ArrayList<>();
        for (String name : sourceNames) {
            var row = source.getConfigurationSection("homes." + name);
            if (row == null) continue;
            boolean favorite = contains(sourceFavorites, name);
            var info = describe(row, name, favorite);
            boolean chosen = moving.contains(name);
            info.put("selected", chosen);
            if (chosen) {
                String result = free(name, taken);
                taken.add(result);
                if (!result.equals(name)) renamed++;
                info.put("result", result);
                info.put("renamed", !result.equals(name));
                copy(row, target.createSection("homes." + result));
                var copied = target.getConfigurationSection("homes." + result);
                copied.set("owner-uuid", targetId.toString());
                copied.set("owner-name", targetName);
                copied.set("updated-at", now);
                copied.set("source", "simplex-admin-suite-transfer");
                copied.set("transferred-from", sourceId.toString());
                order.add(result);
                if (favorite && !contains(favorites, result)) favorites.add(result);
            }
            sourceRows.add(info);
        }
        List<Map<String,Object>> targetRows = new ArrayList<>();
        var targetYamlBefore = yaml(targetBytes);
        for (String name : targetNames) {
            var row = targetYamlBefore.getConfigurationSection("homes." + name);
            if (row == null) continue;
            var info = describe(row, name, contains(targetFavorites, name));
            info.put("kept", !replace);
            targetRows.add(info);
        }
        target.set("meta.order", order);
        target.set("meta.favorites", favorites);

        byte[] sourceAfter = sourceBytes;
        if (request.mode().equals(MOVE)) {
            for (String name : moving) source.set("homes." + name, null);
            if (source.getConfigurationSection("homes") == null) source.createSection("homes");
            source.set("meta.order", sourceNames.stream().filter(n -> !moving.contains(n)).toList());
            source.set("meta.favorites", sourceFavorites.stream().filter(f -> contains(sourceNames, f) && !contains(moving, f)).distinct().toList());
            sourceAfter = source.saveToString().getBytes(StandardCharsets.UTF_8);
        }
        byte[] targetAfter = target.saveToString().getBytes(StandardCharsets.UTF_8);
        return new Plan(sourceAfter, targetAfter, sourceRows, targetRows, moving.size(), renamed,
            replace ? targetNames.size() : 0, order.size());
    }

    /** A free, valid SimplexHomes name: the original, or name_2, name_3 … (case-insensitive, at most 32 characters). */
    static String free(String name, List<String> taken) {
        String base = VALID.matcher(name).matches() ? name : name.replaceAll("[^A-Za-z0-9_-]", "_");
        if (base.isEmpty()) base = "home";
        if (base.length() > 32) base = base.substring(0, 32);
        if (!contains(taken, base)) return base;
        for (int i = 2; ; i++) {
            String suffix = "_" + i;
            String candidate = base.substring(0, Math.min(base.length(), 32 - suffix.length())) + suffix;
            if (!contains(taken, candidate)) return candidate;
        }
    }

    private static void copy(ConfigurationSection from, ConfigurationSection to) {
        for (String key : from.getKeys(false)) {
            var child = from.getConfigurationSection(key);
            if (child != null) copy(child, to.createSection(key));
            else to.set(key, from.get(key));
        }
    }

    private static boolean contains(Collection<String> values, String needle) {
        return needle != null && values.stream().anyMatch(needle::equalsIgnoreCase);
    }

    private static double number(ConfigurationSection row, String key) {
        double n = row.getDouble(key, row.getDouble(key.toUpperCase(Locale.ROOT)));
        return Double.isFinite(n) ? n : 0;
    }

    private static double round(double value) { return Math.round(value * 10) / 10.0; }
}
