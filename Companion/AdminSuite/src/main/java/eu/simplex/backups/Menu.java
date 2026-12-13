package eu.simplex.backups;

import static eu.simplex.backups.Engine.*;
import static eu.simplex.backups.Settings.*;
import static eu.simplex.backups.SimplexBackups.de;
import static net.kyori.adventure.text.format.NamedTextColor.*;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.*;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;

final class Menu {
  static ActionButton button(String text, String cmd) {
    return ActionButton.builder(
            Component.text(
                text,
                cmd.startsWith("restore")
                        || cmd.startsWith("delete")
                        || cmd.startsWith("remove")
                        || cmd.startsWith("cancel")
                        || cmd.startsWith("confirm")
                    ? RED
                    : AQUA))
        .width(148)
        .action(DialogAction.staticAction(ClickEvent.runCommand("/simplexbackups " + cmd)))
        .build();
  }

  static void show(
      SimplexBackups app, Player p, String title, String body, List<ActionButton> buttons) {
    var controls = new ArrayList<>(buttons);
    if (!title.equals("STATUS")) {
      controls.add(button("◆  Status", "status"));
      if (app.canCancel(p))
        controls.add(
            button(de(p) ? "Download abbrechen" : "Cancel restore", "cancel " + app.target));
    }
    var lines = new ArrayList<DialogBody>();
    if (app.busy.get() && !title.equals("STATUS"))
      lines.add(DialogBody.plainMessage(Component.text("◆ " + app.current(de(p)), AQUA), 310));
    lines.add(DialogBody.plainMessage(Component.text(body, GRAY), 310));
    var base =
        DialogBase.builder(
                Component.text("SIMPLEX  ", AQUA).append(Component.text(" /  " + title, WHITE)))
            .canCloseWithEscape(true)
            .pause(false)
            .afterAction(DialogBase.DialogAfterAction.NONE)
            .body(lines)
            .build();
    var type =
        DialogType.multiAction(controls)
            .columns(2)
            .exitAction(button(de(p) ? "Schließen" : "Close", "close"))
            .build();
    p.showDialog(Dialog.create(b -> b.empty().base(base).type(type)));
  }

  static String age(long stamp, boolean d) {
    long m = Math.max(0, System.currentTimeMillis() - stamp) / 60000;
    String unit =
        m < 60
            ? m + " min"
            : m < 1440
                ? m / 60 + " h"
                : m < 43200 ? m / 1440 + " d" : m / 43200 + (d ? " Mon." : " mo");
    return d ? "vor " + unit : unit + " ago";
  }

  static void home(SimplexBackups a, Player p) {
    boolean d = de(p);
    var s = a.settings;
    var h = a.history;
    show(
        a,
        p,
        "BACKUPS",
        s.get("backend", "drive").toUpperCase(Locale.ROOT)
            + "   •   "
            + s.get("intervalMinutes", "30")
            + " min   /   "
            + s.get("fullHours", "12")
            + " h   •   "
            + s.get("keepDays", "7")
            + " d\n"
            + (s.yes("enabled")
                ? (d ? "Automatik an" : "Schedule on")
                : (d ? "Automatik aus" : "Schedule off"))
            + "   •   "
            + (a.busy.get() ? "● " : "")
            + (a.busy.get() ? a.jobName(d) : a.status)
            + "\n"
            + (d ? "Letzter Stand   " : "Latest   ")
            + (h.isEmpty() ? "—" : age(time(h.getFirst()), d))
            + "\n"
            + a.last,
        List.of(
            button(d ? "Jetzt sichern" : "Back up now", "now"),
            button(d ? "Vollsicherung" : "Full backup", "full"),
            button((d ? "Verlauf" : "History") + "  (" + h.size() + ")", "history"),
            button(d ? "Verbindung testen" : "Test connection", "test"),
            button(d ? "Einstellungen" : "Settings", "scope"),
            button(d ? "Aktualisieren" : "Refresh", "menu")));
  }

  static void history(SimplexBackups a, Player p, int page) {
    boolean d = de(p);
    var h = a.history;
    int max = Math.max(0, (h.size() - 1) / 8);
    page = Math.clamp(page, 0, max);
    var buttons = new ArrayList<ActionButton>();
    for (int i = page * 8; i < Math.min(h.size(), page * 8 + 8); i++) {
      var n = h.get(i);
      buttons.add(
          button((time(n) == gen(n) ? "FULL" : "Δ") + " • " + age(time(n), d), "view " + time(n)));
    }
    buttons.add(
        button(
            page == 0 ? (d ? "Übersicht" : "Home") : "◀",
            page == 0 ? "menu" : "history " + (page - 1)));
    buttons.add(
        button(
            page == max ? (d ? "Neu laden" : "Reload") : "▶",
            page == max ? "test" : "history " + (page + 1)));
    show(
        a,
        p,
        d ? "VERLAUF" : "HISTORY",
        (page + 1)
            + " / "
            + (max + 1)
            + "   •   "
            + h.size()
            + (d ? " Sicherungspunkte" : " snapshots"),
        buttons);
  }

  static void detail(SimplexBackups a, Player p, String n, boolean confirm) {
    boolean d = de(p);
    long id = time(n);
    String body =
        Instant.ofEpochMilli(id)
                .atZone(ZoneId.of("Europe/Berlin"))
                .format(DateTimeFormatter.ofPattern("dd.MM.yyyy   HH:mm:ss z"))
            + "\nID  "
            + id
            + "   •   "
            + age(id, d);
    var b = new ArrayList<ActionButton>();
    if (confirm) {
      body +=
          d
              ? "\n"
                  + "Alle gesicherten Ordner werden ersetzt. Neuere Änderungen gehen verloren."
                  + " Abbruch während des Downloads und Countdowns möglich. Danach stoppt der"
                  + " Server."
              : "\n"
                  + "All backed-up folders will be replaced. Newer changes will be lost."
                  + " Cancel during download or countdown. The server then shuts down.";
      b.add(button(d ? "Abbrechen" : "Cancel", "menu"));
      b.add(
          button(d ? "Ja, wiederherstellen" : "Download & restore", "restore " + id + " CONFIRM"));
    } else {
      b.add(button(d ? "Prüfen" : "Verify", "verify " + id));
      b.add(button(d ? "Zurück" : "Back", "history"));
      if (a.allowed(p, "delete"))
        b.add(button(d ? "Sicherung löschen…" : "Delete snapshot…", "remove " + id));
      if (a.prepared && a.allowed(p, "restore"))
        b.add(button(d ? "Wiederherstellen…" : "Restore…", "confirm " + id));
      else
        body +=
            d
                ? "\nRestore benötigt Startskript und Recht."
                : "\nRestore requires startup script and permission.";
    }
    show(a, p, confirm ? "RESTORE" : time(n) == gen(n) ? "FULL" : "DELTA", body, b);
  }

  static void remove(SimplexBackups a, Player p, String n) {
    boolean d = de(p);
    String stamp =
        Instant.ofEpochMilli(time(n))
            .atZone(ZoneId.of("Europe/Berlin"))
            .format(DateTimeFormatter.ofPattern("dd.MM.yyyy   HH:mm:ss z"));
    String warning =
        d
            ? "Diesen Stand endgültig löschen? Andere Sicherungen behalten gemeinsam genutzte"
                + " Pakete."
            : "Permanently delete this snapshot? Shared packs are kept for other snapshots.";
    if (a.history.size() == 1)
      warning += d ? "\nAchtung! Letzte Sicherung." : "\nWarning! Last snapshot.";
    show(
        a,
        p,
        d ? "LÖSCHEN" : "DELETE",
        stamp + "\nID  " + time(n) + "\n" + warning,
        List.of(
            button(d ? "Zurück" : "Back", "view " + time(n)),
            button(d ? "Endgültig löschen" : "Delete forever", "delete " + time(n) + " CONFIRM")));
  }

  static void status(SimplexBackups a, Player p) {
    boolean d = de(p);
    var b = new ArrayList<ActionButton>();
    b.add(button(d ? "Aktualisieren" : "Refresh", "status"));
    b.add(button(d ? "Übersicht" : "Overview", "menu"));
    if (a.canCancel(p)) b.add(button(d ? "Abbrechen" : "Cancel", "cancel " + a.target));
    var h = a.history;
    String info =
        (a.busy.get() ? a.jobName(d) + "   " + a.target + "\n" : "")
            + a.current(d)
            + "\n"
            + a.settings.get("backend", "drive").toUpperCase(Locale.ROOT)
            + "   •   "
            + h.size()
            + (d ? " Stände" : " snapshots")
            + (a.prepared ? "   •   Preflight ✓" : "   •   Preflight —")
            + "\n"
            + (d ? "Letzter Stand   " : "Latest   ")
            + (h.isEmpty() ? "—" : age(time(h.getFirst()), d))
            + "\n"
            + (d ? "Nächste Planprüfung   " : "Schedule check   ")
            + (a.settings.yes("enabled")
                ? Instant.ofEpochMilli(Math.max(System.currentTimeMillis(), a.next))
                    .atZone(ZoneId.of("Europe/Berlin"))
                    .format(DateTimeFormatter.ofPattern("HH:mm:ss z"))
                : "—")
            + "\n"
            + a.last;
    show(a, p, "STATUS", info, b);
  }

  static void folders(SimplexBackups app, Player p, int page, String toggle) throws Exception {
    boolean d = de(p);
    List<String> dirs;
    try (var ls = Files.list(ROOT.resolve("plugins"))) {
      dirs =
          ls.filter(f -> Files.isDirectory(f, LinkOption.NOFOLLOW_LINKS))
              .map(f -> f.getFileName().toString())
              .filter(
                  name ->
                      name.matches("[A-Za-z0-9_][A-Za-z0-9_ .-]{0,80}")
                          && !name.toLowerCase(Locale.ROOT).startsWith("simplexbackups")
                          && !name.equalsIgnoreCase("SimplexAdminSuite")
                          && !name.equalsIgnoreCase("update"))
              .sorted(String.CASE_INSENSITIVE_ORDER)
              .toList();
    }
    var chosen = new LinkedHashSet<>(app.settings.list("include"));
    if (!toggle.isEmpty() && !app.busy.get()) {
      String name =
          new String(
              Base64.getUrlDecoder().decode(toggle), java.nio.charset.StandardCharsets.UTF_8);
      if (!dirs.contains(name)) throw new IllegalArgumentException("Invalid folder");
      String path = "plugins/" + name;
      if (!chosen.remove(path)) chosen.add(path);
      if (!chosen.isEmpty()) validateRoots(List.copyOf(chosen));
      app.change("include", String.join(",", chosen));
    }
    int max = Math.max(0, (dirs.size() - 1) / 10);
    page = Math.clamp(page, 0, max);
    var buttons = new ArrayList<ActionButton>();
    for (int i = page * 10; i < Math.min(dirs.size(), page * 10 + 10); i++) {
      String name = dirs.get(i);
      String key =
          Base64.getUrlEncoder()
              .withoutPadding()
              .encodeToString(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      buttons.add(
          button(
              (chosen.contains("plugins/" + name) ? "✓ " : "+ ") + name,
              "folders " + page + " " + key));
    }
    buttons.add(
        button(
            page == 0 ? (d ? "Zurück" : "Back") : "◀",
            page == 0 ? "scope" : "folders " + (page - 1)));
    buttons.add(
        button(
            page == max ? (d ? "Fertig" : "Done") : "▶",
            page == max ? "menu" : "folders " + (page + 1)));
    show(
        app,
        p,
        "PLUGINS   " + (page + 1) + " / " + (max + 1),
        app.busy.get()
            ? (d ? "Während einer Aufgabe gesperrt" : "Locked during job")
            : (d
                ? "Klick speichert sofort. Keine aktiven Datenbanken auswählen."
                : "Click to save instantly. Avoid live databases."),
        buttons);
  }

  static void scope(SimplexBackups a, Player p) {
    var s = a.settings;
    boolean d = de(p);
    show(
        a,
        p,
        d ? "EINSTELLUNGEN" : "SETTINGS",
        (d ? "Geladene Welten" : "Loaded worlds")
            + "   "
            + s.yes("worlds")
            + "\n+ "
            + s.list("include")
            + "\n− "
            + s.list("exclude")
            + "\n"
            + (d ? "Ordner in backup.properties ändern." : "Edit folders in backup.properties.")
            + "\n"
            + (a.prepared ? "Preflight ✓" : "Preflight —"),
        List.of(
            button(d ? "Zurück" : "Back", "menu"),
            button(d ? "Neu einlesen" : "Reload config", "reload"),
            button(d ? "Plugin-Ordner" : "Plugin folders", "folders 0"),
            button(d ? "Verbindung testen" : "Test connection", "test"),
            button((d ? "Automatik " : "Schedule ") + (s.yes("enabled") ? "OFF" : "ON"), "toggle enabled"),
            button((d ? "Welten " : "Worlds ") + (s.yes("worlds") ? "OFF" : "ON"), "toggle worlds"),
            button("30 min", "interval 30"), button("60 min", "interval 60"),
            button("Google Drive", "drive"),button(d ? "Anmeldung erneuern" : "Reconnect", "connect"),
            button("7 " + (d ? "Tage" : "days"), "keep 7"),
            button("30 " + (d ? "Tage" : "days"), "keep 30")));
  }
}
