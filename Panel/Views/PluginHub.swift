import SwiftUI

/// Puzzle-piece sheet on the server start page: plugin update status, crossplay, quick links and command shortcuts.
struct PluginHubSheet: View {
    let api: PanelAPI
    let server: Server
    let suite: SuiteAPI?
    let runCommand: (String) -> Void
    let editLayout: () -> Void
    @EnvironmentObject private var workspace: WorkspaceStore
    @Environment(\.dismiss) private var dismiss
    @StateObject private var updates: AddonUpdateModel
    @State private var shortcuts = false
    @State private var checking = false
    @State private var error: String?
    @State private var pluginStatus: JSON = .null
    @State private var paperStatus: JSON = .null
    init(api: PanelAPI, server: Server, suite: SuiteAPI?, runCommand: @escaping (String) -> Void, editLayout: @escaping () -> Void) {
        self.api = api; self.server = server; self.suite = suite; self.runCommand = runCommand; self.editLayout = editLayout
        _updates = StateObject(wrappedValue: AddonUpdateModel(api: api, server: server, kind: .plugin))
    }
    struct Available: Identifiable { let item: AddonInventory; let release: AddonRelease; var id: String { item.filename } }
    @State private var pluginQuery = ""
    var available: [Available] { updates.rows.compactMap { row in updates.cache.statuses[row.filename]?.release.map { Available(item: row, release: $0) } } }
    private func pending(for item: AddonInventory) -> JSON {
        pluginStatus["items"].array.first { $0["filename"].string == item.filename }?["pending"] ?? .null
    }
    private var paperUpdateLabel: String {
        let job = paperStatus["job"]
        if job["running"].bool { return "Update wird vorbereitet" }
        let installed = paperStatus["installed"]
        if job["ok"].bool && (job["version"].string != installed["minecraft"].string || job["build"].int > installed["build"].int) {
            return "Build #\(job["build"].int) vorgemerkt · Neustart ausstehend"
        }
        if let latest = paperStatus["builds"].array.first(where: { $0["newer"].bool }) {
            return "Build #\(latest["id"].int) verfügbar · noch nicht vorgemerkt"
        }
        if paperStatus["upToDate"].bool { return "Aktuell · Build #\(installed["build"].int)" }
        return "Status nicht verfügbar"
    }
    var body: some View {
        NavigationStack {
            List {
                Section {
                    NavigationLink { PluginsView(api: api, server: server) } label: { Label("Plugins & Updates", systemImage: "puzzlepiece.extension.fill") }.accessibilityIdentifier("pluginHubPlugins")
                    NavigationLink { ModsView(api: api, server: server) } label: { Label("Mods & Updates", systemImage: "shippingbox.fill") }
                    NavigationLink { PluginInstallView(api: api, server: server) } label: { Label("Neues Plugin installieren", systemImage: "plus.circle") }
                } header: { Text("Plugins") }
                if let suite, suite.features.contains("server-updater-v1"), suite.can("data.server-updater") {
                    Section("PaperMC") {
                        NavigationLink { SuiteServerUpdaterView(suite: suite) } label: {
                            VStack(alignment: .leading, spacing: 3) {
                                Label("Server-Updater", systemImage: "arrow.down.app")
                                Text(paperUpdateLabel).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                Section {
                    if updates.busy || checking { ProgressView(updates.progress.isEmpty ? "Updates prüfen …" : updates.progress).font(.caption) }
                    if available.isEmpty && !updates.busy { Label(updates.rows.isEmpty ? "Noch nicht geprüft" : "Alle zugeordneten Plugins sind aktuell", systemImage: updates.rows.isEmpty ? "questionmark.circle" : "checkmark.seal.fill").foregroundStyle(updates.rows.isEmpty ? Color.secondary : .green) }
                    if !available.isEmpty && !available.contains(where: { $0.item.matches(pluginQuery) }) { ContentUnavailableView.search(text: pluginQuery) }
                    ForEach(available.filter { $0.item.matches(pluginQuery) }) { entry in
                        let item = entry.item, release = entry.release
                        NavigationLink { PluginsView(api: api, server: server) } label: {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(item.name).font(.subheadline.weight(.semibold))
                                Text(item.version + " → " + release.version + " · " + release.provider.title)
                                    .font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                                let queued = pending(for: item)["version"].string
                                if queued == release.version {
                                    Label("Vorgemerkt · Neustart ausstehend", systemImage: "clock").font(.caption).foregroundStyle(.purple)
                                } else if !queued.isEmpty {
                                    Label("Vorgemerkt: " + queued, systemImage: "clock").font(.caption).foregroundStyle(.purple)
                                } else if pluginStatus != .null {
                                    Label("Verfügbar · noch nicht vorgemerkt", systemImage: "arrow.down.circle").font(.caption).foregroundStyle(.orange)
                                }
                            }
                        }
                    }
                    if pluginStatus != .null {
                        LabeledContent("Auf dem Server vorgemerkt", value: String(pluginStatus["pending"].array.count))
                    }
                    let unmapped = updates.rows.filter { updates.cache.links[$0.filename] == nil }.count
                    if unmapped > 0 { Label("\(unmapped) Plugin(s) ohne Quelle – im Update-Center zuordnen", systemImage: "link.badge.plus").font(.caption).foregroundStyle(.secondary) }
                    Button("Jetzt auf Updates prüfen", systemImage: "arrow.clockwise") { Task { await check(force: true) } }.disabled(updates.busy || checking || api.demo)
                } header: { HStack { Text("Update-Status"); Spacer(); if !available.isEmpty { Text("\(available.count) verfügbar").foregroundStyle(Color.panelAccent) } } }
                if let suite, suite.features.contains("crossplay-v1") {
                    Section("Crossplay") { SuiteCrossplayCard(suite: suite, compact: true).listRowInsets(EdgeInsets()).listRowBackground(Color.clear) }
                }
                Section {
                    ForEach(workspace.shortcuts[workspace.key(api, server)] ?? []) { shortcut in
                        Button { runCommand(shortcut.command); dismiss() } label: { VStack(alignment: .leading, spacing: 2) { Text(shortcut.name); Text(shortcut.command).font(.caption.monospaced()).foregroundStyle(.secondary) } }
                            .swipeActions { Button("Löschen", role: .destructive) { workspace.removeShortcut(shortcut.id, api, server) } }
                    }
                    Button("Shortcuts verwalten", systemImage: "bolt.badge.clock") { shortcuts = true }
                    NavigationLink { FilesView(api: api, server: server, root: "/plugins") } label: { Label("Plugin-Ordner", systemImage: "folder") }
                    NavigationLink { MinecraftPropertiesView(api: api, server: server) } label: { Label("Minecraft-Einstellungen", systemImage: "slider.horizontal.3") }
                    Button("Startseite anpassen", systemImage: "rectangle.3.group") { dismiss(); Task { try? await Task.sleep(for: .milliseconds(450)); editLayout() } }
                } header: { Text("Schnellzugriffe") } footer: { Text("Shortcuts öffnen den Befehl in der Konsole; gesendet wird erst nach deiner Bestätigung. Alles wird pro Server gespeichert.") }
            }.panelScreen().searchable(text: $pluginQuery, prompt: "Verfügbare Updates durchsuchen").navigationTitle("Plugins & Schnellzugriffe").navigationBarTitleDisplayMode(.inline).errorAlert($error)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Fertig") { dismiss() } } }
                .task { await check(force: false) }
                .sheet(isPresented: $shortcuts) { CommandLibrary(api: api, server: server) { command in runCommand(command); dismiss() } }
        }
    }
    func check(force: Bool) async {
        guard !api.demo else { return }
        guard !checking else { return }
        checking = true; defer { checking = false }
        async let serverInfo: Void = loadServerUpdates(force: force)
        do {
            let entries = try await api.list("servers/\(server.id)/files/list", query: ["directory": "/plugins"])
            await updates.scan(api: api, server: server, entries: entries, force: force)
            if let message = updates.error { error = message; updates.error = nil }
        } catch is CancellationError {} catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
        await serverInfo
    }

    private func loadServerUpdates(force: Bool) async {
        guard let suite else { return }
        if suite.features.contains("plugin-versioned-files-v1"), suite.can("data.plugins") {
            pluginStatus = (try? await suite.request("plugin-files/overview", timeout: 12)) ?? .null
        }
        if suite.features.contains("server-updater-v1"), suite.can("data.server-updater") {
            paperStatus = (try? await suite.request("server-updater", query: force ? ["refresh": "true"] : [:], timeout: 35)) ?? .null
        }
    }
}
