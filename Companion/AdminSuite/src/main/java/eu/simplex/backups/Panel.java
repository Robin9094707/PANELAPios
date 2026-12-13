package eu.simplex.backups;

import static eu.simplex.backups.Settings.*;
import com.google.gson.*;
import java.util.*;
import java.nio.file.*;
import java.io.*;
import java.security.*;
import java.nio.charset.StandardCharsets;

final class Panel {
  private final SimplexBackups app;
  Panel(SimplexBackups app) { this.app = app; }
  private static final Set<String> secret = Set.of("password","passphrase","discord");
  private static final Set<String> flags = Set.of("enabled","worlds","sounds","actionBar","bossBar","rehashAll");
  private static final Map<String,String> limits = Map.ofEntries(
      Map.entry("intervalMinutes","1-10080"),Map.entry("fullHours","1-8760"),
      Map.entry("keepDays","1-3650"),Map.entry("readMiBps","0-4096"),
      Map.entry("packMiB","1-128"),Map.entry("shutdownWaitSeconds","0-120"),
      Map.entry("port","1-65535"),Map.entry("maintenancePort","0-65535"),
      Map.entry("restoreCountdown","3-300"));
  private static final Path drive = DATA.resolve("drive.json"), web = DATA.resolve("drive-web.json");
  private String state="", verifier="", callback="";
  private long expires;
  volatile boolean exchanging;

  private Map<String,String> config() throws Exception {
    Properties defaults = new Properties();
    try(var stream = Panel.class.getResourceAsStream("/backup.properties")) { defaults.load(stream); }
    Map<String,String> fields = new TreeMap<>();
    for(String key:defaults.stringPropertyNames())
      if(!secret.contains(key)) fields.put(key,app.settings.get(key,defaults.getProperty(key)));
    return fields;
  }

  private void save(Map<String,Object> input) throws Exception {
    var values = config();
    var changes = new LinkedHashMap<String,String>();
    for(var e:input.entrySet()) {
      String k=e.getKey(), v=e.getValue().toString().strip();
      if(!values.containsKey(k) && !secret.contains(k)) throw new IOException("Unbekanntes Feld");
      if(v.length()>4096 || v.chars().anyMatch(Character::isISOControl)) throw new IOException(k);
      if(flags.contains(k) && !Set.of("true","false").contains(v)) throw new IOException(k);
      if(k.equals("backend") && !Set.of("drive","mount","sftp").contains(v)) throw new IOException(k);
      if(k.equals("vault") && !v.matches("[a-zA-Z0-9_-]{1,80}")) throw new IOException(k);
      if(limits.containsKey(k)) {
        String[] range=limits.get(k).split("-");
        if(!v.matches("[0-9]{1,6}") || Integer.parseInt(v)<Integer.parseInt(range[0]) ||
            Integer.parseInt(v)>Integer.parseInt(range[1])) throw new IOException(k+" ("+limits.get(k)+")");
      }
      if(k.equals("include") && !v.isBlank())
        Engine.validateRoots(Arrays.stream(v.split(",")).map(String::strip).toList());
      changes.put(k,v);
    }
    Path file=DATA.resolve("backup.properties"), priv=DATA.resolve("private.properties");
    Properties overrides=new Properties(), properties=new Properties();
    if(Files.exists(priv)) try(var r=Files.newBufferedReader(priv)){ overrides.load(r); }
    try(var r=Files.newBufferedReader(file)){ properties.load(r); }
    for(var e:changes.entrySet()) {
      String k=e.getKey();
      if(secret.contains(k)||overrides.containsKey(k)) overrides.setProperty(k,e.getValue());
      else properties.setProperty(k,e.getValue());
    }
    if(!overrides.isEmpty()) write(priv,overrides);
    write(file,properties);
    app.configure();
  }

  static void write(Path path, Properties p) throws IOException {
    var w=new StringWriter();
    p.store(w,"Simplex Backups");
    atomic(path,w.toString());
  }

  private String connect(String client,String redirect) throws Exception {
    if(!redirect.startsWith("https://")) throw new IOException("HTTPS-Adresse einrichten");
    JsonObject credentials=JsonParser.parseString(client.isBlank()?read("drive-web.json"):client)
        .getAsJsonObject().getAsJsonObject("web");
    if(credentials==null || !credentials.getAsJsonArray("redirect_uris").contains(new JsonPrimitive(redirect)))
      throw new IOException("Google Web-Client mit passender Weiterleitungsadresse erforderlich");
    String id=credentials.get("client_id").getAsString();
    if(credentials.get("client_secret").getAsString().isBlank()) throw new IOException("Google Client");
    atomic(web,JSON.toJson(Map.of("web",credentials)));
    atomic(DATA.resolve("drive-redirect.txt"),redirect);
    callback=redirect;
    state=UUID.randomUUID().toString();
    expires=System.currentTimeMillis()+600000;
    byte[] bytes=new byte[48]; new SecureRandom().nextBytes(bytes);
    verifier=Drive.base(bytes);
    String challenge=Drive.base(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.UTF_8)));
    return "https://accounts.google.com/o/oauth2/v2/auth?"+Drive.form(Map.of(
      "client_id",id,"redirect_uri",redirect,"response_type","code","scope","https://www.googleapis.com/auth/drive.file",
      "access_type","offline","prompt","consent","state",state,"code_challenge",challenge,"code_challenge_method","S256"));
  }

  private void finish(String nonce,String code) throws Exception {
    if(state.isEmpty() || !state.equals(nonce) || System.currentTimeMillis()>expires || code.isEmpty())
      throw new IOException("Anmeldung abgelaufen");
    state="";
    var client=JsonParser.parseString(read("drive-web.json")).getAsJsonObject().getAsJsonObject("web");
    String id=client.get("client_id").getAsString(), key=client.get("client_secret").getAsString();
    var params=Map.of("client_id",id,"client_secret",key,"redirect_uri",callback,"code",code,
        "code_verifier",verifier,"grant_type","authorization_code");
    exchanging=true;
    app.status="Google Drive wird verbunden …";
    app.worker.execute(()->{
      try {
        var token=Drive.token(params);
        String refresh=token.get("refresh_token").getAsString();
        synchronized(this) {
          if(app.closing || app.busy.get()) throw new IOException();
          atomic(drive,JSON.toJson(Map.of("client_id",id,"client_secret",key,"refresh_token",refresh)));
          app.history=List.of(); app.scheduleLoaded=false;
          app.status="Google Drive verbunden • Verbindung testen";
        }
      } catch(Exception failure) { app.status="Google-Anmeldung fehlgeschlagen. Erneut verbinden."; }
      finally { synchronized(this){ exchanging=false; } }
    });
  }

  synchronized Map<String,Object> call(Map<String,Object> in,String redirect) throws Exception {
    if(app.settings==null) throw new IOException("Backup-Konfiguration prüfen und Server neu starten.");
    String op=Objects.toString(in.get("operation"),"status"),id=Objects.toString(in.get("id"),"");
    String url="";
    if(!op.equals("status")) {
      if(app.closing || app.blocked || exchanging) throw new IOException("Wartung aktiv");
      if(op.equals("cancel")) {
        if(!app.busy.get() || !app.job.equals("restore") || !app.transfer.cancel()) throw new IOException("Abbruch nicht möglich");
      } else {
        if(app.busy.get()) throw new IOException("Auftrag aktiv");
        switch(op) {
          case "save" -> {
            if(!(in.get("settings") instanceof Map<?,?> m)) throw new IOException("Einstellungen fehlen");
            var input=new HashMap<String,Object>();
            m.forEach((k,v)->input.put(k.toString(),v));
            save(input);
          }
          case "connect" -> url=connect(Objects.toString(in.get("client"),""),redirect);
          case "callback" -> finish(Objects.toString(in.get("state"),""),Objects.toString(in.get("code"),""));
          case "disconnect" -> {
            if(!"disconnect".equals(in.get("confirm"))) throw new IOException("Bestätigung fehlt");
            state=""; Files.deleteIfExists(drive); app.configure();
          }
          case "import" -> {
            var auth=JsonParser.parseString(in.get("client").toString()).getAsJsonObject();
            for(String k:List.of("client_id","client_secret","refresh_token"))
              if(auth.get(k).getAsString().isBlank()) throw new IOException("drive.json");
            state=""; atomic(drive,JSON.toJson(auth)); app.configure();
          }
          case "test","full","now","delete","verify","restore" -> {
            if(Set.of("delete","verify","restore").contains(op)) Engine.resolve(app.history,id);
            if(Set.of("delete","restore").contains(op) && !(op+":"+id).equals(in.get("confirm")))
              throw new IOException("Bestätigung fehlt");
            if(!app.start(op,id)) throw new IOException("Auftrag abgelehnt");
          }
          default -> throw new IOException("Unbekannter Auftrag");
        }
      }
    }
    var out=new LinkedHashMap<String,Object>();
    out.put("settings",config()); out.put("ranges",limits);
    out.put("drive",Files.isRegularFile(drive)); out.put("webClient",Files.isRegularFile(web));
    out.put("redirect",redirect); out.put("url",url);
    out.put("prepared",app.prepared); out.put("busy",app.busy.get()||exchanging);
    out.put("detail",app.current(true)); out.put("last",app.last);
    out.put("job",app.busy.get()?app.job:""); out.put("target",app.target);
    out.put("cancel",app.busy.get()&&app.job.equals("restore")&&!app.transfer.sealed&&!app.transfer.cancelled);
    out.put("loaded",app.scheduleLoaded);
    out.put("snapshots",app.history.stream().map(n->n.substring(0,13)).toList());
    return out;
  }
}
