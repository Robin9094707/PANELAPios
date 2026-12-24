import SwiftUI
import UIKit

struct TeamPassword: View {
    let suite: SuiteAPI
    let row: JSON
    let kind: String
    let grant: Bool
    let didSave: () -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var phase
    @State private var proof = ""
    @State private var next = ""
    @State private var repeatValue = ""
    @State private var reset = true
    @State private var confirm = false
    @State private var busy = false
    @State private var error: String?
    @State private var generated = ""
    @State private var reveal = false
    @State private var copied = false

    private var game: Bool { kind == "minecraft" }
    private var label: String { game ? "Minecraft" : "Panel" }
    private var enabled: Bool { row[game ? "grantGame" : "grantPanel"].bool }
    private var operation: String { grant ? "password-grant" : reset ? "password-reset" : "password-set" }
    private var action: String {
        if grant { return enabled ? "Freigabe entziehen" : "Verwaltung erlauben" }
        return reset ? "Passwort zurücksetzen" : "Passwort ändern"
    }
    private var detail: String {
        if grant { return row["manager"].string + (enabled ? " verliert die Passwortverwaltung für dieses Konto." : " darf für dieses Konto ein neues Passwort festlegen und damit Zugriff erhalten.") }
        if game { return "Das persönliche Minecraft-Passwort wird ersetzt. Eine erneute Anmeldung im Spiel ist erforderlich." }
        return "Alle Sitzungen und Einrichtungslinks werden widerrufen. Beim nächsten Login muss ein eigenes Passwort gewählt werden. Zwei-Faktor-Schutz und Passkeys bleiben erhalten."
    }
    private var valid: Bool {
        !proof.isEmpty && (grant || reset || (next == repeatValue && next.utf16.count >= 12 && next.utf16.count <= (game ? 128 : 256)))
    }
    var body: some View {
        NavigationStack {
            Form {
                Section {
                    LabeledContent("Panel-Konto", value: row["username"].string)
                    if game { LabeledContent("Minecraft", value: row["minecraftName"].string.isEmpty ? row["minecraft"].string : row["minecraftName"].string) }
                }
                if generated.isEmpty { editor } else { result }
            }
            .navigationTitle(label + "-Passwort")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(generated.isEmpty ? "Abbrechen" : "Fertig") { generated = ""; dismiss() }.disabled(busy)
                }
            }
            .confirmationDialog(action + " · " + row["username"].string + "?", isPresented: $confirm, titleVisibility: .visible) {
                Button(action, role: .destructive) { Task { await save() } }
            } message: { Text(detail) }
            .errorAlert($error)
        }
        .interactiveDismissDisabled(busy || !generated.isEmpty)
        .onChange(of: phase) { _, value in if value != .active { reveal = false } }
    }
    @ViewBuilder private var editor: some View {
        if !grant {
            Section {
                Picker("Aktion", selection: $reset) {
                    Text("Generieren").tag(true)
                    Text("Selbst setzen").tag(false)
                }.pickerStyle(.segmented)
                if !reset {
                    SecureField("Neues Passwort", text: $next).textContentType(.newPassword)
                    SecureField("Wiederholen", text: $repeatValue).textContentType(.newPassword)
                    if !repeatValue.isEmpty && next != repeatValue { Text("Passwörter stimmen nicht überein.").foregroundStyle(.red) }
                }
            } footer: {
                Text(reset ? "Das neue Passwort wird einmalig angezeigt." : game ? "12–128 Zeichen. Die Servervorgabe kann länger sein." : "12–256 Zeichen.")
            }
        }
        Section {
            SecureField("Dein eigenes Panel-Passwort", text: $proof).textContentType(.password)
        } footer: { Text(detail) }
        Button { confirm = true } label: { Label(action, systemImage: "key.fill").frame(maxWidth: .infinity) }
            .buttonStyle(.glassProminent).controlSize(.large).disabled(!valid || busy).listRowBackground(Color.clear)
    }
    private var result: some View {
        Section {
            Button(reveal ? "Ausblenden" : "Neues Passwort anzeigen", systemImage: reveal ? "eye.slash" : "eye") { reveal.toggle() }
            if reveal { Text(verbatim: generated).font(.body.monospaced()).privacySensitive() }
            Button(copied ? "Kopiert" : "Passwort kopieren", systemImage: "doc.on.doc") {
                UIPasteboard.general.setItems([["public.utf8-plain-text": generated]], options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(60)])
                copied = true
            }
        } footer: { Text("Nur hier verfügbar. Privat weitergeben. Die lokale Kopie in der Zwischenablage läuft nach einer Minute ab.") }
    }
    private func save() async {
        guard !busy && valid else { return }
        busy = true
        defer { busy = false; proof = ""; next = ""; repeatValue = "" }
        var body: [String: JSON] = ["operation": .string(operation), "kind": .string(kind), "username": row["username"], "current": .string(proof), "minecraft": row["minecraft"]]
        if grant { body["enabled"] = .bool(!enabled); body["manager"] = row["manager"] }
        else if !reset { body["next"] = .string(next) }
        do {
            let response = try await suite.request("admin-access", method: "POST", body: .object(body))
            generated = response["generated"].string
            Feedback.success()
            didSave()
            if generated.isEmpty { dismiss() }
        } catch { self.error = error.localizedDescription }
    }
}
