import XCTest
@testable import Panel

/// 5.28.2: Client-Schutz diagnostics.
@MainActor final class Panel5282Tests: XCTestCase {
    func testDiagnosticLevels() {
        XCTAssertEqual(SuiteClientGuardModel.diagnosticSymbol("error"), "xmark.octagon.fill")
        XCTAssertEqual(SuiteClientGuardModel.diagnosticSymbol("warning"), "exclamationmark.triangle.fill")
        XCTAssertEqual(SuiteClientGuardModel.diagnosticSymbol("info"), "info.circle")
        XCTAssertEqual(SuiteClientGuardModel.diagnosticSymbol("unknown"), "info.circle")
    }

    func testTeamScopeRetainsHiddenSelections() {
        let saved: Set<String> = ["data.players", "data.chat", "legacy"]
        XCTAssertEqual(TeamAccess.selection(saved, scope: ["data.players","data.chat"]), ["data.chat","data.players"])
        XCTAssertTrue(TeamAccess.needsReview(.object(["enabled": .bool(true), "mustChange": .bool(true)])))
        XCTAssertFalse(TeamAccess.needsReview(.object(["enabled": .bool(true)])))
    }

    func testReleaseNotes() {
        XCTAssertEqual(WhatsNew.releases.first?.version, "5.31.0")
        XCTAssertEqual(Set(WhatsNew.releases.map(\.version)).count, WhatsNew.releases.count)
    }
}
