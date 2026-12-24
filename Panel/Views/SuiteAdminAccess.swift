import SwiftUI

struct SuiteAdminAccessView: View {
    let suite: SuiteAPI
    @State private var inviting = false
    @State private var accountSearch = ""
    @State private var attentionOnly = false
    @State private var review: JSON?
    @State private var own: JSON = .null
    @State private var data: JSON = .null
    @State private var code = ""
    @State private var playerName = ""
    @State private var error: String?
    @State private var busy = false

    var body: some View {
        List {
            if data["canRecruit"].bool {
                Button { inviting = true } label: {
                    Label("Admin hinzufügen", systemImage: "person.badge.plus").frame(maxWidth: .infinity)
                }.buttonStyle(.glassProminent).controlSize(.large).listRowBackground(Color.clear)
            }
            if own != .null {
                Section("Mein Panel-Konto") {
                    LabeledContent("Benutzer", value: own["username"].string)
                    AdminAccessStatus(row: own)
                    if own["minecraft"].string.isEmpty && own["pausedUntil"].double == 0 {
                        TextField("Minecraft-Spielername", text: $playerName).textInputAutocapitalization(.never).autocorrectionDisabled()
                        Button("Minecraft verknüpfen", systemImage: "link") { Task { await issue() } }.disabled(busy || playerName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        if !code.isEmpty {
                            Text("Führe den Einmalbefehl innerhalb von fünf Minuten mit deinem Minecraft-Konto aus.").font(.footnote)
                            Button("Einmalbefehl kopieren", systemImage: "doc.on.doc") { Clipboard.copy(code) }
                            Text(code).font(.caption.monospaced()).textSelection(.enabled)
                        }
                    } else if !own["minecraft"].string.isEmpty && own["discord"].string.isEmpty {
                        Text("Für Discord: /link in Discord und danach /link mit dem Code in Minecraft ausführen.").font(.footnote)
                    }
                    Button("Status neu laden", systemImage: "arrow.clockwise") { Task { await load() } }.disabled(busy)
                }
            }
            if data["owner"].bool && !data["passwordRequests"].array.isEmpty {
                Section("Passwortanfragen · Minecraft") {
                    ForEach(data["passwordRequests"].array, id: \.["id"].string) { request in
                        DisclosureGroup(request["name"].string) {
                            Text(request["target"].string).font(.caption.monospaced()).textSelection(.enabled)
                            LabeledContent("IP", value: request["ip"].string)
                            Text(Date(timeIntervalSince1970: request["created"].double / 1000), style: .relative)
                            Text(verbatim: request["note"].string)
                            Button("Anfrage prüfen", systemImage: "person.badge.key.fill") { review = request }
                                .buttonStyle(.glass).disabled(busy)
                        }
                    }
                }
            }
            if !data["items"].array.isEmpty {
                Toggle("Nur Konten mit Handlungsbedarf", isOn: $attentionOnly)
                Section(data["owner"].bool ? "Panel-Konten" : "Zugewiesene Admins") {
                    ForEach(filteredAccounts, id: \.["username"].string) { row in
                        NavigationLink {
                            SuiteAdminAccessEditor(suite: suite, row: row, data: data) { await load() }
                        } label: {
                            TeamAccountLabel(row: row)
                        }
                    }
                }
            }
            if busy && own == .null { ProgressView("Konten laden …") }
        }
        .panelScreen()
        .sheet(isPresented: $inviting) {
            TeamInvite(suite: suite, catalog: data["inviteCatalog"].array) { await load() }
        }
        .confirmationDialog("Identität unabhängig geprüft?", isPresented: Binding(get: { review != nil }, set: { if !$0 { review = nil } }), titleVisibility: .visible, presenting: review) { item in
            Button("Passwort freigeben", role: .destructive) { Task { await decide(item, approve: true) } }
            Button("Anfrage ablehnen") { Task { await decide(item, approve: false) } }
            Button("Abbrechen", role: .cancel) {}
        } message: { item in
            Text("Für " + item["name"].string + " wird das im Spiel gewählte Passwort aktiviert. IP und Hinweis allein reichen zur Identitätsprüfung nicht aus.")
        }
        .searchable(text: $accountSearch, prompt: "Konto, Minecraft oder Verwalter").navigationTitle("Admin-Zugänge")
        .task { await load() }
        .refreshable { await load() }
        .errorAlert($error)
    }

    private func load() async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        do {
            own = try await suite.request("admin-access/me")
            if !own["minecraft"].string.isEmpty { code = "" }
            if own["missing"].string.isEmpty && own["pausedUntil"].double == 0 {
                data = try await suite.request("admin-access")
            } else {
                data = .null
            }
        } catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }

    private var filteredAccounts: [JSON] {
        data["items"].array.filter { item in
            let needsReview = TeamAccess.needsReview(item)
            let terms = ["username","manager","minecraftName","minecraft"].map { item[$0].string }.joined(separator: " ")
            return (!attentionOnly || needsReview) && (accountSearch.isEmpty || terms.localizedStandardContains(accountSearch))
        }
    }

    private func decide(_ item: JSON, approve: Bool) async {
        guard !busy else { return }
        busy = true
        do {
            let op = approve ? "approve-password" : "deny-password"
            _ = try await suite.request("admin-access", method: "POST", body: .object(["operation": .string(op), "requestId": item["id"]]))
            Feedback.success()
        } catch { self.error = error.localizedDescription }
        busy = false
        await load()
    }

    private func issue() async {
        busy = true
        defer { busy = false }
        do {
            let result = try await suite.request("admin-access/me", method: "POST", body: .object(["operation": .string("issue-link"), "player": .string(playerName)]))
            code = result["command"].string
        } catch { self.error = error.localizedDescription }
    }
}

struct AdminAccessStateLabel: View {
    let row: JSON

    var body: some View {
        if !row["enabled"].bool {
            Label("Deaktiviert", systemImage: "lock.fill").foregroundStyle(.red)
        } else if row["pausedUntil"].double > 0 {
            let date = Date(timeIntervalSince1970: row["pausedUntil"].double / 1000)
            Label("Pausiert bis " + date.formatted(date: .abbreviated, time: .shortened), systemImage: "pause.circle").foregroundStyle(.orange)
        } else if !row["missing"].string.isEmpty {
            Label(row["missing"].string, systemImage: "link.badge.plus").foregroundStyle(.orange)
        } else {
            if row["mustChange"].bool { Label("Erstanmeldung offen", systemImage: "key").foregroundStyle(.orange) }
            else { Label("Aktiv", systemImage: "checkmark.circle").foregroundStyle(.green) }
        }
    }
}

private struct AdminAccessStatus: View {
    let row: JSON
    private var minecraft: String {
        if !row["minecraftName"].string.isEmpty { return row["minecraftName"].string }
        return row["minecraft"].string.isEmpty ? "Offen" : row["minecraft"].string
    }

    var body: some View {
        LabeledContent("Minecraft", value: minecraft)
        LabeledContent("Discord", value: row["discord"].string.isEmpty ? "Offen" : row["discord"].string)
        AdminAccessStateLabel(row: row)
    }
}

private struct SuiteAdminAccessEditor: View {
    let suite: SuiteAPI
    let data: JSON
    let refresh: () async -> Void
    @State private var row: JSON
    @State private var manager: String
    @State private var allowPause: Bool
    @State private var requireMinecraft: Bool
    @State private var requireDiscord: Bool
    @State private var onlyAssigned = false
    @State private var rightSearch = ""
    @State private var grants: Set<String>
    @State private var rights: Set<String>
    @State private var minecraft: String
    @State private var discord: String
    @State private var pauseDuration = "1h"
    private struct PasswordTarget: Identifiable {
        let id = UUID()
        let kind: String
        let grant: Bool
    }
    @State private var passwordTarget: PasswordTarget?
    @State private var passwordSaved = false
    @State private var confirmRecruit = false
    @State private var pendingAccess: String?
    @State private var busy = false
    @State private var error: String?

    init(suite: SuiteAPI, row: JSON, data: JSON, refresh: @escaping () async -> Void) {
        self.suite = suite
        self.data = data
        self.refresh = refresh
        _row = State(initialValue: row)
        _manager = State(initialValue: row["manager"].string)
        _allowPause = State(initialValue: row["delegatePause"].bool)
        _requireMinecraft = State(initialValue: row["requireMinecraft"].bool)
        _requireDiscord = State(initialValue: row["requireDiscord"].bool)
        _grants = State(initialValue: Set(row["grants"].array.map(\.string)))
        _rights = State(initialValue: Set(row["permissions"].array.map(\.string)))
        _minecraft = State(initialValue: row["minecraft"].string)
        _discord = State(initialValue: row["discord"].string)
    }

    private var owner: Bool { data["owner"].bool }
    private var managers: [JSON] {
        data["items"].array.filter { !$0["owner"].bool && $0["username"].string != row["username"].string }
    }
    private var catalog: [JSON] {
        let parent = managers.first { $0["username"].string == manager }
        let parentRights = Set(parent?["permissions"].array.map(\.string) ?? [])
        return data["catalog"].array.filter { parentRights.contains("*") || parentRights.contains($0["id"].string) }
    }

    var body: some View {
        Form {
            Section("Zugang") { AdminAccessStatus(row: row) }
            passwordSection
            if row["mayPromote"].bool {
                Section {
                    Toggle("Neue Admins hinzufügen", isOn: Binding(get: { row["canRecruit"].bool }, set: { _ in confirmRecruit = true }))
                        .confirmationDialog("Befugnis ändern?", isPresented: $confirmRecruit, titleVisibility: .visible) {
                            Button(row["canRecruit"].bool ? "Hinzufügen sperren" : "Hinzufügen erlauben") {
                                Task { await update("recruit", fields: ["enabled": .bool(!row["canRecruit"].bool)]) }
                            }
                        } message: { Text("Gilt für neue Panel-Konten. Bereits angelegte Konten bleiben bestehen.") }
                } footer: { Text("Neue Admins dürfen höchstens die eigenen freigegebenen Rechte erhalten.") }
            }
            if row["canPause"].bool { controls }
            if owner { links }
            if owner && !row["owner"].bool { policy }
            if !availableRights.isEmpty { delegatedRights }
        }
        .disabled(busy)
        .panelScreen()
        .navigationTitle(row["username"].string)
        .sheet(item: $passwordTarget, onDismiss: {
            if passwordSaved { passwordSaved = false; Task { await reloadPasswordState() } }
        }) { target in
            TeamPassword(suite: suite, row: row, kind: target.kind, grant: target.grant) { passwordSaved = true }
        }
        .errorAlert($error)
        .confirmationDialog("Zugang ändern?", isPresented: Binding(
            get: { pendingAccess != nil }, set: { if !$0 { pendingAccess = nil } }
        ), titleVisibility: .visible, presenting: pendingAccess) { operation in
            Button("Bestätigen", role: operation == "disable" ? .destructive : nil) {
                Task { await update(operation, fields: ["duration": .string(pauseDuration)]) }
            }
        }
    }

    @ViewBuilder private var passwordSection: some View {
        if row["passwordPanel"].bool || row["passwordGame"].bool || row["passwordDelegation"].bool {
            Section {
                if row["passwordPanel"].bool {
                    Button("Panel-Passwort verwalten", systemImage: "key.fill") { password("panel") }
                }
                if row["passwordGame"].bool {
                    Button("Minecraft-Passwort verwalten", systemImage: "gamecontroller") { password("minecraft") }
                    LabeledContent("Im Spiel", value: row["personalPassword"].bool ? "Persönlich" : "Serverpasswort")
                }
                if row["passwordDelegation"].bool {
                    DisclosureGroup("Freigaben für " + row["manager"].string) {
                        Button(row["grantPanel"].bool ? "Panel-Freigabe entziehen" : "Panel-Verwaltung erlauben") { password("panel", grant: true) }
                        if row["gameDelegable"].bool || row["grantGame"].bool {
                            Button(row["grantGame"].bool ? "Minecraft-Freigabe entziehen" : "Minecraft-Verwaltung erlauben") { password("minecraft", grant: true) }
                        }
                    }
                }
            } header: { Text("Passwörter") } footer: { Text("Bestehende Passwörter sind nicht auslesbar. Freigaben gelten nur für dieses Konto.") }
        }
    }

    private func password(_ kind: String, grant: Bool = false) {
        passwordTarget = PasswordTarget(kind: kind, grant: grant)
    }

    private func reloadPasswordState() async {
        busy = true
        defer { busy = false }
        do {
            let current = try await suite.request("admin-access")
            if let updated = current["items"].array.first(where: { $0["username"].string == row["username"].string }) { row = updated }
            await refresh()
        } catch { self.error = error.localizedDescription }
    }

    private var controls: some View {
        Section("App- und Web-Zugriff") {
            if row["pausedUntil"].double > 0 {
                Button("Pause aufheben") { pendingAccess = "resume" }
            } else {
                Picker("Pausendauer", selection: $pauseDuration) {
                    Text("15 Minuten").tag("15m")
                    Text("1 Stunde").tag("1h")
                    Text("1 Tag").tag("1d")
                }
                Button("Zugang pausieren", systemImage: "pause.circle") { pendingAccess = "pause" }
            }
            if owner {
                Button(row["enabled"].bool ? "Zugang deaktivieren" : "Zugang aktivieren",
                       role: row["enabled"].bool ? .destructive : nil) {
                    pendingAccess = row["enabled"].bool ? "disable" : "enable"
                }
            }
        }
    }

    private var links: some View {
        Section("Verknüpfungen") {
            TextField("Spielername oder Minecraft-UUID", text: $minecraft)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
            Button("Minecraft speichern") { Task { await update("minecraft", fields: ["minecraft": .string(minecraft)]) } }
                .disabled(minecraft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            if !row["minecraft"].string.isEmpty {
                Button("Minecraft trennen", role: .destructive) { Task { await update("minecraft", fields: ["minecraft": .string("")]) } }
                TextField("Discord-Benutzer-ID", text: $discord).keyboardType(.numberPad)
                Button("Discord speichern") { Task { await setDiscord(discord) } }.disabled(discord.isEmpty)
                if !row["discord"].string.isEmpty {
                    Button("Discord trennen", role: .destructive) { Task { await setDiscord("") } }
                }
            }
        }
    }

    private var policy: some View {
        Section("Vorgaben & Delegation") {
            Toggle("Minecraft-Verknüpfung erforderlich", isOn: $requireMinecraft)
            Toggle("Discord-Verknüpfung erforderlich", isOn: $requireDiscord)
            Picker("Verwaltet von", selection: $manager) {
                Text("Nur Hauptadmin").tag("")
                ForEach(managers, id: \.["username"].string) { item in
                    Text(item["username"].string).tag(item["username"].string)
                }
            }
            if !manager.isEmpty {
                Toggle("Vorübergehendes Pausieren erlauben", isOn: $allowPause)
                DisclosureGroup("Rechte zur Verwaltung freigeben") {
                    Toggle("Nur erteilte Freigaben", isOn: $onlyAssigned)
                    TextField("Freigaben suchen", text: $rightSearch)
                    ForEach(catalog.filter { (!onlyAssigned || grants.contains($0["id"].string)) && (rightSearch.isEmpty || ($0["title"].string + " " + $0["id"].string).localizedStandardContains(rightSearch)) }, id: \.["id"].string) { item in
                        Toggle(item["title"].string, isOn: selected(item["id"].string, in: $grants))
                    }
                }
            }
            Button("Vorgaben speichern") {
                let allowed = Set(catalog.map { $0["id"].string })
                let fields: [String: JSON] = [
                    "manager": .string(manager), "grants": .array(grants.intersection(allowed).sorted().map(JSON.string)),
                    "canPause": .bool(!manager.isEmpty && allowPause), "requireMinecraft": .bool(requireMinecraft), "requireDiscord": .bool(requireDiscord)
                ]
                Task { await update("policy", fields: fields) }
            }
        }
    }

    private var availableRights: [String] {
        row[owner ? "quickRights" : "editableRights"].array.map(\.string)
    }

    private var delegatedRights: some View {
        let available = availableRights
        let labels = Dictionary(data["rightLabels"].array.map { ($0["id"].string, TeamAccess.title($0)) }, uniquingKeysWith: { first, _ in first })
        let chosen = TeamAccess.selection(rights, scope: available)
        let visible = available.filter { id in
            (!onlyAssigned || rights.contains(id)) && (rightSearch.isEmpty || (id + " " + (labels[id] ?? "")).localizedStandardContains(rightSearch))
        }
        return Section {
            DisclosureGroup("Teamrechte · " + String(chosen.count) + " / " + String(available.count)) {
                Toggle("Nur aktive Rechte", isOn: $onlyAssigned)
                TextField("Rechte suchen", text: $rightSearch)
                ForEach(visible, id: \.self) { right in
                    Toggle(labels[right] ?? right, isOn: selected(right, in: $rights))
                }
                Button("Rechte speichern") {
                    Task { await update(owner ? "quick-rights" : "rights", fields: ["rights": .array(chosen.map(JSON.string))]) }
                }
            }
        } footer: { Text("Andere Rechte bleiben erhalten. Speichern meldet das Konto auf allen Geräten ab.") }
    }

    private func selected(_ id: String, in values: Binding<Set<String>>) -> Binding<Bool> {
        Binding(get: { values.wrappedValue.contains(id) }, set: { on in
            var next = values.wrappedValue
            if on { next.insert(id) } else { next.remove(id) }
            values.wrappedValue = next
        })
    }

    private func setDiscord(_ value: String) async {
        await update("discord", fields: [
            "discord": .string(value.trimmingCharacters(in: .whitespacesAndNewlines)),
            "expected": row["discord"], "minecraft": row["minecraft"]
        ])
    }

    private func update(_ operation: String, fields: [String: JSON]) async {
        busy = true
        defer { busy = false }
        var body = fields
        body["operation"] = .string(operation)
        body["username"] = row["username"]
        do {
            row = try await suite.request("admin-access", method: "POST", body: .object(body))
            minecraft = row["minecraft"].string
            discord = row["discord"].string
            Feedback.success()
            await refresh()
        } catch { self.error = error.localizedDescription }
    }
}

struct SuiteStaffNotificationView: View {
    let suite: SuiteAPI
    @State private var status: JSON = .null
    @State private var enabled = true
    @State private var duration = ""
    @State private var error: String?

    var body: some View {
        Form {
            if status["linked"].bool {
                Section("Hinweise im Spiel") {
                    LabeledContent("Aktuell", value: status["enabled"].bool ? "An" : "Aus")
                    if status["until"].double > 0 {
                        let date = Date(timeIntervalSince1970: status["until"].double / 1000)
                        LabeledContent("Bis", value: date.formatted(date: .abbreviated, time: .shortened))
                    }
                    Toggle("Minecraft-Hinweise einschalten", isOn: $enabled)
                    Picker("Dauer", selection: $duration) {
                        Text("Dauerhaft").tag("")
                        Text("15 Minuten").tag("15m")
                        Text("1 Stunde").tag("1h")
                        Text("1 Tag").tag("1d")
                    }
                    Button("Speichern") { Task { await save() } }
                }
            } else if status != .null {
                NavigationLink("Minecraft-Konto verknüpfen") { SuiteAdminAccessView(suite: suite) }
            }
        }
        .panelScreen().navigationTitle("Staff-Chat-Hinweise")
        .task { await load() }
        .refreshable { await load() }
        .errorAlert($error)
    }

    private func load() async {
        do {
            status = try await suite.request("staff-chat/notifications")
            enabled = status["enabled"].bool
        } catch { self.error = error.localizedDescription }
    }

    private func save() async {
        do {
            let body: JSON = .object(["enabled": .bool(enabled), "duration": .string(duration)])
            status = try await suite.request("staff-chat/notifications", method: "POST", body: body)
            Feedback.success()
        } catch { self.error = error.localizedDescription }
    }
}
