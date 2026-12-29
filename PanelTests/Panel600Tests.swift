import XCTest
@testable import Panel

/// 6.0.0: app updates, the new admin pages, chat merging and the nested tools.
@MainActor final class Panel600Tests: XCTestCase {
    private func offer(_ url: String, version: String = "6.1.0", minimum: String = "6.0.0") -> Data {
        Data(#"{"app":{"version":"\#(version)","build":"79","minimum":"\#(minimum)","url":"\#(url)","sha256":"aa","size":5}}"#.utf8)
    }
    func testUpdateOfferAcceptsOnlyTheProjectRelease() throws {
        let value = try XCTUnwrap(AppOffer.decode(offer("https://github.com/Robin9094707/PANELAPios/releases/download/app-v6.1.0/Panel.ipa")))
        XCTAssertTrue(value.isNewer(than: "6.0.0")); XCTAssertFalse(value.isNewer(than: "6.1.0")); XCTAssertFalse(value.isNewer(than: "6.10.0"))
        XCTAssertTrue(value.requires(updateFrom: "5.31.0")); XCTAssertFalse(value.requires(updateFrom: "6.0.0"))
        XCTAssertNil(AppOffer.decode(offer("http://github.com/a.ipa")))
        XCTAssertNil(AppOffer.decode(offer("https://github.com.evil.example/a.ipa")))
        XCTAssertNil(AppOffer.decode(offer("https://github.com/a.zip")))
        XCTAssertNil(AppOffer.decode(offer("https://github.com/a.ipa", version: "neu")))
    }
    func testInstallerLinks() {
        let ipa = "https://github.com/a/b.ipa"
        XCTAssertEqual(AppInstaller.feather.install(ipa)?.absoluteString, "feather://install/https://github.com/a/b.ipa")
        XCTAssertEqual(AppInstaller.sidestore.install(ipa)?.absoluteString, "sidestore://install?url=https%3A%2F%2Fgithub.com%2Fa%2Fb.ipa")
        XCTAssertEqual(AppInstaller.altstore.addSource(ipa)?.scheme, "altstore")
        XCTAssertNil(AppInstaller.livecontainer.addSource(ipa))
    }
    func testUpdateCenterFiltersAndRisk() throws {
        let data = try XCTUnwrap(SuiteCenterDemo.responses["plugin-updates"])
        XCTAssertEqual(SuiteCenterModel.updates(data, filter: .open, query: "").count, 3)
        XCTAssertEqual(SuiteCenterModel.updates(data, filter: .check, query: "").map { $0["name"].string }, ["EigenesPlugin"])
        XCTAssertEqual(SuiteCenterModel.updates(data, filter: .all, query: "via").count, 1)
        XCTAssertTrue(SuiteCenterModel.hasStaged(data)); XCTAssertEqual(SuiteCenterModel.openCount(data), 2)
        XCTAssertFalse(SuiteCenterModel.risky(data["items"].array[0]))
        XCTAssertTrue(SuiteCenterModel.risky(.object(["trust": .string("NAME")])))
        XCTAssertEqual(SuiteCenterModel.versionLine(data["items"].array[0]), "5.4.1 → 5.4.2")
    }
    func testShopHelpers() {
        let parsed = SuiteCenterModel.enchantments("Sharpness 5\nunbreaking:3\nmending\n\n")
        XCTAssertEqual(parsed["sharpness"]?.whole, 5); XCTAssertEqual(parsed["unbreaking"]?.whole, 3); XCTAssertEqual(parsed["mending"]?.whole, 1); XCTAssertEqual(parsed.count, 3)
        XCTAssertEqual(SuiteCenterModel.enchantmentText(.object(parsed)), "mending 1\nsharpness 5\nunbreaking 3")
        XCTAssertEqual(SuiteCenterModel.moved(["a", "b", "c"], "b", by: -1), ["b", "a", "c"])
        XCTAssertNil(SuiteCenterModel.moved(["a", "b"], "b", by: 1)); XCTAssertNil(SuiteCenterModel.moved(["a"], "x", by: 1))
        XCTAssertEqual(SuiteCenterModel.readable("DIAMOND_PICKAXE"), "Diamond Pickaxe")
        XCTAssertEqual(JSON.bool(true).whole, 1); XCTAssertEqual(JSON.number(-1).whole, -1)
    }
    func testChatMergeKeepsOrderAndAppliesChanges() {
        func row(_ id: Int, _ text: String) -> JSON { .object(["id": .number(Double(id)), "text": .string(text)]) }
        let merged = SuiteCenterModel.mergeChat([row(1, "a"), row(2, "b")], fresh: [row(3, "c")], changes: [row(1, "neu"), row(9, "alt")])
        XCTAssertEqual(merged.map { $0["text"].string }, ["neu", "b", "c"])
        XCTAssertEqual(SuiteCenterModel.mergeChat(merged, fresh: [row(4, "d")], changes: [], limit: 2).map { $0["id"].whole }, [3, 4])
    }
    func testReplacedToolsStayReachableOnOldServers() {
        let current = Set(SuiteCenterDemo.features)
        for tool in [SuiteTool.team, .discord, .dependencies] {
            XCTAssertTrue(SuiteToolCatalog.nested(tool, features: current, live: true))
            XCTAssertFalse(SuiteToolCatalog.nested(tool, features: [], live: true))
        }
        for tool in [SuiteTool.pluginUpdates, .adminTeam, .resourcePacks, .shop, .discordBot] {
            XCTAssertFalse(tool.feature.isEmpty); XCTAssertTrue(current.contains(tool.feature))
            XCTAssertNotNil(SuiteShortcutTool(rawValue: tool.rawValue))
        }
        XCTAssertTrue(SuiteTool.pluginUpdates.matches("modrinth")); XCTAssertTrue(SuiteTool.adminTeam.matches("setup"))
    }
    func testAppearancePalettesAreValid() {
        XCTAssertEqual(Set(AppearanceSettingsView.palettes.map(\.name)).count, AppearanceSettingsView.palettes.count)
        for palette in AppearanceSettingsView.palettes { XCTAssertEqual(ThemeRGB(palette.first).hex.count, 6); XCTAssertNotEqual(palette.first, palette.second) }
    }
    func testTileGridColumns() {
        XCTAssertEqual(PanelTileGrid.columns(width: 326, minimum: 140, spacing: 10), 2)
        XCTAssertEqual(PanelTileGrid.columns(width: 100, minimum: 140, spacing: 10), 1)
        XCTAssertEqual(PanelTileGrid.columns(width: 960, minimum: 140, spacing: 10), 6)
        XCTAssertEqual(PanelTileGrid.columns(width: .infinity, minimum: 140, spacing: 10), 1)
    }
}
