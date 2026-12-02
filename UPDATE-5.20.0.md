# Simplex Panel 5.20.0 und Admin Suite 10.27.0

- Strukturdateien unterstützen bis zu **65.536 Nicht-Luft-Blöcke** pro Platzierung. Die bestehenden Grenzen von 8 MiB pro Upload, 192 Blöcken pro Achse und 262.144 Positionen für das Formatvolumen gelten weiterhin. Die Kopierauswahl im Spiel hat weiterhin ein separates Volumenlimit von 32.768 Positionen.
- Platzieren und Rückgängig prüfen und ändern Blöcke über mehrere Server-Ticks. Die Suite prüft bis zu 256 Blöcke pro Tick und unterbricht einen Durchgang nach einem Zeitbudget von ungefähr drei Millisekunden. Jeder bestätigte Auftrag erhält ein Journal, bevor die Suite die ersten Blöcke setzt.
- Die Ziel-Chunks müssen geladen sein. Während eines Auftrags bleiben betroffene Chunks geladen. Die Suite verarbeitet einen Auftrag gleichzeitig und prüft beim Schreiben erneut, ob Zielblöcke inzwischen bearbeitet wurden.
- App, Web und `/sas struktur status` zeigen den Fortschritt. Bereits gespeicherte Platzierungen lassen sich mit der neuen Version verwalten und rückgängig machen.
- Für das Update den Server anhalten, die Admin-Suite-JAR austauschen und den Plugin-Datenordner beibehalten. Die unsignierte IPA verwendet weiterhin die Bundle-ID `eu.simplexsmp.panel`.
