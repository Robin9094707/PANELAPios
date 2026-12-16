package eu.simplexsmp.adminsuite;

import com.sun.net.httpserver.HttpExchange;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 10.28.0: Beitrittsschutz.
 *
 * <ul>
 *   <li><b>IP-Limit</b> – standardmäßig höchstens 10 (bis 10.34: 5) gleichzeitig verbundene Konten pro IP. Ausgeschlossene IPs
 *   (Alt-IP-Ausschlüsse, z. B. Hoster- oder Familien-Anschlüsse) und interne Adressen zählen nie.</li>
 *   <li><b>Notfall-Scan</b> – wird das Limit erreicht, prüft die Suite die Konten dieser IP (neu, gerade beigetreten,
 *   ähnliche Namen). Sieht es nach Bots aus, werden neue Konten dieser IP für eine Weile abgewiesen.</li>
 *   <li><b>Notfallbann</b> – {@code /sas notfallbann} stoppt eine Bot-Welle: alle frisch beigetretenen neuen Konten
 *   werden vorübergehend (Standard 30 Minuten) gesperrt, neue Konten abgewiesen. Vorzeitig beendbar.</li>
 * </ul>
 * Alle Zustände liegen in {@code join-shield.yml}; ein Neustart behält laufende Sperren.
 */
final class JoinShield implements Listener {
    static final String FEATURE = "join-shield-v1";
    static final String VIEW = "data.join-shield";
    static final String MANAGE = "join-shield.manage";
    private static final String ROOT = "join-shield.";
    /** 10.35.0: ten accounts per connection (families, LAN parties); excluded/internal IPs never count. */
    static final int DEFAULT_MAX_PER_IP = 10;

    private final SimplexAdminSuite plugin;
    private final File file;
    /** Online accounts per canonical IP – maintained on the server thread, read during async pre-login. */
    private final Map<String, Set<UUID>> online = new ConcurrentHashMap<>();
    private final Map<UUID, String> ipOf = new ConcurrentHashMap<>();
    private final Map<UUID, Long> joinedAt = new ConcurrentHashMap<>();
    /** IP → time until which unknown (new) accounts of this IP are rejected. */
    private final Map<String, Long> ipLocks = new ConcurrentHashMap<>();
    private final Deque<Map<String, Object>> scans = new ArrayDeque<>();
    private final Map<String, Long> scanCooldown = new ConcurrentHashMap<>();
    private volatile Emergency emergency;
    private BukkitTask task;

    record Emergency(long started, long until, String actor, String reason, boolean lockNewAccounts, Set<UUID> accounts, Set<String> ips, Map<UUID, String> names) {
        boolean active(long now) { return until > now; }
    }

    JoinShield(SimplexAdminSuite plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "join-shield.yml");
        migrateLimit();
        load();
    }

    /** One-time: the untouched old default 5 becomes 10. Any other value was chosen by an admin and stays. */
    private void migrateLimit() {
        var config = plugin.getConfig();
        if (config.getBoolean(ROOT + "ip-limit.default-10-migrated", false)) return;
        if (!config.isSet(ROOT + "ip-limit.max-online-per-ip") || config.getInt(ROOT + "ip-limit.max-online-per-ip") == 5)
            config.set(ROOT + "ip-limit.max-online-per-ip", DEFAULT_MAX_PER_IP);
        config.set(ROOT + "ip-limit.default-10-migrated", true);
        plugin.saveConfig();
    }
    static int migratedLimit(Integer stored, boolean migrated) { return migrated ? (stored == null ? DEFAULT_MAX_PER_IP : stored) : stored == null || stored == 5 ? DEFAULT_MAX_PER_IP : stored; }

    void start() {
        for (Player p : Bukkit.getOnlinePlayers()) track(p);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::expire, 200L, 200L);
    }

    void stop() { if (task != null) task.cancel(); save(); }

    // ---------------------------------------------------------------- settings

    boolean limitEnabled() { return plugin.getConfig().getBoolean(ROOT + "ip-limit.enabled", true); }
    int maxPerIp() { return Math.max(1, Math.min(100, plugin.getConfig().getInt(ROOT + "ip-limit.max-online-per-ip", DEFAULT_MAX_PER_IP))); }
    boolean scanEnabled() { return plugin.getConfig().getBoolean(ROOT + "emergency-scan.enabled", true); }
    int scanLockMinutes() { return Math.max(1, Math.min(1440, plugin.getConfig().getInt(ROOT + "emergency-scan.lock-new-accounts-minutes", 30))); }
    int newAccountHours() { return Math.max(1, Math.min(720, plugin.getConfig().getInt(ROOT + "new-account-hours", 24))); }
    int defaultBanMinutes() { return Math.max(1, Math.min(1440, plugin.getConfig().getInt(ROOT + "emergency-ban.default-minutes", 30))); }
    int defaultWindowMinutes() { return Math.max(1, Math.min(240, plugin.getConfig().getInt(ROOT + "emergency-ban.join-window-minutes", 15))); }

    /** Excluded or internal IPs never count – same list as the alt detection (app: Alt-Erkennung → IP-Ausschlüsse). */
    boolean ignoredIp(String ip) {
        if (ip == null || ip.isBlank()) return true;
        if (AltIpExclusions.internal(ip)) return true;
        return plugin.altIpExcluded(ip);
    }

    // ---------------------------------------------------------------- tracking

    private void track(Player p) {
        String ip = address(p);
        joinedAt.put(p.getUniqueId(), System.currentTimeMillis());
        if (ip.isEmpty()) return;
        ipOf.put(p.getUniqueId(), ip);
        online.computeIfAbsent(ip, k -> ConcurrentHashMap.newKeySet()).add(p.getUniqueId());
    }

    private void untrack(UUID id) {
        joinedAt.remove(id);
        String ip = ipOf.remove(id);
        if (ip == null) return;
        Set<UUID> set = online.get(ip);
        if (set != null) { set.remove(id); if (set.isEmpty()) online.remove(ip, set); }
    }

    private static String address(Player p) {
        var a = p.getAddress();
        return a == null || a.getAddress() == null ? "" : AltIpExclusions.canonical(a.getAddress().getHostAddress());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void join(PlayerJoinEvent e) { track(e.getPlayer()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent e) { untrack(e.getPlayer().getUniqueId()); }

    // ---------------------------------------------------------------- login gate (async thread)

    @EventHandler(priority = EventPriority.HIGH)
    public void preLogin(AsyncPlayerPreLoginEvent e) {
        if (e.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        UUID id = e.getUniqueId();
        if (plugin.emergency(id) || bypass(id)) return;
        String ip = e.getAddress() == null ? "" : AltIpExclusions.canonical(e.getAddress().getHostAddress());
        long now = System.currentTimeMillis();
        boolean known = plugin.knownPlayer(id, newAccountHours());
        boolean german = true;
        Emergency current = emergency;
        if (current != null && current.active(now)) {
            if (current.accounts.contains(id)) { deny(e, german, "emergency", current.until); return; }
            if (!known && current.lockNewAccounts) { deny(e, german, "emergency-new", current.until); return; }
            if (!known && !ignoredIp(ip) && current.ips.contains(ip)) { deny(e, german, "emergency-ip", current.until); return; }
        }
        if (ignoredIp(ip)) return;
        Long locked = ipLocks.get(ip);
        if (locked != null && locked > now && !known) { deny(e, german, "ip-lock", locked); return; }
        if (!limitEnabled()) return;
        Set<UUID> same = online.getOrDefault(ip, Set.of());
        int count = (int) same.stream().filter(other -> !other.equals(id)).count();
        if (count >= maxPerIp()) {
            deny(e, german, "limit", 0L);
            if (scanEnabled()) Bukkit.getScheduler().runTask(plugin, () -> scan(ip, e.getName(), id, known));
        }
    }

    private boolean bypass(UUID id) {
        return plugin.getConfig().getStringList(ROOT + "bypass-uuids").stream().anyMatch(v -> v.equalsIgnoreCase(id.toString()));
    }

    private void deny(AsyncPlayerPreLoginEvent e, boolean german, String why, long until) {
        String minutes = until <= 0 ? "" : String.valueOf(Math.max(1, (until - System.currentTimeMillis() + 59_999) / 60_000));
        String de, en;
        switch (why) {
            case "limit" -> {
                de = "Von deiner Verbindung sind bereits " + maxPerIp() + " Konten online.\nBitte trenne ein anderes Konto und versuche es erneut.";
                en = "Your connection already has " + maxPerIp() + " accounts online.\nPlease disconnect another account and try again.";
            }
            case "ip-lock" -> {
                de = "Neue Konten von dieser Verbindung sind vorübergehend gesperrt (noch " + minutes + " Min.).";
                en = "New accounts from this connection are temporarily blocked (" + minutes + " more min).";
            }
            default -> {
                de = "Der Server ist gerade im Schutzmodus. Bitte versuche es in " + minutes + " Minuten erneut.";
                en = "The server is in protection mode. Please try again in " + minutes + " minutes.";
            }
        }
        e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, de + "\n\n§7" + en);
        record("denied", e.getName(), e.getUniqueId(), why);
    }

    // ---------------------------------------------------------------- emergency scan (server thread)

    /** Looks at every account of the IP and decides whether this looks like a bot wave. */
    Map<String, Object> scan(String ip, String triggerName, UUID trigger, boolean triggerKnown) {
        long now = System.currentTimeMillis();
        Long last = scanCooldown.get(ip);
        if (last != null && now - last < 30_000L) return Map.of();
        scanCooldown.put(ip, now);
        List<Map<String, Object>> accounts = new ArrayList<>();
        List<String> names = new ArrayList<>();
        int fresh = 0, recent = 0;
        for (UUID id : online.getOrDefault(ip, Set.of())) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            boolean isNew = !plugin.knownPlayer(id, newAccountHours());
            long session = now - joinedAt.getOrDefault(id, now);
            if (isNew) fresh++;
            if (session < 10 * 60_000L) recent++;
            names.add(p.getName());
            accounts.add(SimplexAdminSuite.appMap("uuid", id.toString(), "name", p.getName(), "new", isNew, "sessionSeconds", session / 1000));
        }
        names.add(triggerName);
        if (!triggerKnown) fresh++;
        int similar = similarNames(names);
        int total = Math.max(1, accounts.size() + 1);
        int score = fresh * 25 + recent * 10 + similar * 15;
        boolean bots = fresh >= 3 || score >= 90 || fresh * 100 / total >= 60;
        String verdict;
        if (bots) {
            long until = now + scanLockMinutes() * 60_000L;
            ipLocks.put(ip, until);
            verdict = "Bot-Verdacht: neue Konten dieser IP " + scanLockMinutes() + " Min. gesperrt";
            save();
        } else verdict = "Limit erreicht – keine Bot-Merkmale";
        Map<String, Object> result = SimplexAdminSuite.appMap("at", now, "ip", ip, "masked", mask(ip), "trigger", triggerName,
                "accounts", accounts, "newAccounts", fresh, "recentJoins", recent, "similarNames", similar, "score", score,
                "bots", bots, "verdict", verdict);
        synchronized (scans) { scans.addFirst(result); while (scans.size() > 50) scans.removeLast(); }
        String text = "§8[§cBeitrittsschutz§8] §f" + mask(ip) + "§7: " + (accounts.size()) + " Konten online, " + fresh + " neu → §e" + verdict;
        plugin.staffAlert(text, "simplexadminsuite.joinshield");
        plugin.discordAdminAlert("Beitrittsschutz " + mask(ip) + ": " + verdict + " (" + accounts.size() + " online, " + fresh + " neu, ausgelöst von " + triggerName + ")");
        plugin.expansionAudit("Beitrittsschutz", trigger, "Notfall-Scan", mask(ip) + " · " + verdict);
        return result;
    }

    /** Number of names that share a 4+ letter prefix or only differ by trailing digits with another name. */
    static int similarNames(List<String> names) {
        int similar = 0;
        for (int i = 0; i < names.size(); i++) {
            String a = stem(names.get(i));
            for (int j = 0; j < names.size(); j++) {
                if (i == j) continue;
                String b = stem(names.get(j));
                int common = 0;
                while (common < Math.min(a.length(), b.length()) && a.charAt(common) == b.charAt(common)) common++;
                if (a.equals(b) || common >= 4) { similar++; break; }
            }
        }
        return similar;
    }

    private static String stem(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT).replaceFirst("^\\.", "");
        return lower.replaceAll("[0-9_]+$", "");
    }

    static String mask(String ip) {
        if (ip == null || ip.isBlank()) return "—";
        int dot = ip.lastIndexOf('.');
        if (dot > 0 && ip.indexOf(':') < 0) return ip.substring(0, dot) + ".*";
        String[] parts = ip.split(":");
        return parts.length >= 3 ? parts[0] + ":" + parts[1] + ":" + parts[2] + "::*" : ip;
    }

    // ---------------------------------------------------------------- emergency ban

    /** Stops every account that joined within the window and is new (or all non-staff accounts with {@code everyone}). */
    Map<String, Object> startEmergency(String actor, int minutes, int windowMinutes, boolean everyone, boolean lockNewAccounts, String reason) {
        long now = System.currentTimeMillis();
        int duration = Math.max(1, Math.min(1440, minutes));
        int window = Math.max(1, Math.min(240, windowMinutes));
        Set<UUID> accounts = new LinkedHashSet<>();
        Set<String> ips = new LinkedHashSet<>();
        Map<UUID, String> names = new LinkedHashMap<>();
        Emergency previous = emergency;
        if (previous != null && previous.active(now)) { accounts.addAll(previous.accounts); ips.addAll(previous.ips); names.putAll(previous.names); }
        List<Player> kick = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (plugin.has(p, "simplexadminsuite.admin") || plugin.emergency(p.getUniqueId()) || bypass(p.getUniqueId())) continue;
            long joined = joinedAt.getOrDefault(p.getUniqueId(), 0L);
            boolean inWindow = now - joined <= window * 60_000L;
            boolean isNew = !plugin.knownPlayer(p.getUniqueId(), newAccountHours());
            if (!inWindow || !(everyone || isNew)) continue;
            accounts.add(p.getUniqueId());
            names.put(p.getUniqueId(), p.getName());
            String ip = ipOf.getOrDefault(p.getUniqueId(), "");
            if (!ignoredIp(ip)) ips.add(ip);
            kick.add(p);
        }
        String why = reason == null || reason.isBlank() ? "Bot-Welle" : reason.strip();
        emergency = new Emergency(previous != null && previous.active(now) ? previous.started : now, now + duration * 60_000L, actor, why, lockNewAccounts, Set.copyOf(accounts), Set.copyOf(ips), Map.copyOf(names));
        save();
        for (Player p : kick) plugin.suiteKick(p, plugin.playerText(p,
                "Der Server ist im Schutzmodus (" + why + "). Bitte versuche es in " + duration + " Minuten erneut.",
                "The server is in protection mode (" + why + "). Please try again in " + duration + " minutes."));
        plugin.staffAlert("§8[§cNotfallbann§8] §f" + actor + " §7hat " + kick.size() + " Konten für " + duration + " Min. gestoppt"
                + (lockNewAccounts ? " · neue Konten gesperrt" : "") + ". §8Beenden: /sas notfallbann aus", "simplexadminsuite.joinshield");
        plugin.discordAdminAlert("Notfallbann von " + actor + ": " + kick.size() + " Konten für " + duration + " Minuten gestoppt (" + why + ")");
        plugin.expansionAudit(actor, null, "Notfallbann gestartet", kick.size() + " Konten · " + duration + " Min. · Fenster " + window + " Min. · " + why);
        return status();
    }

    Map<String, Object> stopEmergency(String actor) {
        Emergency current = emergency;
        emergency = null;
        save();
        if (current != null) {
            plugin.staffAlert("§8[§aNotfallbann§8] §f" + actor + " §7hat den Notfallbann beendet. " + current.accounts.size() + " Konten dürfen wieder beitreten.", "simplexadminsuite.joinshield");
            plugin.expansionAudit(actor, null, "Notfallbann beendet", current.accounts.size() + " Konten freigegeben");
        }
        return status();
    }

    Map<String, Object> extendEmergency(String actor, int minutes) {
        Emergency current = emergency;
        long now = System.currentTimeMillis();
        if (current == null || !current.active(now)) throw new IllegalArgumentException("Kein Notfallbann aktiv.");
        long until = now + Math.max(1, Math.min(1440, minutes)) * 60_000L;
        emergency = new Emergency(current.started, until, current.actor, current.reason, current.lockNewAccounts, current.accounts, current.ips, current.names);
        save();
        plugin.expansionAudit(actor, null, "Notfallbann geändert", "läuft jetzt noch " + minutes + " Min.");
        return status();
    }

    Map<String, Object> releaseAccount(String actor, UUID id) {
        Emergency current = emergency;
        if (current != null && current.accounts.contains(id)) {
            Set<UUID> rest = new LinkedHashSet<>(current.accounts); rest.remove(id);
            Map<UUID, String> names = new LinkedHashMap<>(current.names); names.remove(id);
            emergency = new Emergency(current.started, current.until, current.actor, current.reason, current.lockNewAccounts, Set.copyOf(rest), current.ips, Map.copyOf(names));
            save();
            plugin.expansionAudit(actor, id, "Notfallbann: Konto freigegeben", "");
        }
        return status();
    }

    Map<String, Object> unlockIp(String actor, String ip) {
        String key = AltIpExclusions.canonical(ip);
        if (ipLocks.remove(key) == null) {
            // the app sends the masked form; unlock every match of that prefix
            String prefix = key.endsWith(".*") ? key.substring(0, key.length() - 1) : key.endsWith("::*") ? key.substring(0, key.length() - 1) : null;
            if (prefix != null) ipLocks.keySet().removeIf(candidate -> candidate.startsWith(prefix));
        }
        save();
        plugin.expansionAudit(actor, null, "Beitrittsschutz: IP freigegeben", mask(key));
        return status();
    }

    boolean emergencyActive() { Emergency current = emergency; return current != null && current.active(System.currentTimeMillis()); }

    private void expire() {
        long now = System.currentTimeMillis();
        boolean changed = ipLocks.entrySet().removeIf(entry -> entry.getValue() <= now);
        Emergency current = emergency;
        if (current != null && !current.active(now)) {
            emergency = null; changed = true;
            plugin.staffAlert("§8[§aNotfallbann§8] §7Der Notfallbann ist abgelaufen.", "simplexadminsuite.joinshield");
        }
        scanCooldown.entrySet().removeIf(entry -> now - entry.getValue() > 60_000L);
        if (changed) save();
    }

    // ---------------------------------------------------------------- status / API

    Map<String, Object> status() {
        long now = System.currentTimeMillis();
        Emergency current = emergency;
        Map<String, Object> e = null;
        if (current != null && current.active(now)) {
            List<Map<String, Object>> accounts = new ArrayList<>();
            current.names.forEach((id, name) -> accounts.add(SimplexAdminSuite.appMap("uuid", id.toString(), "name", name)));
            e = SimplexAdminSuite.appMap("started", current.started, "until", current.until, "actor", current.actor, "reason", current.reason,
                    "lockNewAccounts", current.lockNewAccounts, "accounts", accounts, "ips", current.ips.size());
        }
        List<Map<String, Object>> locks = new ArrayList<>();
        ipLocks.forEach((ip, until) -> { if (until > now) locks.add(SimplexAdminSuite.appMap("ip", mask(ip), "until", until)); });
        List<Map<String, Object>> busiest = new ArrayList<>();
        online.forEach((ip, ids) -> {
            if (ids.size() < 2) return;
            List<String> who = ids.stream().map(Bukkit::getPlayer).filter(Objects::nonNull).map(Player::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
            busiest.add(SimplexAdminSuite.appMap("ip", mask(ip), "count", ids.size(), "players", who, "ignored", ignoredIp(ip)));
        });
        busiest.sort((a, b) -> Integer.compare((Integer) b.get("count"), (Integer) a.get("count")));
        List<Map<String, Object>> recentScans;
        synchronized (scans) { recentScans = new ArrayList<>(scans); }
        List<Map<String, Object>> scansOut = new ArrayList<>();
        for (Map<String, Object> scan : recentScans) { Map<String, Object> copy = new LinkedHashMap<>(scan); copy.remove("ip"); scansOut.add(copy); }
        return SimplexAdminSuite.appMap("feature", FEATURE,
                "settings", SimplexAdminSuite.appMap("ipLimit", limitEnabled(), "maxPerIp", maxPerIp(), "scan", scanEnabled(),
                        "scanLockMinutes", scanLockMinutes(), "newAccountHours", newAccountHours(),
                        "banMinutes", defaultBanMinutes(), "windowMinutes", defaultWindowMinutes()),
                "emergency", e, "ipLocks", locks, "sharedConnections", busiest, "scans", scansOut,
                "excludedIps", plugin.altIpExclusionCount());
    }

    Map<String, Object> settings(String actor, Map<String, Object> body) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (body.get("ipLimit") instanceof Boolean b) values.put("ip-limit.enabled", b);
        if (body.get("maxPerIp") instanceof Number n) values.put("ip-limit.max-online-per-ip", Math.max(1, Math.min(100, n.intValue())));
        if (body.get("scan") instanceof Boolean b) values.put("emergency-scan.enabled", b);
        if (body.get("scanLockMinutes") instanceof Number n) values.put("emergency-scan.lock-new-accounts-minutes", Math.max(1, Math.min(1440, n.intValue())));
        if (body.get("newAccountHours") instanceof Number n) values.put("new-account-hours", Math.max(1, Math.min(720, n.intValue())));
        if (body.get("banMinutes") instanceof Number n) values.put("emergency-ban.default-minutes", Math.max(1, Math.min(1440, n.intValue())));
        if (body.get("windowMinutes") instanceof Number n) values.put("emergency-ban.join-window-minutes", Math.max(1, Math.min(240, n.intValue())));
        if (values.isEmpty()) throw new IllegalArgumentException("Keine gültige Einstellung übergeben.");
        values.forEach((k, v) -> plugin.getConfig().set(ROOT + k, v));
        plugin.saveConfig();
        plugin.expansionAudit(actor, null, "Beitrittsschutz-Einstellungen", values.toString());
        return status();
    }

    boolean route(AppApiManager api, HttpExchange x, AppApiSecurity.Key key, String path, String method, long rev) throws Exception {
        if (!path.equals("/v1/join-shield")) return false;
        api.requirePermission(key, VIEW);
        if (method.equals("GET")) {
            Map<String, Object> data = new LinkedHashMap<>(api.onMain(rev, this::status));
            data.put("manage", api.allows(key, MANAGE) && AppApiSecurity.permitted(key, "manage"));
            AppApiManager.send(x, 200, data);
            return true;
        }
        if (!method.equals("POST")) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
        if (!api.allows(key, MANAGE) || !AppApiSecurity.permitted(key, "manage")) throw new AppApiManager.ApiError(403, "Beitrittsschutz verwalten benötigt " + MANAGE);
        Map<String, Object> body = AppApiManager.body(x, 4096);
        String actor = api.actorName(key);
        String op = String.valueOf(body.getOrDefault("operation", ""));
        Map<String, Object> result = api.onMain(rev, () -> switch (op) {
            case "start" -> startEmergency(actor, number(body.get("minutes"), defaultBanMinutes()), number(body.get("windowMinutes"), defaultWindowMinutes()),
                    Boolean.TRUE.equals(body.get("everyone")), !Boolean.FALSE.equals(body.get("lockNewAccounts")), String.valueOf(body.getOrDefault("reason", "")));
            case "stop" -> stopEmergency(actor);
            case "extend" -> extendEmergency(actor, number(body.get("minutes"), defaultBanMinutes()));
            case "release" -> releaseAccount(actor, UUID.fromString(String.valueOf(body.get("player"))));
            case "unlock-ip" -> unlockIp(actor, String.valueOf(body.getOrDefault("ip", "")));
            case "settings" -> settings(actor, body);
            default -> throw new IllegalArgumentException("Unbekannte Aktion");
        });
        AppApiManager.send(x, 200, result);
        return true;
    }

    private static int number(Object value, int fallback) {
        if (value instanceof Number n) return n.intValue();
        try { return Integer.parseInt(String.valueOf(value).strip()); } catch (RuntimeException e) { return fallback; }
    }

    // ---------------------------------------------------------------- command

    boolean command(CommandSender sender, String[] args) {
        if (!plugin.has(sender, "simplexadminsuite.joinshield")) { sender.sendMessage(plugin.prefix() + "Keine Berechtigung (simplexadminsuite.joinshield)."); return true; }
        String op = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        String actor = sender.getName();
        try {
            switch (op) {
                case "start", "an", "on" -> {
                    int minutes = args.length > 1 ? minutes(args[1], defaultBanMinutes()) : defaultBanMinutes();
                    int window = args.length > 2 ? minutes(args[2], defaultWindowMinutes()) : defaultWindowMinutes();
                    boolean everyone = Arrays.stream(args).anyMatch(a -> a.equalsIgnoreCase("alle") || a.equalsIgnoreCase("all"));
                    startEmergency(actor, minutes, window, everyone, true, "");
                    sender.sendMessage(plugin.prefix() + "§aNotfallbann aktiv für " + minutes + " Min. §7(" + (emergency == null ? 0 : emergency.accounts.size()) + " Konten gestoppt). Beenden: §f/sas notfallbann aus");
                }
                case "aus", "off", "stop", "stopp", "ende" -> { stopEmergency(actor); sender.sendMessage(plugin.prefix() + "§aNotfallbann beendet."); }
                case "verlängern", "verlaengern", "extend" -> {
                    int minutes = args.length > 1 ? minutes(args[1], defaultBanMinutes()) : defaultBanMinutes();
                    extendEmergency(actor, minutes); sender.sendMessage(plugin.prefix() + "§aNotfallbann läuft jetzt noch " + minutes + " Min.");
                }
                case "freigeben", "release" -> {
                    if (args.length < 2) { sender.sendMessage(plugin.prefix() + "/sas notfallbann freigeben <Spieler>"); return true; }
                    UUID id = plugin.resolveProfileUuid(args[1]);
                    if (id == null) { sender.sendMessage(plugin.prefix() + "Spieler nicht gefunden."); return true; }
                    releaseAccount(actor, id); sender.sendMessage(plugin.prefix() + "§a" + args[1] + " darf wieder beitreten.");
                }
                default -> {
                    Map<String, Object> s = status();
                    Object e = s.get("emergency");
                    sender.sendMessage(plugin.prefix() + "§fBeitrittsschutz §7· IP-Limit " + (limitEnabled() ? "§a" + maxPerIp() + " Konten/IP" : "§caus") + " §7· Notfall-Scan " + (scanEnabled() ? "§aan" : "§caus"));
                    if (e instanceof Map<?, ?> m) sender.sendMessage("§cNotfallbann aktiv §7bis " + new java.text.SimpleDateFormat("HH:mm").format(new Date(((Number) m.get("until")).longValue())) + " · " + ((List<?>) m.get("accounts")).size() + " Konten · von " + m.get("actor"));
                    else sender.sendMessage("§7Kein Notfallbann aktiv.");
                    sender.sendMessage("§8/sas notfallbann start [30m] [15m] [alle] · aus · verlängern <Dauer> · freigeben <Spieler>");
                }
            }
        } catch (IllegalArgumentException error) { sender.sendMessage(plugin.prefix() + "§c" + error.getMessage()); }
        return true;
    }

    List<String> complete(String[] args) {
        if (args.length == 1) return SimplexAdminSuite.filterStatic(List.of("status", "start", "aus", "verlängern", "freigeben"), args[0]);
        String op = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2 && Set.of("start", "an", "on", "verlängern", "verlaengern", "extend").contains(op)) return SimplexAdminSuite.filterStatic(List.of("10m", "30m", "60m", "2h"), args[1]);
        if (args.length == 3 && Set.of("start", "an", "on").contains(op)) return SimplexAdminSuite.filterStatic(List.of("5m", "15m", "30m"), args[2]);
        if (args.length == 4 && Set.of("start", "an", "on").contains(op)) return SimplexAdminSuite.filterStatic(List.of("alle"), args[3]);
        if (args.length == 2 && Set.of("freigeben", "release").contains(op)) {
            Emergency current = emergency;
            return current == null ? List.of() : SimplexAdminSuite.filterStatic(new ArrayList<>(current.names.values()), args[1]);
        }
        return List.of();
    }

    static int minutes(String raw, int fallback) {
        if (raw == null) return fallback;
        String v = raw.strip().toLowerCase(Locale.ROOT);
        try {
            if (v.endsWith("h")) return Integer.parseInt(v.substring(0, v.length() - 1)) * 60;
            if (v.endsWith("m")) return Integer.parseInt(v.substring(0, v.length() - 1));
            return Integer.parseInt(v);
        } catch (NumberFormatException e) { return fallback; }
    }

    private void record(String type, String name, UUID id, String why) {
        Map<String, Object> entry = SimplexAdminSuite.appMap("at", System.currentTimeMillis(), "type", type, "name", name, "uuid", id.toString(), "reason", why);
        synchronized (scans) { if (type.equals("denied")) { denied.addFirst(entry); while (denied.size() > 100) denied.removeLast(); } }
    }
    private final Deque<Map<String, Object>> denied = new ArrayDeque<>();

    // ---------------------------------------------------------------- persistence

    private void load() {
        if (!file.isFile()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        long now = System.currentTimeMillis();
        var locks = y.getConfigurationSection("ip-locks");
        if (locks != null) for (String k : locks.getKeys(false)) { long until = locks.getLong(k); if (until > now) ipLocks.put(k.replace('_', '.').replace('-', ':'), until); }
        if (y.getLong("emergency.until") > now) {
            Set<UUID> accounts = new LinkedHashSet<>(); Map<UUID, String> names = new LinkedHashMap<>();
            var section = y.getConfigurationSection("emergency.accounts");
            if (section != null) for (String k : section.getKeys(false)) try { UUID id = UUID.fromString(k); accounts.add(id); names.put(id, section.getString(k, k)); } catch (IllegalArgumentException ignored) { }
            emergency = new Emergency(y.getLong("emergency.started"), y.getLong("emergency.until"), y.getString("emergency.actor", "?"), y.getString("emergency.reason", ""),
                    y.getBoolean("emergency.lock-new-accounts", true), Set.copyOf(accounts), Set.copyOf(y.getStringList("emergency.ips")), Map.copyOf(names));
        }
    }

    private synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("Simplex Admin Suite – Beitrittsschutz (IP-Sperren nach Notfall-Scan, laufender Notfallbann)."));
        ipLocks.forEach((ip, until) -> y.set("ip-locks." + ip.replace('.', '_').replace(':', '-'), until));
        Emergency current = emergency;
        if (current != null) {
            y.set("emergency.started", current.started); y.set("emergency.until", current.until); y.set("emergency.actor", current.actor);
            y.set("emergency.reason", current.reason); y.set("emergency.lock-new-accounts", current.lockNewAccounts);
            current.names.forEach((id, name) -> y.set("emergency.accounts." + id, name));
            y.set("emergency.ips", new ArrayList<>(current.ips));
        }
        try { y.save(file); AppApiSecurity.protect(file.toPath()); }
        catch (IOException error) { plugin.getLogger().warning("Beitrittsschutz konnte nicht gespeichert werden: " + error.getMessage()); }
    }
}
