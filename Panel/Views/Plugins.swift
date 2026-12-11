import SwiftUI
import UniformTypeIdentifiers

struct PluginsView: View {
    let api: PanelAPI
    let server: Server
    @StateObject private var updates: AddonUpdateModel
    init(api: PanelAPI, server: Server) { self.api = api; self.server = server; _updates = StateObject(wrappedValue: AddonUpdateModel(api: api, server: server, kind: .plugin)) }
    @State private var entries: [JSON] = []
    @State private var pending: [JSON] = []
    @State private var updateDirectory = "/plugins/update"
    @State private var detail: PluginDetailSelection?
    @State private var refreshID = UUID()
    @State private var error: String?
    @State private var operation: Operation?
    @State private var upload: PluginUploadTarget?
    @State private var candidate: PluginUpdateCandidate?
    @State private var stagedLocal: URL?
    @State private var busy = false
    @State private var message: String?
    @State private var pluginProgress: Double?
    var prefix: String { "servers/\(server.id)/files" }
    @State private var pluginQuery = ""
    var visibleJars: [JSON] {
        let term = pluginQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !term.isEmpty else { return jars }
        let names = Set(updates.rows.filter { $0.matches(term) }.map(\.filename))
        return jars.filter { names.contains($0["name"].string) || $0["name"].string.localizedStandardContains(term) }
    }
    var jars: [JSON] { entries.filter { $0["is_file"].bool && ($0["name"].string.hasSuffix(".jar") || $0["name"].string.hasSuffix(".jar.disabled")) }.sorted { $0["name"].string.localizedStandardCompare($1["name"].string) == .orderedAscending } }
    var body: some View {
        List {
            Section {
                NavigationLink { PluginInstallView(api:api,server:server) } label: { Label("Neues Plugin hochladen",systemImage:"plus.circle") }
                Label("Paper-Plugins", systemImage: "puzzlepiece.extension.fill").font(.title2.bold()).foregroundStyle(Color.panelAccent)
                Text("Neue Versionen als JAR im Paper-Updateordner vormerken. Paper übernimmt sie beim nächsten Neustart. Wähle zuerst das installierte Plugin. Die App vergleicht Namen, Einstiegsklasse und Version der beiden JARs. Laufzeitkompatibilität und Abhängigkeiten musst du zusätzlich prüfen.").font(.footnote).foregroundStyle(.secondary)
                Text("Wähle unten beim gewünschten Plugin „Update-Datei hochladen“.").font(.footnote).foregroundStyle(.secondary)
                if busy { ProgressView("JAR prüfen / Update vormerken …") }
                if let message { Label(message, systemImage: "checkmark.circle").font(.footnote).foregroundStyle(Color.panelAccent) }
                NavigationLink {
                    AddonUpdateCenter(api: api, server: server, model: updates, importFile: { filename, url in inspect(url, filename: filename) }, stageVerified: { filename, url in
                        // Same identity checks as the manual dialog: name and main class must match the installed JAR.
                        let value = try await makeCandidate(url, filename: filename)
                        defer { try? FileManager.default.removeItem(at: value.file.deletingLastPathComponent()) }
                        try await commit(value)
                    })
                } label: {
                    Label(updates.cache.statuses.values.contains(where: { $0.release != nil }) ? "Updates verfügbar · Update-Center öffnen" : "Update-Center · Modrinth, Hangar, Spigot, GeyserMC & CurseForge", systemImage: "arrow.triangle.2.circlepath")
                }
                if updates.busy { ProgressView(updates.progress).font(.caption) }
                NavigationLink { SuitePluginOverviewView(panel: api, server: server) } label: { Label("Server-Übersicht · geladene Versionen & Updates", systemImage: "list.bullet.rectangle.portrait.fill") }
                NavigationLink("Plugin-Dateien & Konfigurationen") { FilesView(api: api, server: server, root: "/plugins") }
                NavigationLink("Vorgemerkte Updates") { FilesView(api: api, server: server, root: updateDirectory) }
                Link("Paper-Anleitung für Plugin-Updates", destination: URL(string: "https://docs.papermc.io/paper/updating/#step-2-update-plugins")!)
            } footer: { Text("Der Updatepfad wird aus bukkit.yml gelesen. Standard: /plugins/update. Updates erhalten die Versionsnummer im Dateinamen – Paper übernimmt ihn beim nächsten Start. Neue Plugins lassen sich auch bei laufendem Server hinzufügen.") }
            Section {
                if visibleJars.isEmpty && !pluginQuery.isEmpty { ContentUnavailableView.search(text: pluginQuery) }
                ForEach(visibleJars, id: \.["name"].string) { entry in
                    let name = entry["name"].string
                    if let status = updates.cache.statuses[name], status.release != nil { Label(status.text, systemImage: "arrow.down.circle.fill").font(.caption).foregroundStyle(Color.panelAccent) }
                    PluginListRow(api: api, server: server, entry: entry, pending: pending, updateDirectory: updateDirectory, refreshID: refreshID, busy: busy || upload != nil || candidate != nil, details: {
                        detail = PluginDetailSelection(entry: entry)
                    }, update: { upload = PluginUploadTarget(filename: name) }, toggle: { rename(name) }, remove: {
                        operation = Operation(title: "Plugin löschen", detail: "\(name) wird endgültig gelöscht. Stoppe den Server zuerst. Der Konfigurationsordner bleibt erhalten.", path: prefix + "/delete", fixed: ["root": .string("/plugins"), "files": .array([.string(name)])], destructive: true, submit: "JAR löschen")
                    }, catalog: api.plugins)
                }
            } header: { Text("JAR-Dateien · \(visibleJars.count) / \(jars.count)") } footer: { Text("Versionen werden aus den Server-JARs gelesen, nicht aus Dateinamen geraten. Sichtbare JARs bis 8 MiB werden automatisch gelesen; größere erst beim Öffnen der Details. Bereits geladene Plugins können bis zum Neustart eine andere Version verwenden.") }
        }.panelScreen().searchable(text: $pluginQuery, prompt: "Plugin, Version oder JAR").navigationTitle("Plugins").navigationBarTitleDisplayMode(.inline).task { await load(); await updates.scan(api: api, server: server, entries: entries) }.refreshable { api.plugins.clear(server: server.id); await load(); refreshID = UUID() }.errorAlert($error)
            .sheet(item: $detail) { PluginDetailsView(api: api, server: server, entry: $0.entry, catalog: api.plugins) }
            .sheet(item: $operation) { OperationSheet(api: api, operation: $0) { await load() } }
            .sheet(item: $candidate, onDismiss: { if let url = stagedLocal { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }; stagedLocal = nil }) { value in
                ActionForm(title: "Plugin-Update prüfen", detail: "\(value.installed.name)\nInstalliert: \(value.installed.version)\nNeue Datei: \(value.next.version)\nUpdate-Dateiname: \(value.updateFilename)\nAPI-Version: \(value.next.apiVersion)\n\n\(value.report)\n\nDie Prüfung bestätigt keine vollständige Minecraft-/Java-Kompatibilität. Das Update wird erst beim nächsten Serverstart angewendet.", fields: [Field(key: "ack", label: "Passende Serverversion und Abhängigkeiten geprüft", value: "false", kind: .toggle)], submit: "Update vormerken") { values in
                    guard values["ack"]?.bool == true else { throw PanelError(message: "Bitte die Kompatibilitätsprüfung bestätigen.") }
                    try await commit(value)
                }
            }
            .sheet(item: $upload, onDismiss: { Task { await load(); refreshID = UUID() } }) { target in
                PluginUploadFlow(api: api, server: server, filename: target.filename, stage: { value in
                    try await commit(value)
                }, pinnedProgress: pluginProgress)
            }
    }
    func load() async {
        do {
            entries = try await api.list(prefix + "/list", query: ["directory": "/plugins"])
            if let config = try? await api.fileText(server: server.id, path: "/bukkit.yml"), let directory = try? PluginUpdatePlan.directory(config) { updateDirectory = directory }
            pending = (try? await api.list(prefix + "/list", query: ["directory": updateDirectory]))?.filter { $0["is_file"].bool && $0["name"].string.hasSuffix(".jar") } ?? []
            for entry in pending where entry["size"].double <= 8 * 1024 * 1024 {
                await api.plugins.load(api: api, server: server.id, directory: updateDirectory, entry: entry)
            }
        } catch is CancellationError {} catch { self.error = error.localizedDescription }
    }
    func rename(_ name: String) {
        let target = name.hasSuffix(".disabled") ? String(name.dropLast(".disabled".count)) : name + ".disabled"
        operation = Operation(title: name.hasSuffix(".disabled") ? "Plugin aktivieren" : "Plugin deaktivieren", detail: "Stoppe den Server zuerst. Die Änderung wirkt beim nächsten Start. Konfigurationen werden nicht gelöscht.", path: prefix + "/rename", method: "PUT", fixed: ["root": .string("/plugins"), "files": .array([.object(["from": .string(name), "to": .string(target)])])], destructive: true)
    }
    func inspect(_ url: URL, filename: String?) {
        guard url.pathExtension.lowercased() == "jar", let filename else { error = "Zuerst das installierte Plugin und dann eine JAR auswählen."; return }
        busy = true; message = nil
        Task { defer { busy = false; let folder = url.deletingLastPathComponent(); if folder.lastPathComponent.hasPrefix("addon-") || folder.lastPathComponent.hasPrefix("market-") || folder.lastPathComponent.hasPrefix("import-") { try? FileManager.default.removeItem(at: folder) } }; do {
            guard !api.demo else { throw PanelError(message: "Updates sind im Demomodus deaktiviert.") }
            let result = try await makeCandidate(url, filename: filename)
            candidate = result; stagedLocal = result.file
        } catch { self.error = error.localizedDescription } }
    }
    func makeCandidate(_ url: URL, filename: String) async throws -> PluginUpdateCandidate {
            guard !api.demo else { throw PanelError(message: "Updates sind im Demomodus deaktiviert.") }
            let access = url.startAccessingSecurityScopedResource(); defer { if access { url.stopAccessingSecurityScopedResource() } }
            let suite = await SuiteAPI.forPluginUpdates(api, server.id)
            let (old, oldHash) = try await PluginUpdateFiles(api: api, server: server.id).installed(filename, suite: suite)
            return try await Task.detached(priority: .userInitiated) {
                let resource = try url.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey])
                guard resource.isRegularFile == true else { throw PanelError(message: "Bitte eine einzelne JAR-Datei auswählen, keinen Ordner.") }
                let size = resource.fileSize ?? 0
                guard size <= 128 * 1024 * 1024 else { throw PanelError(message: "JAR größer als 128 MiB.") }
                let nextData = try Data(contentsOf: url)
                let next = try PluginArchive.descriptor(nextData)
                let report = try old.validateUpdate(next)
                let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
                try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                let local = folder.appendingPathComponent(next.versionedFilename); try nextData.write(to: local)
                return PluginUpdateCandidate(filename: filename, file: local, installed: old, next: next, originalHash: oldHash, report: report)
            }.value
    }
    func commit(_ value: PluginUpdateCandidate) async throws {
        guard !busy else { throw PanelError(message: "Ein Plugin-Update läuft bereits.") }
        busy = true; pluginProgress = nil
        defer { busy = false; pluginProgress = nil }
        let directory: String
        let filename: String
        if let suite = await SuiteAPI.forPluginUpdates(api, server.id) {
            let context = "Plugin-Update · " + server.name + " · " + value.filename
            let result = try await suite.stagePlugin(value, context: context) { sent, total in
                guard total > 0 else { return }
                Task { @MainActor in if busy { pluginProgress = Double(sent) / Double(total) } }
            }
            directory = result["updateDirectory"].string
            filename = result["filename"].string
        } else {
            directory = try await PluginUpdateInstaller.stage(value, files: PluginUpdateFiles(api: api, server: server.id))
            filename = value.updateFilename
        }
        updateDirectory = directory
        await load()
        if let entry = pending.first(where: { $0["name"].string == filename }) {
            api.plugins.rememberVerifiedUpload(value.next, server: server.id, directory: directory, entry: entry)
        }
        message = "\(filename) geprüft vorgemerkt in \(directory). Paper übernimmt das Update beim nächsten Start."
        Feedback.success()
    }
}


