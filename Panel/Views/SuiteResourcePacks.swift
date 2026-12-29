import SwiftUI

/// 6.0.0: resource packs for Java and Bedrock with upload, file editing and live delivery.
struct SuiteResourcePacksView: View {
    let suite: SuiteAPI
    @StateObject private var loader: SuiteCenterLoader
    @State private var selected: SuiteReplyItem?
    @State private var delivery = false
    @State private var importing = false
    @State private var replace = ""
    @State private var uploading = false
    init(suite: SuiteAPI) { self.suite = suite; _loader = StateObject(wrappedValue: SuiteCenterLoader(suite, "resource-packs")) }
    private var data: JSON { loader.data }
    var body: some View {
        List {
            if loader.loaded {
                if uploading { Section { HStack { ProgressView(); Text("Paket wird hochgeladen …") } } }
                packs("java", "Java", "Änderungen erscheinen sofort bei allen Java-Spielern.")
                packs("bedrock", "Bedrock", bedrockHint)
                deliverySection
                playerSection
            }
        }
        .suiteCenterPage(loader, "Ressourcenpakete")
        .toolbar { if loader.manage { ToolbarItem(placement: .primaryAction) { Button("Paket hochladen", systemImage: "plus") { replace = ""; importing = true }.disabled(uploading) } } }
        .task { await loader.load() }
        .sheet(isPresented: $importing) { FileImportPicker(retainSelection: true) { result in
            importing = false
            switch result { case .success(let urls): if let url = urls.first { Task { await upload(url) } }; case .failure(let issue): loader.error = issue.localizedDescription }
        }.ignoresSafeArea() }
        .sheet(item: $selected) { item in SuitePackEditor(suite: suite, row: item.value, manage: loader.manage, external: data["delivery"]["external"].bool, send: { await loader.post($0) != nil }, reload: { await loader.load() }) { id in
            Task { try? await Task.sleep(for: .milliseconds(600)); replace = id; importing = true }
        } }
        .sheet(isPresented: $delivery) { SuitePackDeliverySettings(values: data["delivery"]) { await loader.post($0) != nil } }
    }
    private var bedrockHint: String {
        if !data["geyser"].bool { return "Geyser ist nicht installiert." }
        return data["bridge"]["ready"].bool ? "Änderungen gelten beim nächsten Beitritt." : "Ohne Sentinel-Brücke 1.7 gelten Änderungen erst nach einem Neustart."
    }
    private func packs(_ type: String, _ title: String, _ hint: String) -> some View {
        let rows = data["items"].array.filter { $0["type"].string == type }
        return Section {
            ForEach(rows, id: \.["id"].string) { row in Button { selected = SuiteReplyItem(value: row) } label: { SuitePackRow(suite: suite, row: row) }.buttonStyle(.plain) }
            if rows.isEmpty { Text(type == "java" ? "ZIP mit pack.mcmeta hochladen" : "MCPACK oder ZIP mit manifest.json hochladen").foregroundStyle(.secondary) }
        } header: { Text(title) } footer: { Text(hint) }
    }
    private var deliverySection: some View {
        let values = data["delivery"], bridge = data["bridge"]
        return Section("Auslieferung") {
            LabeledContent("Eigener Port", value: values["portStatus"].string)
            LabeledContent("Website", value: values["website"].bool ? "Bereit" : "Aus")
            LabeledContent("Externer Host", value: values["external"].bool ? "Erlaubt" : "Aus")
            LabeledContent("Sentinel-Brücke", value: bridge["ready"].bool ? "Bereit · Geyser " + bridge["geyserVersion"].string : "Nicht aktiv")
            if !bridge["error"].string.isEmpty { Label(bridge["error"].string, systemImage: "exclamationmark.triangle").foregroundStyle(.orange) }
            if !data["geyserPacks"].array.isEmpty { LabeledContent("Weitere im Geyser-Ordner", value: data["geyserPacks"].strings.joined(separator: ", ")) }
            if loader.manage {
                Button("Jetzt an alle senden", systemImage: "paperplane.fill") { Task { await loader.post(["operation": .string("push")]) } }
                Button("Auslieferung einstellen", systemImage: "slider.horizontal.3") { delivery = true }
            }
        }
    }
    @ViewBuilder private var playerSection: some View {
        let players = data["players"].array
        if !players.isEmpty {
            Section("Spieler") {
                ForEach(players, id: \.["name"].string) { row in
                    LabeledContent(row["name"].string, value: playerText(row))
                }
            }
        }
    }
    private func playerText(_ row: JSON) -> String {
        if row["bedrock"].bool { return "Bedrock" }
        let states = row["packs"].object.values.map { SuiteCenterModel.packState($0.string) }
        return states.isEmpty ? "Kein Paket" : states.sorted().joined(separator: ", ")
    }
    private func upload(_ url: URL) async {
        defer { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
        uploading = true; defer { uploading = false }
        do {
            let bytes = try Data(contentsOf: url, options: .mappedIfSafe)
            guard bytes.count <= 250 * 1024 * 1024 else { throw PanelError(message: "Höchstens 250 MB je Paket.") }
            let reply = try await suite.upload("resource-packs/upload", query: ["name": url.lastPathComponent, "replace": replace], data: bytes, contentType: "application/octet-stream", timeout: 900)
            loader.notice = reply["notice"].string; Feedback.success(); await loader.load()
        } catch { if !RequestFailure.isCancellation(error) { loader.error = error.localizedDescription } }
    }
}

struct SuitePackRow: View {
    let suite: SuiteAPI
    let row: JSON
    @State private var icon: UIImage?
    var body: some View {
        HStack(spacing: 12) {
            Group {
                if let icon { Image(uiImage: icon).resizable().interpolation(.none).scaledToFit().frame(width: 44, height: 44).clipShape(RoundedRectangle(cornerRadius: 10)) }
                else { Image(systemName: "photo.stack.fill").foregroundStyle(.white).frame(width: 44, height: 44).background(Color.panelAccent.gradient, in: RoundedRectangle(cornerRadius: 10)) }
            }
            VStack(alignment: .leading, spacing: 4) {
                Text(row["name"].string).font(.headline)
                Text(bytes(row["size"].double) + " · " + SuiteCenterModel.route(row["route"].string)).font(.caption).foregroundStyle(.secondary)
                HStack(spacing: 6) {
                    SuiteChip(text: row["enabled"].bool ? "Aktiv" : "Aus", tint: row["enabled"].bool ? .green : .secondary)
                    if row["required"].bool { SuiteChip(text: "Pflicht", tint: .orange) }
                    if row["loaded"].whole > 0 { SuiteChip(text: "\(row["loaded"].whole) geladen", tint: .green) }
                    if row["failed"].whole > 0 { SuiteChip(text: "\(row["failed"].whole) Fehler", tint: .red) }
                }
            }
            Spacer(minLength: 0); Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
        }.contentShape(Rectangle())
            .task(id: row["sha1"].string) { if let raw = try? await suite.raw("resource-packs/icon", query: ["id": row["id"].string]) { icon = UIImage(data: raw) } }
    }
}

struct SuitePackEditor: View {
    let suite: SuiteAPI
    let row: JSON
    let manage: Bool
    let external: Bool
    let send: ([String: JSON]) async -> Bool
    let reload: () async -> Void
    let replace: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var order = 0
    @State private var enabled = false
    @State private var required = false
    @State private var prompt = ""
    @State private var promptEN = ""
    @State private var address = ""
    @State private var remove = false
    @State private var busy = false
    private var java: Bool { row["type"].string == "java" }
    private var id: JSON { row["id"] }
    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Toggle("Aktiv", isOn: $enabled)
                    TextField("Name", text: $name)
                    Stepper("Reihenfolge: \(order)", value: $order, in: 0...999)
                    if java { Toggle("Pflichtpaket", isOn: $required) }
                } footer: { Text(java ? "Kleinere Zahlen werden zuerst geladen. Wer ein Pflichtpaket ablehnt, wird vom Client getrennt." : "Kleinere Zahlen werden zuerst geladen.") }
                if java {
                    Section("Hinweis an Spieler") { TextField("Deutsch", text: $prompt); TextField("Englisch", text: $promptEN) }
                    Section { TextField("https://…", text: $address).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled() } header: { Text("Eigene Download-Adresse") } footer: { Text("Optional. Muss genau diese Datei ausliefern und wird beim Speichern verglichen.") }
                }
                Section {
                    NavigationLink { SuitePackFilesView(suite: suite, pack: row, manage: manage, saved: reload) } label: { Label("Dateien ansehen & bearbeiten", systemImage: "folder.fill") }
                    if manage {
                        Button("Paket ersetzen", systemImage: "arrow.triangle.2.circlepath") { dismiss(); replace(id.string) }
                        if java && external { Button("Extern bereitstellen", systemImage: "icloud.and.arrow.up") { Task { if await send(["operation": .string("external"), "id": id]) { dismiss() } } } }
                    }
                }
                Section { LabeledContent("Format", value: row["version"].string); Text("SHA-1 " + row["sha1"].string).font(.caption.monospaced()).foregroundStyle(.secondary).textSelection(.enabled) }
                if manage { Section { Button("Paket löschen", systemImage: "trash", role: .destructive) { remove = true } } }
            }.panelScreen().navigationTitle(row["name"].string).navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Schließen") { dismiss() } }
                    if manage { ToolbarItem(placement: .confirmationAction) { Button("Speichern") { Task { await save() } }.disabled(busy || name.isEmpty) } }
                }
                .onAppear(perform: fill)
                .confirmationDialog("Paket löschen?", isPresented: $remove, titleVisibility: .visible) { Button("Löschen", role: .destructive) { Task { if await send(["operation": .string("delete"), "id": id]) { dismiss() } } } } message: { Text("Es wird entfernt und nicht mehr verteilt.") }
        }
    }
    @State private var filled = false
    private func fill() {
        guard !filled else { return }; filled = true
        name = row["name"].string; order = row["order"].whole; enabled = row["enabled"].bool; required = row["required"].bool
        prompt = row["prompt"].string; promptEN = row["promptEN"].string; address = row["manualUrl"].string
    }
    private func save() async {
        busy = true; defer { busy = false }
        var body: [String: JSON] = ["operation": .string("update"), "id": id, "name": .string(name), "order": .number(Double(order)), "enabled": .bool(enabled)]
        if java { body["required"] = .bool(required); body["prompt"] = .string(prompt); body["promptEN"] = .string(promptEN); body["manualUrl"] = .string(address) }
        if await send(body) { dismiss() }
    }
}

struct SuitePackFilesView: View {
    let suite: SuiteAPI
    let pack: JSON
    let manage: Bool
    let saved: () async -> Void
    @State private var rows: [JSON] = []
    @State private var query = ""
    @State private var error: String?
    var body: some View {
        List {
            ForEach(rows, id: \.["name"].string) { row in
                if row["editable"].bool { NavigationLink { SuitePackTextEditor(suite: suite, pack: pack, name: row["name"].string, manage: manage, saved: saved) } label: { label(row) } }
                else { label(row) }
            }
        }.panelScreen().navigationTitle("Dateien").navigationBarTitleDisplayMode(.inline).searchable(text: $query, prompt: "Datei suchen").errorAlert($error)
            .task(id: query) {
                do {
                    try await Task.sleep(for: .milliseconds(250))
                    rows = try await suite.request("resource-packs/entries", query: ["id": pack["id"].string, "q": query])["items"].array
                } catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
            }
    }
    private func label(_ row: JSON) -> some View {
        VStack(alignment: .leading, spacing: 2) { Text(row["name"].string).font(.subheadline); Text(bytes(row["size"].double)).font(.caption).foregroundStyle(.secondary) }
    }
}

struct SuitePackTextEditor: View {
    let suite: SuiteAPI
    let pack: JSON
    let name: String
    let manage: Bool
    let saved: () async -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var text = ""
    @State private var hash = ""
    @State private var original = ""
    @State private var busy = false
    @State private var error: String?
    var body: some View {
        TextEditor(text: $text).font(.callout.monospaced()).autocorrectionDisabled().textInputAutocapitalization(.never).scrollContentBackground(.hidden).padding(8)
            .disabled(!manage || hash.isEmpty).panelScreen()
            .navigationTitle(name.split(separator: "/").last.map(String.init) ?? name).navigationBarTitleDisplayMode(.inline).errorAlert($error)
            .toolbar { if manage { ToolbarItem(placement: .confirmationAction) { Button("Verteilen") { Task { await save() } }.disabled(busy || text == original || hash.isEmpty) } } }
            .task { if hash.isEmpty { await open() } }
    }
    private func open() async {
        do { let reply = try await suite.request("resource-packs/entry", query: ["id": pack["id"].string, "name": name]); text = reply["text"].string; original = text; hash = reply["sha1"].string }
        catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }
    private func save() async {
        busy = true; defer { busy = false }
        do {
            _ = try await suite.request("resource-packs/entry", method: "POST", body: .object(["id": pack["id"], "name": .string(name), "text": .string(text), "sha1": .string(hash)]), timeout: 60)
            Feedback.success(); await saved(); dismiss()
        } catch { self.error = error.localizedDescription }
    }
}

struct SuitePackDeliverySettings: View {
    let values: JSON
    let send: ([String: JSON]) async -> Bool
    @Environment(\.dismiss) private var dismiss
    @State private var route = "auto"
    @State private var port = ""
    @State private var host = ""
    @State private var external = false
    var body: some View {
        NavigationStack {
            Form {
                Section { Picker("Weg für Java-Spieler", selection: $route) {
                    Text("Automatisch").tag("auto"); Text("Website").tag("website"); Text("Eigener Port").tag("port"); Text("Externer Host").tag("external"); Text("Eigene Adresse").tag("manual")
                } } footer: { Text("Automatisch nimmt den Weg, der bei Spielern funktioniert, und wechselt bei Fehlern.") }
                Section { TextField("Port, 0 = aus", text: $port).keyboardType(.numberPad); TextField("Domain oder IP", text: $host).textInputAutocapitalization(.never).autocorrectionDisabled() } header: { Text("Eigener Port") } footer: { Text("Den Port beim Hoster als zusätzliche Allocation freigeben.") }
                Section { Toggle("Externe Hosts erlauben", isOn: $external) } footer: { Text("Lädt Pakete auf Knopfdruck öffentlich zu catbox.moe, ersatzweise 0x0.st.") }
            }.panelScreen().navigationTitle("Auslieferung").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Abbrechen") { dismiss() } }
                    ToolbarItem(placement: .confirmationAction) { Button("Speichern") { Task {
                        let body: [String: JSON] = ["operation": .string("settings"), "route": .string(route), "port": .number(Double(Int(port) ?? 0)), "publicHost": .string(host), "external": .bool(external)]
                        if await send(body) { dismiss() }
                    } } }
                }
                .onAppear { route = values["route"].string.isEmpty ? "auto" : values["route"].string; port = String(values["port"].whole); host = values["publicHost"].string; external = values["external"].bool }
        }
    }
}
