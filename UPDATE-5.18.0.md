# Simplex Panel 5.18.0 und Admin Suite 10.25.0

- **Staff-Chat.** Die Glocke im Chat steuert die Hinweise im Minecraft-Chat. Web und App verwenden das verknüpfte Minecraft-Konto. Im Spiel funktionieren dieselben Einstellungen unter **SAS → Team → Staff-Chat-Hinweise** und mit `/staffnotifications aus 1h`, `/staffnotifications an` oder `/staffnotifications toggle`.
- **Admin-Zugänge.** Der Hauptadmin weist einem Panel-Konto einen Vorgesetzten zu. Er bestimmt, welche einzelnen Rechte dieser Vorgesetzte ändern und ob er das Konto vorübergehend pausieren darf. Die delegierten Rechte müssen gleichzeitig beim Vorgesetzten aktiv sein. Der Hauptadmin kann App- und Web-Zugänge dauerhaft deaktivieren oder wieder aktivieren.
- **Konten und Vorgaben.** Im Bereich **Admin-Zugänge & Kontoverknüpfung** können sich Admins mit einem einmaligen Minecraft-Befehl verknüpfen. Ein Discord-Konto lässt sich über den vorhandenen `/link`-Ablauf verknüpfen. Der Hauptadmin kann beide Verknüpfungen direkt bearbeiten und Minecraft, Discord oder beide als Zugangsvoraussetzung für ein Panel-Konto aktivieren.
- **Moderation.** Das Spielerprofil zeigt aktive Einschränkungsvorlagen aus Minecraft mit Grund, Admin, Dauer und Alt-Vererbung. Jede Vorlage lässt sich einzeln aufheben. Banns lassen sich über die bestehende Bann-Zentrale einzeln oder fallweise rückgängig machen.
- **Zeitbanns.** `/tempban Spieler 3m Grund` und `/ban Spieler 3m Grund` verwenden dieselbe Zeitbann-Logik. Ein Bann ohne Dauer bleibt dauerhaft. Die Weiterleitung von `/ban` zur Suite greift, wenn die Suite den Befehl verwaltet. `/sas tempban` ist weiterhin der direkte Suite-Befehl.
- **Updates.** Unter **Plugins & Schnellzugriffe** zeigt die App verfügbare Paper-Builds und Plugin-Updates sowie den Vormerkstatus für den nächsten Neustart. Plugin-Erkennung verwendet die vorhandenen Quellenzuordnungen.

## Installation

1. Server beenden und die vorhandene Admin-Suite-JAR durch die neue JAR ersetzen. Den Plugin-Datenordner beibehalten.
2. Server starten. Bestehende Benutzerdaten und Discord-Links werden weiterverwendet. Neue Regeln gelten erst nach dem Speichern pro Konto.
3. Die IPA mit der bisherigen Signierung und Bundle-ID als Update installieren. Der GitHub-Build liefert eine unsignierte IPA.
