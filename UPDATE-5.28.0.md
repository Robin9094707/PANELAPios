# Simplex Panel 5.28.0 · Admin Suite 10.35.0

NBT-Editor, Client-Schutz & Vanilla-Pflicht, IP-Limit 10. Alle Migrationen sind additiv: Konten, Schlüssel, TLS-Identität, Kopplungen, angeheftete Werkzeuge, Dashboard-Layouts, Spielerdaten und Configs funktionieren weiter.

## Installation

1. Server stoppen und wie gewohnt eine Kopie von Welten, Plugins und Datenbanken anlegen.
2. `SimplexAdminSuite-10.34.0.jar` (bzw. 10.33.0) durch `SimplexAdminSuite-10.35.0.jar` ersetzen. In `plugins` darf genau eine `SimplexAdminSuite-*.jar` liegen. Datenordner behalten.
3. Server starten. Neue Config-Schlüssel (`client-guard.*`) werden mit sicheren Standardwerten ergänzt: Erkennung an, automatische Maßnahmen nur „Team benachrichtigen“.
4. IPA signieren und installieren. Sie kann über die bestehende App installiert werden.

## App 5.28.0

- **NBT-Editor neu**: Bereich „Spielerzustand“ mit Leben, Hunger, Sättigung, XP-Level, Spielmodus, Dimension, Position und Fähigkeiten (Fliegen, unverwundbar …). Inventar und Endertruhe als Liste: Items hinzufügen, Anzahl ändern, entfernen. Im Baum: Felder hinzufügen, umbenennen, duplizieren, löschen (Wischen oder Kontextmenü), Listeneinträge verschieben, Suche über die ganze Datei.
- **Rückgängig/Wiederholen** (bis zu 50 Schritte), **Änderungsliste** vor dem Anwenden (neu/gelöscht/geändert mit altem und neuem Wert), „Alles verwerfen“.
- **Offline-Spieler bei laufendem Server**: Öffnest du eine `playerdata/<UUID>.dat` und ist eine Admin Suite mit `offline-player-nbt-v1` gekoppelt, schreibt die App über die Suite. Anwenden ist nur gesperrt, solange genau dieser Spieler online ist. Ohne Suite gilt weiterhin: Server stoppen.
- **Sicherungen**: Die Suite sichert vor jedem Schreiben die alte Datei. Die letzten Sicherungen stehen im Editor und lassen sich wiederherstellen.
- **Status-Anzeige korrigiert**: Server und Spieler haben jetzt getrennte Anzeigen. Das gelbe „Unbekannt“ entstand, weil der Spielerstatus („player-offline“) im Server-Feld landete.
- **Client-Schutz & Vanilla-Pflicht** (Werkzeug-Verzeichnis → Moderation): Einschränkungen verwalten, Java-Spieler online mit Ergebnis (Vanilla, Mods, Cheat, manipuliert), Prüfung starten, Vanilla-Pflicht auferlegen oder aufheben, automatische Maßnahmen und erlaubte Kanäle einstellen, Ereignisse.

## Admin Suite 10.35.0

### Client-Schutz (`client-guard.*`, `client-guard.yml`)

Jeder Java-Client bekommt einen Fingerabdruck aus mehreren unabhängigen Signalen:

| Signal | Erkennt |
| --- | --- |
| Client-Brand | fabric, forge, quilt, lunar, feather, badlion, labymod … sowie Cheat-Namen (meteor, wurst, aristois …) |
| Registrierte Plugin-Kanäle (auch nachträglich) | Voice Chat, Fabric API, Xaero, Litematica, Jade, ViaFabric, Meteor u. v. m. Ein „vanilla“-Brand mit Mod-Kanälen gilt als **gefälscht**. |
| Schild-Proben (Übersetzungs-/Tastenbelegungs-Schlüssel) | Meteor (`key.meteor-client.open-gui` mit Fallback), weitere Cheat- und Hilfs-Mods aus `client-probes.yml` |
| Integritätsproben | Anti-Erkennungs-Mods (OpSec, Hidden-Meteor, ExploitPreventer): ein zufälliger Schlüssel, den kein Client kennt, muss wie Vanilla den Fallback liefern; ein Vanilla-Schlüssel muss übersetzt werden. Abweichung = Client manipuliert die Antwort. |
| Fehlender Brand nach 10 s | Clients, die den Brand unterdrücken |

Die Integritätsproben schalten sich selbst ab, wenn mehr als 40 % der Vanilla-Clients sie nicht bestehen (z. B. nach einem Minecraft-Update), damit es keine Fehlalarme gibt. Bedrock-Spieler sind ausgenommen.

**Automatische Maßnahmen** getrennt für „Cheat“, „manipuliert“ und „Mods“: nichts, Team benachrichtigen, trennen, Vanilla-Pflicht auferlegen oder bannen, jeweils mit Dauer. Standard: Cheat und manipuliert = benachrichtigen, Mods = nichts.

### Vanilla-Pflicht

- `/sas vanilla <Spieler> [30m|7d|dauerhaft] [Grund]`, `/sas vanilla aufheben <Spieler>`, `/sas vanilla liste`, `/sas vanilla prüfen <Spieler>`, `/sas vanilla status <Spieler>`. Recht `simplexadminsuite.clientguard`.
- Wirkt auch offline (beim nächsten Beitritt). Der Spieler wird getrennt, sobald ein Mod-Signal auftaucht – auch später im Spiel, z. B. wenn Voice Chat nachträglich einen Kanal registriert.
- Mit `vanilla-only.require-verification` (Standard an) muss der Client außerdem die Schild-Prüfung beantworten. Erlaubte Kanäle (`vanilla-only.allowed-channels`, z. B. `voicechat:*`) lassen sich freigeben.
- App-API: `GET /v1/client-guard`, `GET /v1/client-guard/player?player=`, `POST /v1/client-guard` (`restrict`, `lift`, `probe`, `settings`). Rechte `data.client-guard` (Moderator-Vorlage) und `client-guard.manage` (Admin-Vorlage). Feature `client-guard-v1`. Web-Panel: Seite „Client-Schutz & Vanilla-Pflicht“.

### IP-Limit

- Standard jetzt **10 Konten je IP** (`join-shield.ip-limit.max-online-per-ip`). Ein unveränderter alter Standardwert 5 wird einmalig auf 10 gehoben (Merker `default-10-migrated`); selbst gewählte Werte bleiben.
- Die interne Server-IP und alle in der Alt-Erkennung ausgeschlossenen IPs zählen nicht zum Limit.

### NBT

- `POST /v1/player-nbt/write` prüft die Datei vor dem Schreiben und legt `<Datei>.panel-<Zeit>-<ID>.bak` an. Neu: `GET /v1/player-nbt/backups`, `POST /v1/player-nbt/restore` (Feature `player-nbt-backups-v1`).

### Grenzen der Erkennung

- Ein gut gemachter Client kann jede Antwort fälschen. Darum ist keine Einzelprüfung allein entscheidend, und Maßnahmen sind optional.
- „Known Packs“ aus der Konfigurationsphase sind über die Paper-API nicht lesbar und werden nicht genutzt.
- Ressourcenpaket-Cache-Fingerprinting bleibt bewusst aus (Client-Exploit, TTDSG).

## Geprüft

- Plugin mit echter Paper-API 26.3 gebaut, alle Regressions-Harnesses inkl. `Release1350Harness` grün.
- App: CI baut die IPA und führt die Simulator-Tests inkl. `Panel5280Tests` aus.
