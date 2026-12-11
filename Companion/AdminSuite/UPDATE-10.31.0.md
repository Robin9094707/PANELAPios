# Simplex Admin Suite 10.31.0

Account-Transfer mit SimplexHomes: Spielerdaten, nur Homes oder beides; Homes kopieren oder verschieben; vorhandene Homes des neuen Accounts behalten (Namenskonflikte → `_2`) oder ersetzen; einzelne Homes wählbar. App 5.24.0 und Webpanel zeigen beide Home-Listen in der Vorschau. Details: [UPDATE-5.24.0.md](../../UPDATE-5.24.0.md).

Neu: `HomeTransfer` (reine Planung auf zwei `homes.yml`, ohne Server). `HomesAdmin` bekommt optionale Reflection-Zugriffe (`ensurePlayer`, `hasLegacyHomes`, `loadHomes`, private `updateHomeCount`); fehlen sie, bleibt die Home-Verwaltung nutzbar und nur die Übertragung ist aus (`simplexHomes: false` in `GET /v1/account-transfer`).

`AccountTransfer.Options` hat zusätzlich `playerData` (Standard an), `homeMode` (`off`/`copy`/`move`), `homeTarget` (`merge`/`replace`) und `homeNames` (leer = alle). Die Vorschau liefert `simplexHomes` (Quelle, vorhandene Homes, neue Namen, Ergebnis, Limit). Beim Ausführen legt die Suite den Zielordner über SimplexHomes an, plant neu, prüft die Revision und schreibt Spielerdateien und Home-Dateien in einem Journal unter `synchronized(storage)`.

Test: `tools/tests/Release1310Harness.java`; live geprüft auf Paper 26.3 mit SimplexHomes 4.1.0-PREMIUM (kopieren + behalten, verschieben + ersetzen mit Einzelauswahl, Index-Zähler).
