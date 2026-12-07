import SwiftUI

/// 5.21.0: Notfallbann & IP-Limit – stoppt Bot-Wellen, zeigt geteilte Verbindungen und die letzten Notfall-Scans.
struct SuiteJoinShieldView: View {
    let suite: SuiteAPI
    @State private var data: JSON = .null
    @State private var error: String?
    @State private var busy = false
    @State private var confirmStart: Int?
    @State private var confirmStop = false

    private var manage: Bool { data["manage"].bool }
    private var settings: JSON { data["settings"] }
    private var emergency: JSON { data["emergency"] }

    var body: some View {
        List {
            if let error { Section { Label(error, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.red) } }
            emergencySection
            settingsSection
            if !data["ipLocks"].array.isEmpty {
                Section("Für neue Konten gesperrte IPs") {
                    ForEach(data["ipLocks"].array, id: \.["ip"].string) { lock in
                        HStack {
                            VStack(alignment: .leading) { Text(lock["ip"].string).font(.body.monospaced()); Text(SuiteShieldModel.remaining(until: lock["until"].double)).font(.caption).foregroundStyle(.secondary) }
                            Spacer()
                            if manage { Button("Entsperren") { run(["operation": .string("unlock-ip"), "ip": lock["ip"]]) }.buttonStyle(.bordered) }
                        }
                    }
                }
            }
            Section {
                if data["sharedConnections"].array.isEmpty { Text("Keine IP hat gerade mehrere Konten online.").foregroundStyle(.secondary) }
                ForEach(data["sharedConnections"].array, id: \.["ip"].string) { row in
                    VStack(alignment: .leading, spacing: 3) {
                        HStack {
                            Text(row["ip"].string).font(.body.monospaced())
                            Spacer()
                            if row["ignored"].bool { Text("Ausgeschlossen").font(.caption).foregroundStyle(.secondary) }
                            else if row["count"].int > settings["maxPerIp"].int { Text("Über Limit").font(.caption.bold()).foregroundStyle(.orange) }
                            Text("\(row["count"].int)").font(.headline)
                        }
                        Text(row["players"].array.map(\.string).joined(separator: ", ")).font(.caption).foregroundStyle(.secondary)
                    }
                }
            } header: { Text("Mehrere Konten an einer IP") } footer: { Text("\(data["excludedIps"].int) ausgeschlossene IPs (Bann-Zentrale → Alt-Ausnahmen) zählen weder für das Limit noch für Alts oder Banns.") }
            Section("Letzte Notfall-Scans") {
                if data["scans"].array.isEmpty { Text("Noch keine Scans – sie starten automatisch, wenn eine IP das Limit überschreitet.").foregroundStyle(.secondary) }
                ForEach(Array(data["scans"].array.prefix(20).enumerated()), id: \.offset) { _, scan in
                    VStack(alignment: .leading, spacing: 3) {
                        Label(scan["verdict"].string, systemImage: scan["bots"].bool ? "exclamationmark.shield.fill" : "checkmark.shield.fill")
                            .foregroundStyle(scan["bots"].bool ? .orange : .green)
                        Text("\(scan["masked"].string) · \(scan["accounts"].array.count) online, \(scan["newAccounts"].int) neu · ausgelöst von \(scan["trigger"].string)")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
        }
        .panelScreen()
        .navigationTitle("Notfallbann & IP-Limit")
        .disabled(busy)
        .confirmationDialog("Notfallbann starten?", isPresented: Binding(get: { confirmStart != nil }, set: { if !$0 { confirmStart = nil } }), titleVisibility: .visible) {
            if let minutes = confirmStart {
                Button("\(minutes) Minuten bannen", role: .destructive) { run(["operation": .string("start"), "minutes": .number(Double(minutes))]) }
            }
        } message: {
            Text("Alle Konten, die in den letzten \(settings["windowMinutes"].int) Minuten zum ersten Mal beigetreten sind, werden gebannt und neue Konten abgewiesen. Bekannte Spieler und ausgeschlossene IPs sind nicht betroffen.")
        }
        .confirmationDialog("Notfallbann beenden?", isPresented: $confirmStop, titleVisibility: .visible) {
            Button("Beenden und alle freigeben") { run(["operation": .string("stop")]) }
        }
        .task { await load(); while !Task.isCancelled { do { try await Task.sleep(for: .seconds(10)) } catch { return }; await load() } }
        .refreshable { await load() }
    }

    @ViewBuilder private var emergencySection: some View {
        Section {
            if emergency != .null {
                Label("Notfallbann aktiv · \(SuiteShieldModel.remaining(until: emergency["until"].double))", systemImage: "exclamationmark.octagon.fill").foregroundStyle(.red).font(.headline)
                LabeledContent("Gestartet von", value: emergency["actor"].string)
                LabeledContent("Gebannte Konten", value: "\(emergency["accounts"].array.count)")
                ForEach(emergency["accounts"].array, id: \.["uuid"].string) { account in
                    HStack {
                        Text(account["name"].string)
                        Spacer()
                        if manage { Button("Freigeben") { run(["operation": .string("release"), "player": account["uuid"]]) }.buttonStyle(.bordered) }
                    }
                }
                if manage {
                    Button { run(["operation": .string("extend"), "minutes": .number(15)]) } label: { Label("Um 15 Minuten verlängern", systemImage: "clock.arrow.circlepath") }
                    Button { confirmStop = true } label: { Label("Notfallbann beenden", systemImage: "checkmark.shield.fill") }
                }
            } else {
                Text("Stoppt eine Bot-Welle sofort: neue Konten der letzten Minuten werden gebannt, weitere neue Konten abgewiesen. Bekannte Spieler kommen weiter rein.")
                    .font(.callout).foregroundStyle(.secondary)
                if manage {
                    HStack {
                        ForEach([15, 30, 60], id: \.self) { minutes in
                            Button("\(minutes) min") { confirmStart = minutes }
                                .buttonStyle(.borderedProminent).tint(minutes == max(1, settings["banMinutes"].int) ? .red : .orange)
                        }
                    }
                }
            }
        } header: { Text("Notfallbann") } footer: { Text("Im Spiel: /sas notfallbann [Dauer] · beenden: /sas notfallbann aus") }
    }

    @ViewBuilder private var settingsSection: some View {
        Section {
            Toggle("IP-Limit", isOn: binding("ipLimit"))
            Stepper("Höchstens \(settings["maxPerIp"].int) Konten je IP", value: intBinding("maxPerIp"), in: 1...100)
            Toggle("Notfall-Scan bei Überschreitung", isOn: binding("scan"))
            Stepper("Neue Konten sperren: \(settings["scanLockMinutes"].int) min", value: intBinding("scanLockMinutes"), in: 5...1440, step: 5)
            Stepper("„Neu“ bis \(settings["newAccountHours"].int) h Spielzeit-Alter", value: intBinding("newAccountHours"), in: 1...720)
            Stepper("Notfallbann-Dauer: \(settings["banMinutes"].int) min", value: intBinding("banMinutes"), in: 5...1440, step: 5)
            Stepper("Erfasst Erstbeitritte der letzten \(settings["windowMinutes"].int) min", value: intBinding("windowMinutes"), in: 1...240)
        } header: { Text("IP-Limit & Notfall-Scan") } footer: {
            Text("Mehr Konten gleichzeitig an einer IP werden abgewiesen. Der Scan prüft neue Konten, schnelle Beitritte und ähnliche Namen und sperrt bei Bot-Verdacht neue Konten dieser IP.")
        }
        .disabled(!manage)
    }

    private func binding(_ key: String) -> Binding<Bool> {
        Binding(get: { settings[key].bool }, set: { run(["operation": .string("settings"), key: .bool($0)]) })
    }
    private func intBinding(_ key: String) -> Binding<Int> {
        Binding(get: { settings[key].int }, set: { run(["operation": .string("settings"), key: .number(Double(SuiteShieldModel.clampedSetting(key, $0)))]) })
    }

    private func load() async {
        do { data = try await suite.request("join-shield"); error = nil }
        catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }

    private func run(_ body: [String: JSON]) {
        Task {
            busy = true; defer { busy = false }
            do {
                let result = try await suite.post("join-shield", body)
                var merged = result.object; merged["manage"] = data["manage"]
                data = .object(merged); error = nil
                Feedback.success()
            } catch { self.error = error.localizedDescription }
        }
    }
}

/// 5.21.0: Live-Modus – Staff-Meldungen und Tickets stumm, optional der ganze Chat (nur nach Rückfrage).
struct SuiteLiveModeView: View {
    let suite: SuiteAPI
    @State private var data: JSON = .null
    @State private var error: String?
    @State private var pending: Int?

    var body: some View {
        List {
            if let error { Section { Label(error, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.red) } }
            Section {
                if data["self"] == .null {
                    Text("Verknüpfe dein Minecraft-Konto unter „Admin-Zugänge & Kontoverknüpfung“, um den Live-Modus von hier zu schalten. Im Spiel: /live").foregroundStyle(.secondary)
                } else if data["self"]["active"].bool {
                    Label(SuiteShieldModel.liveSummary(data["self"]), systemImage: "dot.radiowaves.left.and.right").foregroundStyle(.pink).font(.headline)
                    Button { send(["active": .bool(false)]) } label: { Label("Live-Modus beenden", systemImage: "stop.circle.fill") }
                } else {
                    ForEach(SuiteShieldModel.liveDurations, id: \.minutes) { option in
                        Button { pending = option.minutes } label: { Label(option.title, systemImage: option.minutes == 0 ? "infinity" : "timer") }
                    }
                }
            } header: { Text("Mein Live-Modus") } footer: { Text("Für Streams und Aufnahmen: Staff-Chat, Reports, Tickets und Alarme bleiben für dich stumm, bis der Modus endet.") }
            Section("Gerade im Live-Modus") {
                if data["active"].array.isEmpty { Text("Niemand").foregroundStyle(.secondary) }
                ForEach(data["active"].array, id: \.["uuid"].string) { row in
                    LabeledContent(row["name"].string, value: SuiteShieldModel.liveSummary(row.merging(active: true)))
                }
            }
        }
        .panelScreen()
        .navigationTitle("Live-Modus")
        .confirmationDialog("Auch den öffentlichen Chat ausblenden?", isPresented: Binding(get: { pending != nil }, set: { if !$0 { pending = nil } }), titleVisibility: .visible) {
            if let minutes = pending {
                Button("Nur Staff-Meldungen stumm") { send(["active": .bool(true), "minutes": .number(Double(minutes)), "hideChat": .bool(false)]) }
                Button("Zusätzlich Chat ausblenden") { send(["active": .bool(true), "minutes": .number(Double(minutes)), "hideChat": .bool(true)]) }
            }
        }
        .task { await load() }
        .refreshable { await load() }
    }

    private func load() async {
        do { data = try await suite.request("live-mode"); error = nil }
        catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }
    private func send(_ body: [String: JSON]) {
        Task {
            do { _ = try await suite.post("live-mode", body); Feedback.success(); await load() }
            catch { self.error = error.localizedDescription }
        }
    }
}

private extension JSON {
    func merging(active: Bool) -> JSON { var o = object; o["active"] = .bool(active); return .object(o) }
}

/// 5.21.0: Befehls-Sichtbarkeit – blendet Befehle aus, für die Spieler keine Rechte haben (Tab-Liste & Vorschläge).
struct SuiteCommandVisibilityView: View {
    let suite: SuiteAPI
    @State private var data: JSON = .null
    @State private var error: String?
    @State private var search = ""
    @State private var preview = ""

    private var manage: Bool { data["manage"].bool }
    private var rows: [JSON] {
        data["commands"].array.filter { search.isEmpty || SuiteSearch.matches(search, in: $0["command"].string + " " + $0["plugin"].string) }
    }

    var body: some View {
        List {
            if let error { Section { Label(error, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.red) } }
            Section {
                Picker("Modus", selection: Binding(get: { data["mode"].string.isEmpty ? "smart" : data["mode"].string }, set: { post(["operation": .string("settings"), "mode": .string($0)]) })) {
                    Text("Smart").tag("smart"); Text("Nur Rechte").tag("permission"); Text("Aus").tag("off")
                }.pickerStyle(.segmented)
                Toggle("plugin:befehl-Varianten ausblenden", isOn: Binding(get: { data["hideNamespaced"].bool }, set: { post(["operation": .string("settings"), "hideNamespaced": .bool($0)]) }))
            } header: { Text("Modus") } footer: { Text("Smart erkennt über LuckPerms, ob ein Spieler irgendein Recht des Plugins hat (z. B. worldedit.*). Ausführen regeln weiterhin die Rechte.") }
            .disabled(!manage)
            Section {
                TextField("Vorschau als Spieler (online)", text: $preview).textInputAutocapitalization(.never).autocorrectionDisabled().onSubmit { Task { await load() } }
                if data["preview"] != .null {
                    Text("\(data["preview"]["player"].string) sieht \(data["preview"]["visible"].int) Befehle, \(data["preview"]["hidden"].int) sind ausgeblendet.").font(.callout)
                }
            }
            Section {
                ForEach(rows.prefix(300), id: \.["command"].string) { row in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("/" + row["command"].string).font(.body.monospaced())
                            Text(row["plugin"].string + (row["permission"].string.isEmpty ? "" : " · " + row["permission"].string)).font(.caption).foregroundStyle(.secondary)
                        }
                        Spacer()
                        Text(SuiteShieldModel.commandState(row)).font(.caption).foregroundStyle(row["hidden"].bool ? .orange : .secondary)
                    }
                    .swipeActions {
                        if manage {
                            Button(row["hidden"].bool ? "Zeigen" : "Verstecken") { post(["operation": .string(row["hidden"].bool ? "show" : "hide"), "command": row["command"]]) }.tint(.orange)
                            Button(row["always"].bool ? "Normal" : "Immer") { post(["operation": .string(row["always"].bool ? "unalways" : "always"), "command": row["command"]]) }.tint(.green)
                        }
                    }
                }
            } header: { Text("Befehle (\(rows.count))") } footer: { Text(manage ? "Wischen: immer sichtbar oder zusätzlich verstecken." : "Ändern benötigt action.commands.update.") }
        }
        .searchable(text: $search, prompt: "Befehl oder Plugin")
        .panelScreen()
        .navigationTitle("Befehls-Sichtbarkeit")
        .task { await load() }
        .refreshable { await load() }
    }

    private func load() async {
        do { data = try await suite.request("command-visibility", query: preview.isEmpty ? [:] : ["preview": preview]); error = nil }
        catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }
    private func post(_ body: [String: JSON]) {
        Task {
            do { _ = try await suite.post("command-visibility", body); Feedback.success(); await load() }
            catch { self.error = error.localizedDescription }
        }
    }
}
