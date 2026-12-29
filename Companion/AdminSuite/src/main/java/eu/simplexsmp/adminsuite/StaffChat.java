package eu.simplexsmp.adminsuite;

import java.io.*;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * 9.7.0 staff chat: one conversation shared by the private Discord staff channel, the app and the
 * existing in-game staff messages. Files, images and voice messages are copied locally, so the app
 * can still show them after Discord CDN links expire. Discord posts use a channel webhook with the
 * sender's name when the bot may create one, otherwise a clean embed in the sender's name.
 */
final class StaffChat {
    static final int LIMIT = 400, MAX_FILE = 8 * 1024 * 1024, MAX_TEXT = 1800;
    private final SimplexAdminSuite plugin;
    private final Path folder, file, files, secrets, notificationFile;
    private final Properties notificationSettings = new Properties();
    private final ArrayDeque<Map<String, Object>> rows = new ArrayDeque<>();
    private final Map<String, String> members = new LinkedHashMap<>();
    private final Properties hook = new Properties();
    private long sequence, revision;
    static final String FEATURE = "staff-chat-v2", MANAGE = "staff-chat.manage";
    static final List<String> QUICK = List.of("👍", "✅", "❤️", "😂", "👀", "🎉", "❌", "❓");
    private String historyEpoch = UUID.randomUUID().toString();
    volatile String lastError = "";

    StaffChat(SimplexAdminSuite plugin) {
        this.plugin = plugin;
        folder = plugin.getDataFolder().toPath().resolve("staff-chat");
        file = folder.resolve("messages.properties"); files = folder.resolve("files"); secrets = folder.resolve("webhook.properties");
        notificationFile = folder.resolve("minecraft-notifications.properties");
        load();
    }

    private synchronized void load() {
        try {
            Files.createDirectories(files); AppApiSecurity.protect(folder);
            if (Files.exists(secrets)) try (Reader in = Files.newBufferedReader(secrets)) { hook.load(in); }
            if (Files.exists(notificationFile)) try (Reader in = Files.newBufferedReader(notificationFile)) { notificationSettings.load(in); }
            if (!Files.exists(file)) return;
            Properties p = new Properties(); try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) { p.load(in); }
            sequence = AdminActivityLog.number(p.getProperty("sequence", "0"));
            for (int i = 0; i < LIMIT; i++) {
                String raw = p.getProperty("row." + i); if (raw == null) break;
                if (DiscordBotManager.Json.parse(raw) instanceof Map<?, ?> m) { Map<String, Object> row = new LinkedHashMap<>(); m.forEach((k, v) -> row.put(String.valueOf(k), v)); rows.addLast(row); revision = Math.max(revision, AdminActivityLog.number(row.get("rev"))); }
            }
            for (int i = 0; i < 200; i++) { String raw = p.getProperty("member." + i); if (raw == null) break; String[] a = raw.split("\\|", 2); if (a.length == 2) members.put(a[0], a[1]); }
        } catch (Exception e) { plugin.getLogger().warning("Staff-Chat konnte nicht geladen werden; Datei bleibt erhalten: " + e.getMessage()); }
    }

    private synchronized void persist() {
        Properties p = new Properties(); p.setProperty("schema", "1"); p.setProperty("sequence", Long.toString(sequence));
        int i = 0; for (Map<String, Object> row : rows) p.setProperty("row." + (i++), DiscordBotManager.Json.stringify(row));
        i = 0; for (var e : members.entrySet()) { if (i >= 200) break; p.setProperty("member." + (i++), e.getKey() + "|" + e.getValue()); }
        try { AtomicState.save(file, p, "Simplex staff chat (Discord staff channel, app and in-game staff messages)"); AppApiSecurity.protect(file); }
        catch (IOException e) { plugin.getLogger().warning("Staff-Chat konnte nicht gespeichert werden: " + e.getMessage()); }
    }

    synchronized List<Map<String, Object>> historySnapshot() { return HistoryApi.copies(rows); }
    synchronized void historyReplace(List<Map<String, Object>> items) throws IOException {
        Properties p = new Properties(); p.setProperty("schema", "1"); p.setProperty("sequence", Long.toString(sequence));
        int i = 0; for (Map<String,Object> row : items) p.setProperty("row." + i++, DiscordBotManager.Json.stringify(row));
        i = 0; for (var e : members.entrySet()) { if (i >= 200) break; p.setProperty("member." + i++, e.getKey() + "|" + e.getValue()); }
        AtomicState.save(file, p, "Simplex staff chat; attachments retained for history recovery"); AppApiSecurity.protect(file);
        rows.clear(); rows.addAll(HistoryApi.copies(items)); historyEpoch = UUID.randomUUID().toString();
    }

    String channel() { return plugin.getConfig().getString("staff-chat.channel-id", "").trim(); }
    boolean discordEnabled() { return channel().matches("[0-9]{15,22}"); }

    synchronized Map<String, Object> notifications(UUID player) {
        if (player == null) return SimplexAdminSuite.appMap("linked", false);
        String id = player.toString();
        boolean permanent = !"false".equals(notificationSettings.getProperty(id));
        long until = AdminActivityLog.number(notificationSettings.getProperty(id + ".until", "0"));
        if (until <= System.currentTimeMillis()) until = 0L;
        boolean enabled = until == 0 ? permanent : Boolean.parseBoolean(notificationSettings.getProperty(id + ".temporary"));
        return SimplexAdminSuite.appMap("linked", true, "enabled", enabled, "permanent", permanent, "until", until);
    }

    synchronized Map<String, Object> notifications(UUID player, boolean enabled, String duration) throws IOException {
        var time = SimplexAdminSuite.DurationValue.parse(duration);
        if (!duration.isBlank() && (time == null || time.toMillis() > 30L * 86400_000)) {
            throw new IllegalArgumentException("Dauer zwischen 1s und 30d angeben, z. B. 30m oder 2h.");
        }
        String id = player.toString();
        Properties next = new Properties();
        next.putAll(notificationSettings);
        if (time == null) {
            if (enabled) next.remove(id); else next.setProperty(id, "false");
            next.remove(id + ".until");
            next.remove(id + ".temporary");
        } else {
            next.setProperty(id + ".until", Long.toString(System.currentTimeMillis() + time.toMillis()));
            next.setProperty(id + ".temporary", Boolean.toString(enabled));
        }
        AtomicState.save(notificationFile, next, "In-game staff chat notification preferences by Minecraft UUID");
        AppApiSecurity.protect(notificationFile);
        notificationSettings.clear();
        notificationSettings.putAll(next);
        return notifications(player);
    }

    void notifyInGame(String message) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (plugin.has(player, "simplexadminsuite.staffchat") && !plugin.liveQuiet(player) && Boolean.TRUE.equals(notifications(player.getUniqueId()).get("enabled"))) {
                player.sendMessage(plugin.playerUiText(player, message));
            }
        }
    }

    static String notificationLabel(Map<String, Object> settings) {
        long until = AdminActivityLog.number(settings.get("until"));
        return (Boolean.TRUE.equals(settings.get("enabled")) ? "an" : "aus")
            + (until == 0 ? " · dauerhaft" : " · noch " + SimplexAdminSuite.DurationValue.remaining(until, System.currentTimeMillis()));
    }

    boolean notificationCommand(org.bukkit.command.CommandSender sender, String[] args) {
        if (!(sender instanceof Player player) || !plugin.has(player, "simplexadminsuite.staffchat")) {
            sender.sendMessage(plugin.prefix() + "Staff-Chat-Recht und ein Minecraft-Spieler sind erforderlich.");
            return true;
        }
        try {
            var current = notifications(player.getUniqueId());
            if (args.length == 0 || args.length == 1 && args[0].equalsIgnoreCase("status")) {
                sender.sendMessage(plugin.prefix() + "Staff-Chat-Hinweise: " + notificationLabel(current) + ". /staffnotifications <an|aus|toggle> [Dauer]");
            } else if (args.length <= 2 && Set.of("an", "aus", "toggle").contains(args[0].toLowerCase(Locale.ROOT))) {
                boolean enabled = args[0].equalsIgnoreCase("an") || args[0].equalsIgnoreCase("toggle") && !Boolean.TRUE.equals(current.get("enabled"));
                var saved = notifications(player.getUniqueId(), enabled, args.length == 2 ? args[1] : "");
                sender.sendMessage(plugin.prefix() + "Staff-Chat-Hinweise: " + notificationLabel(saved));
            } else sender.sendMessage(plugin.prefix() + "Nutze /staffnotifications <an|aus|toggle> [Dauer]");
        } catch (IOException | IllegalArgumentException e) {
            sender.sendMessage(plugin.prefix() + "Einstellung konnte nicht gespeichert werden. " + (e instanceof IllegalArgumentException ? e.getMessage() : "Speicherfehler."));
        }
        return true;
    }

    void notificationMenu(Player player) {
        if (!plugin.has(player, "simplexadminsuite.staffchat")) return;
        var current = notifications(player.getUniqueId());
        boolean changeTo = !Boolean.TRUE.equals(current.get("enabled"));
        String action = changeTo ? "Einschalten" : "Ausschalten";
        var entries = List.of(
            new AdminUpdateMenu.Button(action + " · 1 Stunde", notificationLabel(current), org.bukkit.Material.CLOCK,
                () -> notificationCommand(player, new String[]{ changeTo ? "an" : "aus", "1h" })),
            new AdminUpdateMenu.Button(action + " · dauerhaft", notificationLabel(current), org.bukkit.Material.REDSTONE,
                () -> notificationCommand(player, new String[]{ changeTo ? "an" : "aus" })),
            new AdminUpdateMenu.Button("Zurück", "Team", org.bukkit.Material.ARROW, () -> plugin.unifiedMenu.category(player, "Team")));
        plugin.adminUpdate.show(player, "Staff-Chat-Hinweise im Spiel", entries, 0);
    }

    private synchronized Map<String, Object> add(String author, String authorId, String source, String text, List<Map<String, Object>> attachments, List<String> mentions) {
        Map<String, Object> row = SimplexAdminSuite.appMap("id", ++sequence, "at", System.currentTimeMillis(), "author", clip(author, 64), "authorId", authorId == null ? "" : authorId, "source", source, "text", clip(text, MAX_TEXT), "attachments", attachments == null ? List.of() : attachments, "mentions", mentions == null ? List.of() : mentions);
        rows.addLast(row);
        while (rows.size() > LIMIT) { Map<String, Object> removed = rows.removeFirst(); deleteFiles(removed); }
        persist();
        // 9.9.0: Bark/browser push for subscribers who selected "staff-chat"; the sender is never notified about own messages.
        if (plugin.appEvents != null && plugin.adminLog != null) {
            String who = String.valueOf(row.get("author")), lower = who.toLowerCase(Locale.ROOT), body = String.valueOf(row.get("text"));
            try { plugin.appEvents.direct("staff-chat", "💬 Staff-Chat · " + who, body.isBlank() ? "📎 Anhang" : body, owner -> !lower.equals(plugin.adminLog.selfOf(owner))); } catch (RuntimeException ignored) { }
        }
        return row;
    }

    private void deleteFiles(Map<String, Object> row) {
        if (row.get("attachments") instanceof List<?> list) for (Object o : list) if (o instanceof Map<?, ?> a) try { Files.deleteIfExists(files.resolve(String.valueOf(a.get("id")))); } catch (IOException ignored) { }
    }

    /** Stores an uploaded or downloaded file and returns its public metadata. */
    Map<String, Object> store(String name, String type, byte[] data) throws IOException {
        if (data.length == 0 || data.length > MAX_FILE) throw new IllegalArgumentException("Datei leer oder größer als 8 MiB");
        String id = UUID.randomUUID().toString().replace("-", "");
        String clean = (name == null || name.isBlank() ? "datei" : name).replaceAll("[^A-Za-z0-9._ -]", "_");
        if (clean.length() > 80) clean = clean.substring(clean.length() - 80);
        String mime = type == null || !type.matches("[a-z]+/[a-z0-9.+-]{1,80}") ? "application/octet-stream" : type;
        Files.write(files.resolve(id), data, StandardOpenOption.CREATE_NEW); AppApiSecurity.protect(files.resolve(id));
        return SimplexAdminSuite.appMap("id", id, "name", clean, "type", mime, "size", data.length, "image", mime.startsWith("image/"), "audio", mime.startsWith("audio/") || clean.toLowerCase(Locale.ROOT).matches(".*\\.(m4a|aac|mp3|wav|ogg|opus|caf)$"));
    }

    synchronized Map<String, Object> attachment(String id) {
        for (Map<String, Object> row : rows) if (row.get("attachments") instanceof List<?> list) for (Object o : list) if (o instanceof Map<?, ?> a && id.equals(a.get("id"))) { Map<String, Object> copy = new LinkedHashMap<>(); a.forEach((k, v) -> copy.put(String.valueOf(k), v)); return copy; }
        return null;
    }
    Path attachmentFile(String id) { if (!id.matches("[a-f0-9]{32}")) throw new IllegalArgumentException("Anhang-ID ungültig"); return files.resolve(id); }

    synchronized Object read(long after, String knownEpoch) {
        return read(!knownEpoch.equals(historyEpoch) ? 0 : after);
    }
    synchronized Object read(long after) { return read(after, Long.MAX_VALUE); }
    /** 11.0.0: {@code changes} carries edited, deleted, pinned or reacted messages the client already has. */
    synchronized Map<String, Object> read(long after, String knownEpoch, long knownRevision) {
        Map<String, Object> out = read(!knownEpoch.equals(historyEpoch) ? 0 : after, knownRevision); return out;
    }
    private Map<String, Object> read(long after, long knownRevision) {
        List<Map<String, Object>> items = rows.stream().filter(r -> AdminActivityLog.number(r.get("id")) > after).toList();
        List<Map<String, Object>> changes = rows.stream().filter(r -> AdminActivityLog.number(r.get("id")) <= after && AdminActivityLog.number(r.get("rev")) > knownRevision).toList();
        List<Map<String, Object>> people = new ArrayList<>();
        for (var e : members.entrySet()) people.add(SimplexAdminSuite.appMap("id", e.getKey(), "name", e.getValue()));
        people.sort(Comparator.comparing(m -> String.valueOf(m.get("name")), String.CASE_INSENSITIVE_ORDER));
        return SimplexAdminSuite.appMap("items", items, "cursor", sequence, "changes", changes, "revision", revision, "quick", QUICK, "epoch", historyEpoch, "members", people, "channel", channel(), "discord", discordEnabled(), "limit", LIMIT, "maxFile", MAX_FILE, "lastError", lastError, "ownerName", plugin.getConfig().getString("app-api.owner-name", ""));
    }

    /** Known Discord staff: authors seen in the staff channel plus linked accounts of in-game staff. */
    private synchronized void member(String discordId, String name) { if (discordId != null && discordId.matches("[0-9]{5,25}") && name != null && !name.isBlank()) members.put(discordId, clip(name, 64)); }

    // ------------------------------------------------------------------ inbound

    /** In-game /staffmsg (StaffWorkspace.post) mirrored to Discord and the app. */
    void fromIngame(String author, UUID uuid, String text) {
        Map<String, Object> row = add(author, uuid == null ? "" : uuid.toString(), "ingame", text, List.of(), List.of());
        forward(row, uuid == null ? null : "https://mc-heads.net/avatar/" + uuid + "/128", List.of());
    }

    /** Message in the configured Discord staff channel. Returns true when handled. */
    @SuppressWarnings("unchecked")
    boolean fromDiscord(Map<String, Object> message, String userId, String name, String channelId) {
        if (!discordEnabled() || !channel().equals(channelId)) return false;
        DiscordBotManager bot = plugin.discordRelay(); if (bot == null) return true;
        member(userId, name);
        String text = RelayText.fromDiscord(message, false);
        List<String> mentioned = new ArrayList<>();
        if (message.get("mentions") instanceof List<?> list) for (Object o : list) if (o instanceof Map<?, ?> u) { String n = String.valueOf(u.get("global_name") == null ? u.get("username") : u.get("global_name")); mentioned.add(n); }
        List<?> files = message.get("attachments") instanceof List<?> l ? l : List.of();
        bot.ticketJob(() -> {
            List<Map<String, Object>> stored = new ArrayList<>();
            for (Object raw : files) {
                if (stored.size() >= 6 || !(raw instanceof Map<?, ?> a)) continue;
                try {
                    long size = a.get("size") instanceof Number n ? n.longValue() : 0; if (size <= 0 || size > MAX_FILE) continue;
                    URI uri = URI.create(String.valueOf(a.get("url"))); String host = uri.getHost() == null ? "" : uri.getHost();
                    if (!"https".equals(uri.getScheme()) || !(host.equals("cdn.discordapp.com") || host.equals("media.discordapp.net"))) continue;
                    String type = String.valueOf(a.get("content_type") == null ? "" : a.get("content_type")).split(";")[0].trim().toLowerCase(Locale.ROOT);
                    stored.add(store(String.valueOf(a.get("filename")), type, bot.ticketDownload(uri, MAX_FILE)));
                } catch (Exception e) { lastError = "Discord-Anhang: " + e.getClass().getSimpleName(); }
            }
            if (text.isBlank() && stored.isEmpty()) return;
            Map<String, Object> row = add(name, userId, "discord", text, stored, mentioned);
            String origin = message.get("message_reference") instanceof Map<?, ?> ref ? String.valueOf(ref.get("message_id")) : "";
            update(row, r -> { r.put("discord", String.valueOf(message.get("id"))); r.put("by", "discord:" + userId); reply(r, byDiscord(origin)); });
            Bukkit.getScheduler().runTask(plugin, () -> ingame(name, "Discord", text, stored));
        });
        return true;
    }

    // ------------------------------------------------------------------ 11.0.0: replies, reactions, edit, delete, pin

    private synchronized Map<String, Object> byDiscord(String id) { if (!id.matches("[0-9]{15,22}")) return null; for (Map<String, Object> r : rows) if (id.equals(r.get("discord"))) return r; return null; }
    private synchronized Map<String, Object> row(long id) { for (Map<String, Object> r : rows) if (AdminActivityLog.number(r.get("id")) == id) return r; throw new AppApiManager.ApiError(404, "Nachricht nicht mehr vorhanden."); }
    private synchronized void update(Map<String, Object> row, java.util.function.Consumer<Map<String, Object>> change) { change.accept(row); row.put("rev", ++revision); persist(); }
    private static void reply(Map<String, Object> row, Map<String, Object> origin) {
        if (origin == null || origin == row) return;
        row.put("replyTo", origin.get("id")); row.put("replyAuthor", origin.get("author"));
        String text = String.valueOf(origin.get("text")); row.put("replyText", clip(text.isBlank() ? "Anhang" : text.replace('\n', ' '), 140));
    }
    /** One emoji; letters, mentions and long strings never reach the Discord route. */
    static boolean emoji(String value) {
        return value != null && !value.isBlank() && value.length() <= 16 && value.codePointCount(0, value.length()) <= 8 && value.codePoints().noneMatch(c -> Character.isLetterOrDigit(c) && c < 0x2000 || Character.isWhitespace(c) || Character.isISOControl(c) || "/?#%&<>@:\"\\".indexOf(c) >= 0);
    }
    private static Map<String, List<String>> reactions(Map<String, Object> row) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (row.get("reactions") instanceof Map<?, ?> m) m.forEach((k, v) -> { if (v instanceof List<?> l) out.put(String.valueOf(k), new ArrayList<>(l.stream().map(String::valueOf).toList())); });
        return out;
    }
    private synchronized boolean react(Map<String, Object> row, String emoji, String who, Boolean on) {
        Map<String, List<String>> all = reactions(row); List<String> names = all.computeIfAbsent(emoji, k -> new ArrayList<>());
        boolean add = on == null ? !names.contains(who) : on;
        if (add && !names.contains(who)) { if (all.size() > 12) throw new IllegalArgumentException("Höchstens 12 verschiedene Reaktionen."); names.add(who); } else if (!add) names.remove(who);
        if (names.isEmpty()) all.remove(emoji);
        update(row, r -> r.put("reactions", all));
        return add;
    }

    /** Gateway events of the staff channel. */
    boolean discordEvent(String type, Map<String, Object> data) {
        if (!discordEnabled() || !channel().equals(String.valueOf(data.get("channel_id")))) return false;
        Map<String, Object> row = byDiscord(String.valueOf(data.get(type.startsWith("MESSAGE_REACTION") ? "message_id" : "id")));
        if (row == null) return true;
        switch (type) {
            case "MESSAGE_DELETE" -> { if (!Boolean.TRUE.equals(row.get("deleted"))) erase(row); }
            case "MESSAGE_UPDATE" -> { if (!data.containsKey("content") || data.containsKey("webhook_id") || !"discord".equals(row.get("source"))) return true;
                String text = clip(RelayText.fromDiscord(data, false), MAX_TEXT); if (!text.equals(row.get("text"))) update(row, r -> { r.put("text", text); r.put("edited", System.currentTimeMillis()); }); }
            case "MESSAGE_REACTION_ADD", "MESSAGE_REACTION_REMOVE" -> {
                String user = String.valueOf(data.get("user_id")); DiscordBotManager bot = plugin.discordRelay();
                if (bot != null && user.equals(bot.ticketApplication()) || !(data.get("emoji") instanceof Map<?, ?> e) || e.get("id") != null || !emoji(String.valueOf(e.get("name")))) return true;
                String name; synchronized (this) { name = members.get(user); }
                if (name == null && data.get("member") instanceof Map<?, ?> m) { name = m.get("nick") != null ? String.valueOf(m.get("nick")) : m.get("user") instanceof Map<?, ?> u ? String.valueOf(u.get("global_name") != null ? u.get("global_name") : u.get("username")) : null; if (name != null) member(user, name); }
                if (name != null) try { react(row, String.valueOf(e.get("name")), clip(name, 64), type.endsWith("ADD")); } catch (IllegalArgumentException ignored) { }
            }
            default -> { }
        }
        return true;
    }
    private void erase(Map<String, Object> row) { deleteFiles(row); update(row, r -> { r.put("text", ""); r.put("attachments", List.of()); r.put("reactions", Map.of()); r.put("deleted", true); r.put("pinned", false); }); }

    Object operation(String sender, String me, String actor, boolean manage, Map<String, Object> body) throws Exception {
        Map<String, Object> row = row(AdminActivityLog.number(body.get("id"))); String op = String.valueOf(body.get("operation")), message = String.valueOf(row.getOrDefault("discord", ""));
        if (Boolean.TRUE.equals(row.get("deleted"))) throw new IllegalArgumentException("Diese Nachricht wurde gelöscht.");
        boolean mine = me.equals(row.get("by")); DiscordBotManager bot = plugin.discordRelay(); boolean remote = bot != null && discordEnabled() && message.matches("[0-9]{15,22}");
        String base = "/channels/" + channel() + "/messages/" + message;
        switch (op) {
            case "react" -> {
                String emoji = String.valueOf(body.get("emoji")); if (!emoji(emoji)) throw new IllegalArgumentException("Ein einzelnes Emoji wählen.");
                boolean on = react(row, emoji, sender, null);
                // Discord shows app reactions once under the bot; the names stay visible in app and web.
                if (remote && (on || !reactions(row).containsKey(emoji))) discord(bot, on ? "PUT" : "DELETE", base + "/reactions/" + java.net.URLEncoder.encode(emoji, StandardCharsets.UTF_8) + "/@me", null);
            }
            case "edit" -> {
                if (!mine) throw new AppApiManager.ApiError(403, "Nur eigene Nachrichten können bearbeitet werden.");
                String text = String.valueOf(body.getOrDefault("text", "")).replace("\r", "").trim();
                if (text.isBlank() || text.length() > MAX_TEXT || text.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n')) throw new IllegalArgumentException("Nachricht: 1–" + MAX_TEXT + " Zeichen ohne Steuerzeichen");
                update(row, r -> { r.put("text", text); r.put("edited", System.currentTimeMillis()); });
                if (remote) {
                    String safe = text.replace("@everyone", "@\u200beveryone").replace("@here", "@\u200bhere"); Map<String, Object> none = SimplexAdminSuite.appMap("parse", List.of());
                    if (Boolean.TRUE.equals(row.get("hook")) && !hook.getProperty("id", "").isBlank()) discord(bot, "PATCH", "/webhooks/" + hook.getProperty("id") + "/" + hook.getProperty("token") + "/messages/" + message, SimplexAdminSuite.appMap("content", clip(safe, 1990), "allowed_mentions", none));
                    else discord(bot, "PATCH", base, SimplexAdminSuite.appMap("embeds", List.of(SimplexAdminSuite.appMap("author", SimplexAdminSuite.appMap("name", clip(String.valueOf(row.get("author")), 250)), "description", clip(safe, 3900), "color", 0x14B8A6)), "allowed_mentions", none));
                }
            }
            case "delete" -> {
                if (!mine && !manage) throw new AppApiManager.ApiError(403, "Fremde Nachrichten löschen benötigt das Recht " + MANAGE + ".");
                erase(row); if (remote) discord(bot, "DELETE", base, null);
                plugin.expansionAudit(actor, null, "Staff-Chat", "Nachricht von " + row.get("author") + " gelöscht");
            }
            case "pin" -> {
                if (!manage) throw new AppApiManager.ApiError(403, "Anpinnen benötigt das Recht " + MANAGE + ".");
                boolean on = !Boolean.TRUE.equals(row.get("pinned")); update(row, r -> r.put("pinned", on));
                if (remote) discord(bot, on ? "PUT" : "DELETE", "/channels/" + channel() + "/pins/" + message, null);
            }
            default -> throw new IllegalArgumentException("Unbekannte Staff-Chat-Aktion.");
        }
        return SimplexAdminSuite.appMap("ok", true, "item", row);
    }
    private void discord(DiscordBotManager bot, String method, String path, Map<String, Object> body) {
        bot.ticketJob(() -> { try { HttpResponse<String> r = bot.ticketHttp(method, path, body == null ? "" : DiscordBotManager.Json.stringify(body)); if (r.statusCode() / 100 != 2 && r.statusCode() != 404) lastError = "Discord: HTTP " + r.statusCode() + " " + DiscordDiagnostics.detail(r.body(), ""); } catch (Exception e) { lastError = "Discord: " + e.getClass().getSimpleName(); } });
    }

    /** App message (text and optional attachment) in the sender's name. */
    Object fromApp(String sender, String text, List<Map<String, Object>> attachments, List<String> pings, String auditActor) { return fromApp(sender, text, attachments, pings, auditActor, "", 0); }
    Object fromApp(String sender, String text, List<Map<String, Object>> attachments, List<String> pings, String auditActor, String me, long replyTo) {
        String clean = text == null ? "" : text.replace("\r", "").trim();
        if (clean.length() > MAX_TEXT || clean.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n')) throw new IllegalArgumentException("Nachricht: maximal " + MAX_TEXT + " Zeichen ohne Steuerzeichen");
        if (clean.isBlank() && (attachments == null || attachments.isEmpty())) throw new IllegalArgumentException("Nachricht oder Datei fehlt");
        List<String> ids = new ArrayList<>(); List<String> names = new ArrayList<>();
        synchronized (this) {
            for (String ping : pings == null ? List.<String>of() : pings) {
                if (ping.equals("all")) { ids.addAll(members.keySet()); names.add("alle"); }
                else if (members.containsKey(ping)) { ids.add(ping); names.add(members.get(ping)); }
            }
        }
        List<String> unique = new ArrayList<>(new LinkedHashSet<>(ids));
        Map<String, Object> origin = replyTo <= 0 ? null : row(replyTo);
        Map<String, Object> row = add(sender, "", "app", clean, attachments, names);
        if (!me.isEmpty() || origin != null) update(row, r -> { r.put("by", me); reply(r, origin); });
        forward(row, avatar(sender), unique.size() > 50 ? unique.subList(0, 50) : unique);
        Bukkit.getScheduler().runTask(plugin, () -> { ingame(sender, "App", clean, attachments == null ? List.of() : attachments); plugin.suiteAudit(auditActor, "Staff-Chat", clip(clean, 200)); });
        return SimplexAdminSuite.appMap("ok", true, "id", row.get("id"));
    }

    private String avatar(String name) {
        try { for (var p : plugin.expansionProfiles()) if (p.displayName().equalsIgnoreCase(name)) return "https://mc-heads.net/avatar/" + p.uniqueId() + "/128"; } catch (RuntimeException ignored) { }
        return null;
    }

    /** Admins online see app/Discord staff messages like in-game staff messages; the staff menu keeps a copy. */
    private void ingame(String author, String via, String text, List<Map<String, Object>> attachments) {
        StringBuilder line = new StringBuilder(text == null ? "" : SimplexAdminSuite.stripFormatting(text));
        for (Map<String, Object> a : attachments) line.append(line.length() == 0 ? "" : " ").append(Boolean.TRUE.equals(a.get("audio")) ? "[Sprachnachricht]" : Boolean.TRUE.equals(a.get("image")) ? "[Bild]" : "[Datei " + a.get("name") + "]");
        String formatted = plugin.prefix() + plugin.color("&6[Staff] &e" + author + " &8(" + via + ")&7: &f") + line;
        notifyInGame(formatted);
        plugin.staffMirror(author, line.toString());
    }

    // ------------------------------------------------------------------ outbound

    private void forward(Map<String, Object> row, String avatar, List<String> pings) {
        DiscordBotManager bot = plugin.discordRelay();
        if (!discordEnabled() || bot == null) return;
        bot.ticketJob(() -> {
            try {
                String author = String.valueOf(row.get("author"));
                String text = String.valueOf(row.get("text")).replace("@everyone", "@​everyone").replace("@here", "@​here");
                String content = (pings.isEmpty() ? "" : String.join(" ", pings.stream().map(id -> "<@" + id + ">").toList()) + (text.isBlank() ? "" : "\n")) + (row.get("replyText") == null ? "" : "> **" + row.get("replyAuthor") + "** " + String.valueOf(row.get("replyText")).replace("@", "@\u200b") + "\n") + text;
                Map<String, Object> allowed = SimplexAdminSuite.appMap("parse", List.of(), "users", pings);
                List<Object[]> upload = new ArrayList<>(); List<Object> meta = new ArrayList<>();
                if (row.get("attachments") instanceof List<?> list) for (Object o : list) if (o instanceof Map<?, ?> a) {
                    byte[] data = Files.readAllBytes(attachmentFile(String.valueOf(a.get("id"))));
                    String name = String.valueOf(a.get("name")).replaceAll("[^A-Za-z0-9._-]", "_");
                    meta.add(SimplexAdminSuite.appMap("id", upload.size(), "filename", name)); upload.add(new Object[]{name, String.valueOf(a.get("type")), data});
                }
                String[] webhook = webhook(bot);
                HttpResponse<String> response;
                if (webhook != null) {
                    String via = "ingame".equals(row.get("source")) ? " · Minecraft" : "";
                    Map<String, Object> payload = SimplexAdminSuite.appMap("username", clip(author + via, 80), "content", clip(content, 1990), "allowed_mentions", allowed);
                    if (avatar != null) payload.put("avatar_url", avatar);
                    if (!meta.isEmpty()) payload.put("attachments", meta);
                    String path = "/webhooks/" + webhook[0] + "/" + webhook[1] + "?wait=true";
                    response = upload.isEmpty() ? bot.ticketHttp("POST", path, DiscordBotManager.Json.stringify(payload)) : bot.ticketMultipart(path, DiscordBotManager.Json.stringify(payload), upload);
                    if (response.statusCode() == 404 || response.statusCode() == 401) { synchronized (this) { hook.clear(); saveHook(); } webhook = null; }
                } else response = null;
                if (webhook == null) {
                    Map<String, Object> embed = SimplexAdminSuite.appMap("author", SimplexAdminSuite.appMap("name", clip(author, 250)), "description", clip(text.isBlank() ? " " : text, 3900), "color", 0x14B8A6, "timestamp", java.time.Instant.ofEpochMilli(AdminActivityLog.number(row.get("at"))).toString());
                    if (avatar != null) { @SuppressWarnings("unchecked") Map<String, Object> head = (Map<String, Object>) embed.get("author"); head.put("icon_url", avatar); }
                    Map<String, Object> payload = SimplexAdminSuite.appMap("embeds", List.of(embed), "allowed_mentions", allowed);
                    if (!pings.isEmpty()) payload.put("content", String.join(" ", pings.stream().map(id -> "<@" + id + ">").toList()));
                    if (!meta.isEmpty()) payload.put("attachments", meta);
                    String path = "/channels/" + channel() + "/messages";
                    response = upload.isEmpty() ? bot.ticketHttp("POST", path, DiscordBotManager.Json.stringify(payload)) : bot.ticketMultipart(path, DiscordBotManager.Json.stringify(payload), upload);
                }
                boolean viaHook = webhook != null;
                if (response.statusCode() / 100 == 2 && DiscordBotManager.Json.parse(response.body()) instanceof Map<?, ?> sent && sent.get("id") != null) update(row, r -> { r.put("discord", String.valueOf(sent.get("id"))); r.put("hook", viaHook); });
                lastError = response.statusCode() / 100 == 2 ? "" : "Discord: HTTP " + response.statusCode() + " " + DiscordDiagnostics.detail(response.body(), "");
            } catch (Exception e) { lastError = "Discord: " + e.getClass().getSimpleName(); }
        });
    }

    /** Lazily created channel webhook (needs „Webhooks verwalten“). Returns {id, token} or null for the embed fallback. */
    private synchronized String[] webhook(DiscordBotManager bot) {
        if (!plugin.getConfig().getBoolean("staff-chat.use-webhook", true)) return null;
        String ch = channel();
        if (ch.equals(hook.getProperty("channel")) && hook.getProperty("id", "").matches("[0-9]{15,22}")) return new String[]{hook.getProperty("id"), hook.getProperty("token")};
        if (System.currentTimeMillis() - AdminActivityLog.number(hook.getProperty("failed", "0")) < 3_600_000L && ch.equals(hook.getProperty("failedChannel"))) return null;
        try {
            HttpResponse<String> r = bot.ticketHttp("POST", "/channels/" + ch + "/webhooks", DiscordBotManager.Json.stringify(SimplexAdminSuite.appMap("name", "Simplex Staff-Chat")));
            if (r.statusCode() / 100 == 2 && DiscordBotManager.Json.parse(r.body()) instanceof Map<?, ?> m && m.get("token") != null) {
                hook.clear(); hook.setProperty("channel", ch); hook.setProperty("id", String.valueOf(m.get("id"))); hook.setProperty("token", String.valueOf(m.get("token"))); saveHook();
                return new String[]{hook.getProperty("id"), hook.getProperty("token")};
            }
        } catch (Exception ignored) { }
        hook.clear(); hook.setProperty("failed", Long.toString(System.currentTimeMillis())); hook.setProperty("failedChannel", ch); saveHook();
        return null;
    }
    private void saveHook() { try { AtomicState.save(secrets, hook, "Private Discord webhook for the staff chat. Do not share."); AppApiSecurity.protect(secrets); } catch (IOException ignored) { } }

    /** Linked Discord accounts of in-game staff become mention targets as well. */
    void refreshMembers(Collection<UUID> staff) {
        if (plugin.accountLinks == null) return;
        for (UUID id : staff) { var link = plugin.accountLinks.store.byMinecraft(id); if (link != null) member(link.discord(), link.name()); }
        persist();
    }

    static String clip(String value, int max) { String s = value == null ? "" : value; return s.length() > max ? s.substring(0, max) : s; }
}
