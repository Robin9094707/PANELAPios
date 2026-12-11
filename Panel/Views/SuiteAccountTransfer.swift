import SwiftUI

struct SuiteAccountTransferView: View {
    let suite: SuiteAPI
    @State private var capabilities: JSON = .null
    @State private var old: JSON = .null
    @State private var current: JSON = .null
    @State private var choice: Side?
    @State private var options = SuiteHomeTransferModel.Selection()
    @State private var chosenHomes: Set<String> = []
    @State private var preview: JSON = .null
    @State private var result: JSON = .null
    @State private var confirmation = ""
    @State private var expires = Date.distantPast
    @State private var busy = false
    @State private var error: String?

    private enum Side: String, Identifiable {
        case old, current
        var id: String { rawValue }
        var title: String { self == .old ? "Alter Account" : "Neuer Account" }
    }

    private let integrations = [
        ("points", "Simplex Points"),
        ("luckPerms", "LuckPerms-Gruppen und Rechte"),
        ("homes", "Home-Dateien tauschen (Essentials)"),
        ("multiverse", "Multiverse-Inventories")
    ]

    var body: some View {
        Form {
            if result != .null {
                outcome
            } else if preview != .null {
                review
            } else if capabilities == .null {
                if busy { ProgressView("Transfer wird geladen …") }
                else { Button("Erneut laden") { Task { await load() } } }
            } else {
                selection
            }
        }
        .panelScreen()
        .navigationTitle("Account-Transfer")
        .task { await load() }
        .errorAlert($error)
        .sheet(item: $choice) { side in
            NavigationStack {
                TransferPlayerPicker(suite: suite, title: side.title) { player in
                    if side == .old { old = player } else { current = player }
                    choice = nil
                }
            }
        }
    }

    private var selection: some View {
        Group {
            Section {
                accountButton(.old, player: old)
                accountButton(.current, player: current)
            } header: { Text("Welche Accounts?") } footer: {
                Text("Für den Spielstand-Tausch müssen beide Accounts ausgeloggt sein. Nur Homes geht auch online.")
            }
            Section {
                Toggle("Spielstand tauschen", isOn: $options.playerData)
                if options.playerData {
                    ForEach(integrations, id: \.0) { item in
                        if capabilities[item.0].bool {
                            Toggle(item.1, isOn: integrationBinding(item.0))
                        }
                    }
                    if capabilities["multiverseDetected"].bool && !capabilities["multiverse"].bool {
                        Label("Multiverse läuft separat. Sein Profil kann beim nächsten Login die Paper-Ausrüstung wieder überschreiben.", systemImage: "exclamationmark.triangle")
                    }
                }
            } header: { Text("Spielerdaten") } footer: {
                Text("Inventar, Endertruhe, Fortschritte und Statistiken beider Accounts werden vertauscht.")
            }
            homesOptions
            Section {
                Button("Vorschau berechnen", systemImage: "arrow.right.arrow.left") {
                    options.names = []
                    Task { await prepare() }
                }.disabled(!canPrepare)
                if !options.valid { Text("Wähle Spielerdaten, Homes oder beides.").font(.caption).foregroundStyle(.orange) }
                if busy { ProgressView() }
            }
        }
    }

    private var canPrepare: Bool {
        if busy || old == .null || current == .null { return false }
        if old["id"] == current["id"] { return false }
        return capabilities["ready"].bool && options.valid
    }

    private func integrationBinding(_ key: String) -> Binding<Bool> {
        Binding(get: { options.integrations[key] == true }, set: { options.integrations[key] = $0 })
    }

    @ViewBuilder private var homesOptions: some View {
        if capabilities["simplexHomes"].bool {
            Section {
                Picker("Homes", selection: $options.mode) {
                    ForEach(SuiteHomeTransferModel.Mode.allCases) { mode in Text(mode.title).tag(mode) }
                }
                Text(options.mode.detail).font(.caption).foregroundStyle(.secondary)
                if options.homesActive {
                    Picker("Wenn der neue Account schon Homes hat", selection: $options.target) {
                        ForEach(SuiteHomeTransferModel.Target.allCases) { target in Text(target.title).tag(target) }
                    }.pickerStyle(.inline)
                    Text(options.target.detail).font(.caption).foregroundStyle(.secondary)
                }
            } header: { Text("SimplexHomes") } footer: {
                Text("Homes gehen immer vom alten auf den neuen Account. In der Vorschau kannst du einzelne Homes abwählen.")
            }
        } else if capabilities["simplexHomesDetected"].bool {
            Section("SimplexHomes") {
                Label("SimplexHomes ist nicht aktiv oder zu alt für die Home-Übertragung.", systemImage: "info.circle")
            }
        }
    }

    private func accountButton(_ side: Side, player: JSON) -> some View {
        Button { choice = side } label: {
            LabeledContent(side.title, value: player == .null ? "Spieler wählen" : player["name"].string)
        }.disabled(busy)
    }

    private var review: some View {
        Group {
            Section("Wohin gehen die Daten?") {
                if preview["playerData"] != .bool(false) {
                    LabeledContent("Alter Account erhält den Stand von", value: preview["newName"].string)
                    LabeledContent("Neuer Account erhält den Stand von", value: preview["oldName"].string)
                }
                if let homes = homePreview {
                    LabeledContent("Homes \(homes.mode.verb)", value: "\(homes.transferred) → \(preview["newName"].string)")
                }
            }
            if let homes = homePreview { homesReview(homes) }
            Section("Bestand vorher") {
                ForEach(Array(preview["rows"].array.enumerated()), id: \.offset) { _, row in
                    VStack(alignment: .leading, spacing: 5) {
                        Text(row["area"].string).font(.headline)
                        if !row["path"].string.isEmpty { Text(row["path"].string).font(.caption).foregroundStyle(.secondary) }
                        LabeledContent(preview["oldName"].string, value: row["old"].string)
                        LabeledContent(preview["newName"].string, value: row["new"].string)
                        if row["oldItems"] != .null {
                            DisclosureGroup("Items vergleichen") {
                                items(row["oldItems"], name: preview["oldName"].string)
                                items(row["newItems"], name: preview["newName"].string)
                            }
                        }
                    }
                }
            }
            Section {
                TextField("TAUSCHEN eingeben", text: $confirmation)
                    .textInputAutocapitalization(.characters).autocorrectionDisabled()
                TimelineView(.periodic(from: .now, by: 1)) { clock in
                    let remaining = max(0, Int(expires.timeIntervalSince(clock.date)))
                    Button(executeTitle, systemImage: "arrow.right.arrow.left", role: .destructive) {
                        Task { await execute() }
                    }.disabled(busy || confirmation.trimmingCharacters(in: .whitespacesAndNewlines) != "TAUSCHEN" || remaining == 0)
                    Text(remaining == 0 ? "Vorschau abgelaufen" : "Vorschau noch \(remaining) s gültig").font(.caption)
                }
                Button("Auswahl bearbeiten") { preview = .null; confirmation = "" }.disabled(busy)
                if busy { ProgressView("Server sichert und überträgt die Daten …") }
            } footer: { Text("Sicherungen werden auf dem Server gespeichert. Die beiden Accounts sind während der Übertragung reserviert.") }
        }
    }

    private var executeTitle: String {
        preview["playerData"] == .bool(false) ? "Homes jetzt übertragen" : "Daten jetzt übertragen"
    }

    private var homePreview: SuiteHomeTransferModel.Preview? { SuiteHomeTransferModel.Preview(preview["simplexHomes"]) }

    @ViewBuilder private func homesReview(_ homes: SuiteHomeTransferModel.Preview) -> some View {
        Section {
            ForEach(homes.source) { home in
                Toggle(isOn: homeBinding(home.name)) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(home.renamed ? home.name + " → " + home.result : home.name)
                        Text(home.line).font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
            Button("Auswahl übernehmen", systemImage: "arrow.clockwise") {
                options.names = homes.names(choosing: chosenHomes)
                Task { await prepare() }
            }.disabled(busy || chosenHomes.isEmpty)
        } header: { Text("Homes von \(preview["oldName"].string)") } footer: {
            Text("Abgewählte Homes bleiben beim alten Account. Nach dem Ändern die Vorschau neu berechnen.")
        }
        Section {
            if homes.existing.isEmpty {
                Text("\(preview["newName"].string) hat noch keine Homes.").foregroundStyle(.secondary)
            } else {
                Picker("Vorhandene Homes", selection: targetBinding) {
                    ForEach(SuiteHomeTransferModel.Target.allCases) { target in Text(target.title).tag(target) }
                }.pickerStyle(.segmented)
                DisclosureGroup(existingTitle(homes)) {
                    ForEach(homes.existing) { home in
                        LabeledContent(home.name, value: home.line).font(.caption)
                    }
                }
            }
            LabeledContent("Ergebnis", value: homes.summary)
            if homes.overLimit {
                Label("Über dem Home-Limit: Der Spieler kann danach keine neuen Homes setzen, bis du das Limit erhöhst.", systemImage: "exclamationmark.triangle")
                    .foregroundStyle(.orange)
            }
        } header: { Text("Homes von \(preview["newName"].string)") }
    }

    private func existingTitle(_ homes: SuiteHomeTransferModel.Preview) -> String {
        let state = homes.target == .replace ? "werden ersetzt" : "bleiben erhalten"
        return "\(homes.existing.count) Homes · \(state)"
    }

    private func homeBinding(_ name: String) -> Binding<Bool> {
        Binding(get: { chosenHomes.contains(name) }, set: { on in
            if on { chosenHomes.insert(name) } else { chosenHomes.remove(name) }
        })
    }

    private var targetBinding: Binding<SuiteHomeTransferModel.Target> {
        Binding(get: { homePreview?.target ?? options.target }, set: { value in
            guard value != options.target else { return }
            options.target = value
            Task { await prepare() }
        })
    }

    private func items(_ items: JSON, name: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(name).font(.subheadline.bold())
            if items.array.isEmpty { Text("Leer").foregroundStyle(.secondary) }
            ForEach(items.array, id: \.string) { item in Text(item.string).font(.caption) }
        }.padding(.vertical, 4)
    }

    private var outcome: some View {
        Group {
            Section(result["title"].string) {
                ForEach(result["completed"].array, id: \.string) { Label($0.string, systemImage: "checkmark.circle") }
                ForEach(result["errors"].array, id: \.string) { Label($0.string, systemImage: "exclamationmark.triangle") }
                LabeledContent("Sicherung", value: result["backup"].string).textSelection(.enabled)
            }
            Button("Weiteren Transfer vorbereiten") {
                old = .null
                current = .null
                preview = .null
                result = .null
                confirmation = ""
                options.names = []
            }
        }
    }

    private func load() async {
        guard capabilities == .null, !busy else { return }
        busy = true
        defer { busy = false }
        do {
            capabilities = try await suite.request("account-transfer")
            options.integrations = Dictionary(uniqueKeysWithValues: integrations.map { ($0.0, capabilities[$0.0].bool) })
        } catch { show(error) }
    }

    private func prepare() async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        do {
            preview = try await suite.request("account-transfer/preview", method: "POST",
                body: .object(["old": old["id"], "new": current["id"], "options": options.body]),
                timeout: 40)
            expires = Date().addingTimeInterval(preview["expiresIn"].double)
            confirmation = ""
            let homes = SuiteHomeTransferModel.Preview(preview["simplexHomes"])
            chosenHomes = Set((homes?.source ?? []).filter(\.selected).map(\.name))
        } catch { show(error) }
    }

    private func execute() async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        do {
            result = try await suite.request("account-transfer/execute", method: "POST",
                body: .object(["ticket": preview["ticket"], "confirm": .string(confirmation.trimmingCharacters(in: .whitespacesAndNewlines))]),
                timeout: 90)
        } catch {
            preview = .null
            confirmation = ""
            show(error)
        }
    }

    private func show(_ error: Error) {
        if !Task.isCancelled && !RequestFailure.isCancellation(error) { self.error = error.localizedDescription }
    }
}

private struct TransferPlayerPicker: View {
    let suite: SuiteAPI
    let title: String
    let select: (JSON) -> Void
    @State private var query = ""
    @State private var players: [JSON] = []
    @State private var error: String?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        List(players, id: \.["id"].string) { player in
            Button { select(player) } label: {
                VStack(alignment: .leading) {
                    Text(player["name"].string)
                    Text(player["online"].bool ? "Online · nur Homes übertragbar" : player["id"].string)
                        .font(.caption).foregroundStyle(.secondary)
                }
            }
        }
        .panelScreen()
        .navigationTitle(title)
        .searchable(text: $query, prompt: "Name oder UUID")
        .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Schließen") { dismiss() } } }
        .errorAlert($error)
        .task(id: query) {
            do {
                try await Task.sleep(for: .milliseconds(250))
                let result = try await suite.request("account-transfer/players", query: ["q": query])
                try Task.checkCancellation()
                players = result["items"].array
            } catch {
                if !Task.isCancelled && !RequestFailure.isCancellation(error) { self.error = error.localizedDescription }
            }
        }
    }
}
