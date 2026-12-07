# Simplex Panel 5.22.0 · Admin Suite 10.29.0

Update: neue JAR in `plugins/` legen, Server neu starten, App aktualisieren. Alle Daten (Konten, Schlüssel, TLS-Identität, Spielerdaten, Banns, Configs) bleiben erhalten; der neue Config-Abschnitt `website` wird ergänzt. Die Website ist zunächst **aus**.

## Eigene Website aus dem Plugin
Die Admin Suite betreibt eine vollständige Website für Simplex SMP – auf einem eigenen Port, getrennt vom Minecraft-Port und der Admin-API.

- **Minecraft-Design, hochwertig**: animierte Pixel-Landschaft im Kopfbereich (Tageszeit des Besuchers, Ingame-Zeit & Wetter live, Nacht, Nether, End …), Pixelschrift, Pixel-Symbole, Herzen und XP-Leiste, Gras-Fußzeile. Eigene Ansicht für Handy, Tablet und Desktop.
- **Deutsch & Englisch automatisch** nach Browsersprache, umschaltbar. Jeder Text hat beide Fassungen.
- **Live**: Spieler online/maximal (alle 10 s), wer gerade spielt mit Kopf, Java/Bedrock und Gerät (iOS, Android, Xbox …, auf Wunsch Modell), Verbindungsqualität, Server-Gesundheit (TPS als Herzen), Version, Betriebszeit, Spielerverlauf als Diagramm, Rekord. Spieler im Vanish oder mit `simplexadminsuite.website.hidden` erscheinen nie.
- **Bausteine**: Titelbereich, Live-Status, Online-Spieler, Statistiken, News & Updates, Text & Bild, Besonderheiten, Geschichte (Zeitleiste), Galerie mit Großansicht, Banner, Countdown, Regeln, Fragen & Antworten, Team mit Köpfen, „So trittst du bei“ (Adresse kopieren), Discord, YouTube-Video (lädt erst nach Klick), eigenes HTML (gefiltert, ohne Skripte), Trenner.
- **Reiter** frei anlegen, sortieren, ausblenden (z. B. Impressum/Datenschutz). Ankündigungsleiste, Social-Links, Akzentfarbe, Logo, Hintergrundbild.
- **Bilder hochladen** (PNG, JPEG, WebP, GIF bis 8 MB; Fotos verkleinert die App automatisch).
- **KI**: Texte und HTML-Abschnitte auf Deutsch und Englisch entwerfen (mit eingerichteter KI).
- **Entwurf & Veröffentlichen**: Änderungen landen im Entwurf (App speichert automatisch), Besucher sehen sie erst nach „Veröffentlichen“. Gleichzeitige Bearbeitung wird erkannt.
- **Vorschau** in App und Webpanel – Handy, Tablet, Desktop, Deutsch/Englisch.
- Datenschutzfreundlich: keine Cookies, keine Fremd-Skripte, strenge Content-Security-Policy, Ratenlimit, SEO-Angaben, Sitemap und `robots.txt`.

Vorlage: Startseite, Spieler, Geschichte, Regeln, Team, Beitreten sowie ausgeblendete Seiten Impressum und Datenschutz mit Platzhaltern. Alle Texte lassen sich ändern.

## Einrichten
1. UltraServers: unter Netzwerk eine zusätzliche Allocation (Port) anlegen und den **HTTP-Haken** setzen.
2. App → Admin-Werkzeuge → Website → Server, Port & Domain (oder Webpanel → Studio → Website → Server & Domain): Port eintragen, einschalten. Erreichbar unter `http://Server-IP:Port`.
3. Domain: A-Eintrag `simplexsmp.eu` → Server-IP. Ohne Portangabe mit HTTPS: Cloudflare-Proxy (orange Wolke) plus Origin Rule „Ziel-Port überschreiben“ auf den Port, dann „Hinter Proxy / Cloudflare“ einschalten. Direkt über Cloudflare ohne Regel gehen nur die Ports 80, 8080, 8880, 2052, 2082, 2086, 2095.
4. „Öffentliche Adresse“ auf `https://simplexsmp.eu` setzen (Vorschaubilder, Sitemap).

Im Spiel: `/sas website an|aus|port <n>|veröffentlichen|status` (Recht `simplexadminsuite.website`).

## Rechte
- App/Web: `data.website` (ansehen), `website.manage` (bearbeiten, veröffentlichen, Port).
- Spiel: `simplexadminsuite.website`, `simplexadminsuite.website.hidden` (nie auf der Website zeigen).
