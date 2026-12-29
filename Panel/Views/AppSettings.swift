import SwiftUI

/// 6.0.0: settings grouped by topic, with one page per topic instead of one long form.
struct SettingsView: View {
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var updates = AppUpdateCenter.shared
    @Environment(\.dismiss) private var dismiss
    @AppStorage("appearance") private var appearance = "system"
    @State private var redeemSetup = false
    var body: some View {
        NavigationStack {
            List {
                Section {
                    NavigationLink { AppUpdateView() } label: {
                        HStack(spacing: 14) {
                            Image("PreviewAppIcon").resizable().scaledToFit().frame(width: 54, height: 54).clipShape(RoundedRectangle(cornerRadius: 13))
                            VStack(alignment: .leading, spacing: 3) {
                                Text("Simplex Panel").font(.headline)
                                Text("Version " + WhatsNew.current).font(.subheadline).foregroundStyle(.secondary)
                            }
                            Spacer()
                            if let offer = updates.available { SuiteChip(text: offer.app.version + " verfügbar", tint: .orange) }
                        }.padding(.vertical, 4)
                    }.accessibilityIdentifier("settingsUpdate")
                    if let release = WhatsNew.release(for: WhatsNew.current) {
                        NavigationLink { WhatsNewView(release: release, embedded: true) } label: { row("Was ist neu", "sparkles", .purple) }.accessibilityIdentifier("settingsWhatsNew")
                    }
                }
                Section("Aussehen") {
                    Picker(selection: $appearance) { Text("System").tag("system"); Text("Hell").tag("light"); Text("Dunkel").tag("dark") } label: { row("Hell oder dunkel", "circle.lefthalf.filled", .gray) }
                    NavigationLink { AppearanceSettingsView() } label: { row("Farben, Liquid Glass & Icon", "paintpalette.fill", .pink) }
                    NavigationLink { WidgetSettingsView() } label: { row("Widgets", "square.grid.2x2.fill", .blue) }
                }
                Section("App") {
                    NavigationLink { AppBehaviorSettingsView() } label: { row("Bedienung & Editor", "hand.tap.fill", .orange) }
                    Toggle(isOn: $store.biometricLock) { row("Mit Face ID oder Code sperren", "faceid", .green) }
                    TransferLink()
                }
                Section("Zugänge") {
                    Button { redeemSetup = true } label: { row("Setup-Link einlösen", "link.badge.plus", .teal) }.buttonStyle(.plain)
                    NavigationLink { SavedPanelsView() } label: {
                        HStack { row("Gespeicherte Panels", "server.rack", .indigo); Spacer(); Text(String(store.profiles.count)).foregroundStyle(.secondary) }
                    }
                    if let api = store.api {
                        NavigationLink { if api.amp != nil { AMPAccountView(api: api) } else { AccountView(api: api) } } label: { row(api.amp == nil ? "Account & Sicherheit" : "AMP-Zugang", "person.badge.key.fill", .red) }
                    }
                }
                Section { Text("Unabhängiger Client für Pterodactyl und CubeCoders AMP. Funktionen und Limits richten sich nach deinem Hoster und deinen Panel-Berechtigungen.").font(.footnote).foregroundStyle(.secondary) }
            }
            .panelScreen().navigationTitle("Einstellungen")
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Fertig") { dismiss() } } }
            .sheet(isPresented: $redeemSetup) { SuiteSetupRedeemView().environmentObject(store) }
        }
    }
    private func row(_ title: String, _ symbol: String, _ tint: Color) -> some View {
        HStack(spacing: 12) { SuiteRowIcon(symbol: symbol, tint: tint); Text(title).foregroundStyle(.primary) }.contentShape(Rectangle())
    }
}

struct AppBehaviorSettingsView: View {
    @AppStorage("syntaxColors") private var syntaxColors = true
    @AppStorage("haptics") private var haptics = true
    @AppStorage("suite.playerHeads") private var playerHeads = true
    @AppStorage("theme.launchAnimation") private var launchAnimation = true
    var body: some View {
        Form {
            Section { Toggle("Syntaxfarben im Texteditor", isOn: $syntaxColors); Toggle("Haptisches Feedback", isOn: $haptics) }
            Section { Toggle("Startanimation", isOn: $launchAnimation) } footer: { Text("Entfällt automatisch bei „Bewegung reduzieren“.") }
            Section { Toggle("Spielerköpfe anzeigen", isOn: $playerHeads) } footer: { Text("Lädt öffentliche Avatare von Java-Spielern über mc-heads.net. Bedrock-Spieler zeigen weiterhin ihr Plattformsymbol.") }
        }.panelScreen().navigationTitle("Bedienung & Editor").navigationBarTitleDisplayMode(.inline)
    }
}

struct SavedPanelsView: View {
    @EnvironmentObject private var store: AppStore
    @State private var remove: PanelProfile?
    var body: some View {
        List {
            ForEach(store.profiles) { profile in
                HStack {
                    VStack(alignment: .leading, spacing: 2) { Text(profile.name).font(.headline); Text(profile.provider.title + " · " + profile.url).font(.caption).foregroundStyle(.secondary) }
                    Spacer()
                    Button("Entfernen", systemImage: "trash", role: .destructive) { remove = profile }.labelStyle(.iconOnly).buttonStyle(.borderless)
                }
            }
            if store.profiles.isEmpty { ContentUnavailableView("Noch kein Panel gespeichert", systemImage: "server.rack") }
        }.panelScreen().navigationTitle("Gespeicherte Panels").navigationBarTitleDisplayMode(.inline)
            .confirmationDialog("Gespeicherten Zugang entfernen?", isPresented: Binding(get: { remove != nil }, set: { if !$0 { remove = nil } }), titleVisibility: .visible) {
                Button("Zugang entfernen", role: .destructive) { if let profile = remove { store.remove(profile) }; remove = nil }
            } message: { Text("Der lokale API-Schlüssel wird gelöscht. Dein Server bleibt bestehen.") }
    }
}
