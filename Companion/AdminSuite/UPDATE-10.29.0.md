# Simplex Admin Suite 10.29.0

Öffentliche Website direkt aus dem Plugin (eigener Port, Minecraft-Design, DE/EN, Live-Spieler mit Geräten, Status, Statistiken, News, Galerie, Geschichte, eigene Reiter, eigenes HTML, KI). Bearbeiten mit Vorschau in App (5.22.0) und Webpanel. Details: [UPDATE-5.22.0.md](../../UPDATE-5.22.0.md).

Neuer Config-Abschnitt `website` (`enabled: false`, `port: 8080`, `bind`, `trust-proxy`, `public-url`). Neue Dateien im Datenordner: `website/site.json` (Entwurf + veröffentlicht), `website/media/`, `website/history.json`.

App-API: `GET/POST /v1/website`, `GET/POST /v1/website/media`, `POST /v1/website/preview` (+ `GET ?token=` für die App), `POST /v1/website/ai`; Feature `website-v1`. Öffentliche Routen auf dem Website-Port: `/api/site`, `/api/live`, `/api/head/<uuid>.png`, `/media/<name>`, `/assets/site.{css,js}`, `/robots.txt`, `/sitemap.xml`, `/healthz`.
