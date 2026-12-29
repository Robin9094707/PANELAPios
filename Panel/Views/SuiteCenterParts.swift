import SwiftUI

/// Shared look of the 6.0.0 admin pages: notice, loading, error and refresh in one place.
struct SuiteCenterPage: ViewModifier {
    @ObservedObject var loader: SuiteCenterLoader
    let title: String
    func body(content: Content) -> some View {
        content.panelScreen().navigationTitle(title).navigationBarTitleDisplayMode(.inline)
            .overlay { if !loader.loaded { if loader.error == nil { ProgressView() } else { ContentUnavailableView("Nicht geladen", systemImage: "wifi.exclamationmark", description: Text("Zum Wiederholen nach unten ziehen.")) } } }
            .safeAreaInset(edge: .bottom) {
                if !loader.notice.isEmpty {
                    Label(loader.notice, systemImage: "checkmark.circle.fill").font(.subheadline).padding(.horizontal, 16).padding(.vertical, 11)
                        .glassEffect(.regular, in: Capsule()).padding(.bottom, 8).padding(.horizontal, 16)
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                        .task(id: loader.notice) { do { try await Task.sleep(for: .seconds(4)); withAnimation { loader.notice = "" } } catch { } }
                }
            }
            .animation(.snappy, value: loader.notice)
            .refreshable { await loader.load() }
            .errorAlert($loader.error)
    }
}
extension View {
    func suiteCenterPage(_ loader: SuiteCenterLoader, _ title: String) -> some View { modifier(SuiteCenterPage(loader: loader, title: title)) }
}

struct SuiteChip: View {
    let text: String
    var tint: Color = .secondary
    var symbol: String? = nil
    var body: some View {
        HStack(spacing: 4) { if let symbol { Image(systemName: symbol) }; Text(text).lineLimit(1) }
            .font(.caption2.weight(.semibold)).foregroundStyle(tint)
            .padding(.horizontal, 8).padding(.vertical, 4).background(tint.opacity(0.14), in: Capsule())
    }
}

struct SuiteRowIcon: View {
    let symbol: String
    var tint: Color = .panelAccent
    var body: some View {
        Image(systemName: symbol).font(.system(size: 15, weight: .semibold)).foregroundStyle(.white)
            .frame(width: 32, height: 32).background(tint.gradient, in: RoundedRectangle(cornerRadius: 9, style: .continuous))
    }
}

/// One-time setup link: shown once, copied or shared, never stored.
struct SuiteSetupLinkSheet: View {
    let reply: JSON
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text(reply["setupLink"].string).font(.callout.monospaced()).textSelection(.enabled)
                    Button("Link kopieren", systemImage: "doc.on.doc") { Clipboard.copy(reply["setupLink"].string) }
                    ShareLink(item: reply["setupLink"].string) { Label("Link teilen", systemImage: "square.and.arrow.up") }
                } footer: { Text("Gilt \(max(1, reply["minutes"].whole / 60)) Stunden und genau einmal. Nur an diese Person geben.") }
                if !reply["username"].string.isEmpty { LabeledContent("Benutzername", value: reply["username"].string) }
            }.panelScreen().navigationTitle("Setup-Link").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Fertig") { dismiss() } } }
        }.presentationDetents([.medium, .large])
    }
}
struct SuiteReplyItem: Identifiable { let id = UUID(); let value: JSON }
