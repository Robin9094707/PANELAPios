package eu.simplexsmp.adminsuite;

import com.sun.net.httpserver.HttpExchange;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 10.30.0: App-/Web-API für Anti-Spam & Link-Filter.
 *
 * GET  /v1/anti-spam              Einstellungen, eigene Muster, Protokoll (?log=1..500)
 * POST /v1/anti-spam              operation = settings | rule-add | rule-update | rule-delete | clear-log
 * POST /v1/anti-spam/test         {message} → bereinigter Text, Skelett, Funde mit Begründung (nichts wird gespeichert)
 */
final class AntiSpamApi {
    private AntiSpamApi() { }

    static final String VIEW = SimplexAdminSuite.AntiSpamManager.VIEW;
    static final String MANAGE = SimplexAdminSuite.AntiSpamManager.MANAGE;

    static boolean route(SimplexAdminSuite plugin, AppApiManager api, HttpExchange x, AppApiSecurity.Key key, String path, String method, long rev) throws Exception {
        if (!path.equals("/v1/anti-spam") && !path.equals("/v1/anti-spam/test")) return false;
        api.requirePermission(key, VIEW);
        SimplexAdminSuite.AntiSpamManager spam = plugin.antiSpam;
        if (spam == null) throw new AppApiManager.ApiError(503, "Anti-Spam ist noch nicht bereit");
        boolean manage = api.allows(key, MANAGE) && AppApiSecurity.permitted(key, "manage");
        if (path.equals("/v1/anti-spam/test")) {
            if (!method.equals("POST")) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
            Map<String, Object> body = AppApiManager.body(x, 8192);
            Object message = body.get("message");
            if (!(message instanceof String text)) throw new IllegalArgumentException("message fehlt");
            AppApiManager.send(x, 200, api.onMain(rev, () -> spam.test(text)));
            return true;
        }
        if (method.equals("GET")) {
            int limit = 100;
            try { limit = Integer.parseInt(AppApiManager.query(x.getRequestURI()).getOrDefault("log", "100")); } catch (NumberFormatException ignored) { }
            int logLimit = limit;
            Map<String, Object> data = new LinkedHashMap<>(api.onMain(rev, () -> spam.status(logLimit)));
            data.put("manage", manage);
            AppApiManager.send(x, 200, data);
            return true;
        }
        if (!method.equals("POST")) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
        if (!manage) throw new AppApiManager.ApiError(403, "Anti-Spam verwalten benötigt " + MANAGE);
        Map<String, Object> body = AppApiManager.body(x, 65536);
        String actor = api.actorName(key);
        Map<String, Object> data = new LinkedHashMap<>(api.onMain(rev, () -> spam.apply(actor, body)));
        data.put("manage", true);
        AppApiManager.send(x, 200, data);
        return true;
    }
}
