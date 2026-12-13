package eu.simplex.backups;

import com.sun.net.httpserver.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import javax.net.ssl.*;
import static eu.simplex.backups.Settings.*;

// No session processing before Paper. Only publish a fixed phase and percentage.
final class BootStatus implements AutoCloseable {
  private HttpServer server;
  private static volatile String phase="Wiederherstellung vorbereiten";
  private static volatile int percent=-1;
  static void show(String name,int progress) {
    phase=name;
    percent=progress;
  }
  static void restore(String line) {
    if(line.startsWith("Verify ")) {
      var m=java.util.regex.Pattern.compile("(\\d{1,3})%").matcher(line);
      show(line.startsWith("Verify active")?"Aktive Dateien prüfen":"Sicherung prüfen",m.find()?Integer.parseInt(m.group(1)):-1);
    } else if(line.startsWith("Restore • Switching")) show("Ordner wechseln",-1);
  }
  BootStatus(boolean enabled) {
    if(!enabled || !Files.isRegularFile(DATA.resolve("monitor.properties"))) return;
    try {
      Properties p=new Properties();
      try(var r=Files.newBufferedReader(DATA.resolve("monitor.properties"))){p.load(r);}
      var address=new InetSocketAddress(InetAddress.getByName(p.getProperty("bind")),Integer.parseInt(p.getProperty("port")));
      if("proxy".equals(p.getProperty("transport")) && address.getAddress().isLoopbackAddress())
        server=HttpServer.create(address,8);
      else {
        Path dir=ROOT.resolve("plugins/SimplexAdminSuite/app-api");
        char[] pass=Files.readString(dir.resolve("tls-password.txt")).trim().toCharArray();
        var ks=KeyStore.getInstance("PKCS12");
        try(var in=Files.newInputStream(dir.resolve("server.p12"))){ks.load(in,pass);}
        var keys=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(ks,pass);
        var context=SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(),null,null);
        var tls=HttpsServer.create(address,8);
        tls.setHttpsConfigurator(new HttpsConfigurator(context));
        server=tls;
      }
      server.createContext("/",x->{
        try(x) {
          if(!x.getRequestMethod().equals("GET") || !x.getRequestURI().getPath().equals("/v1/backups")){
            x.sendResponseHeaders(503,-1); return;
          }
          byte[] bytes=JSON.toJson(Map.of("offline",true,"busy",true,"detail",phase+(percent<0?"":" • "+percent+"%")))
              .getBytes(java.nio.charset.StandardCharsets.UTF_8);
          x.getResponseHeaders().set("Content-Type","application/json");
          x.getResponseHeaders().set("Cache-Control","no-store");
          x.sendResponseHeaders(200,bytes.length); x.getResponseBody().write(bytes);
        }
      });
      server.start();
    } catch(Exception e){System.err.println("Status offline: "+e);}
  }
  public void close(){if(server!=null)server.stop(0);}
}
