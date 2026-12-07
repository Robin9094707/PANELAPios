import SwiftUI
import WebKit

/// 5.21.0: Weltansicht – 2D-Karte, begehbare 3D-Welt mit Texturen und Live-Positionen.
/// Der Renderer ist derselbe wie im Webpanel (web/world.js aus dem Plugin); alle Daten laufen über die gepinnte Suite-Verbindung.
struct SuiteWorldViewerView: View {
    let suite: SuiteAPI
    var focus: String? = nil
    @State private var script: String?
    @State private var info: JSON = .null
    @State private var error: String?
    @State private var mode = "map"
    @State private var askTextures = false
    @State private var notice: String?
    @State private var reload = UUID()

    private var textures: JSON { info["textures"] }

    var body: some View {
        ZStack {
            if let script {
                SuiteWorldWebView(suite: suite, page: SuiteShieldModel.viewerPage(script: script, focus: focus, mode: focus == nil ? mode : "3d", canTeleport: suite.can("world-viewer.teleport")))
                    .id(reload)
                    .ignoresSafeArea(edges: .bottom)
            } else if let error {
                ContentUnavailableView("Weltansicht nicht verfügbar", systemImage: "map", description: Text(error))
            } else {
                ProgressView("Lade Weltansicht …")
            }
        }
        .background(Color(red: 0.04, green: 0.06, blue: 0.13))
        .navigationTitle("Weltansicht")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Menu {
                    Button { reload = UUID() } label: { Label("Neu laden", systemImage: "arrow.clockwise") }
                    if suite.can("world-viewer.textures"), textures["state"].string != "minecraft" {
                        Button { askTextures = true } label: { Label("Echte Minecraft-Texturen laden", systemImage: "square.grid.3x3.fill") }
                    }
                    if !textures["message"].string.isEmpty { Text(textures["message"].string) }
                } label: { Label("Optionen", systemImage: "ellipsis.circle") }
            }
        }
        .alert("Minecraft-Texturen laden?", isPresented: $askTextures) {
            Button("Abbrechen", role: .cancel) { }
            Button("Laden") { Task { await loadTextures() } }
        } message: {
            Text("Die Suite lädt den offiziellen Minecraft-Client \(textures["version"].string) von Mojang (ca. 30 MB), entnimmt nur die Blocktexturen und löscht die Datei danach. Es gelten die Mojang-Nutzungsbedingungen (EULA).")
        }
        .overlay(alignment: .top) {
            if let notice { Text(notice).font(.footnote.weight(.semibold)).padding(10).background(.ultraThinMaterial, in: Capsule()).padding(.top, 60).transition(.opacity) }
        }
        .task { await load() }
    }

    private func load() async {
        guard suite.features.contains("world-viewer-v1") else { error = "Benötigt Admin Suite 10.28.0 oder neuer."; return }
        guard suite.can("data.world-viewer") else { error = "Dein Zugang hat keine Freigabe für data.world-viewer."; return }
        guard !suite.demo else { error = "Im Demomodus nicht verfügbar."; return }
        do {
            info = try await suite.request("world/info")
            let data = try await suite.raw("world/viewer.js")
            guard let text = String(data: data, encoding: .utf8), text.contains("SimplexWorld") else { error = "Renderer konnte nicht geladen werden."; return }
            script = text
        } catch {
            if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription }
        }
    }

    private func loadTextures() async {
        do {
            _ = try await suite.post("world", ["operation": .string("textures"), "accept": .bool(true)])
            withAnimation { notice = "Texturen werden erstellt – in etwa einer Minute neu laden." }
            try? await Task.sleep(for: .seconds(4))
            withAnimation { notice = nil }
        } catch { withAnimation { notice = error.localizedDescription } }
    }
}

struct SuiteWorldWebView: UIViewRepresentable {
    let suite: SuiteAPI
    let page: String

    func makeCoordinator() -> SuiteWorldBridge { SuiteWorldBridge(suite: suite) }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.userContentController.addScriptMessageHandler(context.coordinator, contentWorld: .page, name: "suite")
        config.allowsInlineMediaPlayback = false
        let web = WKWebView(frame: .zero, configuration: config)
        web.isOpaque = false
        web.backgroundColor = .clear
        web.scrollView.isScrollEnabled = false
        web.scrollView.contentInsetAdjustmentBehavior = .never
        web.navigationDelegate = context.coordinator
        web.loadHTMLString(page, baseURL: nil)
        return web
    }

    func updateUIView(_ view: WKWebView, context: Context) { }

    static func dismantleUIView(_ view: WKWebView, coordinator: SuiteWorldBridge) {
        view.evaluateJavaScript("window.viewer&&window.viewer.destroy()", completionHandler: nil)
        view.configuration.userContentController.removeScriptMessageHandler(forName: "suite", contentWorld: .page)
        view.stopLoading()
    }
}

/// Answers the renderer's data requests with the app's authenticated, certificate-pinned Suite connection.
@MainActor final class SuiteWorldBridge: NSObject, WKScriptMessageHandlerWithReply, WKNavigationDelegate {
    private let suite: SuiteAPI
    init(suite: SuiteAPI) { self.suite = suite }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage, replyHandler: @escaping (Any?, String?) -> Void) {
        guard let request = SuiteShieldModel.bridgeRequest(message.body) else { replyHandler(nil, "Anfrage abgelehnt"); return }
        let rawBody = (message.body as? [String: Any])?["body"]
        Task { @MainActor in
            do {
                switch request.kind {
                case "bytes":
                    let data = try await suite.raw(request.path, query: request.query)
                    replyHandler(data.base64EncodedString(), nil)
                case "post":
                    // Sent as-is: decoding into JSON first would turn coordinates 0/1 into true/false.
                    let bodyData = try JSONSerialization.data(withJSONObject: rawBody ?? [:])
                    let result = try await suite.upload(request.path, query: [:], data: bodyData, contentType: "application/json")
                    replyHandler(Self.text(result), nil)
                default:
                    // 5.21.1: JSON is passed through unchanged – re-encoding could alter numbers the renderer relies on.
                    let data = try await suite.raw(request.path, query: request.query)
                    replyHandler(String(data: data, encoding: .utf8) ?? "null", nil)
                }
            } catch {
                replyHandler(nil, error.localizedDescription)
            }
        }
    }

    private static func text(_ value: JSON) -> String {
        (try? JSONEncoder().encode(value)).flatMap { String(data: $0, encoding: .utf8) } ?? "null"
    }

    /// The page is a local string; links never navigate away.
    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        decisionHandler(action.navigationType == .other && (action.request.url?.scheme == "about" || action.request.url == nil) ? .allow : .cancel)
    }
}
