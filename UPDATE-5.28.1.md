# Simplex Panel 5.28.1 · Admin Suite 10.35.0 (unverändert)

Fehlerbehebung für den NBT-Editor. Nur die App ändert sich, die Admin Suite 10.35.0 bleibt. Keine Datenmigration.

## Behoben

- **„Anwenden“ blieb gesperrt / „Keine Änderungen“**: Die Startseite des Editors lud die Datei bei jedem Zurückkehren aus einer Unterseite (Suche, „Alle NBT-Daten“, Listen) neu und verwarf dabei den lokalen Entwurf. Jetzt wird die Datei nur beim Öffnen geladen (bzw. per Ziehen zum Aktualisieren, solange nichts geändert ist).
- **Ungültige Positionen**: Steht in `Pos` NaN/∞, liegt die Position außerhalb der Welt oder ist das Feld beschädigt (falscher Typ, falsche Länge, fehlt), zeigt der Spielerzustand „Ungültige Position reparieren“. Beim Speichern wird `Pos` bei Bedarf als drei Double-Werte neu aufgebaut; ungültige Werte in `Motion`, `Rotation` und `FallDistance` werden auf 0 gesetzt.

## So reparierst du eine ungültige Position

1. Spieler muss offline sein (Server darf laufen, Admin Suite gekoppelt).
2. NBT-Editor öffnen → Spielerzustand → „Ungültige Position reparieren“ → z. B. X 0.5, Y 100, Z 0.5 → Übernehmen.
3. Unter „Ungespeicherte Änderungen“ prüfen → „Auf Server anwenden“.
