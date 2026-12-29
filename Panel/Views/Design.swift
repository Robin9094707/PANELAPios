import SwiftUI
import UIKit

extension Color {
    static let panelMint = Color(red: 0.30, green: 0.88, blue: 0.74)
}
struct PanelBackground: View {
    @Environment(\.colorScheme) private var scheme
    @AppStorage("theme.primary") private var themePrimary = "008F83"
    @AppStorage("theme.secondary") private var themeSecondary = "7046BA"
    @AppStorage("theme.backgroundStrength") private var strength = 1.0
    @AppStorage("theme.backgroundStyle") private var style = "glow"
    private var gradient: LinearGradient {
        let first = ThemeRGB(themePrimary).color.opacity(min(1, 0.22 * strength)), second = ThemeRGB(themeSecondary).color.opacity(min(1, 0.18 * strength))
        return LinearGradient(colors: [first, second], startPoint: .topLeading, endPoint: .bottomTrailing)
    }
    var body: some View {
        ZStack {
            (scheme == .dark ? Color(red: 0.025, green: 0.05, blue: 0.085) : Color(red: 0.94, green: 0.97, blue: 0.97))
            if style == "gradient" { gradient }
            if style == "glow" { GeometryReader { geo in
                Circle().fill(ThemeRGB(themePrimary).color.opacity((scheme == .dark ? 0.18 : 0.10) * strength)).frame(width: geo.size.width * 1.2).blur(radius: 95).offset(x: geo.size.width * 0.25, y: -180)
                Circle().fill(ThemeRGB(themeSecondary).color.opacity(0.12 * strength)).frame(width: geo.size.width).blur(radius: 110).offset(x: -geo.size.width * 0.6, y: geo.size.height * 0.6)
            }.accessibilityHidden(true) }
        }.ignoresSafeArea()
    }
}
extension View {
    func panelScreen() -> some View { self.scrollContentBackground(.hidden).background { PanelBackground() }.overlay { CopyFeedbackOverlay() } }
    func card() -> some View { self.modifier(PanelCardStyle()) }
    func errorAlert(_ error: Binding<String?>) -> some View {
        alert("Hinweis", isPresented: Binding(get: { error.wrappedValue != nil }, set: { if !$0 { error.wrappedValue = nil } })) {
            Button("OK", role: .cancel) { error.wrappedValue = nil }
        } message: { Text(error.wrappedValue ?? "") }
    }
}
struct StatePill: View {
    let state: String
    var color: Color { switch state { case "running": return .green; case "starting", "stopping": return .yellow; case "offline": return .red; default: return .orange } }
    var title: String { switch state { case "running": return "Online"; case "starting": return "Startet"; case "stopping": return "Stoppt"; case "offline": return "Offline"; default: return "Unbekannt" } }
    var body: some View { HStack(spacing: 6) { Circle().fill(color).frame(width: 7, height: 7); Text(title).font(.caption.weight(.semibold)) }.padding(.horizontal, 10).padding(.vertical, 6).background(color.opacity(0.12), in: Capsule()) }
}
struct ShareItem: Identifiable { let id = UUID(); let url: URL }
struct ShareSheet: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> UIActivityViewController { UIActivityViewController(activityItems: [url], applicationActivities: nil) }
    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
struct Field: Identifiable {
    enum Kind { case text, number, toggle, multiline, secret, strings, json }
    let key: String
    let label: String
    var value: String = ""
    var kind: Kind = .text
    var hint: String = ""
    var options: [String] = []
    var id: String { key }
}
struct ActionForm: View {
    @Environment(\.dismiss) private var dismiss
    let title: String
    var detail: String = ""
    var fields: [Field] = []
    var destructive = false
    var submit = "Speichern"
    var allowed = true
    let perform: ([String: JSON]) async throws -> Void
    @State private var values: [String: String] = [:]
    @State private var error: String?
    @State private var busy = false
    @State private var confirm = false
    var body: some View {
        NavigationStack {
            Form {
                if !allowed { Section { Label("Keine Berechtigung für diese Aktion", systemImage: "lock.shield").foregroundStyle(.secondary) } }
                if !detail.isEmpty { Section { Text(detail).foregroundStyle(.secondary) } }
                ForEach(fields) { field in
                    Section {
                        if !field.options.isEmpty {
                            Picker(field.label, selection: binding(field)) { ForEach(field.options, id: \.self) { Text($0).tag($0) } }
                        } else { switch field.kind {
                        case .toggle:
                            Toggle(field.label, isOn: Binding(get: { values[field.key] == "true" }, set: { values[field.key] = $0 ? "true" : "false" }))
                        case .multiline, .strings, .json:
                            Text(field.label).font(.subheadline.weight(.semibold))
                            TextEditor(text: binding(field)).font(.system(.body, design: field.kind == .json ? .monospaced : .default)).frame(minHeight: 110).autocorrectionDisabled().textInputAutocapitalization(.never)
                        case .secret: SecureField(field.label, text: binding(field)).textInputAutocapitalization(.never).autocorrectionDisabled()
                        default:
                            TextField(field.label, text: binding(field)).keyboardType(field.kind == .number ? .numbersAndPunctuation : .default).textInputAutocapitalization(.never).autocorrectionDisabled()
                        }
                    } } footer: { if !field.hint.isEmpty { Text(field.hint) } }
                }
                Section {
                    Button(role: destructive ? .destructive : nil) { if destructive { confirm = true } else { save() } } label: {
                        HStack { Spacer(); if busy { ProgressView() }; Text(submit).fontWeight(.semibold); Spacer() }
                    }.disabled(busy || !allowed)
                }
            }.panelScreen().navigationTitle(title).navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Abbrechen") { dismiss() }.disabled(busy) } }
                .interactiveDismissDisabled(busy)
                .errorAlert($error)
                .confirmationDialog("\(title)?", isPresented: $confirm, titleVisibility: .visible) {
                    Button(submit, role: .destructive) { save() }
                } message: { Text(detail) }
        }.onAppear { if values.isEmpty { values = Dictionary(uniqueKeysWithValues: fields.map { ($0.key, $0.value) }) } }
    }
    private func binding(_ f: Field) -> Binding<String> { Binding(get: { values[f.key] ?? f.value }, set: { values[f.key] = $0 }) }
    private func save() {
        guard allowed else { return }
        busy = true
        Task { do {
            var payload: [String: JSON] = [:]
            for f in fields {
                let v = values[f.key] ?? f.value
                switch f.kind {
                case .toggle: payload[f.key] = .bool(v == "true")
                case .number:
                    guard let n = Double(v), n.isFinite else { throw PanelError(message: "\(f.label): Bitte eine gültige Zahl eingeben.") }
                    payload[f.key] = .number(n)
                case .strings: payload[f.key] = .array(v.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }.map(JSON.string))
                case .json: payload[f.key] = try JSON.parse(v)
                default: payload[f.key] = .string(v)
                }
            }
            try await perform(payload); dismiss()
        } catch { self.error = error.localizedDescription }; busy = false }
    }
}
struct Operation: Identifiable {
    let id = UUID()
    var title: String
    var detail: String = ""
    var path: String
    var method = "POST"
    var fields: [Field] = []
    var fixed: [String: JSON] = [:]
    var destructive = false
    var submit = "Speichern"
    var transform: (([String: JSON]) throws -> JSON)? = nil
}
struct OperationSheet: View {
    let api: PanelAPI
    let operation: Operation
    var onSuccess: () async -> Void
    @ObservedObject private var access: ServerAccess
    init(api: PanelAPI, operation: Operation, onSuccess: @escaping () async -> Void = {}) {
        self.api = api; self.operation = operation; self.onSuccess = onSuccess; self.access = api.access
    }
    var body: some View {
        ActionForm(title: operation.title, detail: operation.detail, fields: operation.fields, destructive: operation.destructive, submit: operation.submit, allowed: access.allows(path: operation.path, method: operation.method, body: .object(operation.fixed))) { values in
            guard !api.demo else { throw PanelError(message: "Der Demomodus zeigt Beispieldaten. Verbinde dein Panel, um Änderungen vorzunehmen.") }
            let payload = operation.fixed.merging(values) { _, new in new }
            let body = try operation.transform?(payload) ?? .object(payload)
            _ = try await api.request(operation.path, method: operation.method, body: body)
            await onSuccess()
        }
    }
}
struct JSONDetails: View {
    let title: String
    let data: JSON
    var body: some View {
        ScrollView { Text(data.pretty).font(.system(.footnote, design: .monospaced)).frame(maxWidth: .infinity, alignment: .leading).padding().textSelection(.enabled) }.panelScreen().navigationTitle(title).navigationBarTitleDisplayMode(.inline)
    }
}
func pathJoin(_ root: String, _ name: String) -> String { (root == "/" ? "" : root) + "/" + name }

/// 6.0.0: every card and tile goes through this one material, so the glass settings apply everywhere at once.
struct PanelGlass<S: InsettableShape>: ViewModifier {
    let shape: S
    var interactive = false
    /// 5.16.0: Liquid Glass by default; the classic material stays available in Darstellung.
    @AppStorage("theme.liquidGlass") private var liquidGlass = true
    @AppStorage("theme.glassClear") private var clear = false
    @AppStorage("theme.cardTint") private var tint = 0.0
    @AppStorage("theme.glassTintSecondary") private var secondaryTint = false
    @AppStorage("theme.glassBorder") private var border = 0.0
    @AppStorage("theme.glassInteractive") private var reacts = false
    private var color: Color { secondaryTint ? .panelSecondary : .panelAccent }
    private var glass: Glass {
        let base: Glass = clear ? .clear : .regular
        let tinted = tint > 0 ? base.tint(color.opacity(tint)) : base
        return interactive || reacts ? tinted.interactive() : tinted
    }
    @ViewBuilder func body(content: Content) -> some View {
        if liquidGlass {
            content.glassEffect(glass, in: shape)
                .overlay { shape.strokeBorder(color.opacity(border)).allowsHitTesting(false) }
        } else {
            content.background(.regularMaterial, in: shape)
                .background(color.opacity(tint), in: shape)
                .overlay { shape.strokeBorder(color.opacity(max(border, tint > 0 ? 0.18 : 0.06))).allowsHitTesting(false) }
        }
    }
}
extension View {
    func panelGlass<S: InsettableShape>(_ shape: S, interactive: Bool = false) -> some View { modifier(PanelGlass(shape: shape, interactive: interactive)) }
}

struct PanelCardStyle: ViewModifier {
    @AppStorage("theme.compactCards") private var compact = false
    @AppStorage("theme.cardRadius") private var radius = 24.0
    func body(content: Content) -> some View {
        content.padding(compact ? 12 : 18).panelGlass(RoundedRectangle(cornerRadius: radius, style: .continuous))
    }
}

/// 6.0.0: adaptive tile grid that measures every tile once. A LazyVGrid inside another lazy stack only estimates
/// its height; with all tools on the Admin tab that estimate never settled and scrolling could freeze the app.
struct PanelTileGrid: Layout {
    var minimum: CGFloat = 140
    var spacing: CGFloat = 10
    static func columns(width: CGFloat, minimum: CGFloat, spacing: CGFloat) -> Int {
        guard width.isFinite, width > 0 else { return 1 }
        return max(1, Int((width + spacing) / (minimum + spacing)))
    }
    private func arrange(_ width: CGFloat, _ subviews: Subviews) -> (columns: Int, tile: CGFloat, rows: [CGFloat]) {
        let count = Self.columns(width: width, minimum: minimum, spacing: spacing)
        let gaps = spacing * CGFloat(count - 1)
        let tile = max(0, (width - gaps) / CGFloat(count))
        var rows: [CGFloat] = []
        for (index, view) in subviews.enumerated() {
            let height = view.sizeThatFits(ProposedViewSize(width: tile, height: nil)).height
            if index % count == 0 { rows.append(height) } else { rows[rows.count - 1] = max(rows[rows.count - 1], height) }
        }
        return (count, tile, rows)
    }
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        var width = proposal.width ?? (minimum * 2 + spacing)
        if !width.isFinite { width = minimum * 2 + spacing }
        guard !subviews.isEmpty else { return CGSize(width: width, height: 0) }
        let rows = arrange(width, subviews).rows
        return CGSize(width: width, height: rows.reduce(0, +) + spacing * CGFloat(rows.count - 1))
    }
    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard !subviews.isEmpty else { return }
        let plan = arrange(bounds.width, subviews)
        var y = bounds.minY
        for (index, view) in subviews.enumerated() {
            let column = index % plan.columns, row = index / plan.columns
            if index > 0 && column == 0 { y += plan.rows[row - 1] + spacing }
            let x = bounds.minX + CGFloat(column) * (plan.tile + spacing)
            let center = CGPoint(x: x + plan.tile / 2, y: y + plan.rows[row] / 2)
            view.place(at: center, anchor: .center, proposal: ProposedViewSize(width: plan.tile, height: nil))
        }
    }
}

/// 5.16.0: the visual part of a Liquid Glass tool tile (used inside Buttons and NavigationLinks).
struct SuiteGlassTileLabel: View {
    let title: String
    let detail: String
    let symbol: String
    var tint: Color = .panelAccent
    @AppStorage("theme.cardRadius") private var radius = 24.0
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Image(systemName: symbol)
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 34, height: 34)
                .background(tint.gradient, in: RoundedRectangle(cornerRadius: 10))
            // 5.16.1: full texts, never cut off with "…".
            Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(.primary).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
            Text(detail).font(.caption2).foregroundStyle(.secondary).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, minHeight: 104, alignment: .topLeading)
        .padding(12)
        .contentShape(RoundedRectangle(cornerRadius: radius * 0.75))
        .panelGlass(RoundedRectangle(cornerRadius: radius * 0.75, style: .continuous), interactive: true)
        .accessibilityElement(children: .combine)
    }
}

/// 5.16.0: one Liquid Glass tool tile with an action.
struct SuiteGlassTile: View {
    let title: String
    let detail: String
    let symbol: String
    var tint: Color = .panelAccent
    var enabled = true
    let action: () -> Void
    var body: some View {
        Button(action: action) { SuiteGlassTileLabel(title: title, detail: detail, symbol: symbol, tint: tint) }
            .buttonStyle(.plain)
            .opacity(enabled ? 1 : 0.45)
            .disabled(!enabled)
    }
}

