# Simplex Panel 5.31.0 (77) und Admin Suite 10.38.0

## Ein Passwort ersetzen

In App oder Web **Admin-Zugänge → Konto → Panel-Passwort** oder **Minecraft-Passwort** öffnen. Ein neues Passwort generieren oder zweimal selbst eingeben und mit dem eigenen Panel-Passwort bestätigen. Alte Passwörter werden nicht angezeigt. Das generierte Passwort ist nur im Ergebnisdialog verfügbar. Ausschließlich privat übergeben.

- Panel meldet das Zielkonto auf allen Geräten ab und widerruft offene Einrichtungslinks. Beim nächsten Login muss ein eigenes Passwort festgelegt werden. Die Änderung lässt Rollen, Pausen, 2FA und Passkeys bestehen.
- Minecraft setzt ein persönliches Passwort für einen verknüpften Staff-Account und fordert eine erneute Anmeldung an. Kein Rückfall auf das gemeinsame Serverpasswort. Anschließend kann die Person im Spiel über „Mein Passwort“ ein eigenes wählen.
- Für das eigene Konto die bestehende Kontosicherheit verwenden. Der Hauptadmin ist als Ziel geschützt.

## Freigaben

Als Hauptadmin unter „Vorgaben & Delegation“ zuerst eine Teamleitung zuweisen und speichern. Danach die Passwortfreigaben für dieses Konto getrennt für Panel und Minecraft erteilen. Sie sind zunächst ausgeschaltet und unabhängig von der Befugnis, neue Admins anzulegen. Wer ein Passwort ersetzen kann, kann möglicherweise Zugriff auf das Konto erhalten.

Die Teamleitung braucht eine aktive Sitzung und mindestens die Panel-Rechte des Zielkontos. Kein delegierter Zugriff auf Vollzugriff, deaktivierte oder pausierte Konten und keine Übernahme weiterer Passwortverwaltungsbefugnisse über Panel-Resets. Bei Minecraft sind OP, der hinterlegte Serverinhaber und die Rolle FULL vor delegierten Änderungen geschützt. Bei Wechsel der Teamleitung erlöschen die Freigaben, bei einem Wechsel der Minecraft-Verknüpfung erlischt die Spielfreigabe.

## Update

Server stoppen, Datenordner und Datenbank sichern, Suite-JAR ersetzen und starten. Datenordner und SimplexStart.jar behalten. Anschließend die unsignierte IPA mit bisheriger Signieridentität über die alte App installieren. Der neue Dialog benötigt die neue JAR. Keine Konten neu anlegen.
