import Foundation

/// 6.0.0: pure logic behind the update centre, admin team, resource packs, shop and Discord bot pages.
extension JSON {
    /// `JSON` may read 0 and 1 as Bool; counters, prices and stock always need the number.
    var whole: Int { SuiteAntiSpamModel.number(self) }
    var strings: [String] { array.map(\.string) }
}

enum SuiteCenterModel {
    // MARK: Update-Zentrale
    enum UpdateFilter: String, CaseIterable, Identifiable {
        case open, check, all
        var id: String { rawValue }
        var title: String { self == .open ? "Offen" : self == .check ? "Zu prüfen" : "Alle" }
        func shows(_ status: String) -> Bool {
            switch self {
            case .open: return status == "update" || status == "staged"
            case .check: return status == "unknown" || status == "incompatible"
            case .all: return true
            }
        }
    }
    static func updates(_ data: JSON, filter: UpdateFilter, query: String) -> [JSON] {
        data["items"].array.filter { row in
            filter.shows(row["status"].string) && (query.isEmpty || SuiteSearch.matches(query, in: row["name"].string + " " + row["source"].string))
        }
    }
    static func site(_ id: String) -> String {
        ["modrinth": "Modrinth", "hangar": "Hangar", "spigot": "SpigotMC", "github": "GitHub", "geysermc": "GeyserMC"][id] ?? id
    }
    static func importance(_ row: JSON) -> String {
        switch row["status"].string {
        case "staged": return "Bereit für Neustart"
        case "unknown": return "Keine Quelle"
        case "incompatible": return "Noch nicht passend"
        case "update":
            return ["critical": "Sicherheit", "important": "Wichtig", "major": "Großer Sprung", "minor": "Klein"][row["importance"].string] ?? "Update"
        default: return row["ignored"].bool ? "Ignoriert" : "Aktuell"
        }
    }
    static func versionLine(_ row: JSON) -> String {
        let next = row["staged"].string.isEmpty ? row["latest"].string : row["staged"].string
        let open = UpdateFilter.open.shows(row["status"].string) || row["status"].string == "incompatible"
        return open && !next.isEmpty ? row["version"].string + " → " + next : row["version"].string
    }
    /// Risky updates need a second look before they are staged.
    static func risky(_ row: JSON) -> Bool {
        row["importance"].string == "major" || row["status"].string == "incompatible" || row["trust"].string == "NAME"
    }
    static func hasStaged(_ data: JSON) -> Bool {
        data["items"].array.contains { $0["status"].string == "staged" } || data["self"]["items"].array.contains { $0["staged"].bool }
    }
    static func openCount(_ data: JSON) -> Int {
        data["items"].array.filter { $0["status"].string == "update" }.count + data["self"]["items"].array.filter { $0["newer"].bool && !$0["staged"].bool }.count
    }

    // MARK: Ressourcenpakete
    static func route(_ id: String) -> String {
        ["website": "Website", "port": "Eigener Port", "external": "Externer Host", "manual": "Eigene Adresse", "bridge": "Sentinel-Brücke", "geyser": "Geyser-Ordner"][id] ?? "Kein Weg eingerichtet"
    }
    static func packState(_ value: String) -> String {
        let id = value.split(separator: "|").first.map(String.init) ?? value
        return ["loaded": "Geladen", "declined": "Abgelehnt", "accepted": "Angenommen", "downloaded": "Heruntergeladen", "sent": "Gesendet", "download-failed": "Download fehlgeschlagen",
                "reload-failed": "Laden fehlgeschlagen", "no-route": "Kein Weg", "failed": "Fehler", "discarded": "Verworfen"][id] ?? id
    }

    // MARK: Shop
    static func enchantments(_ text: String) -> [String: JSON] {
        var result: [String: JSON] = [:]
        for line in text.split(whereSeparator: \.isNewline) {
            let parts = line.split(whereSeparator: { $0 == " " || $0 == ":" || $0 == "\t" }).map(String.init)
            guard let name = parts.first else { continue }
            result[name.lowercased()] = .number(Double(parts.count > 1 ? Int(parts[parts.count - 1]) ?? 1 : 1))
        }
        return result
    }
    static func enchantmentText(_ value: JSON) -> String {
        value.object.keys.sorted().map { $0 + " " + String(value[$0].whole) }.joined(separator: "\n")
    }
    static func readable(_ material: String) -> String {
        material.replacingOccurrences(of: "_", with: " ").lowercased().split(separator: " ").map { $0.prefix(1).uppercased() + $0.dropFirst() }.joined(separator: " ")
    }
    static func moved(_ ids: [String], _ id: String, by delta: Int) -> [String]? {
        guard let index = ids.firstIndex(of: id), ids.indices.contains(index + delta) else { return nil }
        var result = ids; result.swapAt(index, index + delta); return result
    }
    static func purchase(_ state: String) -> String {
        ["DELIVERED": "Zugestellt", "PENDING": "Wartet auf Beitritt", "DELIVERING": "Prüfen", "REFUNDED": "Erstattet", "REFUND_PENDING": "Erstattung offen", "REFUNDING": "Erstattung prüfen"][state] ?? state
    }

    // MARK: Staff-Chat
    /// Merges new rows and changed rows (edits, reactions, pins, deletions) into the visible list.
    static func mergeChat(_ current: [JSON], fresh: [JSON], changes: [JSON], limit: Int = 400) -> [JSON] {
        var result = current
        var index: [String: Int] = [:]
        for (position, row) in result.enumerated() { index[row["id"].string] = position }
        for row in changes + fresh {
            let id = row["id"].string
            if let position = index[id] { result[position] = row }
            else if fresh.contains(where: { $0["id"].string == id }) { index[id] = result.count; result.append(row) }
        }
        return result.count > limit ? Array(result.suffix(limit)) : result
    }
}

/// Loads one admin page, sends confirmed changes and keeps the server's notice for the user.
@MainActor final class SuiteCenterLoader: ObservableObject {
    @Published var data: JSON = .null
    @Published var error: String?
    @Published var notice = ""
    @Published var busy = false
    let suite: SuiteAPI
    let path: String
    init(_ suite: SuiteAPI, _ path: String) { self.suite = suite; self.path = path }
    var loaded: Bool { data != .null }
    var manage: Bool { data["manage"].bool }
    func load() async {
        do { data = try await suite.request(path, timeout: 30) }
        catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }
    @discardableResult func post(_ values: [String: JSON], reload: Bool = true) async -> JSON? {
        guard !busy else { return nil }
        busy = true; defer { busy = false }
        do {
            var body = values; body["confirmed"] = .bool(true)
            let reply = try await suite.request(path, method: "POST", body: .object(body), timeout: 60)
            notice = reply["notice"].string.isEmpty ? "Gespeichert" : reply["notice"].string
            Feedback.success()
            if reload { await load() }
            return reply
        } catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription }; return nil }
    }
}
