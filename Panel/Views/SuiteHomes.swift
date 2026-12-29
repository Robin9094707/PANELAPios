import SwiftUI

struct SuiteHomesView: View {
    let suite: SuiteAPI
    @State private var data: JSON = .null
    @State private var players: [JSON] = []
    @State private var query = ""
    @State private var sort = ""
    @State private var loadError: String?
    @State private var loading = false

    var body: some View {
        List {
            if loading && players.isEmpty { ProgressView("Spieler-Homes laden …") }
            if data["available"] == .bool(false) {
                ContentUnavailableView("SimplexHomes ist auf diesem Server nicht aktiv", systemImage: "house")
            } else {
                Section("Spieler · \(data["total"].int)") {
                    Picker("Sortieren", selection: $sort) { Text("Name").tag(""); Text("Meiste Homes").tag("count") }
                    ForEach(players, id: \.["uuid"].string) { row in
                        NavigationLink {
                            SuitePlayerHomesView(suite: suite, player: row["uuid"].string)
                        } label: {
                            Label {
                                LabeledContent(row["name"].string, value: "\(row["count"].int) Homes")
                            } icon: { Image(systemName: row["online"].bool ? "person.crop.circle.badge.checkmark" : "person.crop.circle") }
                        }
                    }
                    if data != .null && data["next"].int >= 0 {
                        Button("Weitere Spieler laden") { Task { await load(data["next"].int) } }.disabled(loading)
                    }
                }
            }
        }
        .panelScreen()
        .navigationTitle("Spieler-Homes")
        .searchable(text: $query, prompt: "Spieler suchen")
        .onChange(of: sort) { Task { await load() } }
        .task(id: query) {
            do {
                if !query.isEmpty { try await Task.sleep(for: .milliseconds(260)) }
                await load()
            } catch {}
        }
        .refreshable { await load() }
        .errorAlert($loadError)
    }

    private func load(_ offset: Int = 0) async {
        let term = query
        if offset == 0 { players = [] }
        loading = true
        defer { if query == term { loading = false } }
        do {
            let response = try await suite.request("homes", query: ["q": term, "offset": String(offset), "sort": sort])
            guard query == term && !Task.isCancelled else { return }
            data = response
            if offset == 0 { players = response["items"].array } else { players.append(contentsOf: response["items"].array) }
        } catch { if !RequestFailure.isCancellation(error) { loadError = error.localizedDescription } }
    }
}

struct SuitePlayerHomesView: View {
    let suite: SuiteAPI
    let player: String
    @State private var data: JSON = .null
    @State private var search = ""
    @State private var error: String?
    @State private var editing: JSON?
    @State private var limitOpen = false
    @State private var limit = ""
    @State private var busy = false

    private var filtered: [JSON] {
        data["items"].array.filter {
            search.isEmpty || ($0["name"].string + " " + $0["world"].string).localizedCaseInsensitiveContains(search)
        }
    }

    var body: some View {
        List {
            if data != .null {
                Section("Übersicht") {
                    LabeledContent("Homes", value: String(data["count"].int))
                    LabeledContent(data["customLimit"] == .null ? "Standardlimit" : "Persönliches Limit", value: String(data["limit"].int))
                    if data["mayLimit"].bool {
                        Button("Limit ändern", systemImage: "number.circle") {
                            limit = data["customLimit"].string
                            limitOpen = true
                        }
                    }
                }
                Section("Homes") {
                    if filtered.isEmpty { Text("Keine Homes gefunden").foregroundStyle(.secondary) }
                    ForEach(filtered, id: \.["name"].string) { row in
                        DisclosureGroup {
                            LabeledContent("Welt", value: row["world"].string)
                            LabeledContent("Position", value: position(row)).font(.subheadline.monospacedDigit())
                            if !row["worldLoaded"].bool { Label("Welt derzeit nicht geladen", systemImage: "exclamationmark.triangle") }
                            if row["ownerMismatch"].bool { Label("Alte Besitzer-Metadaten", systemImage: "clock.arrow.circlepath") }
                            if data["mayEdit"].bool || data["mayDelete"].bool {
                                Button("Home verwalten", systemImage: "slider.horizontal.3") { editing = row }
                            }
                        } label: {
                            Label(row["name"].string, systemImage: icon(row)).foregroundStyle(row["favorite"].bool ? Color.orange : Color.primary)
                        }
                    }
                }
            } else if busy { ProgressView("Homes laden …") }
        }
        .panelScreen()
        .navigationTitle(data["name"].string.isEmpty ? "Homes" : data["name"].string + " · Homes")
        .searchable(text: $search, prompt: "Home oder Welt suchen")
        .task { await load() }
        .refreshable { await load() }
        .errorAlert($error)
        .alert("Persönliches Home-Limit", isPresented: $limitOpen) {
            TextField("Leer = Standardlimit", text: $limit).keyboardType(.numberPad)
            Button("Speichern") { Task { await changeLimit() } }
            Button("Abbrechen", role: .cancel) {}
        } message: { Text("0 bis \(data["limitCap"].int).") }
        .sheet(isPresented: Binding(get: { editing != nil }, set: { if !$0 { editing = nil } })) {
            if let editing {
                NavigationStack {
                    SuiteHomeEditor(suite: suite, player: data["uuid"].string, row: editing,
                        mayEdit: data["mayEdit"].bool, mayDelete: data["mayDelete"].bool) { result in
                            accept(result)
                            self.editing = nil
                        }
                }
            }
        }
    }

    private func icon(_ row: JSON) -> String {
        if row["favorite"].bool { return "star.fill" }
        if row["world"].string.localizedCaseInsensitiveContains("nether") { return "flame.fill" }
        if row["world"].string.localizedCaseInsensitiveContains("end") { return "sparkles" }
        return "house.fill"
    }

    private func position(_ row: JSON) -> String {
        ["x", "y", "z"].map { String(format: "%.2f", row[$0].double) }.joined(separator: " / ")
    }

    private func load() async {
        busy = true
        defer { busy = false }
        do { accept(try await suite.request("homes/player", query: ["player": player])) }
        catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }

    private func accept(_ result: JSON) {
        var fields = result.object
        for key in ["mayLimit", "mayEdit", "mayDelete"] where fields[key] == nil { fields[key] = data[key] }
        data = .object(fields)
    }

    private func changeLimit() async {
        do {
            accept(try await suite.post("homes", [
                "operation": .string("limit"), "player": data["uuid"], "expected": data["limitRevision"],
                "limit": .string(limit), "confirmed": .bool(true)
            ]))
            Feedback.success()
        } catch { self.error = error.localizedDescription }
    }
}

private struct SuiteHomeEditor: View {
    let suite: SuiteAPI
    let player: String
    let row: JSON
    let mayEdit: Bool
    let mayDelete: Bool
    let saved: (JSON) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var pending = ""
    @State private var confirm = false
    @State private var busy = false
    @State private var error: String?
    @State private var fields: [String: String] = [:]

    var body: some View {
        Form {
            if mayEdit {
                Section("Position") {
                    ForEach(["world", "x", "y", "z", "yaw", "pitch"], id: \.self) { key in
                        TextField(key == "world" ? "Zielwelt" : key.uppercased(), text: Binding(
                            get: { fields[key, default: ""] }, set: { fields[key] = $0 }
                        )).textInputAutocapitalization(.never).autocorrectionDisabled()
                    }
                    Button("Position speichern") { ask("move") }
                    Button(row["favorite"].bool ? "Favorit entfernen" : "Als Favorit markieren", systemImage: "star") { ask("favorite") }
                }
            }
            if mayDelete {
                Section {
                    Button("Home löschen", role: .destructive) { ask("delete") }
                }
            }
        }
        .disabled(busy)
        .panelScreen().navigationTitle(row["name"].string)
        .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Schließen") { dismiss() } } }
        .onAppear {
            if fields.isEmpty {
                fields = Dictionary(uniqueKeysWithValues: ["world", "x", "y", "z", "yaw", "pitch"].map { ($0, row[$0].string) })
            }
        }
        .confirmationDialog("Home ändern?", isPresented: $confirm, titleVisibility: .visible) {
            Button("Bestätigen", role: pending == "delete" ? .destructive : nil) { Task { await apply() } }
            Button("Abbrechen", role: .cancel) {}
        }
        .errorAlert($error)
    }

    private func ask(_ operation: String) {
        pending = operation
        confirm = true
    }

    private func apply() async {
        busy = true
        defer { busy = false }
        var body: [String: JSON] = ["player": .string(player), "home": row["name"], "expected": row["revision"], "operation": .string(pending), "confirmed": .bool(true)]
        if pending == "move" { for (key, value) in fields { body[key] = .string(value.replacingOccurrences(of: ",", with: ".")) } }
        do {
            let result = try await suite.post("homes", body)
            Feedback.success()
            saved(result)
        } catch { self.error = error.localizedDescription }
    }
}
