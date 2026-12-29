package eu.simplexsmp.adminsuite;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * 11.0.0: one roster for every admin. A person has a mode that says which accounts have to be linked before
 * admin rights work. Server operators, the bound owner and the main admin of the panel are never locked out.
 * Nothing is deleted: an incomplete person keeps role and rights, they only pause until everything is linked.
 */
final class AdminTeam {
    static final String FEATURE = "admin-team-v1";
    enum Mode {
        FULL("Vollständig", "Minecraft, Discord und Panel-Konto", true, true, true),
        INGAME("Nur im Spiel", "Minecraft und Discord, kein Panel-Konto nötig", true, true, false),
        PANEL("Nur Panel", "Nur ein Panel-Konto, keine Rechte im Spiel nötig", false, false, true),
        FREE("Keine Pflicht", "Ausnahme durch den Hauptadmin", false, false, false);
        final String title, explain; final boolean minecraft, discord, panel;
        Mode(String title, String explain, boolean minecraft, boolean discord, boolean panel) {
            this.title = title; this.explain = explain; this.minecraft = minecraft; this.discord = discord; this.panel = panel;
        }
        static Mode parse(String value, Mode fallback) {
            try { return value == null || value.isBlank() ? fallback : valueOf(value.trim().toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException e) { return fallback; }
        }
    }

    /** Pure rule, covered by the regression harness. */
    static List<String> missing(Mode mode, boolean minecraft, boolean discord, boolean panel, boolean discordAvailable) {
        List<String> out = new ArrayList<>();
        if (mode.minecraft && !minecraft) out.add("Minecraft");
        if (mode.discord && discordAvailable && !discord) out.add("Discord");
        if (mode.panel && !panel) out.add("Panel");
        return List.copyOf(out);
    }

    private final SimplexAdminSuite plugin;
    private final Path file;
    private final Properties state = new Properties();
    private volatile Set<UUID> locked = Set.of(), operators = Set.of();
    private final Map<UUID, Long> hinted = new HashMap<>();

    AdminTeam(SimplexAdminSuite plugin) throws IOException {
        this.plugin = plugin;
        this.file = plugin.getDataFolder().toPath().resolve("admin-team.properties");
        if (Files.exists(file)) try (var in = Files.newBufferedReader(file)) { state.load(in); }
    }

    private AppUsers users() { return plugin.appApi == null ? null : plugin.appApi.security.users; }
    boolean enforced() { return plugin.getConfig().getBoolean("admin-team.enforce", true); }
    Mode defaultMode() { return Mode.parse(plugin.getConfig().getString("admin-team.default-mode", "full"), Mode.FULL); }
    boolean discordAvailable() { return plugin.accountLinks != null && plugin.discordRelay() != null && plugin.discordRelay().configured(); }

    private static String key(UUID minecraft, String user) { return minecraft != null ? "mc." + minecraft : "user." + user; }
    synchronized Mode mode(UUID minecraft, String user) {
        Mode byPlayer = minecraft == null ? null : Mode.parse(state.getProperty("mc." + minecraft), null);
        if (byPlayer != null) return byPlayer;
        Mode byUser = user == null || user.isEmpty() ? null : Mode.parse(state.getProperty("user." + user), null);
        return byUser != null ? byUser : defaultMode();
    }
    private synchronized void store(UUID minecraft, String user, Mode mode) throws IOException {
        Properties next = new Properties(); next.putAll(state);
        if (minecraft != null) next.remove("mc." + minecraft);
        if (user != null && !user.isEmpty()) next.remove("user." + user);
        if (mode != null) next.setProperty(key(minecraft, user), mode.name());
        AtomicState.save(file, next, "SimplexAdminSuite 11.0 - admin team");
        state.clear(); state.putAll(next);
    }
    /** A panel account that gets linked later keeps the exception that was set for its user name, and vice versa. */
    boolean exempt(UUID minecraft, String user) {
        AppUsers users = users();
        if (user != null && !user.isEmpty() && users != null && users.owner(user)) return true;
        if (minecraft == null) return false;
        return plugin.adminAccess.isOwner(minecraft) || (Bukkit.isPrimaryThread() ? Bukkit.getOfflinePlayer(minecraft).isOp() : operators.contains(minecraft));
    }
    List<String> missingFor(UUID minecraft, String user) {
        if (!enforced() || exempt(minecraft, user)) return List.of();
        AppUsers users = users();
        boolean discord = minecraft != null && plugin.accountLinks != null && plugin.accountLinks.store.byMinecraft(minecraft) != null;
        boolean panel = users != null && user != null && !user.isEmpty() && users.exists(user);
        return missing(mode(minecraft, user), minecraft != null, discord, panel, discordAvailable());
    }
    /** Hint for a panel account; the empty string means nothing is missing. */
    String panelHint(String user) {
        AppUsers users = users(); if (users == null || !users.exists(user)) return "";
        return hint(missingFor(users.minecraft(user), user));
    }
    static String hint(List<String> missing) {
        if (missing.isEmpty()) return "";
        List<String> parts = new ArrayList<>();
        for (String m : missing) parts.add(switch (m) {
            case "Minecraft" -> "Minecraft-Konto verknüpfen"; case "Discord" -> "Discord-Konto in Minecraft mit /link verknüpfen"; default -> "Panel-Konto vom Hauptadmin anlegen lassen"; });
        return String.join(" und ", parts);
    }

    boolean locked(UUID id) { return locked.contains(id); }

    /** Runs on the server thread every few seconds and after changes. */
    void refresh() {
        Set<UUID> ops = new HashSet<>();
        for (OfflinePlayer op : Bukkit.getOperators()) ops.add(op.getUniqueId());
        operators = Set.copyOf(ops);
        Set<UUID> next = new HashSet<>();
        if (enforced() && plugin.adminAccess != null && users() != null) for (Player p : Bukkit.getOnlinePlayers()) {
            if (plugin.adminAccess.master(p) || !plugin.adminAccess.candidate(p)) continue;
            List<String> missing = missingFor(p.getUniqueId(), users().userForMinecraft(p.getUniqueId()));
            if (missing.isEmpty()) continue;
            next.add(p.getUniqueId());
            long now = System.currentTimeMillis();
            if (now - hinted.getOrDefault(p.getUniqueId(), 0L) > 600_000) {
                hinted.put(p.getUniqueId(), now);
                p.sendMessage(plugin.prefix() + "§eDeine Admin-Rechte pausieren, bis alles verknüpft ist: §f" + hint(missing) + "§e. Der Hauptadmin kann das auch im Panel unter „Admin-Team“ erledigen.");
            }
        }
        Set<UUID> before = locked;
        if (next.equals(before)) return;
        Set<UUID> changed = new HashSet<>(before); changed.addAll(next);
        locked = Set.copyOf(next);
        for (UUID id : changed) {
            if (next.contains(id) == before.contains(id)) continue;
            plugin.invalidateAdminSession(id);
            Player online = Bukkit.getPlayer(id);
            if (online == null) continue;
            plugin.adminAccess.reapply(online);
            online.closeInventory();
            try { online.updateCommands(); } catch (RuntimeException ignored) { }
            if (!next.contains(id)) online.sendMessage(plugin.prefix() + "§aAlles verknüpft. Deine Admin-Rechte sind wieder aktiv.");
        }
    }

    // ------------------------------------------------------------------ roster for app, web and Discord

    Map<String, Object> data(boolean manage) {
        AppUsers users = users();
        Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
        if (users != null) for (var account : users.list()) {
            String name = String.valueOf(account.get("username"));
            UUID id = users.minecraft(name);
            rows.put(id == null ? "user:" + name : id.toString(), row(id, name));
        }
        Set<UUID> players = new LinkedHashSet<>();
        for (OfflinePlayer op : Bukkit.getOperators()) players.add(op.getUniqueId());
        if (plugin.adminAccess.owner() != null) players.add(plugin.adminAccess.owner());
        players.addAll(plugin.adminAccess.assigned());
        players.addAll(plugin.staffMemberIds());
        for (Player p : Bukkit.getOnlinePlayers()) if (plugin.adminAccess.candidate(p)) players.add(p.getUniqueId());
        for (UUID id : players) rows.computeIfAbsent(id.toString(), k -> row(id, users == null ? "" : users.userForMinecraft(id)));
        List<Map<String, Object>> items = new ArrayList<>(rows.values());
        items.sort(Comparator.comparing((Map<String, Object> r) -> !Boolean.TRUE.equals(r.get("exempt"))).thenComparing(r -> ((List<?>) r.get("missing")).isEmpty())
            .thenComparing(r -> String.valueOf(r.get("name")).toLowerCase(Locale.ROOT)));
        List<Object> modes = new ArrayList<>();
        for (Mode m : Mode.values()) modes.add(SimplexAdminSuite.appMap("id", m.name(), "title", m.title, "explain", m.explain));
        return SimplexAdminSuite.appMap("items", items, "modes", modes, "defaultMode", defaultMode().name(), "enforce", enforced(), "discordAvailable", discordAvailable(),
            "manage", manage, "roles", plugin.adminAccess.roleCatalog(), "presets", manage && plugin.appApi != null ? plugin.appApi.presets() : List.of(),
            "incomplete", items.stream().filter(r -> !((List<?>) r.get("missing")).isEmpty()).count());
    }

    private Map<String, Object> row(UUID id, String user) {
        AppUsers users = users();
        AccountLinks.Link discord = id == null || plugin.accountLinks == null ? null : plugin.accountLinks.store.byMinecraft(id);
        SimplexAdminSuite.PlayerProfile profile = id == null ? null : plugin.expansionProfile(id);
        String minecraftName = profile == null ? id == null ? "" : Objects.toString(Bukkit.getOfflinePlayer(id).getName(), "") : profile.displayName();
        boolean account = user != null && !user.isEmpty() && users != null && users.exists(user);
        List<String> missing = missingFor(id, user);
        Set<String> rights = account ? users.permissions(user) : Set.of();
        return SimplexAdminSuite.appMap("id", id == null ? "user:" + user : id.toString(), "name", minecraftName.isEmpty() ? user : minecraftName,
            "minecraft", id == null ? "" : id.toString(), "minecraftName", minecraftName, "username", account ? user : "",
            "discord", discord == null ? "" : discord.discord(), "mode", mode(id, user).name(), "exempt", exempt(id, user), "missing", missing,
            "active", missing.isEmpty() && (!account || users.enabled(user) && users.pausedUntil(user) == 0), "enabled", !account || users.enabled(user),
            "pausedUntil", account ? users.pausedUntil(user) : 0L, "owner", account && users.owner(user), "operator", id != null && Bukkit.getOfflinePlayer(id).isOp(),
            "role", id == null ? "" : plugin.adminAccess.roleKey(id), "roleTitle", id == null ? "" : plugin.adminAccess.roleLabel(id),
            "fullPanel", rights.contains("*"), "rights", rights.size(), "online", id != null && Bukkit.getPlayer(id) != null);
    }

    // ------------------------------------------------------------------ changes (main admin only, server thread)

    Object apply(String actor, Map<String, Object> input) throws Exception {
        String operation = text(input, "operation");
        AppUsers users = users();
        if (users == null) throw new AppApiManager.ApiError(503, "App-API nicht geladen.");
        if (operation.equals("settings")) {
            if (input.get("enforce") instanceof Boolean on) plugin.getConfig().set("admin-team.enforce", on);
            if (input.containsKey("defaultMode")) {
                Mode mode = Mode.parse(text(input, "defaultMode"), null);
                if (mode == null) throw new IllegalArgumentException("Unbekannter Zugangstyp.");
                plugin.getConfig().set("admin-team.default-mode", mode.name().toLowerCase(Locale.ROOT));
            }
            plugin.saveConfig(); refresh();
            plugin.suiteAudit(actor, "Admin-Team", "Vorgabe: " + defaultMode().title + " · Pflicht " + (enforced() ? "an" : "aus"));
            return SimplexAdminSuite.appMap("notice", "Vorgaben gespeichert.");
        }
        UUID id = text(input, "minecraft").isBlank() ? null : resolve(text(input, "minecraft"));
        String user = text(input, "username").isBlank() ? id == null ? "" : users.userForMinecraft(id) : AppUsers.username(text(input, "username"));
        if (id == null && !user.isEmpty()) id = users.minecraft(user);
        String notice; Map<String, Object> extra = Map.of();
        switch (operation) {
            case "mode" -> {
                if (id == null && user.isEmpty()) throw new IllegalArgumentException("Person fehlt.");
                String value = text(input, "mode");
                Mode mode = value.isBlank() ? null : Mode.parse(value, null);
                if (!value.isBlank() && mode == null) throw new IllegalArgumentException("Unbekannter Zugangstyp.");
                store(id, user, mode);
                notice = "Zugangstyp: " + (mode == null ? "Vorgabe (" + defaultMode().title + ")" : mode.title);
            }
            case "add" -> {
                if (id == null) throw new IllegalArgumentException("Minecraft-Name oder UUID fehlt. Der Spieler muss den Server schon besucht haben.");
                String role = text(input, "role");
                if (!role.isBlank() && !exempt(id, user)) plugin.adminAccess.assign(actor, id, role);
                Mode mode = Mode.parse(text(input, "mode"), null);
                store(id, user, mode == defaultMode() ? null : mode);
                if (!text(input, "discord").isBlank()) linkDiscord(id, text(input, "discord"));
                if (!text(input, "newUser").isBlank()) extra = createAccount(actor, id, text(input, "newUser"), text(input, "preset"));
                notice = "Admin hinzugefügt.";
            }
            case "role" -> {
                if (id == null) throw new IllegalArgumentException("Zuerst ein Minecraft-Konto verknüpfen.");
                plugin.adminAccess.assign(actor, id, text(input, "role"));
                notice = "Rolle im Spiel: " + plugin.adminAccess.roleLabel(id);
            }
            case "minecraft" -> {
                if (user.isEmpty()) throw new IllegalArgumentException("Panel-Konto fehlt.");
                String value = text(input, "player");
                UUID next = value.isBlank() ? null : resolve(value);
                if (next != null) { String other = users.userForMinecraft(next); if (!other.isEmpty() && !other.equals(user)) throw new IllegalArgumentException("Dieses Minecraft-Konto gehört bereits zu „" + other + "“."); }
                Mode kept = mode(id, user);
                users.setMinecraft(user, next);
                store(id, user, null);
                if (kept != defaultMode()) store(next, user, kept);
                notice = next == null ? "Minecraft getrennt." : "Minecraft verknüpft.";
            }
            case "discord" -> {
                if (id == null) throw new IllegalArgumentException("Zuerst ein Minecraft-Konto verknüpfen.");
                String discord = text(input, "discord").trim();
                if (discord.isEmpty()) { var old = plugin.accountLinks.store.byMinecraft(id); if (old != null) plugin.accountLinks.store.unlink(id, old.discord()); notice = "Discord getrennt."; }
                else { linkDiscord(id, discord); notice = "Discord verknüpft."; }
            }
            case "panel-user" -> {
                if (id == null) throw new IllegalArgumentException("Minecraft-Konto fehlt.");
                if (!users.userForMinecraft(id).isEmpty()) throw new IllegalArgumentException("Es gibt bereits ein Panel-Konto für diese Person.");
                String existing = AppUsers.username(text(input, "newUser"));
                if (users.exists(existing)) { if (users.minecraft(existing) != null) throw new IllegalArgumentException("Dieses Panel-Konto ist schon mit einem anderen Spieler verknüpft."); users.setMinecraft(existing, id); notice = "Vorhandenes Panel-Konto verknüpft."; }
                else { extra = createAccount(actor, id, existing, text(input, "preset")); notice = "Panel-Konto angelegt. Setup-Link weitergeben."; }
            }
            case "setup-link" -> {
                if (user.isEmpty()) throw new IllegalArgumentException("Es gibt noch kein Panel-Konto.");
                extra = plugin.appApi.setupFor(user, 1440);
                notice = "Einmaliger Setup-Link, 24 Stunden gültig.";
            }
            default -> throw new IllegalArgumentException("Unbekannte Admin-Aktion.");
        }
        refresh(); plugin.adminAccess.refreshPanelSuspension();
        String target = !user.isEmpty() ? user : String.valueOf(id);
        plugin.suiteAudit(actor, "Admin-Team", target + " · " + notice);
        Map<String, Object> out = SimplexAdminSuite.appMap("notice", notice); out.putAll(extra);
        return out;
    }

    private Map<String, Object> createAccount(String actor, UUID id, String wanted, String preset) throws IOException {
        AppUsers users = users(); String name = AppUsers.username(wanted);
        if (users.exists(name)) throw new IllegalArgumentException("Dieser Benutzername ist bereits vergeben.");
        Set<String> rights = plugin.appApi.presetRights(preset.isBlank() ? "support" : preset);
        users.save(name, AccountCrypto.password(), rights, true);
        try { users.setMinecraft(name, id); }
        catch (IOException | RuntimeException e) { users.setEnabled(name, false); throw e; }
        Map<String, Object> out = new LinkedHashMap<>(plugin.appApi.setupFor(name, 1440));
        out.put("username", name);
        return out;
    }
    private void linkDiscord(UUID id, String discord) throws Exception {
        if (!discord.matches("[0-9]{15,22}")) throw new IllegalArgumentException("Discord-Benutzer-ID mit 15–22 Ziffern eingeben (Entwicklermodus → ID kopieren).");
        SimplexAdminSuite.PlayerProfile profile = plugin.expansionProfile(id);
        if (profile == null) throw new IllegalArgumentException("Minecraft-Spieler nicht gefunden.");
        var old = plugin.accountLinks.store.byMinecraft(id);
        var link = plugin.accountLinks.store.replace(id, old == null ? "" : old.discord(), discord, profile.displayName());
        if (plugin.discordRelay() != null) plugin.discordRelay().syncLinkedNickname(link, profile.displayName());
    }
    private UUID resolve(String value) {
        UUID id = plugin.controlResolve(value.trim());
        if (id == null || plugin.expansionProfile(id) == null) throw new IllegalArgumentException("Minecraft-Spieler nicht gefunden. Das Konto muss den Server bereits besucht haben.");
        return id;
    }
    private static String text(Map<String, Object> input, String key) { return String.valueOf(input.getOrDefault(key, "")); }
}
