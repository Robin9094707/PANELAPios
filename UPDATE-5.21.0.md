# Simplex Panel 5.21.0 · Admin Suite 10.28.0

Update: neue JAR in `plugins/` legen, Server neu starten, App aktualisieren. Alle Daten (Konten, Schlüssel, TLS-Identität, Spielerdaten, Banns, Configs) bleiben erhalten; neue Config-Abschnitte werden ergänzt.

## Weltansicht (App & Web)
- 2D-Karte (Kacheln je 128×128 Blöcke, auf der Festplatte zwischengespeichert) und begehbare 3D-Welt (Laufen mit Schwerkraft oder Fliegen, Joystick auf dem Handy, WASD/Maus im Browser).
- Chunks werden nur geladen, wo man hinläuft, und hinter der Sichtweite wieder freigegeben (Greedy-Meshing, kompaktes Binärformat, gzip).
- Live-Positionen aller Spieler, Spieler folgen, optional teleportieren (`world-viewer.teleport`).
- Echte Minecraft-Texturen nach Zustimmung (Mojang-Client wird einmal geladen, nur Blocktexturen bleiben), sonst Kartenfarben.
- Rechte: `data.world-viewer`, `world-viewer.teleport`, `world-viewer.textures`. Die App nutzt denselben Renderer wie das Webpanel über ihre gepinnte Verbindung.

## Beitrittsschutz
- IP-Limit: standardmäßig höchstens 5 Konten gleichzeitig je IP. Darüber startet ein Notfall-Scan (neue Konten, schnelle Beitritte, ähnliche Namen) und sperrt bei Bot-Verdacht neue Konten dieser IP.
- Notfallbann: `/sas notfallbann [30m]`, Ende mit `/sas notfallbann aus`. Auch in App, Web und Discord (`/notfallbann`).
- Ausgeschlossene IPs (Alt-Ausnahmen) zählen nie – weder für Limit, Alts noch Banns.

## Live-Modus
`/live [30m|1h|an] [chat]`, `/live aus`. Staff-Chat, Reports, Tickets und Alarme sind stumm; der öffentliche Chat nur nach Rückfrage. Auch in App und Web schaltbar (verknüpftes Minecraft-Konto).

## Befehls-Sichtbarkeit
Modus „smart“ (Standard): Befehle ohne eigenes Recht (z. B. WorldEdit) sieht nur, wer ein Recht des Plugins hat (LuckPerms). Liste „immer sichtbar“, Liste „versteckt“, `plugin:befehl` ausgeblendet. App/Web: Befehls-Sichtbarkeit.

## Alt-Erkennung & Banns
- Alts nur noch aus direkter gemeinsamer IP-Historie, Bedrock-Geräte-IDs und starken Signalen. Keine Ketten über Dritte, keine internen/Proxy-IPs, keine geteilten Hub-IPs (`alt-detection.analysis.shared-ip-max-accounts`, Standard 12). Rein experimentelle Hinweise erst ab 45 Punkten.
- Bann-Autovervollständigung: `/unban` und `/sas unban` schlagen nur gebannte Konten vor, `/sas bans lift` Fall-IDs, Namen und Konten des Falls.

## Weiteres
- Vanish: Fliegen bleibt nach dem Verlassen nicht mehr erhalten (Ausnahme: `simplexadminsuite.vanish.keep-flight`).
- Menüs: Java-Spieler bekommen Paper-Dialoge (Rückfall Truhenmenü, `menus.java-dialogs`), neue Klänge beim Öffnen/Schließen, Partikel nur für den Admin, gerahmte Inventarmenüs.
- Admin-Kaskade: Rolle entzogen → verknüpfter App-Benutzer deaktiviert und abgemeldet; App-Benutzer pausiert/gelöscht → keine Suite-Rechte im Spiel.
- App: Live-Skin im Spielerprofil, aufgeräumter Profilkopf („Details“), Werkzeuge anheften und sortieren, Kachel „Auf der Karte“.
- Discord: `/notfallbann status|start|verlaengern|stop`, `/weltinfo`.
- Paper-API 26.3 Build 273; MariaDB 3.5.11, SQLite 3.54.1.0, Adventure 5.2.0 sind aktuell.
