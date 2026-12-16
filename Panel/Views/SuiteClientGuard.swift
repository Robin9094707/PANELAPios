import SwiftUI

/// 5.28.0: Client-Schutz & Vanilla-Pflicht – Fingerabdrücke der Online-Spieler, Vanilla-Pflicht auferlegen/aufheben,
/// Einzelprüfung und optionale automatische Maßnahmen.
struct SuiteClientGuardView: View {
    let suite: SuiteAPI
    @State private var data: JSON = .null
    @State private var error: String?
    @State private var busy = false
    @State private var restricting: String?
    @State private var detail: SuitePlayerPick?
    @State private var channelDraft = ""

    private var manage: Bool { data["manage"].bool }
    private var settings: JSON { data["settings"] }

    var body: some View {
        List {
            if let error { Section { Label(error, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.red) } }
            Section {
                Text("Erkennt modifizierte Clients über den Client-Brand, registrierte Mod-Kanäle (z. B. Voice Chat, Fabric API) und Schild-Proben auf Mod-Tastenbelegungen – auch Meteor mit eingeschaltetem Selbstschutz und Anti-Erkennungs-Mods. Mit der Vanilla-Pflicht dürfen einzelne Java-Spieler nur noch mit unverändertem Client spielen.")
                    .font(.callout).foregroundStyle(.secondary)
                if data["integrity"]["reliable"] == .bool(false) { Label("Integritätsproben pausiert: Auch Vanilla-Clients bestehen sie gerade nicht (neue Minecraft-Version?).", systemImage: "exclamationmark.triangle").font(.footnote).foregroundStyle(.orange) }
            }
            diagnosticsSection
            restrictionsSection
            onlineSection
            automaticSection
            vanillaSettingsSection
            eventsSection
        }
        .panelScreen()
        .navigationTitle("Client-Schutz")
        .disabled(busy)
        .task { await load(); while !Task.isCancelled { do { try await Task.sleep(for: .seconds(15)) } catch { return }; await load() } }
        .refreshable { await load() }
        .sheet(item: Binding(get: { restricting.map { SuitePlayerPick(id: $0) } }, set: { restricting = $0?.id })) { pick in
            SuiteVanillaRestrictSheet(player: pick.id) { minutes, reason in run(SuiteClientGuardModel.restrictBody(player: pick.id, minutes: minutes, reason: reason)) }
        }
        .navigationDestination(item: $detail) { pick in SuiteClientGuardPlayerView(suite: suite, player: pick.id) }
    }

    /// 5.28.2: why players might not be probed on join, with a one-tap repair (Suite 10.35.1+).
    @ViewBuilder private var diagnosticsSection: some View {
        let rows = data["diagnostics"].array
        let problems = rows.filter { $0["level"].string != "info" }
        if data["diagnostics"] != .null {
            Section {
                if problems.isEmpty { Label("Prüfung beim Beitritt ist bereit", systemImage: "checkmark.seal.fill").foregroundStyle(.green) }
                ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                    VStack(alignment: .leading, spacing: 3) {
                        Label(row["title"].string, systemImage: SuiteClientGuardModel.diagnosticSymbol(row["level"].string))
                            .font(.subheadline.weight(.semibold)).foregroundStyle(SuiteClientGuardModel.diagnosticColor(row["level"].string))
                        Text(row["detail"].string).font(.caption).foregroundStyle(.secondary)
                    }
                }
                if manage && !problems.isEmpty {
                    Button("Prüfung beim Beitritt reparieren", systemImage: "wrench.and.screwdriver.fill") { run(["operation": .string("repair")]) }
                }
            } header: { Text("Prüfstatus") } footer: { Text("Im Spiel oder in der Konsole: /sas vanilla diagnose · /sas vanilla reparieren") }
        }
    }

    @ViewBuilder private var restrictionsSection: some View {
        Section {
            if data["restrictions"].array.isEmpty { Text("Für niemanden gilt die Vanilla-Pflicht.").foregroundStyle(.secondary) }
            ForEach(data["restrictions"].array, id: \.["uuid"].string) { row in
                Button { detail = SuitePlayerPick(id: row["uuid"].string) } label: {
                    VStack(alignment: .leading, spacing: 3) {
                        HStack {
                            Text(row["name"].string).font(.headline)
                            if row["online"].bool { Image(systemName: "circle.fill").font(.system(size: 7)).foregroundStyle(.green) }
                            Spacer()
                            Text(SuiteClientGuardModel.remaining(row)).font(.caption.bold()).foregroundStyle(.orange)
                        }
                        Text(row["reason"].string + " · von " + row["actor"].string).font(.caption).foregroundStyle(.secondary).lineLimit(2)
                    }
                }.buttonStyle(.plain)
                    .swipeActions { if manage { Button("Aufheben") { run(["operation": .string("lift"), "player": row["uuid"]]) }.tint(.green) } }
            }
        } header: { Text("Vanilla-Pflicht") } footer: { Text("Im Spiel: /sas vanilla <Spieler> [7d|dauerhaft] [Grund] · aufheben: /sas vanilla aufheben <Spieler>. Wer trotzdem mit Mods beitritt, wird mit Hinweis getrennt.") }
    }

    @ViewBuilder private var onlineSection: some View {
        Section("Java-Spieler online") {
            if data["online"].array.isEmpty { Text("Keine Java-Spieler online.").foregroundStyle(.secondary) }
            ForEach(data["online"].array, id: \.["uuid"].string) { row in
                Button { detail = SuitePlayerPick(id: row["uuid"].string) } label: {
                    HStack(spacing: 12) {
                        SuiteVerdictBadge(verdict: row["verdict"].string)
                        VStack(alignment: .leading, spacing: 2) {
                            HStack { Text(row["name"].string).font(.headline); if row["restricted"].bool { Text("Vanilla-Pflicht").font(.caption2.bold()).padding(.horizontal, 6).padding(.vertical, 2).background(.orange.opacity(0.2), in: Capsule()) } }
                            Text(row["title"].string + " · Brand: " + (row["brand"].string.isEmpty ? "–" : row["brand"].string)).font(.caption).foregroundStyle(.secondary)
                            if !row["mods"].array.isEmpty { Text(row["mods"].array.map(\.string).joined(separator: ", ")).font(.caption2).foregroundStyle(.secondary).lineLimit(2) }
                            if !row["probe"].string.isEmpty { Label(row["probe"].string, systemImage: "signature").font(.caption2).foregroundStyle(.secondary) }
                        }
                    }
                }.buttonStyle(.plain)
                    .swipeActions {
                        if manage && !row["restricted"].bool { Button("Vanilla-Pflicht") { restricting = row["uuid"].string }.tint(.orange) }
                        if manage { Button("Prüfen") { run(["operation": .string("probe"), "player": row["uuid"]]) }.tint(.blue) }
                    }
            }
        }
    }

    @ViewBuilder private var automaticSection: some View {
        Section {
            actionPicker("Cheat-Client", kind: "cheat")
            actionPicker("Manipulierter Client", kind: "tampered")
            actionPicker("Mods allgemein", kind: "modded")
        } header: { Text("Automatische Maßnahmen (alle Spieler)") } footer: {
            Text("Cheat = Meteor, Wurst, Baritone & Co. Manipuliert = gefälschter Brand, blockierte Proben oder Anti-Erkennungs-Mods. Standard: nur Hinweise ans Team – Kick, Vanilla-Pflicht oder Bann kannst du jederzeit einschalten.")
        }.disabled(!manage)
    }

    @ViewBuilder private func actionPicker(_ title: String, kind: String) -> some View {
        let action = settings[kind + "Action"].string
        Picker(title, selection: Binding(get: { action }, set: { run(["operation": .string("settings"), kind + "Action": .string($0)]) })) {
            ForEach(SuiteClientGuardModel.actions, id: \.0) { Text($0.1).tag($0.0) }
        }
        if action == "vanilla" || action == "ban" {
            Picker("Dauer", selection: Binding(get: { settings[kind + "Duration"].string }, set: { run(["operation": .string("settings"), kind + "Duration": .string($0)]) })) {
                ForEach(SuiteClientGuardModel.autoDurations, id: \.self) { Text(SuiteClientGuardModel.durationTitle($0)).tag($0) }
                if !SuiteClientGuardModel.autoDurations.contains(settings[kind + "Duration"].string) { Text(settings[kind + "Duration"].string).tag(settings[kind + "Duration"].string) }
            }.padding(.leading, 12)
        }
    }

    @ViewBuilder private var vanillaSettingsSection: some View {
        Section {
            Toggle("Client-Schutz aktiv", isOn: boolBinding("enabled"))
            if settings["probeOnJoin"] != .null { Toggle("Jeden Java-Spieler beim Beitritt prüfen", isOn: boolBinding("probeOnJoin")) }
            Toggle("Integritätsproben (gegen Anti-Erkennungs-Mods)", isOn: boolBinding("integrityProbes"))
            Toggle("Bei Vanilla-Pflicht: unbeantwortete Prüfung = trennen", isOn: boolBinding("requireVerification"))
            ForEach(settings["allowedChannels"].array.map(\.string), id: \.self) { channel in
                Text(channel).font(.body.monospaced())
                    .swipeActions { Button("Entfernen", role: .destructive) { saveChannels(settings["allowedChannels"].array.map(\.string).filter { $0 != channel }) } }
            }
            HStack {
                TextField("Erlaubter Kanal, z. B. voicechat:*", text: $channelDraft).autocorrectionDisabled().textInputAutocapitalization(.never).font(.body.monospaced())
                Button("Hinzufügen") { saveChannels(settings["allowedChannels"].array.map(\.string) + [channelDraft.lowercased()]); channelDraft = "" }
                    .disabled(!SuiteClientGuardModel.validChannel(channelDraft.lowercased()))
            }
        } header: { Text("Einstellungen") } footer: { Text("Erlaubte Kanäle gelten trotz Vanilla-Pflicht nicht als Mod – z. B. wenn ihr Simple Voice Chat erlauben wollt.") }
            .disabled(!manage)
    }

    @ViewBuilder private var eventsSection: some View {
        Section("Letzte Ereignisse") {
            if data["events"].array.isEmpty { Text("Noch keine Ereignisse.").foregroundStyle(.secondary) }
            ForEach(Array(data["events"].array.prefix(30).enumerated()), id: \.offset) { _, row in
                VStack(alignment: .leading, spacing: 2) {
                    Text(row["name"].string + " · " + row["title"].string).font(.subheadline.weight(.semibold))
                    if !row["detail"].string.isEmpty { Text(row["detail"].string).font(.caption).foregroundStyle(.secondary).lineLimit(3) }
                    Text(Date(timeIntervalSince1970: SuiteClientGuardModel.number(row["at"]) / 1000).formatted(date: .abbreviated, time: .shortened)).font(.caption2).foregroundStyle(.tertiary)
                }
            }
        }
    }

    private func boolBinding(_ key: String) -> Binding<Bool> {
        Binding(get: { settings[key].bool }, set: { run(["operation": .string("settings"), key: .bool($0)]) })
    }
    private func saveChannels(_ list: [String]) { run(["operation": .string("settings"), "allowedChannels": .array(Array(Set(list)).sorted().map { .string($0) })]) }

    private func load() async {
        do { data = try await suite.request("client-guard"); error = nil }
        catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }
    private func run(_ body: [String: JSON]) {
        Task {
            busy = true; defer { busy = false }
            do { _ = try await suite.post("client-guard", body); Feedback.success(); await load() }
            catch { self.error = error.localizedDescription }
        }
    }
}

struct SuitePlayerPick: Identifiable, Hashable { let id: String }

struct SuiteVerdictBadge: View {
    let verdict: String
    var body: some View {
        let color: Color = {
            switch SuiteClientGuardModel.tone(verdict) { case .good: return .green; case .neutral: return .gray; case .warning: return .orange; case .bad: return .red }
        }()
        Image(systemName: SuiteClientGuardModel.symbol(verdict)).font(.title3).foregroundStyle(color).frame(width: 30)
    }
}

struct SuiteVanillaRestrictSheet: View {
    let player: String
    let save: (Int, String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var minutes = 10080
    @State private var reason = ""
    var body: some View {
        NavigationStack {
            Form {
                Section("Dauer") {
                    Picker("Dauer", selection: $minutes) { ForEach(SuiteClientGuardModel.durations) { Text($0.title).tag($0.minutes) } }.pickerStyle(.inline).labelsHidden()
                }
                Section("Grund") { TextField("z. B. Meteor erkannt", text: $reason, axis: .vertical).lineLimit(1...3) }
                Section { Text("Der Spieler wird sofort geprüft. Tritt er mit Mods, Fabric/Forge, einem gefälschten Brand oder einer Anti-Erkennungs-Mod bei, wird er mit Hinweis getrennt. Bedrock-Spieler sind nicht betroffen.").font(.footnote).foregroundStyle(.secondary) }
            }.panelScreen().navigationTitle("Vanilla-Pflicht").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Abbrechen") { dismiss() } }
                    ToolbarItem(placement: .confirmationAction) { Button("Auferlegen") { save(minutes, reason); dismiss() } }
                }
        }
    }
}

struct SuiteClientGuardPlayerView: View {
    let suite: SuiteAPI
    let player: String
    @State private var data: JSON = .null
    @State private var error: String?
    @State private var busy = false
    @State private var restricting = false
    private var fingerprint: JSON { data["fingerprint"] }
    private var manage: Bool { data["manage"].bool }
    var body: some View {
        List {
            if let error { Section { Label(error, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.red) } }
            Section {
                HStack(spacing: 12) {
                    SuiteVerdictBadge(verdict: fingerprint["verdict"].string)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(data["name"].string).font(.title3.bold())
                        Text(fingerprint == .null ? "Noch kein Fingerabdruck" : fingerprint["title"].string + " · Wert \(Int(SuiteClientGuardModel.number(fingerprint["score"])))").font(.caption).foregroundStyle(.secondary)
                    }
                }
                LabeledContent("Status", value: data["online"].bool ? (data["probing"].bool ? "Online · wird geprüft" : "Online") : "Offline")
                if fingerprint != .null {
                    LabeledContent("Client-Brand", value: fingerprint["brand"].string.isEmpty ? "–" : fingerprint["brand"].string)
                    LabeledContent("Mod-Kanäle", value: "\(Int(SuiteClientGuardModel.number(fingerprint["channels"])))")
                }
            }
            Section("Vanilla-Pflicht") {
                let restriction = data["restriction"]
                if restriction == .null { Text("Keine").foregroundStyle(.secondary) }
                else {
                    LabeledContent("Gilt", value: SuiteClientGuardModel.remaining(restriction))
                    LabeledContent("Grund", value: restriction["reason"].string)
                    LabeledContent("Von", value: restriction["actor"].string)
                }
                if manage {
                    if restriction == .null { Button("Vanilla-Pflicht auferlegen", systemImage: "lock.shield") { restricting = true } }
                    else { Button("Vanilla-Pflicht aufheben", systemImage: "lock.open") { run(["operation": .string("lift"), "player": .string(player)]) } }
                    if data["online"].bool && !data["bedrock"].bool { Button("Jetzt vollständig prüfen", systemImage: "magnifyingglass") { run(["operation": .string("probe"), "player": .string(player)]) } }
                }
            }
            if !fingerprint["signals"].array.isEmpty {
                Section("Signale") {
                    ForEach(Array(fingerprint["signals"].array.enumerated()), id: \.offset) { _, signal in
                        Label {
                            VStack(alignment: .leading, spacing: 2) { Text(signal["title"].string).font(.subheadline.weight(.semibold)); Text(signal["detail"].string).font(.caption).foregroundStyle(.secondary) }
                        } icon: { Image(systemName: SuiteClientGuardModel.kindSymbol(signal["kind"].string)) }
                    }
                }
            }
            if !data["channelList"].array.isEmpty {
                Section("Registrierte Kanäle") { ForEach(data["channelList"].array.map(\.string), id: \.self) { Text($0).font(.caption.monospaced()) } }
            }
        }
        .panelScreen().navigationTitle("Client-Fingerabdruck").navigationBarTitleDisplayMode(.inline).disabled(busy)
        .task { await load() }.refreshable { await load() }
        .sheet(isPresented: $restricting) { SuiteVanillaRestrictSheet(player: player) { minutes, reason in run(SuiteClientGuardModel.restrictBody(player: player, minutes: minutes, reason: reason)) } }
    }
    private func load() async {
        do { data = try await suite.request("client-guard/player", query: ["player": player]); error = nil }
        catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }
    private func run(_ body: [String: JSON]) {
        Task {
            busy = true; defer { busy = false }
            do { _ = try await suite.post("client-guard", body); Feedback.success(); try? await Task.sleep(for: .seconds(1)); await load() }
            catch { self.error = error.localizedDescription }
        }
    }
}
