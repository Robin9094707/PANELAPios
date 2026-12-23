import SwiftUI

enum TeamAccess {
    static func title(_ item: JSON) -> String {
        item["title"].string.isEmpty ? item["id"].string : item["title"].string
    }

    static func needsReview(_ row: JSON) -> Bool {
        !row["enabled"].bool || row["pausedUntil"].double > 0 || !row["missing"].string.isEmpty || row["mustChange"].bool
    }

    static func selection(_ values: Set<String>, scope: [String]) -> [String] {
        values.intersection(scope).sorted()
    }
}

struct TeamInvite: View {
    let suite: SuiteAPI
    let catalog: [JSON]
    let reload: () async -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var rights = Set<String>()
    @State private var recruit = false
    @State private var search = ""
    @State private var busy = false
    @State private var confirm = false
    @State private var error: String?
    @State private var secret = ""
    @State private var reveal = false
    @State private var copied = false

    private var groups: [String: [JSON]] {
        let matches = catalog.filter { item in
            search.isEmpty || (TeamAccess.title(item) + " " + item["id"].string + " " + item["group"].string).localizedStandardContains(search)
        }
        return Dictionary(grouping: matches) { $0["group"].string }
    }

    var body: some View {
        NavigationStack {
            Group {
                if secret.isEmpty { editor } else { credentials }
            }
            .navigationTitle(secret.isEmpty ? "Admin hinzufügen" : "Zugang erstellt")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(secret.isEmpty ? "Abbrechen" : "Fertig") { secret = ""; dismiss() }.disabled(busy)
                }
            }
            .confirmationDialog("Konto für " + name + " erstellen?", isPresented: $confirm, titleVisibility: .visible) {
                Button("Admin hinzufügen") { Task { await create() } }
            } message: {
                Text(String(rights.count) + " Rechte. " + (recruit ? "Darf weitere Admins hinzufügen." : "Darf keine weiteren Admins hinzufügen."))
            }
            .errorAlert($error)
        }.interactiveDismissDisabled(busy || !secret.isEmpty)
    }

    private var editor: some View {
        Form {
            Section {
                TextField("Benutzername", text: $name).autocorrectionDisabled().textInputAutocapitalization(.never)
                Toggle("Weitere Admins hinzufügen", isOn: $recruit)
            } footer: {
                Text("Das neue Panel-Konto kann höchstens die eigenen freigegebenen Rechte weitergeben. Minecraft-OP bleibt unverändert.")
            }
            Section {
                TextField("Rechte suchen", text: $search)
                Button("Auswahl leeren") { rights.removeAll() }.disabled(rights.isEmpty)
            } header: { Text("Ausgewählt · " + String(rights.count)) }
            let grouped = groups
            ForEach(grouped.keys.sorted(), id: \.self) { key in
                DisclosureGroup(key.isEmpty ? "Weitere" : key) {
                    ForEach(grouped[key] ?? [], id: \.["id"].string) { item in
                        Toggle(isOn: binding(item["id"].string)) {
                            VStack(alignment: .leading) {
                                Text(TeamAccess.title(item))
                                Text(item["id"].string).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }
        }
        .disabled(busy)
        .safeAreaInset(edge: .bottom) {
            Button { confirm = true } label: {
                Label("Prüfen · " + String(rights.count) + " Rechte", systemImage: "person.badge.plus")
                    .frame(maxWidth: .infinity)
            }.buttonStyle(.glassProminent).controlSize(.large).padding()
                .disabled(busy || rights.isEmpty || name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
    }

    private var credentials: some View {
        Form {
            Section("Erste Anmeldung") {
                LabeledContent("Konto", value: name)
                Button(reveal ? "Passwort ausblenden" : "Startpasswort zeigen", systemImage: reveal ? "eye.slash" : "eye") { reveal.toggle() }
                if reveal { Text(verbatim: secret).font(.body.monospaced()).privacySensitive() }
                Button(copied ? "Kopiert" : "Startpasswort kopieren", systemImage: "doc.on.doc") {
                    Clipboard.copy(secret)
                    copied = true
                }
            }
            Text("Nur jetzt verfügbar. Privat weitergeben. Bei der ersten Anmeldung muss ein eigenes Passwort festgelegt werden.").foregroundStyle(.secondary)
        }
    }
    private func binding(_ id: String) -> Binding<Bool> {
        Binding(get: { rights.contains(id) }, set: { on in
            if on { rights.insert(id) } else { rights.remove(id) }
        })
    }
    private func create() async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        do {
            let body: [String: JSON] = ["operation": .string("invite"), "username": .string(name), "recruit": .bool(recruit), "rights": .array(rights.sorted().map(JSON.string))]
            let result = try await suite.request("admin-access", method: "POST", body: .object(body))
            name = result["username"].string
            secret = result["initialPassword"].string
            Feedback.success()
            await reload()
        } catch { self.error = error.localizedDescription }
    }
}

struct TeamAccountLabel: View {
    let row: JSON
    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: row["owner"].bool ? "crown.fill" : row["canRecruit"].bool ? "person.2.badge.plus.fill" : "person.fill")
                .foregroundStyle(row["owner"].bool ? Color.orange : Color.mint)
                .frame(width: 42, height: 42).glassEffect(.regular, in: Circle())
            VStack(alignment: .leading, spacing: 4) {
                Text(row["username"].string).font(.headline)
                Text(row["owner"].bool ? "Hauptadmin" : row["canRecruit"].bool ? "Darf Admins hinzufügen" : "Teammitglied").font(.subheadline)
                if !row["manager"].string.isEmpty { Text("Team von " + row["manager"].string).font(.caption).foregroundStyle(.secondary) }
                AdminAccessStateLabel(row: row).font(.caption)
            }
        }.padding(.vertical, 4)
    }
}
