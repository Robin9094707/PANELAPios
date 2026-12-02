import SwiftUI
import UniformTypeIdentifiers

struct SuiteStructuresView: View {
    let suite: SuiteAPI
    @State private var response: JSON = .null
    @State private var query = ""
    @State private var shield = false
    @State private var uploadOpen = false
    @State private var busy = false
    @State private var error: String?
    @State private var notice = ""
    @State private var pending: StructureAction?

    private var job: JSON { response["job"] }
    private var editing: Bool {
        let stage = job["stage"].string
        return !stage.isEmpty && stage != "done" && stage != "failed"
    }

    private struct StructureAction {
        let operation: String
        let row: JSON
        var title: String {
            switch operation {
            case "undo": return "Platzierung rückgängig machen?"
            case "forget": return "Aus der Liste entfernen?"
            default: return row["protected"].bool ? "Schutz deaktivieren?" : "Schutz aktivieren?"
            }
        }
        var detail: String {
            operation == "undo" ? "Die bisherigen Blöcke werden wiederhergestellt, sofern die Platzierung unverändert ist."
            : operation == "forget" ? "Die Blöcke bleiben in der Welt. Schutz und Rückgängig-Daten werden entfernt."
            : row["name"].string
        }
    }

    var body: some View {
        List {
            if response == .null && busy { ProgressView("Bauwerkzeuge laden …") }
            if response != .null {
                Section("Vorschau") {
                    Label(response["online"].bool ? "Verknüpftes Minecraft-Konto online" : "Minecraft-Konto verbinden und dem Server beitreten",
                        systemImage: response["online"].bool ? "checkmark.circle.fill" : "link")
                    if response["mayProtect"].bool { Toggle("Mit Strukturschutz platzieren", isOn: $shield) }
                    if !notice.isEmpty { Text(notice).font(.footnote).foregroundStyle(.secondary) }
                }
                progress
                files
                placements
            }
        }
        .panelScreen()
        .navigationTitle("Bauwerkzeuge")
        .searchable(text: $query, prompt: "Datei oder Platzierung suchen")
        .toolbar {
            if response["mayUpload"].bool {
                ToolbarItem(placement: .primaryAction) {
                    Button("Datei hochladen", systemImage: "square.and.arrow.up") { uploadOpen = true }.disabled(busy)
                }
            }
        }
        .task { await load(); await watchProgress() }
        .refreshable { await load() }
        .errorAlert($error)
        .fileImporter(isPresented: $uploadOpen, allowedContentTypes: [.data]) { result in
            Task { await upload(result) }
        }
        .confirmationDialog(pending?.title ?? "Änderung bestätigen", isPresented: Binding(
            get: { pending != nil }, set: { if !$0 { pending = nil } }
        ), titleVisibility: .visible, presenting: pending) { action in
            Button("Bestätigen", role: action.operation == "protect" ? nil : .destructive) {
                Task { await change(action) }
            }
            Button("Abbrechen", role: .cancel) {}
        } message: { action in Text(action.detail) }
    }

    @ViewBuilder private var progress: some View {
        if !job["stage"].string.isEmpty {
            Section(editing ? "Laufende Strukturaktion" : "Letzte Strukturaktion") {
                if editing {
                    ProgressView(value: job["processed"].double, total: max(1, job["total"].double)) {
                        Text(job["message"].string)
                    }.tint(.accentColor)
                } else {
                    Label(job["message"].string + " · " + job["name"].string,
                          systemImage: job["stage"].string == "done" ? "checkmark.circle" : "exclamationmark.triangle")
                }
            }
        }
    }

    private var files: some View {
        Section {
            let names = response["files"].array.map(\.string).filter { matches($0) }
            if names.isEmpty { Text("Keine Strukturdateien gefunden").foregroundStyle(.secondary) }
            ForEach(names, id: \.self) { name in
                Button { Task { await preview(name) } } label: {
                    Label(name, systemImage: "doc.zipper")
                }.disabled(busy || !response["online"].bool || !response["mayPlace"].bool)
            }
        } header: { Text("Dateien") } footer: {
            if response["maxBlocks"].int > 0 {
                Text("Bis zu \(response["maxBlocks"].int.formatted()) Nicht-Luft-Blöcke pro Struktur.")
            }
            Text("Java-NBT, Sponge .schem, Litematica und Bedrock .mcstructure (Grundblöcke). Alte .schematic erfordern WorldEdit oder FAWE. Vorschauen laufen zwei Minuten.")
        }
    }

    private var placements: some View {
        Section("Platzierungen") {
            ForEach(response["placements"].array.filter { matches($0["name"].string + " " + $0["world"].string) }, id: \.["id"].string) { row in
                DisclosureGroup {
                    LabeledContent("Welt", value: row["world"].string)
                    LabeledContent("Position", value: ["x", "y", "z"].map { row[$0].string }.joined(separator: " / "))
                    LabeledContent("Erstellt von", value: row["actor"].string)
                    if !row["complete"].bool {
                        Label(editing && job["id"] == row["id"] ? "Platzierung läuft" : "Unterbrochene Platzierung",
                              systemImage: editing && job["id"] == row["id"] ? "clock" : "exclamationmark.triangle")
                    }
                    if response["mayProtect"].bool {
                        Button(row["protected"].bool ? "Schutz deaktivieren" : "Schutz aktivieren") {
                            pending = StructureAction(operation: "protect", row: row)
                        }.disabled(busy || editing)
                    }
                    if response["mayUndo"].bool {
                        Button("Rückgängig machen", role: .destructive) { pending = StructureAction(operation: "undo", row: row) }.disabled(busy || editing)
                        Button("Aus der Liste entfernen", role: .destructive) { pending = StructureAction(operation: "forget", row: row) }.disabled(busy || editing)
                    }
                } label: {
                    VStack(alignment: .leading) {
                        Label(row["name"].string, systemImage: row["protected"].bool ? "shield.fill" : "cube.fill")
                        Text("\(row["count"].int) Blöcke · " + row["world"].string).font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
        }
    }

    private func matches(_ text: String) -> Bool { query.isEmpty || text.localizedCaseInsensitiveContains(query) }

    private func load() async {
        busy = true
        defer { busy = false }
        do { response = try await suite.request("structures") }
        catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }

    private func watchProgress() async {
        while !Task.isCancelled {
            do {
                try await Task.sleep(for: .seconds(editing ? 2 : 5))
                if !busy && response["job"] != .null {
                    response = try await suite.request("structures")
                }
            } catch {
                if Task.isCancelled || RequestFailure.isCancellation(error) { return }
            }
        }
    }

    private func preview(_ file: String) async {
        busy = true
        defer { busy = false }
        do {
            let result = try await suite.post("structures", ["operation": .string("preview"), "name": .string(file), "protected": .bool(shield)])
            notice = result["description"].string + " /sas struktur bestätigen"
            Feedback.success()
        } catch { self.error = error.localizedDescription }
    }

    private func change(_ action: StructureAction) async {
        busy = true
        defer { busy = false }
        do {
            _ = try await suite.post("structures", ["operation": .string(action.operation), "id": action.row["id"],
                "confirmed": .bool(true), "protected": .bool(!action.row["protected"].bool)])
            Feedback.success()
            await load()
        } catch { self.error = error.localizedDescription }
    }

    private func upload(_ result: Result<URL, Error>) async {
        busy = true
        defer { busy = false }
        do {
            let url = try result.get()
            let accessing = url.startAccessingSecurityScopedResource()
            defer { if accessing { url.stopAccessingSecurityScopedResource() } }
            let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            guard size > 0 && size <= 8 * 1024 * 1024 else { throw PanelError(message: "Strukturdatei muss kleiner als 8 MiB sein.") }
            let bytes = try Data(contentsOf: url)
            _ = try await suite.upload("structures/upload", query: ["name": url.lastPathComponent], data: bytes, contentType: "application/octet-stream")
            Feedback.success()
            await load()
        } catch { self.error = error.localizedDescription }
    }
}
