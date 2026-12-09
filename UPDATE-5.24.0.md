# Simplex Panel 5.24.0 · Admin Suite 10.31.0

Update: neue JAR in `plugins/` legen, Server neu starten, App aktualisieren. Alle Daten (Konten, Schlüssel, TLS-Identität, Spielerdaten, Homes, Transfer-Sicherungen, Configs) bleiben erhalten. Es gibt keine neuen Config-Schlüssel. SimplexHomes bleibt ein eigenes Plugin und muss nicht geändert werden (geprüft mit SimplexHomes 4.1.0-PREMIUM).

## Homes im Account-Transfer

Unter **Spieler → Account-Transfer** (App, Webpanel und Admin-Menü im Spiel) wählst du jetzt, was übertragen wird:

- **Spielerdaten**: der bisherige Tausch von Inventar, Endertruhe, Fortschritten und Statistiken, optional mit Simplex Points, LuckPerms, Multiverse und Essentials-Homes. Ist jetzt abwählbar.
- **SimplexHomes**: Homes vom alten auf den neuen Account **kopieren** (der alte behält sie) oder **verschieben** (der alte verliert sie).
- Beides zusammen, nur Spielerdaten oder **nur Homes**. Nur Homes klappt auch, wenn die Spieler online sind.

### Vorhandene Homes auf dem neuen Account
Die Vorschau zeigt alle Homes beider Accounts. Hat der neue Account schon Homes, entscheidest du vor der Übertragung:

- **Behalten und hinzufügen**: Die eigenen Homes bleiben, die übertragenen kommen dazu. Gleiche Namen (ohne Groß-/Kleinschreibung) bekommen `_2`, `_3` …; die Vorschau zeigt den neuen Namen.
- **Komplett ersetzen**: Der neue Account hat danach genau die übertragenen Homes. Die bisherigen landen in der Transfer-Sicherung.

### Einzelne Homes
In der Vorschau lassen sich Homes abwählen („Auswahl übernehmen“ berechnet neu). Abgewählte Homes bleiben beim alten Account. Favoriten, Reihenfolge, Welt, Position und Erstelldatum werden übernommen, der Besitzer wird auf den neuen Account gesetzt (`transferred-from` merkt sich die Herkunft). Liegt das Ergebnis über dem Home-Limit des neuen Accounts, erscheint ein Hinweis.

### Sicherheit
- Die Suite schreibt `plugins/SimplexHomes/player-homes/<Name>_<UUID>/homes.yml` direkt, während sie die Speichersperre von SimplexHomes hält. SimplexHomes liest die Datei bei jedem Zugriff neu, die Home-Zähler im Index werden danach aktualisiert.
- Beide Home-Dateien kommen in dasselbe Transfer-Journal wie die Spielerdateien (`plugins/SimplexAdminSuite/account-transfers/<ID>`). Bricht der Server mittendrin ab, wird beim nächsten Start alles zusammen zurückgesetzt.
- Hat sich eine Home-Datei seit der Vorschau geändert (z. B. der Spieler hat ein Home gesetzt), wird nichts geschrieben und eine neue Vorschau verlangt.
- Bestätigung weiterhin mit `TAUSCHEN`, Vorschau 90 Sekunden gültig, nur Hauptadmin bzw. Vollzugriffsschlüssel.

Ältere App- oder Webpanel-Versionen funktionieren weiter: Ohne die neuen Felder verhält sich der Transfer genau wie bisher.
