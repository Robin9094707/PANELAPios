import SwiftUI

/// 6.0.0: all plugins, libraries and the Simplex files with their newest versions from every known site.
struct SuiteUpdateCenterView: View {
    let suite: SuiteAPI
    @StateObject private var loader: SuiteCenterLoader
    @State private var filter = SuiteCenterModel.UpdateFilter.open
    @State private var query = ""
    @State private var selected: SuiteReplyItem?
    @State private var settings = false
    @State private var restart = false
    @State private var polling = false
    init(suite: SuiteAPI) { self.suite = suite; _loader = StateObject(wrappedValue: SuiteCenterLoader(suite, "plugin-updates")) }
    private var data: JSON { loader.data }
    private var job: JSON { data["job"] }
    private var rows: [JSON] { SuiteCenterModel.updates(data, filter: filter, query: query) }

    var body: some View {
        List {
            if loader.loaded {
                jobSection
                if SuiteCenterModel.hasStaged(data) { stagedSection }
                simplexSection
                pluginSection
                librarySection
                errorSection
            }
        }
        .suiteCenterPage(loader, "Update-Zentrale")
        .searchable(text: $query, prompt: "Plugin suchen")
        .toolbar {
            ToolbarItem(placement: .primaryAction) { Button("Jetzt prüfen", systemImage: "arrow.clockwise") { Task { await run(["operation": .string("check")]) } }.disabled(job["running"].bool || loader.busy) }
            if loader.manage { ToolbarItem(placement: .topBarTrailing) { Button("Einstellungen", systemImage: "slider.horizontal.3") { settings = true } } }
        }
        .task { await loader.load(); if job["running"].bool { await poll() } }
        .sheet(item: $selected) { item in SuiteUpdateDetail(row: item.value, minecraft: data["minecraft"].string, manage: loader.manage) { body in Task { await run(body) } } }
        .sheet(isPresented: $settings) { SuiteUpdateSettings(values: data["settings"]) { body in Task { await loader.post(body) } } }
        .confirmationDialog("Server neu starten?", isPresented: $restart, titleVisibility: .visible) {
            ForEach([(60, "In 1 Minute"), (300, "In 5 Minuten"), (600, "In 10 Minuten"), (1800, "In 30 Minuten")], id: \.0) { choice in
                Button(choice.1) { Task { await loader.post(["operation": .string("restart"), "seconds": .number(Double(choice.0))], reload: false) } }
            }
        } message: { Text("Spieler sehen einen Countdown als Bossleiste. Beim Start werden die vorgemerkten Dateien eingesetzt.") }
    }

    @ViewBuilder private var jobSection: some View {
        if job["running"].bool {
            Section {
                VStack(alignment: .leading, spacing: 8) {
                    HStack { ProgressView(); Text(job["message"].string).font(.subheadline) }
                    if job["total"].whole > 0 { ProgressView(value: Double(min(job["done"].whole, job["total"].whole)), total: Double(job["total"].whole)) }
                }
            }
        } else if !["", "idle"].contains(job["phase"].string) {
            Section {
                Label(job["message"].string, systemImage: job["phase"].string == "failed" ? "xmark.octagon.fill" : "checkmark.circle.fill").foregroundStyle(job["phase"].string == "failed" ? .red : .green)
                ForEach(job["errors"].strings, id: \.self) { Text($0).font(.caption).foregroundStyle(.orange) }
            }
        }
    }
    private var stagedSection: some View {
        Section {
            Label { VStack(alignment: .leading) { Text("Updates liegen bereit").font(.headline); Text("Aktiv nach dem nächsten Neustart").font(.caption).foregroundStyle(.secondary) } } icon: { Image(systemName: "checkmark.seal.fill").foregroundStyle(.green) }
            if loader.manage { Button("Neustart planen", systemImage: "arrow.clockwise.circle.fill") { restart = true } }
        }
    }
    @ViewBuilder private var simplexSection: some View {
        let own = data["self"], items = own["items"].array
        if !items.isEmpty {
            Section {
                ForEach(items, id: \.["id"].string) { row in
                    HStack(spacing: 12) {
                        SuiteRowIcon(symbol: "shippingbox.fill")
                        VStack(alignment: .leading, spacing: 2) { Text(row["name"].string); Text(row["installed"].string + (row["newer"].bool ? " → " + row["latest"].string : "")).font(.caption).foregroundStyle(.secondary) }
                        Spacer()
                        SuiteChip(text: row["staged"].bool ? "Bereit" : row["newer"].bool ? "Neu" : "Aktuell", tint: row["staged"].bool ? .green : row["newer"].bool ? .blue : .secondary)
                    }
                }
                if own["available"].bool && loader.manage { Button("Simplex-Dateien vormerken", systemImage: "square.and.arrow.down") { Task { await run(["operation": .string("self"), "components": .array([])]) } }.disabled(job["running"].bool) }
            } header: { Text("Simplex") }
        }
    }
    private var pluginSection: some View {
        Section {
            Picker("Anzeigen", selection: $filter) { ForEach(SuiteCenterModel.UpdateFilter.allCases) { Text($0.title).tag($0) } }.pickerStyle(.segmented)
            if data["safe"].whole > 0 && loader.manage { Button("\(data["safe"].whole) sichere Updates vormerken", systemImage: "checkmark.shield.fill") { Task { await run(["operation": .string("stage-safe")]) } }.disabled(job["running"].bool) }
            ForEach(rows, id: \.["name"].string) { row in
                Button { selected = SuiteReplyItem(value: row) } label: { SuiteUpdateRow(row: row) }.buttonStyle(.plain)
            }
            if rows.isEmpty { Text(filter == .open ? "Keine offenen Updates" : "Keine Treffer").foregroundStyle(.secondary) }
        } header: { Text("Plugins") } footer: {
            if data["checkedAt"].double > 0 { Text((data["summary"].string.isEmpty ? "" : data["summary"].string + " · ") + "Geprüft " + SuiteBanText.date(data["checkedAt"].double)) }
        }
    }
    @ViewBuilder private var librarySection: some View {
        let libraries = data["libraries"].array
        if !libraries.isEmpty {
            let old = libraries.filter { $0["outdated"].bool }.count
            Section {
                DisclosureGroup("Bibliotheken · " + (old > 0 ? "\(old) veraltet" : "alle aktuell")) {
                    ForEach(Array(libraries.enumerated()), id: \.offset) { _, row in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(row["id"].string).font(.subheadline)
                            Text(row["version"].string + (row["outdated"].bool ? " → " + row["latest"].string : "")).font(.caption).foregroundStyle(row["outdated"].bool ? .orange : .secondary)
                            Text(row["plugins"].strings.joined(separator: ", ")).font(.caption2).foregroundStyle(.secondary)
                        }
                    }
                }
            } footer: { Text("Bibliotheken stecken in den Plugins und kommen mit deren Update.") }
        }
    }
    @ViewBuilder private var errorSection: some View {
        let errors = data["sourceErrors"].object
        if !errors.isEmpty {
            Section("Nicht erreichbar") { ForEach(errors.keys.sorted(), id: \.self) { key in LabeledContent(SuiteCenterModel.site(key), value: errors[key]?.string ?? "") } }
        }
    }
    private func run(_ body: [String: JSON]) async {
        guard await loader.post(body) != nil else { return }
        await poll()
    }
    private func poll() async {
        guard !polling else { return }
        polling = true; defer { polling = false }
        while !Task.isCancelled {
            guard let reply = try? await suite.request("plugin-updates", query: ["job": "true"]) else { return }
            var copy = loader.data.object; copy["job"] = reply["job"]; loader.data = .object(copy)
            guard reply["job"]["running"].bool else { await loader.load(); return }
            do { try await Task.sleep(for: .milliseconds(1200)) } catch { return }
        }
    }
}

struct SuiteUpdateRow: View {
    let row: JSON
    private var tint: Color {
        switch row["status"].string {
        case "staged": return .green
        case "incompatible": return .orange
        case "update": return ["critical": Color.red, "important": Color.orange, "major": Color.purple][row["importance"].string] ?? .blue
        default: return .secondary
        }
    }
    var body: some View {
        HStack(spacing: 12) {
            SuiteRowIcon(symbol: "puzzlepiece.extension.fill", tint: tint == .secondary ? .gray : tint)
            VStack(alignment: .leading, spacing: 3) {
                Text(row["name"].string).font(.subheadline.weight(.semibold))
                Text(SuiteCenterModel.versionLine(row)).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                HStack(spacing: 6) {
                    SuiteChip(text: SuiteCenterModel.importance(row), tint: tint)
                    if !row["source"].string.isEmpty { SuiteChip(text: SuiteCenterModel.site(row["source"].string)) }
                    if !row["error"].string.isEmpty { SuiteChip(text: "Fehler", tint: .red) }
                }
            }
            Spacer(minLength: 0); Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
        }.contentShape(Rectangle())
    }
}

struct SuiteUpdateDetail: View {
    let row: JSON
    let minecraft: String
    let manage: Bool
    let send: ([String: JSON]) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var link = ""
    @State private var confirm = false
    private var status: String { row["status"].string }
    private var name: JSON { row["name"] }
    var body: some View {
        NavigationStack {
            Form {
                Section {
                    LabeledContent("Installiert", value: row["version"].string)
                    if !row["latest"].string.isEmpty { LabeledContent("Verfügbar", value: row["latest"].string) }
                    if !row["staged"].string.isEmpty { LabeledContent("Vorgemerkt", value: row["staged"].string) }
                    LabeledContent("Datei", value: row["filename"].string)
                    if !row["authors"].array.isEmpty { LabeledContent("Autoren", value: row["authors"].strings.joined(separator: ", ")) }
                    if !row["error"].string.isEmpty { Label(row["error"].string, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.red) }
                    if !row["hint"].string.isEmpty { Label(row["hint"].string, systemImage: "info.circle").font(.callout) }
                    if row["fits"].string == "no" { Label("Der Anbieter nennt Minecraft \(minecraft) noch nicht als unterstützt.", systemImage: "exclamationmark.triangle").foregroundStyle(.orange) }
                    if row["fits"].string == "unknown" && status == "update" { Label("Der Anbieter nennt keine unterstützten Minecraft-Versionen.", systemImage: "questionmark.circle").foregroundStyle(.orange) }
                }
                if manage { actions }
                sites
                if !row["changelog"].string.isEmpty { Section("Änderungen") { Text(row["changelog"].string).font(.callout).textSelection(.enabled) } }
                if manage {
                    Section {
                        TextField("https://modrinth.com/plugin/…", text: $link).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                        Button("Quelle speichern", systemImage: "link") { finish(["operation": .string("link"), "plugin": name, "link": .string(link)]) }
                    } header: { Text("Feste Quelle") } footer: { Text("Leer lassen, um automatisch zu suchen. Möglich: Modrinth, Hangar, SpigotMC und GitHub.") }
                }
            }.panelScreen().navigationTitle(row["name"].string).navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Fertig") { dismiss() } } }
                .onAppear { link = row["link"].string }
                .confirmationDialog("Trotzdem vormerken?", isPresented: $confirm, titleVisibility: .visible) { Button("Vormerken", role: .destructive) { stage() } } message: { Text("Großer Versionssprung, nicht für deine Minecraft-Version angegeben oder nur am Namen erkannt. Vorher Änderungen lesen und ein Backup anlegen.") }
        }
    }
    @ViewBuilder private var actions: some View {
        Section {
            if status == "staged" { Button("Vormerkung entfernen", systemImage: "xmark.circle", role: .destructive) { finish(["operation": .string("unstage"), "plugin": name]) } }
            else if (status == "update" || status == "incompatible") && !row["manual"].bool {
                Button("Für Neustart vormerken", systemImage: "square.and.arrow.down.fill") { if SuiteCenterModel.risky(row) { confirm = true } else { stage() } }
            }
            Button(row["ignored"].bool ? "Wieder prüfen" : "Updates ignorieren", systemImage: row["ignored"].bool ? "bell" : "bell.slash") { finish(["operation": .string("ignore"), "plugin": name, "enabled": .bool(!row["ignored"].bool)]) }
        }
    }
    @ViewBuilder private var sites: some View {
        Section("Gefunden auf") {
            if row["sites"].array.isEmpty { Text("Auf keiner unterstützten Seite gefunden.").foregroundStyle(.secondary) }
            ForEach(Array(row["sites"].array.enumerated()), id: \.offset) { _, site in
                VStack(alignment: .leading, spacing: 4) {
                    HStack { Text(SuiteCenterModel.site(site["source"].string)).font(.subheadline.weight(.semibold)); Spacer(); Text(site["version"].string).font(.caption).foregroundStyle(.secondary) }
                    Text(trust(site["trust"].string)).font(.caption).foregroundStyle(site["trust"].string == "NAME" ? .orange : .secondary)
                    if let url = URL(string: site["page"].string), url.scheme == "https" { Link("Seite öffnen", destination: url).font(.caption) }
                }
            }
        }
    }
    private func trust(_ value: String) -> String {
        switch value { case "HASH": return "Datei eindeutig erkannt"; case "FIXED", "LINK": return "Feste Quelle"; default: return "Nur am Namen erkannt, bitte prüfen" }
    }
    private func stage() { finish(["operation": .string("stage"), "plugins": .array([name])]) }
    private func finish(_ body: [String: JSON]) { dismiss(); send(body) }
}

struct SuiteUpdateSettings: View {
    let values: JSON
    let save: ([String: JSON]) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var enabled = true
    @State private var stage = false
    @State private var own = false
    @State private var prerelease = false
    @State private var notify = true
    var body: some View {
        NavigationStack {
            Form {
                Section { Toggle("Täglich prüfen", isOn: $enabled); Toggle("Admins im Spiel informieren", isOn: $notify) }
                Section { Toggle("Sichere Updates vormerken", isOn: $stage) } footer: { Text("Nur mit Prüfsumme, passender Minecraft-Version und ohne großen Versionssprung.") }
                Section { Toggle("Simplex-Dateien vormerken", isOn: $own) } footer: { Text("Suite, SimplexStart und Geyser-Brücken aus dem eigenen GitHub-Release.") }
                Section { Toggle("Vorabversionen einbeziehen", isOn: $prerelease) }
            }.panelScreen().navigationTitle("Updates einstellen").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Abbrechen") { dismiss() } }
                    ToolbarItem(placement: .confirmationAction) { Button("Speichern") {
                        save(["operation": .string("settings"), "enabled": .bool(enabled), "mode": .string(stage ? "stage" : "notify"), "selfAutomatic": .bool(own), "includePrerelease": .bool(prerelease), "notifyIngame": .bool(notify)]); dismiss()
                    } }
                }
                .onAppear { enabled = values["enabled"].bool; stage = values["mode"].string == "stage"; own = values["selfAutomatic"].bool; prerelease = values["includePrerelease"].bool; notify = values["notifyIngame"].bool }
        }
    }
}
