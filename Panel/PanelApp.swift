import SwiftUI

@main struct PanelApp: App {
    @UIApplicationDelegateAdaptor(PanelAppDelegate.self) private var appDelegate
    @StateObject private var transfers = TransferManager.shared
    @StateObject private var store = AppStore()
    @StateObject private var workspace = WorkspaceStore()
    @Environment(\.scenePhase) private var scenePhase
    @AppStorage("theme.primary") private var themePrimary = "008F83"
    @AppStorage("theme.secondary") private var themeSecondary = "7046BA"
    @AppStorage("appearance") private var appearance = "system"
    @AppStorage(WhatsNew.lastSeenKey) private var whatsNewSeen = ""
    @State private var whatsNew: WhatsNewRelease?
    @ObservedObject private var updates = AppUpdateCenter.shared
    @AppStorage("theme.launchAnimation") private var launchAnimation = true
    @State private var launching = !ProcessInfo.processInfo.arguments.contains("--demo")
    @StateObject private var adPosts = AdPostInbox.shared
    @ObservedObject private var suiteNavigation = SuiteNavigationInbox.shared
    var body: some Scene {
        WindowGroup {
            Group {
                if store.locked { UnlockView() }
                else { HomeView() }
            }.environmentObject(store).environmentObject(workspace).tint(Color.panelAccent)
                .preferredColorScheme(appearance == "dark" ? .dark : appearance == "light" ? .light : nil)
                .onChange(of: store.locked) { _, locked in if !locked && scenePhase == .active { ServerActivityManager.shared.resume(api: store.api, servers: store.servers) } }
                .onChange(of: store.servers) { _, servers in if scenePhase == .active { ServerActivityManager.shared.resume(api: store.api, servers: servers) } }
                .errorAlert($store.error)
                .sheet(item: $whatsNew, onDismiss: { whatsNewSeen = WhatsNew.current }) { WhatsNewView(release: $0).presentationDetents([.large]) }
                .task(id: store.locked) { presentWhatsNewIfNeeded(); await updates.checkIfDue() }
                .fullScreenCover(isPresented: Binding(get: { updates.required != nil && !store.locked }, set: { if !$0 { updates.required = nil } })) {
                    NavigationStack { AppUpdateView(forced: true) }.tint(Color.panelAccent)
                }
                .privacySensitive()
                .onOpenURL { url in if SuiteNavigationInbox.shared.open(url) { return }; if adPosts.open(url) { return }; _ = SuiteSetupInbox.shared.open(url) }
                .onChange(of: suiteNavigation.request?.id) { _, id in if id != nil { whatsNew = nil; adPosts.prompt = nil } }
                // 4.8.0 Werbe-Zentrale: a Bark tap copies the ad and opens the place; this sheet only appears when asked or offline.
                .sheet(item: $adPosts.prompt) { AdPostPromptView(prompt: $0) }
                .overlay { if launching && launchAnimation { LaunchAnimationView(visible: $launching).transition(.opacity).zIndex(10) } }
                .overlay { if scenePhase == .background { PanelBackground().overlay { Image(systemName: "server.rack").font(.system(size: 60)).foregroundStyle(.teal) } } }
                .onChange(of: scenePhase, initial: true) { _, phase in
                    if phase == .background { transfers.persist(force: true); ServerActivityManager.shared.suspend(); store.lock() }
                    if phase == .active { Task { await store.resume(); ServerActivityManager.shared.resume(api: store.api, servers: store.servers) } }
                }
        }
        .backgroundTask(.appRefresh(ServerActivityManager.refreshIdentifier)) { await ServerActivityManager.shared.refreshInBackground() }
    }
    /// Shown once per updated version after unlocking; fresh installs and UI tests skip it.
    func presentWhatsNewIfNeeded() {
        guard !store.locked, whatsNew == nil, suiteNavigation.request == nil else { return }
        let arguments = ProcessInfo.processInfo.arguments, current = WhatsNew.current
        if arguments.contains("--whats-new") { whatsNew = WhatsNew.release(for: current); return }
        if arguments.contains("--demo") { return }
        let defaults = UserDefaults.standard
        let existing = defaults.object(forKey: "profiles") != nil || defaults.object(forKey: "adminSuite.connections.v1") != nil
        if WhatsNew.shouldPresent(current: current, lastSeen: whatsNewSeen, existingUser: existing) { whatsNew = WhatsNew.release(for: current) }
        else if whatsNewSeen != current { whatsNewSeen = current }
    }
}
struct UnlockView: View {
    @EnvironmentObject private var store: AppStore
    var body: some View {
        VStack(spacing: 24) {
            Image(systemName: "lock.shield").font(.system(size: 64)).foregroundStyle(.teal)
            Text("Dein Panel. Sicher.").font(.largeTitle.bold())
            Button("Entsperren", systemImage: "faceid") { Task { await store.unlock() } }.buttonStyle(.glassProminent)
        }.frame(maxWidth: .infinity, maxHeight: .infinity).background { PanelBackground() }
    }
}

