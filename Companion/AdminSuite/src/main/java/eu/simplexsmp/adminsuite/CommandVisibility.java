package eu.simplexsmp.adminsuite;

import com.sun.net.httpserver.HttpExchange;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.permissions.PermissionAttachmentInfo;

import java.util.*;

/**
 * 10.28.0: Smarte Befehls-Sichtbarkeit (nur Anzeige/Tab-Vervollständigung – ausführen regeln weiterhin die Rechte).
 *
 * <p>Viele Plugins (z. B. WorldEdit) melden Befehle ohne Bukkit-Recht an; Paper zeigt sie dann allen Spielern. Im Modus
 * {@code smart} (Standard) sieht ein Spieler einen solchen Befehl nur, wenn er irgendein Recht dieses Plugins besitzt
 * (über LuckPerms usw.). Dazu kommen: Namensraum-Varianten ({@code plugin:befehl}) werden ausgeblendet, eine Liste
 * immer sichtbarer Standardbefehle und eine Liste zusätzlich versteckter Befehle.</p>
 */
final class CommandVisibility implements Listener {
    static final String FEATURE = "command-visibility-v1";
    private static final String ROOT = "command-management.";
    static final List<String> DEFAULT_ALWAYS = List.of("help", "list", "msg", "tell", "w", "r", "me", "spawn", "home", "sethome", "homes", "tpa", "tpaccept", "tpdeny",
            "rules", "vote", "ticket", "report", "discord", "link", "profil", "profile", "chat", "ignorieren", "ignore", "warps", "points", "shop", "lands", "feedback");

    private final SimplexAdminSuite plugin;

    CommandVisibility(SimplexAdminSuite plugin) { this.plugin = plugin; }

    void start() { }

    String mode() {
        String mode = plugin.getConfig().getString(ROOT + "visibility", "smart");
        return Set.of("smart", "permission", "off").contains(mode) ? mode : "smart";
    }
    boolean hideNamespaced() { return plugin.getConfig().getBoolean(ROOT + "hide-namespaced", true); }
    Set<String> always() { return lower(plugin.getConfig().getStringList(ROOT + "always-visible").isEmpty() && !plugin.getConfig().isSet(ROOT + "always-visible") ? DEFAULT_ALWAYS : plugin.getConfig().getStringList(ROOT + "always-visible")); }
    Set<String> strict() { return plugin.getConfig().isSet(ROOT + "strict-plugins") ? lower(plugin.getConfig().getStringList(ROOT + "strict-plugins")) : Set.of("essentials", "cmi"); }
    Set<String> hidden() { return lower(plugin.getConfig().getStringList(ROOT + "hidden")); }

    private static Set<String> lower(Collection<String> values) {
        Set<String> out = new LinkedHashSet<>();
        for (String v : values) { String root = PlayerCommandManager.configuredRoot(v); if (!root.isEmpty()) out.add(root); }
        return out;
    }

    /** Per-event context: the player's granted permission prefixes, computed once per command-tree send. */
    final class Context {
        final Player player;
        final Set<String> granted = new HashSet<>();
        final Set<String> always = always(), hidden = hidden();
        final boolean namespaced = hideNamespaced();
        final String mode = mode();
        Context(Player player) {
            this.player = player;
            for (PermissionAttachmentInfo info : player.getEffectivePermissions()) if (info.getValue()) granted.add(info.getPermission().toLowerCase(Locale.ROOT));
        }
        boolean hasPrefix(String prefix) {
            String p = prefix.toLowerCase(Locale.ROOT);
            if (granted.contains(p) || granted.contains(p + ".*")) return true;
            for (String g : granted) if (g.startsWith(p + ".")) return true;
            return false;
        }
    }

    Context context(Player player) { return new Context(player); }

    /** Returns true when the command should be hidden in addition to the classic permission check. */
    boolean hide(Context c, String root, Command command) {
        if (c.mode.equals("off")) return false;
        String bare = root.substring(root.indexOf(':') + 1);
        if (c.hidden.contains(root) || c.hidden.contains(bare)) return true;
        if (c.always.contains(bare) && command != null && command.testPermissionSilent(c.player)) return false;
        if (c.namespaced && root.contains(":")) return true;
        if (!c.mode.equals("smart") || command == null) return false;
        String permission = command.getPermission();
        if (permission != null && !permission.isBlank()) return false; // the classic check already decides
        String owner = owner(command);
        if (owner.isEmpty() || owner.equals("minecraft") || owner.equals("bukkit") || owner.equals("paper")) return false;
        if (owner.equalsIgnoreCase(plugin.getName())) return false; // own commands carry their own checks
        String name = bare.replaceFirst("^/+", "");
        // A permission named after the command always counts (essentials.home, cmi.command.home, worldedit.wand …).
        if (c.hasPrefix(owner + "." + name) || c.hasPrefix(owner + ".command." + name) || c.hasPrefix(owner + ".commands." + name)) return false;
        // Plugins that check one permission per command internally need exactly that permission.
        if (strict().contains(owner)) return true;
        // Otherwise show the command only to players with any permission of its plugin (worldedit.*, …).
        return !c.hasPrefix(owner) && !c.hasPrefix(owner.replace("-", ""));
    }

    static String owner(Command command) {
        if (command instanceof PluginIdentifiableCommand identifiable && identifiable.getPlugin() != null) return identifiable.getPlugin().getName().toLowerCase(Locale.ROOT);
        String type = command.getClass().getName().toLowerCase(Locale.ROOT);
        if (type.contains("vanillacommandwrapper") || type.startsWith("net.minecraft")) return "minecraft";
        if (type.startsWith("org.bukkit") || type.startsWith("io.papermc") || type.startsWith("com.destroystokyo")) return "paper";
        // Brigadier-registered plugin commands (Paper lifecycle API) – the label namespace names the plugin.
        String label = command.getLabel() == null ? "" : command.getLabel();
        return label.contains(":") ? label.substring(0, label.indexOf(':')).toLowerCase(Locale.ROOT) : "";
    }

    /** Preview for app/web: which commands a typical player (no extra rights) would see. */
    Map<String, Object> status(Player preview) {
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Command> known = new TreeMap<>(Bukkit.getCommandMap().getKnownCommands());
        Context context = preview == null ? null : context(preview);
        int visible = 0, hiddenCount = 0;
        for (var entry : known.entrySet()) {
            String root = entry.getKey().toLowerCase(Locale.ROOT);
            if (root.contains(":") && hideNamespaced()) continue;
            Command command = entry.getValue();
            String owner = owner(command);
            boolean hidden = hidden().contains(root);
            boolean always = always().contains(root);
            Boolean seen = context == null ? null : !(hide(context, root, command) || !command.testPermissionSilent(preview));
            if (Boolean.TRUE.equals(seen)) visible++; else if (seen != null) hiddenCount++;
            rows.add(SimplexAdminSuite.appMap("command", root, "plugin", owner, "permission", command.getPermission() == null ? "" : command.getPermission(),
                    "hidden", hidden, "always", always, "visibleForPreview", seen));
        }
        return SimplexAdminSuite.appMap("feature", FEATURE, "mode", mode(), "hideNamespaced", hideNamespaced(),
                "alwaysVisible", new ArrayList<>(always()), "hidden", new ArrayList<>(hidden()), "commands", rows,
                "preview", preview == null ? null : SimplexAdminSuite.appMap("player", preview.getName(), "visible", visible, "hidden", hiddenCount));
    }

    Map<String, Object> apply(String actor, Map<String, Object> body) {
        String op = String.valueOf(body.getOrDefault("operation", "settings"));
        switch (op) {
            case "settings" -> {
                if (body.get("mode") instanceof String m && Set.of("smart", "permission", "off").contains(m)) plugin.getConfig().set(ROOT + "visibility", m);
                if (body.get("hideNamespaced") instanceof Boolean b) plugin.getConfig().set(ROOT + "hide-namespaced", b);
            }
            case "hide", "show", "always", "unalways" -> {
                String root = PlayerCommandManager.configuredRoot(String.valueOf(body.getOrDefault("command", "")));
                if (root.isEmpty()) throw new IllegalArgumentException("Befehl fehlt.");
                String key = op.equals("hide") || op.equals("show") ? "hidden" : "always-visible";
                List<String> list = new ArrayList<>(key.equals("hidden") ? hidden() : always());
                if (op.equals("hide") || op.equals("always")) { if (!list.contains(root)) list.add(root); } else list.remove(root);
                plugin.getConfig().set(ROOT + key, list);
            }
            case "reset-always" -> plugin.getConfig().set(ROOT + "always-visible", new ArrayList<>(DEFAULT_ALWAYS));
            default -> throw new IllegalArgumentException("Unbekannte Aktion");
        }
        plugin.saveConfig();
        plugin.expansionAudit(actor, null, "Befehls-Sichtbarkeit geändert", op + " " + body.getOrDefault("command", body.getOrDefault("mode", "")));
        for (Player p : Bukkit.getOnlinePlayers()) try { p.updateCommands(); } catch (RuntimeException ignored) { }
        return status(null);
    }

    boolean route(AppApiManager api, HttpExchange x, AppApiSecurity.Key key, String path, String method, long rev) throws Exception {
        if (!path.equals("/v1/command-visibility")) return false;
        api.requirePermission(key, "data.commands");
        if (method.equals("GET")) {
            String previewName = AppApiManager.query(x.getRequestURI()).getOrDefault("preview", "");
            Map<String, Object> data = new LinkedHashMap<>(api.onMain(rev, () -> status(previewName.isBlank() ? null : Bukkit.getPlayerExact(previewName))));
            data.put("manage", api.allows(key, "action.commands.update") && AppApiSecurity.permitted(key, "manage"));
            AppApiManager.send(x, 200, data);
            return true;
        }
        if (!method.equals("POST")) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
        if (!api.allows(key, "action.commands.update") || !AppApiSecurity.permitted(key, "manage")) throw new AppApiManager.ApiError(403, "Benötigt action.commands.update");
        Map<String, Object> body = AppApiManager.body(x, 4096);
        String actor = api.actorName(key);
        AppApiManager.send(x, 200, api.onMain(rev, () -> apply(actor, body)));
        return true;
    }
}
