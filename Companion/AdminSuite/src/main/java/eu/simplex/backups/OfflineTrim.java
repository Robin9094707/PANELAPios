package eu.simplex.backups;
import eu.simplexsmp.adminsuite.RegionSafety;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static eu.simplex.backups.Settings.*;

final class OfflineTrim {
  static final Path REQUEST=DATA.resolve("trim.request");
  static final Path BASE=ROOT.resolve("plugins/SimplexAdminSuite/world-trimmer");
  static long size(List<Path> dims) throws IOException {
    long total=0;
    for(Path d:dims)for(String child:RegionSafety.FOLDERS) {
      Path dir=d.resolve(child);
      if(!Files.isDirectory(dir))continue;
      try(var entries=Files.list(dir)){
        for(Path f:entries.toList())if(f.toString().matches(".*[.]mc[ac]"))total+=Files.size(f);
      }
    }
    return total;
  }
  static void run() throws Exception {
    Properties p=new Properties();
    try(var r=Files.newBufferedReader(REQUEST)){p.load(r);}
    String id=UUID.fromString(p.getProperty("id")).toString();
    Path tool=BASE.resolve("tools/mcaselector.jar");
    if(!Engine.hash(tool).equalsIgnoreCase(p.getProperty("sha"))) throw new IOException("MCA Selector hash");
    int count=Integer.parseInt(p.getProperty("count"));
    long ticks=Long.parseLong(p.getProperty("ticks"));
    if(count<1||count>4096||ticks<1)throw new IOException("Trim plan");
    var dims=new ArrayList<Path>();
    for(int i=0;i<count;i++){
      Path d=safe(p.getProperty("dim"+i));
      if(!Files.isDirectory(d.resolve("region"))||dims.contains(d)) throw new IOException("Dimension");
      for(String child:RegionSafety.FOLDERS) {
        Path sub=d.resolve(child);
        if(Files.isSymbolicLink(sub))throw new IOException("Link");
        if(Files.isDirectory(sub))try(var paths=Files.list(sub)){
          if(paths.anyMatch(Files::isSymbolicLink))throw new IOException("Region link");
        }
      }
      dims.add(d);
    }
    Path copy=BASE.resolve("snapshots").resolve(id);
    p.setProperty("before",Long.toString(size(dims)));
    atomic(Restore.BLOCK,"Offline trim "+id+" • inspect snapshots and child processes before unlocking");
    boolean snapshot=Boolean.parseBoolean(p.getProperty("snapshot"));
    BootStatus.show("Regionen prüfen",-1);
    if(!RegionSafety.check(dims,0,20).ok())throw new IOException("Invalid input regions");
    if(snapshot){
      BootStatus.show("Regionen sichern",-1);
      RegionSafety.snapshot(dims,copy);
    }
    for(int i=0;i<count;i++) {
      var d=dims.get(i);
      var command=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin","java").toString(),
          "-Xmx"+RegionSafety.heap(p.getProperty("heap")),"-Djava.awt.headless=true","-jar",tool.toString(),
          "--mode","delete","--world",d.toString()));
      for(String child:RegionSafety.FOLDERS)if(Files.isDirectory(d.resolve(child)))
        command.addAll(List.of("--"+child,d.resolve(child).toString()));
      command.addAll(List.of("--query","InhabitedTime < "+ticks,"--process-threads","2","--write-threads","1"));
      String label="Trimmen • "+(i+1)+" / "+count;
      BootStatus.show(label,100*i/count);
      Process proc=new ProcessBuilder(command).redirectErrorStream(true).start();
      var last=new AtomicLong(System.nanoTime());
      var timer=Executors.newSingleThreadScheduledExecutor();
      try(var reader=proc.inputReader()){
        timer.scheduleAtFixedRate(()->{
          if(System.nanoTime()-last.get()>TimeUnit.MINUTES.toNanos(60))proc.destroyForcibly();
        },10,10,TimeUnit.SECONDS);
        var pattern=java.util.regex.Pattern.compile("(\\d{1,3})(?:[.]\\d+)?\\s*%");
        String line;
        while((line=reader.readLine())!=null){
          last.set(System.nanoTime());
          System.out.println("[Trim] "+line);
          var m=pattern.matcher(line);
          if(m.find())BootStatus.show(label,(i*100+Math.min(100,Integer.parseInt(m.group(1))))/count);
        }
        if(proc.waitFor()!=0)throw new IOException("MCA Selector failed");
      } finally { timer.shutdownNow(); if(proc.isAlive())proc.destroyForcibly().waitFor(); }
    }
    BootStatus.show("Ergebnis prüfen",-1);
    if(!RegionSafety.check(dims,0,20).ok())throw new IOException("Trim integrity failure");
    p.setProperty("after",Long.toString(size(dims)));
    p.setProperty("finished",Long.toString(System.currentTimeMillis()));
    var result=new StringWriter();
    p.store(result,null);
    atomic(DATA.resolve("trim.finished"),result.toString());
    Files.delete(REQUEST);
    Files.delete(Restore.BLOCK);
    if(snapshot)RegionSafety.delete(copy);
    new Report().publish("trim",id,"finished","OK",true);
  }
}
