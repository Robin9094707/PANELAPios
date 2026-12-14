import XCTest
import SwiftUI
@testable import Panel

/// 5.27.0: one hub per server, no duplicate menu entries, one design – existing data keeps working.
@MainActor final class Panel5270Tests: XCTestCase {
    func testOldDashboardLayoutsStayReadable() {
        let name = "panel5270-" + UUID().uuidString
        let defaults = UserDefaults(suiteName: name)!
        defer { defaults.removePersistentDomain(forName: name) }
        let saved = ["server-a": ["identity", "minecraftTools", "storageTools", "health", "unknown"]]
        defaults.set(try? JSONEncoder().encode(saved), forKey: "dashboard.layouts.v1")
        let layouts = DashboardLayouts(defaults: defaults)
        XCTAssertEqual(layouts.cards("server-a", scope: .server), [.identity, .health], "removed cards are skipped, the rest stays")
        XCTAssertEqual(layouts.records["server-a"]?.count, 5, "stored layout is not rewritten just by reading it")
        XCTAssertNotNil(DashboardCard(rawValue: "minecraftTools"), "old raw values still decode")
        XCTAssertFalse(DashboardCard.available(.server).contains(.storageTools))
        XCTAssertEqual(Set(DashboardCard.available(.server)).count, DashboardCard.available(.server).count)
        XCTAssertTrue(DashboardCard.defaults(.server).allSatisfy { DashboardCard.available(.server).contains($0) })
    }

    func testUltrabansLiveInsideTheBanCenter() {
        XCTAssertTrue(SuiteToolCatalog.nested(.ultrabans, features: ["ban-center-v1"], live: true))
        XCTAssertFalse(SuiteToolCatalog.nested(.ultrabans, features: [], live: true), "older Suites keep the tile")
        XCTAssertTrue(SuiteTool.ultrabans.matches("ultrabann"), "still found by search")
        XCTAssertFalse(SuiteToolCatalog.nested(.banCenter, features: ["ban-center-v1"], live: true))
    }

    func testEveryGroupHasItsOwnColour() {
        let groups = Dictionary(grouping: SuiteTool.allCases.filter { $0 != .overview && $0 != .functions && $0 != .menu }, by: \.group)
        let tints = groups.values.compactMap { $0.first?.tint.description }
        XCTAssertEqual(Set(tints).count, tints.count, "one colour per directory group")
        for tools in groups.values { XCTAssertEqual(Set(tools.map { $0.tint.description }).count, 1) }
        let titles = SuiteTool.allCases.map(\.title)
        XCTAssertEqual(Set(titles).count, titles.count)
    }

    func testReleaseNotes() {
        XCTAssertEqual(WhatsNew.releases.first?.version, "5.27.0")
        XCTAssertEqual(WhatsNew.releases.first?.items.count, 4)
        XCTAssertEqual(Set(WhatsNew.releases.map(\.version)).count, WhatsNew.releases.count)
    }
}
