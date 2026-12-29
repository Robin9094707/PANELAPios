import SwiftUI

/// 6.0.0: shop articles with item images, prices, order and purchases that need a decision.
struct SuiteShopView: View {
    let suite: SuiteAPI
    @StateObject private var loader: SuiteCenterLoader
    @State private var icons: [String: UIImage] = [:]
    @State private var query = ""
    @State private var category = ""
    @State private var editing: SuiteReplyItem?
    @State private var settle: (JSON, String)?
    @State private var settling = false
    init(suite: SuiteAPI) { self.suite = suite; _loader = StateObject(wrappedValue: SuiteCenterLoader(suite, "shop")) }
    private var data: JSON { loader.data }
    private var items: [JSON] {
        data["items"].array.filter { row in
            let text = row["de"].string + " " + row["en"].string + " " + row["item"]["material"].string
            return (category.isEmpty || row["category"].string == category) && (query.isEmpty || SuiteSearch.matches(query, in: text))
        }
    }
    var body: some View {
        List {
            if loader.loaded {
                if loader.manage { Section { Toggle("Shop für Spieler geöffnet", isOn: Binding(get: { data["enabled"].bool }, set: { value in Task { await loader.post(["operation": .string("shop"), "enabled": .bool(value)]) } })) } }
                if !data["held"].array.isEmpty { heldSection }
                Section {
                    ForEach(items, id: \.["id"].string) { row in
                        Button { editing = SuiteReplyItem(value: row) } label: { SuiteShopRow(row: row, icon: icons[row["item"]["material"].string]) }.buttonStyle(.plain).disabled(!loader.manage)
                            .contextMenu { if loader.manage { menu(row) } }
                    }
                    if items.isEmpty { Text("Keine Artikel").foregroundStyle(.secondary) }
                } header: { Text("\(items.count) Artikel") } footer: { if loader.manage { Text("Gedrückt halten zum Sortieren, Kopieren und Löschen.") } }
                if !data["recent"].array.isEmpty { Section("Letzte Käufe") { ForEach(data["recent"].array.prefix(20), id: \.["id"].string) { purchase($0) } } }
            }
        }
        .suiteCenterPage(loader, "Shop")
        .searchable(text: $query, prompt: "Artikel suchen")
        .toolbar {
            if !data["categories"].array.isEmpty {
                ToolbarItem(placement: .topBarTrailing) { Menu {
                    Picker("Kategorie", selection: $category) { Text("Alle Kategorien").tag(""); ForEach(data["categories"].strings, id: \.self) { Text($0).tag($0) } }
                } label: { Label("Kategorie", systemImage: category.isEmpty ? "line.3.horizontal.decrease.circle" : "line.3.horizontal.decrease.circle.fill") } }
            }
            if loader.manage { ToolbarItem(placement: .primaryAction) { Button("Artikel anlegen", systemImage: "plus") { editing = SuiteReplyItem(value: .null) } } }
        }
        .task { await loader.load() }
        .task(id: materials) { await loadIcons() }
        .sheet(item: $editing) { item in SuiteShopEditor(suite: suite, row: item.value, data: data) { await loader.post($0) != nil } }
        .confirmationDialog("Kauf klären?", isPresented: $settling, titleVisibility: .visible) {
            if let settle { Button(settle.1 == "refund" ? "Erstatten" : "Als zugestellt markieren") { Task { await loader.post(["operation": .string("settle"), "id": settle.0["id"], "action": .string(settle.1)]) } } }
        } message: { Text("Vorher prüfen, ob der Spieler die Ware wirklich hat.") }
    }
    private var materials: Set<String> { Set((data["items"].array + data["recent"].array + data["held"].array).map { $0["item"]["material"].string }) }
    private func loadIcons() async {
        let missing = materials.filter { icons[$0] == nil }
        guard !missing.isEmpty else { return }
        icons.merge(await SuiteItemIcons.load(suite, materials: missing).icons) { _, new in new }
    }
    private var heldSection: some View {
        Section {
            ForEach(data["held"].array, id: \.["id"].string) { row in
                VStack(alignment: .leading, spacing: 8) {
                    purchase(row)
                    if loader.manage {
                        HStack {
                            Button("Zugestellt") { settle = (row, "delivered"); settling = true }.buttonStyle(.bordered)
                            if row["state"].string != "REFUNDING" { Button("Erstatten") { settle = (row, "refund"); settling = true }.buttonStyle(.bordered) }
                        }
                    }
                }
            }
        } header: { Text("Käufe klären") } footer: { Text("Hier war der Server während der Übergabe nicht erreichbar.") }
    }
    private func purchase(_ row: JSON) -> some View {
        HStack(spacing: 12) {
            MinecraftSlot(item: row["item"], icon: icons[row["item"]["material"].string]).frame(width: 40)
            VStack(alignment: .leading, spacing: 2) { Text(row["player"].string).font(.subheadline.weight(.semibold)); Text(row["cost"].string + " · " + SuiteBanText.date(row["created"].double)).font(.caption).foregroundStyle(.secondary) }
            Spacer(); SuiteChip(text: SuiteCenterModel.purchase(row["state"].string), tint: row["state"].string == "DELIVERED" ? .green : .orange)
        }
    }
    @ViewBuilder private func menu(_ row: JSON) -> some View {
        Button("Nach oben", systemImage: "arrow.up") { move(row, -1) }
        Button("Nach unten", systemImage: "arrow.down") { move(row, 1) }
        Button("Kopieren", systemImage: "plus.square.on.square") { Task { await loader.post(["operation": .string("duplicate"), "id": row["id"]]) } }
        Button("Löschen", systemImage: "trash", role: .destructive) { Task { await loader.post(["operation": .string("delete"), "id": row["id"]]) } }
    }
    private func move(_ row: JSON, _ delta: Int) {
        guard let ids = SuiteCenterModel.moved(data["items"].array.map { $0["id"].string }, row["id"].string, by: delta) else { return }
        Task { await loader.post(["operation": .string("order"), "ids": .array(ids.map(JSON.string))]) }
    }
}

struct SuiteShopRow: View {
    let row: JSON
    let icon: UIImage?
    var body: some View {
        HStack(spacing: 12) {
            MinecraftSlot(item: row["item"], icon: icon).frame(width: 52)
            VStack(alignment: .leading, spacing: 4) {
                Text(row["de"].string).font(.headline)
                Text(row["cost"].string).font(.subheadline.weight(.semibold)).foregroundStyle(Color.panelAccent)
                Text((row["stock"].whole < 0 ? "Unbegrenzt" : "\(row["stock"].whole) auf Lager") + " · \(row["sold"].whole) verkauft").font(.caption).foregroundStyle(.secondary)
                HStack(spacing: 6) {
                    if !row["enabled"].bool { SuiteChip(text: "Aus") }
                    if row["stock"].whole == 0 { SuiteChip(text: "Ausverkauft", tint: .orange) }
                    if row["featured"].bool { SuiteChip(text: "Empfohlen", tint: .yellow, symbol: "star.fill") }
                    if !row["category"].string.isEmpty { SuiteChip(text: row["category"].string, tint: .blue) }
                }
            }
            Spacer(minLength: 0)
        }.contentShape(Rectangle())
    }
}

struct SuiteShopEditor: View {
    let suite: SuiteAPI
    let row: JSON
    let data: JSON
    let send: ([String: JSON]) async -> Bool
    @Environment(\.dismiss) private var dismiss
    @State private var filled = false
    @State private var busy = false
    @State private var de = ""
    @State private var en = ""
    @State private var descriptionDE = ""
    @State private var descriptionEN = ""
    @State private var category = ""
    @State private var icon = ""
    @State private var price = 10
    @State private var stock = -1
    @State private var limit = 0
    @State private var enabled = true
    @State private var featured = false
    @State private var hasEnd = false
    @State private var end = Date().addingTimeInterval(7 * 86_400)
    @State private var payment = "points"
    @State private var currency = ""
    @State private var hand = ""
    @State private var material = ""
    @State private var amount = 1
    @State private var itemName = ""
    @State private var lore = ""
    @State private var enchantments = ""
    @State private var unbreakable = false
    @State private var before: JSON = .null
    private var item: JSON {
        .object(["material": .string(material), "amount": .number(Double(amount)), "name": .string(itemName), "lore": .array(lore.isEmpty ? [] : lore.components(separatedBy: "\n").map(JSON.string)),
                 "enchantments": .object(SuiteCenterModel.enchantments(enchantments)), "unbreakable": .bool(unbreakable)])
    }
    private var ready: Bool { !(material.isEmpty && hand.isEmpty) && price > 0 && (payment == "points" || !currency.isEmpty) }
    var body: some View {
        NavigationStack {
            Form {
                itemSection
                Section("Name") { TextField("Deutsch", text: $de); TextField("Englisch", text: $en); TextField("Beschreibung Deutsch", text: $descriptionDE, axis: .vertical); TextField("Beschreibung Englisch", text: $descriptionEN, axis: .vertical) }
                priceSection
                Section {
                    Toggle("Im Shop sichtbar", isOn: $enabled); Toggle("Empfohlen", isOn: $featured)
                    TextField("Kategorie", text: $category)
                    if !data["categories"].array.isEmpty { Menu("Vorhandene Kategorie wählen") { ForEach(data["categories"].strings, id: \.self) { name in Button(name) { category = name } } } }
                    number("Bestand", $stock); number("Käufe je Spieler", $limit)
                    Toggle("Endet automatisch", isOn: $hasEnd)
                    if hasEnd { DatePicker("Ende", selection: $end) }
                } header: { Text("Angebot") } footer: { Text("Bestand -1 = unbegrenzt, Käufe 0 = unbegrenzt. „Blöcke | Blocks“ zeigt jedem die passende Sprache.") }
                Section { TextField("Automatisch", text: $icon).textInputAutocapitalization(.never).autocorrectionDisabled() } header: { Text("Bedrock-Icon") }
            }.disabled(busy).panelScreen().navigationTitle(row == .null ? "Neuer Artikel" : row["de"].string).navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Abbrechen") { dismiss() } }
                    ToolbarItem(placement: .confirmationAction) { Button("Speichern") { Task { await save() } }.disabled(!ready || busy) }
                }
                .onAppear(perform: fill)
        }
    }
    private var itemSection: some View {
        Section {
            if !data["hands"].array.isEmpty {
                Picker("Quelle", selection: $hand) {
                    Text("Item unten einstellen").tag("")
                    ForEach(data["hands"].array, id: \.["id"].string) { row in Text("Hand von " + row["name"].string + ": " + SuiteCenterModel.readable(row["item"]["material"].string)).tag(row["id"].string) }
                }
            }
            if hand.isEmpty {
                NavigationLink { SuiteMaterialPicker(suite: suite, selection: $material) } label: { LabeledContent("Item", value: material.isEmpty ? "Wählen" : SuiteCenterModel.readable(material)) }
                Stepper("Menge: \(amount)", value: $amount, in: 1...max(1, max(64, row["item"]["max"].whole)))
                TextField("Itemname, z. B. &6Goldener Apfel", text: $itemName)
                TextField("Beschreibungszeilen", text: $lore, axis: .vertical).lineLimit(1...6)
                TextField("Verzauberungen, z. B. sharpness 5", text: $enchantments, axis: .vertical).lineLimit(1...6).textInputAutocapitalization(.never).autocorrectionDisabled()
                Toggle("Unzerstörbar", isOn: $unbreakable)
            }
        } header: { Text("Item") } footer: { Text("Sonderitems aus der Hand behalten alle Eigenschaften. Verzauberungen: eine je Zeile.") }
    }
    private var priceSection: some View {
        Section("Preis") {
            Picker("Bezahlen mit", selection: $payment) { Text("Simplex Points").tag("points"); Text("Items").tag("items") }.pickerStyle(.segmented)
            number(payment == "points" ? "Punkte" : "Anzahl", $price)
            if payment == "items" { NavigationLink { SuiteMaterialPicker(suite: suite, selection: $currency) } label: { LabeledContent("Zahlungsitem", value: currency.isEmpty ? "Wählen" : SuiteCenterModel.readable(currency)) } }
        }
    }
    private func number(_ title: String, _ value: Binding<Int>) -> some View {
        LabeledContent(title) { TextField(title, value: value, format: .number.grouping(.never)).multilineTextAlignment(.trailing).keyboardType(.numbersAndPunctuation) }
    }
    private func fill() {
        guard !filled else { return }; filled = true
        guard row != .null else { return }
        de = row["de"].string; en = row["en"].string; descriptionDE = row["descriptionDE"].string; descriptionEN = row["descriptionEN"].string
        category = row["category"].string; icon = row["icon"].string; price = row["price"].whole; stock = row["stock"].whole; limit = row["limit"].whole
        enabled = row["enabled"].bool; featured = row["featured"].bool; payment = row["payment"].string == "items" ? "items" : "points"; currency = row["currency"]["material"].string
        if row["expires"].double > 1 { hasEnd = true; end = Date(timeIntervalSince1970: row["expires"].double / 1000) }
        let old = row["item"]
        material = old["material"].string; amount = max(1, old["amount"].whole); itemName = old["name"].string; lore = old["lore"].strings.joined(separator: "\n")
        enchantments = SuiteCenterModel.enchantmentText(old["enchantments"]); unbreakable = old["unbreakable"].bool
        before = item
    }
    private func save() async {
        busy = true; defer { busy = false }
        let fallback = SuiteCenterModel.readable(material), german = de.isEmpty ? fallback : de
        var body: [String: JSON] = ["operation": .string("save"), "id": row["id"] == .null ? .string("") : row["id"], "revision": .number(Double(row["revision"].whole)), "de": .string(german), "en": .string(en.isEmpty ? german : en)]
        body["descriptionDE"] = .string(descriptionDE); body["descriptionEN"] = .string(descriptionEN); body["category"] = .string(category); body["icon"] = .string(icon)
        body["price"] = .number(Double(price)); body["stock"] = .number(Double(stock)); body["limit"] = .number(Double(limit))
        body["expires"] = .number(hasEnd ? (end.timeIntervalSince1970 * 1000).rounded() : 0)
        body["enabled"] = .bool(enabled); body["featured"] = .bool(featured); body["payment"] = .string(payment)
        if payment == "items" { body["currency"] = .object(["material": .string(currency), "amount": .number(1)]) }
        // Unchanged special items keep every hidden component, so the item is only sent after an edit.
        if !hand.isEmpty { body["fromHand"] = .string(hand) } else if item != before { body["item"] = item }
        if await send(body) { dismiss() }
    }
}

struct SuiteMaterialPicker: View {
    let suite: SuiteAPI
    @Binding var selection: String
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var rows: [String] = []
    @State private var icons: [String: UIImage] = [:]
    var body: some View {
        List {
            if rows.isEmpty { Text(query.count < 2 ? "Mindestens zwei Buchstaben eingeben, z. B. diamond" : "Keine Treffer").foregroundStyle(.secondary) }
            ForEach(rows, id: \.self) { id in
                Button { selection = id; dismiss() } label: {
                    HStack { MinecraftSlot(item: .object(["material": .string(id), "amount": .number(1)]), icon: icons[id]).frame(width: 40); Text(SuiteCenterModel.readable(id)); Spacer(); if selection == id { Image(systemName: "checkmark").foregroundStyle(Color.panelAccent) } }
                }.buttonStyle(.plain)
            }
        }.panelScreen().navigationTitle("Item wählen").navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "Item suchen")
            .task(id: query) {
                guard query.count > 1 else { rows = []; return }
                do {
                    try await Task.sleep(for: .milliseconds(250))
                    let found = try await suite.request("shop/materials", query: ["q": query])["items"].array.prefix(40).map { $0["id"].string }
                    rows = Array(found)
                    icons.merge(await SuiteItemIcons.load(suite, materials: Set(rows)).icons) { _, new in new }
                } catch { }
            }
    }
}
