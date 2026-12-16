import SwiftUI
import CryptoKit

/// 5.28.0: NBT editor with separate server/player status, structural editing (add, delete, rename,
/// duplicate), undo/redo, a change list before applying, inventory and position tools and suite backups.
/// With a paired Admin Suite, offline players can be edited while the server keeps running – also when
/// the file is opened from the file browser.
@MainActor final class NBTModel: ObservableObject {
    enum Route: Equatable { case panel, suite }
    @Published var document: NBTDocument?
    @Published var error: String?
    /// Real server state from the panel (running/offline/starting/stopping/unknown).
    @Published var serverState = "unknown"
    /// Only known on the suite route: nil = not checked yet.
    @Published var playerOnline: Bool?
    @Published var busy = false
    @Published var backup: String?
    @Published var backups: [JSON] = []
    @Published private(set) var route: Route = .panel
    @Published private(set) var undoStack: [NBTDocument] = []
    @Published private(set) var redoStack: [NBTDocument] = []
    private var original = Data()
    private(set) var baseline: NBTNode?
    let api: PanelAPI
    let server: Server
    let path: String
    private(set) var suite: SuiteAPI?
    private(set) var player: String?
    init(api: PanelAPI, server: Server, path: String, suite: SuiteAPI? = nil, player: String? = nil) {
        self.api = api; self.server = server; self.path = path; self.suite = suite; self.player = player
        route = suite != nil && player != nil ? .suite : .panel
    }

    var dirty: Bool { !undoStack.isEmpty && changes.isEmpty == false }
    var changes: [NBTDiff.Change] { guard let baseline, let root else { return [] }; return NBTDiff.changes(from: baseline, to: root) }
    var fullAccess: Bool { suite?.scope == "full" }
    var canApply: Bool { applyBlocker == nil }
    var applyBlocker: String? {
        if route == .suite {
            if !fullAccess { return "Der Suite-Schlüssel benötigt Vollzugriff zum Speichern." }
            if playerOnline == nil { return "Spielerstatus wird geprüft …" }
            if playerOnline == true { return "Spieler ist online – Anwenden ist erst möglich, wenn er den Server verlassen hat." }
            return nil
        }
        if serverState == "offline" { return nil }
        if SuiteConnections.shared.get(api, server) == nil { return "Ohne gekoppelte Admin Suite nur bei gestopptem Server. Mit Kopplung geht es auch bei laufendem Server, solange der Spieler offline ist." }
        return "Diese Datei kann die Admin Suite nicht zuordnen. Zum Anwenden Server stoppen."
    }

    var root: NBTNode? { document?.root }
    var playerName: String {
        let bukkit = root?.child("bukkit")?.child("lastKnownName")?.text ?? ""
        return bukkit.isEmpty ? PlayerNameCache.shared.name(api, server, filename: URL(fileURLWithPath: path).lastPathComponent) ?? URL(fileURLWithPath: path).deletingPathExtension().lastPathComponent : bukkit
    }
    /// UUID from `<uuid>.dat` inside a playerdata folder.
    static func playerUUID(path: String) -> String? {
        let url = URL(fileURLWithPath: path)
        guard url.pathExtension == "dat", ["playerdata", "data"].contains(url.deletingLastPathComponent().lastPathComponent) else { return nil }
        let name = url.deletingPathExtension().lastPathComponent
        return UUID(uuidString: name) == nil ? nil : name.lowercased()
    }

    private var started = false
    /// 5.28.1: `.task` runs again whenever the editor's root page reappears (e.g. back from „Alle NBT-Daten“).
    /// Loading only once keeps the local draft – before, returning to the root silently reloaded the file
    /// and threw every change away, so „Anwenden“ stayed disabled.
    func start() async {
        guard !started else { return }
        started = true
        await load()
    }

    func load() async {
        busy = true; defer { busy = false }
        do {
            if route == .panel { await adoptSuite() }
            let data: Data
            if route == .suite, let suite, let player {
                let response = try await suite.request("player-nbt", query: ["player": player, "path": path])
                guard let decoded = Data(base64Encoded: response["data"].string) else { throw PanelError(message: "Ungültige NBT-Antwort der Admin Suite.") }
                data = decoded; playerOnline = response["online"].bool
            } else { data = try await api.fileData(server: server.id, path: path) }
            let decoded = try await Task.detached(priority: .userInitiated) { try NBTDocument.decode(data) }.value
            try Task.checkCancellation()
            original = data; document = decoded; baseline = decoded.root; undoStack = []; redoStack = []
            await refreshState()
            await loadBackups()
        } catch { if !Task.isCancelled { self.error = error.localizedDescription } }
    }
    /// Files opened from the file browser use the paired suite when it can address the same file.
    private func adoptSuite() async {
        guard !api.demo, let uuid = Self.playerUUID(path: path), let record = SuiteConnections.shared.get(api, server), let client = try? SuiteAPI(record, timeout: 12) else { return }
        guard (try? await client.health(timeout: 12)) != nil, client.features.contains("offline-player-nbt-v1"), client.can("data.nbt-paths") else { return }
        guard (try? await client.request("player-nbt", query: ["player": uuid, "path": path, "status": "true"])) != nil else { return }
        suite = client; player = uuid; route = .suite
    }
    func refreshState() async {
        if !api.demo, let state = try? await api.request("servers/\(server.id)/resources").attributes["current_state"].string, !state.isEmpty { serverState = state }
        else if api.demo { serverState = "running" }
        guard route == .suite, let suite, let player else { return }
        do {
            let status = try await suite.request("player-nbt", query: ["player": player, "path": path, "status": "true"])
            playerOnline = status["online"].bool
            if serverState == "unknown" { serverState = "running" }   // the suite answered, so the server runs
        } catch { playerOnline = nil; if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }
    func loadBackups() async {
        guard route == .suite, let suite, let player, suite.features.contains("player-nbt-backups-v1") else { backups = []; return }
        backups = (try? await suite.request("player-nbt/backups", query: ["player": player, "path": path]))?["items"].array ?? []
    }

    // MARK: editing
    func mutate(_ change: (inout NBTNode) throws -> Void) throws {
        guard var doc = document else { return }
        let before = doc
        try change(&doc.root)
        undoStack.append(before); if undoStack.count > 50 { undoStack.removeFirst() }
        redoStack = []; document = doc
    }
    func update(_ id: UUID, _ text: String) throws {
        if root?.find(id)?.text == text { return }
        try mutate { try NBTEdit.setValue(&$0, id, text) }
    }
    func undo() { guard let last = undoStack.popLast(), let current = document else { return }; redoStack.append(current); document = last }
    func redo() { guard let next = redoStack.popLast(), let current = document else { return }; undoStack.append(current); document = next }
    func revertAll() { guard let baseline, var doc = document else { return }; undoStack.append(doc); doc.root = baseline; document = doc; redoStack = [] }

    // MARK: apply
    func apply() async {
        busy = true; defer { busy = false }
        do {
            guard !api.demo, let doc = document else { throw PanelError(message: "Keine schreibbare NBT-Datei geladen.") }
            let data = try await Task.detached(priority: .userInitiated) { let encoded = try doc.encode(); _ = try NBTDocument.decode(encoded); return encoded }.value
            if route == .suite, let suite, let player {
                await refreshState(); if let blocker = applyBlocker { throw PanelError(message: blocker) }
                let hash = SHA256.hash(data: original).map { String(format: "%02x", $0) }.joined()
                let response = try await suite.request("player-nbt", method: "POST", body: .object(["player": .string(player), "path": .string(path), "expected": .string(hash), "data": .string(data.base64EncodedString())]))
                guard response["ok"].bool else { throw PanelError(message: "NBT-Änderung wurde nicht bestätigt. Aktuellen Stand prüfen.") }
                committed(data, doc); backup = response["backup"].string; Feedback.success(); await loadBackups(); return
            }
            await refreshState(); guard serverState == "offline" else { throw PanelError(message: applyBlocker ?? "Anwenden ist nur bei gestopptem Server möglich.") }
            let current = try await api.fileData(server: server.id, path: path)
            guard current == original else { throw PanelError(message: "Die Serverdatei hat sich geändert. Exportiere deinen Entwurf und öffne die Datei erneut.") }
            let prefix = "servers/\(server.id)/files"
            let directories = try await api.list(prefix + "/list", query: ["directory": "/"])
            if !directories.contains(where: { $0["name"].string == ".panel-nbt-backups" && !$0["is_file"].bool }) { try await api.mutate(prefix + "/create-folder", ["root": "/", "name": ".panel-nbt-backups"]) }
            let copy = "/.panel-nbt-backups/\(UUID().uuidString)-\(URL(fileURLWithPath: path).lastPathComponent)"
            _ = try await api.raw(prefix + "/write", method: "POST", query: ["file": copy], binary: original)
            guard try await api.fileData(server: server.id, path: copy) == original else { throw PanelError(message: "Die Sicherung konnte nicht verifiziert werden. Originaldatei bleibt unangetastet.") }
            backup = copy
            await refreshState(); guard serverState == "offline" else { throw PanelError(message: "Der Server wurde inzwischen gestartet. Änderung abgebrochen.") }
            guard try await api.fileData(server: server.id, path: path) == original else { throw PanelError(message: "Dateikonflikt. Keine Änderung angewendet.") }
            _ = try await api.raw(prefix + "/write", method: "POST", query: ["file": path], binary: data)
            guard try await api.fileData(server: server.id, path: path) == data else { throw PanelError(message: "Die geschriebene Datei stimmt nicht überein. Prüfe den Server und die Sicherung: \(copy)") }
            committed(data, doc); Feedback.success()
        } catch { self.error = error.localizedDescription }
    }
    private func committed(_ data: Data, _ doc: NBTDocument) { original = data; baseline = doc.root; undoStack = []; redoStack = [] }
    func restore(_ name: String) async {
        guard let suite, let player else { return }
        busy = true; defer { busy = false }
        do {
            await refreshState(); if let blocker = applyBlocker { throw PanelError(message: blocker) }
            let hash = SHA256.hash(data: original).map { String(format: "%02x", $0) }.joined()
            let response = try await suite.request("player-nbt/restore", method: "POST", body: .object(["player": .string(player), "path": .string(path), "backup": .string(name), "expected": .string(hash)]))
            guard response["ok"].bool else { throw PanelError(message: "Wiederherstellung wurde nicht bestätigt.") }
            backup = response["backup"].string; Feedback.success()
            busy = false; await load()
        } catch { self.error = error.localizedDescription }
    }
    func export() async throws -> URL {
        guard let doc = document else { throw PanelError(message: "Keine Datei geladen.") }
        let data = try await Task.detached { try doc.encode() }.value
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let file = folder.appendingPathComponent(URL(fileURLWithPath: path).lastPathComponent); try data.write(to: file); return file
    }
}

struct NBTEditor: View {
    @StateObject private var model: NBTModel
    @Environment(\.dismiss) private var dismiss
    @State private var confirm = false
    @State private var discard = false
    @State private var share: ShareItem?
    @State private var position = false
    init(api: PanelAPI, server: Server, path: String, suite: SuiteAPI? = nil, player: String? = nil) { _model = StateObject(wrappedValue: NBTModel(api: api, server: server, path: path, suite: suite, player: player)) }
    var body: some View {
        NavigationStack {
            List {
                header
                if let root = model.root {
                    NBTStateSection(model: model, root: root, position: $position)
                    NBTQuickSection(model: model, root: root)
                    Section("Daten") {
                        if root.child("Inventory") != nil { NavigationLink { NBTInventoryView(model: model, field: "Inventory", title: "Inventar") } label: { Label("Inventar · \(NBTInventory.items(root.child("Inventory")).count) Items", systemImage: "backpack.fill") } }
                        if root.child("EnderItems") != nil { NavigationLink { NBTInventoryView(model: model, field: "EnderItems", title: "Endertruhe") } label: { Label("Endertruhe · \(NBTInventory.items(root.child("EnderItems")).count) Items", systemImage: "archivebox.fill") } }
                        NavigationLink { NBTBranch(model: model, nodeID: root.id, title: "NBT-Wurzel") } label: { Label("Alle NBT-Daten · \(root.children.count) Felder", systemImage: "list.bullet.indent") }
                    }
                    actions
                }
            }.panelScreen().refreshable { if !model.busy { if model.dirty { await model.refreshState() } else { await model.load() } } }
                .navigationTitle("NBT-Editor").navigationBarTitleDisplayMode(.inline).errorAlert($model.error)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Schließen") { if model.dirty { discard = true } else { dismiss() } }.disabled(model.busy) }
                    ToolbarItemGroup(placement: .primaryAction) {
                        Button("Rückgängig", systemImage: "arrow.uturn.backward") { model.undo() }.disabled(model.undoStack.isEmpty || model.busy)
                        Button("Wiederholen", systemImage: "arrow.uturn.forward") { model.redo() }.disabled(model.redoStack.isEmpty || model.busy)
                    }
                }
                .task { await model.start() }
                .confirmationDialog("NBT-Änderungen anwenden?", isPresented: $confirm, titleVisibility: .visible) { Button("Sichern & anwenden (\(model.changes.count) Änderungen)") { Task { await model.apply() } } } message: { Text(confirmText) }
                .confirmationDialog("Lokale Änderungen verwerfen?", isPresented: $discard, titleVisibility: .visible) { Button("Verwerfen", role: .destructive) { dismiss() } }
                .sheet(item: $share) { ShareSheet(url: $0.url) }
                .sheet(isPresented: $position) { NBTPositionEditor(model: model) }
        }.interactiveDismissDisabled(model.dirty || model.busy)
    }
    var confirmText: String {
        model.route == .suite ? "Die Suite prüft direkt vor dem Schreiben erneut, dass der Spieler offline ist, sichert die Originaldatei und ersetzt sie atomar. Der Server läuft weiter." : "Die Originaldatei wird gesichert und danach ersetzt. Erfordert einen gestoppten Server."
    }
    @ViewBuilder var header: some View {
        Section {
            Label(model.playerName, systemImage: "person.crop.square.fill").font(.title2.bold()).foregroundStyle(Color.panelAccent).textSelection(.enabled)
            HStack { Text("Server"); Spacer(); StatePill(state: model.serverState) }
            if model.route == .suite { HStack { Text("Spieler"); Spacer(); NBTPlayerPill(online: model.playerOnline) } }
            Text(model.route == .suite ? "Über die Admin Suite: Der Server darf laufen. Angewendet wird nur, solange der Spieler offline ist – vorher sichert die Suite die Originaldatei. Kein automatischer Kick." : "Über die Panel-Dateien: Anwenden nur bei gestopptem Server, vorher wird eine geprüfte Sicherung unter /.panel-nbt-backups angelegt.").font(.footnote).foregroundStyle(.secondary)
            if let blocker = model.applyBlocker { Label(blocker, systemImage: "lock.fill").font(.footnote).foregroundStyle(.orange) }
            if model.busy { ProgressView("Datei verarbeiten …") }
            if let copy = model.backup { Text("Sicherung: \(copy)").font(.caption.monospaced()).textSelection(.enabled) }
        }
    }
    @ViewBuilder var actions: some View {
        Section {
            let count = model.changes.count
            NavigationLink { NBTChangesView(model: model) } label: { LabeledContent("Ungespeicherte Änderungen", value: count == 0 ? "Keine" : "\(count)") }
            Button("Auf Server anwenden", systemImage: "checkmark.shield") { confirm = true }.disabled(count == 0 || model.busy || !model.canApply).requiresAccess(model.api, model.server.id, "file.update", "file.create")
            Button("Entwurf exportieren", systemImage: "square.and.arrow.up") { Task { do { share = ShareItem(url: try await model.export()) } catch { model.error = error.localizedDescription } } }
            Button("Status aktualisieren", systemImage: "arrow.clockwise") { Task { await model.refreshState() } }
            if count > 0 { Button("Alle Änderungen verwerfen", systemImage: "trash", role: .destructive) { model.revertAll() } }
        }
        if model.route == .suite && !model.backups.isEmpty {
            Section("Sicherungen dieser Datei") {
                ForEach(model.backups, id: \.["name"].string) { row in NBTBackupRow(model: model, row: row) }
            }
        }
    }
}

struct NBTPlayerPill: View {
    let online: Bool?
    var body: some View {
        let color: Color = online == nil ? .gray : online == true ? .orange : .green
        let title = online == nil ? "Prüfe …" : online == true ? "Online" : "Offline"
        HStack(spacing: 6) { Circle().fill(color).frame(width: 7, height: 7); Text(title).font(.caption.weight(.semibold)) }.padding(.horizontal, 10).padding(.vertical, 6).background(color.opacity(0.12), in: Capsule())
    }
}

struct NBTBackupRow: View {
    @ObservedObject var model: NBTModel
    let row: JSON
    @State private var ask = false
    var body: some View {
        Button { ask = true } label: {
            VStack(alignment: .leading, spacing: 3) {
                Text(Date(timeIntervalSince1970: row["modified"].double / 1000).formatted(date: .abbreviated, time: .shortened)).font(.subheadline.weight(.semibold))
                Text("\(bytes(row["size"].double)) · \(row["name"].string)").font(.caption.monospaced()).foregroundStyle(.secondary).lineLimit(1)
            }
        }.buttonStyle(.plain).disabled(model.busy || !model.canApply)
            .confirmationDialog("Diese Sicherung wiederherstellen?", isPresented: $ask, titleVisibility: .visible) { Button("Wiederherstellen", role: .destructive) { Task { await model.restore(row["name"].string) } } } message: { Text("Der aktuelle Stand wird vorher selbst gesichert. Nur bei offline Spieler.") }
    }
}

/// Health, food, XP, game mode, dimension, abilities – each editable in place.
struct NBTStateSection: View {
    @ObservedObject var model: NBTModel
    let root: NBTNode
    @Binding var position: Bool
    var body: some View {
        Section("Spielerzustand") {
            if let health = root.child("Health")?.number {
                HStack(spacing: 4) { ForEach(0..<10, id: \.self) { index in
                    ZStack {
                        Image(systemName: "heart").resizable().scaledToFit()
                        Image(systemName: "heart.fill").resizable().scaledToFit().mask(alignment: .leading) { Rectangle().frame(width: 18 * max(0, min(1, health / 2 - Double(index)))) }
                    }.frame(width: 18, height: 18).foregroundStyle(.red).accessibilityHidden(true)
                } }
                NBTSliderRow(model: model, field: "Health", title: "Gesundheit", range: 0...40, step: 0.5, suffix: " Punkte")
            }
            if root.child("foodLevel") != nil { NBTSliderRow(model: model, field: "foodLevel", title: "Hunger", range: 0...20, step: 1, suffix: " / 20") }
            if root.child("foodSaturationLevel") != nil { NBTSliderRow(model: model, field: "foodSaturationLevel", title: "Sättigung", range: 0...20, step: 0.5, suffix: "") }
            if let xp = root.child("XpLevel") {
                Stepper(value: Binding(get: { Int(xp.text) ?? 0 }, set: { value in apply(xp.id, String(value)) }), in: 0...21863) { LabeledContent("Erfahrungslevel", value: xp.text) }
            }
            if let mode = root.child("playerGameType") {
                Picker("Spielmodus", selection: Binding(get: { mode.text }, set: { apply(mode.id, $0) })) {
                    ForEach(NBTPlayerFields.gameModes, id: \.0) { Text($0.1).tag($0.0) }
                    if !NBTPlayerFields.gameModes.contains(where: { $0.0 == mode.text }) { Text(mode.text).tag(mode.text) }
                }
            }
            if let dimension = root.child("Dimension"), dimension.type == 8 {
                Picker("Dimension", selection: Binding(get: { dimension.text }, set: { apply(dimension.id, $0) })) {
                    ForEach(NBTPlayerFields.dimensions, id: \.0) { Text($0.1).tag($0.0) }
                    if !NBTPlayerFields.dimensions.contains(where: { $0.0 == dimension.text }) { Text(dimension.text).tag(dimension.text) }
                }
            }
            if root.child("Pos") != nil || root.child("DataVersion") != nil {
                let invalid = NBTPlayerFields.positionInvalid(root)
                Button { position = true } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        Label(invalid ? "Ungültige Position reparieren" : "Position bearbeiten", systemImage: invalid ? "exclamationmark.triangle.fill" : "location.fill")
                            .foregroundStyle(invalid ? Color.orange : Color.panelAccent)
                        Text(positionText(root)).font(.caption.monospaced()).foregroundStyle(.secondary)
                    }
                }
            }
            if let abilities = root.child("abilities") {
                ForEach(abilities.children.filter { $0.type == 1 }) { flag in
                    Toggle(NBTPlayerFields.abilityTitles[flag.name] ?? flag.name, isOn: Binding(get: { flag.text != "0" }, set: { apply(flag.id, $0 ? "1" : "0") }))
                }
            }
            if let invulnerable = root.child("Invulnerable"), invulnerable.type == 1 {
                Toggle("Unverwundbar (Entity)", isOn: Binding(get: { invulnerable.text != "0" }, set: { apply(invulnerable.id, $0 ? "1" : "0") }))
            }
        }
    }
    func apply(_ id: UUID, _ value: String) { do { try model.update(id, value) } catch { model.error = error.localizedDescription } }
    func positionText(_ root: NBTNode) -> String {
        guard let pos = NBTPlayerFields.position(root) else { return root.child("Pos") == nil ? "Pos fehlt" : "Pos ist beschädigt" }
        return pos.map { $0.isFinite ? $0.formatted(.number.precision(.fractionLength(1))) : "ungültig" }.joined(separator: " / ")
    }
}

struct NBTSliderRow: View {
    @ObservedObject var model: NBTModel
    let field: String
    let title: String
    let range: ClosedRange<Double>
    let step: Double
    let suffix: String
    var body: some View {
        if let node = model.root?.child(field) {
            let value = Double(node.text) ?? 0
            VStack(alignment: .leading, spacing: 6) {
                LabeledContent(title, value: value.formatted(.number.precision(.fractionLength(step < 1 ? 1 : 0))) + suffix)
                Slider(value: Binding(get: { min(max(value, range.lowerBound), range.upperBound) }, set: { newValue in
                    let text = node.type == 5 || node.type == 6 ? String(newValue) : String(Int(newValue.rounded()))
                    do { try model.update(node.id, text) } catch { model.error = error.localizedDescription }
                }), in: range, step: step)
            }
        }
    }
}

/// Raw access to the most relevant top-level fields.
struct NBTQuickSection: View {
    @ObservedObject var model: NBTModel
    let root: NBTNode
    var body: some View {
        let keys = ["SpawnX", "SpawnY", "SpawnZ", "SpawnDimension", "respawn", "XpP", "XpTotal", "Score", "SelectedItemSlot", "Fire", "Air", "DataVersion"]
        let nodes = root.children.filter { keys.contains($0.name) }
        if !nodes.isEmpty {
            Section("Weitere Felder") { ForEach(nodes) { node in NBTEntry(model: model, node: node, title: node.name, parentID: root.id, parentType: 10) } }
        }
    }
}

struct NBTPositionEditor: View {
    @ObservedObject var model: NBTModel
    @Environment(\.dismiss) private var dismiss
    @State private var x = ""
    @State private var y = ""
    @State private var z = ""
    @State private var error: String?
    var body: some View {
        NavigationStack {
            Form {
                Section("Koordinaten") {
                    TextField("X", text: $x).keyboardType(.numbersAndPunctuation)
                    TextField("Y", text: $y).keyboardType(.numbersAndPunctuation)
                    TextField("Z", text: $z).keyboardType(.numbersAndPunctuation)
                }.font(.body.monospaced())
                Section { Button("Auf Blockmitte runden", systemImage: "scope") { round() } }
                Section { Text("Die Dimension stellst du im Spielerzustand um. Der Spieler erscheint beim nächsten Beitritt an dieser Stelle – prüfe, dass dort kein Block ist.").font(.footnote).foregroundStyle(.secondary) }
            }.panelScreen().navigationTitle("Position").navigationBarTitleDisplayMode(.inline).errorAlert($error)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Abbrechen") { dismiss() } }
                    ToolbarItem(placement: .confirmationAction) { Button("Übernehmen") { save() } }
                }
                .onAppear {
                    guard let pos = model.root.flatMap(NBTPlayerFields.position) else { return }
                    let finite = pos.map { $0.isFinite ? String($0) : "" }
                    x = finite[0]; y = finite[1]; z = finite[2]
                }
        }
    }
    func round() {
        if let v = Double(x) { x = String(v.rounded(.down) + 0.5) }
        if let v = Double(y) { y = String(v.rounded(.down)) }
        if let v = Double(z) { z = String(v.rounded(.down) + 0.5) }
    }
    func save() {
        guard let nx = Double(x.replacingOccurrences(of: ",", with: ".")), let ny = Double(y.replacingOccurrences(of: ",", with: ".")), let nz = Double(z.replacingOccurrences(of: ",", with: ".")) else { error = "Bitte drei Zahlen eingeben."; return }
        do { try model.mutate { try NBTPlayerFields.setPosition(&$0, x: nx, y: ny, z: nz) }; dismiss() } catch { self.error = error.localizedDescription }
    }
}

struct NBTChangesView: View {
    @ObservedObject var model: NBTModel
    var body: some View {
        let changes = model.changes
        List {
            if changes.isEmpty { Text("Keine Änderungen gegenüber der geladenen Datei.").foregroundStyle(.secondary) }
            ForEach(changes) { change in
                VStack(alignment: .leading, spacing: 4) {
                    HStack { Text(change.kind.rawValue).font(.caption.bold()).foregroundStyle(color(change.kind)); Text(change.path.isEmpty ? "Wurzel" : change.path).font(.caption.monospaced()) }
                    if !change.before.isEmpty { Text("vorher: " + change.before).font(.caption.monospaced()).foregroundStyle(.secondary).lineLimit(3) }
                    if !change.after.isEmpty { Text("nachher: " + change.after).font(.caption.monospaced()).lineLimit(3) }
                }
            }
        }.panelScreen().navigationTitle("Änderungen").navigationBarTitleDisplayMode(.inline)
    }
    func color(_ kind: NBTDiff.Kind) -> Color { switch kind { case .added: return .green; case .removed: return .red; case .changed: return .orange } }
}

struct NBTInventoryView: View {
    @ObservedObject var model: NBTModel
    let field: String
    let title: String
    @State private var adding = false
    @State private var editing: NBTInventory.Item?
    var body: some View {
        let list = model.root?.child(field)
        let items = NBTInventory.items(list)
        List {
            Section { Text("Tippe ein Item für Anzahl und ID, wische zum Löschen. Verzauberungen und Komponenten findest du unter „Alle NBT-Daten“.").font(.footnote).foregroundStyle(.secondary) }
            ForEach(items) { item in
                Button { editing = item } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(item.shortName.capitalized).font(.headline)
                            Text("\(NBTInventory.slotName(item.slot)) · \(item.itemID)" + (item.components > 0 ? " · \(item.components) Extras" : "")).font(.caption.monospaced()).foregroundStyle(.secondary).lineLimit(1)
                        }
                        Spacer()
                        Text("×\(item.count)").monospacedDigit().foregroundStyle(.secondary)
                    }
                }.buttonStyle(.plain)
                    .swipeActions { Button("Löschen", role: .destructive) { remove(item.id) } }
            }
            if items.isEmpty { Text("Leer").foregroundStyle(.secondary) }
        }.panelScreen().navigationTitle(title).navigationBarTitleDisplayMode(.inline)
            .toolbar { Button("Item hinzufügen", systemImage: "plus") { adding = true }.disabled(list == nil) }
            .sheet(isPresented: $adding) { NBTAddItemView(model: model, field: field) }
            .sheet(item: $editing) { NBTItemEditor(model: model, item: $0) }
    }
    func remove(_ id: UUID) { do { try model.mutate { try NBTEdit.remove(&$0, id) } } catch { model.error = error.localizedDescription } }
}

struct NBTItemEditor: View {
    @ObservedObject var model: NBTModel
    let item: NBTInventory.Item
    @Environment(\.dismiss) private var dismiss
    @State private var count = 1
    @State private var itemID = ""
    @State private var error: String?
    var body: some View {
        NavigationStack {
            Form {
                Section(NBTInventory.slotName(item.slot)) {
                    TextField("Item-ID", text: $itemID).autocorrectionDisabled().textInputAutocapitalization(.never).font(.body.monospaced())
                    Stepper("Anzahl: \(count)", value: $count, in: 1...99)
                }
                Section { Text("Beim Ändern der ID bleiben Komponenten erhalten. Unpassende Komponenten entfernt Minecraft beim Laden.").font(.footnote).foregroundStyle(.secondary) }
            }.panelScreen().navigationTitle("Item").navigationBarTitleDisplayMode(.inline).errorAlert($error)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Abbrechen") { dismiss() } }
                    ToolbarItem(placement: .confirmationAction) { Button("Übernehmen") { save() } }
                }
                .onAppear { count = item.count; itemID = item.itemID }
        }
    }
    func save() {
        let clean = itemID.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard clean.range(of: "^([a-z0-9_.-]+:)?[a-z0-9_./-]+$", options: .regularExpression) != nil else { error = "Ungültige Item-ID."; return }
        let full = clean.contains(":") ? clean : "minecraft:" + clean
        do {
            try model.mutate { root in
                if count != item.count { try NBTInventory.setCount(&root, item: item.id, count: count) }
                if full != item.itemID, let idNode = root.find(item.id)?.child("id") { try NBTEdit.setValue(&root, idNode.id, full) }
            }
            dismiss()
        } catch { self.error = error.localizedDescription }
    }
}

struct NBTAddItemView: View {
    @ObservedObject var model: NBTModel
    let field: String
    @Environment(\.dismiss) private var dismiss
    @State private var itemID = "minecraft:"
    @State private var count = 1
    @State private var slot = 0
    @State private var error: String?
    var body: some View {
        let free = NBTInventory.freeSlots(model.root?.child(field), ender: field == "EnderItems")
        NavigationStack {
            Form {
                Section("Item") {
                    TextField("Item-ID, z. B. minecraft:diamond", text: $itemID).autocorrectionDisabled().textInputAutocapitalization(.never).font(.body.monospaced())
                    Stepper("Anzahl: \(count)", value: $count, in: 1...99)
                    Picker("Slot", selection: $slot) { ForEach(free, id: \.self) { Text(field == "EnderItems" ? "Fach \($0 + 1)" : NBTInventory.slotName($0)).tag($0) } }
                }
                if free.isEmpty { Text("Kein freier Slot.").foregroundStyle(.orange) }
            }.panelScreen().navigationTitle("Item hinzufügen").navigationBarTitleDisplayMode(.inline).errorAlert($error)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Abbrechen") { dismiss() } }
                    ToolbarItem(placement: .confirmationAction) { Button("Hinzufügen") { save() }.disabled(free.isEmpty) }
                }
                .onAppear { slot = free.first ?? 0 }
        }
    }
    func save() {
        guard let root = model.root, let list = root.child(field) else { return }
        do {
            let item = try NBTInventory.makeItem(id: itemID, count: count, slot: slot, modern: NBTInventory.modernItems(root))
            try model.mutate { try NBTEdit.insert(&$0, into: list.id, item) }
            dismiss()
        } catch { self.error = error.localizedDescription }
    }
}

struct NBTBranch: View {
    @ObservedObject var model: NBTModel
    let nodeID: UUID
    let title: String
    @State private var search = ""
    @State private var limit = 100
    @State private var adding = false
    var node: NBTNode? { model.root?.find(nodeID) }
    var body: some View {
        List {
            if let node {
                if let path = model.root?.path(to: nodeID), !path.isEmpty { Text(path.joined(separator: " › ")).font(.caption.monospaced()).foregroundStyle(.secondary) }
                if !search.isEmpty && nodeID == model.root?.id {
                    let hits = model.root.map { NBTSearch.run($0, query: search) } ?? []
                    Section("Treffer in der ganzen Datei (\(hits.count))") {
                        ForEach(hits) { hit in NBTHitRow(model: model, hit: hit) }
                    }
                } else {
                    let rows = Array(node.children.enumerated()).filter { search.isEmpty || $0.element.name.localizedCaseInsensitiveContains(search) || (!$0.element.container && $0.element.text.localizedCaseInsensitiveContains(search)) }
                    ForEach(Array(rows.prefix(limit)), id: \.element.id) { index, child in
                        NBTEntry(model: model, node: child, title: child.name.isEmpty ? "[\(index)]" : child.name, parentID: node.id, parentType: node.type)
                    }
                    .onMove(perform: node.type == 9 && search.isEmpty ? move : nil)
                    if limit < rows.count { Button("Weitere 100 Einträge") { limit += 100 } }
                    if node.children.isEmpty { Text("Leer").foregroundStyle(.secondary) }
                }
            }
        }.panelScreen().navigationTitle(title).navigationBarTitleDisplayMode(.inline)
            .searchable(text: $search, prompt: nodeID == model.root?.id ? "Ganze Datei durchsuchen" : "Feld oder Wert suchen")
            .toolbar { Button("Feld hinzufügen", systemImage: "plus") { adding = true }.disabled(node == nil) }
            .sheet(isPresented: $adding) { if let node { NBTAddField(model: model, parent: node) } }
    }
    func move(_ from: IndexSet, _ to: Int) {
        do { try model.mutate { NBTEdit.move(&$0, in: nodeID, from: from, to: to) } } catch { model.error = error.localizedDescription }
    }
}

struct NBTHitRow: View {
    @ObservedObject var model: NBTModel
    let hit: NBTSearch.Hit
    var body: some View {
        if let node = model.root?.find(hit.id) {
            NBTEntry(model: model, node: node, title: hit.path.joined(separator: " › "), parentID: nil, parentType: 0)
        }
    }
}

struct NBTEntry: View {
    @ObservedObject var model: NBTModel
    let node: NBTNode
    let title: String
    let parentID: UUID?
    let parentType: UInt8
    @State private var edit = false
    @State private var rename = false
    @State private var newName = ""
    var body: some View {
        Group {
            if node.container { NavigationLink { NBTBranch(model: model, nodeID: node.id, title: title) } label: { row } }
            else { Button { edit = true } label: { row }.buttonStyle(.plain).disabled(model.busy || node.scalar.count > 100000) }
        }
        .swipeActions(edge: .trailing) {
            if parentID != nil {
                Button("Löschen", role: .destructive) { change { try NBTEdit.remove(&$0, node.id) } }
                Button("Duplizieren") { change { _ = try NBTEdit.duplicate(&$0, node.id) } }.tint(.blue)
            }
        }
        .swipeActions(edge: .leading) { if parentType == 10 { Button("Umbenennen") { newName = node.name; rename = true }.tint(.orange) } }
        .contextMenu {
            if !node.container { Button("Bearbeiten", systemImage: "pencil") { edit = true } }
            if parentType == 10 { Button("Umbenennen", systemImage: "character.cursor.ibeam") { newName = node.name; rename = true } }
            if parentID != nil {
                Button("Duplizieren", systemImage: "plus.square.on.square") { change { _ = try NBTEdit.duplicate(&$0, node.id) } }
                Button("Löschen", systemImage: "trash", role: .destructive) { change { try NBTEdit.remove(&$0, node.id) } }
            }
            Button("Wert kopieren", systemImage: "doc.on.doc") { UIPasteboard.general.string = node.container ? title : node.text }
        }
        .sheet(isPresented: $edit) { NBTScalarEditor(model: model, node: node, title: title) }
        .alert("Feld umbenennen", isPresented: $rename) {
            TextField("Name", text: $newName).autocorrectionDisabled().textInputAutocapitalization(.never)
            Button("Abbrechen", role: .cancel) {}
            Button("Umbenennen") { change { try NBTEdit.rename(&$0, node.id, to: newName) } }
        }
    }
    func change(_ action: (inout NBTNode) throws -> Void) { do { try model.mutate(action) } catch { model.error = error.localizedDescription } }
    var row: some View {
        HStack {
            Image(systemName: node.container ? "folder" : "slider.horizontal.3").foregroundStyle(Color.panelAccent)
            VStack(alignment: .leading, spacing: 4) { Text(title).font(.headline); Text(detail).font(.caption.monospaced()).foregroundStyle(.secondary).lineLimit(2) }
        }
    }
    var detail: String {
        if node.container { return "\(node.typeName) · \(node.children.count) Einträge" }
        if node.scalar.count > 4096 { return "\(node.typeName) · \(bytes(Double(node.scalar.count)))" }
        return "\(node.typeName) · \(node.text)"
    }
}

struct NBTAddField: View {
    @ObservedObject var model: NBTModel
    let parent: NBTNode
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var type: UInt8 = 8
    @State private var listType: UInt8 = 8
    @State private var value = ""
    @State private var error: String?
    var fixedType: UInt8? { parent.type == 9 && !parent.children.isEmpty ? parent.listType : nil }
    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if parent.type == 10 { TextField("Feldname", text: $name).autocorrectionDisabled().textInputAutocapitalization(.never).font(.body.monospaced()) }
                    if let fixed = fixedType { LabeledContent("Datentyp", value: NBTNode(type: fixed, name: "").typeName) }
                    else { Picker("Datentyp", selection: $type) { ForEach(NBTNode.typeNames, id: \.0) { Text($0.1).tag($0.0) } } }
                    if (fixedType ?? type) == 9 { Picker("Listen-Elementtyp", selection: $listType) { ForEach(NBTNode.typeNames, id: \.0) { Text($0.1).tag($0.0) } } }
                    if ![9, 10].contains(fixedType ?? type) { TextField("Wert", text: $value).autocorrectionDisabled().textInputAutocapitalization(.never).font(.body.monospaced()) }
                }
                Section { Text(parent.type == 9 ? "Neuer Eintrag am Ende der Liste." : "Neues Feld in „\(parent.name.isEmpty ? "Wurzel" : parent.name)“. Zahlen mit Punkt, Arrays kommagetrennt.").font(.footnote).foregroundStyle(.secondary) }
            }.panelScreen().navigationTitle("Feld hinzufügen").navigationBarTitleDisplayMode(.inline).errorAlert($error)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Abbrechen") { dismiss() } }
                    ToolbarItem(placement: .confirmationAction) { Button("Hinzufügen") { save() } }
                }
        }
    }
    func save() {
        let kind = fixedType ?? type
        var node = NBTNode.make(type: kind, name: name, listType: kind == 9 ? listType : 0)
        do {
            if ![9, 10].contains(kind) && !value.isEmpty { try node.setText(value) }
            let created = node
            try model.mutate { try NBTEdit.insert(&$0, into: parent.id, created) }
            dismiss()
        } catch { self.error = error.localizedDescription }
    }
}

@MainActor final class PlayerNameCache: ObservableObject {
    static let shared = PlayerNameCache()
    @Published private var values: [String: [String: String]] = [:]
    private var attempted: [String: Date] = [:]
    func key(_ api: PanelAPI, _ server: Server) -> String { api.base.absoluteString + "|" + server.id }
    func name(_ api: PanelAPI, _ server: Server, filename: String) -> String? { values[key(api, server)]?[filename.replacingOccurrences(of: ".dat", with: "").lowercased()] }
    func load(_ api: PanelAPI, _ server: Server) async {
        let k = key(api, server); if let date = attempted[k], Date().timeIntervalSince(date) < 60 { return }; attempted[k] = Date()
        guard let data = try? await api.fileData(server: server.id, path: "/usercache.json", limit: 4 * 1024 * 1024), let json = try? JSONDecoder().decode(JSON.self, from: data) else { return }
        var result: [String: String] = [:]
        for row in json.array { let id = row["uuid"].string.lowercased(), name = row["name"].string; if !id.isEmpty && !name.isEmpty { result[id] = name } }; values[k] = result
    }
}

struct NBTScalarEditor: View {
    @ObservedObject var model: NBTModel
    let node: NBTNode
    let title: String
    @Environment(\.dismiss) private var dismiss
    @State private var value: String
    @State private var error: String?
    init(model: NBTModel, node: NBTNode, title: String) { self.model = model; self.node = node; self.title = title; _value = State(initialValue: node.text) }
    var flag: Bool { node.type == 1 && ["Invulnerable", "OnGround", "FallFlying", "mayfly", "flying", "invulnerable", "instabuild", "mayBuild", "keepLevel", "seenCredits"].contains(node.name) }
    var body: some View {
        NavigationStack {
            Form {
                Section { LabeledContent("Datentyp", value: node.typeName); Text("Änderungen bleiben zunächst im lokalen Entwurf und lassen sich rückgängig machen. Ganzzahlbreite und übrige NBT-Felder bleiben erhalten.").font(.footnote).foregroundStyle(.secondary) }
                Section("Wert") {
                    if flag { Toggle(title, isOn: Binding(get: { (Int(value) ?? 0) != 0 }, set: { value = $0 ? "1" : "0" })) }
                    else if node.name == "playerGameType" {
                        Picker("Spielmodus", selection: $value) { Text("Überleben").tag("0"); Text("Kreativ").tag("1"); Text("Abenteuer").tag("2"); Text("Zuschauer").tag("3"); if !["0", "1", "2", "3"].contains(value) { Text(value).tag(value) } }
                    } else if (1...6).contains(node.type) {
                        TextField("Zahl", text: $value).keyboardType(.numbersAndPunctuation).font(.body.monospaced()).autocorrectionDisabled()
                        if (1...4).contains(node.type) { Stepper("Um 1 ändern", onIncrement: { step(1) }, onDecrement: { step(-1) }) }
                    }
                    else { TextEditor(text: $value).font(.body.monospaced()).frame(minHeight: 180).autocorrectionDisabled().textInputAutocapitalization(.never) }
                    if node.name == "Health" {
                        Slider(value: Binding(get: { Double(value) ?? 0 }, set: { value = String($0) }), in: 0...max(40, Double(value) ?? 20), step: 0.5)
                        Label("\(((Double(value) ?? 0) / 2).formatted(.number.precision(.fractionLength(2)))) Herzen", systemImage: "heart.fill").foregroundStyle(.red)
                    }
                }
                Section { Text("Dezimalzahlen mit Punkt eingeben. Arrays verwenden kommaseparierte Ganzzahlen. UUID, DataVersion und Inventardaten nur gezielt ändern.").font(.caption).foregroundStyle(.secondary) }
            }.panelScreen().navigationTitle(title).navigationBarTitleDisplayMode(.inline).errorAlert($error)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Abbrechen") { dismiss() } }; ToolbarItem(placement: .confirmationAction) { Button("Übernehmen") { do { try model.update(node.id, value.replacingOccurrences(of: ",", with: node.type == 5 || node.type == 6 ? "." : ",")); dismiss() } catch { self.error = error.localizedDescription } } } }
        }
    }
    func step(_ delta: Int64) { if let current = Int64(value.trimmingCharacters(in: .whitespaces)) { value = String(current + delta) } }
}
