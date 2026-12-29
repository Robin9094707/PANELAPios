# Projektübergabe – Simplex Panel & Admin Suite

Arbeitssprache mit dem Besitzer: **Deutsch**. Nutzertexte in App, Plugin und Doku sind Deutsch (Plugin-Spielertexte teils DE/EN).

## Aktueller Stand (29.12.2026)

| Komponente | Version | Ort |
| --- | --- | --- |
| iOS-App „Simplex Panel“ | **6.0.0** (Build 78) | `Panel/`, `Shared/`, `PanelWidgets/`, `project.yml` |
| Paper-Plugin „Simplex Admin Suite“ | **11.0.0** | `Companion/AdminSuite/` |
| Geyser-Extension „SentinelBridge“ | 1.7.0 | `Companion/SentinelBridge/` |
| Geyser-Extension „NameBridge“ | 1.1.0 | `Companion/AdminSuite/geyser-name-bridge/` |
| Starter „SimplexStart“ | 2.2.0 | `Companion/AdminSuite/launcher/` |

Hoster: **UltraServers** (`https://panel.ultraservers.com`, Pterodactyl-Client-API mit `ptlc_`-Schlüsseln). Kinetic wurde in 5.12.0 vollständig entfernt – nicht wieder einbauen.

Was in jeder Version kam: `UPDATE-<App-Version>.md` im Root und `Companion/AdminSuite/UPDATE-<Suite-Version>.md`. Kurzfassung oben in `README.md`, Release-Notes in `RELEASE-NOTES.md` (vom Job `release` übernommen).

## Übergabe 6.0.0 / 11.0.0

[Bedienung und Grenzen](UPDATE-6.0.0.md). Regressionen: `Release1370Harness`, `center-smoke.html`, `Panel600Tests`, UI-Tests `test600…`.

- **Updates:** `UpdateLogic` (rein: Versionen, Kanäle, Dringlichkeit), `PluginSources` (Modrinth, Hangar, Spiget, GitHub, GeyserMC), `PluginUpdates` (`/v1/plugin-updates`, `/sas updates`). Eigene Dateien kommen aus `update.json` des letzten GitHub-Releases, die `scripts/release_index.py` mit `source.json` (Feather/SideStore/AltStore) erzeugt. Repo über numerische ID bzw. alten Namen, GitHub leitet nach einer Umbenennung weiter.
- **Pflichtversion der App:** `app-api.minimum-app-version`, Antwort HTTP 426, `/v1/health` bleibt offen. App: `Core/AppUpdate.swift`, `AppUpdateViews.swift`. Test-Fixtures müssen sich mit mindestens dieser App-Version melden.
- **Admin-Team:** `AdminTeam.java` (`/v1/admin-team`), Modi full/ingame/panel/free, Durchsetzung `admin-team.enforce`. Hauptadmin und OPs sind immer frei. Ohne aktiven Bot wird Discord nicht verlangt.
- **Setup-Link:** `/sas setup [Minuten]`, nur Konsole.
- **Ressourcenpakete:** `PackFiles` (rein), `ResourcePacks` (`/v1/resource-packs`, Wege website → port → external → manual), Bedrock über `PackHost` der Sentinel-Brücke.
- **Shop / Discord-Bot:** `ShopAdmin` (`/v1/shop`), `DiscordBotAdmin` (`/v1/discord-bot`, gibt das Token nie zurück). Web-Seiten der neuen Werkzeuge in `web/center.js`.
- **Neustart:** `RestartBar` (Bossleiste DE/EN). In Tests ohne Server sind Bossleisten `null`.
- **LuckPerms:** `LuckPermsAdmin.explain` (`data/luckperms?player=&check=`), Tracks und Kopieren/Umbenennen in `command()`, Feature `luckperms-v3`.
- **App-Design:** `.panelGlass(shape, interactive:)` in `Design.swift` für alle Glasflächen; neue `theme.*`-Schlüssel sind nur auf dem Gerät, weil `PanelHub` unbekannte Darstellungsschlüssel ablehnt. Kacheln **in** einer Glas-Karte bleiben schlicht (`SuiteToolTile(plain:)`), verschachteltes Glas ließ den Admin-Tab ruckeln. Der Admin-Tab ist bewusst **nicht lazy** (`VStack` + `PanelTileGrid`): `LazyVGrid` in `LazyVStack` in `LazyVStack` hat ihn beim Scrollen eingefroren. `scripts/sample_hangs.sh` schreibt bei hängender App die Codestelle ins CI-Protokoll. Neue Suite-Seiten mit `SuiteCenterLoader` und `.suiteCenterPage`. Ersetzte Werkzeuge stehen in `SuiteToolCatalog.nested`.
- **Echter Start in der CI:** `tools/smoke-paper.py` startet das neueste Paper 26.3 mit dem neuesten Geyser, erst mit dem letzten Release, dann mit den neuen JARs auf denselben Daten. 26.4 läuft als Vorschau mit und bricht den Lauf nicht ab. Geyser 2.13 braucht auf 26.3 ViaVersion.
- **test-830.py** führt alle Tests aus und meldet alle Fehlschläge am Ende.

## Übergabe 5.31.0 / 10.38.0

[Bedienung und Grenzen](UPDATE-5.31.0.md). /v1/admin-access prüft password-grant, password-set und password-reset in AdminDelegation.java. Panel-Freigabe an direkte Teamleitung und Zielkonto binden, Minecraft zusätzlich an UUID. TeamPassword.swift und web/admin.js zeigen generierte Werte nur im Ergebnisdialog. Keine Passwortwerte im Audit oder Kontoverzeichnis. Regressionen in Release1360Harness und access-smoke.html. Letzten Release und Actions-Status auf main prüfen.

## Übergabe 5.30.0 / 10.37.0

Der iOS-Job nutzt macos-26 mit stabilem Xcode und bei Wiederholung macos-26-intel. Der Simulatorstart ist auf zwölf Minuten begrenzt. iOS-Ziel bleibt 26.0, IPA für ARM64.

[Bedienung und Upgrade](UPDATE-5.30.0.md). Teamverwaltung über /v1/admin-access in AdminDelegation.java, AppUsers.java, TeamInvite.swift, SuiteAdminAccess.swift und web/admin.js. Neue optionale Felder recruit, team-child, owner-lock und owner-paused. permissions() liefert für neue Unterkonten den wirksamen Umfang. Gespeicherte Rechte außerhalb einer Teilauswahl erhalten. Keine automatische Vergabe von OP oder LuckPerms. Tests in Release1360Harness, access-smoke.html und Panel5282Tests. Backup-Tests lesen die Version aus plugin.yml. Vor dem nächsten Update main, letzten erfolgreichen Actions-Lauf und Release prüfen.

## Repo-Aufbau

- `Panel/Core` – Modelle und API (`API.swift` = Pterodactyl-Client, `AMPAPI.swift`, `SuiteAPI.swift` = Admin-Suite-API, `UltraServers.swift` = Hoster-Erweiterungen, `ServerProperties.swift`, `WhatsNew.swift`, `Demo.swift` = Demo-Daten).
- `Panel/Views` – SwiftUI (`UltraServersViews.swift`, `Backups.swift`, `Manage.swift`, `MinecraftProperties.swift`, Admin-Suite-Ansichten `Suite*.swift`).
- `PanelTests/Panel<Version>Tests.swift` – Unit-Tests je Release (z. B. `Panel5120Tests`), `PanelUITests/`.
- `Companion/AdminSuite/src/main/java/eu/simplexsmp/adminsuite/` – Plugin. Riesige Hauptklasse `SimplexAdminSuite.java`; Namensschilder/Tabliste in `VisualIdentityManager.java`; App-API in `AppApiManager.java` (Feature-Liste in `/v1/health`); Koppeln in `AppPairing.java`.
- `Companion/AdminSuite/tools/tests/Release<Version>Harness.java` – Regressionstests je Release, registriert in **beiden** Listen in `tools/test-830.py`.

## Bauen und testen

CI (`.github/workflows/ios.yml`) baut bei Push auf `main`, bei PRs und per `workflow_dispatch`:
1. iOS: XcodeGen → unsignierte IPA → Simulator-Tests (nur die in `-only-testing:` gelisteten Klassen! Neue Testklassen dort ergänzen).
2. Plugin: `python3 tools/build-real.py` (echte Paper-API, gepinnte Hashes) + `python3 tools/test-830.py` mit MariaDB.
3. `release` (nur Push auf `main`): veröffentlicht `app-v<Version>` mit IPA, JAR, Quell-ZIPs. Bricht ab, wenn das Tag schon existiert → **App-Version immer erhöhen**.

Lokal in einer Cloud-Sitzung:
- Plugin bauen: `cd Companion/AdminSuite && python3 tools/build-real.py` (Maven Central drosselt manchmal mit 429 → wiederholen; danach `--offline`).
- Plugin-Tests brauchen **Java 25** (Paper-Klassen sind Version 69). Ist nur Java 21 da: Temurin 25 von `api.adoptium.net` laden und vor `PATH` setzen.
- Kein Xcode unter Linux. Reine Foundation-Modelle lassen sich mit einer Linux-Swift-Toolchain (swift.org) plus kleinen Stubs vorab kompilieren; SwiftUI nur über CI.
- IPA/JAR eines Laufs: `gh api repos/Robin9094707/PANELAPios/actions/artifacts/<id>/zip`.

## Konventionen und Fallstricke

- Versionssprung: `project.yml` (`MARKETING_VERSION`, `CURRENT_PROJECT_VERSION` +1), `plugin.yml` + `pom.xml`, JAR-Namen im Workflow, `WhatsNew.releases` (neuester Eintrag zuerst), UPDATE-Dateien, README-Kopf, `RELEASE-NOTES.md`, `changelog.json` (Spielmenü). Die JAR-Namen im Workflow kommen aus den `env`-Werten `SUITE_VERSION`, `BRIDGE_VERSION`, `NAME_VERSION`.
- **Nie mehrere `NavigationLink`s in einer `List`-Zeile** (z. B. Kachel-Grid): iOS öffnet beim Tippen alle nacheinander. Kacheln als Buttons + eine `navigationDestination(item:)` (siehe `SuitePlayerTools.swift`).
- Jedes Werkzeug hat genau einen Einstieg: das Werkzeug-Verzeichnis (`SuiteToolDirectoryView`). Unterseiten verlinken keine Verzeichnis-Werkzeuge erneut; verschachtelte Werkzeuge in `SuiteToolCatalog.nested`.
- **Keine zwei Swift-Dateien mit gleichem Namen** (auch nicht in verschiedenen Ordnern) – Xcode bricht mit „Multiple commands produce …stringsdata“ ab.
- Lange verschachtelte Ausdrücke (Ternaries, heterogene Literale in `map`) sprengen den Swift-Typchecker → in Teilausdrücke zerlegen.
- Swift 5-Modus, iOS 26-SDK, keine Fremdabhängigkeiten.
- Bestehende Daten müssen nach jedem Update weiter funktionieren (Konten, Schlüssel, TLS-Identität, Spielerdaten, Configs). Migrationen nur additiv.
- Commit-/PR-Texte ohne Modellnamen.

## UltraServers-API (Stand 5.12.0)

Ermittelt am Live-Panel (Laravel: vorhandene Route = 401, unbekannte = 404, ohne Login). Antwortformate sind **nicht dokumentiert**, Decoder in `Panel/Core/UltraServers.swift` sind bewusst tolerant. Schreibaktionen sind ohne Konto **nicht live getestet** – meldet der Besitzer Fehler, zeigt die App die Panel-Meldung (z. B. fehlende Felder bei 422); danach die Felder anpassen.

```
GET  servers/{id}/system-backups               automatische Backups (alle 6 h, ~2 Wochen, meist 8 sichtbar)
GET  servers/{id}/system-backups/{b}/download
POST servers/{id}/system-backups/{b}/restore   (sendet truncate + wipe)
GET  servers/{id}/players                      Player Manager (Aktionen laufen als Konsolenbefehle über /command)
GET  servers/{id}/subdomain  · POST subdomain/create (subdomain, domainId) · DELETE subdomain/delete/{id}
GET  servers/{id}/proxy      · POST proxy/create (domain, allocation_id, ssl, letsencrypt …) · DELETE proxy/delete/{id}
GET  servers/{id}/plugins    · GET plugins/versions  · POST plugins/install
GET  servers/{id}/modpacks   · GET modpacks/versions · POST modpacks/install
POST servers/{id}/databases/import
```
Nicht per API gefunden (nur Web-Panel, App verlinkt): Version wechseln/Game Switch, Server-Splitter, SFTP-Import, Config-Editor-Backend, MTR, Tickets.

Hinweis für die Admin-Suite-App-API bei UltraServers: Allocation mit Haken für HTTP-/Voice-/Votifier-Plugins anlegen, sonst filtert der Gcore-DDoS-Schutz.

## Bann-Zentrale & LiteBans (10.20.0 / 5.13.0)

LiteBans ist abgelöst (`litebans-migration.disable-litebans`, Standard an): `LiteBansMigration.java` liest per API/MySQL/H2-Datei einen Snapshot, schaltet LiteBans ab, `BanCommands.java` übernimmt /ban usw. (leitet an `/sas …` weiter). Fälle = gleiche Zeit/Grund/Ersteller; ausgeschlossene IPs (82.165.45.159) werden nie übernommen. `SimplexAdminSuite.BanCenterCore` baut Fälle aus Profil-Feldern `internal-punishments.ban.{case,role,main,…}` + Ultra-Gruppen; `BanCenterApi.java` = `/v1/ban-center`, `/v1/ban-center/player`, `/v1/ban-migration`. Web: `web/bans.js`. App: `SuiteBanCenter.swift`, `SuiteBanMigration.swift`, `SuiteBanCenterModel.swift`. Konsole: `/sas bans`. Test-Paper-Server lokal: Paper 26.3 über fill.papermc.io, Temurin 25.

## 10.23.0 / 5.16.0

- `ServerUpdater.java` – Paper-Updater über fill.papermc.io v3, `/v1/server-updater`; App `SuiteServerUpdaterView`, Web `upkeep.js`.
- `SmartAntiLag.java` – Hotspots/Verursacher/sanfte Maßnahmen, `/v1/anti-lag`; App `SuiteAntiLagView`, Web `upkeep.js`.
- `PlayerMutes.java` – persönliche Stummschaltung (/ignorieren) inkl. versteckter Alts über `confirmedAlts`; Tonmodi in `ChatSilence` (`sounds` in chat-silence.yml).
- Plugin-Updates werden als `<Name>-<Version>.jar` vorgemerkt – Paper übernimmt den Namen (geprüft in `FileProviderSource#checkUpdate`). `PluginFileNaming`, `/v1/plugin-files/overview`.
- App-Logik ohne SwiftUI in `Panel/Core/SuiteUpkeepModel.swift`, Glas-Kacheln in `Design.swift` (`SuiteGlassTileLabel`), Profil-Raster `SuitePlayerTools.swift`.
- MariaDB-Treiber bewusst auf 3.5.x (4.0 erzwingt verify-full TLS).

## 10.24.0 / 5.17.0

- Länder-Zentrale: `LandsAdmin.java` (Lands-API per Reflection – Methodennamen gegen github.com/Angeschossen/LandsAPI geprüft), `LandsApi.java` (`/v1/lands`, `/lands/land`, `/lands/area`, `/lands/player`, POST-Operationen), `LandsFlagTitles.java`. Rechte `data.lands`, `lands.manage`, `lands.delete`. Web `web/lands.js` (alte Seite aus `extras.js` entfernt), App `SuiteLands.swift` + `Core/SuiteLandsModel.swift`, Profil-Abschnitt `SuitePlayerLandsSection`. Länder erstellen gibt die API nicht her.
- Experimentelle Alt-Signale: `IdentitySignals.java` (Skin-Textur-ID, Kontowechsel, `identity-signals.yml`), `AltMatchCacheEngine.Experimental` (Skin, Wechsel, IPv6-/64, ClientRandomId) – nie kaskadensicher, `alt-detection.experimental.*`. Ressourcenpaket-Cache-Fingerprinting bewusst nicht (Client-Exploit, TTDSG).

## 10.25.0–10.27.0 / 5.18.0–5.20.0 (Kurzfassung)

- 10.25: Staff-Chat-Hinweise pro UUID (`/staffnotifications`), Admin-Zugänge mit Vorgesetzten/delegierten Rechten/Pause, MC-/Discord-Verknüpfung als Zugangsvoraussetzung, Zeitbann-Logik für `/ban 3m`.
- 10.26: Homes (SimplexHomes), Bauwerkzeuge (NBT/.schem/Litematica/.mcstructure, Vorschau, Rückgängig mit Journal), Quick Delivery mit Mindest-Onlinezeit.
- 10.27: Strukturen bis 65.536 Blöcke, Platzieren/Rückgängig über mehrere Ticks (256 Blöcke bzw. ~3 ms je Tick).

## 10.28.0 / 5.21.0

- Weltansicht: `WorldViewer.java` (`/v1/world/*`, Chunkformat SXW1 gzip, Kartenkacheln, Live-Spieler, Teleport), gemeinsamer WebGL-Renderer `web/world.js` (Web-Seite + App). App lädt ihn über `/v1/world/viewer.js` in ein WKWebView (`SuiteWorldViewer.swift`, Brücke „suite“ erlaubt nur `world/*`, `SuiteShieldModel.bridgeRequest`). Echte Texturen nur nach Zustimmung (Mojang-Client).
- `JoinShield.java`: IP-Limit (Standard 5), Notfall-Scan, Notfallbann (`/sas notfallbann`, Discord `/notfallbann`), `join-shield.yml`. `LiveMode.java` (`/live`), `CommandVisibility.java` (smart/LuckPerms). Web `web/shield.js`, App `SuiteJoinShield.swift`.
- Alt-Anzeige: nur direkte IP-Historie, Bedrock-Geräte-IDs, starke Signale; `AltIpExclusions.internal` filtert interne IPs; rein experimentell erst ab `EXPERIMENTAL_ONLY_MINIMUM`.
- `PlayerSkins.java` (`/v1/player-skin`, Feature `player-skin-v1`), App `SuiteLiveSkin.swift` + `Core/SuiteSkinLayout.swift`. Anheften: `Core/SuiteToolPins.swift` (Schlüssel `suite.tools.favorites.v1`).
- Menüs: Java-Paper-Dialoge (`menus.java-dialogs`, `NativeTextDialogs.choice`), `MenuAudio`/`MenuStyle.frame`. Admin-Kaskade `admin-access.cascade`. Vanish-Flugfix in `AdminRuntime.restore`.
- Paper-API 26.3 Build 273 (gepinnt in `build-dependencies.json`).
- 10.28.1/5.21.1: `/v1/world/*` hat eigene Ratenlimits (`world-ip:`/`world-key:` in `AppApiManager.handle`) plus `WorldViewer.limit` (240 Chunks/10 s). Batch-Route `/v1/world/chunks?list=cx,cz;…` (≤12, Rahmen „SXWB“, big-endian). Die App-Brücke reicht JSON roh durch (`suite.raw`/`upload`), weil `JSON` 0/1 als Bool dekodiert.
- 10.28.2/5.21.2: In `world.js` keine `blob:`-URLs (die App lädt die Seite per `loadHTMLString` ohne Origin, WebKit blockiert `blob:null/…`) – Bilder über `decodePng` (createImageBitmap/data-URL). `viewerPage` zeigt JS-Fehler als roten Hinweis.

## 10.29.0 / 5.22.0 – öffentliche Website

- `PublicWebsite.java`: eigener `com.sun.net.httpserver` auf `website.port` (Standard 8080, aus), getrennt von MC-Port und App-API. Öffentliche Anfragen fassen Bukkit nie an – Live-Daten baut ein Task alle 5 s (`snapshot`), Verlauf alle 5 min (`website/history.json`). Strenge CSP (`script-src 'self'`), Stile nur per CSSOM.
- Inhalt: `website/site.json` = `{draft, published, revision …}`. `clean()` ist statisch und normalisiert alles nach dem `CATALOG` (Feldarten text/i18n/i18n-long/i18n-html/media/url/color/bool/number/choice/date/datetime/group/list). `DEFAULTS` muss **vor** `CATALOG` stehen (statische Init-Reihenfolge). Vorlage `resources/site/template.json`.
- Renderer `resources/site/site.js` + `site.css` (Pixel-Icons, Pixelschrift, Landschaft, alle Bausteine). Vorschau = eigenständiges Dokument mit eingebetteten Bildern (`previewDocument`, Budget 10 MB wegen 16-MiB-Grenze der App). Web: `/site-preview/<token>` im Sandbox-iframe; App: `POST website/preview` → `GET website/preview?token=` → `loadHTMLString`.
- Admin-API `/v1/website*`, Rechte `data.website`/`website.manage`, Feature `website-v1`. Web `web/website.js` (Studio-Gruppe), App `SuiteWebsite.swift` + `Core/SuiteWebsiteModel.swift`.
- App dekodiert Website-JSON mit `SuiteWebsiteModel.decode` (JSONSerialization + CFBoolean), weil `JSON` 0/1 als Bool liest; das Plugin akzeptiert zusätzlich Bool in Zahlenfeldern.

## 10.30.0 / 5.23.0 – Anti-Spam & Link-Filter

- `ChatCleaner.java` (rein, ohne Bukkit): NFKC, Kapitälchen/negativ eingekreiste Buchstaben, unsichtbare Zeichen (Cf, Hangul-/Braille-Füller), Privatbereich, Zalgo (Akzente auf lateinischer Basis immer weg, sonst ≤2), Lookalikes nur in gemischten Wörtern. Läuft im Chat-Listener nach den Admin-Eingaben (`chatText`), und für `ModerationControl.chatTextCommand`.
- `LinkGuard.java`: Skelett (Formatcodes/Tags weg, alle Lookalikes gefaltet, Punkt-Ersatz, g e s p e r r t → zusammen), dann Kandidaten + Kontextregeln (Abstand, folgendes Wort, Großschreibung, wortähnliche Endungen, Abkürzungen, Dateiendungen, Servernamen). Erkennung wird auf Skelett mit und ohne entfernte Tags ausgeführt. Fehlalarm-/Tarnungslisten in `Release1300Harness` – bei Änderungen beide Listen grün halten.
- Eigene Muster: `LinkGuard.Store` → `link-filter.yml`; `validate` probiert Muster gegen ReDoS-Proben (25 ms), `find` hat 4 ms Budget je Muster (`Timed`-CharSequence). Java memoisiert viele klassische ReDoS-Muster; wirklich langsam sind z. B. `((a+)+)+b`, `(.*?,){11}P`.
- `AntiSpamManager` ist jetzt package-sichtbar (`plugin.antiSpam`), API in `AntiSpamApi.java` (`/v1/anti-spam`, `/v1/anti-spam/test`), Feature `anti-spam-v2`, Rechte `data.anti-spam`/`anti-spam.manage`. Web `web/antispam.js`, App `SuiteAntiSpam.swift` + `Core/SuiteAntiSpamModel.swift` (Zahlen über `SuiteAntiSpamModel.number`, weil `JSON` 0/1 als Bool liest).

## 10.31.0 / 5.24.0 – Homes im Account-Transfer

- `HomeTransfer.java` (rein): plant Kopieren/Verschieben zwischen zwei SimplexHomes-`homes.yml` (merge = eigene behalten, Konflikte `_2`; replace). `AccountTransfer.Options` + `playerData`/`homeMode`/`homeTarget`/`homeNames`; ohne die Felder Verhalten wie vorher.
- SimplexHomes (eigenes Plugin, Quelle 4.1.0-PREMIUM: `PlayerFolderStorage`, Ordner `player-homes/<Name>_<UUID>/homes.yml`, Index `player-homes-index.yml` mit gecachtem `home-count`) liest Homes bei jedem Zugriff neu. Die Suite schreibt unter `synchronized(storage)` über das Transfer-Journal und ruft danach per Reflection `updateHomeCount`. Optionale Methoden in `HomesAdmin.TransferAccess`.
- Nur Homes geht auch online. App `SuiteAccountTransfer.swift` + `Core/SuiteHomeTransferModel.swift`, Web `account-transfer.js`, Spielmenü in `AccountTransfer.options`.

## 10.34.0 / 5.27.0 – Design & Aufräumen

- App: Tab „Verwalten“ (`ManageView`, Zeilen über `ManageRow`) ersetzt „Mehr“ – einziger Einstieg für Backups, Datenbanken, Zeitpläne, Welten, Plugins, Mods, Minecraft-Einstellungen usw. Keine Querverweise auf diese Ziele aus Unterseiten (Worlds, PluginHub, UltraServersHub). Dashboard-Karten `minecraftTools`/`storageTools` bleiben dekodierbar, werden aber nicht mehr angeboten.
- Werkzeugfarben je Gruppe: `SuiteTool.tint` (in `SuiteWorkspace.swift`). Kacheln immer Liquid Glass; neue Listen/Formulare immer mit `.panelScreen()`, keine `.background(.xMaterial)`.
- Ultrabanns: `SuiteToolCatalog.nested(.ultrabans)` bei `ban-center-v1`, Einstieg im Filter-Menü der Bann-Zentrale.
- Plugin: `MenuStyle.javaName`/`javaLore` (Java-Tooltips), `button` (fette erste Zeile), `body`→`structure` (Überschriften/Aufzählungen), neue Bedrock-Icons. `NativeTextDialogs.title/body/label/multiline` für Paper-Dialoge. `DiscordStyle` = Farbpalette + Fußzeile für alle Bot-Embeds.

## 10.35.0 / 5.28.0 – NBT-Editor, Client-Schutz, IP-Limit 10

- NBT: reine Logik in `Panel/Core/NBTEditing.swift` (`NBTEdit`, `NBTSearch`, `NBTDiff`, `NBTInventory`, `NBTPlayerFields`), Ansicht `NBTEditor.swift`. `NBTModel.adoptSuite()` schaltet `playerdata/<UUID>.dat` auf die Suite-Route (`offline-player-nbt-v1`), Server- und Spielerstatus getrennt (früher „player-offline“ im Server-Feld → „Unbekannt“). Plugin `PlayerNbtAccess`: Sicherung `<Datei>.panel-<ms>-<uuid>.bak` vor jedem Schreiben, `/v1/player-nbt/backups|restore` (`player-nbt-backups-v1`).
- `ClientFingerprint.java` (rein): Brand, Kanäle, Probenergebnisse → Urteil VANILLA/LIKELY_VANILLA/UNVERIFIED/MODDED/TAMPERED/CHEAT. `ClientGuard.java`: Vanilla-Pflicht (`client-guard.yml`), automatische Maßnahmen (`client-guard.auto.*`, Standard nur notify), `/v1/client-guard`, `/sas vanilla`. Integritätsproben in `ClientProbeManager.integrity()` (Kanarienschlüssel mit Fallback + `key.jump`-Kontrolle) erkennen Anti-Erkennungs-Mods; selbstabschaltend über `ClientFingerprint.reliable`. Ids mit `sas-` sind intern (Regel „none“).
- `JoinShield.DEFAULT_MAX_PER_IP = 10`, einmalige Migration 5 → 10 (`default-10-migrated`). Ausgeschlossene/interne IPs zählen nie.
- 5.28.1: `NBTModel.start()` lädt nur einmal – `.task` auf der Editor-Startseite läuft beim Zurücknavigieren erneut und hat vorher den Entwurf verworfen. Nie `load()` direkt in `.task`/`onAppear` einer Seite mit Entwurf. `NBTPlayerFields.positionInvalid`/`setPosition` reparieren kaputtes `Pos`.
- 10.35.1/5.28.2: `ClientGuard.ensureProbe` prüft jeden Java-Spieler 10 s nach Beitritt selbst (`client-guard.probe-on-join`), unabhängig von `client-security.probes.auto-on-join`/`join-clients` (leer → `ClientProbeManager.DEFAULT_JOIN`). Diagnose `ClientGuard.diagnostics()`/`ClientProbeManager.joinProblems()`, Reparatur `repair`. Lokaler End-to-End-Test: Paper 26.3 + Python-Bot (Protokoll 777, Paket-IDs aus `--reports`), Roboter-Bestätigung dafür in der Test-Config aus.
- App `SuiteClientGuard.swift` + `Core/SuiteClientGuardModel.swift`, Web `P["client-guard"]` in `shield.js`. Tests `Panel5280Tests`, `Release1350Harness`.

## Zuletzt behoben (10.19.0)

Vertauschte Präfixe/Suffixe über Köpfen und in der Tabliste: Teamname kam aus den ersten 10 UUID-Hexziffern, alle Floodgate-UUIDs beginnen mit `0000000000` → ein gemeinsames Team. Jetzt `VisualIdentityManager.teamName(uuid)` (SHA-256, Präfix `sasafk`, ≤16 Zeichen), `sweep()` räumt alte Teams auf. Außerdem Tablisten-Vergleich gegen den von Paper zurückgelesenen Wert.

## Offene Ideen

- UltraServers-Schreibaktionen mit echtem Konto prüfen und Feldnamen ggf. korrigieren.
- Versions-/Game-Switch-API von UltraServers ermitteln, falls es eine gibt.
- Tabliste optional nach Rang-Gewicht sortieren.
