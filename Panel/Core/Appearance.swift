import SwiftUI
import UIKit

struct ThemeRGB: Equatable {
    var red: Double; var green: Double; var blue: Double
    init(_ hex: String) { let value = UInt32(hex.trimmingCharacters(in: CharacterSet(charactersIn: "#")), radix: 16) ?? 0x008F83; red = Double((value >> 16) & 255) / 255; green = Double((value >> 8) & 255) / 255; blue = Double(value & 255) / 255 }
    init(red: Double, green: Double, blue: Double) { self.red = red; self.green = green; self.blue = blue }
    var hex: String { String(format: "%02X%02X%02X", Int(max(0, min(1, red)) * 255), Int(max(0, min(1, green)) * 255), Int(max(0, min(1, blue)) * 255)) }
    var luminance: Double { func linear(_ v: Double) -> Double { v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4) }; return 0.2126 * linear(red) + 0.7152 * linear(green) + 0.0722 * linear(blue) }
    func contrast(_ other: Self) -> Double { (max(luminance, other.luminance) + 0.05) / (min(luminance, other.luminance) + 0.05) }
    func readable(dark: Bool) -> Self {
        let background = Self(dark ? "081020" : "F0F8F8")
        if contrast(background) >= 4.5 { return self }
        for step in 1...100 { let t = Double(step) / 100, end = dark ? 1.0 : 0.0; let candidate = Self(red: red + (end - red) * t, green: green + (end - green) * t, blue: blue + (end - blue) * t); if candidate.contrast(background) >= 4.5 { return candidate } }
        return Self(dark ? "FFFFFF" : "000000")
    }
    var color: Color { Color(red: red, green: green, blue: blue) }
}
extension Color {
    static var panelAccent: Color { adaptiveTheme("theme.primary", fallback: "008F83") }
    static var panelSecondary: Color { adaptiveTheme("theme.secondary", fallback: "7046BA") }
    private static func adaptiveTheme(_ key: String, fallback: String) -> Color {
        let rgb = ThemeRGB(UserDefaults.standard.string(forKey: key) ?? fallback)
        return Color(uiColor: UIColor { trait in let v = rgb.readable(dark: trait.userInterfaceStyle == .dark); return UIColor(red: v.red, green: v.green, blue: v.blue, alpha: 1) })
    }
}
enum PanelIcon: String, CaseIterable, Identifiable {
    case simplex = "AppIcon", server = "ServerIcon", amethyst = "AmethystIcon"
    var id: String { rawValue }
    var title: String { switch self { case .simplex: return "Simplex Cyan"; case .server: return "Server Rack"; case .amethyst: return "Amethyst" } }
    var preview: String { "Preview" + rawValue }
}
struct AppearanceSettingsView: View {
    @AppStorage("theme.primary") private var primary = "008F83"
    @AppStorage("theme.secondary") private var secondary = "7046BA"
    @AppStorage("theme.compactCards") private var compact = false
    @AppStorage("theme.liquidGlass") private var liquidGlass = true
    @AppStorage("theme.cardRadius") private var radius = 24.0
    @AppStorage("theme.cardTint") private var cardTint = 0.0
    @AppStorage("theme.backgroundStrength") private var backgroundStrength = 1.0
    @AppStorage("theme.glassClear") private var clearGlass = false
    @AppStorage("theme.glassTintSecondary") private var tintSecondary = false
    @AppStorage("theme.glassBorder") private var border = 0.0
    @AppStorage("theme.glassInteractive") private var reacts = false
    @AppStorage("theme.backgroundStyle") private var backgroundStyle = "glow"
    @AppStorage("theme.launchAnimation") private var launchAnimation = true
    @AppStorage("theme.compactServerCards") private var compactServerCards = true
    @AppStorage("widgets.compactMetrics") private var compactMetrics = false
    @AppStorage("widgets.chartStyle") private var chartStyle = "area"
    @AppStorage("suite.appearanceAccount.v1") private var appearanceAccount = ""
    @ObservedObject private var connections = SuiteConnections.shared
    @ObservedObject private var preferences = SuiteQuickAccess.shared
    @State private var activeSync: UUID?
    @State private var icon = UIApplication.shared.alternateIconName ?? "AppIcon"
    @State private var error: String?
    @State private var changing = false
    func binding(_ value: Binding<String>) -> Binding<Color> { Binding(get: { ThemeRGB(value.wrappedValue).color }, set: { color in var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0; UIColor(color).getRed(&r, green: &g, blue: &b, alpha: &a); value.wrappedValue = ThemeRGB(red: Double(r), green: Double(g), blue: Double(b)).hex }) }
    private var syncConnection: SuiteConnection? { connections.values.first { $0.id.uuidString == appearanceAccount } }
    private var style: [String: JSON] {
        ["primary": .string(primary), "secondary": .string(secondary), "compact": .bool(compact), "radius": .number(radius),
         "cardTint": .number(cardTint), "backgroundStrength": .number(backgroundStrength), "launchAnimation": .bool(launchAnimation),
         "compactServers": .bool(compactServerCards), "compactMetrics": .bool(compactMetrics), "chartStyle": .string(chartStyle)]
    }
    private func restore(_ saved: [String: JSON]) {
        if let value = saved["primary"] { primary = value.string }
        if let value = saved["secondary"] { secondary = value.string }
        if let value = saved["compact"] { compact = value.bool }
        if let value = saved["radius"] { radius = value.double }
        if let value = saved["cardTint"] { cardTint = value.double }
        if let value = saved["backgroundStrength"] { backgroundStrength = value.double }
        if let value = saved["launchAnimation"] { launchAnimation = value.bool }
        if let value = saved["compactServers"] { compactServerCards = value.bool }
        if let value = saved["compactMetrics"] { compactMetrics = value.bool }
        if let value = saved["chartStyle"] { chartStyle = value.string }
    }
    private func synchronizeStyle() async {
        activeSync = nil
        guard let record = syncConnection else { return }
        await preferences.synchronize(record)
        guard !Task.isCancelled, syncConnection?.id == record.id else { return }
        let saved = preferences.appearance(for: record.id)
        if saved.isEmpty { preferences.setAppearance(style, for: record.id) }
        else { restore(saved) }
        activeSync = record.id
    }
    struct Palette { let name: String; let first: String; let second: String }
    static let palettes = [
        Palette(name: "Simplex", first: "008F83", second: "7046BA"), Palette(name: "Ozean", first: "0067C5", second: "00838F"),
        Palette(name: "Abendrot", first: "BE3C16", second: "A62E70"), Palette(name: "Wald", first: "327345", second: "867016"),
        Palette(name: "Amethyst", first: "7B3CC6", second: "B12862"), Palette(name: "Mitternacht", first: "4F46E5", second: "0E7490"),
        Palette(name: "Kirsche", first: "BE185D", second: "B45309"), Palette(name: "Graphit", first: "475569", second: "0F766E"),
        Palette(name: "Lava", first: "DC2626", second: "D97706"), Palette(name: "Polarlicht", first: "059669", second: "2563EB"),
        Palette(name: "Gold", first: "B7791F", second: "7C2D12"), Palette(name: "Lavendel", first: "8B5CF6", second: "DB2777")
    ]
    private func paletteTile(_ palette: Palette) -> some View {
        let active = primary == palette.first && secondary == palette.second
        let colors = [ThemeRGB(palette.first).color, ThemeRGB(palette.second).color]
        return Button { withAnimation(.snappy) { primary = palette.first; secondary = palette.second } } label: {
            VStack(spacing: 6) {
                RoundedRectangle(cornerRadius: 12, style: .continuous).fill(LinearGradient(colors: colors, startPoint: .topLeading, endPoint: .bottomTrailing)).frame(height: 44)
                    .overlay { if active { Image(systemName: "checkmark.circle.fill").font(.title3).foregroundStyle(.white) } }
                Text(palette.name).font(.caption).foregroundStyle(.primary).lineLimit(1)
            }
        }.buttonStyle(.plain).accessibilityAddTraits(active ? .isSelected : [])
    }
    private var material: Binding<String> {
        Binding(get: { liquidGlass ? (clearGlass ? "clear" : "regular") : "matte" }, set: { value in liquidGlass = value != "matte"; clearGlass = value == "clear" })
    }
    private func slider(_ title: String, value: Binding<Double>, in range: ClosedRange<Double>, step: Double, text: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack { Text(title); Spacer(); Text(text).foregroundStyle(.secondary).monospacedDigit() }
            Slider(value: value, in: range, step: step).accessibilityLabel(title)
        }
    }
    private var preview: some View {
        Section {
            VStack(spacing: 12) {
                HStack(spacing: 12) {
                    Image(systemName: "server.rack").foregroundStyle(Color.panelAccent)
                    VStack(alignment: .leading) { Text("Vorschau").font(.headline); Text("So sehen deine Karten aus").font(.caption).foregroundStyle(.secondary) }
                    Spacer(); Text("20.0").font(.title3.bold()).foregroundStyle(Color.panelSecondary)
                }.card()
                HStack(spacing: 10) {
                    SuiteGlassTileLabel(title: "Spieler", detail: "12 online", symbol: "person.2.fill", tint: .panelAccent)
                    SuiteGlassTileLabel(title: "Konsole", detail: "Live", symbol: "terminal.fill", tint: .panelSecondary)
                }
            }.padding(14).background { PanelBackground().clipShape(RoundedRectangle(cornerRadius: 20)) }
                .listRowInsets(EdgeInsets()).listRowBackground(Color.clear)
        }
    }
    private func reset() {
        withAnimation(.snappy) {
            primary = "008F83"; secondary = "7046BA"; liquidGlass = true; clearGlass = false; tintSecondary = false; border = 0; reacts = false
            radius = 24; cardTint = 0; backgroundStrength = 1; backgroundStyle = "glow"; compact = false
        }
    }
    var body: some View {
        Form {
            if !connections.values.isEmpty {
                Section {
                    Picker("Darstellung synchronisieren", selection: $appearanceAccount) {
                        Text("Nur dieses Gerät").tag("")
                        ForEach(connections.values) { record in Text(preferences.name(record)).tag(record.id.uuidString) }
                    }
                    if let record = syncConnection, let error = preferences.errors[record.id] {
                        Text("Lokal gespeichert. Synchronisierung: " + error).font(.caption).foregroundStyle(.secondary)
                        Button("Erneut synchronisieren") { Task { await synchronizeStyle() } }
                    }
                } footer: { Text("Farben, Dichte, Karten und Diagramme werden mit dem ausgewählten Suite-Konto synchronisiert. Glasart, Rand und Hintergrundstil bleiben auf diesem Gerät.") }
            }
            preview
            Section("Farbwelten") {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 88), spacing: 10)], spacing: 10) {
                    ForEach(Self.palettes, id: \.name) { palette in paletteTile(palette) }
                }.padding(.vertical, 4)
                ColorPicker("Hauptfarbe", selection: binding($primary), supportsOpacity: false)
                ColorPicker("Zweitfarbe", selection: binding($secondary), supportsOpacity: false)
            }
            Section {
                Picker("Material", selection: material) { Text("Klar").tag("clear"); Text("Standard").tag("regular"); Text("Matt").tag("matte") }.pickerStyle(.segmented)
                slider("Farbtönung", value: $cardTint, in: 0...0.3, step: 0.025, text: "\(Int((cardTint / 0.3 * 100).rounded())) %")
                Toggle("Mit Zweitfarbe tönen", isOn: $tintSecondary)
                slider("Rand", value: $border, in: 0...0.6, step: 0.05, text: "\(Int((border * 100).rounded())) %")
                slider("Eckenradius", value: $radius, in: 8...36, step: 2, text: String(Int(radius)))
                Toggle("Auf Berührung reagieren", isOn: $reacts).disabled(!liquidGlass)
            } header: { Text("Liquid Glass") } footer: { Text("Gilt für alle Karten und Kacheln. „Matt“ ist ruhiger und braucht weniger Akku.") }
            Section("Hintergrund") {
                Picker("Stil", selection: $backgroundStyle) { Text("Leuchten").tag("glow"); Text("Verlauf").tag("gradient"); Text("Schlicht").tag("plain") }.pickerStyle(.segmented)
                if backgroundStyle != "plain" { slider("Stärke", value: $backgroundStrength, in: 0...2, step: 0.1, text: "\(Int((backgroundStrength * 100).rounded())) %") }
            }
            Section("Dichte & Diagramme") {
                Toggle("Kompakte Karten", isOn: $compact)
                Toggle("Kompakte Serverkarten", isOn: $compactServerCards)
                Toggle("Kompakte Messwerte", isOn: $compactMetrics)
                Picker("Diagrammstil", selection: $chartStyle) { Text("Fläche").tag("area"); Text("Linie").tag("line"); Text("Balken").tag("bars") }
            }
            Section { Button("Aussehen zurücksetzen", systemImage: "arrow.counterclockwise") { reset() } } footer: { Text("Akzentfarben werden automatisch an ausreichenden Kontrast angepasst.") }
            Section("App-Icon") {
                ForEach(PanelIcon.allCases) { candidate in
                    Button { changing = true; UIApplication.shared.setAlternateIconName(candidate == .simplex ? nil : candidate.rawValue) { failure in Task { @MainActor in changing = false; if let failure { error = failure.localizedDescription } else { icon = candidate.rawValue } } } } label: {
                        HStack(spacing: 14) { Image(candidate.preview).resizable().scaledToFit().frame(width: 60, height: 60).clipShape(RoundedRectangle(cornerRadius: 14)); Text(candidate.title).foregroundStyle(.primary); Spacer(); if candidate.rawValue == icon { Image(systemName: "checkmark.circle.fill").foregroundStyle(Color.panelAccent) } }
                    }.disabled(changing || !UIApplication.shared.supportsAlternateIcons)
                }
            }
        }.panelScreen().navigationTitle("Aussehen").navigationBarTitleDisplayMode(.inline).errorAlert($error)
            .task(id: appearanceAccount) { await synchronizeStyle() }
            .onChange(of: style) { _, new in
                guard let id = activeSync, syncConnection?.id == id else { return }
                let saved = preferences.appearance(for: id)
                preferences.setAppearance(new.filter { saved[$0.key] != $0.value }, for: id)
            }
    }
}
