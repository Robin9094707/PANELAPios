import Foundation

/// 5.28.0: structural NBT editing without SwiftUI – add, remove, rename, duplicate, search, diff and
/// inventory helpers. Every mutation keeps the untouched parts of the document byte-identical
/// (types, name bytes, list types), so the encoder writes the same file apart from the edited values.
extension NBTNode {
    func find(_ id: UUID) -> NBTNode? { if self.id == id { return self }; for child in children { if let result = child.find(id) { return result } }; return nil }

    /// Breadcrumb from the root to `id` (root excluded), e.g. ["Inventory", "[3]", "id"].
    func path(to id: UUID) -> [String]? {
        if self.id == id { return [] }
        for (index, child) in children.enumerated() {
            if let rest = child.path(to: id) { return [type == 9 ? "[\(index)]" : child.name] + rest }
        }
        return nil
    }
    func parent(of id: UUID) -> NBTNode? {
        if children.contains(where: { $0.id == id }) { return self }
        for child in children { if let found = child.parent(of: id) { return found } }
        return nil
    }
    /// Copy with fresh identities (for duplicates, so SwiftUI rows stay unique).
    func fresh() -> NBTNode {
        var copy = self; copy.id = UUID(); copy.children = children.map { $0.fresh() }; return copy
    }
    /// A new tag with a neutral default value.
    static func make(type: UInt8, name: String, listType: UInt8 = 0) -> NBTNode {
        var node = NBTNode(type: type, name: name)
        switch type {
        case 1: node.scalar = Data([0])
        case 2: node.scalar = Data(count: 2)
        case 3, 5: node.scalar = Data(count: 4)
        case 4, 6: node.scalar = Data(count: 8)
        case 9: node.listType = listType
        default: break
        }
        return node
    }
    static let typeNames: [(UInt8, String)] = [(1, "Byte"), (2, "Short"), (3, "Int"), (4, "Long"), (5, "Float"), (6, "Double"), (8, "String"), (10, "Compound"), (9, "List"), (7, "Byte[]"), (11, "Int[]"), (12, "Long[]")]
    var scalarText: String { container ? "" : text }
}

enum NBTEdit {
    struct Failure: LocalizedError { let message: String; var errorDescription: String? { message } }

    /// Applies `change` to the node with `id`. Returns false when the id no longer exists.
    @discardableResult
    static func modify(_ root: inout NBTNode, _ id: UUID, _ change: (inout NBTNode) throws -> Void) rethrows -> Bool {
        if root.id == id { try change(&root); return true }
        for index in root.children.indices { if try modify(&root.children[index], id, change) { return true } }
        return false
    }
    static func setValue(_ root: inout NBTNode, _ id: UUID, _ text: String) throws {
        guard try modify(&root, id, { try $0.setText(text) }) else { throw Failure(message: "Das Feld existiert nicht mehr.") }
    }
    static func remove(_ root: inout NBTNode, _ id: UUID) throws {
        guard root.id != id else { throw Failure(message: "Die NBT-Wurzel kann nicht gelöscht werden.") }
        guard let parent = root.parent(of: id) else { throw Failure(message: "Das Feld existiert nicht mehr.") }
        modify(&root, parent.id) { node in
            node.children.removeAll { $0.id == id }
            if node.type == 9 && node.children.isEmpty { node.listType = 0 }
        }
    }
    static func rename(_ root: inout NBTNode, _ id: UUID, to name: String) throws {
        let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { throw Failure(message: "Der Name darf nicht leer sein.") }
        guard let parent = root.parent(of: id), parent.type == 10 else { throw Failure(message: "Nur Felder in einem Compound haben Namen.") }
        guard !parent.children.contains(where: { $0.id != id && $0.name == clean }) else { throw Failure(message: "„\(clean)“ gibt es in diesem Compound schon.") }
        let bytes = try ModifiedUTF8.encode(clean)
        modify(&root, id) { $0.name = clean; $0.nameBytes = bytes }
    }
    /// Adds `child` to the compound or list `parentID`. Lists keep one element type.
    static func insert(_ root: inout NBTNode, into parentID: UUID, _ child: NBTNode) throws {
        guard let parent = root.find(parentID), parent.container else { throw Failure(message: "Felder lassen sich nur in Compounds und Listen anlegen.") }
        var item = child
        if parent.type == 10 {
            let clean = item.name.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !clean.isEmpty else { throw Failure(message: "Bitte einen Feldnamen angeben.") }
            guard !parent.children.contains(where: { $0.name == clean }) else { throw Failure(message: "„\(clean)“ gibt es in diesem Compound schon.") }
            item.name = clean; item.nameBytes = try ModifiedUTF8.encode(clean)
        } else {
            guard parent.children.isEmpty || parent.listType == item.type else { throw Failure(message: "Diese Liste enthält nur \(NBTNode(type: parent.listType, name: "").typeName)-Einträge.") }
            item.name = ""; item.nameBytes = nil
        }
        guard (try? depth(root, parentID)) ?? 0 < 60 else { throw Failure(message: "Maximale Verschachtelung erreicht.") }
        let added = item
        modify(&root, parentID) { node in
            if node.type == 9 { node.listType = added.type }
            node.children.append(added)
        }
    }
    static func duplicate(_ root: inout NBTNode, _ id: UUID) throws -> UUID {
        guard let parent = root.parent(of: id), let original = parent.children.first(where: { $0.id == id }) else { throw Failure(message: "Das Feld existiert nicht mehr.") }
        var copy = original.fresh()
        if parent.type == 10 {
            var name = original.name + "_kopie"; var counter = 2
            while parent.children.contains(where: { $0.name == name }) { name = original.name + "_kopie\(counter)"; counter += 1 }
            copy.name = name; copy.nameBytes = try ModifiedUTF8.encode(name)
        }
        let added = copy
        modify(&root, parent.id) { node in
            let index = node.children.firstIndex { $0.id == id }.map { $0 + 1 } ?? node.children.count
            node.children.insert(added, at: index)
        }
        return copy.id
    }
    static func move(_ root: inout NBTNode, in parentID: UUID, from: IndexSet, to: Int) {
        modify(&root, parentID) { node in
            let moving = from.sorted().map { node.children[$0] }
            for index in from.sorted(by: >) { node.children.remove(at: index) }
            let target = to - from.filter { $0 < to }.count
            node.children.insert(contentsOf: moving, at: max(0, min(target, node.children.count)))
        }
    }
    private static func depth(_ node: NBTNode, _ id: UUID) throws -> Int {
        guard let path = node.path(to: id) else { throw Failure(message: "Unbekannter Knoten.") }; return path.count
    }
}

/// Text search over names and scalar values (used by the editor's "Alles durchsuchen").
enum NBTSearch {
    struct Hit: Identifiable { let id: UUID; let path: [String]; let value: String }
    static func run(_ root: NBTNode, query: String, limit: Int = 200) -> [Hit] {
        let needle = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !needle.isEmpty else { return [] }
        var hits: [Hit] = []
        func walk(_ node: NBTNode, _ path: [String]) {
            guard hits.count < limit else { return }
            for (index, child) in node.children.enumerated() {
                let label = node.type == 9 ? "[\(index)]" : child.name
                let next = path + [label]
                let value = child.container ? "" : (child.scalar.count > 4096 ? "" : child.text)
                if label.localizedCaseInsensitiveContains(needle) || value.localizedCaseInsensitiveContains(needle) {
                    hits.append(Hit(id: child.id, path: next, value: child.container ? "\(child.typeName) · \(child.children.count) Einträge" : value))
                }
                walk(child, next)
            }
        }
        walk(root, []); return hits
    }
}

/// Change list shown before applying – compounds by name, lists by index.
enum NBTDiff {
    enum Kind: String { case added = "Neu", removed = "Gelöscht", changed = "Geändert" }
    struct Change: Identifiable, Equatable { let id = UUID(); let path: String; let kind: Kind; let before: String; let after: String
        static func == (a: Change, b: Change) -> Bool { a.path == b.path && a.kind == b.kind && a.before == b.before && a.after == b.after } }
    static func changes(from old: NBTNode, to new: NBTNode, limit: Int = 500) -> [Change] {
        var result: [Change] = []
        func describe(_ node: NBTNode) -> String { node.container ? "\(node.typeName) · \(node.children.count) Einträge" : (node.scalar.count > 512 ? "\(node.typeName) · \(node.scalar.count) Bytes" : node.text) }
        func walk(_ a: NBTNode, _ b: NBTNode, _ path: String) {
            guard result.count < limit else { return }
            if a.type != b.type || a.listType != b.listType && !(a.children.isEmpty || b.children.isEmpty) {
                result.append(Change(path: path, kind: .changed, before: "\(a.typeName): " + describe(a), after: "\(b.typeName): " + describe(b))); return
            }
            if !a.container { if a.scalar != b.scalar { result.append(Change(path: path, kind: .changed, before: describe(a), after: describe(b))) }; return }
            if a.type == 10 {
                var used = Set<String>()
                for child in a.children {
                    let next = path.isEmpty ? child.name : path + "." + child.name
                    if let match = b.children.first(where: { $0.name == child.name }) { used.insert(child.name); walk(child, match, next) }
                    else { result.append(Change(path: next, kind: .removed, before: describe(child), after: "")) }
                }
                for child in b.children where !used.contains(child.name) {
                    result.append(Change(path: path.isEmpty ? child.name : path + "." + child.name, kind: .added, before: "", after: describe(child)))
                }
            } else {
                for index in 0..<max(a.children.count, b.children.count) {
                    let next = path + "[\(index)]"
                    if index >= a.children.count { result.append(Change(path: next, kind: .added, before: "", after: describe(b.children[index]))) }
                    else if index >= b.children.count { result.append(Change(path: next, kind: .removed, before: describe(a.children[index]), after: "")) }
                    else { walk(a.children[index], b.children[index], next) }
                }
            }
        }
        walk(old, new, ""); return result
    }
}

/// Player inventory helpers for both item formats: `count` (Int, 1.20.5+) and `Count` (Byte, older).
enum NBTInventory {
    struct Item: Identifiable { let id: UUID; let slot: Int?; let itemID: String; let count: Int; let components: Int
        var shortName: String { itemID.replacingOccurrences(of: "minecraft:", with: "").replacingOccurrences(of: "_", with: " ") } }
    static func items(_ list: NBTNode?) -> [Item] {
        guard let list, list.type == 9 else { return [] }
        return list.children.filter { $0.type == 10 }.map { node in
            let slot = node.child("Slot").flatMap { Int($0.text) }
            let count = node.child("count").flatMap { Int($0.text) } ?? node.child("Count").flatMap { Int($0.text) } ?? 1
            let extra = (node.child("components") ?? node.child("tag"))?.children.count ?? 0
            return Item(id: node.id, slot: slot, itemID: node.child("id")?.text ?? "?", count: count, components: extra)
        }.sorted { ($0.slot ?? 999) < ($1.slot ?? 999) }
    }
    static func slotName(_ slot: Int?) -> String {
        guard let slot else { return "Ohne Slot" }
        switch slot {
        case 0...8: return "Hotbar \(slot + 1)"
        case 9...35: return "Inventar \(slot - 8)"
        case 100: return "Stiefel"
        case 101: return "Hose"
        case 102: return "Brustplatte"
        case 103: return "Helm"
        case -106: return "Zweithand"
        default: return "Slot \(slot)"
        }
    }
    /// Data version 3837 = 1.20.5, the switch to item components and an Int `count`.
    static func modernItems(_ root: NBTNode) -> Bool { (root.child("DataVersion").flatMap { Int($0.text) } ?? 9999) >= 3837 }
    static func freeSlots(_ list: NBTNode?, ender: Bool) -> [Int] {
        let used = Set(items(list).compactMap(\.slot))
        return Array(ender ? 0...26 : 0...35).filter { !used.contains($0) }
    }
    static func makeItem(id: String, count: Int, slot: Int, modern: Bool) throws -> NBTNode {
        let clean = id.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard clean.range(of: "^([a-z0-9_.-]+:)?[a-z0-9_./-]+$", options: .regularExpression) != nil else { throw NBTEdit.Failure(message: "Ungültige Item-ID. Beispiel: minecraft:diamond") }
        guard (1...99).contains(count) else { throw NBTEdit.Failure(message: "Anzahl 1 bis 99.") }
        guard (-128...127).contains(slot) else { throw NBTEdit.Failure(message: "Ungültiger Slot.") }
        var item = NBTNode.make(type: 10, name: "")
        var idNode = NBTNode.make(type: 8, name: "id"); try idNode.setText(clean.contains(":") ? clean : "minecraft:" + clean)
        var slotNode = NBTNode.make(type: 1, name: "Slot"); try slotNode.setText(String(slot))
        var countNode = NBTNode.make(type: modern ? 3 : 1, name: modern ? "count" : "Count"); try countNode.setText(String(count))
        item.children = [countNode, slotNode, idNode]
        return item
    }
    static func setCount(_ root: inout NBTNode, item: UUID, count: Int) throws {
        guard (1...99).contains(count) else { throw NBTEdit.Failure(message: "Anzahl 1 bis 99.") }
        guard let node = root.find(item), let field = node.child("count") ?? node.child("Count") else { throw NBTEdit.Failure(message: "Item ohne Anzahl-Feld.") }
        try NBTEdit.setValue(&root, field.id, String(count))
    }
}

/// Quick player-state helpers (position, dimension, game mode, abilities).
enum NBTPlayerFields {
    static let dimensions = [("minecraft:overworld", "Oberwelt"), ("minecraft:the_nether", "Nether"), ("minecraft:the_end", "Ende")]
    static let gameModes = [("0", "Überleben"), ("1", "Kreativ"), ("2", "Abenteuer"), ("3", "Zuschauer")]
    static let abilityTitles = ["flying": "Fliegt gerade", "mayfly": "Darf fliegen", "invulnerable": "Unverwundbar", "instabuild": "Sofort abbauen (Kreativ)", "mayBuild": "Darf bauen", "flySpeed": "Fluggeschwindigkeit", "walkSpeed": "Laufgeschwindigkeit"]
    /// Raw values of `Pos` – may contain NaN/∞ for a broken player file. nil when the field is missing or malformed.
    static func position(_ root: NBTNode) -> [Double]? {
        guard let pos = root.child("Pos"), pos.type == 9, pos.children.count == 3, pos.children.allSatisfy({ (5...6).contains($0.type) }) else { return nil }
        let values = pos.children.compactMap { Double($0.text) }; return values.count == 3 ? values : nil
    }
    /// 5.28.1: true when `Pos` is missing, malformed, not finite or outside the world – the player cannot join there.
    static func positionInvalid(_ root: NBTNode) -> Bool {
        guard let values = position(root) else { return true }
        return !values.allSatisfy { $0.isFinite && abs($0) <= 30_000_000 } || !(-2048...4096).contains(values[1])
    }
    /// Sets the position. A missing or malformed `Pos` (wrong type, wrong length, Float list) is rebuilt as three Doubles.
    static func setPosition(_ root: inout NBTNode, x: Double, y: Double, z: Double) throws {
        guard [x, y, z].allSatisfy({ $0.isFinite && abs($0) <= 30_000_000 }), (-2048...4096).contains(y) else { throw NBTEdit.Failure(message: "Koordinaten außerhalb der Welt.") }
        var fresh = NBTNode.make(type: 9, name: "Pos", listType: 6)
        for value in [x, y, z] { var d = NBTNode.make(type: 6, name: ""); try d.setText(String(value)); fresh.children.append(d) }
        if let index = root.children.firstIndex(where: { $0.name == "Pos" }) {
            let old = root.children[index]
            if old.type == 9, old.listType == 6, old.children.count == 3, old.children.allSatisfy({ $0.type == 6 }) {
                for (i, value) in [x, y, z].enumerated() { try root.children[index].children[i].setText(String(value)) }
            } else { fresh.id = old.id; fresh.nameBytes = old.nameBytes; root.children[index] = fresh }
        } else { root.children.append(fresh) }
        // A broken fall distance or motion keeps the player stuck after the move – reset only invalid values.
        for name in ["Motion", "Rotation"] {
            if let index = root.children.firstIndex(where: { $0.name == name }), root.children[index].type == 9 {
                for i in root.children[index].children.indices where (5...6).contains(root.children[index].children[i].type) {
                    if !(Double(root.children[index].children[i].text)?.isFinite ?? false) { try root.children[index].children[i].setText("0") }
                }
            }
        }
        for name in ["FallDistance", "fall_distance"] {
            if let index = root.children.firstIndex(where: { $0.name == name }), (5...6).contains(root.children[index].type), !(Double(root.children[index].text)?.isFinite ?? false) { try root.children[index].setText("0") }
        }
    }
}
