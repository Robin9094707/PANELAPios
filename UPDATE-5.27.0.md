# Simplex Panel 5.27.0 · Admin Suite 10.34.0

Quality-of-Life- und Design-Update. Keine neuen Datenformate, keine Migration nötig: Konten, Schlüssel, TLS-Identität, Kopplungen, angeheftete Werkzeuge, Dashboard-Layouts, Spielerdaten und Configs bleiben unverändert.

## Installation

1. Server stoppen und wie gewohnt eine Kopie von Welten, Plugins und Datenbanken anlegen.
2. `SimplexAdminSuite-10.33.0.jar` durch `SimplexAdminSuite-10.34.0.jar` ersetzen. In `plugins` darf genau eine `SimplexAdminSuite-*.jar` liegen. `SimplexStart.jar` aus dem Release daneben aktualisieren, falls verwendet. Datenordner behalten.
3. Server starten. Es gibt keine neuen Config-Schlüssel.
4. IPA signieren und installieren. Die App kann über die bestehende App 5.26.0 installiert werden.

## App 5.27.0

- **Tab „Verwalten“ statt „Mehr“**: ein einziger Server-Hub mit Backups (manuell + automatisch), Datenbanken, Zeitplänen, Live-Aktivität, Welten, Minecraft-Einstellungen, Plugins, Mods, Netzwerk, Mitbenutzern, Startparametern, Aktivitäten, Admin-Suite-Kopplung und UltraServers. Jede Zeile hat ein farbiges Symbol und eine kurze Erklärung.
- **Doppelte Menüpunkte entfernt**: Backups, Minecraft-Einstellungen, Plugins, Mods, Ports und Datenbanken gibt es jeweils nur noch einmal. Die Übersichtskarten „Minecraft-Werkzeuge“ und „Dateien, Backups & Datenbanken“ entfallen (gespeicherte Layouts bleiben lesbar, die Karten werden einfach übersprungen). Der UltraServers-Bereich zeigt nur noch Hoster-eigene Funktionen. Die Spieler-/Statistik-Links unter „Verwalten“ entfallen, weil sie im Tab „Admin“ liegen.
- **Ultrabanns** liegen in der Bann-Zentrale (Filter-Menü), statt als zweite Kachel. Über die Suche bleiben sie auffindbar. Ältere Suites ohne Bann-Zentrale behalten die Kachel.
- **Einheitliches Liquid-Glass-Design**: Werkzeug-Kacheln mit Farbverlauf-Symbol und Glasfläche, jede Werkzeuggruppe hat eine eigene Farbe. 22 Unterseiten (u. a. Update-Prüfung, Quellenzuordnung, Werbe-Editor, Bann aufheben, IP-Fehlbann, Stichwörter, Website-Bausteine, App-Benutzer, Mod-Details) nutzen jetzt den gemeinsamen Hintergrund. Verbliebene Material-Flächen sind durch Liquid Glass ersetzt.

## Admin Suite 10.34.0

- **Bedrock-Formulare**: Erste Zeile jedes Knopfs fett, Detailzeilen normal. Zeilen, die mit „:“ enden, werden zu gelben Zwischenüberschriften, „- “ wird zu „•“. Neue Symbole für Homes, Tickets, Shop/Punkte, Länder, Strukturen und Nachrichten.
- **Java-Inventarmenüs**: Namen fett, Details grau, Klickhinweise („»“, „Linksklick …“) aqua, Überschriften gelb, positive Zustände grün, Warnungen und Löschaktionen rot. Rahmen wie bisher.
- **Paper-Dialoge**: Kopfzeile in Akzentfarbe, gegliederter Text, rote Knöpfe für Löschaktionen, breitere Knöpfe bei wenigen Optionen, Escape schließt überall. Lange oder mehrzeilige Werte bekommen ein mehrzeiliges Eingabefeld.
- **Discord-Bot**: gemeinsame Farbpalette, Fußzeile „Name · Bereich · Version“ und Zeitstempel in Sicherheitswarnungen, VPN-, Moderations- und Admin-Protokollen, Bestätigungen und Admin-Antworten. Die Fußzeile verwendet `branding.display-name` statt des fest eingetragenen „Simplex SMP“.

## Geprüft

- Plugin mit echter Paper-API 26.3 gebaut, alle Regressions-Harnesses inkl. `Release1340Harness` (MariaDB) grün, Backup-/Launcher-Tests grün, Start auf einem echten Paper-26.3-Server.
- App: CI baut die IPA und führt die Simulator-Tests inkl. `Panel5270Tests` aus.

## Rückkehr

JAR 10.33.0 wieder einsetzen. Es wurden keine Daten umgeschrieben.
