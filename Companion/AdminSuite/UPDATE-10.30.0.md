# Simplex Admin Suite 10.30.0

Anti-Spam komplett überarbeitet: neuer Link-Filter ohne Fehlalarme bei normalen Sätzen, Erkennung von Domains, IPs, Einladungen und getarnten Schreibweisen, Chat-Bereinigung vor allen Filtern, eigene Regex-Muster mit Zeitbudget. App 5.23.0 und Webpanel haben ein neues Werkzeug „Anti-Spam & Link-Filter“. Details: [UPDATE-5.23.0.md](../../UPDATE-5.23.0.md).

Neue Klassen: `ChatCleaner` (Bereinigung, reine Funktion), `LinkGuard` (Erkennung, eigene Muster, `link-filter.yml`), `AntiSpamApi` (`/v1/anti-spam`). `AntiSpamManager` in `SimplexAdminSuite` nutzt beide; das alte Einzel-Regex `LINK` ist entfernt.

Chat-Pipeline: `antiSpam.clean()` läuft nach den Admin-Eingaben (Passwörter, Formulare bleiben unberührt) und vor PowerBot, Mute, Keyword-Filter und Anti-Spam; die bereinigte Nachricht wird gesetzt. Text-Befehle (`ModerationControl.chatTextCommand`) werden im Befehls-Listener ebenso bereinigt und – außer mit Bypass – per `inspectLinks` geprüft.

Befehl `/sas linkfilter [status|test <Nachricht>]` (Recht `simplexadminsuite.antispam`, auch Konsole).

Neue Config-Schlüssel unter `anti-spam.links` (`detect-ips`, `detect-obfuscated`, `detect-server-names`, `check-private-messages`), `anti-spam.clean-chat.*` und `anti-spam.messages.empty-after-clean`. Fehlen sie, gelten die Standardwerte. Neue Datei `link-filter.yml` (nur wenn Muster angelegt werden).

App-API: `GET /v1/anti-spam?log=1..500`, `POST /v1/anti-spam` (`settings`, `rule-add`, `rule-update`, `rule-delete`, `clear-log`), `POST /v1/anti-spam/test`; Feature `anti-spam-v2`; Rechte `data.anti-spam`, `anti-spam.manage`. Webpanel: `web/antispam.js`.

Tests: `tools/tests/Release1300Harness.java` (über 60 normale Sätze ohne Fehlalarm, über 60 Links/Tarnungen, Erlaubt-Listen, Muster inkl. ReDoS-Ablehnung und Zeitbudget, Speicherung, Bereinigung, Formatcodes).
