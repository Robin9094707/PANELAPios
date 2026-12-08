import Foundation

/// 5.23.0: Logik für „Anti-Spam & Link-Filter“ ohne SwiftUI (Admin Suite 10.30.0, `/v1/anti-spam`).
enum SuiteAntiSpamModel {
    static let feature = "anti-spam-v2"
    static let viewPermission = "data.anti-spam"
    static let managePermission = "anti-spam.manage"

    struct Option: Identifiable, Equatable {
        let key: String
        let title: String
        let hint: String
        var id: String { key }
    }

    /// Erkennungsarten des Link-Filters (Schlüssel wie in den Plugin-Einstellungen).
    static let detection: [Option] = [
        Option(key: "detectIps", title: "IP-Adressen erkennen", hint: "IPv4 und IPv6, auch mit Port und Abständen."),
        Option(key: "detectObfuscated", title: "Getarnte Links erkennen", hint: "„(dot)“, „[.]“, „punkt“, „e n d r a s m p . e u“, Punkt mit Abstand."),
        Option(key: "detectServerNames", title: "Servernamen ohne Punkt", hint: "z. B. „endrasmp eu“ oder „bestcraft net“."),
        Option(key: "checkPrivateMessages", title: "Auch /msg, /r, /me, /mail prüfen", hint: ""),
        Option(key: "strictUrls", title: "Erlaubte Links nur exakt", hint: "Aus: ein erlaubter Link erlaubt die ganze Seite.")
    ]

    /// Arten der Chat-Bereinigung.
    static let cleaning: [Option] = [
        Option(key: "clean_unicode-fonts", title: "Zierschriften normalisieren", hint: "Fett-, Vollbreit-, eingekreiste und Kapitälchen-Buchstaben → normale Buchstaben."),
        Option(key: "clean_invisible", title: "Unsichtbare Zeichen entfernen", hint: "Zero-Width, Bidi-Steuerzeichen, Hangul-/Braille-Füller."),
        Option(key: "clean_zalgo", title: "Zalgo & Durchstreich-Akzente", hint: ""),
        Option(key: "clean_lookalikes", title: "Lookalike-Buchstaben angleichen", hint: "Kyrillisches „е“ in lateinischen Wörtern → „e“. Echter russischer Text bleibt."),
        Option(key: "clean_private-use", title: "Ressourcenpaket-Glyphen entfernen", hint: ""),
        Option(key: "clean_emoji", title: "Emojis erlauben", hint: "")
    ]

    /// Zahlen robust lesen: `JSON` dekodiert 0 und 1 als Bool.
    static func number(_ value: JSON) -> Int {
        switch value {
        case .bool(let flag): return flag ? 1 : 0
        case .number(let n): return Int(n)
        default: return Int(value.string) ?? 0
        }
    }

    /// Wahrheitswert robust lesen (ein Server könnte 0/1 senden).
    static func flag(_ value: JSON) -> Bool {
        switch value {
        case .bool(let flag): return flag
        case .number(let n): return n != 0
        default: return false
        }
    }

    /// Mehrzeiliger Text oder Komma-Liste → Einträge ohne Leerzeichen und Dubletten.
    static func lines(_ text: String) -> [String] {
        var seen = Set<String>()
        var out: [String] = []
        for part in text.split(whereSeparator: { $0 == "\n" || $0 == "," || $0 == "\r" }) {
            let value = part.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: " ", with: "")
            if value.isEmpty || seen.contains(value.lowercased()) { continue }
            seen.insert(value.lowercased())
            out.append(value)
        }
        return out
    }

    /// Grenzen wie im Plugin.
    static func clamped(_ key: String, _ value: Int) -> Int {
        switch key {
        case "minIntervalMillis": return min(10_000, max(0, value))
        case "burstLimit": return min(30, max(2, value))
        case "burstWindowMillis": return min(60_000, max(1_000, value))
        case "duplicateWindowMillis": return min(600_000, max(1_000, value))
        default: return value
        }
    }

    static func modeTitle(_ mode: String) -> String { mode == "allow" ? "Erlaubt Treffer" : "Blockiert" }

    /// Untertitel einer Musterzeile.
    static func ruleSubtitle(_ rule: JSON) -> String {
        var parts: [String] = []
        let label = rule["label"].string
        if !label.isEmpty { parts.append(label) }
        parts.append(modeTitle(rule["mode"].string))
        let hits = number(rule["hits"])
        parts.append(hits == 1 ? "1 Treffer" : "\(hits) Treffer")
        return parts.joined(separator: " · ")
    }

    /// Kurzfassung eines Testergebnisses.
    static func verdict(_ result: JSON) -> (blocked: Bool, title: String) {
        if flag(result["blocked"]) {
            let first = result["findings"].array.first { !flag($0["allowed"]) }
            let reason = first?["reason"].string ?? "Link erkannt"
            return (true, "Würde blockiert: \(reason)")
        }
        if !flag(result["linkFilterOn"]) { return (false, "Link-Filter ist aus – nichts würde blockiert.") }
        return (false, "Würde durchgelassen.")
    }

    static func changes(_ result: JSON) -> String {
        let list = result["changes"].array.map(\.string).filter { !$0.isEmpty }
        return list.isEmpty ? "nichts" : list.joined(separator: ", ")
    }

    /// Body für eine neue Regel – `nil`, wenn das Muster leer ist.
    static func ruleBody(pattern: String, label: String, allow: Bool) -> [String: JSON]? {
        let clean = pattern.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return nil }
        return ["operation": .string("rule-add"), "pattern": .string(clean),
                "label": .string(label.trimmingCharacters(in: .whitespacesAndNewlines)), "mode": .string(allow ? "allow" : "block")]
    }
}
