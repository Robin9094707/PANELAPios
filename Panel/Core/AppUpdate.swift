import Foundation
import CryptoKit
import UIKit

/// 6.0.0: the app looks for its own newest release on GitHub and hands the IPA to a sideloading app.
/// The release publishes `update.json` (this model) and `source.json` (Feather, AltStore, SideStore).
struct AppOffer: Codable, Equatable {
    struct App: Codable, Equatable {
        var version: String
        var build: String?
        var minimum: String?
        var url: String
        var sha256: String?
        var size: Int64?
        var notes: String?
    }
    var app: App
    static let repository = "https://github.com/Robin9094707/PANELAPios"
    static let index = URL(string: repository + "/releases/latest/download/update.json")!
    static let source = repository + "/releases/latest/download/source.json"
    static let page = URL(string: repository + "/releases/latest")!

    /// Only complete entries that point to the project's own GitHub release are accepted.
    static func decode(_ data: Data) -> AppOffer? {
        guard data.count < 512_000, let offer = try? JSONDecoder().decode(AppOffer.self, from: data) else { return nil }
        guard offer.app.version.range(of: "^[0-9]+\\.[0-9]+\\.[0-9]+$", options: .regularExpression) != nil else { return nil }
        guard let url = URL(string: offer.app.url), url.scheme == "https", url.host == "github.com", url.path.hasSuffix(".ipa") else { return nil }
        return offer
    }
    func isNewer(than current: String) -> Bool { WhatsNew.compare(current, app.version) == .orderedAscending }
    func requires(updateFrom current: String) -> Bool {
        guard let minimum = app.minimum, !minimum.isEmpty else { return false }
        return WhatsNew.compare(current, minimum) == .orderedAscending
    }
}

/// Apps that can install an unsigned IPA. Links open only when the app is present on the device.
enum AppInstaller: String, CaseIterable, Identifiable {
    case feather, sidestore, altstore, livecontainer
    var id: String { rawValue }
    var title: String {
        switch self {
        case .feather: return "Feather"
        case .sidestore: return "SideStore"
        case .altstore: return "AltStore"
        case .livecontainer: return "LiveContainer"
        }
    }
    var scheme: String { rawValue }
    private static func encoded(_ text: String) -> String {
        var allowed = CharacterSet.alphanumerics; allowed.insert(charactersIn: "-._~")
        return text.addingPercentEncoding(withAllowedCharacters: allowed) ?? text
    }
    func install(_ ipa: String) -> URL? {
        self == .feather ? URL(string: "feather://install/" + ipa) : URL(string: scheme + "://install?url=" + Self.encoded(ipa))
    }
    /// Adding the source once lets the sideloading app offer later updates by itself.
    func addSource(_ source: String) -> URL? {
        switch self {
        case .feather: return URL(string: "feather://source/" + source)
        case .livecontainer: return nil
        default: return URL(string: scheme + "://source?url=" + Self.encoded(source))
        }
    }
    @MainActor var installed: Bool {
        guard let url = URL(string: scheme + "://") else { return false }
        return UIApplication.shared.canOpenURL(url)
    }
}

@MainActor final class AppUpdateCenter: ObservableObject {
    static let shared = AppUpdateCenter()
    @Published private(set) var offer: AppOffer?
    @Published private(set) var checkedAt: Date?
    @Published private(set) var checking = false
    @Published private(set) var downloading = false
    @Published var error: String?
    /// Set when a server or the release itself refuses this version; the app then shows the update screen.
    @Published var required: String?
    private let defaults: UserDefaults
    private static let offerKey = "app.update.offer.v1", dateKey = "app.update.checked.v1"
    static let automaticKey = "app.update.automatic"

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        offer = defaults.data(forKey: Self.offerKey).flatMap(AppOffer.decode)
        checkedAt = defaults.object(forKey: Self.dateKey) as? Date
    }
    var current: String { WhatsNew.current }
    var available: AppOffer? { offer.flatMap { $0.isNewer(than: current) ? $0 : nil } }
    private var demo: Bool { ProcessInfo.processInfo.arguments.contains { $0.hasPrefix("--demo") } }

    func require(_ message: String) {
        guard required == nil else { return }
        required = message.isEmpty ? "Diese App-Version wird nicht mehr unterstützt." : message
        Task { await check() }
    }
    func checkIfDue() async {
        guard !demo, defaults.object(forKey: Self.automaticKey) as? Bool ?? true else { return }
        if let checkedAt, Date().timeIntervalSince(checkedAt) < 12 * 3600 { return }
        await check(quiet: true)
    }
    func check(quiet: Bool = false) async {
        guard !checking, !demo else { return }
        checking = true; defer { checking = false }
        do {
            var request = URLRequest(url: AppOffer.index, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 20)
            request.setValue("application/json", forHTTPHeaderField: "Accept")
            let (data, response) = try await URLSession.shared.data(for: request)
            guard (response as? HTTPURLResponse)?.statusCode == 200, let next = AppOffer.decode(data) else { throw PanelError(message: "Auf GitHub wurde keine gültige Update-Information gefunden.") }
            offer = next; checkedAt = Date(); error = nil
            defaults.set(data, forKey: Self.offerKey); defaults.set(checkedAt, forKey: Self.dateKey)
            if next.requires(updateFrom: current), required == nil { required = "Diese App-Version wird nicht mehr unterstützt." }
        } catch { if !quiet && !RequestFailure.isCancellation(error) { self.error = error.localizedDescription } }
    }
    /// Downloads the IPA, verifies the published SHA-256 and returns the local file for the share sheet.
    func download() async -> URL? {
        guard let app = offer?.app, let url = URL(string: app.url), !downloading else { return nil }
        downloading = true; defer { downloading = false }
        do {
            let (file, response) = try await URLSession.shared.download(from: url)
            guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw PanelError(message: "Die IPA konnte nicht geladen werden.") }
            let target = FileManager.default.temporaryDirectory.appendingPathComponent(url.lastPathComponent)
            try? FileManager.default.removeItem(at: target)
            try FileManager.default.moveItem(at: file, to: target)
            if let expected = app.sha256, !expected.isEmpty {
                let digest = try await Task.detached { SHA256.hash(data: try Data(contentsOf: target, options: .mappedIfSafe)).map { String(format: "%02x", $0) }.joined() }.value
                guard digest == expected.lowercased() else { try? FileManager.default.removeItem(at: target); throw PanelError(message: "Die Prüfsumme der IPA stimmt nicht. Die Datei wurde gelöscht.") }
            }
            return target
        } catch { if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription }; return nil }
    }
}
