package eu.simplexsmp.adminsuite;

import java.nio.file.*;
import java.util.*;
import org.bukkit.Bukkit;

final class BackupBridge {
    static final Path DATA=Path.of("plugins","SimplexAdminSuite","backups");
    static final String CALLBACK="/v1/backups/google";
    static boolean offlineTrim() {
        return "2.1.0".equals(System.getProperty("simplex.start.version"));
    }

    static void monitor(String bind,String transport,int port) {
        if(!offlineTrim()) return;
        try {
            var p=new Properties();
            p.setProperty("bind",bind);p.setProperty("port",String.valueOf(port));p.setProperty("transport",transport);
            store(p,"monitor.properties");
        } catch(Exception e){ Bukkit.getLogger().warning("Backup-Status: "+e); }
    }

    static void store(Properties p,String name)throws Exception {
        Path tmp=Files.createTempFile(DATA,".panel-",".tmp");
        try {
            try(var writer=Files.newBufferedWriter(tmp)){p.store(writer,null);}
            Files.move(tmp,DATA.resolve(name),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally {Files.deleteIfExists(tmp);}
    }

    static Map<String,Object> call(SimplexAdminSuite plugin,Map<String,Object> request,String endpoint) {
        try {
            return plugin.backups.panelRequest(request,endpoint+CALLBACK);
        } catch(Exception e) {
            String message=e instanceof java.io.IOException ? e.getMessage() : "Eingaben und Backup-Konfiguration prüfen.";
            throw new AppApiManager.ApiError(409,message);
        }
    }
}
