package eu.simplex.backups;

import static eu.simplex.backups.Restore.*;
import static eu.simplex.backups.Settings.*;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;

public final class Cli {
  static FileChannel lock() throws Exception {
    FileChannel c =
        FileChannel.open(
            DATA.resolve("server.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
    if (c.tryLock() == null) {
      c.close();
      throw new IOException("Server or another job active");
    }
    return c;
  }

  public static void main(String[] args) throws Exception {
    if (args.length == 0) {
      System.out.println(
          "link client.json | init | test | list | backup | full | delete ID CONFIRM | verify ID |"
              + " request ID CONFIRM | preflight | unlock REVIEWED | disconnect");
      return;
    }
    if (args[0].equals("link")) {
      Drive.link(Path.of(args[1]));
      return;
    }
    var s = new Settings();
    try (var guard = lock()) {
      if (args[0].equals("init")) return;
      if (args[0].equals("disconnect")) {
        Files.delete(DATA.resolve("drive.json"));
        return;
      }
      if (args[0].equals("unlock") && args.length == 2 && args[1].equals("REVIEWED")) {
        Files.deleteIfExists(REQUEST);
        Files.deleteIfExists(OfflineTrim.REQUEST);
        Files.deleteIfExists(BLOCK);
        return;
      }
      boolean boot = args[0].equals("preflight");
      boolean trim=boot && Files.exists(OfflineTrim.REQUEST);
      try (var monitor=new BootStatus(boot && (trim || Files.exists(REQUEST))); var screen =
          boot
                  && (Files.exists(BLOCK) || Files.exists(REQUEST))
                  && s.num("maintenancePort", 0, 0, 65535) > 0
              ? new Maintenance(s)
              : null) {
        var report = new Report();
        if (boot && Files.exists(BLOCK))
          report.publish("restore", "", "blocked", "Manual review required", true);
        if (screen != null && Files.exists(BLOCK)) screen.hold();
        if (Files.exists(BLOCK) && !Set.of("test", "list", "verify").contains(args[0]))
          throw new IOException("BLOCKED: " + read("BLOCKED") + " " + s.get("discord", ""));
        if(trim) {
          if(Files.exists(REQUEST))throw new IOException("Restore + trim conflict");
          OfflineTrim.run();
        }
        if (boot && Files.notExists(REQUEST)) {
          Prepared.discard();
          atomic(DATA.resolve("boot.ticket"), "" + System.currentTimeMillis());
          return;
        }
        if (boot) atomic(BLOCK, "Opening repository");
        boolean staged = boot && read("restore.request").startsWith("v2 ");
        try (Store store = staged ? null : Store.open(s)) {
          var e =
              new Engine(
                  s,
                  store,
                  msg -> {
                    System.out.println(msg);
                    if(boot) BootStatus.restore(msg);
                    if (boot)
                      report.publish(
                          "restore", "", "offline", msg.split("Previous folders")[0], false);
                    if (screen != null
                        && (msg.startsWith("Verify ") || msg.startsWith("Restore • Switching")))
                      screen.progress = "Restore • " + msg;
                  });
          switch (args[0]) {
            case "test" -> {
              if (!e.history().isEmpty()) e.load(e.history().getFirst());
              System.out.println("OK • " + e.history().size());
            }
            case "list" ->
                e.history()
                    .forEach(
                        n ->
                            System.out.println(
                                Engine.time(n)
                                    + " "
                                    + java.time.Instant.ofEpochMilli(Engine.time(n))));
            case "full", "backup" -> {
              if (Files.exists(REQUEST)) throw new IOException("Restore pending");
              var selection = new LinkedHashSet<>(s.list("include"));
              if (s.yes("worlds")) {
                if (read("worlds.txt").isEmpty())
                  throw new IOException(
                      "Start Paper first to register worlds, or explicitly configure worlds=false"
                          + " with include");
                selection.addAll(read("worlds.txt").lines().toList());
              }
              System.out.println(e.backup(List.copyOf(selection), args[0].equals("full")));
              e.prune();
            }
            case "delete" -> {
              if (args.length != 3 || !"CONFIRM".equals(args[2]) || Files.exists(REQUEST))
                throw new IOException("delete ID CONFIRM");
              System.out.println(
                  "Removed packs: " + e.removeSnapshot(Engine.resolve(e.history(), args[1])));
            }
            case "verify", "request", "preflight" -> {
              String id = boot ? read("restore.request") : args[1];
              var snap = staged ? null : e.load(Engine.resolve(e.history(), id));
              if (boot) {
                var roots = new ArrayList<>(s.list("include"));
                if (s.yes("worlds"))
                  roots.addAll(read("worlds.txt").lines().filter(x -> !x.isBlank()).toList());
                if (staged) Prepared.install(e, id, roots);
                else apply(e, snap, roots);
                report.publish(
                    "restore",
                    staged ? id.split(" ")[2].substring(0, 13) : id,
                    "finished",
                    "Verified",
                    true);
                atomic(DATA.resolve("restore.finished"),Long.toString(System.currentTimeMillis()));
                atomic(DATA.resolve("boot.ticket"), "" + System.currentTimeMillis());
              } else {
                verify(e, snap, null);
                System.out.println("Verified " + id + " " + snap.roots());
                if (args[0].equals("request") && args.length == 3 && args[2].equals("CONFIRM"))
                  atomic(REQUEST, id);
              }
            }
            default -> throw new IllegalArgumentException("Invalid command");
          }
        } catch (Exception failure) {
          if (boot) {
            report.publish("restore", "", "blocked", "Check restore-error.log", true);
            try (var writer =
                new PrintWriter(Files.newBufferedWriter(DATA.resolve("restore-error.log")))) {
              failure.printStackTrace(writer);
            }
          }
          if (screen != null) {
            failure.printStackTrace();
            screen.hold();
          }
          throw failure;
        }
      }
    }
  }
}
