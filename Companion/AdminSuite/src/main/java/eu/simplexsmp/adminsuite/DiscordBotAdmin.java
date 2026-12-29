package eu.simplexsmp.adminsuite;

import com.sun.net.httpserver.HttpExchange;
import java.util.*;

/** 11.0.0: state, settings and maintenance of the Discord bot for app and web. The token can be replaced but is never returned. */
final class DiscordBotAdmin {
    static final String FEATURE = "discord-bot-admin-v1", VIEW = "data.discord-channels", ROUTE = "/v1/discord-bot";
    private static final String R = "discord-bot.";
    /** kind: bool, channel, roles, channels, number, text. Everything outside this list is rejected. */
    record Field(String group, String key, String title, String help, String kind, Object fallback, double min, double max) { }
    static final List<Field> FIELDS = List.of(
        f("Kanäle", "relay-channel-id", "Server-Chat", "Minecraft-Chat und Discord-Chat gemeinsam", "channel", ""),
        f("Kanäle", "status-channel-id", "Server-Status", "Dauerhafte Nachricht mit Spielern und TPS", "channel", ""),
        f("Kanäle", "statistics.channel-id", "Statistiken", "Ranglisten und Gesamtwerte", "channel", ""),
        f("Kanäle", "moderation-log.admin-channel-id", "Admin-Protokoll", "Standard für alle Protokolle ohne eigenen Kanal", "channel", ""),
        f("Kanäle", "moderation-log.punishments-channel-id", "Strafen", "", "channel", ""), f("Kanäle", "moderation-log.bans-channel-id", "Banns", "", "channel", ""), f("Kanäle", "moderation-log.mutes-channel-id", "Mutes", "", "channel", ""),
        f("Kanäle", "moderation-log.alt-accounts-channel-id", "Alt-Konten", "", "channel", ""), f("Kanäle", "moderation-log.client-probes-channel-id", "Client-Prüfungen", "", "channel", ""), f("Kanäle", "moderation-log.join-details-channel-id", "Beitritte", "", "channel", ""),
        f("Kanäle", "vpn-log.channel-id", "VPN-Protokoll", "", "channel", ""), f("Kanäle", "admin.audit-channel-id", "Bot-Befehle", "Wer welchen Discord-Befehl nutzt", "channel", ""),
        f("Chat-Brücke", "relay.enabled", "Chat-Brücke aktiv", "", "bool", true), f("Chat-Brücke", "relay.minecraft-to-discord", "Minecraft → Discord", "", "bool", true), f("Chat-Brücke", "relay.discord-to-minecraft", "Discord → Minecraft", "", "bool", true),
        f("Chat-Brücke", "relay.player-webhooks", "Mit Namen und Bild des Spielers", "Der Bot braucht dafür „Webhooks verwalten“", "bool", true), f("Chat-Brücke", "linking.required", "Nur verknüpfte Discord-Konten", "Gilt für Discord → Minecraft", "bool", true), f("Chat-Brücke", "linking.sync-nicknames", "Discord-Spitznamen angleichen", "", "bool", true),
        f("Meldungen", "relay.joins", "Beitritte", "", "bool", true), f("Meldungen", "relay.quits", "Abmeldungen", "", "bool", true), f("Meldungen", "relay.first-joins", "Erster Besuch", "", "bool", true), f("Meldungen", "relay.deaths", "Tode", "", "bool", true), f("Meldungen", "relay.advancements", "Fortschritte", "", "bool", true),
        f("Meldungen", "relay.lifecycle", "Start und Neustart", "", "bool", true), f("Meldungen", "relay.afk", "AFK", "", "bool", true), f("Meldungen", "relay.sleep", "Schlafen", "", "bool", true), f("Meldungen", "relay.polls", "Umfragen", "", "bool", true), f("Meldungen", "relay.farts", "Pupse", "", "bool", true), f("Meldungen", "relay.burps", "Rülpser", "", "bool", true),
        f("Admin-Befehle", "admin.enabled", "Admin-Befehle in Discord", "", "bool", true), f("Admin-Befehle", "admin.allow-discord-administrator", "Discord-Administratoren haben Zugriff", "", "bool", true), f("Admin-Befehle", "admin.role-ids", "Rollen mit Vollzugriff", "", "roles", List.of()), f("Admin-Befehle", "admin.read-only-role-ids", "Rollen mit Lesezugriff", "", "roles", List.of()),
        f("Admin-Befehle", "admin.allowed-channel-ids", "Nur in diesen Kanälen", "Leer = überall", "channels", List.of()), new Field("Admin-Befehle", R + "admin.confirmation-seconds", "Bestätigung läuft ab nach (Sekunden)", "", "number", 120, 15, 600),
        f("Aussehen", "profile.update-enabled", "Bot-Beschreibung aktuell halten", "", "bool", true), f("Aussehen", "presence.enabled", "Aktivität unter dem Bot-Namen", "", "bool", true), f("Aussehen", "presence.healthy", "Aktivität normal", "Platzhalter: {players} {max} {tps}", "text", ""), f("Aussehen", "presence.maintenance", "Aktivität bei Wartung", "", "text", ""), f("Aussehen", "presence.restarting", "Aktivität beim Neustart", "Platzhalter: {seconds}", "text", ""));
    private static Field f(String g, String k, String t, String h, String kind, Object d) { return new Field(g, R + k, t, h, kind, d, 0, 0); }
    private DiscordBotAdmin() { }

    static boolean route(SimplexAdminSuite plugin, AppApiManager api, HttpExchange x, AppApiSecurity.Key key, String path, String method, long rev) throws Exception {
        if (!path.equals(ROUTE)) return false;
        api.requirePermission(key, VIEW);
        DiscordBotManager bot = api.onMain(rev, plugin::discordRelay); if (bot == null) throw new AppApiManager.ApiError(503, "Discord-Bot ist nicht geladen.");
        boolean owner = key.id().startsWith("user:") ? api.security.users.owner(key.label()) : key.scope().equals("full"), manage = owner || api.allows(key, "*") && AppApiSecurity.permitted(key, "full");
        if (method.equals("GET")) {
            Map<String, Object> out = api.onMain(rev, () -> data(plugin, bot)); String error = ""; Object channels = List.of(), roles = List.of();
            if (bot.enabled() && bot.configured()) try { channels = AppApiManager.object(bot.appChannels()).get("items"); roles = bot.appRoles(); } catch (Exception e) { error = Objects.toString(e.getMessage(), "Discord nicht erreichbar"); }
            out.put("channels", channels); out.put("roles", roles); out.put("discordError", error); out.put("manage", manage); out.put("owner", owner);
            AppApiManager.send(x, 200, out); return true;
        }
        if (!method.equals("POST")) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
        if (!manage) throw new AppApiManager.ApiError(403, "Den Discord-Bot einstellen darf nur, wer Vollzugriff hat.");
        Map<String, Object> body = AppApiManager.body(x, 65_536); String op = String.valueOf(body.getOrDefault("operation", "")), actor = api.actorName(key);
        if (op.equals("connection") && !owner) throw new AppApiManager.ApiError(403, "Token und Server-ID ändert nur der Hauptadmin.");
        if (op.equals("test")) { String channel = String.valueOf(body.getOrDefault("channel", "")); bot.appValidateChannel(channel); var r = bot.ticketHttp("POST", "/channels/" + channel + "/messages", DiscordBotManager.Json.stringify(SimplexAdminSuite.appMap("content", "Testnachricht aus dem Simplex Panel. Dieser Kanal ist erreichbar.", "allowed_mentions", SimplexAdminSuite.appMap("parse", List.of())))); if (r.statusCode() / 100 != 2) throw new IllegalArgumentException("Discord lehnt die Nachricht ab (HTTP " + r.statusCode() + "). Bot-Rechte im Kanal prüfen."); AppApiManager.send(x, 200, SimplexAdminSuite.appMap("notice", "Testnachricht gesendet.")); return true; }
        if (op.equals("save") && body.get("values") instanceof Map<?, ?> v) for (Field f : FIELDS) if (f.kind.equals("channel") && v.get(f.key) instanceof String id && !id.isBlank() && !id.equals(plugin.getConfig().getString(f.key, ""))) bot.appValidateChannel(id);
        AppApiManager.send(x, 200, SimplexAdminSuite.appMap("notice", api.onMain(rev, () -> apply(plugin, bot, actor, op, body)))); return true;
    }
    private static Map<String, Object> data(SimplexAdminSuite plugin, DiscordBotManager bot) {
        List<Object> fields = new ArrayList<>(); var c = plugin.getConfig();
        for (Field f : FIELDS) fields.add(SimplexAdminSuite.appMap("group", f.group, "key", f.key, "title", f.title, "help", f.help, "kind", f.kind, "min", f.min, "max", f.max,
            "value", switch (f.kind) { case "bool" -> c.getBoolean(f.key, (Boolean) f.fallback); case "number" -> c.getInt(f.key, ((Number) f.fallback).intValue()); case "roles", "channels" -> c.getStringList(f.key); default -> c.getString(f.key, String.valueOf(f.fallback)); }));
        Map<String, Object> out = bot.appStatus(); out.put("fields", fields); return out;
    }
    private static String apply(SimplexAdminSuite plugin, DiscordBotManager bot, String actor, String op, Map<String, Object> body) {
        var c = plugin.getConfig();
        switch (op) {
            case "save" -> {
                if (!(body.get("values") instanceof Map<?, ?> values)) throw new IllegalArgumentException("Keine Änderungen."); Map<String, Object> next = new LinkedHashMap<>();
                for (var e : values.entrySet()) { Field f = FIELDS.stream().filter(k -> k.key.equals(e.getKey())).findFirst().orElseThrow(() -> new IllegalArgumentException("Unbekannte Einstellung: " + e.getKey())); next.put(f.key, check(f, e.getValue())); }
                next.forEach(c::set); plugin.saveConfig(); bot.reload(); plugin.suiteAudit(actor, "Discord-Bot eingestellt", next.size() + " Einstellungen"); return "Gespeichert. Der Bot verbindet sich neu.";
            }
            case "enable" -> { boolean on = Boolean.TRUE.equals(body.get("enabled")); bot.setEnabled(actor, on); plugin.suiteAudit(actor, "Discord-Bot", on ? "eingeschaltet" : "ausgeschaltet"); return on ? "Bot eingeschaltet." : "Bot ausgeschaltet."; }
            case "reconnect" -> { bot.reload(); plugin.suiteAudit(actor, "Discord-Bot", "neu verbunden"); return "Der Bot verbindet sich neu."; }
            case "commands" -> { return bot.syncGuildCommands(actor); }
            case "status-message" -> { bot.resetStatusMessage(actor); return "Statusnachricht wird neu angelegt."; }
            case "connection" -> {
                String token = String.valueOf(body.getOrDefault("token", "")).trim(), guild = String.valueOf(body.getOrDefault("guild", "")).trim();
                if (!token.isEmpty() && !token.matches("[A-Za-z0-9._-]{40,200}")) throw new IllegalArgumentException("Das sieht nicht nach einem Discord-Bot-Token aus."); if (!guild.isEmpty() && !guild.matches("[0-9]{15,22}")) throw new IllegalArgumentException("Discord-Server-ID mit 15–22 Ziffern eingeben.");
                if (token.isEmpty() && guild.isEmpty()) throw new IllegalArgumentException("Token oder Server-ID eingeben.");
                if (!token.isEmpty()) c.set(R + "token", token); if (!guild.isEmpty()) c.set(R + "guild-id", guild); plugin.saveConfig(); bot.reload(); plugin.suiteAudit(actor, "Discord-Bot", "Verbindungsdaten geändert"); return "Verbindungsdaten gespeichert.";
            }
            default -> throw new IllegalArgumentException("Unbekannte Bot-Aktion.");
        }
    }
    static Object check(Field f, Object v) {
        switch (f.kind) {
            case "bool" -> { if (v instanceof Boolean) return v; }
            case "number" -> { if (v instanceof Number n && n.doubleValue() >= f.min && n.doubleValue() <= f.max) return n.intValue(); }
            case "channel" -> { if (v instanceof String s && s.matches("|[0-9]{15,22}")) return s; }
            case "roles", "channels" -> { if (v instanceof List<?> l && l.size() <= 50 && l.stream().allMatch(i -> String.valueOf(i).matches("[0-9]{15,22}"))) return l.stream().map(String::valueOf).distinct().toList(); }
            default -> { if (v instanceof String s && s.length() <= 120 && s.codePoints().noneMatch(Character::isISOControl)) return s; }
        }
        throw new IllegalArgumentException("Wert prüfen: " + f.title);
    }
}
