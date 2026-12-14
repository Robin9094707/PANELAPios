import XCTest
@testable import Panel

/// 5.24.0: SimplexHomes im Account-Transfer (Admin Suite 10.31.0).
@MainActor final class Panel5240Tests: XCTestCase {
    func testSelectionBody() {
        var selection = SuiteHomeTransferModel.Selection()
        selection.integrations = ["points": true, "luckPerms": false]
        XCTAssertTrue(selection.valid)
        XCTAssertEqual(selection.body["playerData"], .bool(true))
        XCTAssertEqual(selection.body["points"], .bool(true))
        XCTAssertEqual(selection.body["homeMode"], .string("off"))

        selection.playerData = false
        XCTAssertFalse(selection.valid)
        selection.mode = .move
        selection.target = .replace
        selection.names = ["base"]
        XCTAssertTrue(selection.valid)
        XCTAssertEqual(selection.body["points"], .bool(false), "ohne Spielerdaten keine Zusatzdaten")
        XCTAssertEqual(selection.body["homeMode"], .string("move"))
        XCTAssertEqual(selection.body["homeTarget"], .string("replace"))
        XCTAssertEqual(selection.body["homeNames"], .array([.string("base")]))
    }

    func testPreviewSurvivesBoolDecoding() throws {
        let json = try JSON.parse(#"{"mode":"copy","target":"merge","transferred":1,"renamed":0,"resultCount":3,"limit":1,"overLimit":true,"source":[{"name":"Farm","world":"world","x":1,"y":64,"z":0,"favorite":true,"selected":true,"result":"Farm_2"},{"name":"mine","world":"world","x":-3.5,"y":12,"z":7,"favorite":false,"selected":false}],"existing":[{"name":"farm","world":"world","x":0,"y":1,"z":2,"kept":true}]}"#)
        let preview = try XCTUnwrap(SuiteHomeTransferModel.Preview(json))
        XCTAssertEqual(preview.transferred, 1)
        XCTAssertEqual(preview.limit, 1)
        XCTAssertTrue(preview.overLimit)
        XCTAssertEqual(preview.source.first?.x, 1)
        XCTAssertEqual(preview.source.first?.renamed, true)
        XCTAssertEqual(preview.source.first?.position, "1 / 64 / 0")
        XCTAssertEqual(preview.source.last?.position, "-3.5 / 12 / 7")
        XCTAssertEqual(preview.existing.first?.y, 1)
        XCTAssertTrue(preview.existing.first?.kept ?? false)
        XCTAssertEqual(preview.names(choosing: ["Farm", "mine"]), [], "alle gewählt = leer")
        XCTAssertEqual(preview.names(choosing: ["mine"]), ["mine"])
        XCTAssertNil(SuiteHomeTransferModel.Preview(.null))
    }

    func testReleaseNotes() {
        XCTAssertTrue(WhatsNew.releases.contains { $0.version == "5.24.0" })
        XCTAssertTrue(WhatsNew.releases.contains { $0.version == "5.26.0" })
        XCTAssertFalse(WhatsNew.releases.first?.items.isEmpty ?? true)
    }
}
