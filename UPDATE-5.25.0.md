## Panel 5.25.0 und Admin Suite 10.32.0

Plugins und Updates nach Namen, Dateinamen oder Version durchsuchen. Die Sammelaktion berücksichtigt nur angezeigte Treffer. Die Admin-Zentrale bietet eine kompakte Ansicht, Filter für Spielerrechte und eine Übersicht der Änderungen an App-Rechten.

Im Welten-Trimmer können berechtigte Admins in App und Web eine Warnschwelle je Dimension einstellen. Die Prüfung startet beim Speichern und läuft alle 15 Minuten. Der Trimmer löscht weiterhin nur nach manueller Freigabe.

### Einrichtung und Update

- Plugin bei gestopptem Server ersetzen, Datenordner behalten, App mit derselben Identität aktualisieren. Vorher sichern. Keine Umwandlung von Konten, Welten oder bestehenden Konfigurationsdateien.
- Die Warnung ist anfangs aus. Unter Welten-Trimmer ganze GiB festlegen. 0 deaktiviert die Prüfung. Für Änderungen sind data.world-trim, world-trim.run und manage oder full erforderlich.
- Für Bark die Admin-Hinweise abonnieren und Leserechte für den Trimmer vergeben. Für Discord einen internen Alarmkanal unter discord-bot.alerts.channel-id setzen. Beide Wege sind kombinierbar.
- Die Schwelle gilt für jede erkannte Dimension einzeln. Nach einer Meldung wird sie unter 95 % erneut scharf. Der Versandversuch bleibt über Neustarts in world-trimmer/size-watch.properties gespeichert. Bei fehlender Zustellung im Serverlog nachsehen. Keine Zustellgarantie.
- Java-Auswahlmenüs warten beim Wechsel auf die Folgeansicht. Die Mausposition bestimmt der Client. Inventar-Fallback und Bedrock bleiben erhalten.
- /sas ban Alex 7d Griefing, /sas ban Alex permanent Griefing und /sas unban Alex. Die Kurzformen /ban und /unban stehen bei aktivierter Befehlsübernahme zur Verfügung. Zeitbanns prüfen das tempban-Recht.
- Client-Check behandelt ungültige Antworten als unklar. Interne Anschlussnetze liefern keine experimentellen Alt-Hinweise. Discord-Kanalnachrichten berücksichtigen kurze Rate-Limits.
- Ziel ist Paper 26.3. Vor dem Produktiveinsatz mit 26.4 separat testen. Für ein Rollback die vorherige JAR und App verwenden. Die neue Warnungsdatei wird von älteren Versionen ignoriert.
