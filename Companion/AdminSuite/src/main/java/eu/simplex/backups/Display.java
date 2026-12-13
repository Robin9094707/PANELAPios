package eu.simplex.backups;

import static eu.simplex.backups.SimplexBackups.de;
import static net.kyori.adventure.text.format.NamedTextColor.*;

import java.util.*;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

final class Display {
  final SimplexBackups app;
  final Map<UUID, BossBar> bars = new HashMap<>();
  final Set<UUID> alerted = new HashSet<>();
  Transfer seen;
  int countdown;
  long logTime;

  Display(SimplexBackups app) {
    this.app = app;
  }

  boolean enabled(String key) {
    return Boolean.parseBoolean(app.settings.get(key, "true"));
  }

  void sound(Player p, String sound, float pitch) {
    if (enabled("sounds")) p.playSound(p.getLocation(), "minecraft:" + sound, 0.38f, pitch);
  }

  void clear() {
    bars.forEach(
        (id, bar) -> {
          var p = Bukkit.getPlayer(id);
          if (p != null) p.hideBossBar(bar);
        });
    bars.clear();
    alerted.clear();
    countdown = 0;
  }

  void tick() {
    var t = app.transfer;
    if (t != seen) {
      clear();
      seen = t;
    }
    if (!app.busy.get() || app.job.equals("schedule") || app.blocked) {
      if (!bars.isEmpty()) clear();
      return;
    }
    var f = t.frame;
    boolean warning = f.en().startsWith("Stopping");
    if (warning) countdown++;
    if (System.currentTimeMillis() >= logTime
        && (app.job.equals("restore") || app.job.equals("verify") || app.job.equals("delete"))) {
      logTime = System.currentTimeMillis() + 5000;
      app.getLogger().info(app.job + " " + app.target + " • " + f.render(false));
    }
    for (var p : Bukkit.getOnlinePlayers()) {
      UUID uid = p.getUniqueId();
      if (!p.hasPermission("simplexbackups.admin")) {
        BossBar b = bars.remove(uid);
        if (b != null) p.hideBossBar(b);
        continue;
      }
      boolean d = de(p);
      var color = warning || t.cancelled ? GOLD : AQUA;
      String title = app.current(d);
      if (enabled("actionBar"))
        p.sendActionBar(Component.text("◆ ", color).append(Component.text(title, WHITE)));
      if (enabled("bossBar")) {
        var bar =
            bars.computeIfAbsent(
                uid,
                ignored -> {
                  var b =
                      BossBar.bossBar(
                          Component.text("Simplex"),
                          0,
                          BossBar.Color.BLUE,
                          BossBar.Overlay.PROGRESS);
                  p.showBossBar(b);
                  return b;
                });
        bar.name(
            Component.text("SIMPLEX  ", color)
                .append(Component.text(app.jobName(d) + "  " + app.target, WHITE)));
        bar.color(
            warning
                ? BossBar.Color.YELLOW
                : app.job.equals("delete") ? BossBar.Color.RED : BossBar.Color.BLUE);
        bar.progress((float) Math.max(0, Math.min(1, f.fraction())));
      }
      if (alerted.add(uid)) {
        sound(p, "block.note_block.chime", 1.3f);
        if (app.canCancel(p)) {
          p.sendMessage(
              Component.text(d ? "Wiederherstellung • " : "Restore • ", AQUA)
                  .append(Component.text(app.target + "  ", WHITE))
                  .append(
                      Component.text(d ? "[Abbrechen]" : "[Cancel]", RED)
                          .clickEvent(
                              ClickEvent.runCommand("/simplexbackups cancel " + app.target))));
        }
      }
      if (warning && countdown % 2 == 1) sound(p, "block.note_block.hat", 1.15f);
    }
  }

  void end(Transfer task, String msg, int outcome) {
    if (seen == task) clear();
    for (var p : Bukkit.getOnlinePlayers())
      if (p.hasPermission("simplexbackups.admin")) {
        var color = outcome == 0 ? GREEN : outcome == 1 ? GOLD : RED;
        var line = Component.text("Simplex  •  ", AQUA).append(Component.text(msg, color));
        if (enabled("actionBar") && app.transfer == task) p.sendActionBar(line);
        p.sendMessage(line);
        sound(
            p,
            outcome == 0
                ? "entity.experience_orb.pickup"
                : outcome == 1 ? "block.note_block.bass" : "block.anvil.land",
            outcome == 0 ? 1.35f : .85f);
      }
  }
}
