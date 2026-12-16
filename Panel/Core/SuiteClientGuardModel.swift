import Foundation
import SwiftUI

/// 5.28.0: pure logic for „Client-Schutz & Vanilla-Pflicht“ (no SwiftUI, unit-tested).
enum SuiteClientGuardModel {
    /// `JSON` decodes 0/1 as Bool – numbers from the suite go through here.
    static func number(_ value: JSON) -> Double {
        if case .bool(let flag) = value { return flag ? 1 : 0 }
        return value.double
    }
    struct Duration: Identifiable, Hashable { let minutes: Int; let title: String; var id: Int { minutes } }
    /// 0 = dauerhaft.
    static let durations: [Duration] = [
        Duration(minutes: 60, title: "1 Stunde"), Duration(minutes: 360, title: "6 Stunden"), Duration(minutes: 1440, title: "1 Tag"),
        Duration(minutes: 4320, title: "3 Tage"), Duration(minutes: 10080, title: "7 Tage"), Duration(minutes: 43200, title: "30 Tage"),
        Duration(minutes: 0, title: "Dauerhaft")
    ]
    static let actions: [(String, String)] = [("none", "Nichts"), ("notify", "Team benachrichtigen"), ("kick", "Trennen"), ("vanilla", "Vanilla-Pflicht auferlegen"), ("ban", "Bannen")]
    static func actionTitle(_ id: String) -> String { actions.first { $0.0 == id }?.1 ?? id }
    static let autoDurations = ["30m", "6h", "1d", "3d", "7d", "30d", "0"]
    static func durationTitle(_ value: String) -> String {
        switch value {
        case "0": return "Dauerhaft"
        case "30m": return "30 Minuten"
        case "6h": return "6 Stunden"
        case "1d": return "1 Tag"
        case "3d": return "3 Tage"
        case "7d": return "7 Tage"
        case "30d": return "30 Tage"
        default: return value
        }
    }
    enum Tone { case good, neutral, warning, bad }
    static func tone(_ verdict: String) -> Tone {
        switch verdict {
        case "VANILLA", "NOT_APPLICABLE": return .good
        case "LIKELY_VANILLA", "UNVERIFIED": return .neutral
        case "MODDED": return .warning
        default: return .bad
        }
    }
    static func symbol(_ verdict: String) -> String {
        switch verdict {
        case "VANILLA": return "checkmark.shield.fill"
        case "LIKELY_VANILLA": return "shield.lefthalf.filled"
        case "MODDED": return "puzzlepiece.extension.fill"
        case "TAMPERED": return "theatermasks.fill"
        case "CHEAT": return "exclamationmark.octagon.fill"
        case "NOT_APPLICABLE": return "gamecontroller.fill"
        default: return "questionmark.circle"
        }
    }
    static func kindSymbol(_ kind: String) -> String {
        switch kind { case "CHEAT": return "exclamationmark.octagon.fill"; case "TAMPER": return "theatermasks.fill"; case "MOD": return "puzzlepiece.extension.fill"; default: return "info.circle" }
    }
    /// „dauerhaft“ / „noch 2 Tage“ / „noch 3 h“ / „noch 12 min“.
    static func remaining(_ restriction: JSON) -> String {
        if restriction["permanent"].bool { return "dauerhaft" }
        let minutes = Int(number(restriction["remainingMinutes"]))
        if minutes >= 2880 { return "noch \(minutes / 1440) Tage" }
        if minutes >= 120 { return "noch \(minutes / 60) h" }
        return "noch \(max(1, minutes)) min"
    }
    /// 5.28.2: diagnostics rows from the suite (level error/warning/info).
    static func diagnosticSymbol(_ level: String) -> String {
        switch level { case "error": return "xmark.octagon.fill"; case "warning": return "exclamationmark.triangle.fill"; default: return "info.circle" }
    }
    static func diagnosticColor(_ level: String) -> Color {
        switch level { case "error": return .red; case "warning": return .orange; default: return .secondary }
    }
    /// Same rule as the plugin: `namespace:pfad` or `namespace:*`.
    static func validChannel(_ value: String) -> Bool {
        value.range(of: "^[a-z0-9_.-]{1,64}:([a-z0-9_./-]{1,128}|\\*)$", options: .regularExpression) != nil
    }
    static func restrictBody(player: String, minutes: Int, reason: String) -> [String: JSON] {
        ["operation": .string("restrict"), "player": .string(player), "minutes": .number(Double(max(0, minutes))), "reason": .string(String(reason.trimmingCharacters(in: .whitespacesAndNewlines).prefix(160)))]
    }
}
