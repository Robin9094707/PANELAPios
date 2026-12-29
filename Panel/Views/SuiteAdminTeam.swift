import SwiftUI

/// 6.0.0: every admin with Minecraft, Discord and panel account in one place.
struct SuiteAdminTeamView: View {
    let suite: SuiteAPI
    @StateObject private var loader: SuiteCenterLoader
    @State private var selected: SuiteReplyItem?
    @State private var adding = false
    @State private var link: SuiteReplyItem?
    init(suite: SuiteAPI) { self.suite = suite; _loader = StateObject(wrappedValue: SuiteCenterLoader(suite, "admin-team")) }
    private var data: JSON { loader.data }

    var body: some View {
        List {
            if loader.loaded {
                if loader.manage { ruleSection }
                Section {
                    ForEach(Array(data["items"].array.enumerated()), id: \.offset) { _, row in
                        Button { selected = SuiteReplyItem(value: row) } label: { SuiteAdminTeamRow(row: row) }.buttonStyle(.plain).disabled(!loader.manage)
                    }
                } header: { Text(data["incomplete"].whole > 0 ? "\(data["incomplete"].whole) unvollständig" : "Team vollständig") } footer: { Text("Unvollständige Zugänge behalten Rolle und Rechte. Sie pausieren, bis alles verknüpft ist.") }
                if suite.features.contains("admin-roles-v3") && suite.can("data.management") {
                    Section { NavigationLink { SuiteAdminDirectory(suite: suite) } label: { Label("Rollen & Einzelrechte im Spiel", systemImage: "slider.horizontal.3") } }
                }
            }
        }
        .suiteCenterPage(loader, "Admin-Team")
        .toolbar { if loader.manage { ToolbarItem(placement: .primaryAction) { Button("Admin hinzufügen", systemImage: "person.badge.plus") { adding = true } } } }
        .task { await loader.load() }
        .sheet(item: $selected) { item in SuiteAdminTeamEditor(suite: suite, row: item.value, data: data) { body in await send(body) } }
        .sheet(isPresented: $adding) { SuiteAdminTeamAdd(suite: suite, data: data) { body in await send(body) } }
        .sheet(item: $link) { SuiteSetupLinkSheet(reply: $0.value) }
    }
    private var ruleSection: some View {
        Section {
            Toggle("Verknüpfung ist Pflicht", isOn: Binding(get: { data["enforce"].bool }, set: { value in Task { await loader.post(["operation": .string("settings"), "enforce": .bool(value)]) } }))
            Picker("Standard für neue Admins", selection: Binding(get: { data["defaultMode"].string }, set: { value in Task { await loader.post(["operation": .string("settings"), "defaultMode": .string(value)]) } })) {
                ForEach(data["modes"].array, id: \.["id"].string) { Text($0["title"].string).tag($0["id"].string) }
            }
            if !data["discordAvailable"].bool { Label("Der Discord-Bot ist aus. Discord wird gerade nicht verlangt.", systemImage: "info.circle").font(.callout).foregroundStyle(.secondary) }
        } header: { Text("Vorgabe") }
    }
    /// Closes the sheet on success and shows a new setup link right after it.
    private func send(_ body: [String: JSON]) async -> Bool {
        guard let reply = await loader.post(body) else { return false }
        if !reply["setupLink"].string.isEmpty { Task { try? await Task.sleep(for: .milliseconds(600)); link = SuiteReplyItem(value: reply) } }
        return true
    }
}

struct SuiteAdminTeamRow: View {
    let row: JSON
    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            SuiteRowIcon(symbol: row["exempt"].bool ? "crown.fill" : "person.fill", tint: row["exempt"].bool ? .orange : .panelAccent)
            VStack(alignment: .leading, spacing: 5) {
                HStack { Text(row["name"].string).font(.headline); if row["online"].bool { Circle().fill(.green).frame(width: 8, height: 8).accessibilityLabel("Im Spiel") } }
                Text([row["roleTitle"].string, row["username"].string.isEmpty ? "" : "Panel: " + row["username"].string].filter { !$0.isEmpty }.joined(separator: " · ")).font(.caption).foregroundStyle(.secondary)
                HStack(spacing: 6) { linked("Minecraft", row["minecraft"]); linked("Discord", row["discord"]); linked("Panel", row["username"]) }
                if !row["exempt"].bool && !row["missing"].array.isEmpty { Text("Pausiert: " + row["missing"].strings.joined(separator: ", ") + " fehlt").font(.caption).foregroundStyle(.orange) }
            }
            Spacer(minLength: 0); Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
        }.contentShape(Rectangle()).padding(.vertical, 2)
    }
    private func linked(_ title: String, _ value: JSON) -> some View {
        let done = !value.string.isEmpty
        return SuiteChip(text: title, tint: done ? .green : .secondary, symbol: done ? "checkmark" : "xmark")
    }
}

struct SuiteAdminTeamEditor: View {
    let suite: SuiteAPI
    let row: JSON
    let data: JSON
    let send: ([String: JSON]) async -> Bool
    @Environment(\.dismiss) private var dismiss
    @State private var mode = ""
    @State private var role = "NONE"
    @State private var player = ""
    @State private var discord = ""
    @State private var username = ""
    @State private var preset = "support"
    @State private var busy = false
    private var hasMinecraft: Bool { !row["minecraft"].string.isEmpty }
    private var hasPanel: Bool { !row["username"].string.isEmpty }
    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if row["exempt"].bool { Label(row["owner"].bool ? "Hauptadmin, immer freigeschaltet" : "Server-Operator, immer freigeschaltet", systemImage: "crown.fill").foregroundStyle(.orange) }
                    else if row["missing"].array.isEmpty { Label("Alles verknüpft", systemImage: "checkmark.seal.fill").foregroundStyle(.green) }
                    else { Label("Fehlt noch: " + row["missing"].strings.joined(separator: ", "), systemImage: "pause.circle.fill").foregroundStyle(.orange) }
                }
                if !row["exempt"].bool {
                    Section {
                        Picker("Zugang", selection: $mode) { Text("Vorgabe").tag(""); ForEach(data["modes"].array, id: \.["id"].string) { Text($0["title"].string).tag($0["id"].string) } }
                        button("Zugang speichern", "checkmark.circle", ["operation": .string("mode"), "mode": .string(mode)])
                    } footer: { Text(explain) }
                    if hasMinecraft {
                        Section { SuiteAdminRolePicker(data: data, role: $role, none: true); button("Rolle speichern", "checkmark.circle", ["operation": .string("role"), "role": .string(role)]) }
                    }
                }
                if hasPanel { Section { SuiteLivePlayerField(suite: suite, title: "Minecraft-Name oder UUID", text: $player); button("Minecraft verknüpfen", "cube.fill", ["operation": .string("minecraft"), "player": .string(player)]) } header: { Text("Minecraft") } }
                if hasMinecraft {
                    Section { TextField("Discord-Benutzer-ID", text: $discord).keyboardType(.numberPad); button(discord.isEmpty ? "Discord trennen" : "Discord verknüpfen", "link", ["operation": .string("discord"), "discord": .string(discord)]) } header: { Text("Discord") } footer: { Text("In Discord den Entwicklermodus einschalten, die Person gedrückt halten und „ID kopieren“ wählen.") }
                }
                if hasPanel { Section("Panel-Konto") { LabeledContent("Benutzername", value: row["username"].string); button("Neuen Setup-Link erstellen", "link.badge.plus", ["operation": .string("setup-link")]) } }
                else {
                    Section {
                        TextField("Benutzername", text: $username).textInputAutocapitalization(.never).autocorrectionDisabled()
                        Picker("Rechte-Vorlage", selection: $preset) { ForEach(data["presets"].array, id: \.["id"].string) { Text($0["title"].string).tag($0["id"].string) } }
                        button("Konto verbinden", "person.crop.circle.badge.plus", ["operation": .string("panel-user"), "newUser": .string(username), "preset": .string(preset)])
                    } header: { Text("Panel-Konto") } footer: { Text("Ein vorhandener Name wird zugeordnet, ein neuer angelegt. Danach erhältst du einen einmaligen Setup-Link.") }
                }
            }.disabled(busy).panelScreen().navigationTitle(row["name"].string).navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { if busy { ProgressView() } else { Button("Fertig") { dismiss() } } } }
                .onAppear {
                    mode = row["mode"].string == data["defaultMode"].string ? "" : row["mode"].string
                    role = row["role"].string.isEmpty ? "NONE" : row["role"].string
                    player = row["minecraftName"].string; discord = row["discord"].string
                }
        }
    }
    private var explain: String {
        let id = mode.isEmpty ? data["defaultMode"].string : mode
        return data["modes"].array.first { $0["id"].string == id }?["explain"].string ?? ""
    }
    private func button(_ title: String, _ symbol: String, _ body: [String: JSON]) -> some View {
        Button(title, systemImage: symbol) {
            busy = true
            Task {
                var full = body; full["minecraft"] = row["minecraft"]; full["username"] = row["username"]
                let done = await send(full); busy = false
                if done { dismiss() }
            }
        }
    }
}

struct SuiteAdminRolePicker: View {
    let data: JSON
    @Binding var role: String
    var none = false
    var body: some View {
        Picker("Rolle im Spiel", selection: $role) {
            if none { Text("Keine Rolle").tag("NONE") }
            ForEach(data["roles"].array.filter { $0["id"].string != "NONE" }, id: \.["id"].string) { Text($0["name"].string).tag($0["id"].string) }
        }
    }
}

struct SuiteAdminTeamAdd: View {
    let suite: SuiteAPI
    let data: JSON
    let send: ([String: JSON]) async -> Bool
    @Environment(\.dismiss) private var dismiss
    @State private var player = ""
    @State private var discord = ""
    @State private var username = ""
    @State private var role = "SUPPORT"
    @State private var mode = ""
    @State private var preset = "support"
    @State private var busy = false
    var body: some View {
        NavigationStack {
            Form {
                Section { SuiteLivePlayerField(suite: suite, title: "Minecraft-Name oder UUID", text: $player); SuiteAdminRolePicker(data: data, role: $role) } footer: { Text("Die Person muss den Server schon einmal besucht haben.") }
                Section { Picker("Zugang", selection: $mode) { ForEach(data["modes"].array, id: \.["id"].string) { Text($0["title"].string).tag($0["id"].string) } } } footer: { Text(data["modes"].array.first { $0["id"].string == mode }?["explain"].string ?? "") }
                Section("Discord (optional)") { TextField("Discord-Benutzer-ID", text: $discord).keyboardType(.numberPad) }
                Section("Panel-Konto (optional)") {
                    TextField("Benutzername", text: $username).textInputAutocapitalization(.never).autocorrectionDisabled()
                    Picker("Rechte-Vorlage", selection: $preset) { ForEach(data["presets"].array, id: \.["id"].string) { Text($0["title"].string).tag($0["id"].string) } }
                }
            }.disabled(busy).panelScreen().navigationTitle("Admin hinzufügen").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Abbrechen") { dismiss() } }
                    ToolbarItem(placement: .confirmationAction) { Button("Hinzufügen") { Task { await add() } }.disabled(player.trimmingCharacters(in: .whitespaces).isEmpty || busy) }
                }
                .onAppear { mode = data["defaultMode"].string }
        }
    }
    private func add() async {
        busy = true; defer { busy = false }
        let body: [String: JSON] = ["operation": .string("add"), "minecraft": .string(player.trimmingCharacters(in: .whitespaces)), "role": .string(role), "mode": .string(mode),
                                    "discord": .string(discord), "newUser": .string(username), "preset": .string(preset)]
        if await send(body) { dismiss() }
    }
}
