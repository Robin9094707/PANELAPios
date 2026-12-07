# Simplex Panel 5.21.1 · Admin Suite 10.28.1

Fehlerbehebung für die Weltansicht in der App. Update wie gewohnt: JAR tauschen, Server neu starten, App aktualisieren. Alle Daten bleiben erhalten.

- **„Schlüssel-Anfragelimit erreicht“ behoben.** Die Weltansicht holte jeden Chunk einzeln und lief in das allgemeine Limit von 180 Anfragen pro Minute und Schlüssel. Sie hat jetzt eigene, größere Grenzen und blockiert die übrige App nicht mehr.
- **Gebündelte Chunks.** Bis zu 12 Chunks pro Anfrage (`/v1/world/chunks`). Ältere Weltansichten laden weiter einzeln.
- **Darstellung.** Bremst der Server, pausiert die Ansicht kurz und lädt dann weiter, statt Lücken zu lassen. Schlägt das Laden der Texturen fehl, versucht sie es automatisch erneut. Vorher blieb die 3D-Welt bis zum Neuladen leer.
- **App.** Die App reicht Serverantworten unverändert an die Weltansicht weiter, so wie das Webpanel.
