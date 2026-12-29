import XCTest

final class PanelUITests: XCTestCase {
    var app: XCUIApplication!
    override func setUpWithError() throws {
        continueAfterFailure = false
        app = XCUIApplication(); app.launchArguments = ["--demo", "--demo-paused-download", "--demo-suite", "-AppleLanguages", "(de)", "-AppleLocale", "de_DE"]; app.launch()
    }
    func selectTab(_ title: String) {
        // More destinations use the same navigation stack as the rest of the server.
        // Return to the server workspace before switching tabs from a pushed page.
        for _ in 0..<4 {
            if app.tabBars.firstMatch.exists { break }
            let back = app.navigationBars.buttons.firstMatch
            guard back.exists else { break }; back.tap()
        }
        let direct = app.tabBars.buttons[title]
        if direct.exists { direct.tap(); return }
        let more = app.tabBars.buttons.matching(NSPredicate(format: "label IN %@", ["More", "Mehr"])).firstMatch
        XCTAssertTrue(more.waitForExistence(timeout: 10)); more.tap()
        let item = app.buttons[title].firstMatch
        XCTAssertTrue(item.waitForExistence(timeout: 10)); item.tap()
    }
    /// The home screen's floating search field can cover a row at the lower edge; scroll it clear before tapping.
    func tapClear(_ element: XCUIElement) {
        for _ in 0..<4 { if element.frame.midY < app.frame.height * 0.75 { break }; app.swipeUp(velocity: .slow) }
        element.tap()
    }
    func capture(_ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot()); attachment.name = name; attachment.lifetime = .keepAlways; add(attachment)
    }
    func test490HomeShortcutsAndHelpLaunch() throws {
        let advertising = app.buttons["Werbung"].firstMatch
        XCTAssertTrue(advertising.waitForExistence(timeout: 10))
        let shortcuts = app.buttons["Kurzbefehle"].firstMatch
        XCTAssertTrue(shortcuts.waitForExistence(timeout: 10)); shortcuts.tap()
        XCTAssertTrue(app.navigationBars["Kurzbefehle"].waitForExistence(timeout: 10))
        capture("4.9-Kurzbefehle")
        app.buttons["Fertig"].firstMatch.tap()
        XCTAssertTrue(app.buttons["Werbung"].firstMatch.waitForExistence(timeout: 10))
    }
    func test491SpecificServerShortcutsAndSelectablePicker() throws {
        executionTimeAllowance = 600
        app.terminate(); app.launchArguments += ["--demo-suite-shortcuts", "--demo-suite-schema-failure"]; app.launch()
        let first = "49100000-0000-0000-0000-000000000001", second = "49100000-0000-0000-0000-000000000002"
        let advertising = app.buttons["suite-quick-" + first + "-advertising"]
        XCTAssertTrue(advertising.waitForExistence(timeout: 15)); capture("4.9.1-Server-Schnellzugriffe"); advertising.tap()
        XCTAssertTrue(app.staticTexts["suiteTargetName"].waitForExistence(timeout: 10))
        XCTAssertEqual(app.staticTexts["suiteTargetName"].label, "Simplex SMP")
        XCTAssertFalse(app.navigationBars["Admin Suite wählen"].exists)
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Nur ansehen")).firstMatch.waitForExistence(timeout: 10))
        capture("4.9.1-Direkte-Werbung"); app.buttons["Fertig"].firstMatch.tap()
        let overview = app.buttons["suite-quick-" + second + "-overview"]
        for _ in 0..<3 { if overview.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(overview.waitForExistence(timeout: 10)); overview.tap()
        XCTAssertTrue(app.staticTexts["suiteSchemaNotice"].waitForExistence(timeout: 10))
        XCTAssertEqual(app.staticTexts["suiteTargetName"].label, "Simplex Test")
        capture("4.9.1-Schema-Ausfall-ohne-Blockade"); app.buttons["Fertig"].firstMatch.tap()
        app.buttons["openQuickHub"].tap()
        let choose = app.buttons["suite-choose-" + first]
        XCTAssertTrue(choose.waitForExistence(timeout: 10)); choose.tap()
        XCTAssertTrue(app.staticTexts["suiteTargetName"].waitForExistence(timeout: 10))
        XCTAssertEqual(app.staticTexts["suiteTargetName"].label, "Simplex SMP")
        XCTAssertFalse(app.navigationBars["Admin Suite wählen"].exists)
    }
    func test491FailedServerCanRetryWithoutBlockingOtherServers() throws {
        app.terminate(); app.launchArguments += ["--demo-suite-shortcuts", "--demo-suite-fail-second"]; app.launch()
        let first = "49100000-0000-0000-0000-000000000001", second = "49100000-0000-0000-0000-000000000002"
        let broken = app.buttons["suite-quick-" + second + "-overview"]
        for _ in 0..<3 { if broken.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(broken.waitForExistence(timeout: 15)); broken.tap()
        XCTAssertTrue(app.buttons["suiteConnectionRetry"].waitForExistence(timeout: 10))
        // The simulator can retain the previous list row while SwiftUI completes its transition.
        XCTAssertTrue(app.descendants(matching: .any)["suiteConnectionError"].firstMatch.waitForExistence(timeout: 10))
        XCTAssertTrue(app.descendants(matching: .any)["suiteConnectionProgress"].firstMatch.waitForNonExistence(timeout: 10))
        app.buttons["suiteConnectionRetry"].tap()
        XCTAssertTrue(app.buttons["suiteConnectionRetry"].waitForExistence(timeout: 10))
        capture("4.9.1-Fehler-statt-Endlosladen"); app.buttons["Fertig"].firstMatch.tap()
        let working = app.buttons["suite-quick-" + first + "-advertising"]
        for _ in 0..<3 { if working.isHittable { break }; app.swipeDown() }
        XCTAssertTrue(working.waitForExistence(timeout: 10)); working.tap()
        XCTAssertTrue(app.staticTexts["suiteTargetName"].waitForExistence(timeout: 10))
        XCTAssertEqual(app.staticTexts["suiteTargetName"].label, "Simplex SMP")
    }
    func testDemoDashboardConsoleFilesBackupsAndManagement() throws {
        executionTimeAllowance = 300
        let server = app.buttons["server-simplex1"]
        XCTAssertTrue(server.waitForExistence(timeout: 15)); capture("01-Workspace")
        tapClear(server)
        XCTAssertTrue(app.buttons["showPlayers"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["Server-TPS"].waitForExistence(timeout: 10)); capture("02-Live-Dashboard")
        selectTab("Konsole")
        XCTAssertTrue(app.textFields["consoleCommand"].waitForExistence(timeout: 10))
        let console = app.textViews["consoleOutput"]
        XCTAssertTrue(console.waitForExistence(timeout: 10))
        XCTAssertGreaterThan(console.frame.width, app.frame.width * 0.9)
        XCTAssertGreaterThan(console.frame.height, 100); capture("03-Konsole")
        selectTab("Dateien")
        let properties = app.buttons.containing(.staticText, identifier: "server.properties").firstMatch
        XCTAssertTrue(properties.waitForExistence(timeout: 10)); capture("04-Dateien")
        properties.tap()
        XCTAssertTrue(app.textViews["fileEditor"].waitForExistence(timeout: 10)); capture("05-Dateieditor")
        app.buttons["Schließen"].tap()
        selectTab("Backups")
        XCTAssertTrue(app.staticTexts["Before update"].waitForExistence(timeout: 10)); capture("06-Backups")
        selectTab("Verwalten")
        XCTAssertTrue(app.buttons["adminSuiteHub"].waitForExistence(timeout: 10)); capture("07-Verwalten")
        app.buttons["adminSuiteHub"].tap()
        XCTAssertTrue(app.staticTexts["Simplex Admin Suite"].waitForExistence(timeout: 10)); capture("18-Admin-Suite")
        app.buttons["Spieler, Geräte & Alt-Accounts"].tap()
        XCTAssertTrue(app.staticTexts["Gefundene Profile"].waitForExistence(timeout: 10))
        app.buttons.containing(.staticText, identifier: "TadMC_YT").firstMatch.tap()
        for _ in 0..<6 { if app.staticTexts["Live-Spielerwerte"].isHittable { break }; app.swipeUp() }
        XCTAssertTrue(app.staticTexts["Live-Spielerwerte"].waitForExistence(timeout: 10)); capture("19-Suite-Spielerakte")
        for _ in 0..<6 { if app.buttons["Alt-Accounts & deren Profile"].isHittable { break }; app.swipeDown() }
        app.buttons["Alt-Accounts & deren Profile"].tap()
        XCTAssertTrue(app.staticTexts[".BedrockDemo"].waitForExistence(timeout: 10)); capture("20-Suite-Alt-Accounts")
    }
    func testAdminRolesChatAndRestartNavigation() throws {
        let server=app.buttons["server-simplex1"];XCTAssertTrue(server.waitForExistence(timeout:15));tapClear(server);selectTab("Verwalten");app.buttons["adminSuiteHub"].tap()
        let management=app.buttons["Suite-Verwaltung & Wartungsmodus"]
        for _ in 0..<6 { if management.isHittable {break};app.swipeUp() }
        XCTAssertTrue(management.waitForExistence(timeout:10));management.tap()
        app.buttons["Suite-Administratoren & Rollen"].tap()
        XCTAssertTrue(app.staticTexts["Junior-Admin · nur kicken"].waitForExistence(timeout:10))
        XCTAssertFalse(app.staticTexts["RecentOffline"].exists)
        app.buttons.containing(.staticText,identifier:"TadMC_YT").firstMatch.tap()
        XCTAssertTrue(app.staticTexts["Bannschutz"].waitForExistence(timeout:10))
        XCTAssertTrue(app.switches["Spieler kicken"].waitForExistence(timeout:10));capture("Adminrechte-Gruppen-und-Bannschutz")
        app.navigationBars.buttons.firstMatch.tap();app.navigationBars.buttons.firstMatch.tap()
        app.buttons["Neustart planen & abbrechen"].tap()
        XCTAssertTrue(app.staticTexts["Kein Neustart geplant"].waitForExistence(timeout:10));XCTAssertTrue(app.textFields["Grund auf Deutsch (optional)"].exists || app.textViews.firstMatch.exists);capture("Lokalisierter-Neustart")
        app.navigationBars.buttons.firstMatch.tap();app.navigationBars.buttons.firstMatch.tap()
        let chat=app.buttons["Serverchat live"];for _ in 0..<6 {if chat.isHittable {break};app.swipeDown()}
        XCTAssertTrue(chat.waitForExistence(timeout:10));chat.tap();XCTAssertTrue(app.textFields["Anzeigename"].waitForExistence(timeout:10));XCTAssertTrue(app.buttons["Senden"].exists);capture("App-Livechat")
    }
    func testPlayerProfile20AndTargetedSearch() throws {
        let online = app.buttons["workspace-online-simplex1"]
        XCTAssertTrue(app.descendants(matching: .any)["home-online-count-simplex1"].firstMatch.waitForExistence(timeout: 15))
        XCTAssertTrue(online.waitForExistence(timeout: 15)); online.tap()
        XCTAssertTrue(app.staticTexts["iPhone · Demo"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.staticTexts["RecentOffline"].exists)
        app.segmentedControls.buttons["Zuletzt online"].tap()
        XCTAssertTrue(app.staticTexts["RecentOffline"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.staticTexts["TadMC_YT"].exists)
        app.segmentedControls.buttons["Alle"].tap()
        app.swipeDown()
        let search = app.searchFields.firstMatch
        XCTAssertTrue(search.waitForExistence(timeout: 10)); search.tap(); search.typeText("TadMC")
        let profile = app.buttons.containing(.staticText, identifier: "TadMC_YT").firstMatch
        XCTAssertTrue(profile.waitForExistence(timeout: 10)); profile.tap()
        for _ in 0..<5 { if app.buttons["NBT-Editor öffnen"].isHittable { break }; app.swipeUp() }
        XCTAssertEqual(app.buttons.matching(identifier: "NBT-Editor öffnen").count, 1)
        XCTAssertTrue(app.buttons["Aktuelles Inventar & Endertruhe"].exists)
        for _ in 0..<4 { if app.staticTexts["Zuletzt ausgeloggt"].isHittable { break }; app.swipeUp() }
        XCTAssertTrue(app.staticTexts["Zuletzt ausgeloggt"].exists)
        for _ in 0..<4 { if app.switches["profile-vpn-whitelist"].isHittable { break }; app.swipeUp() }
        XCTAssertTrue(app.switches["profile-vpn-whitelist"].exists); capture("31-Player-Profil-2")
    }
    func testDiscordSettingsChannelSelection() throws {
        let server = app.buttons["server-simplex1"]
        XCTAssertTrue(server.waitForExistence(timeout: 15)); tapClear(server)
        let discord = app.buttons["Discord verwalten"]
        for _ in 0..<5 { if discord.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(discord.waitForExistence(timeout: 10)); discord.tap()
        let channel = app.buttons.containing(.staticText, identifier: "Minecraft ↔ Discord Chat").firstMatch
        XCTAssertTrue(channel.waitForExistence(timeout: 10)); channel.tap()
        let picker = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Discord-Kanal")).firstMatch
        XCTAssertTrue(picker.waitForExistence(timeout: 10)); picker.tap()
        XCTAssertTrue(app.buttons["#server-chat"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["Deaktiviert / kein Kanal"].exists); capture("32-Discord-Kanalauswahl")
        app.buttons["Deaktiviert / kein Kanal"].tap()
        let manual = app.textFields["Kanal-ID manuell"]
        if !manual.waitForExistence(timeout: 3) { app.navigationBars.buttons.firstMatch.tap() }
        XCTAssertTrue(manual.waitForExistence(timeout: 5))
        XCTAssertNotEqual(manual.value as? String, "123456789012345678")
    }
    func testAltDashboardAndIgnoredInfrastructureIP() throws {
        let server = app.buttons["server-simplex1"]
        XCTAssertTrue(server.waitForExistence(timeout: 15)); tapClear(server)
        XCTAssertTrue(app.buttons["showPlayers"].waitForExistence(timeout: 10))
        selectTab("Verwalten")
        XCTAssertTrue(app.buttons["adminSuiteHub"].waitForExistence(timeout: 10)); app.buttons["adminSuiteHub"].tap()
        let dashboard = app.buttons["Alt-Account-Dashboard & IP-Regeln"]
        for _ in 0..<5 { if dashboard.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(dashboard.waitForExistence(timeout: 10)); dashboard.tap()
        XCTAssertTrue(app.staticTexts["Größte Gruppe"].waitForExistence(timeout: 10)); capture("29-Alt-Dashboard")
        let ips = app.buttons["IP-Ausschlüsse verwalten"]
        for _ in 0..<5 { if ips.isHittable { break }; app.swipeUp() }
        ips.tap()
        XCTAssertTrue(app.staticTexts["82.165.45.159"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["Für Alt-Erkennung ausgeschlossen"].exists); capture("30-Alt-IP-Regeln")
    }
    func testIntegratedSuitePlayersSearchDevicesAndOffline() throws {
        let online = app.buttons["workspace-online-simplex1"]
        XCTAssertTrue(online.waitForExistence(timeout: 15)); online.tap()
        XCTAssertTrue(app.staticTexts["iPhone · Demo"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.staticTexts["RecentOffline"].exists)
        app.segmentedControls.buttons["Zuletzt online"].tap()
        XCTAssertTrue(app.staticTexts["RecentOffline"].waitForExistence(timeout: 10))
        app.buttons.containing(.staticText, identifier: "RecentOffline").firstMatch.tap()
        let deviceRow = app.descendants(matching: .any)["player-device"].firstMatch
        XCTAssertTrue(deviceRow.waitForExistence(timeout: 10))
        XCTAssertTrue(deviceRow.label.contains("Letztes Gerät") && deviceRow.label.contains("Samsung · Demo"))
        capture("21-Offline-Spieler")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.segmentedControls.buttons["Alle"].tap()
        app.swipeDown()
        let search = app.searchFields.firstMatch
        XCTAssertTrue(search.waitForExistence(timeout: 10)); search.tap(); search.typeText("TadMC")
        let row = app.buttons.containing(.staticText, identifier: "TadMC_YT").firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 10)); row.tap()
        for _ in 0..<4 { if app.buttons["player-ultraban"].isHittable { break }; app.swipeUp() }
        XCTAssertTrue(app.buttons["player-ultraban"].exists)
        app.buttons["Alle Geräte anzeigen"].tap()
        XCTAssertTrue(app.staticTexts["iPhone · Demo"].waitForExistence(timeout: 10))
        capture("22-Spielergeraete")
    }
    func testDashboardCustomizationIsOptionalPersistentAndResetIsConfirmed() throws {
        executionTimeAllowance = 300
        let edit = app.buttons["editHomeLayout"]
        XCTAssertTrue(edit.waitForExistence(timeout: 15)); edit.tap()
        let addFleet = app.buttons["add-card-fleet"]
        if !addFleet.exists {
            for _ in 0..<4 { if app.buttons["reset-dashboard"].isHittable { break }; app.swipeUp() }
            app.buttons["reset-dashboard"].tap()
            app.alerts.buttons["confirm-reset-dashboard"].firstMatch.tap()
        }
        for _ in 0..<4 { if app.buttons["add-card-fleet"].isHittable { break }; app.swipeUp() }
        app.buttons["add-card-fleet"].tap()
        app.buttons["finish-dashboard"].tap()
        app.terminate(); app.launch()
        app.buttons["editHomeLayout"].tap()
        XCTAssertTrue(app.buttons["hide-card-fleet"].waitForExistence(timeout: 10))
        for _ in 0..<5 { if app.buttons["reset-dashboard"].isHittable { break }; app.swipeUp() }
        app.buttons["reset-dashboard"].tap()
        XCTAssertTrue(app.alerts.buttons["confirm-reset-dashboard"].firstMatch.waitForExistence(timeout: 5))
        app.alerts.buttons["cancel-reset-dashboard"].firstMatch.tap()
        for _ in 0..<4 { if app.buttons["hide-card-fleet"].isHittable { break }; app.swipeDown() }
        XCTAssertTrue(app.buttons["hide-card-fleet"].exists)
        for _ in 0..<5 { if app.buttons["reset-dashboard"].isHittable { break }; app.swipeUp() }
        app.buttons["reset-dashboard"].tap()
        app.alerts.buttons["confirm-reset-dashboard"].firstMatch.tap()
        app.buttons["finish-dashboard"].tap()
        let server = app.buttons["server-simplex1"]
        if !server.isHittable { app.swipeDown() }
        XCTAssertTrue(server.waitForExistence(timeout: 10)); tapClear(server)
        app.buttons["editServerLayout"].tap()
        for _ in 0..<4 { if app.buttons["add-card-health"].isHittable { break }; app.swipeUp() }
        app.buttons["add-card-health"].tap()
        app.buttons["finish-dashboard"].tap()
        for _ in 0..<9 { if app.staticTexts["Server-Gesundheit"].isHittable { break }; app.swipeUp() }
        XCTAssertTrue(app.staticTexts["Server-Gesundheit"].waitForExistence(timeout: 10)); capture("23-Health-Card")
        app.buttons["editServerLayout"].tap()
        for _ in 0..<6 { if app.buttons["reset-dashboard"].isHittable { break }; app.swipeUp() }
        app.buttons["reset-dashboard"].tap(); app.alerts.buttons["confirm-reset-dashboard"].firstMatch.tap()
        app.buttons["finish-dashboard"].tap()
        selectTab("Konsole")
        XCTAssertTrue(app.buttons["consoleHistory"].waitForExistence(timeout: 10))
        for _ in 0..<3 {
            if app.buttons["consoleHistory"].isHittable { break }
            app.scrollViews.containing(.button, identifier: "consoleHistory").firstMatch.swipeLeft()
        }
        app.buttons["consoleHistory"].tap()
        XCTAssertTrue(app.navigationBars["Befehlsverlauf"].waitForExistence(timeout: 5)); capture("24-Console-History")
        app.buttons["Fertig"].tap()
    }
    func testConsoleCategoriesCompactActionsAndStatisticsDrilldown() throws {
        executionTimeAllowance = 300
        app.terminate(); app.launchArguments.append("--demo-console-filters"); app.launch()
        let server = app.buttons["server-simplex1"]
        XCTAssertTrue(server.waitForExistence(timeout: 15)); tapClear(server)
        selectTab("Konsole")
        let console = app.textViews["consoleOutput"]
        XCTAssertTrue(console.waitForExistence(timeout: 10))
        for id in ["consoleHistory", "consoleEnd", "consolePause", "consoleShortcuts"] {
            XCTAssertTrue(app.buttons[id].isHittable, id)
            XCTAssertLessThan(app.buttons[id].frame.width, 70, id)
        }
        func category(_ raw: String, _ title: String, contains expected: String, excludes other: String) {
            app.buttons["consoleFilterMenu"].tap()
            let choice = app.buttons.matching(NSPredicate(format: "identifier == %@ OR label == %@", "console-category-" + raw, title)).firstMatch
            XCTAssertTrue(choice.waitForExistence(timeout: 5)); choice.tap()
            if !choice.waitForNonExistence(timeout: 2) { choice.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }
            XCTAssertTrue(choice.waitForNonExistence(timeout: 5), "Category menu must close after selection")
            let predicate = NSPredicate { _, _ in (console.value as? String ?? "").contains(expected) }
            XCTAssertEqual(XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: predicate, object: nil)], timeout: 10), .completed)
            XCTAssertFalse((console.value as? String ?? "").contains(other))
        }
        category("chat", "Chat", contains: "PLAYER_CHAT_ONLY", excludes: "DEMO_ERROR_ONLY")
        category("errors", "Fehler & Stacktraces", contains: "DEMO_ERROR_ONLY", excludes: "PLAYER_CHAT_ONLY")
        category("joins", "Spielerbeitritte", contains: "DemoGuest joined the game", excludes: "PLAYER_CHAT_ONLY")
        category("leaves", "Spieleraustritte", contains: "DemoGuest left the game", excludes: "joined the game")
        capture("25-Console-Filters")
    }
    func testStatisticsDeviceDrilldown() throws {
        let server = app.buttons["server-simplex1"]
        XCTAssertTrue(server.waitForExistence(timeout: 15)); tapClear(server)
        selectTab("Admin")
        let statistics = app.buttons["adminCenterStatistics"]
        for _ in 0..<8 { if statistics.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(statistics.waitForExistence(timeout: 10)); statistics.tap()
        XCTAssertTrue(app.staticTexts["suiteStatisticsTitle"].waitForExistence(timeout: 10)); capture("27-Statistics-Dashboard")
        let models = app.buttons["statistics-models"]
        for _ in 0..<6 { if models.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(models.waitForExistence(timeout: 10)); models.tap()
        let iphone = app.buttons["statistics-bucket-models|iphone · demo"].firstMatch
        XCTAssertTrue(iphone.waitForExistence(timeout: 10)); iphone.tap()
        XCTAssertTrue(app.staticTexts["statistics-group-title"].waitForExistence(timeout: 10))
        let player = app.buttons.containing(.staticText, identifier: ".BedrockDemo").firstMatch
        XCTAssertTrue(player.waitForExistence(timeout: 10)); capture("26-Statistics-Device-Players")
        player.tap()
        // The profile header and action bar sit above the device link; the list builds rows lazily.
        let devices = app.buttons["Alle Geräte anzeigen"]
        XCTAssertTrue(app.buttons["player-favorite"].waitForExistence(timeout: 10))
        for _ in 0..<6 { if devices.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(devices.waitForExistence(timeout: 10))
    }
    func testSuiteOperationsStructuredTelemetry() throws {
        let server = app.buttons["server-simplex1"]
        XCTAssertTrue(server.waitForExistence(timeout: 15)); tapClear(server)
        selectTab("Verwalten")
        XCTAssertTrue(app.buttons["adminSuiteHub"].waitForExistence(timeout: 10)); app.buttons["adminSuiteHub"].tap()
        let operations = app.buttons["Server, Statistiken & Discord-Protokolle"]
        for _ in 0..<5 { if operations.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(operations.waitForExistence(timeout: 10)); operations.tap()
        XCTAssertTrue(app.staticTexts["Tickdauer"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["Arbeitsspeicher"].exists)
        for _ in 0..<5 { if app.staticTexts["Wartende Einträge"].isHittable { break }; app.swipeUp() }
        XCTAssertTrue(app.staticTexts["Wartende Einträge"].exists)
        capture("28-Suite-Operations")
    }
    func testJavaWorldStorageAndNewWorkspaceCards() throws {
        let server = app.buttons["server-simplex1"]
        XCTAssertTrue(server.waitForExistence(timeout: 15)); tapClear(server)
        selectTab("Verwalten")
        let worlds = app.buttons["Java-Welten & Speicheranalyse"]
        for _ in 0..<5 { if worlds.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(worlds.waitForExistence(timeout: 10)); worlds.tap()
        let world = app.buttons["world"].firstMatch
        for _ in 0..<4 { if world.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(world.waitForExistence(timeout: 10)); world.tap()
        app.buttons["Weltdateien analysieren"].tap()
        XCTAssertTrue(app.staticTexts["Gesamtgröße"].waitForExistence(timeout: 15))
        XCTAssertTrue(app.staticTexts["Spielerdateien (.dat)"].exists)
        capture("29-Java-Weltspeicher")
        selectTab("Übersicht")
        app.buttons["editServerLayout"].tap()
        let tools = app.buttons["add-card-health"]
        for _ in 0..<8 { if tools.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(tools.waitForExistence(timeout: 10)); tools.tap()
        capture("30-Workspace-Karten")
        for _ in 0..<6 { if app.buttons["reset-dashboard"].isHittable { break }; app.swipeUp() }
        app.buttons["reset-dashboard"].tap(); app.alerts.buttons["confirm-reset-dashboard"].firstMatch.tap()
        app.buttons["finish-dashboard"].tap()
    }
    /// 6.0.0: every new page opens from the Admin tab without the extra directory step.
    func test600SettingsAndAppearance() throws {
        executionTimeAllowance = 300
        let settings = app.buttons["Einstellungen"].firstMatch
        XCTAssertTrue(settings.waitForExistence(timeout: 15)); settings.tap()
        XCTAssertTrue(app.buttons["Farben, Liquid Glass & Icon"].firstMatch.waitForExistence(timeout: 10)); capture("60-Einstellungen")
        app.buttons["Farben, Liquid Glass & Icon"].firstMatch.tap()
        XCTAssertTrue(app.staticTexts["Vorschau"].waitForExistence(timeout: 10)); capture("61-Aussehen")
        app.navigationBars.buttons.element(boundBy: 0).tap(); app.buttons["Fertig"].firstMatch.tap()
        XCTAssertTrue(app.buttons["server-simplex1"].waitForExistence(timeout: 15))
    }
    func test600AdminTabTeamAndChat() throws { try adminPages([("adminTeam", "Admin-Team"), ("staffChat", "Staff-Chat")]) }
    func test600AdminTabPacksAndShop() throws { try adminPages([("resourcePacks", "Ressourcenpakete"), ("shop", "Shop")]) }
    func test600AdminTabBotAndUpdates() throws { try adminPages([("discordBot", "Discord-Bot"), ("pluginUpdates", "Update-Zentrale")]) }
    /// Every new page is reachable from its tile right on the Admin tab.
    private func adminPages(_ pages: [(String, String)]) throws {
        executionTimeAllowance = 600
        let server = app.buttons["server-simplex1"]
        XCTAssertTrue(server.waitForExistence(timeout: 15)); tapClear(server)
        XCTAssertTrue(app.buttons["openAdminCenter"].waitForExistence(timeout: 10)); selectTab("Admin")
        XCTAssertTrue(app.staticTexts["adminCenterTitle"].waitForExistence(timeout: 10)); capture("62-Admin-Tab")
        for (tool, title) in pages {
            let tile = app.buttons["suiteTool-" + tool].firstMatch
            for _ in 0..<14 { if tile.exists && tile.isHittable { break }; app.swipeUp() }
            for _ in 0..<14 { if tile.exists && tile.isHittable { break }; app.swipeDown() }
            XCTAssertTrue(tile.waitForExistence(timeout: 5), tool); tile.tap()
            XCTAssertTrue(app.navigationBars[title].waitForExistence(timeout: 10), title)
            capture("63-" + title)
            app.navigationBars.buttons.element(boundBy: 0).tap()
            XCTAssertTrue(app.navigationBars[title].waitForNonExistence(timeout: 5))
        }
    }
    func testAdminCenterPlayerManagementAndWhatsNew() throws {
        executionTimeAllowance = 300
        app.terminate(); app.launchArguments.append("--whats-new"); app.launch()
        let proceed = app.buttons["whatsNewContinue"]
        XCTAssertTrue(proceed.waitForExistence(timeout: 15)); XCTAssertTrue(app.staticTexts["whatsNewTitle"].exists); capture("40-Was-ist-neu")
        proceed.tap()
        XCTAssertTrue(proceed.waitForNonExistence(timeout: 10))
        let server = app.buttons["server-simplex1"]
        XCTAssertTrue(server.waitForExistence(timeout: 15)); tapClear(server)
        XCTAssertTrue(app.buttons["openAdminCenter"].waitForExistence(timeout: 10))
        selectTab("Admin")
        XCTAssertTrue(app.staticTexts["adminCenterTitle"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["1 offener Report"].waitForExistence(timeout: 10)); capture("41-Admin-Zentrale")
        let online = app.buttons["adminCenterOnline-TadMC_YT"]
        XCTAssertTrue(online.waitForExistence(timeout: 10)); online.tap()
        XCTAssertTrue(app.buttons["player-quick-Kicken"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["player-quick-Nachricht"].exists)
        let favorite = app.buttons["player-favorite"]
        XCTAssertTrue(favorite.waitForExistence(timeout: 5)); favorite.tap(); capture("42-Profil-Schnellaktionen")
        app.buttons["player-quick-Kicken"].tap()
        XCTAssertTrue(app.buttons["Aktion prüfen"].waitForExistence(timeout: 10)); capture("43-Kick-Vorschau")
        app.buttons["Fertig"].firstMatch.tap()
        for _ in 0..<8 { if app.staticTexts["Moderationsakte"].isHittable { break }; app.swipeUp() }
        XCTAssertTrue(app.staticTexts["Moderationsakte"].exists); capture("44-Moderationsakte")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        let favorites = app.staticTexts["Favoriten"]
        for _ in 0..<6 { if favorites.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(favorites.waitForExistence(timeout: 10))
        let players = app.buttons["adminCenterPlayers"]
        for _ in 0..<6 { if players.isHittable { break }; app.swipeDown() }
        XCTAssertTrue(players.waitForExistence(timeout: 10)); players.tap()
        let flagged = app.buttons["player-filter-flagged"]
        XCTAssertTrue(flagged.waitForExistence(timeout: 10)); flagged.tap()
        XCTAssertTrue(app.staticTexts[".BedrockDemo"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.staticTexts["RecentOffline"].exists); capture("45-Filter-Auffaellig")
        // Restore the shared simulator state: remove the favorite again.
        flagged.tap()
        let entry = app.buttons.containing(.staticText, identifier: "TadMC_YT").firstMatch
        XCTAssertTrue(entry.waitForExistence(timeout: 10)); entry.tap()
        XCTAssertTrue(favorite.waitForExistence(timeout: 10)); favorite.tap()
    }
    func testConnectionFormRequiresURLAndClientKey() throws {
        app.swipeUp()
        let connect = app.buttons["Eigenes Panel verbinden"]
        XCTAssertTrue(connect.waitForExistence(timeout: 10))
        connect.tap()
        XCTAssertTrue(app.textFields["panelURL"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.secureTextFields["apiKey"].exists)
        XCTAssertFalse(app.buttons["Verbinden"].isEnabled)
        capture("08-Panel-verbinden")
    }
}


