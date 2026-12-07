package eu.simplexsmp.adminsuite;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 10.28.0: Live-Modus für Admins (Streams, Aufnahmen, Turniere).
 *
 * <p>Während der Live-Modus läuft, bekommt der Admin im Spiel keine Staff-Chat-Hinweise, Ticket-Meldungen, Reports,
 * Watchlist- oder Sicherheitsmeldungen. Optional (nach einer Rückfrage) wird auch der öffentliche Chat ausgeblendet.
 * Der Modus gilt entweder für eine feste Dauer oder bis zum Verlassen des Servers. Jeder Admin kann ihn nur für
 * sich selbst schalten; App und Web zeigen den Status.</p>
 */
final class LiveMode implements Listener {
    static final String FEATURE = "live-mode-v1";
    static final String PERMISSION = "simplexadminsuite.live";

    record State(long until, boolean hideChat, long since) {
        boolean untilDisconnect() { return until == Long.MAX_VALUE; }
    }

    private final SimplexAdminSuite plugin;
    private final Path file;
    private final Map<UUID, State> states = new ConcurrentHashMap<>();
    private BukkitTask task;

    LiveMode(SimplexAdminSuite plugin) {
        this.plugin = plugin;
        this.file = plugin.getDataFolder().toPath().resolve("live-mode.properties");
        load();
    }

    void start() { task = Bukkit.getScheduler().runTaskTimer(plugin, this::expire, 100L, 100L); }
    void stop() { if (task != null) task.cancel(); save(); }

    boolean active(UUID id) {
        State state = states.get(id);
        return state != null && state.until > System.currentTimeMillis();
    }

    boolean hidesChat(UUID id) { State state = states.get(id); return state != null && state.hideChat && active(id); }

    State state(UUID id) { return active(id) ? states.get(id) : null; }

    boolean allowed(Player p) { return plugin.has(p, PERMISSION) || plugin.has(p, "simplexadminsuite.admin"); }

    /** @param minutes 0 = until disconnect */
    void enable(Player p, int minutes, boolean hideChat) {
        long now = System.currentTimeMillis();
        long until = minutes <= 0 ? Long.MAX_VALUE : now + Math.min(24 * 60, minutes) * 60_000L;
        states.put(p.getUniqueId(), new State(until, hideChat, now));
        save();
        String duration = minutes <= 0 ? plugin.playerText(p, "bis du den Server verlässt", "until you disconnect") : minutes + " Min.";
        p.sendMessage(plugin.color(plugin.playerText(p,
                "&8[&dLive&8] &fLive-Modus aktiv &7(" + duration + "). Staff-Meldungen und Tickets sind stumm" + (hideChat ? ", der Chat ist ausgeblendet" : "") + ". &8/live aus",
                "&8[&dLive&8] &fLive mode on &7(" + duration + "). Staff messages and tickets are muted" + (hideChat ? ", chat is hidden" : "") + ". &8/live off")));
        effect(p, true);
        plugin.expansionAudit(p.getName(), p.getUniqueId(), "Live-Modus aktiviert", (minutes <= 0 ? "bis Verbindungsende" : minutes + " Minuten") + (hideChat ? " · Chat ausgeblendet" : ""));
    }

    void disable(Player p, boolean announce) {
        if (states.remove(p.getUniqueId()) == null) return;
        save();
        if (announce && p.isOnline()) {
            p.sendMessage(plugin.color(plugin.playerText(p, "&8[&dLive&8] &7Live-Modus beendet – du bekommst wieder alle Meldungen.", "&8[&dLive&8] &7Live mode ended – you receive all notices again.")));
            effect(p, false);
        }
        plugin.expansionAudit(p.getName(), p.getUniqueId(), "Live-Modus beendet", "");
    }

    private void effect(Player p, boolean on) {
        try {
            p.playSound(p.getLocation(), on ? "block.beacon.activate" : "block.beacon.deactivate", org.bukkit.SoundCategory.MASTER, 0.5f, on ? 1.4f : 1.1f);
            p.spawnParticle(org.bukkit.Particle.END_ROD, p.getLocation().add(0, 1, 0), on ? 18 : 8, 0.4, 0.6, 0.4, 0.02);
        } catch (RuntimeException ignored) { }
    }

    /** Opens the choice: duration and – after a question – whether the whole chat should be hidden too. */
    void open(Player p) {
        if (!allowed(p)) { plugin.menuError(p, plugin.playerText(p, "§cKeine Berechtigung für den Live-Modus.", "§cNo permission for live mode.")); return; }
        if (active(p.getUniqueId())) { disable(p, true); return; }
        if (plugin.isBedrockClient(p)) {
            SimplexAdminSuite.SimpleForm.Builder form = SimplexAdminSuite.SimpleForm.builder()
                    .title(plugin.playerText(p, "Live-Modus", "Live mode"))
                    .content(plugin.playerText(p, "Staff-Meldungen und Tickets werden stummgeschaltet. Wie lange?", "Staff notices and tickets are muted. For how long?"));
            for (int minutes : new int[]{30, 60, 120, 0}) {
                int chosen = minutes;
                form.button(minutes == 0 ? plugin.playerText(p, "Bis zum Verlassen", "Until I disconnect") : minutes + " min", r -> plugin.runAdminTask(() -> askChat(p, chosen)));
            }
            if (plugin.sendBedrockForm(p, form)) return;
        }
        List<AdminUpdateMenu.Button> buttons = new ArrayList<>();
        for (int minutes : new int[]{30, 60, 120, 0}) {
            int chosen = minutes;
            buttons.add(new AdminUpdateMenu.Button(minutes == 0 ? plugin.playerText(p, "Bis zum Verlassen", "Until I disconnect") : minutes + " " + plugin.playerText(p, "Minuten", "minutes"),
                    plugin.playerText(p, "Staff-Meldungen, Tickets und Reports stumm", "Mute staff notices, tickets and reports"),
                    minutes == 0 ? Material.ENDER_EYE : Material.CLOCK, () -> askChat(p, chosen)));
        }
        plugin.adminUpdate.show(p, plugin.playerText(p, "Live-Modus", "Live mode"), buttons, 0);
    }

    /** The optional question: hide the complete public chat as well? */
    private void askChat(Player p, int minutes) {
        if (!p.isOnline() || !allowed(p)) return;
        String title = plugin.playerText(p, "Auch den Chat ausblenden?", "Hide the chat as well?");
        String detail = plugin.playerText(p, "Optional: Der öffentliche Chat wird für dich ausgeblendet, solange der Live-Modus läuft. Deine eigenen Nachrichten siehst du weiterhin.",
                "Optional: the public chat is hidden for you while live mode is on. You still see your own messages.");
        if (plugin.isBedrockClient(p)) {
            SimplexAdminSuite.SimpleForm.Builder form = SimplexAdminSuite.SimpleForm.builder().title(title).content(detail)
                    .button(plugin.playerText(p, "Nur Staff-Meldungen stumm", "Only mute staff notices"), r -> plugin.runAdminTask(() -> enable(p, minutes, false)))
                    .button(plugin.playerText(p, "Auch Chat ausblenden", "Hide chat as well"), r -> plugin.runAdminTask(() -> enable(p, minutes, true)));
            if (plugin.sendBedrockForm(p, form)) return;
        }
        if (NativeTextDialogs.confirm(plugin, p, title, detail, plugin.playerText(p, "Chat ausblenden", "Hide chat"),
                () -> allowed(p), () -> enable(p, minutes, true), () -> enable(p, minutes, false))) return;
        plugin.adminUpdate.show(p, title, List.of(
                new AdminUpdateMenu.Button(plugin.playerText(p, "Nur Staff-Meldungen stumm", "Only mute staff notices"), detail, Material.BELL, () -> enable(p, minutes, false)),
                new AdminUpdateMenu.Button(plugin.playerText(p, "Auch Chat ausblenden", "Hide chat as well"), detail, Material.BARRIER, () -> enable(p, minutes, true))), 0);
    }

    boolean command(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) { sender.sendMessage("Der Live-Modus gilt nur für Spieler im Spiel."); return true; }
        if (!allowed(p)) { p.sendMessage(plugin.prefix() + plugin.playerText(p, "Keine Berechtigung für den Live-Modus.", "No permission for live mode.")); return true; }
        if (args.length == 0) { open(p); return true; }
        String op = args[0].toLowerCase(Locale.ROOT);
        switch (op) {
            case "aus", "off", "stop" -> { if (active(p.getUniqueId())) disable(p, true); else p.sendMessage(plugin.prefix() + plugin.playerText(p, "Live-Modus ist nicht aktiv.", "Live mode is not active.")); }
            case "status" -> {
                State state = state(p.getUniqueId());
                p.sendMessage(plugin.prefix() + (state == null ? plugin.playerText(p, "Live-Modus aus.", "Live mode off.")
                        : plugin.playerText(p, "Live-Modus an", "Live mode on") + " · " + (state.untilDisconnect() ? plugin.playerText(p, "bis Verbindungsende", "until disconnect")
                        : Math.max(1, (state.until - System.currentTimeMillis()) / 60_000) + " min") + (state.hideChat ? " · Chat aus" : "")));
            }
            default -> {
                boolean chat = Arrays.stream(args).anyMatch(a -> a.equalsIgnoreCase("chat"));
                int minutes = op.equals("an") || op.equals("on") || op.equals("bis-ende") || op.equals("session") ? 0 : JoinShield.minutes(op, -1);
                if (minutes < 0) { p.sendMessage(plugin.prefix() + "/live [30m|1h|an] [chat] · /live aus · /live status"); return true; }
                if (chat) enable(p, minutes, true); else askChat(p, minutes);
            }
        }
        return true;
    }

    List<String> complete(String[] args) {
        if (args.length == 1) return SimplexAdminSuite.filterStatic(List.of("30m", "1h", "2h", "an", "aus", "status"), args[0]);
        if (args.length == 2) return SimplexAdminSuite.filterStatic(List.of("chat"), args[1]);
        return List.of();
    }

    Map<String, Object> status(UUID id) {
        State state = state(id);
        return SimplexAdminSuite.appMap("feature", FEATURE, "active", state != null, "untilDisconnect", state != null && state.untilDisconnect(),
                "until", state == null || state.untilDisconnect() ? 0L : state.until, "hideChat", state != null && state.hideChat);
    }

    List<Map<String, Object>> overview() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            State state = state(p.getUniqueId());
            if (state != null) out.add(SimplexAdminSuite.appMap("uuid", p.getUniqueId().toString(), "name", p.getName(), "untilDisconnect", state.untilDisconnect(),
                    "until", state.untilDisconnect() ? 0L : state.until, "hideChat", state.hideChat));
        }
        return out;
    }

    // Public chat is filtered for admins who chose to hide it. Both chat events are covered.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void legacyChat(AsyncPlayerChatEvent e) {
        if (states.isEmpty()) return;
        try { e.getRecipients().removeIf(viewer -> viewer != e.getPlayer() && hidesChat(viewer.getUniqueId())); } catch (UnsupportedOperationException ignored) { }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void paperChat(io.papermc.paper.event.player.AsyncChatEvent e) {
        if (states.isEmpty()) return;
        try { e.viewers().removeIf(viewer -> viewer instanceof Player p && p != e.getPlayer() && hidesChat(p.getUniqueId())); } catch (UnsupportedOperationException ignored) { }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent e) {
        State state = states.get(e.getPlayer().getUniqueId());
        if (state != null && state.untilDisconnect()) { states.remove(e.getPlayer().getUniqueId()); save(); }
    }

    private void expire() {
        long now = System.currentTimeMillis();
        for (var entry : List.copyOf(states.entrySet())) {
            if (entry.getValue().until > now) continue;
            Player p = Bukkit.getPlayer(entry.getKey());
            if (p != null) disable(p, true); else { states.remove(entry.getKey()); save(); }
        }
    }

    private void load() {
        if (!Files.isRegularFile(file)) return;
        Properties props = new Properties();
        try (var in = Files.newBufferedReader(file)) { props.load(in); } catch (IOException error) { plugin.getLogger().warning("Live-Modus: " + error.getMessage()); return; }
        long now = System.currentTimeMillis();
        for (String key : props.stringPropertyNames()) {
            String[] v = props.getProperty(key, "").split(",");
            try {
                long until = Long.parseLong(v[0]);
                // "until disconnect" never survives a restart – the admin left the server.
                if (until != Long.MAX_VALUE && until > now) states.put(UUID.fromString(key), new State(until, v.length > 1 && Boolean.parseBoolean(v[1]), v.length > 2 ? Long.parseLong(v[2]) : now));
            } catch (RuntimeException ignored) { }
        }
    }

    private synchronized void save() {
        Properties props = new Properties();
        states.forEach((id, s) -> props.setProperty(id.toString(), s.until + "," + s.hideChat + "," + s.since));
        try { AtomicState.save(file, props, "Live mode per admin: until,hideChat,since"); } catch (IOException error) { plugin.getLogger().warning("Live-Modus konnte nicht gespeichert werden: " + error.getMessage()); }
    }
}
