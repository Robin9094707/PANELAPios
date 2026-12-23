# Simplex Panel 5.30.0 (76) und Admin Suite 10.37.0

## Team verwalten

In App und Web unter **Admin-Zugänge** mit einem Panel-Konto anmelden. Als Hauptadmin ein Konto öffnen und **Neue Admins hinzufügen** aktivieren. Vorhandene Konten erhalten diese Befugnis beim Update nicht automatisch. Bei neuen Panel-Konten ist der Schalter standardmäßig aus.

Über **Admin hinzufügen** einen freien Benutzernamen und mindestens ein Teamrecht wählen. Das Startpasswort wird einmal angezeigt. Privat weitergeben und beim ersten Login ersetzen. Die bisherige Kontoverwaltung für Vollzugriff, geschützte Einzelrechte und Löschung bleibt dem Hauptadmin zugänglich. Ein klassischer API-Schlüssel ersetzt hier kein verknüpftes Panel-Konto.

## Grenzen der Delegation

- Der Hauptadmin sieht alle Konten. Andere Teamleitungen sehen ihre direkten Zuordnungen. Bestehende Konten können nur vom Hauptadmin zugeordnet werden. Vorhandene Freigaben bleiben gültig.
- Von Teamleitungen angelegte Konten sind an deren Rechte gebunden. Der delegierbare Umfang zum Zeitpunkt der Erstellung bildet die Obergrenze. Aktive Rechte werden bei jedem Zugriff mit den aktuellen Freigaben und der übergeordneten Kette abgeglichen. Entfernte Rechte sind gesperrt und bei erneuter Erteilung wieder verfügbar.
- Eine Teamleitung darf selbst angelegte, direkt unterstellte Konten befördern. Die Sperre des Hauptadmins hat Vorrang. Ein Entzug der Beförderungsbefugnis verhindert weitere Einladungen der Kette. Die übrigen Rechte bestehender Konten bleiben davon unberührt.
- Die Pause einer Teamleitung unterbricht auch den Zugriff ihrer neu angelegten Unterkonten. Bei Löschung werden direkte gebundene Unterkonten deaktiviert. Der Hauptadmin kann sie neu zuordnen und wieder aktivieren.
- Teamrechte verändern weder Minecraft-OP noch LuckPerms. Im Spiel öffnet **Team → Admin-Zugänge** die Verwaltung für bereits verknüpfte Konten. Neue Konten werden in der App oder im Web erstellt.
- Änderungen an Teamrechten melden das betroffene Konto ab. Rechte außerhalb der Auswahl bleiben erhalten. Veraltete Rechte nicht blind durch Vollzugriff ersetzen.

## Installation

Server stoppen, Plugin-Ordner und Datenbank sichern, Suite-JAR ersetzen und starten. Konfiguration, Datenordner und SimplexStart.jar behalten. Die unsignierte IPA mit gleicher Bundle-ID und Signieridentität über die bisherige App installieren. Das Update fügt optionale Kontofelder hinzu. Nach dem Anlegen untergeordneter Konten für einen Rollback auch den passenden Datenstand wiederherstellen, da ältere Versionen keine Rechteketten auswerten.
