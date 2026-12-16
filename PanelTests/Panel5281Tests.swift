import XCTest
@testable import Panel

/// 5.28.1: NBT drafts survive navigation, broken positions can be repaired.
@MainActor final class Panel5281Tests: XCTestCase {
    private func double(_ value: Double) -> NBTNode { var d = NBTNode.make(type: 6, name: ""); d.scalar = .bigEndian(value.bitPattern, bytes: 8); return d }

    func testBrokenPositionIsRepaired() throws {
        var root = NBTNode(type: 10, name: "")
        var pos = NBTNode.make(type: 9, name: "Pos", listType: 6)
        pos.children = [double(.nan), double(64), double(1)]
        var fall = NBTNode.make(type: 5, name: "FallDistance"); fall.scalar = .bigEndian(UInt64(Float.nan.bitPattern), bytes: 4)
        root.children = [pos, fall]
        XCTAssertTrue(NBTPlayerFields.positionInvalid(root))
        let before = root
        try NBTPlayerFields.setPosition(&root, x: 0, y: 100, z: 0)
        XCTAssertFalse(NBTPlayerFields.positionInvalid(root))
        XCTAssertEqual(NBTPlayerFields.position(root), [0, 100, 0])
        XCTAssertEqual(root.child("FallDistance")?.text, "0.0", "NaN fall distance is reset")
        XCTAssertEqual(NBTDiff.changes(from: before, to: root).count, 4, "the change list sees every repaired value")
        let back = try NBTDocument.decode(try NBTDocument(root: root, compression: .none).encode())
        XCTAssertEqual(NBTPlayerFields.position(back.root), [0, 100, 0])
    }

    func testMalformedOrMissingPositionIsRebuilt() throws {
        var floats = NBTNode(type: 10, name: "")
        floats.children = [NBTNode.make(type: 9, name: "Pos", listType: 5)]
        XCTAssertTrue(NBTPlayerFields.positionInvalid(floats))
        try NBTPlayerFields.setPosition(&floats, x: 1, y: 2, z: 3)
        XCTAssertEqual(NBTPlayerFields.position(floats), [1, 2, 3])
        XCTAssertEqual(floats.child("Pos")?.listType, 6)
        var missing = NBTNode(type: 10, name: "")
        try NBTPlayerFields.setPosition(&missing, x: 1, y: 2, z: 3)
        XCTAssertEqual(NBTPlayerFields.position(missing), [1, 2, 3])
        XCTAssertThrowsError(try NBTPlayerFields.setPosition(&missing, x: .nan, y: 2, z: 3))
        XCTAssertThrowsError(try NBTPlayerFields.setPosition(&missing, x: 0, y: 9000, z: 0))
    }

    func testReleaseNotes() {
        XCTAssertNotNil(WhatsNew.releases.first { $0.version == "5.28.1" })
        XCTAssertEqual(Set(WhatsNew.releases.map(\.version)).count, WhatsNew.releases.count)
    }
}
