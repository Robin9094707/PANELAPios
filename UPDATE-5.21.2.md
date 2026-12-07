# Simplex Panel 5.21.2 · Admin Suite 10.28.2

Fehlerbehebung: Die 2D-Karte (und die Texturen der 3D-Welt) blieben in der App leer, im Web funktionierten sie. Update: JAR tauschen, Server neu starten, App aktualisieren. Alle Daten bleiben erhalten.

- **Ursache.** Die App zeigt die Weltansicht als lokale Seite ohne Herkunft an. Kartenkacheln und Texturatlas wurden über `blob:`-Adressen geladen, die WebKit in solchen Seiten blockiert. Kacheln, deren Laden fehlschlug, wurden außerdem nie neu versucht.
- **Behebung.** Bilder werden jetzt direkt dekodiert (`createImageBitmap`, sonst `data:`-Adresse). Fehlgeschlagene Kacheln werden nach 5 Sekunden neu geladen.
- **Diagnose.** Skriptfehler erscheinen als roter Hinweis in der Weltansicht der App.
