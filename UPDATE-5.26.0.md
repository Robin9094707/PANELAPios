# Simplex Panel 5.26.0 · Admin Suite 10.33.0

## Installation auf Paper 26.3

1. Server stoppen und eine unabhängige Kopie von Welten, Plugins, Datenbanken und Startkonfiguration anlegen. Bei offenen Wiederherstellungsaufträgen zuerst mit der bisherigen Version abschließen.
2. Die bisherige Admin-Suite-JAR ersetzen. In plugins darf genau eine SimplexAdminSuite-*.jar liegen. Ein altes SimplexBackups-Plugin außerhalb von plugins ablegen. Alle bestehenden Datenordner behalten. Die Suite importiert keine Daten oder Schlüssel des separaten Backup-Plugins.
3. Die echte Paper-JAR heißt server.jar. SimplexStart.jar daneben legen und als Startdatei im Hoster auswählen. JVM-Optionen beibehalten, z. B. java -jar SimplexStart.jar nogui. Der Starter führt vor Paper die Aufträge der Suite aus. Im Panel den Wiederanlauf nach einem regulären Stopp prüfen. Ohne diesen muss man den Server nach dem Stopp einmal starten.
4. App und Web unter Server & Diagnose → Simplex Backups öffnen. Nur Hauptadmin und vollständige API-Schlüssel haben Zugriff. Bisherige Hoster-Backups bleiben getrennt. Die IPA muss vor der Installation signiert werden.

## Erstes Backup

Die neue Konfiguration liegt in plugins/SimplexAdminSuite/backups. Die Automatik ist zunächst aus. Einen leeren, eigenen Zielordner verwenden. Die Suite verwendet standardmäßig SimplexSuiteBackups. Alte Archive sind mit einem anderen Schlüssel signiert. Die neue integrity.key getrennt und sicher verwahren. Ohne sie können die Sicherungen nicht geprüft werden.

Für Google Drive im Google-Cloud-Projekt die Drive API einschalten, einen Web-OAuth-Client mit exakt der angezeigten HTTPS-Weiterleitungsadresse einrichten und das Webclient-JSON im geschützten Feld einfügen. Anmeldung vorbereiten, Google-Link öffnen und bestätigen. Die Weiterleitung muss die Suite erreichen. Bei einem selbstsignierten Server ohne öffentliche HTTPS-Domain alternativ ein neues drive.json über die lokale Desktop-Autorisierung erzeugen (java -jar SimplexAdminSuite-10.33.0.jar link client.json) und in der App importieren. Abmelden entfernt den lokalen Zugriff, die Freigabe bei Google lässt sich separat widerrufen.

Für SFTP known_hosts und bei Bedarf id_key im neuen Backup-Ordner bereitstellen. Externe Mounts brauchen eine Datei .simplex-target im Ziel. Einstellungen speichern, Verbindung testen, Vollsicherung anlegen und prüfen. Erst dann Zeitplan aktivieren. Include und Exclude sind durch Komma getrennte relative Pfade. Geladene Welten sind vorausgewählt. Live-Dateisicherungen ersetzen keinen konsistenten Datenbank-Dump. Suite-Daten und Backup-Schlüssel sind vom Backup ausgeschlossen.

## Im Spiel

/sas backups oder /sbackup öffnet den Paper-Dialog. simplexbackups.admin erlaubt den Grundzugang. Restore, Löschen und die neuen Einstellungen benötigen zusätzlich simplexbackups.restore, simplexbackups.delete bzw. simplexbackups.configure. Google-Webclient zuerst über App oder Web einrichten. /sbackup owner NAME in der Konsole setzt den vertrauenswürdigen Spieler für die Zusatzrechte. /sbackup cancel bricht die Wiederherstellung vor dem endgültigen Auftrag ab.

## Wiederherstellung und Trim

Eine Wiederherstellung ersetzt die gesicherten Ordner. Genügend Platz für Download und bisherige Dateien einplanen. Der Download wird vor dem Stopp geprüft. SimplexStart prüft erneut, wechselt die Ordner und startet Paper. Bisherige Ordner bleiben in .simplex-suite-restore unter old. Bei BLOCKED zuerst Konsolenprotokoll, restore-error.log, Aufträge und Dateien prüfen. Nicht mit server.jar umgehen.

Mit dem neuen Starter verwendet der vorhandene Welten-Trimmer nach Freigabe und Countdown automatisch den Offline-Modus. Backup bestätigen, Dimensionen und Grenze sorgfältig wählen, optional Regionskopie einschalten. Ein Fehler stoppt den Start. Vor manuellem Wiederanlauf laufende MCA-Prozesse prüfen und ggf. die Regionskopie unter plugins/SimplexAdminSuite/world-trimmer/snapshots zurückspielen. Erst nach manueller Prüfung offline mit java -jar plugins/SimplexAdminSuite-10.33.0.jar unlock REVIEWED die Sperre und offene Aufträge entfernen. Ohne Starter bleibt der alte Trimmer aktiv.

Die Ansicht während des Neustarts geöffnet lassen. Der Starter nutzt den bisherigen API-Port für GET /v1/backups. Während der Offline-Arbeit gibt er nur Phase und gegebenenfalls Prozentzahl ohne Anmeldung aus. Keine Kontodaten oder Steuerbefehle. Zwischen Prozessen, bei belegtem Port und bis zur Initialisierung der Suite kann die Anzeige kurz aussetzen.

## Rückkehr

Nur ohne offene Aufträge und bei gestopptem Server die vorherige Suite und den bisherigen Startbefehl wieder einsetzen. Den neuen Backup-Ordner und den Schlüssel aufbewahren. Eine bereits geänderte Welt benötigt zur Rückkehr eine gesonderte Sicherung.
