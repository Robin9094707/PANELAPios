import SwiftUI

/// 5.23.0: Anti-Spam & Link-Filter – Einstellungen, Chat-Bereinigung, erlaubte Links, eigene Regex-Muster, Testfeld und Protokoll.
struct SuiteAntiSpamView: View {
    let suite: SuiteAPI
    @State private var data: JSON = .null
    @State private var error: String?
    @State private var busy = false
    @State private var testText = ""
    @State private var testResult: JSON = .null
    @State private var newPattern = ""
    @State private var newLabel = ""
    @State private var newAllow = false
    @State private var domainsText = ""
    @State private var urlsText = ""
    @State private var confirmClear = false

    private var manage: Bool { SuiteAntiSpamModel.flag(data["manage"]) }
    private var settings: JSON { data["settings"] }

    var body: some View {
        List {
            if let error { Section { Label(error, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.red) } }
            testSection
            generalSection
            linkSection
            allowedSection
            rulesSection
            cleaningSection
            logSection
        }
        .panelScreen()
        .navigationTitle("Anti-Spam & Link-Filter")
        .disabled(busy && data == .null)
        .confirmationDialog("Protokoll löschen?", isPresented: $confirmClear, titleVisibility: .visible) {
            Button("Alle Einträge löschen", role: .destructive) { run(["operation": .string("clear-log")]) }
        }
        .task { await load() }
        .task(id: testText) {
            do { try await Task.sleep(for: .milliseconds(350)) } catch { return }
            await runTest()
        }
        .refreshable { await load() }
    }

    // MARK: Abschnitte

    private var testSection: some View {
        Section {
            TextField("Nachricht testen, z. B. endrasmp (dot) eu", text: $testText, axis: .vertical)
                .lineLimit(1...4)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            if testResult != .null { SuiteAntiSpamTestResult(result: testResult) }
        } header: { Text("Nachricht testen") } footer: {
            Text("Zeigt, was die Bereinigung entfernt und warum der Link-Filter etwas erkennt. Nichts wird gespeichert.")
        }
    }

    private var generalSection: some View {
        Section {
            Toggle("Anti-Spam aktiv", isOn: binding("enabled"))
            Stepper("Mindestabstand: \(number("minIntervalMillis")) ms", value: intBinding("minIntervalMillis"), in: 0...10_000, step: 100)
            Stepper("Burst-Limit: \(number("burstLimit")) Nachrichten", value: intBinding("burstLimit"), in: 2...30)
            Stepper("Burst-Fenster: \(number("burstWindowMillis") / 1000) s", value: intBinding("burstWindowMillis"), in: 1_000...60_000, step: 1_000)
            Toggle("Wiederholungen blockieren", isOn: binding("duplicates"))
            Stepper("Wiederholungs-Fenster: \(number("duplicateWindowMillis") / 1000) s", value: intBinding("duplicateWindowMillis"), in: 1_000...600_000, step: 5_000)
        } header: { Text("Anti-Spam") } footer: {
            Text("Recht zum Umgehen: simplexadminsuite.antispam.bypass")
        }
        .disabled(!manage)
    }

    private var linkSection: some View {
        Section {
            Toggle("Links blockieren", isOn: binding("links"))
            ForEach(SuiteAntiSpamModel.detection) { option in
                SuiteAntiSpamToggleRow(option: option, isOn: binding(option.key))
            }
        } header: { Text("Link-Filter") } footer: {
            Text("Erkennt Domains mit echter Endung, IP-Adressen und getarnte Schreibweisen. Normale Sätze wie „gut. Online“ oder „z.B.“ bleiben erlaubt.")
        }
        .disabled(!manage)
    }

    private var allowedSection: some View {
        Section {
            VStack(alignment: .leading, spacing: 4) {
                Text("Erlaubte Domains (inkl. Subdomains)").font(.caption).foregroundStyle(.secondary)
                TextEditor(text: $domainsText).frame(minHeight: 60).font(.body.monospaced())
            }
            VStack(alignment: .leading, spacing: 4) {
                Text("Erlaubte Links").font(.caption).foregroundStyle(.secondary)
                TextEditor(text: $urlsText).frame(minHeight: 60).font(.body.monospaced())
            }
            if manage {
                Button { saveAllowed() } label: { Label("Erlaubte Links speichern", systemImage: "checkmark.circle") }
            }
        } header: { Text("Erlaubte Links") } footer: { Text("Ein Eintrag pro Zeile.") }
        .textInputAutocapitalization(.never)
        .autocorrectionDisabled()
        .disabled(!manage)
    }

    private var rulesSection: some View {
        Section {
            let rules = data["rules"].array
            if rules.isEmpty { Text("Keine eigenen Muster.").foregroundStyle(.secondary) }
            ForEach(Array(rules.enumerated()), id: \.offset) { _, rule in
                SuiteAntiSpamRuleRow(rule: rule, manage: manage) { enabled in
                    run(["operation": .string("rule-update"), "id": .number(Double(SuiteAntiSpamModel.number(rule["id"]))), "enabled": .bool(enabled)])
                } onDelete: {
                    run(["operation": .string("rule-delete"), "id": .number(Double(SuiteAntiSpamModel.number(rule["id"])))])
                }
            }
            if manage { addRuleForm }
        } header: { Text("Eigene Muster (Regex)") } footer: {
            Text("Groß-/Kleinschreibung egal. „Blockieren“ prüft die bereinigte Nachricht, „Erlauben“ gibt einen gefundenen Link frei. Zu langsame Muster lehnt der Server ab.")
        }
    }

    private var addRuleForm: some View {
        Group {
            TextField("Regex, z. B. \\bendra\\w*", text: $newPattern)
                .font(.body.monospaced())
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            TextField("Bezeichnung (optional)", text: $newLabel)
            Picker("Wirkung", selection: $newAllow) {
                Text("Blockieren").tag(false)
                Text("Erlauben").tag(true)
            }
            .pickerStyle(.segmented)
            Button { addRule() } label: { Label("Muster hinzufügen", systemImage: "plus.circle.fill") }
                .disabled(newPattern.trimmingCharacters(in: .whitespaces).isEmpty)
        }
    }

    private var cleaningSection: some View {
        Section {
            Toggle("Bereinigung aktiv", isOn: binding("clean"))
            ForEach(SuiteAntiSpamModel.cleaning) { option in
                SuiteAntiSpamToggleRow(option: option, isOn: binding(option.key))
            }
        } header: { Text("Chat-Bereinigung") } footer: {
            Text("Macht aus jeder Nachricht eine normale Chatnachricht, bevor Filter prüfen – Wort- und Linkfilter lassen sich so nicht mit Sonderzeichen umgehen.")
        }
        .disabled(!manage)
    }

    private var logSection: some View {
        Section {
            let entries = data["log"].array
            if entries.isEmpty { Text("Noch nichts blockiert.").foregroundStyle(.secondary) }
            ForEach(Array(entries.prefix(100).enumerated()), id: \.offset) { _, entry in
                SuiteAntiSpamLogRow(entry: entry)
            }
            if manage && !entries.isEmpty {
                Button(role: .destructive) { confirmClear = true } label: { Label("Protokoll löschen", systemImage: "trash") }
            }
        } header: { Text("Protokoll · \(SuiteAntiSpamModel.number(data["logSize"])) Einträge") }
    }

    // MARK: Daten

    private func number(_ key: String) -> Int { SuiteAntiSpamModel.number(settings[key]) }

    private func binding(_ key: String) -> Binding<Bool> {
        Binding(get: { SuiteAntiSpamModel.flag(settings[key]) }, set: { run(["operation": .string("settings"), key: .bool($0)]) })
    }

    private func intBinding(_ key: String) -> Binding<Int> {
        Binding(get: { number(key) }, set: { run(["operation": .string("settings"), key: .number(Double(SuiteAntiSpamModel.clamped(key, $0)))]) })
    }

    private func apply(_ result: JSON) {
        data = result
        domainsText = result["settings"]["allowedDomains"].array.map(\.string).joined(separator: "\n")
        urlsText = result["settings"]["allowedUrls"].array.map(\.string).joined(separator: "\n")
    }

    private func load() async {
        do { apply(try await suite.request("anti-spam", query: ["log": "100"])); error = nil }
        catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }

    private func runTest() async {
        let text = testText
        guard !text.trimmingCharacters(in: .whitespaces).isEmpty else { testResult = .null; return }
        do { testResult = try await suite.post("anti-spam/test", ["message": .string(text)]) }
        catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }

    private func saveAllowed() {
        let domains = SuiteAntiSpamModel.lines(domainsText).map { JSON.string($0) }
        let urls = SuiteAntiSpamModel.lines(urlsText).map { JSON.string($0) }
        run(["operation": .string("settings"), "allowedDomains": .array(domains), "allowedUrls": .array(urls)])
    }

    private func addRule() {
        guard let body = SuiteAntiSpamModel.ruleBody(pattern: newPattern, label: newLabel, allow: newAllow) else { return }
        run(body) { newPattern = ""; newLabel = "" }
    }

    private func run(_ body: [String: JSON], onSuccess: (() -> Void)? = nil) {
        Task {
            busy = true
            defer { busy = false }
            do {
                apply(try await suite.post("anti-spam", body))
                error = nil
                onSuccess?()
                await runTest()
            } catch { self.error = error.localizedDescription }
        }
    }
}

private struct SuiteAntiSpamToggleRow: View {
    let option: SuiteAntiSpamModel.Option
    let isOn: Binding<Bool>
    var body: some View {
        Toggle(isOn: isOn) {
            VStack(alignment: .leading, spacing: 2) {
                Text(option.title)
                if !option.hint.isEmpty { Text(option.hint).font(.caption).foregroundStyle(.secondary) }
            }
        }
    }
}

private struct SuiteAntiSpamRuleRow: View {
    let rule: JSON
    let manage: Bool
    let onToggle: (Bool) -> Void
    let onDelete: () -> Void
    var body: some View {
        HStack(alignment: .top) {
            VStack(alignment: .leading, spacing: 3) {
                Text(rule["pattern"].string).font(.callout.monospaced())
                Text(SuiteAntiSpamModel.ruleSubtitle(rule)).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            Toggle("Aktiv", isOn: Binding(get: { SuiteAntiSpamModel.flag(rule["enabled"]) }, set: onToggle))
                .labelsHidden()
                .disabled(!manage)
        }
        .swipeActions {
            if manage { Button("Löschen", role: .destructive, action: onDelete) }
        }
    }
}

private struct SuiteAntiSpamTestResult: View {
    let result: JSON
    var body: some View {
        let verdict = SuiteAntiSpamModel.verdict(result)
        VStack(alignment: .leading, spacing: 6) {
            Label(verdict.title, systemImage: verdict.blocked ? "xmark.shield.fill" : "checkmark.shield.fill")
                .foregroundStyle(verdict.blocked ? .red : .green)
                .font(.subheadline.bold())
            LabeledContent("Nach Bereinigung") { Text(result["cleaned"].string).font(.caption.monospaced()) }
            LabeledContent("Bereinigt", value: SuiteAntiSpamModel.changes(result))
            ForEach(Array(result["findings"].array.enumerated()), id: \.offset) { _, finding in
                SuiteAntiSpamFindingRow(finding: finding)
            }
        }
    }
}

private struct SuiteAntiSpamFindingRow: View {
    let finding: JSON
    var body: some View {
        let allowed = SuiteAntiSpamModel.flag(finding["allowed"])
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(finding["canonical"].string).font(.caption.monospaced())
                Text(finding["kindLabel"].string + " · " + finding["reason"].string).font(.caption2).foregroundStyle(.secondary)
            }
            Spacer()
            Text(allowed ? "Erlaubt" : "Blockiert").font(.caption.bold()).foregroundStyle(allowed ? .green : .orange)
        }
    }
}

private struct SuiteAntiSpamLogRow: View {
    let entry: JSON
    var body: some View {
        let date = Date(timeIntervalSince1970: Double(SuiteAntiSpamModel.number(entry["at"])) / 1000)
        VStack(alignment: .leading, spacing: 3) {
            Text(entry["player"].string + " · " + entry["reason"].string).font(.subheadline)
            Text(entry["message"].string).font(.caption.monospaced()).foregroundStyle(.secondary)
            Text(date, format: .dateTime.day().month().hour().minute()).font(.caption2).foregroundStyle(.tertiary)
        }
    }
}
