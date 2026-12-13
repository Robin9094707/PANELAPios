package eu.simplex.backups;

import static eu.simplex.backups.Settings.*;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

final class Drive implements Store {
  static final String FILES = "https://www.googleapis.com/drive/v3/files",
      TOKEN = "https://oauth2.googleapis.com/token";
  static final HttpClient HTTP =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

  static String enc(String x) {
    return URLEncoder.encode(x, UTF_8);
  }

  static String form(Map<String, String> p) {
    var j = new StringJoiner("&");
    p.forEach((k, v) -> j.add(k + "=" + enc(v)));
    return j.toString();
  }

  static HttpRequest.Builder request(String url) {
    return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(8));
  }

  static <T> HttpResponse<T> send(HttpRequest.Builder b, HttpResponse.BodyHandler<T> handler)
      throws Exception {
    var r = HTTP.send(b.build(), handler);
    if (r.statusCode() / 100 != 2) {
      if (r.body() instanceof InputStream in) in.close();
      throw new IOException("Google HTTP " + r.statusCode() + " (" + r.request().method() + ")");
    }
    return r;
  }

  static JsonObject json(HttpRequest.Builder b) throws Exception {
    return JsonParser.parseString(send(b, HttpResponse.BodyHandlers.ofString()).body())
        .getAsJsonObject();
  }

  static JsonObject token(Map<String, String> p) throws Exception {
    return json(
        request(TOKEN)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form(p))));
  }

  static String base(byte[] b) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
  }

  static void link(Path client) throws Exception {
    var app =
        JsonParser.parseString(Files.readString(client))
            .getAsJsonObject()
            .getAsJsonObject("installed");
    String id = app.get("client_id").getAsString(), secret = app.get("client_secret").getAsString();
    String state = UUID.randomUUID().toString();
    byte[] random = new byte[48];
    new SecureRandom().nextBytes(random);
    String verifier = base(random),
        challenge = base(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(UTF_8)));
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    String redirect = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    var code = new CompletableFuture<String>();
    server.createContext(
        "/",
        x -> {
          try (x) {
            Map<String, String> query = new HashMap<>();
            for (var kv : Objects.toString(x.getRequestURI().getRawQuery(), "").split("&")) {
              var pair = kv.split("=", 2);
              if (pair.length == 2) query.put(pair[0], URLDecoder.decode(pair[1], UTF_8));
            }
            boolean ok = state.equals(query.get("state")) && query.containsKey("code");
            x.sendResponseHeaders(ok ? 200 : 400, 0);
            x.getResponseBody()
                .write(
                    (ok ? "Simplex Backups - return to terminal." : "Invalid response")
                        .getBytes(UTF_8));
            if (ok) code.complete(query.get("code"));
          }
        });
    server.start();
    try {
      System.out.println(
          "Open on THIS computer / Auf diesem Rechner öffnen:\n"
              + "https://accounts.google.com/o/oauth2/v2/auth?"
              + form(
                  Map.of(
                      "client_id",
                      id,
                      "redirect_uri",
                      redirect,
                      "response_type",
                      "code",
                      "scope",
                      "https://www.googleapis.com/auth/drive.file",
                      "access_type",
                      "offline",
                      "prompt",
                      "consent",
                      "state",
                      state,
                      "code_challenge",
                      challenge,
                      "code_challenge_method",
                      "S256")));
      var t =
          token(
              Map.of(
                  "client_id",
                  id,
                  "client_secret",
                  secret,
                  "code",
                  code.get(5, TimeUnit.MINUTES),
                  "code_verifier",
                  verifier,
                  "redirect_uri",
                  redirect,
                  "grant_type",
                  "authorization_code"));
      if (!t.has("refresh_token")) throw new IOException("No refresh token");
      Path file = Path.of("drive.json").toAbsolutePath();
      atomic(
          file,
          JSON.toJson(
              Map.of(
                  "client_id",
                  id,
                  "client_secret",
                  secret,
                  "refresh_token",
                  t.get("refresh_token").getAsString())));
      System.out.println("OK — " + file);
    } finally {
      server.stop(0);
    }
  }

  final Map<String, String> ids = new HashMap<>();
  final Map<String, Long> sizes = new HashMap<>();

  public long length(String n) {
    return sizes.getOrDefault(n, -1L);
  }

  final JsonObject auth;
  String access, folder;
  long expiry;

  HttpRequest.Builder api(String url) throws Exception {
    if (System.currentTimeMillis() >= expiry) {
      var t =
          token(
              Map.of(
                  "client_id",
                  auth.get("client_id").getAsString(),
                  "client_secret",
                  auth.get("client_secret").getAsString(),
                  "refresh_token",
                  auth.get("refresh_token").getAsString(),
                  "grant_type",
                  "refresh_token"));
      access = t.get("access_token").getAsString();
      expiry = System.currentTimeMillis() + (t.get("expires_in").getAsLong() - 120) * 1000;
    }
    return request(url).header("Authorization", "Bearer " + access);
  }

  HttpRequest.Builder post(String url, Map<String, Object> body) throws Exception {
    return api(url)
        .header("Content-Type", "application/json; charset=UTF-8")
        .POST(HttpRequest.BodyPublishers.ofString(JSON.toJson(body)));
  }

  Drive(Settings s) throws Exception {
    if (!Files.exists(DATA.resolve("drive.json"))) throw new IOException("Missing drive.json");
    auth = JsonParser.parseString(Settings.read("drive.json")).getAsJsonObject();
    String name = s.get("vault", "SimplexSuiteBackups");
    if (!name.matches("[a-zA-Z0-9_-]{1,80}")) throw new IOException("Invalid vault");
    var folders =
        list(
            "name='"
                + name
                + "' and mimeType='application/vnd.google-apps.folder' and 'root' in parents");
    folder =
        folders.isEmpty()
            ? json(post(
                    FILES, Map.of("name", name, "mimeType", "application/vnd.google-apps.folder")))
                .get("id")
                .getAsString()
            : folders.get(name);
    ids.putAll(list("'" + folder + "' in parents"));
  }

  Map<String, String> list(String query) throws Exception {
    var map = new HashMap<String, String>();
    String next = "";
    do {
      var result =
          json(
              api(
                  FILES
                      + "?pageSize=1000&fields=nextPageToken,incompleteSearch,files(id,name,size)&q="
                      + enc("trashed=false and " + query)
                      + next));
      if (result.has("incompleteSearch") && result.get("incompleteSearch").getAsBoolean())
        throw new IOException("Incomplete Drive listing");
      for (var item : result.getAsJsonArray("files")) {
        var f = item.getAsJsonObject();
        if (f.has("size")) sizes.put(f.get("name").getAsString(), f.get("size").getAsLong());
        if (map.put(f.get("name").getAsString(), f.get("id").getAsString()) != null)
          throw new IOException("Duplicate Drive name");
      }
      next =
          result.has("nextPageToken")
              ? "&pageToken=" + enc(result.get("nextPageToken").getAsString())
              : "";
    } while (!next.isEmpty());
    return map;
  }

  public Set<String> names() {
    return ids.keySet();
  }

  public InputStream read(String name) throws Exception {
    return send(
            api(FILES + "/" + ids.get(name) + "?alt=media"),
            HttpResponse.BodyHandlers.ofInputStream())
        .body();
  }

  public void put(String name, Path file) throws Exception {
    var start =
        send(
            post(
                    "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id,sha256Checksum,size",
                    Map.of("name", name, "parents", List.of(folder)))
                .header("X-Upload-Content-Type", "application/octet-stream"),
            HttpResponse.BodyHandlers.discarding());
    String url = start.headers().firstValue("location").orElseThrow();
    URI uri = URI.create(url);
    if (!"https".equals(uri.getScheme()) || !uri.getHost().endsWith(".googleapis.com"))
      throw new IOException("Invalid upload host");
    var f =
        json(
            api(url)
                .header("Content-Type", "application/octet-stream")
                .PUT(HttpRequest.BodyPublishers.ofFile(file)));
    ids.put(name, f.get("id").getAsString());
    if (!f.has("sha256Checksum")) check(name, file);
    else if (!Engine.hash(file).equals(f.get("sha256Checksum").getAsString()))
      throw new IOException("Drive checksum failed");
  }

  public void delete(String name) throws Exception {
    send(api(FILES + "/" + ids.get(name)).DELETE(), HttpResponse.BodyHandlers.discarding());
    ids.remove(name);
  }
}
