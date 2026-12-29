# Simplex Panel 6.0.0 (78) und Admin Suite 11.0.0

## Installieren

1. Server stoppen, Backup anlegen.
2. In `plugins/` die alte Suite-JAR durch `SimplexAdminSuite-11.0.0.jar` ersetzen. Datenordner behalten.
3. Nur mit Geyser: in `plugins/Geyser-Spigot/extensions/` die alten Brücken durch `SimplexSentinelBridge-1.7.0.jar` und `SimplexNameBridge-1.1.0.jar` ersetzen.
4. `SimplexStart.jar` ersetzen. Die alte Datei funktioniert auch weiter.
5. Server starten und die neue IPA über die alte App installieren.

Konten, Schlüssel, Rollen, Spielerdaten und Einstellungen bleiben erhalten. App 6.0.0 ist Pflicht: Ältere Versionen erhalten in der Admin Suite einen Hinweis mit Download-Link. Die Grenze änderst du mit `/sas app minimum <Version|off>`.

**Geyser und ViaVersion:** Geyser 2.13 erwartet Minecraft 26.4.1. Auf einem Server mit Paper 26.3 brauchst du für Bedrock-Spieler zusätzlich ViaVersion. Die Update-Zentrale warnt, wenn es fehlt.

## Einrichten ohne Umwege

`/sas setup` in der Serverkonsole erstellt einen einmaligen Link für den Hauptadmin. Den Link auf dem iPhone öffnen oder in der App unter **Einstellungen → Setup-Link einlösen** einfügen. Er gilt 30 Minuten.

## App

- **Admin-Tab:** Alle Werkzeuge liegen direkt auf der Seite und lassen sich nach Gruppen einklappen. Oben stehen Neustart, Wartung, Chat, Welten speichern und Ankündigung.
- **Einstellungen:** nach Themen geordnet. Unter **Farben, Liquid Glass & Icon** stellst du Glasart, Tönung, Rand, Ecken und Hintergrund mit Vorschau ein.
- **App-Updates:** Die App sucht täglich auf GitHub. Installieren mit Feather, SideStore, AltStore oder LiveContainer. Ohne diese Apps lässt sich die IPA laden und teilen.
- **Staff-Chat:** antworten, reagieren, bearbeiten, löschen, anheften und suchen. Discord erhält dieselben Änderungen.

## Update-Zentrale

Sucht installierte Plugins auf Modrinth, Hangar, SpigotMC, GitHub und GeyserMC. Sicherheits- und Absturzkorrekturen stehen oben.

- **Vormerken** lädt die Datei, prüft sie und legt sie in den Update-Ordner. Paper tauscht sie beim nächsten Start aus.
- **Sichere Updates** haben eine Prüfsumme, passen zur Minecraft-Version und machen keinen großen Versionssprung.
- Bei Plugins ohne Treffer lässt sich eine feste Quelle hinterlegen. Kostenpflichtige Plugins werden nur gemeldet.
- Suite, SimplexStart und die Geyser-Brücken kommen aus dem eigenen GitHub-Release.

Automatisches Vormerken ist zunächst aus. Der Server-Updater sucht täglich nach neuen Paper-Builds derselben Minecraft-Version. Versionswechsel bleiben aus, bis du sie erlaubst.

## Admin-Team

Eine Liste zeigt Minecraft, Discord und Panel-Konto jeder Person. Neue Admins brauchen standardmäßig alle drei. Je Person kannst du „Nur im Spiel“, „Nur Panel“ oder „Frei“ wählen.

Bestehende Admins behalten Rolle und Rechte. Fehlt eine Verknüpfung, pausieren die Rechte, bis sie ergänzt ist. Hauptadmin und Server-Operatoren sind immer freigeschaltet. Der Hauptadmin verknüpft Discord-ID und Minecraft-Konto bei Bedarf selbst. Ist der Discord-Bot aus, wird Discord nicht verlangt.

## Ressourcenpakete

Java- und Bedrock-Pakete hochladen, Textdateien bearbeiten und verteilen. Java-Spieler erhalten Änderungen sofort, Bedrock-Spieler beim nächsten Beitritt. Die Suite nimmt den ersten Weg, der bei Spielern funktioniert: Website, eigener Port, externer Host oder eigene Adresse. Externe Hosts sind aus, weil Pakete dort öffentlich liegen.

## Weitere Neuerungen

- **Neustart:** Countdown als Bossleiste auf Deutsch oder Englisch, ohne Titel im Sekundentakt.
- **Shop:** Artikel mit Item-Bildern, Kategorien und Reihenfolge verwalten. `/shop` ist neu gestaltet.
- **Discord-Bot:** Verbindung, Kanäle und Meldungen in App und Web einstellen.
- **Ränge & Rechte:** Gruppen kopieren und umbenennen, Beförderungsleitern bearbeiten und nachsehen, warum jemand ein Recht hat.
- **Werbe-Zentrale:** nach Orten, Texten, Verlauf und Optionen getrennt. Der am längsten fällige Ort steht oben.
- **Länder & Homes:** Länder nach dem Besitzer sortieren, der am längsten weg ist. Spieler nach der Zahl ihrer Homes sortieren.
- **Welten-Trimmer:** arbeitet nur mit Weltformaten der bekannten Versionsfamilie und stoppt bei unbekannten.

## Grenzen

- Geprüft mit Start auf Paper 26.3 (Build 278) und der Beta 26.4.1 (Build 94), jeweils mit Geyser 2.13.0 und Daten der Vorversion. Den Wechsel auf 26.4 erst mit einer stabilen Paper-Version machen.
- iOS installiert Apps nicht selbst. Die Installation übernimmt immer Feather oder eine andere Signier-App.
- Bei SpigotMC-Plugins ohne freien Download zeigt die Update-Zentrale nur den Link.
- Bedrock-Pakete brauchen für den Wechsel beim nächsten Beitritt die Sentinel-Brücke 1.7.0. Ohne sie gelten Änderungen nach einem Neustart.
