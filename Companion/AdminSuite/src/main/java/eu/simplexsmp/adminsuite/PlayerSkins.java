package eu.simplexsmp.adminsuite;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.sun.net.httpserver.HttpExchange;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.profile.PlayerTextures;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;

/**
 * 10.28.0: aktueller Skin eines Spielers für die App (Live-Skin im Profil). Java-Skins und – über Geyser hochgeladen –
 * Bedrock-Skins liegen bei textures.minecraft.net; die Suite lädt das PNG einmal, prüft es und speichert es zwischen.
 * Nur die Textur-ID (Hex) wird angefragt, nie eine beliebige Adresse.
 */
final class PlayerSkins {
    static final String FEATURE = "player-skin-v1";
    private static final int MAX_BYTES = 64 * 1024;
    private final SimplexAdminSuite plugin;
    private final Path folder;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).followRedirects(HttpClient.Redirect.NEVER).build();

    PlayerSkins(SimplexAdminSuite plugin) {
        this.plugin = plugin;
        this.folder = plugin.getDataFolder().toPath().resolve("skins");
    }

    record Info(String texture, boolean slim, boolean online, boolean bedrock) { }

    Info info(UUID id) {
        Player p = Bukkit.getPlayer(id);
        String texture = "";
        boolean slim = false;
        if (p != null) {
            try {
                PlayerProfile profile = p.getPlayerProfile();
                PlayerTextures textures = profile.getTextures();
                URL skin = textures.getSkin();
                texture = IdentitySignals.textureId(skin == null ? null : skin.toString());
                slim = textures.getSkinModel() == PlayerTextures.SkinModel.SLIM;
            } catch (Throwable ignored) { }
        }
        if (texture.isEmpty() && plugin.identitySignals != null) texture = plugin.identitySignals.lastTexture(id);
        return new Info(texture, slim, p != null, p != null && plugin.isBedrockClient(p));
    }

    byte[] image(String texture) throws IOException, InterruptedException {
        if (!texture.matches("[0-9a-f]{32,80}")) throw new AppApiManager.ApiError(400, "Ungültige Textur");
        Path file = folder.resolve(texture + ".png");
        if (Files.isRegularFile(file)) return Files.readAllBytes(file);
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://textures.minecraft.net/texture/" + texture)).timeout(Duration.ofSeconds(8))
                .header("User-Agent", "SimplexAdminSuite").GET().build();
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        byte[] body = response.body();
        if (response.statusCode() != 200 || body.length > MAX_BYTES || body.length < 8 || (body[0] & 0xff) != 0x89 || body[1] != 'P' || body[2] != 'N' || body[3] != 'G')
            throw new AppApiManager.ApiError(502, "Skin konnte nicht geladen werden.");
        Files.createDirectories(folder);
        Path tmp = folder.resolve(texture + ".tmp");
        Files.write(tmp, body);
        Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return body;
    }

    boolean route(AppApiManager api, HttpExchange x, AppApiSecurity.Key key, String path, String method, long rev) throws Exception {
        if (!path.equals("/v1/player-skin") && !path.equals("/v1/player-skin/image")) return false;
        api.requirePermission(key, "data.profile");
        if (!method.equals("GET")) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
        Map<String, String> q = AppApiManager.query(x.getRequestURI());
        UUID id;
        try { id = UUID.fromString(q.getOrDefault("player", "")); } catch (IllegalArgumentException e) { throw new AppApiManager.ApiError(400, "Spieler-UUID fehlt"); }
        Info info = api.onMain(rev, () -> info(id));
        if (path.equals("/v1/player-skin")) {
            AppApiManager.send(x, 200, SimplexAdminSuite.appMap("feature", FEATURE, "texture", info.texture(), "slim", info.slim(), "online", info.online(), "bedrock", info.bedrock()));
            return true;
        }
        if (info.texture().isEmpty()) throw new AppApiManager.ApiError(404, "Kein Skin bekannt – Standard-Skin.");
        byte[] png = image(info.texture());
        x.getResponseHeaders().set("Content-Type", "image/png");
        x.getResponseHeaders().set("Cache-Control", "private, max-age=300");
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        x.getResponseHeaders().set("X-Skin-Model", info.slim() ? "slim" : "classic");
        x.sendResponseHeaders(200, png.length);
        try (OutputStream out = x.getResponseBody()) { out.write(png); }
        return true;
    }
}
