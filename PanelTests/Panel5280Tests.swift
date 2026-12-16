import XCTest
@testable import Panel

/// 5.28.0: better NBT editing (offline players while the server runs), Client-Schutz & Vanilla-Pflicht.
@MainActor final class Panel5280Tests: XCTestCase {
    private func player() -> (NBTDocument, UUID) {
        var root = NBTNode(type: 10, name: "")
        var version = NBTNode.make(type: 3, name: "DataVersion"); try? version.setText("4189")
        let inventory = NBTNode.make(type: 9, name: "Inventory")
        var pos = NBTNode.make(type: 9, name: "Pos", listType: 6)
        for value in ["1.5", "64", "-3.5"] { var d = NBTNode.make(type: 6, name: ""); try? d.setText(value); pos.children.append(d) }
        root.children = [version, inventory, pos]
        return (NBTDocument(root: root, compression: .none), inventory.id)
    }

    func testInventoryAndPosition() throws {
        var (doc, inventory) = player()
        XCTAssertTrue(NBTInventory.modernItems(doc.root))
        let item = try NBTInventory.makeItem(id: "diamond", count: 5, slot: 3, modern: true)
        try NBTEdit.insert(&doc.root, into: inventory, item)
        XCTAssertEqual(NBTInventory.items(doc.root.child("Inventory")).first?.count, 5)
        XCTAssertEqual(doc.root.child("Inventory")?.listType, 10, "list type follows the first element")
        try NBTInventory.setCount(&doc.root, item: item.id, count: 64)
        XCTAssertEqual(NBTInventory.items(doc.root.child("Inventory")).first?.count, 64)
        XCTAssertFalse(NBTInventory.freeSlots(doc.root.child("Inventory"), ender: false).contains(3))
        XCTAssertThrowsError(try NBTEdit.insert(&doc.root, into: inventory, NBTNode.make(type: 8, name: "x")), "lists stay homogeneous")
        try NBTPlayerFields.setPosition(&doc.root, x: 10, y: 70, z: 20)
        XCTAssertEqual(NBTPlayerFields.position(doc.root), [10, 70, 20])
        XCTAssertEqual(doc.root.path(to: item.id), ["Inventory", "[0]"])
        try NBTEdit.remove(&doc.root, item.id)
        XCTAssertEqual(doc.root.child("Inventory")?.listType, 0, "empty lists are written as TAG_End again")
    }

    func testStructuralEditsAndDiff() throws {
        var (doc, _) = player()
        let base = doc.root
        var note = NBTNode.make(type: 8, name: "Note"); try note.setText("hallo")
        try NBTEdit.insert(&doc.root, into: doc.root.id, note)
        XCTAssertThrowsError(try NBTEdit.insert(&doc.root, into: doc.root.id, note), "names are unique in a compound")
        let copy = try NBTEdit.duplicate(&doc.root, note.id)
        XCTAssertEqual(doc.root.find(copy)?.name, "Note_kopie")
        XCTAssertThrowsError(try NBTEdit.rename(&doc.root, copy, to: "Note"))
        try NBTEdit.remove(&doc.root, copy)
        XCTAssertNil(doc.root.find(copy))
        XCTAssertThrowsError(try NBTEdit.remove(&doc.root, doc.root.id))
        try NBTPlayerFields.setPosition(&doc.root, x: 2, y: 64, z: -3.5)
        let changes = NBTDiff.changes(from: base, to: doc.root)
        XCTAssertTrue(changes.contains { $0.path == "Note" && $0.kind == .added })
        XCTAssertTrue(changes.contains { $0.path == "Pos[0]" && $0.kind == .changed })
        XCTAssertFalse(changes.contains { $0.path == "Pos[1]" })
        XCTAssertEqual(NBTSearch.run(doc.root, query: "hallo").count, 1)
        let back = try NBTDocument.decode(try doc.encode())
        XCTAssertTrue(NBTDiff.changes(from: doc.root, to: back.root).isEmpty, "encode/decode round trip")
    }

    func testPlayerFileDetection() {
        let id = "0f8fad5b-d9cb-469f-a165-70867728950e"
        XCTAssertEqual(NBTModel.playerUUID(path: "/world/playerdata/\(id.uppercased()).dat"), id)
        XCTAssertEqual(NBTModel.playerUUID(path: "/world/data/\(id).dat"), id)
        XCTAssertNil(NBTModel.playerUUID(path: "/world/playerdata/\(id).dat_old"))
        XCTAssertNil(NBTModel.playerUUID(path: "/world/level.dat"))
    }

    func testClientGuardModel() {
        XCTAssertEqual(SuiteClientGuardModel.number(.bool(true)), 1, "JSON reads 1 as Bool")
        XCTAssertEqual(SuiteClientGuardModel.number(.number(42)), 42)
        XCTAssertEqual(SuiteClientGuardModel.remaining(.object(["permanent": .bool(true)])), "dauerhaft")
        XCTAssertEqual(SuiteClientGuardModel.remaining(.object(["permanent": .bool(false), "remainingMinutes": .number(4320)])), "noch 3 Tage")
        XCTAssertEqual(SuiteClientGuardModel.remaining(.object(["permanent": .bool(false), "remainingMinutes": .bool(true)])), "noch 1 min")
        XCTAssertTrue(SuiteClientGuardModel.validChannel("voicechat:*"))
        XCTAssertTrue(SuiteClientGuardModel.validChannel("fabric:registry/sync"))
        XCTAssertFalse(SuiteClientGuardModel.validChannel("Voicechat"))
        XCTAssertEqual(SuiteClientGuardModel.tone("CHEAT"), .bad)
        XCTAssertEqual(SuiteClientGuardModel.tone("MODDED"), .warning)
        XCTAssertEqual(SuiteClientGuardModel.durationTitle("0"), "Dauerhaft")
        XCTAssertTrue(SuiteClientGuardModel.durations.contains { $0.minutes == 0 })
        let body = SuiteClientGuardModel.restrictBody(player: "Steve", minutes: -5, reason: "  Meteor  ")
        XCTAssertEqual(body["minutes"], .number(0))
        XCTAssertEqual(body["reason"], .string("Meteor"))
        XCTAssertEqual(Set(SuiteClientGuardModel.actions.map(\.0)), ["none", "notify", "kick", "vanilla", "ban"])
    }

    func testClientGuardTool() {
        XCTAssertEqual(SuiteTool.clientGuard.feature, "client-guard-v1")
        XCTAssertEqual(SuiteTool.clientGuard.permission, "data.client-guard")
        XCTAssertTrue(SuiteTool.clientGuard.matches("meteor"))
        XCTAssertTrue(SuiteTool.clientGuard.matches("vanilla"))
        XCTAssertEqual(SuiteTool.clientGuard.group, SuiteTool.banCenter.group)
    }

    func testReleaseNotes() {
        XCTAssertEqual(WhatsNew.releases.first?.version, "5.28.0")
        XCTAssertFalse(WhatsNew.releases.first?.items.isEmpty ?? true)
        XCTAssertNotNil(WhatsNew.releases.first { $0.version == "5.27.0" })
        XCTAssertEqual(Set(WhatsNew.releases.map(\.version)).count, WhatsNew.releases.count)
    }
}
