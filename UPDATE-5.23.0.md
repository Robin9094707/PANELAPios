# Simplex Panel 5.23.0 · Admin Suite 10.30.0

Update: neue JAR in `plugins/` legen, Server neu starten, App aktualisieren. Alle Daten (Konten, Schlüssel, TLS-Identität, Spielerdaten, Banns, Configs, Anti-Spam-Protokoll, Keyword-Filter) bleiben erhalten. Die neuen Config-Schlüssel unter `anti-spam` haben Standardwerte und müssen nicht eingetragen werden; der erlaubte Discord-Link bleibt erlaubt.

## Anti-Spam komplett überarbeitet

### Neuer Link-Filter – ohne Fehlalarme
Der alte Filter las jede Kombination „Wort, Punkt, Endung“ als Link – auch mit Leerzeichen und mitten im Wort. „gut. Online“, „ok. Info“ oder „Ja. De facto“ wurden deshalb blockiert. Der neue Filter bewertet jeden Kandidaten nach Zusammenhang:

- **Echte Endungen**: alle Länder-Endungen und gängige Domain-Endungen; „.der“ in „bzw.der“ ist keine Endung mehr (Wortgrenze).
- **Satz statt Link**: Abstand um den Punkt, folgendes Wort, Großschreibung nach dem Punkt, wortähnliche Endungen („me“, „so“, „in“, „online“, „info“, „live“ …), Abkürzungen („z.B.“, „d.h.“, „Dr.Med“, „Mo.Di“), Dateinamen („welt.zip“, „test.py“), Versionen („1.21.4“), Uhrzeiten und Zahlenlisten gelten nicht als Link.
- **Immer erkannt**: Links mit `http(s)://` oder `www.`, Domains wie `endrasmp.eu`, IP-Adressen (IPv4 und IPv6, auch mit Port), Discord-Einladungen (auch „discord gg/…“), E-Mail-Adressen.
- **Getarnte Schreibweisen**: „endrasmp (dot) eu“, „[.]“, „{dot}“, „endrasmp punkt eu“, „endrasmp . eu“, „e n d r a s m p . e u“, „endrasmp。eu“, „endrasmp•eu“, „endrasmp,eu“, „45 . 13 . 227 . 10“, Servernamen ohne Punkt („endrasmp eu“, „bestcraft net“ – Name mit smp/craft/mc/pvp …), versteckt in Farbcodes oder MiniMessage-Tags (`<click:open_url:…>`), in Länderflaggen-Buchstaben.

### Nur noch normale Chatnachrichten
Vor jedem Filter wird die Nachricht bereinigt – das, was der Spieler sieht, ist genau das, was geprüft wurde:
- **Unsichtbare Zeichen** (Zero-Width, Bidi-Umkehrung, Hangul-/Braille-Füller, Tag-Zeichen) werden entfernt.
- **Zierschriften** (𝐅𝐞𝐭𝐭, ｖｏｌｌｂｒｅｉｔ, ⓔⓘⓝⓖⓔⓚⓡⓔⓘⓢⓣ, ᴋᴀᴘɪᴛäʟᴄʜᴇɴ, 🅽🅴🅶🅰🆃🅸🆅) werden zu normalen Buchstaben.
- **Zalgo und Durchstreich-Akzente** werden entfernt.
- **Lookalike-Buchstaben**: kyrillisches „е“ oder griechisches „ο“ in einem lateinischen Wort wird zum lateinischen Buchstaben. Echter russischer oder griechischer Text bleibt unverändert.
- **Ressourcenpaket-Glyphen** (Privatbereich) und Steuerzeichen werden entfernt. Emojis bleiben (abschaltbar).
- Zusätzlich entfernt der bestehende Farb-/Format-Schutz jetzt auch `<!bold>`, `<pride>`, `{#RRGGBB}` und `<#RGB>`.
- Gilt auch für `/msg`, `/r`, `/me`, `/mail` usw.; dort prüft auch der Link-Filter (abschaltbar).
- Wiederholungs-Schutz erkennt gleiche Nachrichten jetzt auch mit versteckten Zeichen, Leerzeichen oder Lookalikes.

### Eigene Regex-Muster
In App und Webpanel lassen sich eigene Muster anlegen:
- **Blockieren**: trifft das Muster die bereinigte Nachricht, wird sie blockiert (z. B. `\bendra\w*`).
- **Erlauben**: gibt einen gefundenen Link frei (z. B. `^youtube\.com/`).
- Groß-/Kleinschreibung egal, bis 300 Zeichen, höchstens 100 Muster, Trefferzähler. Zu langsame Muster (ReDoS) werden beim Speichern abgelehnt; zusätzlich hat jedes Muster pro Nachricht ein Zeitbudget von 4 ms.
- Gespeichert in `plugins/SimplexAdminSuite/link-filter.yml`.

### Testfeld, Einstellungen, Protokoll
Neues Werkzeug **Anti-Spam & Link-Filter** (App: Moderation & PowerBot, Webpanel: Moderation):
- Nachricht eintippen und sofort sehen, was bereinigt wird, welcher Prüftext entsteht und warum etwas als Link gilt.
- Alle Einstellungen: Mindestabstand, Burst, Wiederholungen, Erkennungsarten, erlaubte Domains/Links, Bereinigung, Spieler-Meldungen.
- Protokoll mit Grund und erkanntem Link, löschbar.
- Im Spiel (`/sas` → Anti-Spam): neue Schalter für Chat-Bereinigung, IP-Erkennung, getarnte Links, Servernamen und Text-Befehle, auch im Bedrock-Formular.
- Spiel und Konsole: `/sas linkfilter` zeigt den Status, `/sas linkfilter test <Nachricht>` prüft eine Nachricht wie das Testfeld.

## Rechte
- App/Web: `data.anti-spam` (ansehen, testen), `anti-spam.manage` (ändern, Muster, Protokoll löschen). Die Rollenvorlage „Moderator“ enthält das Ansehen, „Admin“ auch das Ändern.
- Spiel unverändert: `simplexadminsuite.antispam`, `simplexadminsuite.antispam.bypass` (umgeht Link-Filter und Spam-Schutz; die Bereinigung unsichtbarer Zeichen gilt für alle).

## Neue Config-Schlüssel (alle optional)
```yaml
anti-spam:
  links:
    detect-ips: true
    detect-obfuscated: true
    detect-server-names: true
    check-private-messages: true
  clean-chat:
    enabled: true
    unicode-fonts: true
    invisible: true
    zalgo: true
    lookalikes: true
    private-use: true
    emoji: true
  messages:
    empty-after-clean: 'Your message only contained hidden or special characters.'
```
`allowed-domains` gilt jetzt in beiden Modi; `strict-only-allowed-urls: false` erlaubt zusätzlich die ganze Seite eines erlaubten Links.
