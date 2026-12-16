package eu.simplexsmp.adminsuite;

import com.sun.net.httpserver.HttpExchange;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;

import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 10.35.0: Client-Schutz und Vanilla-Pflicht.
 *
 * <p><b>Vanilla-Pflicht</b> – einzelne Java-Spieler dürfen für eine Zeit oder dauerhaft nur noch mit einem
 * unveränderten Client spielen. Geprüft wird bei jedem Beitritt und laufend: Client-Brand, jede neu registrierte
 * Plugin-Kanal-Anmeldung (z. B. Voice Chat taucht später auf), Schild-Proben aller Mod-Signaturen und die beiden
 * Integritätsproben. Ein Widerspruch reicht – wer sich als „vanilla“ ausgibt und dann Mod-Kanäle anmeldet, wird
 * sofort getrennt.</p>
 *
 * <p><b>Automatische Maßnahmen</b> für alle Spieler sind optional ({@code client-guard.auto.*}, Standard nur
 * Hinweis an das Team): keine, Hinweis, Kick, befristete Vanilla-Pflicht oder Bann.</p>
 *
 * Zustand in {@code client-guard.yml}; Bedrock-Spieler sind ausgenommen.
 */
final class ClientGuard implements Listener {
    static final String FEATURE = "client-guard-v1";
    static final String VIEW = "data.client-guard";
    static final String MANAGE = "client-guard.manage";
    static final String PERMISSION = "simplexadminsuite.clientguard";
    static final Set<String> ACTIONS = Set.of("none", "notify", "kick", "vanilla", "ban");
    static final Set<String> UTILITY_PROBES = Set.of("litematica", "itemscroller", "xaeros-minimap", "xaero-worldmap", "tweakeroo", "tweakermore",
            "preciseblockplacing", "quickturn", "macrokeybinds", "bridging-mod");
    private static final String ROOT = "client-guard.";

    record Restriction(UUID id, String name, long since, long until, String reason, String actor) {
        boolean active(long now) { return until <= 0 || until > now; }
        Map<String, Object> json(long now) {
            return SimplexAdminSuite.appMap("uuid", id.toString(), "name", name, "since", since, "until", until, "permanent", until <= 0,
                    "reason", reason, "actor", actor, "remainingMinutes", until <= 0 ? -1 : Math.max(0, (until - now + 59_999) / 60_000));
        }
    }
    record Stored(long at, String name, String verdict, int score, String brand, int channels, List<Map<String, Object>> signals, List<String> mods) { }

    private final SimplexAdminSuite plugin;
    private final File file;
    private final Map<UUID, Restriction> restrictions = new ConcurrentHashMap<>();
    private final Map<UUID, Stored> fingerprints = new ConcurrentHashMap<>();
    private final Deque<Map<String, Object>> events = new ArrayDeque<>();
    private final Map<UUID, Long> joined = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> attempts = new ConcurrentHashMap<>();
    private final Map<UUID, String> acted = new ConcurrentHashMap<>();
    private int vanillaSamples, canaryFailures;

    ClientGuard(SimplexAdminSuite plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "client-guard.yml");
        load();
    }

    void start() { for (Player p : Bukkit.getOnlinePlayers()) joined.putIfAbsent(p.getUniqueId(), System.currentTimeMillis()); }
    void stop() { save(); }

    // ---------------------------------------------------------------- settings

    boolean enabled() { return plugin.getConfig().getBoolean(ROOT + "enabled", true); }
    boolean integrityProbes() { return plugin.getConfig().getBoolean(ROOT + "integrity-probes", true); }
    boolean requireVerification() { return plugin.getConfig().getBoolean(ROOT + "vanilla-only.require-verification", true); }
    List<String> allowedChannels() { return plugin.getConfig().getStringList(ROOT + "vanilla-only.allowed-channels"); }
    boolean probeOnJoin() { return plugin.getConfig().getBoolean(ROOT + "probe-on-join", true); }
    String action(String kind) { String a = plugin.getConfig().getString(ROOT + "auto." + kind + "-action", kind.equals("modded") ? "none" : "notify"); return ACTIONS.contains(a) ? a : "notify"; }
    String duration(String kind) { return plugin.getConfig().getString(ROOT + "auto." + kind + "-duration", "7d"); }
    boolean integrityReliable() { return ClientFingerprint.reliable(vanillaSamples, canaryFailures); }

    // ---------------------------------------------------------------- restrictions

    Restriction restriction(UUID id) {
        Restriction r = restrictions.get(id);
        if (r == null) return null;
        if (!r.active(System.currentTimeMillis())) { restrictions.remove(id, r); event("expired", id, r.name, "Vanilla-Pflicht abgelaufen", ""); save(); return null; }
        return r;
    }

    Map<String, Object> restrict(String actor, UUID id, long durationMillis, String reason) {
        if (id == null) throw new IllegalArgumentException("Spieler nicht gefunden.");
        if (durationMillis < 0 || durationMillis > 3650L * 86_400_000L) throw new IllegalArgumentException("Dauer: 1 Minute bis 10 Jahre oder dauerhaft.");
        long now = System.currentTimeMillis();
        String name = plugin.discordAdminPlayerName(id);
        String why = reason == null || reason.isBlank() ? "Nur Vanilla-Client erlaubt" : clean(reason, 160);
        Restriction r = new Restriction(id, name, now, durationMillis == 0 ? 0 : now + durationMillis, why, clean(actor, 64));
        restrictions.put(id, r);
        event("restricted", id, name, "Vanilla-Pflicht " + (r.until <= 0 ? "dauerhaft" : "bis " + time(r.until)), why + " · von " + r.actor);
        plugin.expansionAudit(actor, id, "Vanilla-Pflicht gesetzt", (r.until <= 0 ? "dauerhaft" : "bis " + new Date(r.until)) + " · " + why);
        if (plugin.appEvents != null) plugin.appEvents.record("client-check", id, "Vanilla-Pflicht gesetzt", name + " · " + why, false);
        save();
        Player online = Bukkit.getPlayer(id);
        if (online != null) {
            online.sendMessage(plugin.prefix() + plugin.playerText(online, "§eFür dich gilt jetzt die Vanilla-Pflicht", "§eYou may now only play with an unmodified client") + (r.until <= 0 ? "" : " §7(" + remaining(online, r) + ")") + "§7: " + why);
            attempts.remove(id);
            Bukkit.getScheduler().runTaskLater(plugin, () -> verify(online), 20L);
        }
        return r.json(now);
    }

    Map<String, Object> lift(String actor, UUID id) {
        Restriction r = restrictions.remove(id);
        if (r == null) throw new IllegalArgumentException("Für diesen Spieler gilt keine Vanilla-Pflicht.");
        event("lifted", id, r.name, "Vanilla-Pflicht aufgehoben", "von " + clean(actor, 64));
        plugin.expansionAudit(actor, id, "Vanilla-Pflicht aufgehoben", r.reason);
        save();
        return SimplexAdminSuite.appMap("ok", true, "uuid", id.toString());
    }

    // ---------------------------------------------------------------- live checks

    @EventHandler(priority = EventPriority.MONITOR)
    public void join(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        joined.put(p.getUniqueId(), System.currentTimeMillis());
        attempts.remove(p.getUniqueId()); acted.remove(p.getUniqueId());
        if (!enabled() || plugin.isBedrockClient(p)) return;
        Restriction r = restriction(p.getUniqueId());
        if (r != null) p.sendMessage(plugin.prefix() + plugin.playerText(p, "§eFür dich gilt die Vanilla-Pflicht", "§eYou are restricted to an unmodified client") + (r.until <= 0 ? "" : " §7(" + remaining(p, r) + ")") + "§7.");
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) evaluate(p, "join"); }, 40L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) evaluate(p, "brand"); }, ClientFingerprint.BRAND_GRACE_MILLIS / 50 + 20);
        if (r != null) Bukkit.getScheduler().runTaskLater(plugin, () -> verify(p), 100L);
        else Bukkit.getScheduler().runTaskLater(plugin, () -> ensureProbe(p, 0), 200L);
    }

    /**
     * 10.35.1: every Java player gets the cheat probes once per connection – also when the old
     * „auto-on-join“ switch is off, the join list is empty or the robot check took longer than the
     * legacy scheduler waited. Retries every 5 s for up to 5 minutes, then logs why it gave up.
     */
    void ensureProbe(Player p, int tries) {
        if (p == null || !p.isOnline() || !enabled() || !probeOnJoin() || plugin.isBedrockClient(p)) return;
        ClientProbeManager probes = probes();
        if (probes == null || probes.probing(p.getUniqueId()) || !probes.connectionResults(p.getUniqueId()).isEmpty()) return;
        if (probes.guardJoin(p)) return;
        if (tries < 60) { Bukkit.getScheduler().runTaskLater(plugin, () -> ensureProbe(p, tries + 1), 100L); return; }
        plugin.getLogger().warning("[Client-Schutz] " + p.getName() + " konnte nicht geprüft werden: " + probes.probeState(p) + ". /sas vanilla diagnose zeigt die Ursache.");
    }

    /** 10.35.1: everything that keeps join probes from running – shown in app, web and /sas vanilla diagnose. */
    List<Map<String, Object>> diagnostics() {
        List<Map<String, Object>> out = new ArrayList<>();
        if (!enabled()) out.add(SimplexAdminSuite.appMap("level", "error", "title", "Client-Schutz ist ausgeschaltet", "detail", "client-guard.enabled = false."));
        if (!probeOnJoin()) out.add(SimplexAdminSuite.appMap("level", "warning", "title", "Beim Beitritt prüfen ist aus", "detail", "client-guard.probe-on-join = false."));
        ClientProbeManager probes = probes();
        if (probes == null) out.add(SimplexAdminSuite.appMap("level", "error", "title", "Schild-Proben nicht geladen", "detail", "Das Modul für Client-Prüfungen ist nicht aktiv."));
        else {
            for (String[] row : probes.joinProblems()) out.add(SimplexAdminSuite.appMap("level", row[0], "title", row[1], "detail", row[2]));
            for (Player p : Bukkit.getOnlinePlayers()) if (!plugin.isBedrockClient(p) && !probes.adapterReady(p.getUniqueId()))
                out.add(SimplexAdminSuite.appMap("level", "warning", "title", "Paketadapter fehlt für " + p.getName(), "detail", "Ohne Adapter kann keine Schild-Probe laufen (anderes Plugin oder Proxy verändert die Verbindung)."));
        }
        if (plugin.getConfig().getBoolean("admin-update.verification.enabled", true))
            out.add(SimplexAdminSuite.appMap("level", "info", "title", "Roboter-Bestätigung aktiv", "detail", "Die Prüfung startet erst, nachdem der Spieler „I am not a robot“ bestätigt hat."));
        return out;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void channel(PlayerRegisterChannelEvent e) {
        Player p = e.getPlayer();
        if (!enabled()) return;
        Bukkit.getScheduler().runTask(plugin, () -> { if (p.isOnline()) evaluate(p, "channel:" + clean(e.getChannel(), 80)); });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent e) { UUID id = e.getPlayer().getUniqueId(); joined.remove(id); attempts.remove(id); acted.remove(id); }

    /** Restricted players always get a full probe (all signatures + integrity) once per connection. */
    void verify(Player p) {
        if (p == null || !p.isOnline() || restriction(p.getUniqueId()) == null || plugin.isBedrockClient(p)) return;
        ClientProbeManager probes = probes();
        if (probes == null) return;
        if (probes.probing(p.getUniqueId())) return;              // probeFinished() comes back here
        if (!probes.connectionResults(p.getUniqueId()).isEmpty() && attempts.getOrDefault(p.getUniqueId(), 0) == 0) { evaluate(p, "probe"); return; }
        if (!probes.guardStart(p)) Bukkit.getScheduler().runTaskLater(plugin, () -> verify(p), 100L);
    }

    /** Called by the probe manager whenever a scan of this player ends. */
    void probeFinished(Player p, Map<String, ClientProbeManager.Result> results, String status) {
        if (p == null || !enabled()) return;
        String brand = ClientProbeDiagnostics.brand(p);
        ClientProbeManager.Result canary = results.get(ClientFingerprint.CANARY);
        if (canary != null && canary != ClientProbeManager.Result.TIMEOUT && canary != ClientProbeManager.Result.SKIPPED && "vanilla".equalsIgnoreCase(brand) && channels(p).isEmpty()) {
            vanillaSamples++; if (canary != ClientProbeManager.Result.NOT_DETECTED) canaryFailures++;
            if (vanillaSamples > 10_000) { vanillaSamples /= 2; canaryFailures /= 2; }
        }
        if (!p.isOnline()) return;
        ClientFingerprint.Report report = evaluate(p, "probe");
        Restriction r = restriction(p.getUniqueId());
        if (r == null || report == null || !report.vanillaCompatible()) return;
        if (report.verified()) { attempts.remove(p.getUniqueId()); return; }
        int tried = attempts.merge(p.getUniqueId(), 1, Integer::sum);
        if (tried < 2) Bukkit.getScheduler().runTaskLater(plugin, () -> verify(p), 300L);
        else if (requireVerification()) enforce(p, r, report, "Client konnte nicht überprüft werden (Schild-Probe zweimal unbeantwortet).");
    }

    ClientFingerprint.Report report(Player p) {
        ClientProbeManager probes = probes();
        Map<String, String> results = new LinkedHashMap<>();
        Set<String> cheat = new HashSet<>();
        if (probes != null) {
            probes.connectionResults(p.getUniqueId()).forEach((k, v) -> results.put(k, v.name()));
            for (ClientProbeManager.Definition d : probes.definitions()) if (!probes.diagnosticOnly(d.id()) && !UTILITY_PROBES.contains(d.id())) cheat.add(d.id());
        }
        long since = joined.getOrDefault(p.getUniqueId(), System.currentTimeMillis());
        var input = new ClientFingerprint.Input(ClientProbeDiagnostics.brand(p), channels(p), results, cheat, System.currentTimeMillis() - since, plugin.isBedrockClient(p), integrityReliable());
        return ClientFingerprint.analyze(input, allowedChannels());
    }

    ClientFingerprint.Report evaluate(Player p, String trigger) {
        if (!enabled() || p == null || !p.isOnline()) return null;
        ClientFingerprint.Report report = report(p);
        remember(p, report);
        if (report.verdict() == ClientFingerprint.Verdict.NOT_APPLICABLE) return report;
        Restriction r = restriction(p.getUniqueId());
        if (r != null) {
            if (!report.vanillaCompatible() && report.verdict() != ClientFingerprint.Verdict.UNVERIFIED) enforce(p, r, report, null);
            return report;
        }
        automatic(p, report, trigger);
        return report;
    }

    private void enforce(Player p, Restriction r, ClientFingerprint.Report report, String why) {
        if (plugin.emergency(p.getUniqueId())) return;
        String found = why != null ? why : summary(report);
        event("violation", p.getUniqueId(), p.getName(), "Vanilla-Pflicht verletzt · " + ClientFingerprint.verdictTitle(report.verdict()), found);
        plugin.expansionAudit("Client-Schutz", p.getUniqueId(), "Vanilla-Pflicht verletzt", found);
        if (plugin.appEvents != null) plugin.appEvents.record("client-check", p.getUniqueId(), "Vanilla-Pflicht verletzt", p.getName() + " · " + found, true);
        alertStaff(p, "§cVanilla-Pflicht verletzt §8• §f" + p.getName() + " §8• §7" + found);
        String until = r.until <= 0 ? plugin.playerText(p, "dauerhaft", "permanently") : plugin.playerText(p, "noch ", "for ") + remaining(p, r);
        plugin.suiteKick(p, plugin.playerText(p,
                "§cFür dich gilt die Vanilla-Pflicht (" + until + ").\n§7Bitte tritt mit einem unveränderten Minecraft-Client bei – ohne Fabric, Forge, Mods oder Client-Launcher-Mods.\n\n§7Erkannt: §f" + found + "\n§7Grund: §f" + r.reason,
                "§cYou may only join with an unmodified client (" + until + ").\n§7Please join with plain vanilla Minecraft – no Fabric, Forge or mods.\n\n§7Detected: §f" + found + "\n§7Reason: §f" + r.reason));
    }

    private void automatic(Player p, ClientFingerprint.Report report, String trigger) {
        String kind = switch (report.verdict()) { case CHEAT -> "cheat"; case TAMPERED -> "tampered"; case MODDED -> "modded"; default -> null; };
        if (kind == null || plugin.emergency(p.getUniqueId())) return;
        String key = kind + "|" + report.signals().size();
        if (key.equals(acted.get(p.getUniqueId()))) return;
        acted.put(p.getUniqueId(), key);
        String action = action(kind);
        if (action.equals("none")) return;
        String found = summary(report);
        event("detected", p.getUniqueId(), p.getName(), ClientFingerprint.verdictTitle(report.verdict()) + " · " + action, found);
        alertStaff(p, (kind.equals("modded") ? "§e" : "§c") + ClientFingerprint.verdictTitle(report.verdict()) + " §8• §f" + p.getName() + " §8• §7" + found);
        if (!kind.equals("modded") && plugin.appEvents != null) plugin.appEvents.record("client-check", p.getUniqueId(), ClientFingerprint.verdictTitle(report.verdict()), p.getName() + " · " + found, kind.equals("cheat"));
        if (action.equals("notify")) return;
        plugin.expansionAudit("Client-Schutz", p.getUniqueId(), "Automatische Maßnahme " + action, found);
        long millis = 0;
        SimplexAdminSuite.DurationValue d = SimplexAdminSuite.DurationValue.parse(duration(kind));
        if (d != null) millis = d.toMillis();
        switch (action) {
            case "kick" -> plugin.suiteKick(p, plugin.playerText(p, "§cDein Client ist auf diesem Server nicht erlaubt.\n§7Erkannt: §f", "§cYour client is not allowed on this server.\n§7Detected: §f") + found);
            case "vanilla" -> { restrict("Client-Schutz", p.getUniqueId(), millis, "Automatisch: " + ClientFingerprint.verdictTitle(report.verdict())); }
            case "ban" -> {
                Date expires = millis <= 0 ? null : new Date(System.currentTimeMillis() + millis);
                try { p.ban("Client-Schutz: " + found, expires, "Simplex Client-Schutz", true); }
                catch (RuntimeException | LinkageError unsupported) { plugin.suiteKick(p, "Client-Schutz: " + found); }
            }
            default -> { }
        }
    }

    private void alertStaff(Player target, String message) {
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.getUniqueId().equals(target.getUniqueId())) continue;
            if ((plugin.has(staff, PERMISSION) || plugin.has(staff, "simplexadminsuite.clientcheck.alerts")) && plugin.adminSessionUsable(staff)) staff.sendMessage(plugin.prefix() + message);
        }
        plugin.getLogger().info("[Client-Schutz] " + MenuStyle.plain(message));
    }

    private ClientProbeManager probes() { return plugin.qualityOfLife == null ? null : plugin.qualityOfLife.probes; }
    private static Set<String> channels(Player p) { try { return new TreeSet<>(p.getListeningPluginChannels()); } catch (RuntimeException e) { return Set.of(); } }

    private void remember(Player p, ClientFingerprint.Report report) {
        List<Map<String, Object>> signals = new ArrayList<>();
        for (var s : report.signals()) signals.add(SimplexAdminSuite.appMap("id", s.id(), "kind", s.kind().name(), "weight", s.weight(), "title", s.title(), "detail", s.detail()));
        fingerprints.put(p.getUniqueId(), new Stored(System.currentTimeMillis(), p.getName(), report.verdict().name(), report.score(), clean(ClientProbeDiagnostics.brand(p), 64), channels(p).size(), signals, report.mods()));
        if (fingerprints.size() > 2000) {
            UUID oldest = fingerprints.entrySet().stream().min(Comparator.comparingLong(e -> e.getValue().at())).map(Map.Entry::getKey).orElse(null);
            if (oldest != null) fingerprints.remove(oldest);
        }
    }

    static String summary(ClientFingerprint.Report report) {
        List<String> titles = new ArrayList<>();
        for (var s : report.signals()) if (s.kind() != ClientFingerprint.Kind.INFO) titles.add(s.title());
        if (titles.isEmpty()) return ClientFingerprint.verdictTitle(report.verdict());
        return String.join(", ", titles.size() > 4 ? titles.subList(0, 4) : titles) + (titles.size() > 4 ? " +" + (titles.size() - 4) : "");
    }

    // ---------------------------------------------------------------- status / API

    Map<String, Object> playerJson(UUID id) {
        long now = System.currentTimeMillis();
        Player online = Bukkit.getPlayer(id);
        Map<String, Object> fp = null;
        if (online != null && !plugin.isBedrockClient(online)) {
            ClientFingerprint.Report r = report(online); remember(online, r);
        }
        Stored s = fingerprints.get(id);
        if (s != null) fp = SimplexAdminSuite.appMap("at", s.at, "verdict", s.verdict, "title", ClientFingerprint.verdictTitle(ClientFingerprint.Verdict.valueOf(s.verdict)),
                "score", s.score, "brand", s.brand, "channels", s.channels, "signals", s.signals, "mods", s.mods);
        Restriction r = restriction(id);
        List<String> channelList = online == null ? List.of() : new ArrayList<>(channels(online));
        return SimplexAdminSuite.appMap("uuid", id.toString(), "name", plugin.discordAdminPlayerName(id), "online", online != null,
                "bedrock", online != null && plugin.isBedrockClient(online), "restriction", r == null ? null : r.json(now), "fingerprint", fp,
                "channelList", channelList.size() > 64 ? channelList.subList(0, 64) : channelList,
                "probing", online != null && probes() != null && probes().probing(id));
    }

    Map<String, Object> status() {
        long now = System.currentTimeMillis();
        List<Map<String, Object>> active = new ArrayList<>();
        for (UUID id : new ArrayList<>(restrictions.keySet())) { Restriction r = restriction(id); if (r != null) { Map<String, Object> row = new LinkedHashMap<>(r.json(now)); row.put("online", Bukkit.getPlayer(id) != null); active.add(row); } }
        active.sort(Comparator.comparing(m -> String.valueOf(m.get("name")), String.CASE_INSENSITIVE_ORDER));
        List<Map<String, Object>> online = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (plugin.isBedrockClient(p)) continue;
            Stored s = fingerprints.get(p.getUniqueId());
            online.add(SimplexAdminSuite.appMap("uuid", p.getUniqueId().toString(), "name", p.getName(), "verdict", s == null ? "UNVERIFIED" : s.verdict,
                    "title", s == null ? "Nicht geprüft" : ClientFingerprint.verdictTitle(ClientFingerprint.Verdict.valueOf(s.verdict)), "score", s == null ? 0 : s.score,
                    "brand", s == null ? clean(ClientProbeDiagnostics.brand(p), 64) : s.brand, "mods", s == null ? List.of() : s.mods, "restricted", restriction(p.getUniqueId()) != null,
                    "probe", probes() == null ? "Proben nicht geladen" : probes().probeState(p)));
        }
        online.sort(Comparator.comparingInt((Map<String, Object> m) -> -((Number) m.get("score")).intValue()).thenComparing(m -> String.valueOf(m.get("name")), String.CASE_INSENSITIVE_ORDER));
        List<Map<String, Object>> recent; synchronized (events) { recent = new ArrayList<>(events); }
        return SimplexAdminSuite.appMap("feature", FEATURE,
                "diagnostics", diagnostics(),
                "settings", SimplexAdminSuite.appMap("enabled", enabled(), "probeOnJoin", probeOnJoin(), "integrityProbes", integrityProbes(), "requireVerification", requireVerification(),
                        "allowedChannels", allowedChannels(), "cheatAction", action("cheat"), "cheatDuration", duration("cheat"), "tamperedAction", action("tampered"),
                        "tamperedDuration", duration("tampered"), "moddedAction", action("modded"), "moddedDuration", duration("modded")),
                "integrity", SimplexAdminSuite.appMap("reliable", integrityReliable(), "samples", vanillaSamples, "failures", canaryFailures),
                "restrictions", active, "online", online, "events", recent);
    }

    Map<String, Object> settings(String actor, Map<String, Object> body) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (body.get("enabled") instanceof Boolean b) values.put("enabled", b);
        if (body.get("integrityProbes") instanceof Boolean b) values.put("integrity-probes", b);
        if (body.get("probeOnJoin") instanceof Boolean b) values.put("probe-on-join", b);
        if (body.get("requireVerification") instanceof Boolean b) values.put("vanilla-only.require-verification", b);
        if (body.get("allowedChannels") instanceof List<?> list) {
            List<String> clean = new ArrayList<>();
            for (Object o : list) { String c = String.valueOf(o).strip().toLowerCase(Locale.ROOT); if (c.matches("[a-z0-9_.-]{1,64}:([a-z0-9_./-]{1,128}|\\*)")) clean.add(c); else throw new IllegalArgumentException("Ungültiger Kanal: " + c + " (Format namespace:pfad oder namespace:*)"); }
            if (clean.size() > 64) throw new IllegalArgumentException("Höchstens 64 erlaubte Kanäle.");
            values.put("vanilla-only.allowed-channels", clean);
        }
        for (String kind : List.of("cheat", "tampered", "modded")) {
            Object a = body.get(kind + "Action");
            if (a != null) { String v = String.valueOf(a); if (!ACTIONS.contains(v)) throw new IllegalArgumentException("Aktion: none, notify, kick, vanilla, ban."); values.put("auto." + kind + "-action", v); }
            Object d = body.get(kind + "Duration");
            if (d != null) { String v = String.valueOf(d).strip(); if (!v.equals("0") && SimplexAdminSuite.DurationValue.parse(v) == null) throw new IllegalArgumentException("Dauer z. B. 30m, 12h, 7d oder 0 für dauerhaft."); values.put("auto." + kind + "-duration", v); }
        }
        if (values.isEmpty()) throw new IllegalArgumentException("Keine gültige Einstellung übergeben.");
        values.forEach((k, v) -> plugin.getConfig().set(ROOT + k, v));
        plugin.saveConfig();
        plugin.expansionAudit(actor, null, "Client-Schutz-Einstellungen", values.toString());
        return status();
    }

    boolean route(AppApiManager api, HttpExchange x, AppApiSecurity.Key key, String path, String method, long rev) throws Exception {
        if (!path.equals("/v1/client-guard") && !path.equals("/v1/client-guard/player")) return false;
        api.requirePermission(key, VIEW);
        if (method.equals("GET")) {
            Map<String, String> query = AppApiManager.query(x.getRequestURI());
            Map<String, Object> data;
            if (path.endsWith("/player")) {
                UUID id = plugin.discordAdminResolvePlayer(query.getOrDefault("player", ""));
                if (id == null) throw new AppApiManager.ApiError(404, "Spieler nicht gefunden");
                data = new LinkedHashMap<>(api.onMain(rev, () -> playerJson(id)));
            } else data = new LinkedHashMap<>(api.onMain(rev, this::status));
            data.put("manage", api.allows(key, MANAGE) && AppApiSecurity.permitted(key, "manage"));
            AppApiManager.send(x, 200, data);
            return true;
        }
        if (!method.equals("POST") || path.endsWith("/player")) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
        if (!api.allows(key, MANAGE) || !AppApiSecurity.permitted(key, "manage")) throw new AppApiManager.ApiError(403, "Client-Schutz verwalten benötigt " + MANAGE);
        Map<String, Object> body = AppApiManager.body(x, 8192);
        String actor = api.actorName(key);
        String op = String.valueOf(body.getOrDefault("operation", ""));
        Map<String, Object> result = api.onMain(rev, () -> switch (op) {
            case "restrict" -> {
                UUID id = plugin.discordAdminResolvePlayer(String.valueOf(body.getOrDefault("player", "")));
                long minutes = body.get("minutes") instanceof Number n ? n.longValue() : 0L;
                if (minutes < 0) throw new IllegalArgumentException("Minuten ≥ 0 (0 = dauerhaft).");
                yield restrict(actor, id, minutes * 60_000L, String.valueOf(body.getOrDefault("reason", "")));
            }
            case "lift" -> {
                UUID id = plugin.discordAdminResolvePlayer(String.valueOf(body.getOrDefault("player", "")));
                if (id == null) throw new IllegalArgumentException("Spieler nicht gefunden.");
                yield lift(actor, id);
            }
            case "probe" -> {
                UUID id = plugin.discordAdminResolvePlayer(String.valueOf(body.getOrDefault("player", "")));
                Player p = id == null ? null : Bukkit.getPlayer(id);
                if (p == null) throw new IllegalArgumentException("Spieler ist nicht online.");
                if (plugin.isBedrockClient(p)) throw new IllegalArgumentException("Bedrock-Spieler werden nicht geprüft.");
                if (probes() == null || !probes().guardStart(p)) throw new IllegalArgumentException("Prüfung läuft bereits oder der Paketadapter ist noch nicht bereit.");
                yield playerJson(id);
            }
            case "settings" -> settings(actor, body);
            case "repair" -> repair(actor);
            default -> throw new IllegalArgumentException("Unbekannte Aktion");
        });
        AppApiManager.send(x, 200, result);
        return true;
    }

    /** 10.35.1: switch join probing fully on and probe everybody online who has no result yet. */
    Map<String, Object> repair(String actor) {
        plugin.getConfig().set(ROOT + "enabled", true);
        plugin.getConfig().set(ROOT + "probe-on-join", true);
        plugin.saveConfig();
        ClientProbeManager probes = probes();
        if (probes != null) probes.repairJoin();
        plugin.expansionAudit(actor, null, "Client-Schutz repariert", "Prüfung beim Beitritt eingeschaltet");
        for (Player p : Bukkit.getOnlinePlayers()) ensureProbe(p, 0);
        return status();
    }

    // ---------------------------------------------------------------- command

    boolean command(CommandSender sender, String[] args) {
        if (!plugin.has(sender, PERMISSION)) { sender.sendMessage(plugin.prefix() + "Keine Berechtigung (" + PERMISSION + ")."); return true; }
        String op = args.length == 0 ? "liste" : args[0].toLowerCase(Locale.ROOT);
        try {
            switch (op) {
                case "liste", "list" -> {
                    long now = System.currentTimeMillis();
                    List<Restriction> rows = restrictions.values().stream().filter(r -> r.active(now)).sorted(Comparator.comparing(Restriction::name, String.CASE_INSENSITIVE_ORDER)).toList();
                    sender.sendMessage(plugin.prefix() + "§fVanilla-Pflicht §7· " + rows.size() + " Spieler");
                    for (Restriction r : rows) sender.sendMessage("§8- §f" + r.name + " §7" + (r.until <= 0 ? "dauerhaft" : "bis " + time(r.until)) + " · " + r.reason);
                    sender.sendMessage("§8/sas vanilla <Spieler> [Dauer|dauerhaft] [Grund] · aufheben <Spieler> · prüfen <Spieler> · status <Spieler> · diagnose · reparieren");
                }
                case "aufheben", "lift", "entfernen", "remove" -> {
                    if (args.length < 2) { sender.sendMessage(plugin.prefix() + "/sas vanilla aufheben <Spieler>"); return true; }
                    lift(sender.getName(), resolve(args[1])); sender.sendMessage(plugin.prefix() + "§aVanilla-Pflicht für " + args[1] + " aufgehoben.");
                }
                case "prüfen", "pruefen", "check", "scan" -> {
                    if (args.length < 2) { sender.sendMessage(plugin.prefix() + "/sas vanilla prüfen <Spieler>"); return true; }
                    Player p = Bukkit.getPlayer(resolve(args[1]));
                    if (p == null) { sender.sendMessage(plugin.prefix() + "Spieler ist nicht online."); return true; }
                    sender.sendMessage(plugin.prefix() + (probes() != null && probes().guardStart(p) ? "§aVollständige Client-Prüfung gestartet." : "§ePrüfung läuft bereits oder Paketadapter nicht bereit."));
                    describe(sender, p.getUniqueId());
                }
                case "diagnose", "diagnostik", "debug" -> {
                    List<Map<String, Object>> rows = diagnostics();
                    sender.sendMessage(plugin.prefix() + "§fClient-Schutz-Diagnose §7· " + (rows.stream().anyMatch(r -> !"info".equals(r.get("level"))) ? "§eProbleme gefunden" : "§aalles bereit"));
                    for (Map<String, Object> r : rows) sender.sendMessage(("error".equals(r.get("level")) ? "§c✖ " : "warning".equals(r.get("level")) ? "§e! " : "§7i ") + "§f" + r.get("title") + " §7– " + r.get("detail"));
                    ClientProbeManager probes = probes();
                    for (Player p : Bukkit.getOnlinePlayers()) if (!plugin.isBedrockClient(p)) sender.sendMessage("§8- §f" + p.getName() + " §7" + (probes == null ? "–" : probes.probeState(p)));
                    sender.sendMessage("§8/sas vanilla reparieren schaltet die Prüfung beim Beitritt vollständig ein.");
                }
                case "reparieren", "repair", "fix" -> { repair(sender.getName()); sender.sendMessage(plugin.prefix() + "§aPrüfung beim Beitritt eingeschaltet. Online-Spieler ohne Ergebnis werden jetzt geprüft."); }
                case "status", "info" -> {
                    if (args.length < 2) { sender.sendMessage(plugin.prefix() + "/sas vanilla status <Spieler>"); return true; }
                    describe(sender, resolve(args[1]));
                }
                default -> {
                    UUID id = resolve(args[0]);
                    long millis = 0; int reasonStart = 1;
                    if (args.length > 1) {
                        String d = args[1].toLowerCase(Locale.ROOT);
                        if (Set.of("dauerhaft", "permanent", "perma", "immer").contains(d)) reasonStart = 2;
                        else { SimplexAdminSuite.DurationValue v = SimplexAdminSuite.DurationValue.parse(d); if (v != null) { millis = v.toMillis(); reasonStart = 2; } }
                    }
                    String reason = args.length > reasonStart ? String.join(" ", Arrays.copyOfRange(args, reasonStart, args.length)) : "";
                    restrict(sender.getName(), id, millis, reason);
                    sender.sendMessage(plugin.prefix() + "§aVanilla-Pflicht für " + plugin.discordAdminPlayerName(id) + " " + (millis <= 0 ? "dauerhaft" : "bis " + time(System.currentTimeMillis() + millis)) + " gesetzt.");
                }
            }
        } catch (IllegalArgumentException error) { sender.sendMessage(plugin.prefix() + "§c" + error.getMessage()); }
        return true;
    }

    private void describe(CommandSender sender, UUID id) {
        Map<String, Object> data = playerJson(id);
        sender.sendMessage("§f" + data.get("name") + " §7· " + (Boolean.TRUE.equals(data.get("online")) ? "§aonline" : "§7offline"));
        if (data.get("restriction") instanceof Map<?, ?> r) sender.sendMessage("§eVanilla-Pflicht §7" + (Boolean.TRUE.equals(r.get("permanent")) ? "dauerhaft" : "bis " + time(((Number) r.get("until")).longValue())) + " · " + r.get("reason"));
        if (data.get("fingerprint") instanceof Map<?, ?> f) {
            sender.sendMessage("§7Ergebnis: §f" + f.get("title") + " §7(Wert " + f.get("score") + ") · Brand §f" + f.get("brand") + " §7· Kanäle §f" + f.get("channels"));
            if (f.get("signals") instanceof List<?> list) for (Object o : list) if (o instanceof Map<?, ?> s) sender.sendMessage("§8- §f" + s.get("title") + " §7" + s.get("detail"));
        } else sender.sendMessage("§7Noch kein Fingerabdruck.");
    }

    List<String> complete(String[] args) {
        if (args.length == 1) {
            List<String> names = new ArrayList<>(List.of("liste", "aufheben", "prüfen", "status", "diagnose", "reparieren"));
            for (Player p : Bukkit.getOnlinePlayers()) names.add(p.getName());
            return SimplexAdminSuite.filterStatic(names, args[0]);
        }
        String op = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2 && Set.of("aufheben", "lift").contains(op)) return SimplexAdminSuite.filterStatic(restrictions.values().stream().map(Restriction::name).toList(), args[1]);
        if (args.length == 2 && Set.of("prüfen", "status").contains(op)) return SimplexAdminSuite.filterStatic(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
        if (args.length == 2) return SimplexAdminSuite.filterStatic(List.of("1h", "1d", "7d", "30d", "dauerhaft"), args[1]);
        return List.of();
    }

    private UUID resolve(String query) {
        UUID id = plugin.discordAdminResolvePlayer(query);
        if (id == null) throw new IllegalArgumentException("Spieler nicht gefunden: " + query);
        return id;
    }

    // ---------------------------------------------------------------- persistence

    private void event(String type, UUID id, String name, String title, String detail) {
        synchronized (events) {
            events.addFirst(SimplexAdminSuite.appMap("at", System.currentTimeMillis(), "type", type, "uuid", id == null ? "" : id.toString(), "name", name == null ? "" : name, "title", title, "detail", detail));
            while (events.size() > 200) events.removeLast();
        }
    }

    private void load() {
        if (!file.isFile()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = y.getConfigurationSection("restrictions");
        if (section != null) for (String key : section.getKeys(false)) {
            try {
                UUID id = UUID.fromString(key); String p = "restrictions." + key + ".";
                restrictions.put(id, new Restriction(id, y.getString(p + "name", key), y.getLong(p + "since"), y.getLong(p + "until"), y.getString(p + "reason", ""), y.getString(p + "actor", "?")));
            } catch (IllegalArgumentException ignored) { }
        }
        for (Map<?, ?> row : y.getMapList("events")) {
            Map<String, Object> copy = new LinkedHashMap<>(); row.forEach((k, v) -> copy.put(String.valueOf(k), v)); events.addLast(copy);
            if (events.size() >= 200) break;
        }
        vanillaSamples = y.getInt("integrity.samples", 0); canaryFailures = y.getInt("integrity.failures", 0);
    }

    synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("Simplex Admin Suite – Client-Schutz: Vanilla-Pflicht, letzte Ereignisse, Zuverlässigkeit der Integritätsproben."));
        y.set("schema", 1);
        for (Restriction r : restrictions.values()) {
            String p = "restrictions." + r.id + ".";
            y.set(p + "name", r.name); y.set(p + "since", r.since); y.set(p + "until", r.until); y.set(p + "reason", r.reason); y.set(p + "actor", r.actor);
        }
        synchronized (events) { y.set("events", new ArrayList<>(events)); }
        y.set("integrity.samples", vanillaSamples); y.set("integrity.failures", canaryFailures);
        try {
            Path target = file.toPath();
            Path temp = target.resolveSibling(target.getFileName() + ".tmp");
            y.save(temp.toFile());
            try { Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING); }
            AppApiSecurity.protect(target);
        } catch (IOException error) { plugin.getLogger().warning("Client-Schutz konnte nicht gespeichert werden: " + error.getMessage()); }
    }

    private static String clean(String value, int max) {
        String v = value == null ? "" : value.replaceAll("[\\p{Cntrl}\\p{Cf}§]", "").strip();
        return v.length() > max ? v.substring(0, max) : v;
    }
    private static String time(long at) { return new SimpleDateFormat("dd.MM.yyyy HH:mm").format(new Date(at)); }
    private String remaining(Player p, Restriction r) {
        long minutes = Math.max(1, (r.until - System.currentTimeMillis() + 59_999) / 60_000);
        if (minutes >= 2880) return (minutes / 1440) + plugin.playerText(p, " Tage", " days");
        if (minutes >= 120) return (minutes / 60) + plugin.playerText(p, " Std.", " h");
        return minutes + " Min.";
    }
}
