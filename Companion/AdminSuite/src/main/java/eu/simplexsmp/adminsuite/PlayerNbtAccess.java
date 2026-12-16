package eu.simplexsmp.adminsuite;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import org.bukkit.*;

/** Main-thread editing and off-thread, read-only profile summaries. */
final class PlayerNbtAccess {
    private final SimplexAdminSuite plugin;
    PlayerNbtAccess(SimplexAdminSuite plugin) { this.plugin=plugin; }
    private Path path(UUID player,String requested) throws IOException {
        for(PlayerNbtLocator.Entry entry:PlayerNbtLocator.find(Path.of("."),Bukkit.getWorlds().stream().map(World::getWorldFolder).toList(),player))
            if(entry.id().equals(requested))return entry.file();
        throw new IllegalArgumentException("Nur die gespeicherte NBT-Datei dieses Spielers in geladenen Welten ist erlaubt.");
    }
    static Map<String,Object> summary(Path serverRoot, Collection<File> worlds, UUID player) {
        try {
            var entries=PlayerNbtLocator.find(serverRoot,worlds,player);
            if(entries.isEmpty())return SimplexAdminSuite.appMap("available",false,"reason","missing");
            var entry=entries.get(0);
            var attributes=Files.readAttributes(entry.file(),java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            if(!attributes.isRegularFile()||attributes.size()>2*1024*1024)return SimplexAdminSuite.appMap("available",false,"reason","unreadable");
            var nbt=NbtPlayerData.read(entry.file().toFile());
            if(!nbt.error.isEmpty())return SimplexAdminSuite.appMap("available",false,"reason","unreadable");
            return SimplexAdminSuite.appMap("available",true,"path",entry.id(),"size",attributes.size(),
                "modified",attributes.lastModifiedTime().toMillis(),"firstJoin",timestamp(nbt.values.get("Bukkit first played")),
                "lastPlayed",timestamp(nbt.values.get("Bukkit last played")),
                "fields",nbt.values.entrySet().stream().filter(e->!Set.of("Bukkit first played","Bukkit last played").contains(e.getKey()))
                    .map(e->SimplexAdminSuite.appMap("id",e.getKey(),"label",NbtPlayerData.label(e.getKey()),"value",e.getValue())).toList());
        }catch(IOException|IllegalArgumentException unavailable){
            return SimplexAdminSuite.appMap("available",false,"reason","unreadable");
        }
    }
    private static Long timestamp(String value) {
        if(value==null)return null;
        try{long time=Long.parseLong(value);return time>0?time:null;}catch(NumberFormatException invalid){return null;}
    }
    private static byte[] bytes(Path path) throws IOException {
        if(Files.size(path)>2*1024*1024)throw new IllegalArgumentException("Spielerdatei überschreitet 2 MiB");
        byte[] data=Files.readAllBytes(path);if(data.length>2*1024*1024)throw new IllegalArgumentException("Spielerdatei zu groß");return data;
    }
    static String hash(byte[] bytes) {try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    Object read(String player,String requested) throws IOException { return read(player,requested,false); }
    Object read(String player,String requested,boolean statusOnly) throws IOException {
        UUID id=plugin.discordAdminResolvePlayer(player);if(id==null)throw new IllegalArgumentException("Spielerprofil fehlt");
        Path path=path(id,requested);if(statusOnly)return SimplexAdminSuite.appMap("online",Bukkit.getPlayer(id)!=null,"serverRunning",true);byte[] data=bytes(path);
        return SimplexAdminSuite.appMap("data",Base64.getEncoder().encodeToString(data),"sha256",hash(data),"online",Bukkit.getPlayer(id)!=null,"path",requested);
    }
    Object write(Map<String,Object> input,String actor) throws IOException {
        UUID id=plugin.discordAdminResolvePlayer(String.valueOf(input.getOrDefault("player","")));if(id==null)throw new IllegalArgumentException("Spielerprofil fehlt");
        if(Bukkit.getPlayer(id)!=null)throw new IllegalArgumentException("Spieler ist online. Änderung abgebrochen.");
        Path path=path(id,String.valueOf(input.getOrDefault("path","")));
        String encoded=String.valueOf(input.getOrDefault("data",""));if(encoded.length()>2_800_000)throw new IllegalArgumentException("NBT zu groß");
        byte[] data=Base64.getDecoder().decode(encoded);
        return replace(id,path,String.valueOf(input.getOrDefault("expected","")),data,actor,"Offline-NBT gespeichert");
    }
    /** 10.35.0: backups written by {@link #replace} next to the player file, newest first. */
    Object backups(String player,String requested) throws IOException {
        UUID id=plugin.discordAdminResolvePlayer(player);if(id==null)throw new IllegalArgumentException("Spielerprofil fehlt");
        Path path=path(id,requested);List<Map<String,Object>> items=new ArrayList<>();
        for(Path candidate:backupFiles(path)){
            var attributes=Files.readAttributes(candidate,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            items.add(SimplexAdminSuite.appMap("name",candidate.getFileName().toString(),"size",attributes.size(),"modified",attributes.lastModifiedTime().toMillis()));
        }
        items.sort((a,b)->Long.compare((Long)b.get("modified"),(Long)a.get("modified")));
        return SimplexAdminSuite.appMap("items",items.size()>50?items.subList(0,50):items,"online",Bukkit.getPlayer(id)!=null);
    }
    Object restore(Map<String,Object> input,String actor) throws IOException {
        UUID id=plugin.discordAdminResolvePlayer(String.valueOf(input.getOrDefault("player","")));if(id==null)throw new IllegalArgumentException("Spielerprofil fehlt");
        if(Bukkit.getPlayer(id)!=null)throw new IllegalArgumentException("Spieler ist online. Wiederherstellung abgebrochen.");
        Path path=path(id,String.valueOf(input.getOrDefault("path","")));String name=String.valueOf(input.getOrDefault("backup",""));
        Path backup=backupFiles(path).stream().filter(candidate->candidate.getFileName().toString().equals(name)).findFirst().orElseThrow(()->new IllegalArgumentException("Sicherung nicht gefunden"));
        return replace(id,path,String.valueOf(input.getOrDefault("expected","")),bytes(backup),actor,"Offline-NBT-Sicherung wiederhergestellt");
    }
    static boolean backupName(String file,String name){
        if(!name.startsWith(file+".panel-")||!name.endsWith(".bak"))return false;
        return name.substring(file.length()+7,name.length()-4).matches("[0-9]{1,19}-[0-9a-f-]{36}");
    }
    private static List<Path> backupFiles(Path path) throws IOException {
        List<Path> result=new ArrayList<>();String file=path.getFileName().toString();
        try(var stream=Files.newDirectoryStream(path.getParent())){
            for(Path candidate:stream)if(backupName(file,candidate.getFileName().toString())&&Files.isRegularFile(candidate,LinkOption.NOFOLLOW_LINKS))result.add(candidate);
        }
        return result;
    }
    private Object replace(UUID id,Path path,String expected,byte[] data,String actor,String audit) throws IOException {
        byte[] before=bytes(path);
        if(!hash(before).equals(expected))throw new IllegalArgumentException("Dateikonflikt. Spielerdatei neu laden; Entwurf bleibt lokal.");
        if(data.length>2*1024*1024||data.length==0)throw new IllegalArgumentException("Ungültige NBT-Größe");
        Path temp=Files.createTempFile(path.getParent(),"panel-nbt-",".tmp");
        try {
            Files.write(temp,data);NbtPlayerData.Snapshot read=NbtPlayerData.read(temp.toFile());if(read.error!=null&&!read.error.isEmpty())throw new IllegalArgumentException("Ungültige NBT-Datei: "+read.error);
            if(Bukkit.getPlayer(id)!=null||!hash(bytes(path)).equals(expected))throw new IllegalArgumentException("Spielerstatus oder Datei hat sich geändert. Änderung abgebrochen.");
            Path backup=path.resolveSibling(path.getFileName()+".panel-"+System.currentTimeMillis()+"-"+UUID.randomUUID()+".bak");
            Files.copy(path,backup);if(!hash(bytes(backup)).equals(expected))throw new IOException("Sicherung konnte nicht bestätigt werden");
            // No non-atomic fallback: leave the original intact if the filesystem cannot atomically replace it.
            Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            plugin.expansionAudit(actor,id,audit,backup.getFileName().toString());
            return SimplexAdminSuite.appMap("ok",true,"sha256",hash(data),"backup",backup.getFileName().toString());
        } finally {Files.deleteIfExists(temp);}
    }
}
