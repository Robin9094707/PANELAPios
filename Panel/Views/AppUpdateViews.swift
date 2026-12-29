import SwiftUI

/// 6.0.0: update page in the settings and full screen when a server requires a newer app.
struct AppUpdateView: View {
    var forced = false
    @ObservedObject private var center = AppUpdateCenter.shared
    @AppStorage(AppUpdateCenter.automaticKey) private var automatic = true
    @State private var share: ShareItem?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        Form {
            header
            if center.available != nil || forced { installSection }
            if let notes = center.available?.app.notes, !notes.isEmpty { Section("Neu in dieser Version") { Text(notes).font(.callout).textSelection(.enabled) } }
            sourceSection
            if forced {
                Section { Button("Ohne Admin Suite weiter") { center.required = nil; dismiss() } } footer: { Text("Hosting-Panel, Konsole und Dateien funktionieren weiter. Die Admin Suite bleibt bis zum Update gesperrt.") }
            } else {
                Section { Toggle("Automatisch nach Updates suchen", isOn: $automatic) }
            }
        }
        .panelScreen().navigationTitle(forced ? "Update erforderlich" : "App-Update").navigationBarTitleDisplayMode(.inline)
        .toolbar { ToolbarItem(placement: .primaryAction) { Button("Prüfen", systemImage: "arrow.clockwise") { Task { await center.check() } }.disabled(center.checking) } }
        .task { if center.offer == nil || forced { await center.check(quiet: !forced) } }
        .sheet(item: $share) { ShareSheet(url: $0.url) }
        .errorAlert($center.error)
    }
    private var header: some View {
        Section {
            HStack(spacing: 14) {
                Image("PreviewAppIcon").resizable().scaledToFit().frame(width: 58, height: 58).clipShape(RoundedRectangle(cornerRadius: 14))
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).font(.headline)
                    Text(detail).font(.subheadline).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                if center.checking { ProgressView() }
            }.padding(.vertical, 4)
            if forced, let message = center.required { Text(message).font(.callout) }
        }
    }
    private var title: String { center.available.map { "Version " + $0.app.version } ?? "Simplex Panel ist aktuell" }
    private var detail: String {
        if center.available != nil { return "Installiert: " + center.current }
        guard let date = center.checkedAt else { return "Version " + center.current }
        return "Version " + center.current + " · geprüft " + date.formatted(date: .abbreviated, time: .shortened)
    }
    private var installers: [AppInstaller] { AppInstaller.allCases.sorted { $0.installed && !$1.installed } }
    private var installSection: some View {
        Section {
            ForEach(installers) { installer in
                Button { open(installer.install(center.offer?.app.url ?? ""), installer) } label: {
                    HStack {
                        Label("Mit \(installer.title) installieren", systemImage: "square.and.arrow.down.fill")
                        Spacer()
                        if !installer.installed { Text("Nicht installiert").font(.caption).foregroundStyle(.secondary) }
                    }
                }.disabled(!installer.installed || center.offer == nil)
            }
            Button { Task { if let url = await center.download() { share = ShareItem(url: url) } } } label: {
                HStack { Label("IPA laden und teilen", systemImage: "square.and.arrow.up"); Spacer(); if center.downloading { ProgressView() } }
            }.disabled(center.downloading || center.offer == nil)
            Link(destination: AppOffer.page) { Label("Auf GitHub öffnen", systemImage: "safari") }
        } header: { Text("Installieren") } footer: { Text("Die neue Version ersetzt die alte. Zugänge und Einstellungen bleiben erhalten, wenn du mit demselben Zertifikat signierst.") }
    }
    private var sourceSection: some View {
        Section {
            ForEach(AppInstaller.allCases.filter { $0.installed && $0.addSource(AppOffer.source) != nil }) { installer in
                Button("Quelle zu \(installer.title) hinzufügen", systemImage: "plus.circle") { open(installer.addSource(AppOffer.source), installer) }
            }
            Button("Quellen-Link kopieren", systemImage: "link") { Clipboard.copy(AppOffer.source) }
        } header: { Text("Update-Quelle") } footer: { Text("Einmal in Feather, SideStore oder AltStore eintragen, dann erscheinen neue Versionen auch dort.") }
    }
    private func open(_ url: URL?, _ installer: AppInstaller) {
        guard let url else { return }
        UIApplication.shared.open(url) { done in if !done { Task { @MainActor in center.error = installer.title + " konnte nicht geöffnet werden." } } }
    }
}

/// Slim home-screen banner, only visible when a newer version exists.
struct AppUpdateBanner: View {
    @ObservedObject private var center = AppUpdateCenter.shared
    let open: () -> Void
    var body: some View {
        if let offer = center.available {
            Button(action: open) {
                HStack(spacing: 12) {
                    Image(systemName: "arrow.down.circle.fill").font(.title2).foregroundStyle(Color.panelAccent)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("App-Update \(offer.app.version)").font(.headline)
                        Text("Tippen, um es zu installieren").font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer(); Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
                }.frame(maxWidth: .infinity, alignment: .leading).card()
            }.buttonStyle(.plain).accessibilityIdentifier("appUpdateBanner")
        }
    }
}
