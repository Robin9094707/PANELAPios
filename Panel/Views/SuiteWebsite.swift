import SwiftUI
import WebKit
import PhotosUI

/// 5.22.0: Website-Editor – öffentliche Website der Admin Suite (10.29.0) bearbeiten, Vorschau, Bilder, Port und Domain.
/// Formulare entstehen aus dem Katalog des Plugins, damit App und Webpanel immer dieselben Bausteine kennen.
@MainActor final class SuiteWebsiteStore: ObservableObject {
    typealias Step = SuiteWebsiteModel.Step
    let suite: SuiteAPI
    @Published var state: JSON = .null
    @Published var site: JSON = .null
    @Published var catalog = SuiteWebsiteModel.Catalog()
    @Published var dirty = false
    @Published var saving = false
    @Published var error: String?
    @Published var notice: String?
    @Published var thumbnails: [String: UIImage] = [:]
    private var edits = 0
    private var autosave: Task<Void, Never>?

    init(suite: SuiteAPI) { self.suite = suite }

    var loaded: Bool { site != .null }
    var revision: Int { state["revision"].int }
    var manage: Bool { state["manage"].bool && suite.can(SuiteWebsiteModel.managePermission) }
    var server: JSON { state["server"] }
    var media: [JSON] { state["media"].array }
    var aiAvailable: Bool { state["ai"].bool && manage }
    var unpublished: Bool { dirty || state["dirty"].bool }

    func load() async {
        do {
            let data = try await suite.raw("website")
            let fresh = try SuiteWebsiteModel.decode(data)
            state = fresh
            catalog = SuiteWebsiteModel.catalog(fresh["catalog"])
            site = fresh["draft"]
            dirty = false
            error = nil
        } catch {
            if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription }
        }
    }

    /// Reloads metadata (revision, media, server) without touching what is being edited.
    func refreshState() async {
        guard let data = try? await suite.raw("website"), let fresh = try? SuiteWebsiteModel.decode(data) else { return }
        state = fresh
    }

    func value(_ path: [Step]) -> JSON { SuiteWebsiteModel.get(site, path) }

    func update(_ path: [Step], _ value: JSON) {
        guard manage else { return }
        site = SuiteWebsiteModel.set(site, path, value)
        changed()
    }

    private func changed() {
        dirty = true
        edits += 1
        autosave?.cancel()
        autosave = Task { [weak self] in
            try? await Task.sleep(for: .seconds(3))
            guard !Task.isCancelled, let self, self.dirty, !self.saving else { return }
            await self.save(publish: false, quiet: true)
        }
    }

    func save(publish: Bool, quiet: Bool = false) async {
        guard manage, loaded else { return }
        autosave?.cancel()
        saving = true
        let started = edits
        defer { saving = false }
        do {
            let body = SuiteWebsiteModel.saveBody(operation: publish ? "publish" : "save", site: dirty || publish ? site : nil, revision: revision)
            _ = try await suite.post("website", body)
            if edits == started { dirty = false }
            await refreshState()
            if !quiet {
                notice = publish ? "Veröffentlicht – Besucher sehen die neue Fassung beim nächsten Laden." : "Entwurf gespeichert."
                Feedback.success()
            }
            error = nil
        } catch {
            self.error = error.localizedDescription
        }
    }

    func operation(_ name: String) async {
        do {
            _ = try await suite.post("website", ["operation": .string(name)])
            await load()
            notice = name == "template" ? "Vorlage geladen – noch nicht veröffentlicht." : "Entwurf verworfen."
        } catch { self.error = error.localizedDescription }
    }

    func saveServer(_ body: [String: JSON]) async -> Bool {
        var payload = body
        payload["operation"] = .string("server")
        do {
            _ = try await suite.post("website", payload)
            await refreshState()
            notice = SuiteWebsiteModel.serverStatus(server).title
            Feedback.success()
            return true
        } catch {
            self.error = error.localizedDescription
            return false
        }
    }

    // MARK: Media

    func upload(_ item: PhotosPickerItem, label: String) async -> String? {
        guard let data = try? await item.loadTransferable(type: Data.self) else { error = "Bild konnte nicht gelesen werden."; return nil }
        var body = data
        var type = SuiteWebsiteModel.imageType(data)
        if type == nil || data.count > catalog.mediaBytes {
            guard let image = UIImage(data: data) else { error = "Dieses Bildformat wird nicht unterstützt."; return nil }
            let scaled = SuiteTicketDraft.downscale(image, maxPixel: 2560)
            guard let jpeg = scaled.jpegData(compressionQuality: 0.86) else { error = "Bild konnte nicht umgewandelt werden."; return nil }
            body = jpeg
            type = "image/jpeg"
        }
        guard body.count <= catalog.mediaBytes else { error = "Bilder dürfen höchstens \(catalog.mediaBytes / 1024 / 1024) MB groß sein."; return nil }
        do {
            let result = try await suite.upload("website/media", query: ["label": label], data: body, contentType: type ?? "image/jpeg", timeout: 120)
            await refreshState()
            let name = result["name"].string
            if let image = UIImage(data: body) { thumbnails[name] = SuiteTicketDraft.downscale(image, maxPixel: 480) }
            Feedback.success()
            return name.isEmpty ? nil : name
        } catch {
            self.error = error.localizedDescription
            return nil
        }
    }

    func thumbnail(_ name: String) async {
        guard !name.isEmpty, thumbnails[name] == nil, let data = try? await suite.raw("website/media", query: ["name": name]), let image = UIImage(data: data) else { return }
        thumbnails[name] = SuiteTicketDraft.downscale(image, maxPixel: 480)
    }

    func mediaOperation(_ operation: String, name: String, label: String = "") async {
        do {
            _ = try await suite.post("website", ["operation": .string(operation), "name": .string(name), "label": .string(label)])
            await refreshState()
        } catch { self.error = error.localizedDescription }
    }

    // MARK: Preview & AI

    func previewDocument(page: String, lang: String) async throws -> String {
        let token = try await suite.post("website/preview", ["site": site, "page": .string(page), "lang": .string(lang)])["token"].string
        guard !token.isEmpty else { throw PanelError(message: "Vorschau konnte nicht erstellt werden.") }
        let data = try await suite.raw("website/preview", query: ["token": token, "lang": lang])
        guard let html = String(data: data, encoding: .utf8) else { throw PanelError(message: "Vorschau ist leer.") }
        return html
    }

    func ai(kind: String, prompt: String) async throws -> JSON {
        try await suite.post("website/ai", ["kind": .string(kind), "prompt": .string(prompt)])
    }
}

// MARK: - Übersicht

struct SuiteWebsiteView: View {
    let suite: SuiteAPI
    @StateObject private var store: SuiteWebsiteStore
    @State private var previewPage: SuiteWebsitePreviewTarget?
    @State private var confirmTemplate = false
    @State private var confirmDiscard = false
    @State private var confirmPublish = false

    init(suite: SuiteAPI) {
        self.suite = suite
        _store = StateObject(wrappedValue: SuiteWebsiteStore(suite: suite))
    }

    private var unavailable: String? {
        if !suite.features.contains(SuiteWebsiteModel.feature) { return "Benötigt Admin Suite 10.29.0 oder neuer." }
        if !suite.can(SuiteWebsiteModel.viewPermission) { return "Dein Zugang hat keine Freigabe für data.website." }
        if suite.demo { return "Im Demomodus nicht verfügbar." }
        return nil
    }

    var body: some View {
        Group {
            if let unavailable {
                ContentUnavailableView("Website nicht verfügbar", systemImage: "globe", description: Text(unavailable))
            } else if store.loaded {
                content
            } else if let error = store.error {
                ContentUnavailableView { Label("Website nicht geladen", systemImage: "globe") } description: { Text(error) } actions: {
                    Button("Erneut versuchen") { Task { await store.load() } }
                }
            } else {
                ProgressView("Lade Website …")
            }
        }
        .navigationTitle("Website")
        .task { if unavailable == nil, !store.loaded { await store.load() } }
        .sheet(item: $previewPage) { target in SuiteWebsitePreviewSheet(store: store, page: target.slug) }
    }

    private var pages: [JSON] { SuiteWebsiteModel.pages(store.site) }

    private var content: some View {
        List {
            SuiteWebsiteMessages(store: store)
            Section { statusCard } header: { Text("Status") }
            Section {
                ForEach(Array(pages.enumerated()), id: \.element["id"].string) { index, page in
                    NavigationLink {
                        SuiteWebsitePageView(store: store, pageIndex: index)
                    } label: { pageRow(page) }
                    .deleteDisabled(!store.manage || pages.count < 2)
                }
                .onMove { from, to in store.update([.key("pages")], .array(SuiteWebsiteModel.moved(pages, from: from, to: to))) }
                .onDelete { offsets in store.update([.key("pages")], .array(pages.enumerated().filter { !offsets.contains($0.offset) }.map(\.element))) }
                if store.manage {
                    Button { addPage() } label: { Label("Reiter hinzufügen", systemImage: "plus.rectangle.on.rectangle") }
                        .disabled(pages.count >= store.catalog.maxPages)
                }
            } header: { Text("Reiter") } footer: { Text("Der erste Reiter ist die Startseite. Ausgeblendete Reiter (z. B. Impressum) sind nur über ihre Adresse und die Fußzeile erreichbar.") }
            Section("Gestaltung & Betrieb") {
                NavigationLink {
                    SuiteWebsiteFieldsPage(store: store, title: "Allgemein & Design", fields: store.catalog.site, path: [])
                } label: { Label("Allgemein & Design", systemImage: "paintpalette.fill") }
                NavigationLink {
                    SuiteWebsiteMediaView(store: store)
                } label: { LabeledContent { Text("\(store.media.count)") } label: { Label("Bilder", systemImage: "photo.on.rectangle.angled") } }
                NavigationLink {
                    SuiteWebsiteServerView(store: store)
                } label: { LabeledContent { Text(store.server["enabled"].bool ? "Port \(store.server["port"].int)" : "Aus") } label: { Label("Server, Port & Domain", systemImage: "network") } }
            }
            if store.manage {
                Section {
                    Button { UIPasteboard.general.string = store.site.pretty; store.notice = "Website als JSON kopiert." } label: { Label("Als JSON kopieren", systemImage: "doc.on.doc") }
                    Button { confirmTemplate = true } label: { Label("Simplex-Vorlage laden", systemImage: "wand.and.stars") }
                    Button(role: .destructive) { confirmDiscard = true } label: { Label("Entwurf verwerfen", systemImage: "arrow.uturn.backward") }
                        .disabled(!store.unpublished)
                } header: { Text("Mehr") } footer: { Text("Änderungen werden nach drei Sekunden automatisch als Entwurf gespeichert. Besucher sehen sie erst nach „Veröffentlichen“.") }
            }
        }
        .panelScreen()
        .refreshable { await store.load() }
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button { previewPage = SuiteWebsitePreviewTarget(slug: "") } label: { Label("Vorschau", systemImage: "eye") }
                    .accessibilityIdentifier("websitePreview")
            }
            if store.manage {
                ToolbarItem(placement: .primaryAction) {
                    Button { confirmPublish = true } label: { Label("Veröffentlichen", systemImage: "paperplane.fill") }
                        .disabled(store.saving || !store.unpublished)
                        .accessibilityIdentifier("websitePublish")
                }
            }
        }
        .confirmationDialog("Website veröffentlichen?", isPresented: $confirmPublish, titleVisibility: .visible) {
            Button("Jetzt veröffentlichen") { Task { await store.save(publish: true) } }
        } message: { Text("Alle Besucher sehen danach diese Fassung.") }
        .confirmationDialog("Simplex-Vorlage laden?", isPresented: $confirmTemplate, titleVisibility: .visible) {
            Button("Vorlage laden", role: .destructive) { Task { await store.operation("template") } }
        } message: { Text("Der Entwurf wird durch die Vorlage ersetzt. Die veröffentlichte Website bleibt, bis du veröffentlichst. Bilder bleiben erhalten.") }
        .confirmationDialog("Entwurf verwerfen?", isPresented: $confirmDiscard, titleVisibility: .visible) {
            Button("Verwerfen", role: .destructive) { Task { await store.operation("discard") } }
        } message: { Text("Der Entwurf wird auf die veröffentlichte Fassung zurückgesetzt.") }
    }

    private var statusCard: some View {
        let status = SuiteWebsiteModel.serverStatus(store.server)
        let online = store.state["live"]["online"]
        return VStack(alignment: .leading, spacing: 10) {
            Label(status.title, systemImage: status.symbol)
                .font(.headline)
                .foregroundStyle(status.ok ? Color.green : Color.orange)
            if store.saving {
                Label("Speichert …", systemImage: "arrow.triangle.2.circlepath").foregroundStyle(.secondary)
            } else if store.dirty {
                Label("Ungespeicherte Änderungen", systemImage: "pencil.circle.fill").foregroundStyle(.orange)
            } else if store.unpublished {
                Label("Entwurf gespeichert, noch nicht veröffentlicht", systemImage: "tray.full.fill").foregroundStyle(Color.panelAccent)
            } else {
                Label("Alles veröffentlicht", systemImage: "checkmark.seal.fill").foregroundStyle(.green)
            }
            if !publishedText.isEmpty {
                Text(publishedText).font(.footnote).foregroundStyle(.secondary)
            }
            if online != .null {
                Text("Gerade \(online["online"].int) von \(online["max"].int) Spielern online").font(.footnote).foregroundStyle(.secondary)
            }
            ForEach(store.server["urls"].array.map(\.string), id: \.self) { url in
                if store.server["running"].bool, let link = URL(string: url) {
                    Link(destination: link) { Label(url, systemImage: "safari") }.font(.callout)
                }
            }
        }
        .padding(.vertical, 4)
    }

    private var publishedText: String {
        let millis = store.state["publishedAt"].double
        guard millis > 0 else { return "" }
        let when = Date(timeIntervalSince1970: millis / 1000).formatted(.relative(presentation: .named))
        let who = store.state["publishedBy"].string
        return "Veröffentlicht " + when + (who.isEmpty ? "" : " von " + who)
    }

    private func pageRow(_ page: JSON) -> some View {
        let blocks = page["blocks"].array.count
        return HStack(spacing: 12) {
            Image(systemName: SuiteWebsiteModel.symbol(page["icon"].string))
                .frame(width: 30, height: 30)
                .background(Color.panelAccent.opacity(0.16), in: RoundedRectangle(cornerRadius: 8))
                .foregroundStyle(Color.panelAccent)
            VStack(alignment: .leading, spacing: 2) {
                Text(SuiteWebsiteModel.text(page["title"])).font(.body.weight(.semibold))
                Text(SuiteWebsiteModel.pageAddress(page) + " · \(blocks) Bausteine").font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            if page["hidden"].bool { Image(systemName: "eye.slash").foregroundStyle(.secondary) }
        }
    }

    private func addPage() {
        guard let result = SuiteWebsiteModel.addingPage(store.site, limit: store.catalog.maxPages) else { return }
        store.update([], result.site)
    }
}

struct SuiteWebsitePreviewTarget: Identifiable {
    let slug: String
    var id: String { "page:" + slug }
}

/// Fehler- und Erfolgsmeldungen oben in jeder Website-Liste.
struct SuiteWebsiteMessages: View {
    @ObservedObject var store: SuiteWebsiteStore
    var body: some View {
        if let error = store.error {
            Section {
                Label(error, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.red)
                Button("Ausblenden") { store.error = nil }.font(.footnote)
            }
        }
        if let notice = store.notice {
            Section {
                Label(notice, systemImage: "checkmark.circle.fill").foregroundStyle(.green)
            }
            .task(id: notice) {
                try? await Task.sleep(for: .seconds(4))
                if store.notice == notice { store.notice = nil }
            }
        }
    }
}

// MARK: - Reiter

struct SuiteWebsitePageView: View {
    @ObservedObject var store: SuiteWebsiteStore
    let pageIndex: Int
    @State private var adding = false
    @State private var preview: SuiteWebsitePreviewTarget?

    private var path: [SuiteWebsiteModel.Step] { [.key("pages"), .index(pageIndex)] }
    private var page: JSON { store.value(path) }
    private var blocks: [JSON] { page["blocks"].array }

    var body: some View {
        List {
            SuiteWebsiteMessages(store: store)
            if page == .null {
                Text("Dieser Reiter existiert nicht mehr.").foregroundStyle(.secondary)
            } else {
                Section("Reiter") {
                    SuiteWebsiteFieldRows(store: store, fields: store.catalog.page, path: path)
                }
                Section {
                    ForEach(Array(blocks.enumerated()), id: \.element["id"].string) { index, block in
                        NavigationLink {
                            SuiteWebsiteBlockView(store: store, path: path + [.key("blocks"), .index(index)])
                        } label: { blockRow(block) }
                        .swipeActions(edge: .leading) {
                            if store.manage {
                                Button { toggleHidden(index) } label: { Label(block["hidden"].bool ? "Zeigen" : "Ausblenden", systemImage: block["hidden"].bool ? "eye" : "eye.slash") }.tint(.indigo)
                                Button { duplicate(index) } label: { Label("Duplizieren", systemImage: "plus.square.on.square") }.tint(.teal)
                            }
                        }
                    }
                    .onMove { from, to in store.update(path + [.key("blocks")], .array(SuiteWebsiteModel.moved(blocks, from: from, to: to))) }
                    .onDelete { offsets in store.update(path + [.key("blocks")], .array(blocks.enumerated().filter { !offsets.contains($0.offset) }.map(\.element))) }
                    .deleteDisabled(!store.manage)
                    .moveDisabled(!store.manage)
                    if store.manage {
                        Button { adding = true } label: { Label("Baustein hinzufügen", systemImage: "plus.circle.fill") }
                            .disabled(blocks.count >= store.catalog.maxBlocks)
                    }
                } header: { Text("Bausteine") } footer: { Text("Zum Sortieren lange drücken und ziehen oder „Bearbeiten“ tippen. Nach links wischen zum Löschen, nach rechts zum Ausblenden oder Duplizieren.") }
            }
        }
        .panelScreen()
        .navigationTitle(SuiteWebsiteModel.text(page["title"]).isEmpty ? "Reiter" : SuiteWebsiteModel.text(page["title"]))
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button { preview = SuiteWebsitePreviewTarget(slug: page["slug"].string) } label: { Label("Vorschau", systemImage: "eye") }
            }
            if store.manage { ToolbarItem(placement: .primaryAction) { EditButton() } }
        }
        .sheet(isPresented: $adding) { SuiteWebsiteBlockPicker(store: store, path: path + [.key("blocks")]) }
        .sheet(item: $preview) { target in SuiteWebsitePreviewSheet(store: store, page: target.slug) }
    }

    private func blockRow(_ block: JSON) -> some View {
        let type = store.catalog.block(block["type"].string)
        return HStack(spacing: 12) {
            Image(systemName: SuiteWebsiteModel.symbol(type?.icon ?? ""))
                .frame(width: 30, height: 30)
                .background(Color.panelAccent.opacity(0.16), in: RoundedRectangle(cornerRadius: 8))
                .foregroundStyle(Color.panelAccent)
            VStack(alignment: .leading, spacing: 2) {
                Text(SuiteWebsiteModel.blockTitle(block, catalog: store.catalog)).font(.body.weight(.semibold)).lineLimit(1)
                Text(type?.label ?? block["type"].string).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            if block["hidden"].bool { Image(systemName: "eye.slash").foregroundStyle(.secondary) }
        }
        .opacity(block["hidden"].bool ? 0.55 : 1)
    }

    private func toggleHidden(_ index: Int) {
        let target = path + [.key("blocks"), .index(index), .key("hidden")]
        store.update(target, .bool(!store.value(target).bool))
    }

    private func duplicate(_ index: Int) {
        guard blocks.count < store.catalog.maxBlocks, blocks.indices.contains(index) else { return }
        var list = blocks
        list.insert(SuiteWebsiteModel.duplicate(list[index]), at: index + 1)
        store.update(path + [.key("blocks")], .array(list))
    }
}

struct SuiteWebsiteBlockPicker: View {
    @ObservedObject var store: SuiteWebsiteStore
    let path: [SuiteWebsiteModel.Step]
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List(store.catalog.blocks) { type in
                Button { add(type) } label: {
                    HStack(alignment: .top, spacing: 12) {
                        Image(systemName: SuiteWebsiteModel.symbol(type.icon))
                            .font(.title3)
                            .frame(width: 38, height: 38)
                            .background(Color.panelAccent.opacity(0.16), in: RoundedRectangle(cornerRadius: 10))
                            .foregroundStyle(Color.panelAccent)
                        VStack(alignment: .leading, spacing: 3) {
                            Text(type.label).font(.headline).foregroundStyle(.primary)
                            Text(type.description).font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, 2)
                }
            }
            .panelScreen().navigationTitle("Baustein hinzufügen")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Abbrechen") { dismiss() } } }
        }
    }

    private func add(_ type: SuiteWebsiteModel.BlockType) {
        var list = store.value(path).array
        list.append(SuiteWebsiteModel.newBlock(type))
        store.update(path, .array(list))
        dismiss()
    }
}

// MARK: - Baustein

struct SuiteWebsiteBlockView: View {
    @ObservedObject var store: SuiteWebsiteStore
    let path: [SuiteWebsiteModel.Step]
    @State private var aiField: SuiteWebsiteModel.Field?

    private var block: JSON { store.value(path) }
    private var type: SuiteWebsiteModel.BlockType? { store.catalog.block(block["type"].string) }

    var body: some View {
        Form {
            SuiteWebsiteMessages(store: store)
            if let type {
                Section {
                    Text(type.description).font(.footnote).foregroundStyle(.secondary)
                    Toggle("Auf der Website ausblenden", isOn: Binding(get: { block["hidden"].bool }, set: { store.update(path + [.key("hidden")], .bool($0)) }))
                        .disabled(!store.manage)
                }
                Section(type.label) {
                    SuiteWebsiteFieldRows(store: store, fields: type.fields, path: path)
                }
            } else {
                Text("Unbekannter Baustein „\(block["type"].string)“ – bitte die Admin Suite aktualisieren.").foregroundStyle(.secondary)
            }
        }
        .panelScreen()
        .navigationTitle(SuiteWebsiteModel.blockTitle(block, catalog: store.catalog))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let type, store.aiAvailable, !SuiteWebsiteModel.aiFields(type).isEmpty {
                ToolbarItem(placement: .primaryAction) {
                    Menu {
                        ForEach(SuiteWebsiteModel.aiFields(type)) { field in
                            Button(field.label) { aiField = field }
                        }
                    } label: { Label("Mit KI schreiben", systemImage: "sparkles") }
                }
            }
        }
        .sheet(item: $aiField) { field in
            if let type { SuiteWebsiteAISheet(store: store, path: path, field: field, type: type) }
        }
    }
}

struct SuiteWebsiteAISheet: View {
    @ObservedObject var store: SuiteWebsiteStore
    let path: [SuiteWebsiteModel.Step]
    let field: SuiteWebsiteModel.Field
    let type: SuiteWebsiteModel.BlockType
    @Environment(\.dismiss) private var dismiss
    @State private var prompt = ""
    @State private var result: JSON?
    @State private var working = false
    @State private var error: String?

    private var html: Bool { field.kind == "i18n-html" }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(html ? "z. B. Übersicht unserer drei Season-Welten als Karten mit Plakette" : "z. B. Ankündigung: Samstag 20 Uhr startet das Halloween-Event mit Kürbisjagd", text: $prompt, axis: .vertical)
                        .lineLimit(4...10)
                } header: { Text("Was soll entstehen?") } footer: { Text("Die KI schreibt Deutsch und Englisch und kennt nur Servername, Adresse und Slogan. Prüfe das Ergebnis vor dem Veröffentlichen.") }
                if let error { Section { Label(error, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.red) } }
                if let result {
                    Section("Deutsch") {
                        Text(result["title"]["de"].string).font(.headline)
                        Text(html ? result["html"]["de"].string : result["text"]["de"].string).font(html ? Font.footnote.monospaced() : Font.body)
                    }
                    Section("Englisch") {
                        Text(result["title"]["en"].string).font(.headline)
                        Text(html ? result["html"]["en"].string : result["text"]["en"].string).font(html ? Font.footnote.monospaced() : Font.body)
                    }
                }
            }
            .panelScreen().navigationTitle(html ? "HTML mit KI" : "Text mit KI")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Abbrechen") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    if let result {
                        Button("Übernehmen") {
                            store.update(path, SuiteWebsiteModel.applyAI(store.value(path), result: result, field: field, type: type))
                            dismiss()
                        }
                    } else if working {
                        ProgressView()
                    } else {
                        Button("Erzeugen") { Task { await generate() } }.disabled(prompt.trimmingCharacters(in: .whitespacesAndNewlines).count < 4)
                    }
                }
            }
        }
    }

    private func generate() async {
        working = true
        defer { working = false }
        do {
            result = try await store.ai(kind: html ? "html" : "text", prompt: prompt)
            error = nil
        } catch { self.error = error.localizedDescription }
    }
}

// MARK: - Formularfelder (aus dem Katalog)

struct SuiteWebsiteFieldsPage: View {
    @ObservedObject var store: SuiteWebsiteStore
    let title: String
    let fields: [SuiteWebsiteModel.Field]
    let path: [SuiteWebsiteModel.Step]

    var body: some View {
        Form {
            SuiteWebsiteMessages(store: store)
            Section { SuiteWebsiteFieldRows(store: store, fields: fields, path: path) }
        }
        .panelScreen()
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct SuiteWebsiteFieldRows: View {
    @ObservedObject var store: SuiteWebsiteStore
    let fields: [SuiteWebsiteModel.Field]
    let path: [SuiteWebsiteModel.Step]

    var body: some View {
        ForEach(fields) { field in
            SuiteWebsiteFieldRow(store: store, field: field, path: path + [.key(field.id)])
                .disabled(!store.manage && field.kind != "group" && field.kind != "list")
        }
    }
}

struct SuiteWebsiteFieldRow: View {
    @ObservedObject var store: SuiteWebsiteStore
    let field: SuiteWebsiteModel.Field
    let path: [SuiteWebsiteModel.Step]

    private var value: JSON { store.value(path) }

    var body: some View {
        switch field.kind {
        case "bool":
            Toggle(field.label, isOn: Binding(get: { value.bool }, set: { store.update(path, .bool($0)) }))
        case "choice":
            choice
        case "number":
            number
        case "color":
            color
        case "date", "datetime":
            SuiteWebsiteDateRow(store: store, field: field, path: path)
        case "i18n":
            translated(long: false)
        case "i18n-long", "i18n-html":
            translated(long: true)
        case "media":
            NavigationLink {
                SuiteWebsiteMediaView(store: store, selection: path)
            } label: { SuiteWebsiteMediaRow(store: store, label: field.label, name: value.string) }
        case "group":
            NavigationLink {
                SuiteWebsiteFieldsPage(store: store, title: field.label, fields: field.fields, path: path)
            } label: { Label(field.label, systemImage: "slider.horizontal.3") }
        case "list":
            NavigationLink {
                SuiteWebsiteListView(store: store, field: field, path: path)
            } label: { LabeledContent { Text("\(value.array.count)") } label: { Label(field.label, systemImage: "list.bullet.rectangle") } }
        default:
            plain
        }
    }

    private func caption(_ text: String) -> some View {
        Text(text).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
    }

    private var plain: some View {
        VStack(alignment: .leading, spacing: 4) {
            caption(field.label)
            TextField(field.hint.isEmpty ? (field.kind == "url" ? "https://… oder /seite" : field.label) : field.hint,
                      text: Binding(get: { value.string }, set: { store.update(path, .string($0)) }))
                .keyboardType(field.kind == "url" ? .URL : .default)
                .textInputAutocapitalization(field.kind == "url" ? TextInputAutocapitalization.never : TextInputAutocapitalization.sentences)
                .autocorrectionDisabled(field.kind == "url")
        }
    }

    private func translated(long: Bool) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            caption(field.label)
            languageField("DE", key: "de", long: long)
            languageField("EN", key: "en", long: long)
        }
    }

    private func languageField(_ flag: String, key: String, long: Bool) -> some View {
        let binding = Binding<String>(get: { value[key].string }, set: { store.update(path + [.key(key)], .string($0)) })
        let html = field.kind == "i18n-html"
        return HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(flag)
                .font(.caption2.weight(.bold))
                .padding(.horizontal, 5).padding(.vertical, 2)
                .background(Color.secondary.opacity(0.18), in: RoundedRectangle(cornerRadius: 4))
            if long {
                TextField(flag == "DE" ? "Deutsch" : "English", text: binding, axis: .vertical)
                    .lineLimit(html ? 4...18 : 2...12)
                    .font(html ? Font.footnote.monospaced() : Font.body)
                    .autocorrectionDisabled(html)
                    .textInputAutocapitalization(html ? TextInputAutocapitalization.never : TextInputAutocapitalization.sentences)
            } else {
                TextField(flag == "DE" ? "Deutsch" : "English", text: binding)
            }
        }
    }

    private var choice: some View {
        Picker(field.label, selection: Binding(get: { value.string.isEmpty ? (field.options.first?.value ?? "") : value.string }, set: { store.update(path, .string($0)) })) {
            ForEach(field.options, id: \.value) { option in
                if field.id == "icon" {
                    Label(option.label, systemImage: SuiteWebsiteModel.symbol(option.value)).tag(option.value)
                } else {
                    Text(option.label).tag(option.value)
                }
            }
        }
    }

    private var number: some View {
        LabeledContent(field.label) {
            TextField(field.min.map { "ab \($0)" } ?? "Zahl", text: Binding(get: { value == .null ? "" : value.string }, set: { text in
                let digits = text.filter(\.isNumber)
                store.update(path, digits.isEmpty ? .null : .number(Double(digits) ?? 0))
            }))
            .keyboardType(.numberPad)
            .multilineTextAlignment(.trailing)
            .frame(maxWidth: 120)
        }
    }

    private var color: some View {
        let binding = Binding<Color>(get: {
            guard let rgb = SuiteWebsiteModel.rgb(value.string) else { return Color.panelAccent }
            return Color(red: rgb.0, green: rgb.1, blue: rgb.2)
        }, set: { newValue in
            var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
            UIColor(newValue).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
            store.update(path, .string(SuiteWebsiteModel.hex(Double(red), Double(green), Double(blue))))
        })
        return HStack {
            ColorPicker(field.label, selection: binding, supportsOpacity: false)
            if !value.string.isEmpty {
                Text(value.string).font(.caption.monospaced()).foregroundStyle(.secondary)
            }
        }
    }
}

struct SuiteWebsiteDateRow: View {
    @ObservedObject var store: SuiteWebsiteStore
    let field: SuiteWebsiteModel.Field
    let path: [SuiteWebsiteModel.Step]

    private var withTime: Bool { field.kind == "datetime" }
    private var current: Date? { SuiteWebsiteModel.date(store.value(path).string, withTime: withTime) }

    var body: some View {
        if let current {
            HStack {
                DatePicker(field.label, selection: Binding(get: { current }, set: { store.update(path, .string(SuiteWebsiteModel.string($0, withTime: withTime))) }),
                           displayedComponents: withTime ? [.date, .hourAndMinute] : [.date])
                Button { store.update(path, .string("")) } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary) }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Datum entfernen")
            }
        } else {
            LabeledContent(field.label) {
                Button("Festlegen") { store.update(path, .string(SuiteWebsiteModel.string(Date(), withTime: withTime))) }
            }
        }
    }
}

struct SuiteWebsiteListView: View {
    @ObservedObject var store: SuiteWebsiteStore
    let field: SuiteWebsiteModel.Field
    let path: [SuiteWebsiteModel.Step]

    private var items: [JSON] { store.value(path).array }
    private var limit: Int { field.max ?? 50 }

    var body: some View {
        List {
            SuiteWebsiteMessages(store: store)
            Section {
                if items.isEmpty { Text("Noch keine Einträge.").foregroundStyle(.secondary) }
                ForEach(Array(items.enumerated()), id: \.element["id"].string) { index, item in
                    NavigationLink {
                        SuiteWebsiteFieldsPage(store: store, title: SuiteWebsiteModel.itemTitle(item, field: field, index: index), fields: field.fields, path: path + [.index(index)])
                    } label: { itemRow(item, index: index) }
                    .swipeActions(edge: .leading) {
                        if store.manage {
                            Button { duplicate(index) } label: { Label("Duplizieren", systemImage: "plus.square.on.square") }.tint(.teal)
                        }
                    }
                }
                .onMove { from, to in store.update(path, .array(SuiteWebsiteModel.moved(items, from: from, to: to))) }
                .onDelete { offsets in store.update(path, .array(items.enumerated().filter { !offsets.contains($0.offset) }.map(\.element))) }
                .deleteDisabled(!store.manage)
                .moveDisabled(!store.manage)
            } footer: { Text("\(items.count) von höchstens \(limit)") }
            if store.manage {
                Button { add() } label: { Label("Eintrag hinzufügen", systemImage: "plus.circle.fill") }
                    .disabled(items.count >= limit)
            }
        }
        .panelScreen()
        .navigationTitle(field.label)
        .toolbar { if store.manage { EditButton() } }
    }

    private func itemRow(_ item: JSON, index: Int) -> some View {
        HStack(spacing: 10) {
            if let image = item["image"].string.isEmpty ? nil : store.thumbnails[item["image"].string] {
                Image(uiImage: image).resizable().scaledToFill().frame(width: 40, height: 40).clipShape(RoundedRectangle(cornerRadius: 6))
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(SuiteWebsiteModel.itemTitle(item, field: field, index: index)).lineLimit(1)
                if !item["date"].string.isEmpty { Text(item["date"].string).font(.caption).foregroundStyle(.secondary) }
            }
            if item["pinned"].bool { Spacer(); Image(systemName: "pin.fill").foregroundStyle(.orange) }
        }
        .task { await store.thumbnail(item["image"].string) }
    }

    private func add() {
        var list = items
        list.append(SuiteWebsiteModel.newItem(field))
        store.update(path, .array(list))
    }

    private func duplicate(_ index: Int) {
        guard items.count < limit, items.indices.contains(index) else { return }
        var list = items
        list.insert(SuiteWebsiteModel.duplicate(list[index]), at: index + 1)
        store.update(path, .array(list))
    }
}

// MARK: - Bilder

struct SuiteWebsiteMediaRow: View {
    @ObservedObject var store: SuiteWebsiteStore
    let label: String
    let name: String

    var body: some View {
        HStack(spacing: 12) {
            Group {
                if let image = store.thumbnails[name] {
                    Image(uiImage: image).resizable().scaledToFill()
                } else {
                    Image(systemName: name.isEmpty ? "photo.badge.plus" : "photo").foregroundStyle(.secondary)
                }
            }
            .frame(width: 44, height: 44)
            .background(Color.secondary.opacity(0.12))
            .clipShape(RoundedRectangle(cornerRadius: 8))
            VStack(alignment: .leading, spacing: 2) {
                Text(label)
                Text(subtitle).font(.caption).foregroundStyle(.secondary)
            }
        }
        .task(id: name) { await store.thumbnail(name) }
    }

    private var subtitle: String {
        if name.isEmpty { return "Kein Bild" }
        let entry = store.media.first(where: { $0["name"].string == name })
        let label = entry?["label"].string ?? ""
        return label.isEmpty ? "Bild ausgewählt" : label
    }
}

struct SuiteWebsiteMediaView: View {
    @ObservedObject var store: SuiteWebsiteStore
    /// When set, tapping an image picks it for this field.
    var selection: [SuiteWebsiteModel.Step]? = nil
    @Environment(\.dismiss) private var dismiss
    @State private var picked: PhotosPickerItem?
    @State private var uploading = false
    @State private var selected: JSON?
    @State private var renaming = ""
    @State private var renameTarget = ""
    @State private var showRename = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                if let error = store.error {
                    Label(error, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.red).frame(maxWidth: .infinity, alignment: .leading).card()
                }
                if store.manage {
                    PhotosPicker(selection: $picked, matching: .images) {
                        Label(uploading ? "Lädt hoch …" : "Bild hochladen", systemImage: "square.and.arrow.up")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(uploading)
                }
                if selection != nil {
                    Button { choose("") } label: { Label("Kein Bild verwenden", systemImage: "xmark.circle") }.buttonStyle(.bordered)
                }
                if store.media.isEmpty {
                    ContentUnavailableView("Noch keine Bilder", systemImage: "photo.on.rectangle", description: Text("PNG, JPEG, WebP oder GIF bis \(store.catalog.mediaBytes / 1024 / 1024) MB. Fotos werden automatisch passend verkleinert."))
                }
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 104), spacing: 10)], spacing: 10) {
                    ForEach(store.media, id: \.["name"].string) { item in
                        Button { tap(item) } label: { tile(item) }
                            .buttonStyle(.plain)
                    }
                }
            }
            .padding()
        }
        .panelScreen()
        .navigationTitle(selection == nil ? "Bilder" : "Bild wählen")
        .onChange(of: picked) { _, item in
            guard let item else { return }
            Task {
                uploading = true
                let name = await store.upload(item, label: "")
                uploading = false
                picked = nil
                if let name, selection != nil { choose(name) }
            }
        }
        .confirmationDialog(dialogTitle, isPresented: Binding(get: { selected != nil }, set: { if !$0 { selected = nil } }), titleVisibility: .visible) {
            if let item = selected {
                Button("Umbenennen") { renaming = item["label"].string; renameTarget = item["name"].string; showRename = true }
                Button("Name kopieren") { Clipboard.copy(item["name"].string) }
                Button("Löschen", role: .destructive) { Task { await store.mediaOperation("media-delete", name: item["name"].string) } }
            }
        } message: {
            if let item = selected { Text("\(item["width"].int) × \(item["height"].int) px · \(ByteCountFormatter.string(fromByteCount: Int64(item["size"].int), countStyle: .file))") }
        }
        .alert("Bild benennen", isPresented: $showRename) {
            TextField("Name", text: $renaming)
            Button("Abbrechen", role: .cancel) { }
            Button("Sichern") {
                let name = renameTarget
                let label = renaming
                Task { await store.mediaOperation("media-label", name: name, label: label) }
            }
        }
    }

    private var dialogTitle: String {
        let label = selected?["label"].string ?? ""
        return label.isEmpty ? "Bild" : label
    }

    private func tile(_ item: JSON) -> some View {
        let name = item["name"].string
        let isCurrent = selection.map { store.value($0).string == name } ?? false
        return VStack(alignment: .leading, spacing: 4) {
            ZStack {
                Color.secondary.opacity(0.12)
                if let image = store.thumbnails[name] {
                    Image(uiImage: image).resizable().scaledToFill()
                } else {
                    ProgressView()
                }
            }
            .frame(height: 96)
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(isCurrent ? Color.panelAccent : Color.clear, lineWidth: 3))
            Text(item["label"].string.isEmpty ? "\(item["width"].int)×\(item["height"].int)" : item["label"].string)
                .font(.caption).lineLimit(1).foregroundStyle(.secondary)
        }
        .task { await store.thumbnail(name) }
    }

    private func tap(_ item: JSON) {
        if selection != nil { choose(item["name"].string) } else if store.manage { selected = item }
    }

    private func choose(_ name: String) {
        guard let selection else { return }
        store.update(selection, .string(name))
        dismiss()
    }
}

// MARK: - Server, Port & Domain

struct SuiteWebsiteServerView: View {
    @ObservedObject var store: SuiteWebsiteStore
    @State private var enabled = false
    @State private var port = ""
    @State private var bind = ""
    @State private var publicUrl = ""
    @State private var trustProxy = false
    @State private var prepared = false
    @State private var saving = false

    private var server: JSON { store.server }
    private var portProblem: String? { SuiteWebsiteModel.portProblem(port, minecraftPort: server["minecraftPort"].int) }

    var body: some View {
        Form {
            SuiteWebsiteMessages(store: store)
            Section {
                let status = SuiteWebsiteModel.serverStatus(server)
                Label(status.title, systemImage: status.symbol).foregroundStyle(status.ok ? Color.green : Color.orange)
                ForEach(server["urls"].array.map(\.string), id: \.self) { url in
                    if let link = URL(string: url) {
                        HStack {
                            Link(url, destination: link)
                            Spacer()
                            Button { Clipboard.copy(url) } label: { Image(systemName: "doc.on.doc") }.buttonStyle(.borderless)
                        }
                    }
                }
            } header: { Text("Status") }
            Section {
                Toggle("Website einschalten", isOn: $enabled)
                LabeledContent("Port") {
                    TextField("8080", text: $port).keyboardType(.numberPad).multilineTextAlignment(.trailing).frame(maxWidth: 110)
                }
                if let portProblem { Text(portProblem).font(.footnote).foregroundStyle(.red) }
                else if let value = Int(port) { Text(SuiteWebsiteModel.portHint(value)).font(.footnote).foregroundStyle(.secondary) }
                LabeledContent("Bind-Adresse") {
                    TextField("0.0.0.0", text: $bind).keyboardType(.numbersAndPunctuation).multilineTextAlignment(.trailing).autocorrectionDisabled().textInputAutocapitalization(.never)
                }
                VStack(alignment: .leading, spacing: 4) {
                    Text("Öffentliche Adresse").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                    TextField("https://simplexsmp.eu", text: $publicUrl).keyboardType(.URL).autocorrectionDisabled().textInputAutocapitalization(.never)
                }
                Toggle("Hinter Proxy / Cloudflare", isOn: $trustProxy)
                Button {
                    Task { await save() }
                } label: {
                    if saving { ProgressView() } else { Label("Übernehmen & neu starten", systemImage: "arrow.triangle.2.circlepath") }
                }
                .disabled(!store.manage || saving || portProblem != nil)
            } header: { Text("Webserver") } footer: {
                Text("Die Website läuft im Plugin auf einem eigenen Port, getrennt vom Minecraft-Port (\(server["minecraftPort"].int)) und der Admin-API. „Hinter Proxy“ nur einschalten, wenn Cloudflare oder ein Reverse-Proxy davor sitzt – dann zählt die echte Besucher-IP fürs Ratenlimit.")
            }
            Section("So geht die Domain online") {
                step(1, "Port freigeben", "Bei UltraServers unter Netzwerk eine zusätzliche Allocation anlegen und den Haken für HTTP setzen – sonst filtert der DDoS-Schutz die Aufrufe.")
                step(2, "Hier eintragen", "Genau diesen Port oben eintragen, Website einschalten und übernehmen. Danach ist sie unter http://Server-IP:Port erreichbar.")
                step(3, "Domain verbinden", "Beim Domain-Anbieter einen A-Eintrag für simplexsmp.eu auf die Server-IP setzen. Ohne Portangabe im Browser geht es mit Cloudflare: Proxy an (orange Wolke) und eine Origin Rule „Ziel-Port überschreiben“ auf deinen Port – dann gibt es auch HTTPS.")
                step(4, "Adresse eintragen", "„Öffentliche Adresse“ auf https://simplexsmp.eu setzen. Dann stimmen Vorschaubilder, Sitemap und Links beim Teilen.")
            }
        }
        .panelScreen()
        .navigationTitle("Server & Domain")
        .onAppear(perform: prepare)
        .onChange(of: store.server) { _, _ in if !saving { prepared = false; prepare() } }
    }

    private func step(_ number: Int, _ title: String, _ text: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Text("\(number)")
                .font(.callout.weight(.bold))
                .frame(width: 26, height: 26)
                .background(Color.panelAccent.opacity(0.2), in: Circle())
                .foregroundStyle(Color.panelAccent)
            VStack(alignment: .leading, spacing: 3) {
                Text(title).font(.subheadline.weight(.semibold))
                Text(text).font(.footnote).foregroundStyle(.secondary)
            }
        }
    }

    private func prepare() {
        guard !prepared, server != .null else { return }
        enabled = server["enabled"].bool
        port = server["port"].int > 0 ? String(server["port"].int) : "8080"
        bind = server["bind"].string
        publicUrl = server["publicUrl"].string
        trustProxy = server["trustProxy"].bool
        prepared = true
    }

    private func save() async {
        saving = true
        let body: [String: JSON] = [
            "enabled": .bool(enabled), "port": .number(Double(Int(port) ?? 8080)), "bind": .string(bind),
            "publicUrl": .string(publicUrl), "trustProxy": .bool(trustProxy)
        ]
        _ = await store.saveServer(body)
        saving = false
        prepared = false
        prepare()
    }
}

// MARK: - Vorschau

struct SuiteWebsitePreviewSheet: View {
    @ObservedObject var store: SuiteWebsiteStore
    let page: String
    @Environment(\.dismiss) private var dismiss
    @State private var device: SuiteWebsiteModel.Device = UIDevice.current.userInterfaceIdiom == .pad ? .tablet : .phone
    @State private var lang = Locale.current.language.languageCode?.identifier == "de" ? "de" : "en"
    @State private var html: String?
    @State private var error: String?
    @State private var loading = false

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Picker("Gerät", selection: $device) {
                    ForEach(SuiteWebsiteModel.Device.allCases) { item in Label(item.title, systemImage: item.symbol).tag(item) }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal).padding(.vertical, 8)
                GeometryReader { geometry in
                    let scale = device.scale(available: Double(geometry.size.width))
                    let width = CGFloat(device.width)
                    let height = geometry.size.height / CGFloat(scale)
                    ZStack(alignment: .top) {
                        if let html {
                            SuiteWebsitePreviewWeb(html: html)
                                .frame(width: width, height: height)
                                .scaleEffect(CGFloat(scale), anchor: .topLeading)
                                .frame(width: geometry.size.width, height: geometry.size.height, alignment: .topLeading)
                        } else if let error {
                            ContentUnavailableView("Vorschau fehlgeschlagen", systemImage: "exclamationmark.triangle", description: Text(error))
                        }
                        if loading { ProgressView().padding(12).glassEffect(.regular, in: Capsule()).padding(.top, 12) }
                    }
                    .frame(width: geometry.size.width, height: geometry.size.height)
                }
                .background(Color(red: 0.05, green: 0.06, blue: 0.1))
                Text("Vorschau des Entwurfs mit den aktuellen Live-Daten des Servers")
                    .font(.caption2).foregroundStyle(.secondary).padding(6)
            }
            .navigationTitle("Vorschau")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Schließen") { dismiss() } }
                ToolbarItem(placement: .primaryAction) {
                    Menu {
                        Picker("Sprache", selection: $lang) {
                            Text("Deutsch").tag("de")
                            Text("English").tag("en")
                        }
                        Button { Task { await load() } } label: { Label("Neu laden", systemImage: "arrow.clockwise") }
                    } label: { Label(lang.uppercased(), systemImage: "globe") }
                }
            }
            .task(id: lang) { await load() }
        }
    }

    private func load() async {
        loading = true
        defer { loading = false }
        do {
            html = try await store.previewDocument(page: page, lang: lang)
            error = nil
        } catch {
            if !RequestFailure.isCancellation(error) { self.error = error.localizedDescription }
        }
    }
}

struct SuiteWebsitePreviewWeb: UIViewRepresentable {
    let html: String

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        let web = WKWebView(frame: .zero, configuration: config)
        web.isOpaque = false
        web.backgroundColor = .clear
        web.navigationDelegate = context.coordinator
        context.coordinator.loaded = html
        web.loadHTMLString(html, baseURL: nil)
        return web
    }

    func updateUIView(_ web: WKWebView, context: Context) {
        guard context.coordinator.loaded != html else { return }
        context.coordinator.loaded = html
        web.loadHTMLString(html, baseURL: nil)
    }

    static func dismantleUIView(_ web: WKWebView, coordinator: Coordinator) { web.stopLoading() }

    @MainActor final class Coordinator: NSObject, WKNavigationDelegate {
        var loaded = ""
        /// The preview is a local document: external links open in Safari, nothing navigates the preview away.
        func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            let url = action.request.url
            if url == nil || url?.scheme == "about" || url?.scheme == "data" { decisionHandler(.allow); return }
            if action.navigationType == .linkActivated, let url, url.scheme == "https" || url.scheme == "http" {
                UIApplication.shared.open(url)
            }
            decisionHandler(.cancel)
        }
    }
}
