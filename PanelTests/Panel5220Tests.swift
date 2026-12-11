import XCTest
@testable import Panel

/// 5.22.0: Website-Editor (Admin Suite 10.29.0).
@MainActor final class Panel5220Tests: XCTestCase {
    func testWebsiteToolIsRegistered() {
        XCTAssertEqual(SuiteTool.website.permission, "data.website")
        XCTAssertEqual(SuiteTool.website.feature, "website-v1")
        XCTAssertEqual(SuiteTool.website.feature, SuiteWebsiteModel.feature)
        XCTAssertTrue(SuiteTool.website.matches("domain"))
        XCTAssertTrue(SuiteTool.website.matches("homepage"))
        XCTAssertEqual(SuiteTool(rawValue: SuiteShortcutTool.website.rawValue), .website)
    }

    func testDecodeKeepsZeroAndOneAsNumbers() throws {
        let data = Data(#"{"limit":1,"zero":0,"on":true,"off":false,"port":19132,"text":"1","list":[1,true]}"#.utf8)
        let json = try SuiteWebsiteModel.decode(data)
        XCTAssertEqual(json["limit"], .number(1))
        XCTAssertEqual(json["zero"], .number(0))
        XCTAssertEqual(json["on"], .bool(true))
        XCTAssertEqual(json["off"], .bool(false))
        XCTAssertEqual(json["port"], .number(19132))
        XCTAssertEqual(json["text"], .string("1"))
        XCTAssertEqual(json["list"], .array([.number(1), .bool(true)]))
        // Encoding keeps the number.
        let encoded = String(data: try SuiteWebsiteModel.encode(.object(["limit": .number(1)])), encoding: .utf8)
        XCTAssertEqual(encoded?.contains("true"), false)
        XCTAssertEqual(try SuiteWebsiteModel.decode(Data((encoded ?? "").utf8))["limit"], .number(1))
    }

    func testPathsReadAndWriteNestedValues() {
        let site: JSON = .object(["pages": .array([.object(["title": .object(["de": .string("Start")]), "blocks": .array([])])])])
        let path: [SuiteWebsiteModel.Step] = [.key("pages"), .index(0), .key("title"), .key("en")]
        let changed = SuiteWebsiteModel.set(site, path, .string("Home"))
        XCTAssertEqual(SuiteWebsiteModel.get(changed, path), .string("Home"))
        XCTAssertEqual(SuiteWebsiteModel.get(changed, [.key("pages"), .index(0), .key("title"), .key("de")]), .string("Start"))
        // Out-of-range indices change nothing.
        XCTAssertEqual(SuiteWebsiteModel.set(site, [.key("pages"), .index(4), .key("x")], .bool(true)), site)
        XCTAssertEqual(SuiteWebsiteModel.get(site, [.key("pages"), .index(9)]), .null)
    }

    private var catalogJSON: JSON {
        .object([
            "site": .array([.object(["id": .string("name"), "kind": .string("text"), "label": .string("Servername"), "max": .number(60)])]),
            "page": .array([.object(["id": .string("icon"), "kind": .string("choice"), "label": .string("Symbol"), "options": .array([.object(["value": .string("star"), "label": .string("star")])])])]),
            "blocks": .array([.object([
                "type": .string("news"), "label": .string("News"), "description": .string("Beiträge"), "icon": .string("bolt"),
                "defaults": .object(["limit": .number(6), "title": .object(["de": .string("Neuigkeiten"), "en": .string("News")])]),
                "fields": .array([
                    .object(["id": .string("title"), "kind": .string("i18n"), "label": .string("Überschrift")]),
                    .object(["id": .string("items"), "kind": .string("list"), "label": .string("Beiträge"), "max": .number(60), "title": .string("title"), "fields": .array([
                        .object(["id": .string("title"), "kind": .string("i18n"), "label": .string("Titel")]),
                        .object(["id": .string("text"), "kind": .string("i18n-long"), "label": .string("Text")]),
                        .object(["id": .string("pinned"), "kind": .string("bool"), "label": .string("Oben")]),
                        .object(["id": .string("tag"), "kind": .string("choice"), "label": .string("Kategorie"), "options": .array([.object(["value": .string("update"), "label": .string("Update")])])])
                    ])])
                ])
            ])]),
            "limits": .object(["pages": .number(16), "blocks": .number(40), "mediaBytes": .number(8_388_608)])
        ])
    }

    func testCatalogAndNewBlocks() throws {
        let catalog = SuiteWebsiteModel.catalog(catalogJSON)
        XCTAssertEqual(catalog.site.first?.max, 60)
        XCTAssertEqual(catalog.maxBlocks, 40)
        let news = try XCTUnwrap(catalog.block("news"))
        XCTAssertEqual(news.fields[1].titleKey, "title")
        XCTAssertEqual(news.fields[1].fields.count, 4)
        let block = SuiteWebsiteModel.newBlock(news)
        XCTAssertEqual(block["type"], .string("news"))
        XCTAssertEqual(block["limit"], .number(6))
        XCTAssertEqual(block["items"], .array([]))
        XCTAssertEqual(block["id"].string.count, 10)
        XCTAssertEqual(SuiteWebsiteModel.blockTitle(block, catalog: catalog), "Neuigkeiten")
        let item = SuiteWebsiteModel.newItem(news.fields[1])
        XCTAssertEqual(item["pinned"], .bool(false))
        XCTAssertEqual(item["tag"], .string("update"))
        XCTAssertEqual(item["text"], .object(["de": .string(""), "en": .string("")]))
        XCTAssertEqual(SuiteWebsiteModel.itemTitle(item, field: news.fields[1], index: 2), "Eintrag 3")
        XCTAssertEqual(SuiteWebsiteModel.aiFields(news).map(\.id), [])
    }

    func testPagesMoveAndDuplicate() throws {
        var site: JSON = .object(["pages": .array([.object(["id": .string("home"), "slug": .string("")]), .object(["id": .string("b"), "slug": .string("seite-2")])])])
        let added = try XCTUnwrap(SuiteWebsiteModel.addingPage(site))
        XCTAssertEqual(added.index, 2)
        XCTAssertEqual(SuiteWebsiteModel.pages(added.site)[2]["slug"], .string("seite-3"))
        site = added.site
        XCTAssertNil(SuiteWebsiteModel.addingPage(site, limit: 3))
        let ids = SuiteWebsiteModel.moved(SuiteWebsiteModel.pages(site), from: IndexSet(integer: 2), to: 0).map { $0["slug"].string }
        XCTAssertEqual(ids, ["seite-3", "", "seite-2"])
        let down = SuiteWebsiteModel.moved([.string("a"), .string("b"), .string("c")], from: IndexSet(integer: 0), to: 3)
        XCTAssertEqual(down, [.string("b"), .string("c"), .string("a")])
        let block: JSON = .object(["id": .string("x"), "items": .array([.object(["id": .string("y"), "title": .string("T")])])])
        let copy = SuiteWebsiteModel.duplicate(block)
        XCTAssertNotEqual(copy["id"], block["id"])
        XCTAssertNotEqual(copy["items"].array[0]["id"], .string("y"))
        XCTAssertEqual(copy["items"].array[0]["title"], .string("T"))
    }

    func testServerHelpers() {
        XCTAssertNil(SuiteWebsiteModel.portProblem("8080", minecraftPort: 25565))
        XCTAssertNotNil(SuiteWebsiteModel.portProblem("25565", minecraftPort: 25565))
        XCTAssertNotNil(SuiteWebsiteModel.portProblem("70000", minecraftPort: 25565))
        XCTAssertNotNil(SuiteWebsiteModel.portProblem("abc", minecraftPort: 25565))
        XCTAssertTrue(SuiteWebsiteModel.portHint(8080).contains("auch hinter Cloudflare"))
        XCTAssertTrue(SuiteWebsiteModel.portHint(25570).contains("graue Wolke"))
        XCTAssertFalse(SuiteWebsiteModel.serverStatus(.object(["enabled": .bool(false)])).ok)
        XCTAssertTrue(SuiteWebsiteModel.serverStatus(.object(["enabled": .bool(true), "running": .bool(true), "port": .number(8080)])).ok)
        XCTAssertEqual(SuiteWebsiteModel.serverStatus(.object(["enabled": .bool(true), "running": .bool(false), "status": .string("Port belegt")])).title, "Port belegt")
    }

    func testFieldConversions() throws {
        let rgb = try XCTUnwrap(SuiteWebsiteModel.rgb("#5bd65b"))
        XCTAssertEqual(SuiteWebsiteModel.hex(rgb.0, rgb.1, rgb.2), "#5bd65b")
        XCTAssertNil(SuiteWebsiteModel.rgb("green"))
        let date = try XCTUnwrap(SuiteWebsiteModel.date("2026-12-07", withTime: false))
        XCTAssertEqual(SuiteWebsiteModel.string(date, withTime: false), "2026-12-07")
        let minute = try XCTUnwrap(SuiteWebsiteModel.date("2026-12-24T18:30", withTime: true))
        XCTAssertEqual(SuiteWebsiteModel.string(minute, withTime: true), "2026-12-24T18:30")
        XCTAssertEqual(SuiteWebsiteModel.imageType(Data([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0])), "image/png")
        XCTAssertEqual(SuiteWebsiteModel.imageType(Data([0x52, 0x49, 0x46, 0x46, 0, 0, 0, 0, 0x57, 0x45, 0x42, 0x50])), "image/webp")
        XCTAssertNil(SuiteWebsiteModel.imageType(Data(repeating: 0, count: 12)))
        XCTAssertEqual(SuiteWebsiteModel.text(.object(["de": .string(""), "en": .string("Hello")]), "de"), "Hello")
        XCTAssertEqual(SuiteWebsiteModel.pageAddress(.object(["slug": .string("")])), "/")
        XCTAssertEqual(SuiteWebsiteModel.pageAddress(.object(["slug": .string("regeln")])), "/regeln")
        XCTAssertEqual(SuiteWebsiteModel.Device.desktop.scale(available: 683), 0.5, accuracy: 0.001)
        XCTAssertEqual(SuiteWebsiteModel.Device.phone.scale(available: 1000), 1)
    }

    func testAIAnswerIsApplied() throws {
        let catalog = SuiteWebsiteModel.catalog(.object(["blocks": .array([.object([
            "type": .string("html"), "label": .string("HTML"),
            "fields": .array([.object(["id": .string("title"), "kind": .string("i18n")]), .object(["id": .string("html"), "kind": .string("i18n-html")])])
        ])])]))
        let type = try XCTUnwrap(catalog.block("html"))
        XCTAssertEqual(SuiteWebsiteModel.aiFields(type).map(\.id), ["html"])
        let answer: JSON = .object(["title": .object(["de": .string("Welten"), "en": .string("Worlds")]), "html": .object(["de": .string("<p>A</p>"), "en": .string("<p>B</p>")])])
        let block = SuiteWebsiteModel.applyAI(.object(["id": .string("h"), "type": .string("html")]), result: answer, field: type.fields[1], type: type)
        XCTAssertEqual(block["title"]["en"], .string("Worlds"))
        XCTAssertEqual(block["html"]["de"], .string("<p>A</p>"))
        XCTAssertEqual(block["id"], .string("h"))
        let body = SuiteWebsiteModel.saveBody(operation: "publish", site: nil, revision: 7)
        XCTAssertEqual(body["expected"], .number(7))
        XCTAssertNil(body["site"])
    }
}

extension Panel5220Tests {
    func testReleaseMetadata() {
        XCTAssertTrue(WhatsNew.releases.contains { $0.version == "5.22.0" })
        XCTAssertTrue(WhatsNew.releases.contains { $0.version == "5.21.2" })
        XCTAssertFalse(WhatsNew.releases.first?.items.isEmpty ?? true)
    }
}
