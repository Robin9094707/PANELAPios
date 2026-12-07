import XCTest
@testable import Panel

/// 5.21.0: Weltansicht-Brücke, Notfallbann/IP-Limit, Live-Modus, Befehls-Sichtbarkeit, Anheften und Live-Skin.
@MainActor final class Panel5210Tests: XCTestCase {
    func testNewToolsAreRegistered() {
        let expected: [(SuiteTool, String, String)] = [
            (.worldViewer, "data.world-viewer", "world-viewer-v1"),
            (.joinShield, "data.join-shield", "join-shield-v1"),
            (.liveMode, "", "live-mode-v1"),
            (.commandVisibility, "data.commands", "command-visibility-v1")
        ]
        for (tool, permission, feature) in expected {
            XCTAssertEqual(tool.permission, permission)
            XCTAssertEqual(tool.feature, feature)
            XCTAssertFalse(tool.title.isEmpty)
        }
        XCTAssertTrue(SuiteTool.joinShield.matches("botwelle"))
        XCTAssertTrue(SuiteTool.worldViewer.matches("3d karte"))
        XCTAssertTrue(SuiteTool.liveMode.matches("streamer"))
        XCTAssertTrue(SuiteTool.commandVisibility.matches("worldedit"))
        XCTAssertEqual(SuiteTool(rawValue: SuiteShortcutTool.joinShield.rawValue), .joinShield)
        XCTAssertEqual(SuiteTool(rawValue: SuiteShortcutTool.worldViewer.rawValue), .worldViewer)
    }

    func testBridgeOnlyAllowsWorldRoutes() {
        let ok = SuiteShieldModel.bridgeRequest(["kind": "bytes", "path": "world/chunk", "query": ["world": "world", "cx": NSNumber(value: -3), "cz": 4]])
        XCTAssertEqual(ok, SuiteShieldModel.BridgeRequest(kind: "bytes", path: "world/chunk", query: ["world": "world", "cx": "-3", "cz": "4"]))
        XCTAssertNil(SuiteShieldModel.bridgeRequest(["kind": "json", "path": "accounts"]))
        XCTAssertNil(SuiteShieldModel.bridgeRequest(["kind": "post", "path": "world/info"]))
        XCTAssertNil(SuiteShieldModel.bridgeRequest(["kind": "delete", "path": "world"]))
        XCTAssertNil(SuiteShieldModel.bridgeRequest(["kind": "json", "path": "world/info", "query": ["bad-key": "x"]]))
        XCTAssertNil(SuiteShieldModel.bridgeRequest(["kind": "json", "path": "world/info", "query": ["world": String(repeating: "a", count: 81)]]))
        XCTAssertNotNil(SuiteShieldModel.bridgeRequest(["kind": "post", "path": "world", "body": ["operation": "teleport"]]))
        // 5.21.1: chunk batches carry a longer list.
        let list = (0..<12).map { "-\($0 * 1000),\($0)" }.joined(separator: ";")
        XCTAssertEqual(SuiteShieldModel.bridgeRequest(["kind": "bytes", "path": "world/chunks", "query": ["world": "world", "list": list]])?.query["list"], list)
        XCTAssertNil(SuiteShieldModel.bridgeRequest(["kind": "bytes", "path": "world/chunks", "query": ["list": String(repeating: "1", count: 401)]]))
    }

    func testViewerPageEscapesScript() {
        let page = SuiteShieldModel.viewerPage(script: "var a='</script>';window.SimplexWorld={mount:function(){}};", focus: "Steve", mode: "3d", canTeleport: false)
        XCTAssertFalse(page.contains("var a='</script>'"))
        XCTAssertTrue(page.contains("<\\/script>"))
        XCTAssertTrue(page.contains("\"focus\":\"Steve\""))
        XCTAssertTrue(page.contains("messageHandlers.suite"))
        XCTAssertTrue(page.contains("unhandledrejection"))
    }

    func testShieldPresentation() {
        let now = Date(timeIntervalSince1970: 1_000_000)
        XCTAssertEqual(SuiteShieldModel.remaining(until: (1_000_000 + 12 * 60) * 1000, now: now), "noch 12 min")
        XCTAssertEqual(SuiteShieldModel.remaining(until: (1_000_000 + 65 * 60) * 1000, now: now), "noch 1 h 05 min")
        XCTAssertEqual(SuiteShieldModel.remaining(until: 0, now: now), "noch 0 min")
        XCTAssertEqual(SuiteShieldModel.clampedSetting("maxPerIp", 0), 1)
        XCTAssertEqual(SuiteShieldModel.clampedSetting("maxPerIp", 500), 100)
        XCTAssertEqual(SuiteShieldModel.clampedSetting("windowMinutes", 999), 240)
        XCTAssertEqual(SuiteShieldModel.liveSummary(.object(["active": .bool(false)])), "Aus")
        XCTAssertEqual(SuiteShieldModel.liveSummary(.object(["active": .bool(true), "untilDisconnect": .bool(true), "hideChat": .bool(true)])), "bis Verbindungsende · Chat ausgeblendet")
        XCTAssertEqual(SuiteShieldModel.liveDurations.last?.minutes, 0)
        XCTAssertEqual(SuiteShieldModel.commandState(.object(["hidden": .bool(true)])), "Versteckt")
        XCTAssertEqual(SuiteShieldModel.commandState(.object(["always": .bool(true)])), "Immer sichtbar")
        XCTAssertEqual(SuiteShieldModel.commandState(.object(["visibleForPreview": .bool(false)])), "Ausgeblendet")
        XCTAssertEqual(SuiteShieldModel.commandState(.object(["permission": .string("")])), "Smart")
    }

    func testPinsKeepExistingFavourites() {
        let stored = SuiteToolPins.defaults
        XCTAssertEqual(SuiteToolPins.decode(stored).first, "advertising")
        let added = SuiteToolPins.toggle(stored, "joinShield")
        XCTAssertTrue(SuiteToolPins.isPinned(added, "joinShield"))
        XCTAssertEqual(SuiteToolPins.toggle(added, "joinShield"), stored)
        XCTAssertEqual(SuiteToolPins.move("a,b,c", "c", by: -1), "a,c,b")
        XCTAssertEqual(SuiteToolPins.move("a,b,c", "a", by: -1), "a,b,c")
        XCTAssertEqual(SuiteToolPins.decode("a,,a, b"), ["a", "b"])
        let full = (0..<SuiteToolPins.maximum).map { "t\($0)" }.joined(separator: ",")
        XCTAssertEqual(SuiteToolPins.toggle(full, "extra"), full)
    }

    func testSkinLayout() {
        XCTAssertTrue(SuiteSkinLayout.valid(width: 64, height: 64))
        XCTAssertTrue(SuiteSkinLayout.valid(width: 64, height: 32))
        XCTAssertTrue(SuiteSkinLayout.valid(width: 128, height: 128))
        XCTAssertFalse(SuiteSkinLayout.valid(width: 64, height: 48))
        let modern = SuiteSkinLayout.front(height: 64, slim: false)
        XCTAssertEqual(modern.filter { !$0.overlay }.count, 6)
        XCTAssertEqual(modern.filter(\.overlay).count, 6)
        XCTAssertFalse(modern.contains(where: \.mirrored))
        let legacy = SuiteSkinLayout.front(height: 32, slim: false)
        XCTAssertEqual(legacy.filter(\.mirrored).count, 2)
        XCTAssertEqual(legacy.filter(\.overlay).count, 1)
        let slim = SuiteSkinLayout.front(height: 64, slim: true)
        XCTAssertTrue(slim.contains { $0.source.w == 3 && $0.target.x == 1 })
        for part in modern {
            XCTAssertLessThanOrEqual(part.target.x + part.source.w, SuiteSkinLayout.canvas.width)
            XCTAssertLessThanOrEqual(part.target.y + part.source.h, SuiteSkinLayout.canvas.height)
        }
    }

    func testReleaseMetadata() {
        XCTAssertTrue(WhatsNew.releases.contains { $0.version == "5.21.2" })
        XCTAssertTrue(WhatsNew.releases.contains { $0.version == "5.21.1" })
        XCTAssertTrue(WhatsNew.releases.contains { $0.version == "5.21.0" })
        XCTAssertFalse(WhatsNew.releases.first?.items.isEmpty ?? true)
    }
}
