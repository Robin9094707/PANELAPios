import Foundation

/// 5.21.0: pinned tools ("Angeheftet") – stored as the existing comma list `suite.tools.favorites.v1`, so earlier
/// favourites keep working. Order matters: pinned tools appear in this order at the top of the directory and on the dashboard.
enum SuiteToolPins {
    static let defaults = "advertising,players,tickets,diagnostics,adminLog,histories"
    static let maximum = 12

    static func decode(_ stored: String) -> [String] {
        var seen = Set<String>()
        return stored.split(separator: ",").map { String($0).trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty && seen.insert($0).inserted }
    }

    static func toggle(_ stored: String, _ id: String) -> String {
        var list = decode(stored)
        if let index = list.firstIndex(of: id) { list.remove(at: index) }
        else if list.count < maximum { list.append(id) }
        return list.joined(separator: ",")
    }

    /// Moves a pinned tool one step forward (-1) or back (+1).
    static func move(_ stored: String, _ id: String, by offset: Int) -> String {
        var list = decode(stored)
        guard let index = list.firstIndex(of: id) else { return stored }
        let target = min(max(0, index + offset), list.count - 1)
        guard target != index else { return list.joined(separator: ",") }
        list.swapAt(index, target)
        return list.joined(separator: ",")
    }

    static func isPinned(_ stored: String, _ id: String) -> Bool { decode(stored).contains(id) }
}
