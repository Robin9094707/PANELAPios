import SwiftUI

/// 6.0.0: connection, channels and messages of the Discord bot.
struct SuiteDiscordBotView: View {
    let suite: SuiteAPI
    @StateObject private var loader: SuiteCenterLoader
    @State private var changes: [String: JSON] = [:]
    @State private var connection = false
    init(suite: SuiteAPI) { self.suite = suite; _loader = StateObject(wrappedValue: SuiteCenterLoader(suite, "discord-bot")) }
    private var data: JSON { loader.data }
    private var groups: [String] { var result: [String] = []; for row in data["fields"].array where !result.contains(row["group"].string) { result.append(row["group"].string) }; return result }
    var body: some View {
        Form {
            if loader.loaded {
                statusSection
                if loader.manage {
                    actionSection
                    ForEach(groups, id: \.self) { group in
                        Section(group) { ForEach(data["fields"].array.filter { $0["group"].string == group }, id: \.["key"].string) { row in field(row) } }
                    }
                }
                if suite.can("data.discord-channels") { Section { NavigationLink { SuiteDiscordView(suite: suite) } label: { Label("Alle Kanäle & Zuordnungen", systemImage: "number") } } }
            }
        }
        .suiteCenterPage(loader, "Discord-Bot")
        .toolbar {
            if !changes.isEmpty {
                ToolbarItem(placement: .cancellationAction) { Button("Verwerfen") { changes = [:] } }
                ToolbarItem(placement: .confirmationAction) { Button("Speichern") { Task { if await loader.post(["operation": .string("save"), "values": .object(changes)]) != nil { changes = [:] } } }.disabled(loader.busy) }
            }
        }
        .navigationBarBackButtonHidden(!changes.isEmpty)
        .task { if !loader.loaded { await loader.load() } }
        .sheet(isPresented: $connection) { SuiteDiscordConnection(guild: data["guildId"].string) { await loader.post($0) != nil } }
    }
    private var statusSection: some View {
        let online = data["connected"].bool, on = data["enabled"].bool
        return Section {
            HStack(spacing: 12) {
                SuiteRowIcon(symbol: "bubble.left.and.bubble.right.fill", tint: online ? .green : on ? .red : .gray)
                VStack(alignment: .leading) { Text(data["name"].string.isEmpty ? "Discord-Bot" : data["name"].string).font(.headline); Text(online ? "Verbunden" : on ? "Nicht verbunden" : "Ausgeschaltet").font(.caption).foregroundStyle(.secondary) }
            }
            let problem = data["error"].string.isEmpty ? data["discordError"].string : data["error"].string
            if !problem.isEmpty { Label(problem, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.orange) }
            LabeledContent("Befehle seit Start", value: String(data["interactions"].whole))
            if data["interactionFailures"].whole > 0 { LabeledContent("Fehlgeschlagen", value: String(data["interactionFailures"].whole)) }
            if data["lastCommandSync"].double > 1 { LabeledContent("Befehle synchronisiert", value: SuiteBanText.date(data["lastCommandSync"].double)) }
        }
    }
    private var actionSection: some View {
        Section("Steuern") {
            Button(data["enabled"].bool ? "Bot ausschalten" : "Bot einschalten", systemImage: "power") { run("enable", ["enabled": .bool(!data["enabled"].bool)]) }
            Button("Neu verbinden", systemImage: "arrow.clockwise") { run("reconnect") }
            Button("Befehle synchronisieren", systemImage: "slash.circle") { run("commands") }
            Button("Statusnachricht neu senden", systemImage: "text.bubble") { run("status-message") }
            Menu { ForEach(data["channels"].array, id: \.["id"].string) { row in Button("#" + row["name"].string) { run("test", ["channel": row["id"]]) } } } label: { Label("Kanal testen", systemImage: "paperplane") }
            if data["owner"].bool { Button("Token & Discord-Server", systemImage: "key.fill") { connection = true } }
        }
    }
    private func run(_ operation: String, _ extra: [String: JSON] = [:]) {
        Task { await loader.post(extra.merging(["operation": .string(operation)]) { _, new in new }) }
    }
    private func value(_ row: JSON) -> JSON { changes[row["key"].string] ?? row["value"] }
    private func change(_ row: JSON, _ new: JSON) {
        let key = row["key"].string
        if new == row["value"] { changes.removeValue(forKey: key) } else { changes[key] = new }
    }
    @ViewBuilder private func field(_ row: JSON) -> some View {
        let title = row["title"].string
        VStack(alignment: .leading, spacing: 4) {
            switch row["kind"].string {
            case "bool": Toggle(title, isOn: Binding(get: { value(row).bool }, set: { change(row, .bool($0)) }))
            case "channel":
                Picker(title, selection: Binding(get: { value(row).string }, set: { change(row, .string($0)) })) {
                    Text("Aus").tag("")
                    ForEach(channelOptions(value(row).string), id: \.["id"].string) { Text("#" + $0["name"].string).tag($0["id"].string) }
                }
            case "roles", "channels":
                let options = row["kind"].string == "roles" ? data["roles"].array : data["channels"].array
                Menu { ForEach(options, id: \.["id"].string) { option in
                    Toggle(option["name"].string, isOn: Binding(get: { value(row).strings.contains(option["id"].string) }, set: { on in
                        var ids = value(row).strings.filter { $0 != option["id"].string }; if on { ids.append(option["id"].string) }
                        change(row, .array(ids.map(JSON.string)))
                    }))
                } } label: { LabeledContent(title, value: "\(value(row).array.count) gewählt") }
            case "number":
                LabeledContent(title) { TextField(title, value: Binding(get: { value(row).whole }, set: { change(row, .number(Double(min(max($0, row["min"].whole), row["max"].whole)))) }), format: .number.grouping(.never)).multilineTextAlignment(.trailing).keyboardType(.numberPad) }
            default:
                Text(title).font(.caption).foregroundStyle(.secondary)
                TextField(title, text: Binding(get: { value(row).string }, set: { change(row, .string($0)) }), axis: .vertical).lineLimit(1...4)
            }
            if !row["help"].string.isEmpty { Text(row["help"].string).font(.caption).foregroundStyle(.secondary) }
        }
    }
    private func channelOptions(_ current: String) -> [JSON] {
        let known = data["channels"].array
        guard !current.isEmpty, !known.contains(where: { $0["id"].string == current }) else { return known }
        return known + [.object(["id": .string(current), "name": .string(current)])]
    }
}

struct SuiteDiscordConnection: View {
    @State var guild: String
    let send: ([String: JSON]) async -> Bool
    @State private var token = ""
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            Form {
                Section { SecureField("Neuer Bot-Token", text: $token) } footer: { Text("Leer lassen, um den vorhandenen Token zu behalten. Er wird nur gespeichert und nie wieder angezeigt.") }
                Section { TextField("Discord-Server-ID", text: $guild).keyboardType(.numberPad) }
            }.panelScreen().navigationTitle("Verbindung").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Abbrechen") { dismiss() } }
                    ToolbarItem(placement: .confirmationAction) { Button("Speichern") { Task { if await send(["operation": .string("connection"), "token": .string(token), "guild": .string(guild)]) { dismiss() } } } }
                }
        }
    }
}
