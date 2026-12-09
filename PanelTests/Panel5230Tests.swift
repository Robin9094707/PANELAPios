import XCTest
@testable import Panel

/// 5.23.0: Anti-Spam & Link-Filter (Admin Suite 10.30.0).
@MainActor final class Panel5230Tests: XCTestCase {
    func testAntiSpamToolIsRegistered() {
        XCTAssertEqual(SuiteTool.antiSpam.permission, SuiteAntiSpamModel.viewPermission)
        XCTAssertEqual(SuiteTool.antiSpam.feature, SuiteAntiSpamModel.feature)
        XCTAssertEqual(SuiteTool.antiSpam.group, "Moderation & PowerBot")
        XCTAssertTrue(SuiteTool.antiSpam.matches("regex"))
        XCTAssertTrue(SuiteTool.antiSpam.matches("werbung"))
        XCTAssertEqual(SuiteTool(rawValue: SuiteShortcutTool.antiSpam.rawValue), .antiSpam)
        XCTAssertFalse(SuiteToolCatalog.nested(.antiSpam, features: [SuiteAntiSpamModel.feature], live: true))
    }

    func testNumbersSurviveBoolDecoding() throws {
        // JSON liest 0/1 als Bool – Muster-ID 1 oder „1 Treffer“ dürfen nicht zu 0 werden.
        let json = try JSON.parse(#"{"id":1,"zero":0,"hits":12,"text":"7","on":true}"#)
        XCTAssertEqual(SuiteAntiSpamModel.number(json["id"]), 1)
        XCTAssertEqual(SuiteAntiSpamModel.number(json["zero"]), 0)
        XCTAssertEqual(SuiteAntiSpamModel.number(json["hits"]), 12)
        XCTAssertEqual(SuiteAntiSpamModel.number(json["text"]), 7)
        XCTAssertTrue(SuiteAntiSpamModel.flag(json["on"]))
        XCTAssertTrue(SuiteAntiSpamModel.flag(.number(1)))
        XCTAssertFalse(SuiteAntiSpamModel.flag(.null))
    }

    func testLinesAndClamping() {
        XCTAssertEqual(SuiteAntiSpamModel.lines(" simplexsmp.eu \nSimplexSMP.eu, https://discord.gg/abc\n\n"), ["simplexsmp.eu", "https://discord.gg/abc"])
        XCTAssertEqual(SuiteAntiSpamModel.clamped("burstLimit", 1), 2)
        XCTAssertEqual(SuiteAntiSpamModel.clamped("burstLimit", 99), 30)
        XCTAssertEqual(SuiteAntiSpamModel.clamped("minIntervalMillis", -5), 0)
        XCTAssertEqual(SuiteAntiSpamModel.clamped("duplicateWindowMillis", 10), 1_000)
    }

    func testRuleBodyAndSubtitle() {
        XCTAssertNil(SuiteAntiSpamModel.ruleBody(pattern: "   ", label: "", allow: false))
        let body = SuiteAntiSpamModel.ruleBody(pattern: " \\bendra\\w* ", label: " Endra ", allow: true)
        XCTAssertEqual(body?["pattern"], .string("\\bendra\\w*"))
        XCTAssertEqual(body?["label"], .string("Endra"))
        XCTAssertEqual(body?["mode"], .string("allow"))
        XCTAssertEqual(body?["operation"], .string("rule-add"))
        let rule = JSON.object(["label": .string("Endra"), "mode": .string("block"), "hits": .bool(true)])
        XCTAssertEqual(SuiteAntiSpamModel.ruleSubtitle(rule), "Endra · Blockiert · 1 Treffer")
    }

    func testVerdict() {
        let blocked = JSON.object(["blocked": .bool(true), "linkFilterOn": .bool(true), "findings": .array([
            .object(["allowed": .bool(true), "reason": .string("Erlaubter Link")]),
            .object(["allowed": .bool(false), "reason": .string("Getarnte Domain mit Abständen")])
        ])])
        XCTAssertEqual(SuiteAntiSpamModel.verdict(blocked).blocked, true)
        XCTAssertEqual(SuiteAntiSpamModel.verdict(blocked).title, "Würde blockiert: Getarnte Domain mit Abständen")
        XCTAssertEqual(SuiteAntiSpamModel.verdict(.object(["blocked": .bool(false), "linkFilterOn": .bool(true)])).title, "Würde durchgelassen.")
        XCTAssertEqual(SuiteAntiSpamModel.verdict(.object(["blocked": .bool(false), "linkFilterOn": .bool(false)])).blocked, false)
        XCTAssertEqual(SuiteAntiSpamModel.changes(.object(["changes": .array([.string("Zierschrift"), .string("unsichtbare Zeichen")])])), "Zierschrift, unsichtbare Zeichen")
        XCTAssertEqual(SuiteAntiSpamModel.changes(.null), "nichts")
    }

    func testOptionKeysAreUnique() {
        let keys = (SuiteAntiSpamModel.detection + SuiteAntiSpamModel.cleaning).map(\.key)
        XCTAssertEqual(Set(keys).count, keys.count)
        XCTAssertTrue(SuiteAntiSpamModel.cleaning.allSatisfy { $0.key.hasPrefix("clean_") })
    }

    func testWhatsNewListsThisRelease() {
        XCTAssertTrue(WhatsNew.releases.contains { $0.version == "5.23.0" })
    }
}
