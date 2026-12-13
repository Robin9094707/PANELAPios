import SwiftUI

struct SuiteBackupsView: View {
    let suite: SuiteAPI
    @State private var state: JSON = .null
    @State private var edits: [String: String] = [:]
    @State private var client = ""
    @State private var sending = false
    @State private var issue: String?
    @State private var connection = ""
    @State private var pending: String?
    @State private var authURL: URL?
    @State private var revision = 0

    private var locked: Bool { state["busy"].bool || sending || !connection.isEmpty }
    private var settings: JSON { state["settings"] }
    private func binding(_ key: String) -> Binding<String> {
        Binding(get: { edits[key] ?? settings[key].string }, set: { edits[key] = $0 })
    }
    private func flag(_ key: String) -> Binding<Bool> {
        Binding(get: { binding(key).wrappedValue == "true" }, set: { edits[key] = String($0) })
    }

    var body: some View {
        List {
            overview
            if !state["offline"].bool && state != .null {
                Section("Sicherung erstellen") {
                    Button("Jetzt sichern", systemImage: "plus.circle") { run("now") }
                    Button("Vollsicherung", systemImage: "externaldrive.fill") { run("full") }
                    Button("Verbindung testen und Liste laden", systemImage: "arrow.clockwise") { run("test") }
                }.disabled(locked)
                history
                google
                configuration
            }
        }
        .navigationTitle("Simplex Backups").panelScreen().errorAlert($issue)
        .refreshable { await load() }
        .task {
            while !Task.isCancelled {
                await load()
                do { try await Task.sleep(for: .seconds(4)) } catch { return }
            }
        }
        .alert("Aktion bestätigen", isPresented: Binding(get: { pending != nil }, set: { if !$0 { pending = nil } }), presenting: pending) { value in
            Button("Abbrechen", role: .cancel) {}
            Button("Bestätigen", role: .destructive) {
                let parts = value.components(separatedBy: ":")
                run(parts[0], id: parts.count > 1 ? parts[1] : "", confirm: value)
            }
        } message: { value in Text(warning(value)) }
    }

    @ViewBuilder private var overview: some View {
        Section {
            if state == .null && connection.isEmpty { ProgressView("Status laden …") }
            if !connection.isEmpty { Label(connection, systemImage: "wifi.exclamationmark").foregroundStyle(.orange) }
            if state != .null {
                Label(state["offline"].bool ? "Vor dem Paper-Start" : settings["backend"].string.uppercased(), systemImage: "externaldrive.badge.checkmark").font(.headline)
                if state["busy"].bool { ProgressView() }
                Text(state["detail"].string).monospacedDigit()
                if !state["last"].string.isEmpty { Text(state["last"].string).font(.caption) }
                if state["cancel"].bool { Button("Wiederherstellung abbrechen", role: .destructive) { run("cancel") }.disabled(sending) }
                if !state["prepared"].bool && !state["offline"].bool {
                    Text("Für die Wiederherstellung mit SimplexStart.jar starten.").foregroundStyle(.orange)
                }
            }
        }
    }

    private func date(_ id: String) -> String {
        Date(timeIntervalSince1970: (Double(id) ?? 0) / 1000).formatted(date: .abbreviated, time: .standard)
    }
    private func warning(_ value: String) -> String {
        let id = value.components(separatedBy: ":").last ?? ""
        if value == "disconnect" { return "Lokalen Google-Zugang entfernen? Die Sicherungen in Drive bleiben erhalten." }
        if value.hasPrefix("delete:") { return "Sicherung vom \(date(id)) endgültig löschen?" }
        return "Stand vom \(date(id)) einspielen? Die gesicherten Ordner werden ersetzt. Spieler werden getrennt und Paper wird gestoppt. Der Hoster muss den Server wieder starten."
    }
    private var history: some View {
        Section("Sicherungen · \(state["snapshots"].array.count)") {
            if !state["loaded"].bool { Text("Verbindung testen, um Sicherungen abzurufen.").foregroundStyle(.secondary) }
            ForEach(state["snapshots"].array.map(\.string), id: \.self) { id in
                DisclosureGroup(date(id)) {
                    Text(id).font(.caption.monospaced()).textSelection(.enabled)
                    Button("Integrität prüfen") { run("verify", id: id) }
                    Button("Wiederherstellen", role: .destructive) { pending = "restore:" + id }.disabled(!state["prepared"].bool)
                    Button("Löschen", role: .destructive) { pending = "delete:" + id }
                }
            }
        }.disabled(locked)
    }
    private var google: some View {
        Section("Google Drive") {
            Label(state["drive"].bool ? "Zugang gespeichert" : "Abgemeldet", systemImage: "cloud")
            DisclosureGroup("Anmeldung einrichten") {
                Text("Google-Webclient mit dieser Weiterleitungsadresse anlegen und die JSON-Datei als Text einfügen. Alternativ eine neue drive.json importieren.").font(.footnote)
                Text(state["redirect"].string).font(.caption).textSelection(.enabled)
                SecureField("Webclient-JSON oder drive.json", text: $client).textInputAutocapitalization(.never).autocorrectionDisabled()
                Button("drive.json importieren") { run("import") }.disabled(client.isEmpty)
            }
            Button(state["drive"].bool ? "Anmeldung erneuern" : "Anmeldung vorbereiten") { run("connect") }
            if let url = authURL { Link("Mit Google anmelden", destination: url) }
            if state["drive"].bool { Button("Abmelden", role: .destructive) { pending = "disconnect" } }
        }.disabled(locked)
    }

    private var configuration: some View {
        Section("Einstellungen") {
            DisclosureGroup("Zeitplan und Speicher") {
                Toggle("Automatisch sichern", isOn: flag("enabled"))
                Picker("Speicher", selection: binding("backend")) {
                    Text("Google Drive").tag("drive")
                    Text("SFTP").tag("sftp")
                    Text("Mount").tag("mount")
                }
                ForEach(Self.fields, id: \.self) { key in
                    VStack(alignment: .leading) {
                        Text(Self.labels[key] ?? key).font(.caption).foregroundStyle(.secondary)
                        TextField(state["ranges"][key].string, text: binding(key)).textInputAutocapitalization(.never).autocorrectionDisabled()
                    }
                }
                Toggle("Geladene Welten", isOn: flag("worlds"))
                Toggle("Alle Dateien neu hashen", isOn: flag("rehashAll"))
                Toggle("Töne", isOn: flag("sounds"))
                Toggle("Aktionsleiste", isOn: flag("actionBar"))
                Toggle("Bossleiste", isOn: flag("bossBar"))
                SecureField("Neues SFTP-Passwort", text: binding("password"))
                SecureField("Neue Schlüssel-Passphrase", text: binding("passphrase"))
                Text("SFTP benötigt known_hosts auf dem Server. Nur geänderte Felder werden gespeichert.").font(.caption)
            }
            Button("Änderungen speichern") { run("save") }.disabled(edits.isEmpty)
        }.disabled(locked)
    }
    static let fields = ["intervalMinutes","fullHours","keepDays","vault","include","exclude","readMiBps","packMiB","shutdownWaitSeconds","restoreCountdown","host","port","user","directory","mount","maintenancePort","maintenanceBind","discord"]
    static let labels = ["intervalMinutes":"Abstand in Minuten","fullHours":"Vollsicherung nach Stunden","keepDays":"Aufbewahrung in Tagen","vault":"Drive-Ordner","include":"Zusätzliche Pfade, mit Komma trennen","exclude":"Ausnahmen, mit Komma trennen","readMiBps":"Leselimit in MiB/s","packMiB":"Paketgröße in MiB","shutdownWaitSeconds":"Wartezeit beim Stopp (s)","restoreCountdown":"Countdown (s)","host":"SFTP-Host","port":"SFTP-Port","user":"Benutzer","directory":"SFTP-Ordner","mount":"Mount-Pfad","maintenancePort":"Wartungsport (0 = aus)","maintenanceBind":"Wartungsadresse","discord":"Discord-Hinweis ändern"]

    private func load() async {
        guard !sending else { return }
        let version = revision
        do {
            let response = try await suite.request("backups", timeout: 8)
            guard version == revision else { return }
            state = response
            connection = ""
        } catch {
            if version == revision { connection = error.localizedDescription + " • Neuer Versuch folgt." }
        }
    }
    private func run(_ operation: String, id: String = "", confirm: String = "") {
        guard !sending else { return }
        sending = true
        revision += 1
        var body: [String: JSON] = ["operation": .string(operation), "id": .string(id), "confirm": .string(confirm)]
        if operation == "save" { body["settings"] = .object(edits.mapValues { .string($0) }) }
        if operation == "connect" || operation == "import" { body["client"] = .string(client) }
        Task {
            defer { sending = false }
            do {
                state = try await suite.post("backups", body)
                connection = ""
                if operation == "save" { edits.removeAll() }
                if ["connect","import","disconnect"].contains(operation) {
                    client = ""
                    authURL = nil
                    if let url = URL(string: state["url"].string), url.scheme == "https", url.host == "accounts.google.com" { authURL = url }
                }
            } catch { issue = error.localizedDescription }
        }
    }
}
