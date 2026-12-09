import Foundation

/// Logik der Home-Übertragung im Account-Transfer (Admin Suite 10.31.0) ohne SwiftUI.
enum SuiteHomeTransferModel {
    enum Mode: String, CaseIterable, Identifiable, Sendable {
        case off, copy, move
        var id: String { rawValue }
        var title: String {
            switch self {
            case .off: return "Nicht übertragen"
            case .copy: return "Kopieren"
            case .move: return "Verschieben"
            }
        }
        var detail: String {
            switch self {
            case .off: return "Die Homes bleiben, wo sie sind."
            case .copy: return "Der alte Account behält seine Homes."
            case .move: return "Die Homes werden beim alten Account entfernt."
            }
        }
        var verb: String { self == .move ? "verschoben" : "kopiert" }
    }

    enum Target: String, CaseIterable, Identifiable, Sendable {
        case merge, replace
        var id: String { rawValue }
        var title: String { self == .merge ? "Behalten und hinzufügen" : "Komplett ersetzen" }
        var detail: String {
            self == .merge ? "Eigene Homes des neuen Accounts bleiben. Gleiche Namen bekommen _2, _3 …"
                : "Die bisherigen Homes des neuen Accounts werden gelöscht (Sicherung bleibt auf dem Server)."
        }
    }

    /// Was übertragen wird – entspricht `AccountTransfer.Options` im Plugin.
    struct Selection: Equatable, Sendable {
        var playerData = true
        var integrations: [String: Bool] = [:]
        var mode: Mode = .off
        var target: Target = .merge
        var names: [String] = []

        var homesActive: Bool { mode != .off }
        var valid: Bool { playerData || homesActive }

        /// Optionen für `POST account-transfer/preview`. Ohne Spielerdaten werden die Zusatzdaten nie mitgeschickt.
        var body: JSON {
            var object: [String: JSON] = ["playerData": .bool(playerData), "homeMode": .string(mode.rawValue),
                                          "homeTarget": .string(target.rawValue), "homeNames": .array(names.map { .string($0) })]
            for (key, on) in integrations { object[key] = .bool(playerData && on) }
            return .object(object)
        }
    }

    struct Home: Identifiable, Equatable, Sendable {
        let name: String
        let world: String
        let x: Double, y: Double, z: Double
        let favorite: Bool
        let selected: Bool
        let result: String
        let kept: Bool
        var id: String { name }
        var renamed: Bool { !result.isEmpty && result != name }
        var position: String { "\(SuiteHomeTransferModel.format(x)) / \(SuiteHomeTransferModel.format(y)) / \(SuiteHomeTransferModel.format(z))" }
        var line: String { world + " · " + position + (favorite ? " · ★" : "") }
    }

    struct Preview: Equatable, Sendable {
        let mode: Mode
        let target: Target
        let source: [Home]
        let existing: [Home]
        let transferred: Int
        let renamed: Int
        let resultCount: Int
        let limit: Int
        let overLimit: Bool

        init?(_ json: JSON) {
            guard case .object = json else { return nil }
            mode = Mode(rawValue: json["mode"].string) ?? .copy
            target = Target(rawValue: json["target"].string) ?? .merge
            source = json["source"].array.map(SuiteHomeTransferModel.home)
            existing = json["existing"].array.map(SuiteHomeTransferModel.home)
            transferred = SuiteHomeTransferModel.int(json["transferred"])
            renamed = SuiteHomeTransferModel.int(json["renamed"])
            resultCount = SuiteHomeTransferModel.int(json["resultCount"])
            limit = SuiteHomeTransferModel.int(json["limit"])
            overLimit = SuiteHomeTransferModel.flag(json["overLimit"])
        }

        var summary: String {
            var text = "\(resultCount) Homes danach · Limit \(limit)"
            if renamed > 0 { text += " · \(renamed) umbenannt" }
            return text
        }

        /// Namen für eine neue Vorschau: leer heißt „alle“.
        func names(choosing chosen: Set<String>) -> [String] {
            let picked = source.map(\.name).filter { chosen.contains($0) }
            return picked.count == source.count ? [] : picked
        }
    }

    static func home(_ json: JSON) -> Home {
        Home(name: json["name"].string, world: json["world"].string, x: double(json["x"]), y: double(json["y"]), z: double(json["z"]),
             favorite: flag(json["favorite"]), selected: flag(json["selected"]), result: json["result"].string, kept: flag(json["kept"]))
    }

    /// `JSON` liest 0/1 als Bool – Koordinaten und Zähler deshalb robust lesen.
    static func double(_ value: JSON) -> Double {
        switch value {
        case .bool(let flag): return flag ? 1 : 0
        case .number(let n): return n
        default: return Double(value.string) ?? 0
        }
    }

    static func int(_ value: JSON) -> Int { Int(double(value)) }

    static func flag(_ value: JSON) -> Bool {
        switch value {
        case .bool(let flag): return flag
        case .number(let n): return n != 0
        case .string(let text): return text == "true" || text == "1"
        default: return false
        }
    }

    static func format(_ value: Double) -> String {
        value.rounded() == value ? String(Int(value)) : String(format: "%.1f", value)
    }
}
