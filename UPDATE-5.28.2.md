# Simplex Panel 5.28.2 · Admin Suite 10.35.1

Fehlerbehebung für den Client-Schutz. Keine Datenmigration; ein neuer Config-Schlüssel `client-guard.probe-on-join` (Standard `true`) wird automatisch ergänzt.

## Behoben: „Beim Beitritt wird niemand geprüft“

Die Schild-Prüfung beim Beitritt hing bisher allein an den älteren Schaltern `client-security.probes.enabled`, `client-security.probes.auto-on-join` und der Liste `client-security.probes.join-clients` (auch im Spielmenü „Automatisch beim Join“). Waren diese auf einem bestehenden Server aus oder leer, lief keine Prüfung – ohne Hinweis.

- **Client-Schutz prüft selbst**: 10 Sekunden nach dem Beitritt (bzw. nach der Roboter-Bestätigung) bekommt jeder Java-Spieler ohne Ergebnis die Cheat-Proben – die eingestellte Join-Liste oder, wenn sie leer ist, Meteor, LiquidBounce, Wurst, Freecam, XRay und ChestESP plus Integritätsproben. Wiederholt bis zu 5 Minuten, danach Warnung in der Konsole mit Ursache.
- **Prüfstatus** in App, Web und `/sas vanilla diagnose`: zeigt abgeschaltete Proben, ausgeschaltete Auto-Prüfung, leere Join-Liste, deaktivierte Meteor-Regel, fehlenden Paketadapter und je Spieler den Stand („Prüfung läuft“, „Geprüft 15:19:50“, „Wartet auf Roboter-Bestätigung“ …).
- **Reparieren**: Knopf in App/Web oder `/sas vanilla reparieren` schaltet Proben und Auto-Prüfung ein, aktiviert die Standard-Cheat-Proben und prüft alle Online-Spieler ohne Ergebnis.
- Schalter „Jeden Java-Spieler beim Beitritt prüfen“ (`client-guard.probe-on-join`).

## Getestet

Auf einem echten Paper-26.3-Server (Build 277) mit simulierten Clients: Vanilla → „Vanilla (geprüft)“, Meteor → erkannt und getrennt, Anti-Erkennungs-Mod → erkannt, Voice-Chat-Kanal mit „vanilla“-Brand → „Manipulierter Client“. Mit `auto-on-join: false` prüft der Client-Schutz nach 10 s selbst.

## Installation

`SimplexAdminSuite-10.35.0.jar` durch `SimplexAdminSuite-10.35.1.jar` ersetzen, Server neu starten. IPA wie gewohnt signieren und installieren.
