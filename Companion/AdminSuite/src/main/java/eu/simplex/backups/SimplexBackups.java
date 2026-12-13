package eu.simplex.backups;

import static eu.simplex.backups.Engine.*;
import static eu.simplex.backups.Restore.*;
import static eu.simplex.backups.Settings.*;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;

public final class SimplexBackups implements Listener, CommandExecutor {
  final JavaPlugin plugin;
  public SimplexBackups(JavaPlugin plugin) { this.plugin=plugin; }
  java.util.logging.Logger getLogger(){return plugin.getLogger();}
  final ExecutorService worker =
      Executors.newSingleThreadExecutor(
          r -> {
            var t = new Thread(r, "SimplexBackups-IO");
            t.setDaemon(true);
            t.setPriority(3);
            return t;
          });
  final Panel panel = new Panel(this);
  public Map<String,Object> panelRequest(Map<String,Object> in,String redirect) throws Exception { return panel.call(in,redirect); }
  final AtomicBoolean busy = new AtomicBoolean();
  volatile Settings settings;
  volatile String status = "—", last = "";
  volatile List<String> history = List.of();
  volatile boolean blocked, closing, prepared;
  volatile long next;
  volatile boolean scheduleLoaded;
  FileChannel guard;
  final Display display = new Display(this);
  volatile Transfer transfer = new Transfer();
  volatile String job = "", target = "", owner = "";

  boolean allowed(CommandSender who, String right) {
    return who instanceof ConsoleCommandSender
        || who.hasPermission("simplexbackups." + right)
        || (who instanceof Player p && p.getUniqueId().toString().equals(owner));
  }

  boolean canCancel(CommandSender who) {
    return busy.get()
        && job.equals("restore")
        && allowed(who, "restore")
        && !transfer.sealed
        && !transfer.cancelled;
  }

  String current(boolean german) {
    if (!busy.get()) return status;
    if (transfer.cancelled) return german ? "Abbruch läuft …" : "Cancelling …";
    return transfer.frame.render(german);
  }

  String jobName(boolean german) {
    return switch (job) {
      case "restore" -> german ? "Wiederherstellung" : "Restore";
      case "verify" -> german ? "Prüfung" : "Verify";
      case "delete" -> german ? "Löschen" : "Delete";
      case "test", "schedule" -> german ? "Verbindung" : "Connection";
      default -> "Backup";
    };
  }

  public void onEnable() {
    Bukkit.getPluginManager().registerEvents(this, plugin);
    try {
      settings = new Settings();
      guard = Cli.lock();
      blocked = Files.exists(BLOCK) || Files.exists(REQUEST);
      if (Files.exists(OfflineTrim.REQUEST)) blocked=true;
      if (blocked) throw new IOException("Restore lock. Run preflight offline.");
      String ticket = read("boot.ticket");
      prepared =
          "2.1.0".equals(System.getProperty("simplex.start.version")) && ticket.matches(GEN)
              && Math.abs(System.currentTimeMillis() - Long.parseLong(ticket)) < 300000;
      Files.deleteIfExists(DATA.resolve("boot.ticket"));
      Files.deleteIfExists(DATA.resolve("transfer.tmp"));
      owner = read("owner.uuid");
      configure();
      String restored=read("restore.finished");
      if(restored.matches(GEN)) last="Letzte Wiederherstellung erfolgreich • "+Instant.ofEpochMilli(Long.parseLong(restored));
      Bukkit.getScheduler().runTaskTimer(plugin, display::tick, 5L, 10L);
      Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 200L, 200L);
    } catch (Exception e) {
      blocked = Files.exists(OfflineTrim.REQUEST) || Files.exists(BLOCK) || Files.exists(REQUEST) || (settings != null && guard == null);
      error(e);
      if (blocked) Bukkit.getScheduler().runTask(plugin, Bukkit::shutdown);
      else {
        settings = null;
        getLogger().severe("Backup-Modul deaktiviert. Konfiguration prüfen.");
      }
    }
  }

  void configure() throws Exception {
    var s = new Settings();
    s.num("restoreCountdown", 10, 3, 300);
    s.num("keepDays", 7, 1, 3650);
    s.num("fullHours", 12, 1, 8760);
    s.num("intervalMinutes", 30, 1, 10080);
    s.num("shutdownWaitSeconds", 12, 0, 120);
    settings = s;
    history = List.of();
    scheduleLoaded = false;
    last = "";
    next = System.currentTimeMillis() + 10000;
    status = s.yes("enabled") ? "Ready / Bereit" : "Paused / Pausiert";
    log(
        status
            + " • "
            + s.get("backend", "drive")
            + (prepared ? " • preflight OK" : " • manual restore only"));
  }

  void change(String key, String value) throws Exception {
    Path f = DATA.resolve("backup.properties");
    String raw = Files.readString(f);
    String field = "(?m)^" + key + "=.*$";
    if (!java.util.regex.Pattern.compile(field).matcher(raw).find())
      throw new IOException("Missing config line " + key + "=");
    String escaped = value.replace("\\", "\\\\");
    atomic(f, raw.replaceAll(field, java.util.regex.Matcher.quoteReplacement(key + "=" + escaped)));
    configure();
  }

  void tick() {
    if (closing || blocked || !settings.yes("enabled") || System.currentTimeMillis() < next) return;
    next = System.currentTimeMillis() + settings.num("intervalMinutes", 30, 1, 10080) * 60000L;
    if (busy.get()) {
      getLogger().info("Skipped scheduled slot: job active");
      return;
    }
    if (!scheduleLoaded) {
      start("schedule", "");
      return;
    }
    if (!history.isEmpty() && Files.notExists(DATA.resolve("running"))) {
      long due = time(history.getFirst()) + settings.num("intervalMinutes", 30, 1, 10080) * 60000L;
      if (due > System.currentTimeMillis()) {
        next = due;
        return;
      }
    }
    start("auto", "");
  }

  void log(String msg) {
    status = msg;
    getLogger().info(msg);
  }

  void error(Exception e) {
    status = "Error / Fehler • " + e.getClass().getSimpleName();
    getLogger().log(Level.SEVERE, "Simplex Backups", e);
    try {
      Path p = DATA.resolve("errors.log");
      if (Files.exists(p) && Files.size(p) > 2000000) move(p, DATA.resolve("errors.old.log"));
      try (var writer =
          new PrintWriter(
              Files.newBufferedWriter(p, StandardOpenOption.CREATE, StandardOpenOption.APPEND))) {
        writer.println(Instant.now());
        e.printStackTrace(writer);
      }
    } catch (IOException ignored) {
    }
  }

  boolean start(String action, String id) {
    if (panel.exchanging || Files.exists(DATA.resolve("trim.request")) || blocked || closing || !busy.compareAndSet(false, true)) return false;
    transfer = new Transfer();
    job = action;
    target = id;
    try {
      var cfg = settings;
      if (action.equals("auto")
          || action.equals("full")
          || action.equals("now")
          || action.equals("restore")) {
        var worlds =
            cfg.yes("worlds") ? new ArrayList<>(Bukkit.getWorlds()) : new ArrayList<World>();
        var names =
            worlds.stream().map(w -> worldRoot(w.getWorldPath())).distinct().sorted().toList();
        var top =
            names.stream()
                .filter(n -> names.stream().noneMatch(r -> n.startsWith(r + "/")))
                .toList();
        var roots = new LinkedHashSet<>(top);
        roots.addAll(cfg.list("include"));
        validateRoots(List.copyOf(roots));
        atomic(DATA.resolve("worlds.txt"), String.join("\n", top));
        if (action.equals("restore")) {
          if (!prepared) throw new IOException("Preflight startup required");
          submit(cfg, action, id, List.copyOf(roots));
        } else {
          transfer.set("Welten speichern", "Saving worlds", -1, "" + worlds.size());
          log("Saving / Speichern • " + worlds.size());
          if (!worlds.isEmpty()) Bukkit.savePlayers();
          saveNext(worlds.iterator(), () -> submit(cfg, action, id, List.copyOf(roots)));
        }
      } else submit(cfg, action, id, List.of());
      return true;
    } catch (Exception e) {
      error(e);
      busy.set(false);
      return false;
    }
  }

  static String worldRoot(Path folder) {
    Path path = folder.toAbsolutePath().normalize();
    for (Path parent = path; parent != null && !parent.equals(ROOT); parent = parent.getParent()) {
      if (parent.getFileName() != null
          && parent.getFileName().toString().equals("dimensions")
          && parent.getParent() != null
          && !parent.getParent().equals(ROOT)) return relative(parent.getParent());
    }
    return relative(path);
  }

  void saveNext(Iterator<World> it, Runnable done) {
    if (closing) return;
    try {
      if (!it.hasNext()) {
        done.run();
        return;
      }
      World world = it.next();
      world.save();
      Bukkit.getScheduler().runTaskLater(plugin, () -> saveNext(it, done), 2L);
    } catch (Exception e) {
      error(e);
      busy.set(false);
    }
  }

  void submit(Settings cfg, String action, String id, List<String> roots) {
    final Transfer task = transfer;
    worker.execute(
        () -> {
          int outcome = 0;
          var report = new Report();
          report.publish(action, id, "running", task.frame.render(false), true);
          task.observer = f -> report.publish(action, id, "running", f.render(false), false);
          try {
            task.attach();
            for (int attempt = 1; attempt <= 3; attempt++) {
              try (Store store = Store.open(cfg)) {
                Engine e = new Engine(cfg, store, this::log);
                e.transfer = task;
                task.check();
                history = e.history();
                scheduleLoaded = true;
                switch (action) {
                  case "schedule" -> {
                    long due =
                        history.isEmpty() || Files.exists(DATA.resolve("running"))
                            ? 0L
                            : time(history.getFirst())
                                + cfg.num("intervalMinutes", 30, 1, 10080) * 60000L;
                    log("Ready / Bereit • " + history.size() + " snapshots");
                    next = due;
                  }
                  case "test" -> {
                    if (!history.isEmpty()) e.load(history.getFirst());
                    log("OK • " + history.size() + " snapshots");
                  }
                  case "verify" -> {
                    var snap = e.load(Engine.resolve(history, id));
                    Restore.verify(e, snap, null);
                    log("Verified / Geprüft • " + id);
                  }
                  case "delete" -> {
                    String name = Engine.resolve(history, id);
                    try {
                      int count = e.removeSnapshot(name);
                      log("Deleted / Gelöscht • " + id + " • " + count + " packs");
                    } finally {
                      history = e.history();
                    }
                  }
                  case "restore" -> {
                    Prepared.download(
                        e,
                        Engine.resolve(history, id),
                        roots,
                        cfg.num("restoreCountdown", 10, 3, 300));
                    blocked = true;
                    log("Restore ready / Neustart • " + id);
                    if (!closing)
                      Bukkit.getScheduler()
                          .runTask(
                              plugin,
                              () -> {
                                for (Player player : Bukkit.getOnlinePlayers())
                                  player.kick(message(de(player)));
                                Bukkit.shutdown();
                              });
                  }
                  default -> {
                    if (action.equals("auto")
                        && !history.isEmpty()
                        && Files.notExists(DATA.resolve("running"))) {
                      long due =
                          time(history.getFirst())
                              + cfg.num("intervalMinutes", 30, 1, 10080) * 60000L;
                      if (due > System.currentTimeMillis()) {
                        next = due;
                        log("Ready / Bereit");
                        return;
                      }
                    }
                    var summary = e.backup(roots, action.equals("full"));
                    last =
                        summary.files()
                            + " files • "
                            + size(summary.bytes())
                            + " • ↑ "
                            + size(summary.sent())
                            + " • ↻ "
                            + summary.reused();
                    history = e.history();
                    log("OK • " + summary.id() + " • " + last);
                    try {
                      e.prune();
                      history = e.history();
                    } catch (Exception failure) {
                      error(failure);
                    }
                  }
                }
                return;
              } catch (Exception ex) {
                if (task.cancelled
                    || action.equals("restore")
                    || action.equals("delete")
                    || attempt == 3
                    || closing
                    || blocked
                    || Files.exists(REQUEST)
                    || Thread.currentThread().isInterrupted()) throw ex;
                error(ex);
                log("Retry / Neuer Versuch " + (attempt + 1) + "/3");
                Thread.sleep(attempt * 5000L);
              }
            }
          } catch (Exception ex) {
            if (task.cancelled && !Files.exists(Prepared.PARTIAL)) {
              outcome = 1;
              log("Cancelled / Abgebrochen • " + id);
            } else {
              outcome = 2;
              error(ex);
              if (action.equals("delete")
                  && history.stream().noneMatch(n -> n.startsWith(id + "-")))
                getLogger().warning("Reload history via test; pack cleanup may be incomplete.");
            }
          } finally {
            task.detach();
            String result = status;
            int code = result.startsWith("Error") ? 2 : outcome;
            report.publish(
                action,
                id,
                blocked
                    ? "restart_pending"
                    : code == 0 ? "finished" : code == 1 ? "cancelled" : "failed",
                result,
                true);
            busy.set(false);
            if (!closing && !blocked && !action.equals("schedule") && plugin.isEnabled())
              Bukkit.getScheduler().runTask(plugin, () -> display.end(task, result, code));
          }
        });
  }

  static boolean de(Player p) {
    return p.locale().getLanguage().equals("de");
  }

  Component message(boolean german) {
    return Component.text(
        "Simplex SMP • "
            + (german
                ? "Wartung\nWiederherstellung oder Startsperre. Bitte kontaktiere das Team."
                : "Maintenance\nRestore or startup lock. Please contact staff.")
            + "\n"
            + (settings == null ? "" : settings.get("discord", "")));
  }

  @EventHandler(priority = EventPriority.HIGHEST)
  public void login(AsyncPlayerPreLoginEvent e) {
    if (blocked)
      e.disallow(
          AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
          Component.text(
              "Simplex SMP • Wartung / Maintenance\nTeam kontaktieren / Contact staff\n"
                  + (settings == null ? "" : settings.get("discord", ""))));
  }

  @EventHandler
  public void quit(PlayerQuitEvent e) {
    display.bars.remove(e.getPlayer().getUniqueId());
    display.alerted.remove(e.getPlayer().getUniqueId());
  }

  @EventHandler
  public void join(PlayerJoinEvent e) {
    if (blocked) e.getPlayer().kick(message(de(e.getPlayer())));
  }

  public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
    if (!sender.hasPermission("simplexbackups.admin")) return true;
    if(settings==null){sender.sendMessage("Backups nicht verfügbar");return true;}
    String action = args.length == 0 ? "menu" : args[0].toLowerCase(Locale.ROOT);
    String id = args.length > 1 ? args[1] : "";
    Player p = sender instanceof Player pl ? pl : null;
    try {
      if (blocked) {
        sender.sendMessage("BLOCKED");
        return true;
      }
      if (p != null) display.sound(p, "ui.button.click", 1.15f);
      if (busy.get()
          && Set.of("now", "full", "verify", "test", "restore", "delete", "keep")
              .contains(action)) {
        sender.sendMessage(
            "Simplex • " + jobName(p != null && de(p)) + " • " + current(p != null && de(p)));
        return true;
      }
      switch (action) {
        case "owner" -> {
          if (!(sender instanceof ConsoleCommandSender)) return true;
          if (id.equalsIgnoreCase("clear")) {
            Files.deleteIfExists(DATA.resolve("owner.uuid"));
            owner = "";
          } else {
            var online = Bukkit.getPlayerExact(id);
            if (online == null) throw new IOException("Player must be online");
            String uuid = online.getUniqueId().toString();
            atomic(DATA.resolve("owner.uuid"), uuid);
            owner = uuid;
          }
          sender.sendMessage("Simplex • Restore + delete owner for admins: " + owner);
          return true;
        }
        case "cancel" -> {
          boolean ok =
              canCancel(sender) && (id.isBlank() || target.equals(id)) && transfer.cancel();
          sender.sendMessage(
              ok ? "Abbruch angefordert / Cancelling" : "Abbruch nicht möglich / Cannot cancel");
          if (p != null) p.closeDialog();
          return true;
        }
        case "status" -> {
          if (p != null) Menu.status(this, p);
          else
            sender.sendMessage(
                "Simplex • "
                    + job
                    + " "
                    + target
                    + " • "
                    + current(false)
                    + " • "
                    + history.size()
                    + " snapshots");
          return true;
        }
        case "remove" -> {
          if (p != null && allowed(sender, "delete"))
            Menu.remove(this, p, Engine.resolve(history, id));
          return true;
        }
        case "delete" -> {
          if (!id.matches(GEN)
              || !allowed(sender, "delete")
              || args.length != 3
              || !args[2].equals("CONFIRM")) {
            sender.sendMessage("Missing permission or confirmation • delete ID CONFIRM");
            return true;
          }
          if (p != null) p.closeDialog();
          if (!start(action, id)) sender.sendMessage(status);
          return true;
        }
        case "close" -> {
          if (p != null) p.closeDialog();
          return true;
        }
        case "toggle", "interval", "drive", "connect", "disconnect" -> {
          if (!allowed(sender, "configure")) { sender.sendMessage("simplexbackups.configure");return true; }
          if (action.equals("drive")) {
            if(p!=null) Menu.show(this,p,"GOOGLE DRIVE",Files.isRegularFile(DATA.resolve("drive.json"))?"Google Drive ✓":"Google Drive —",List.of(Menu.button("Login","connect"),Menu.button("Logout","disconnect"),Menu.button("Back","scope")));
            return true;
          }
          if(action.equals("disconnect") && !id.equals("CONFIRM")){
            if(p!=null)Menu.show(this,p,"LOGOUT","Google Drive abmelden? / Disconnect?",List.of(Menu.button("Logout","disconnect CONFIRM"),Menu.button("Back","drive")));
            return true;
          }
          if(action.equals("connect")) {
            if(p==null || !Files.exists(DATA.resolve("drive-web.json"))) {sender.sendMessage("Google-Webclient zuerst in App oder Web einrichten.");return true;}
            var url=panel.call(Map.of("operation","connect"),read("drive-redirect.txt")).get("url").toString();
            p.closeDialog(); p.sendMessage(Component.text("Google Drive ↗").clickEvent(net.kyori.adventure.text.event.ClickEvent.openUrl(url)));return true;
          }
          if(action.equals("disconnect")) panel.call(Map.of("operation","disconnect","confirm","disconnect"),"");
          if(action.equals("toggle") && Set.of("worlds","enabled").contains(id)) panel.call(Map.of("operation","save","settings",Map.of(id,String.valueOf(!settings.yes(id)))),"");
          if(action.equals("interval"))panel.call(Map.of("operation","save","settings",Map.of("intervalMinutes",id)),"");
          if(p!=null)Menu.scope(this,p);return true;
        }
        case "keep" -> {
          if (!busy.get() && Set.of("7", "30").contains(id)) {
            change("keepDays", id);
          }
        }
        case "reload" -> {
          if (busy.get()) {
            sender.sendMessage(
                p != null && de(p)
                    ? "Aufgabe läuft. Bitte später neu laden."
                    : "Job active. Reload later.");
            return true;
          }
          configure();
        }
        case "full", "now", "test" -> start(action, "");
        case "verify", "restore" -> {
          if (!id.matches(GEN)) throw new IOException("ID?");
          if (action.equals("restore")
              && (!allowed(sender, "restore")
                  || args.length != 3
                  || !args[2].equals("CONFIRM")
                  || !prepared)) {
            sender.sendMessage(
                "Requires preflight, restore permission and /sbackup restore " + id + " CONFIRM");
            return true;
          }
          if (p != null) p.closeDialog();
          if (!start(action, id)) sender.sendMessage(status);
          return true;
        }
        case "history" -> {
          if (p == null) {
            history.forEach(n -> sender.sendMessage(time(n) + " " + Instant.ofEpochMilli(time(n))));
            return true;
          }
          Menu.history(this, p, id.isEmpty() ? 0 : Integer.parseInt(id));
          return true;
        }
        case "view", "confirm" -> {
          if (p != null) {
            Menu.detail(this, p, Engine.resolve(history, id), action.equals("confirm"));
            return true;
          }
        }
        case "folders" -> {
          if (p != null) {
            Menu.folders(
                this, p, id.isEmpty() ? 0 : Integer.parseInt(id), args.length > 2 ? args[2] : "");
            return true;
          }
        }
        case "scope" -> {
          if (p != null) {
            Menu.scope(this, p);
            return true;
          }
        }
        default -> {}
      }
      if (p != null) Menu.home(this, p);
      else
        sender.sendMessage(
            status
                + " • "
                + last
                + " | status, cancel, now, full, test, history, verify ID, restore ID CONFIRM,"
                + " delete ID CONFIRM, reload");
    } catch (Exception e) {
      sender.sendMessage("Simplex • " + e.getMessage());
    }
    return true;
  }

  public void onDisable() {
    closing = true;
    display.clear();
    if (busy.get() && job.equals("restore")) transfer.cancel();
    worker.shutdown();
    try {
      if (!worker.awaitTermination(
          settings == null ? 0 : settings.num("shutdownWaitSeconds", 12, 0, 120),
          TimeUnit.SECONDS)) {
        getLogger().warning("Transfer interrupted • retry on next scheduled run");
        worker.shutdownNow();
        worker.awaitTermination(2, TimeUnit.SECONDS);
      }
      if (guard != null && worker.isTerminated()) guard.close();
    } catch (Exception e) {
      error(e);
    }
  }
}
