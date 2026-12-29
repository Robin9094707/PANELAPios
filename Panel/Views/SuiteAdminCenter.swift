import SwiftUI

/// Java heads come from the public mc-heads.net service; Bedrock/Floodgate profiles keep the platform icon.
struct SuitePlayerAvatar: View {
    let row: JSON
    var size: CGFloat = 34
    var platformOverride: PlayerPlatform? = nil
    @AppStorage("suite.playerHeads") private var heads = true
    var platform: PlayerPlatform { platformOverride ?? PlayerPlatform.resolve(row) }
    var headURL: URL? {
        guard heads, row["client"].string.uppercased() != "BEDROCK", let uuid = UUID(uuidString: row["id"].string), !uuid.uuidString.hasPrefix("00000000-0000-0000-") else { return nil }
        return URL(string: "https://mc-heads.net/avatar/" + uuid.uuidString + "/" + String(Int(size * 2)))
    }
    var body: some View {
        Group {
            if let url = headURL {
                AsyncImage(url: url) { image in image.resizable().interpolation(.none) } placeholder: { PlayerPlatformIcon(platform: platform, size: size * 0.7) }
                    .frame(width: size, height: size).clipShape(RoundedRectangle(cornerRadius: size * 0.22))
            } else { PlayerPlatformIcon(platform: platform, size: size * 0.78).frame(width: size, height: size) }
        }.overlay(alignment: .bottomTrailing) {
            if row["online"].bool { Circle().fill(.green).frame(width: size * 0.28, height: size * 0.28).overlay { Circle().strokeBorder(.background, lineWidth: 2) }.offset(x: 3, y: 3) }
        }.accessibilityHidden(true)
    }
}

/// Compact moderation badges for player rows and profile headers.
struct SuitePlayerBadges: View {
    struct Badge: Identifiable, Equatable { let title: String; let symbol: String; let color: Color; var id: String { title } }
    let row: JSON
    var body: some View {
        let badges = Self.badges(row)
        if !badges.isEmpty {
            HStack(spacing: 5) { ForEach(badges) { badge in Label(badge.title, systemImage: badge.symbol).labelStyle(.titleAndIcon).font(.caption2.weight(.semibold)).lineLimit(1).padding(.horizontal, 7).padding(.vertical, 3).background(badge.color.opacity(0.15), in: Capsule()).foregroundStyle(badge.color) } }
                .accessibilityElement(children: .combine)
        }
    }
    static func badges(_ row: JSON) -> [Badge] {
        var result: [Badge] = []
        if row["ban"].bool {
            // 5.13.0: blocked alternative accounts are marked separately from main bans.
            if row["banRole"].string == "alt" { result.append(Badge(title: "Alt-Konto gesperrt", symbol: "person.2.slash", color: .orange)) }
            else { result.append(Badge(title: "Gebannt", symbol: "hand.raised.fill", color: .red)) }
        }
        if row["mute"].bool { result.append(Badge(title: "Stumm", symbol: "speaker.slash.fill", color: .orange)) }
        if row["warnings"].int > 0 { result.append(Badge(title: row["warnings"].int == 1 ? "1 Warnung" : "\(row["warnings"].int) Warnungen", symbol: "exclamationmark.triangle.fill", color: .yellow)) }
        if !row["staff"].string.isEmpty { result.append(Badge(title: "Team", symbol: "person.badge.shield.checkmark.fill", color: Color.panelAccent)) }
        return result
    }
}

struct SuiteAdminCenterView: View {
    @ObservedObject var model: SuiteModel
    @ObservedObject var live: LiveServer
    @StateObject private var center = SuiteAdminCenterModel()
    @ObservedObject private var bookmarks = SuitePlayerBookmarks.shared
    @Environment(\.scenePhase) private var scenePhase
    @State private var restartSheet = false
    @State private var adminLogUnread = 0
    @AppStorage("suite.dashboard.compact") private var compactDashboard = false
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var toolSearch = ""
    var body: some View {
        Group {
            if let suite = model.api { content(suite) }
            else {
                List {
                    Section {
                        Label("Admin-Zentrale", systemImage: "shield.lefthalf.filled").font(.title2.bold()).foregroundStyle(Color.panelAccent)
                        if model.busy { ProgressView("Admin Suite verbinden …") }
                        Text(model.error ?? "Die gespeicherte Suite-Verbindung wird geprüft.").foregroundStyle(.secondary)
                        Button("Erneut verbinden", systemImage: "arrow.clockwise") { Task { await model.load(force: true) } }.disabled(model.busy)
                        NavigationLink("Kopplung prüfen") { SuiteHubView(panel: model.panel, server: model.server, model: model) }
                    }
                }.panelScreen()
            }
        }.toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Toggle("Kompakt · Werkzeuge zuerst", isOn: $compactDashboard)
                } label: { Label("Admin-Ansicht", systemImage: "slider.horizontal.3") }
            }
        }.searchable(text: $toolSearch, prompt: "Werkzeuge & Einstellungen suchen").navigationTitle("Admin").task { await model.load() }
    }
    func content(_ suite: SuiteAPI) -> some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 18) {
                if toolSearch.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    header(suite)
                    alerts(suite)
                    if !compactDashboard { metrics }
                    SuiteDirectControlCard(suite: suite, restarting: dashboard["restart"]["active"].bool, openRestart: { restartSheet = true }) { await center.load(suite) }
                    if compactDashboard { tools(suite) }
                    onlinePlayers(suite)
                    bookmarksCard(suite)
                    if !compactDashboard { tools(suite) }
                    if !compactDashboard { activity(suite) }
                } else {
                    tools(suite)
                }
            }.padding(20).frame(maxWidth: 1000).frame(maxWidth: .infinity)
        }.panelScreen().refreshable { await model.load(force: true); await center.load(suite) }.scrollBounceBehavior(.always)
            .task(id: "\(scenePhase)-\(ObjectIdentifier(suite))") {
                guard scenePhase == .active else { return }
                await center.load(suite); await loadAdminLog(suite)
                while !Task.isCancelled {
                    do { try await Task.sleep(for: .seconds(center.dashboard["restart"]["active"].bool ? 3 : 20)) } catch { return }
                    await center.load(suite); await loadAdminLog(suite)
                }
            }
            .sheet(isPresented: $restartSheet) { NavigationStack { SuiteRestartView(suite: suite).toolbar { ToolbarItem(placement: .confirmationAction) { Button("Fertig") { restartSheet = false } } } } }
    }
    var dashboard: JSON { center.dashboard }
    func loadAdminLog(_ suite: SuiteAPI) async {
        guard suite.features.contains("admin-log-v1"), suite.can("data.admin-log") else { return }
        if let value = try? await suite.data("admin-log") { adminLogUnread = value["unread"].int }
    }
    func header(_ suite: SuiteAPI) -> some View {
        HStack(alignment: .center, spacing: 14) {
            ZStack { RoundedRectangle(cornerRadius: 16).fill(LinearGradient(colors: [Color.panelAccent, Color.panelSecondary], startPoint: .topLeading, endPoint: .bottomTrailing)).frame(width: 54, height: 54); Image(systemName: "shield.lefthalf.filled").font(.title2.bold()).foregroundStyle(.white) }.accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                Text("Admin-Zentrale").font(.title2.bold()).accessibilityIdentifier("adminCenterTitle")
                HStack(spacing: 6) {
                    Circle().fill(center.error != nil ? Color.orange : (loaded ? Color.green : Color.secondary)).frame(width: 7, height: 7)
                    Text("Suite " + (dashboard["version"].string.isEmpty ? model.health["version"].string : dashboard["version"].string) + " · " + scopeName(suite.scope)).font(.caption).foregroundStyle(.secondary)
                }
                if let updated = center.updated { Text("Stand " + updated.formatted(date: .omitted, time: .standard)).font(.caption2).foregroundStyle(.secondary).monospacedDigit() }
            }
            Spacer()
            if center.busy { ProgressView() }
            else { Button("Admin-Zentrale aktualisieren", systemImage: "arrow.clockwise") { Task { await center.load(suite); await loadAdminLog(suite) } }.labelStyle(.iconOnly).buttonStyle(.glass) }
        }.card()
    }
    var metrics: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: typeSize.isAccessibilitySize ? 270 : 150), spacing: 12)], spacing: 12) {
            SuiteMetricTile(title: "Spieler online", symbol: "person.2.fill", value: playersValue, detail: playersDetail, tint: Color.panelAccent, fraction: playersFraction)
            SuiteMetricTile(title: "Server-TPS", symbol: "speedometer", value: tpsValue, detail: tpsDetail, tint: tpsTint, fraction: tpsFraction)
            SuiteMetricTile(title: "Arbeitsspeicher", symbol: "memorychip", value: ramValue, detail: ramDetail, tint: .blue, fraction: SuiteAdminDashboard.ramFraction(dashboard))
            SuiteMetricTile(title: "Profile", symbol: "person.crop.rectangle.stack", value: profilesValue, detail: profilesDetail, tint: .orange, fraction: nil)
        }
    }
    var loaded: Bool { dashboard != .null }
    var playersValue: String { loaded ? "\(dashboard["online"].int) / \(dashboard["maxPlayers"].int)" : "–" }
    var playersDetail: String { dashboard["active24h"] == .null ? "\(dashboard["profiles"].int) Profile" : "\(dashboard["active24h"].int) aktiv in 24 h" }
    var playersFraction: Double? { dashboard["maxPlayers"].double > 0 ? dashboard["online"].double / dashboard["maxPlayers"].double : nil }
    var tps: Double { dashboard["tps"].double }
    var tpsValue: String { tps > 0 ? String(format: "%.1f", tps) : "–" }
    var tpsDetail: String { dashboard["mspt"].double > 0 ? String(format: "%.1f ms pro Tick", dashboard["mspt"].double) : "Tickdauer unbekannt" }
    var tpsTint: Color { switch SuiteAdminDashboard.tpsLevel(tps) { case 1: return .yellow; case 2: return .red; default: return .green } }
    var tpsFraction: Double? { tps > 0 ? min(1, tps / 20) : nil }
    var ramValue: String { dashboard["ramUsed"] == .null ? "–" : bytes(dashboard["ramUsed"].double) }
    var ramDetail: String { dashboard["ramMax"].double > 0 ? "von " + bytes(dashboard["ramMax"].double) : "Suite-JVM" }
    var profilesValue: String { loaded ? String(dashboard["profiles"].int) : "–" }
    var profilesDetail: String {
        if dashboard["new24h"] != .null { return "\(dashboard["new24h"].int) neu in 24 h" }
        let uptime = dashboard["uptime"].double
        return uptime > 0 ? "Laufzeit " + SuitePlayerView.duration(uptime) : "Gespeicherte Spieler"
    }
    @ViewBuilder func alerts(_ suite: SuiteAPI) -> some View {
        let items = SuiteAdminDashboard.alerts(dashboard)
        VStack(alignment: .leading, spacing: 12) {
            Label("Hinweise", systemImage: "bell.badge.fill").font(.headline)
            if dashboard == .null { Text(center.error ?? "Lagebild wird geladen …").font(.subheadline).foregroundStyle(.secondary) }
            else if items.isEmpty { Label("Alles ruhig · keine offenen Hinweise", systemImage: "checkmark.seal.fill").foregroundStyle(.green).accessibilityIdentifier("adminCenterCalm") }
            ForEach(items) { alert in alertRow(alert, suite: suite) }
            if let error = center.error, dashboard != .null { Label(error, systemImage: "exclamationmark.circle").font(.caption).foregroundStyle(.orange) }
        }.frame(maxWidth: .infinity, alignment: .leading).card()
    }
    @ViewBuilder func alertRow(_ alert: SuiteAdminAlert, suite: SuiteAPI) -> some View {
        let label = HStack(spacing: 12) {
            Image(systemName: alert.symbol).foregroundStyle(alert.critical ? .orange : Color.panelAccent).frame(width: 26)
            VStack(alignment: .leading, spacing: 2) { Text(alert.title).font(.subheadline.weight(.semibold)); Text(alert.detail).font(.caption).foregroundStyle(.secondary) }
            Spacer(); Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
        }.contentShape(Rectangle())
        switch alert.kind {
        case .restart: Button { restartSheet = true } label: { label }.buttonStyle(.plain)
        case .tickets: NavigationLink { SuiteTicketsView(suite: suite, panel: model.panel, server: model.server) } label: { label }.buttonStyle(.plain)
        case .maintenance: NavigationLink { SuiteManagementView(suite: suite, actions: model.actions) } label: { label }.buttonStyle(.plain)
        case .reports where suite.features.contains("moderation-center-v1"): NavigationLink { SuiteSecurityCenterView(suite: suite, panel: model.panel, server: model.server, actions: model.actions, area: .reports) } label: { label }.buttonStyle(.plain)
        case .bans where suite.features.contains("moderation-center-v1"): NavigationLink { SuiteSecurityCenterView(suite: suite, panel: model.panel, server: model.server, actions: model.actions, area: .bans) } label: { label }.buttonStyle(.plain)
        case .ultrabans: NavigationLink { SuiteUltraView(suite: suite, actions: model.actions) } label: { label }.buttonStyle(.plain)
        case .warnings, .mutes: NavigationLink { SuitePlayersView(suite: suite, panel: model.panel, server: model.server, actions: model.actions, initialFilter: suite.features.contains("players-filters-v3") ? .flagged : .all) } label: { label }.buttonStyle(.plain)
        default: label
        }
    }
    func onlinePlayers(_ suite: SuiteAPI) -> some View {
        let players = dashboard["players"].array, staff = dashboard["staff"].array
        return VStack(alignment: .leading, spacing: 12) {
            HStack { Label("Gerade online", systemImage: "dot.radiowaves.left.and.right").font(.headline); Spacer(); Text("\(dashboard["online"].int)").font(.headline.monospacedDigit()).foregroundStyle(.secondary) }
            if players.isEmpty { Text(dashboard == .null ? "Spieler werden geladen …" : "Gerade niemand online").font(.subheadline).foregroundStyle(.secondary) }
            else {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(spacing: 14) {
                        ForEach(players, id: \.["id"].string) { row in
                            NavigationLink { SuitePlayerView(suite: suite, panel: model.panel, server: model.server, player: row["id"].string, actions: model.actions, initialProfile: row) } label: {
                                VStack(spacing: 6) {
                                    SuitePlayerAvatar(row: row, size: 46)
                                    Text(row["name"].string).font(.caption.weight(.medium)).lineLimit(1).frame(maxWidth: 76)
                                    if row["ban"].bool || row["mute"].bool || row["warnings"].int > 0 { Image(systemName: "exclamationmark.triangle.fill").font(.caption2).foregroundStyle(.orange) }
                                }
                            }.buttonStyle(.plain).accessibilityLabel(row["name"].string).accessibilityIdentifier("adminCenterOnline-" + row["name"].string)
                        }
                    }.padding(.vertical, 4)
                }
            }
            if !staff.isEmpty {
                Divider()
                Label("Team online · \(staff.count)", systemImage: "person.badge.shield.checkmark.fill").font(.subheadline.weight(.semibold)).foregroundStyle(Color.panelAccent)
                ForEach(staff, id: \.["id"].string) { row in HStack { Image(systemName: row["operator"].bool ? "crown.fill" : "shield.fill").foregroundStyle(row["operator"].bool ? .orange : Color.panelAccent).frame(width: 22); Text(row["name"].string); Spacer(); Text(row["role"].string).font(.caption).foregroundStyle(.secondary).lineLimit(1) } }
            }
            NavigationLink { SuitePlayersView(suite: suite, panel: model.panel, server: model.server, actions: model.actions, initialFilter: .online) } label: { HStack { Label("Alle Spieler verwalten", systemImage: "person.2.fill"); Spacer(); Image(systemName: "chevron.right").font(.caption) } }.accessibilityIdentifier("adminCenterPlayers")
        }.frame(maxWidth: .infinity, alignment: .leading).card()
    }
    @ViewBuilder func bookmarksCard(_ suite: SuiteAPI) -> some View {
        let favorites = bookmarks.favorites(suite.bookmarkScope), recent = bookmarks.recent(suite.bookmarkScope)
        if !favorites.isEmpty || !recent.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                if !favorites.isEmpty {
                    Label("Favoriten", systemImage: "star.fill").font(.headline).foregroundStyle(.yellow)
                    ForEach(favorites) { entry in bookmarkLink(entry, suite: suite, symbol: "star.fill") }
                }
                if !recent.isEmpty {
                    HStack { Label("Zuletzt angesehen", systemImage: "clock.arrow.circlepath").font(.headline); Spacer(); Button("Leeren") { bookmarks.clearRecent(suite.bookmarkScope) }.font(.caption) }
                    ForEach(recent.prefix(5)) { entry in bookmarkLink(entry, suite: suite, symbol: "person.crop.circle") }
                }
            }.frame(maxWidth: .infinity, alignment: .leading).card()
        }
    }
    func bookmarkLink(_ entry: SuitePlayerBookmarks.Entry, suite: SuiteAPI, symbol: String) -> some View {
        NavigationLink { SuitePlayerView(suite: suite, panel: model.panel, server: model.server, player: entry.id, actions: model.actions) } label: {
            HStack { Image(systemName: symbol).foregroundStyle(symbol == "star.fill" ? .yellow : .secondary).frame(width: 22); Text(entry.name); Spacer(); Text(entry.at, style: .relative).font(.caption2).foregroundStyle(.secondary) }
        }.buttonStyle(.plain)
    }
    func tools(_ suite: SuiteAPI) -> some View {
        SuiteToolDirectoryView(suite: suite, actions: model.actions, panel: model.panel, server: model.server, live: live, badges: [.adminLog: adminLogUnread, .tickets: dashboard["tickets"]["open"].int], query: toolSearch, embedded: true)
    }
    @ViewBuilder func activity(_ suite: SuiteAPI) -> some View {
        let events = dashboard["events"].array, reports = dashboard["reports"].array
        if !events.isEmpty || !reports.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                if !reports.isEmpty {
                    Label("Offene Reports", systemImage: "flag.fill").font(.headline).foregroundStyle(.orange)
                    ForEach(reports, id: \.["id"].string) { row in
                        HStack { VStack(alignment: .leading, spacing: 2) { Text("#" + row["id"].string + " · " + row["name"].string).font(.subheadline.weight(.semibold)); Text(row["category"].string).font(.caption).foregroundStyle(.secondary) }; Spacer(); if let date = SuitePlayerPresentation.date(row["created"]) { Text(date, style: .relative).font(.caption2).foregroundStyle(.secondary) } }
                    }
                }
                if !events.isEmpty {
                    if !reports.isEmpty { Divider() }
                    Label("Letzte Ereignisse", systemImage: "bell.fill").font(.headline)
                    ForEach(Array(events.enumerated()), id: \.offset) { _, row in
                        HStack(alignment: .top, spacing: 10) {
                            Image(systemName: row["critical"].bool ? "exclamationmark.shield.fill" : "bell.fill").foregroundStyle(row["critical"].bool ? .orange : Color.panelAccent).frame(width: 22)
                            VStack(alignment: .leading, spacing: 2) { Text(row["title"].string).font(.subheadline.weight(.semibold)).lineLimit(2); Text(row["body"].string).font(.caption).foregroundStyle(.secondary).lineLimit(2) }
                            Spacer(); if let date = SuitePlayerPresentation.date(row["time"]) { Text(date, style: .relative).font(.caption2).foregroundStyle(.secondary) }
                        }
                    }
                    if suite.features.contains("events-v1") { NavigationLink("Alle Ereignisse") { SuiteSecurityCenterView(suite: suite, panel: model.panel, server: model.server, actions: model.actions, area: .events) }.font(.subheadline) }
                }
            }.frame(maxWidth: .infinity, alignment: .leading).card()
        }
    }
    func scopeName(_ value: String) -> String { switch value { case "full": return "Vollzugriff"; case "manage": return "Spieler & Moderation"; default: return "Nur lesen" } }
}

struct SuiteMetricTile: View {
    let title: String
    let symbol: String
    let value: String
    let detail: String
    let tint: Color
    let fraction: Double?
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Label(title, systemImage: symbol).font(.caption.weight(.semibold)).foregroundStyle(tint)
            Text(value).font(.system(.title2, design: .rounded, weight: .bold)).monospacedDigit().minimumScaleFactor(0.6).lineLimit(1).contentTransition(.numericText())
            Text(detail).font(.caption).foregroundStyle(.secondary).lineLimit(1).minimumScaleFactor(0.8)
            if let fraction { ProgressView(value: min(1, max(0, fraction))).tint(tint) } else { Capsule().fill(tint.opacity(0.14)).frame(height: 4) }
        }.frame(maxWidth: .infinity, alignment: .leading).card().accessibilityElement(children: .combine)
    }
}

/// 6.0.0: the most used switches of the server right on the Admin tab, plus what needs attention.
struct SuiteDirectControlCard: View {
    let suite: SuiteAPI
    let restarting: Bool
    let openRestart: () -> Void
    let changed: () async -> Void
    @State private var maintenance: Bool?
    @State private var updates = 0
    @State private var incomplete = 0
    @State private var pending: SuiteQuickTile?
    @State private var announcing = false
    @State private var message = ""
    @State private var busy = false
    @State private var notice = ""
    @State private var error: String?
    private var kinds: [SuiteQuickKind] {
        var result: [SuiteQuickKind] = []
        if suite.can("action.server.maintenance") { result.append(maintenance == true ? .maintenanceOff : .maintenanceOn) }
        if suite.can("action.server.chat") { result += [.chatOff, .chatOn] }
        if suite.can("action.server.save") { result.append(.saveWorlds) }
        return result
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack { Label("Direkt steuern", systemImage: "switch.2").font(.headline); Spacer(); if busy { ProgressView() } }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 140), spacing: 10)], spacing: 10) {
                if suite.can("action.server.restart") { button(restarting ? "Neustart läuft" : "Neustart", "arrow.clockwise.circle.fill", .red, action: openRestart) }
                ForEach(kinds) { kind in button(kind.title, kind.symbol, ThemeRGB(kind.color).color) { pending = SuiteQuickTile(kind: kind) } }
                if suite.can("action.server.announce") { button("Ankündigung", "megaphone.fill", .purple) { announcing = true } }
            }
            if updates > 0 { NavigationLink { SuiteUpdateCenterView(suite: suite) } label: { attention("\(updates) Updates verfügbar", "arrow.down.circle.fill", .blue) }.buttonStyle(.plain).accessibilityIdentifier("adminDirectUpdates") }
            if incomplete > 0 { NavigationLink { SuiteAdminTeamView(suite: suite) } label: { attention("\(incomplete) Admins noch nicht verknüpft", "person.crop.circle.badge.exclamationmark", .orange) }.buttonStyle(.plain).accessibilityIdentifier("adminDirectTeam") }
            if !notice.isEmpty { Label(notice, systemImage: "checkmark.circle.fill").font(.caption).foregroundStyle(.green) }
        }
        .frame(maxWidth: .infinity, alignment: .leading).card().accessibilityIdentifier("adminDirectControls")
        .task { await load() }
        .confirmationDialog(pending?.confirmation ?? "", isPresented: Binding(get: { pending != nil }, set: { if !$0 { pending = nil } }), titleVisibility: .visible, presenting: pending) { tile in
            Button(tile.title) { Task { await run(tile) } }
        }
        .alert("Ankündigung senden", isPresented: $announcing) {
            TextField("Nachricht an alle Spieler", text: $message)
            Button("Senden") { var tile = SuiteQuickTile(kind: .announce); tile.value = message; Task { await run(tile); message = "" } }
            Button("Abbrechen", role: .cancel) { }
        }
        .errorAlert($error)
    }
    private func button(_ title: String, _ symbol: String, _ tint: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 10) {
                SuiteRowIcon(symbol: symbol, tint: tint)
                Text(title).font(.subheadline.weight(.medium)).lineLimit(2).minimumScaleFactor(0.85).multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }.padding(10).frame(maxWidth: .infinity, minHeight: 52, alignment: .leading).contentShape(Rectangle())
                .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        }.buttonStyle(.plain).disabled(busy)
    }
    private func attention(_ title: String, _ symbol: String, _ tint: Color) -> some View {
        HStack(spacing: 10) { Image(systemName: symbol).foregroundStyle(tint); Text(title).font(.subheadline.weight(.semibold)); Spacer(); Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary) }.contentShape(Rectangle()).padding(.vertical, 4)
    }
    private func load() async {
        if suite.can("data.management"), let status = try? await suite.data("management", query: ["section": "status"]) { maintenance = status["maintenance"].bool }
        if suite.features.contains("plugin-updates-v1"), suite.can("data.plugins"), let value = try? await suite.request("plugin-updates") { updates = SuiteCenterModel.openCount(value) }
        if suite.features.contains("admin-team-v1"), let value = try? await suite.request("admin-team"), value["manage"].bool { incomplete = value["incomplete"].whole }
    }
    private func run(_ tile: SuiteQuickTile) async {
        busy = true; defer { busy = false }
        do { notice = try await SuiteQuickRunner.run(tile, record: suite.connection); Feedback.success(); await load(); await changed() }
        catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }
}

struct SuiteToolTile<Destination: View>: View {
    let title: String
    let symbol: String
    let tint: Color
    var badge = 0
    var identifier = ""
    /// 6.0.0: tiles inside a glass card stay plain. Dozens of nested glass layers made the Admin tab stutter.
    var plain = false
    @ViewBuilder let destination: () -> Destination
    private var shape: RoundedRectangle { RoundedRectangle(cornerRadius: 16, style: .continuous) }
    var body: some View {
        NavigationLink { destination() } label: {
            if plain { content.background(Color.primary.opacity(0.06), in: shape) } else { content.panelGlass(shape, interactive: true) }
        }.buttonStyle(.plain).accessibilityIdentifier(identifier.isEmpty ? "adminTool-" + title : identifier)
    }
    private var content: some View {
        // 5.27.0: same Liquid Glass tile as everywhere else – gradient icon chip, glass surface.
        HStack(spacing: 10) {
            Image(systemName: symbol).font(.system(size: 15, weight: .semibold)).foregroundStyle(.white)
                .frame(width: 30, height: 30).background(tint.gradient, in: RoundedRectangle(cornerRadius: 9, style: .continuous))
            Text(title).font(.subheadline.weight(.medium)).foregroundStyle(.primary).lineLimit(2).minimumScaleFactor(0.85).multilineTextAlignment(.leading)
            Spacer(minLength: 0)
            if badge > 0 { Text(String(badge)).font(.caption2.bold()).padding(.horizontal, 6).padding(.vertical, 2).background(.orange, in: Capsule()).foregroundStyle(.white) }
        }.padding(12).frame(maxWidth: .infinity, minHeight: 54, alignment: .leading)
            .contentShape(shape)
    }
}
