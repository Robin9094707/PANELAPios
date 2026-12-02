# Simplex Panel 5.19.0 und Admin Suite 10.26.0

**Homes** findest du im Spielerprofil, im Werkzeugverzeichnis und unter **SAS → Spieler → Spieler-Homes**. Die Suite erkennt eine kompatible laufende SimplexHomes-Installation und verwendet deren Spielerindex und Speichermethoden. Anzeigen, Position und Favoriten bearbeiten, Löschen und Limits setzen haben eigene Rechte. Die vorhandene SimplexHomes-JAR kann installiert bleiben.

**Quick Delivery** erlaubt pro Nachricht 0 bis 3600 Sekunden zusammenhängende Onlinezeit. Ein leeres Feld verwendet den Server-Standard. Der Modus Spielmenü öffnet für Java einen Paper-Dialog mit Inventar-Fallback und für Bedrock ein Floodgate-Formular. App und Web zeigen offene Zustellungen im Community-Bereich. Discord behält `/quicknote` und bietet darin die optionale Mindest-Onlinezeit.

**Bauwerkzeuge** findest du in App, Web und unter **SAS → Welt → Bauwerkzeuge**. Lade Strukturdateien hoch oder kopiere mit `/sas struktur ecke1`, `/sas struktur ecke2` und `/sas struktur kopieren Name` einen Bereich. `/sas struktur plattform 16 16` verwendet den Block aus deiner Hand oder eine explizite Block-ID als drittes Argument. Vorschauen laufen zwei Minuten. Wechselst du die Welt oder verlässt den Server, verfällt die Vorschau. Die endgültige Bestätigung erfolgt im Spiel mit `/sas struktur bestätigen`.

- Formate umfassen Java-Struktur-NBT, Sponge Schematic (.schem), Litematica und Bedrock .mcstructure mit Java-kompatiblen Grundblocknamen. Für ältere .schematic ist WorldEdit oder FAWE erforderlich.
- Eine Struktur kann bis zu 8192 Nicht-Luft-Blöcke enthalten. Der Zielbereich muss bereits geladen sein. Die Suite überspringt Luft, importiert Blockzustände und lässt Inhalte von Blockentitäten und Entitäten außen vor. Zielblöcke mit gespeicherten Blockdaten werden vor dem Platzieren erkannt und führen zum Abbruch.
- Rückgängig stellt die vorherigen Blöcke wieder her, sofern sich die betroffenen Blöcke seit dem Setzen nicht anderweitig verändert haben. Strukturschutz ist optional und wird zur Laufzeit über Server-Ereignisse angewandt. Für Unstimmigkeiten nach einem unterbrochenen Serverlauf bleibt das Journal in der Liste sichtbar.
- Discord ergänzt Ansichten unter `/sasadmin player homes` und `/sasadmin server structures`. Platzierungen werden im Spiel bestätigt.

**Bark** zeigt den Status des gespeicherten Geräts. Unter „Bark-Gerät neu verbinden“ kann eine neue URL vor dem Speichern getestet werden.

Für das Update den Server stoppen, die Admin-Suite-JAR austauschen und den Plugin-Datenordner beibehalten. Die iOS-IPA verwendet dieselbe Bundle-ID. Der GitHub-Build liefert eine unsignierte IPA.
