import Foundation

/// 5.22.0: logic for the website editor (Admin Suite 10.29.0, `/v1/website`) without SwiftUI – unit-tested.
/// The editor works on the raw site document as `JSON`; the plugin cleans and validates everything again on save.
enum SuiteWebsiteModel {
    static let feature = "website-v1"
    static let viewPermission = "data.website"
    static let managePermission = "website.manage"

    // MARK: Decoding

    /// Decodes plugin JSON without turning the numbers 0 and 1 into booleans (`JSON`'s Codable init tries Bool first).
    static func decode(_ data: Data) throws -> JSON {
        value(try JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed]))
    }

    static func value(_ any: Any) -> JSON {
        if let text = any as? String { return .string(text) }
        if let dict = any as? [String: Any] { return .object(dict.mapValues(value)) }
        if let list = any as? [Any] { return .array(list.map(value)) }
        if let number = any as? NSNumber { return isBoolean(number) ? .bool(number.boolValue) : .number(number.doubleValue) }
        return .null
    }

    static func isBoolean(_ number: NSNumber) -> Bool {
        #if canImport(Darwin)
        return CFGetTypeID(number) == CFBooleanGetTypeID()
        #else
        return String(cString: number.objCType) == "c"
        #endif
    }

    static func encode(_ value: JSON) throws -> Data { try JSONEncoder().encode(value) }

    // MARK: Paths into the document

    enum Step: Hashable { case key(String), index(Int) }

    static func get(_ root: JSON, _ path: [Step]) -> JSON {
        var current = root
        for step in path {
            switch step {
            case .key(let key): current = current[key]
            case .index(let index):
                let list = current.array
                guard list.indices.contains(index) else { return .null }
                current = list[index]
            }
        }
        return current
    }

    static func set(_ root: JSON, _ path: [Step], _ value: JSON) -> JSON {
        guard let first = path.first else { return value }
        let rest = Array(path.dropFirst())
        switch first {
        case .key(let key):
            var object = root.object
            object[key] = set(object[key] ?? .null, rest, value)
            return .object(object)
        case .index(let index):
            var list = root.array
            guard list.indices.contains(index) else { return root }
            list[index] = set(list[index], rest, value)
            return .array(list)
        }
    }

    // MARK: Catalog (sent by the plugin, drives every form)

    struct Option: Hashable { let value: String; let label: String }

    struct Field: Identifiable, Hashable {
        let id: String
        let kind: String
        let label: String
        let hint: String
        let max: Int?
        let min: Int?
        let options: [Option]
        let fields: [Field]
        let titleKey: String

        init(_ json: JSON) {
            id = json["id"].string
            kind = json["kind"].string
            label = json["label"].string
            hint = json["hint"].string
            max = json["max"] == .null ? nil : json["max"].int
            min = json["min"] == .null ? nil : json["min"].int
            options = json["options"].array.map { Option(value: $0["value"].string, label: $0["label"].string) }
            fields = json["fields"].array.map(Field.init)
            titleKey = json["title"].string
        }

        var isText: Bool { kind == "i18n-long" || kind == "i18n-html" }
    }

    struct BlockType: Identifiable {
        let id: String
        let label: String
        let description: String
        let icon: String
        let fields: [Field]
        let defaults: JSON
    }

    struct Catalog {
        var site: [Field] = []
        var page: [Field] = []
        var blocks: [BlockType] = []
        var maxPages = 16
        var maxBlocks = 40
        var mediaBytes = 8 * 1024 * 1024
        func block(_ type: String) -> BlockType? { blocks.first { $0.id == type } }
    }

    static func catalog(_ json: JSON) -> Catalog {
        var catalog = Catalog()
        catalog.site = json["site"].array.map(Field.init)
        catalog.page = json["page"].array.map(Field.init)
        catalog.blocks = json["blocks"].array.map { row in
            BlockType(id: row["type"].string, label: row["label"].string, description: row["description"].string,
                      icon: row["icon"].string, fields: row["fields"].array.map(Field.init), defaults: row["defaults"])
        }
        let limits = json["limits"]
        if limits["pages"].int > 0 { catalog.maxPages = limits["pages"].int }
        if limits["blocks"].int > 0 { catalog.maxBlocks = limits["blocks"].int }
        if limits["mediaBytes"].int > 0 { catalog.mediaBytes = limits["mediaBytes"].int }
        return catalog
    }

    // MARK: Pages and blocks

    static func newId(length: Int = 10) -> String {
        let letters = Array("abcdefghijkmnopqrstuvwxyz23456789")
        return String((0..<length).map { _ in letters[Int.random(in: 0..<letters.count)] })
    }

    static func pages(_ site: JSON) -> [JSON] { site["pages"].array }

    static func addingPage(_ site: JSON, limit: Int = 16) -> (site: JSON, index: Int)? {
        var list = pages(site)
        guard list.count < limit else { return nil }
        var number = list.count + 1
        let slugs = Set(list.map { $0["slug"].string })
        while slugs.contains("seite-\(number)") { number += 1 }
        let page: JSON = .object([
            "id": .string(newId()), "slug": .string("seite-\(number)"), "icon": .string("star"), "hidden": .bool(false),
            "title": .object(["de": .string("Neue Seite"), "en": .string("New page")]), "blocks": .array([])
        ])
        list.append(page)
        return (set(site, [.key("pages")], .array(list)), list.count - 1)
    }

    /// Like SwiftUI's `move(fromOffsets:toOffset:)`, without importing SwiftUI.
    static func moved(_ list: [JSON], from source: IndexSet, to destination: Int) -> [JSON] {
        let moving = source.filter { list.indices.contains($0) }.map { list[$0] }
        var rest: [JSON] = []
        var target = destination
        for (index, item) in list.enumerated() where !source.contains(index) {
            rest.append(item)
        }
        target -= source.filter { $0 < destination }.count
        target = Swift.max(0, Swift.min(rest.count, target))
        rest.insert(contentsOf: moving, at: target)
        return rest
    }

    static func newBlock(_ type: BlockType) -> JSON {
        var object = type.defaults.object
        object["id"] = .string(newId())
        object["type"] = .string(type.id)
        for field in type.fields where object[field.id] == nil && field.kind == "list" { object[field.id] = .array([]) }
        return .object(object)
    }

    /// Copy with fresh ids (also inside lists) so the plugin keeps both.
    static func duplicate(_ value: JSON) -> JSON {
        switch value {
        case .object(var object):
            for (key, child) in object where key != "id" { object[key] = duplicate(child) }
            if object["id"] != nil { object["id"] = .string(newId()) }
            return .object(object)
        case .array(let list): return .array(list.map(duplicate))
        default: return value
        }
    }

    static func newItem(_ field: Field) -> JSON {
        var object: [String: JSON] = ["id": .string(newId())]
        for child in field.fields {
            switch child.kind {
            case "i18n", "i18n-long", "i18n-html": object[child.id] = .object(["de": .string(""), "en": .string("")])
            case "bool": object[child.id] = .bool(false)
            case "choice": object[child.id] = .string(child.options.first?.value ?? "")
            case "list": object[child.id] = .array([])
            case "number": break
            default: object[child.id] = .string("")
            }
        }
        return .object(object)
    }

    // MARK: Display

    static func text(_ value: JSON, _ lang: String = "de") -> String {
        if case .string(let text) = value { return text }
        let preferred = value[lang].string
        return preferred.isEmpty ? value[lang == "de" ? "en" : "de"].string : preferred
    }

    static func blockTitle(_ block: JSON, catalog: Catalog) -> String {
        let title = text(block["title"])
        if !title.isEmpty { return title }
        return catalog.block(block["type"].string)?.label ?? "Baustein"
    }

    static func itemTitle(_ item: JSON, field: Field, index: Int) -> String {
        let key = field.titleKey.isEmpty ? "title" : field.titleKey
        var title = text(item[key])
        if let option = field.fields.first(where: { $0.id == key })?.options.first(where: { $0.value == title }) { title = option.label }
        return title.isEmpty ? "Eintrag \(index + 1)" : title
    }

    static func pageAddress(_ page: JSON) -> String {
        let slug = page["slug"].string
        return slug.isEmpty ? "/" : "/" + slug
    }

    /// SF Symbol for the plugin's pixel icon names.
    static func symbol(_ icon: String) -> String {
        switch icon {
        case "sword": return "bolt.horizontal.fill"
        case "pickaxe": return "hammer.fill"
        case "heart": return "heart.fill"
        case "shield": return "shield.lefthalf.filled"
        case "star": return "star.fill"
        case "diamond": return "diamond.fill"
        case "home": return "house.fill"
        case "fire": return "flame.fill"
        case "clock": return "clock.fill"
        case "trophy": return "trophy.fill"
        case "chat": return "bubble.left.and.bubble.right.fill"
        case "book": return "book.fill"
        case "map": return "map.fill"
        case "users": return "person.3.fill"
        case "crown": return "crown.fill"
        case "bolt": return "bolt.fill"
        case "globe": return "globe"
        case "calendar": return "calendar"
        case "gift": return "gift.fill"
        case "leaf": return "leaf.fill"
        case "potion": return "flask.fill"
        case "music": return "music.note"
        case "camera": return "camera.fill"
        case "rocket": return "paperplane.fill"
        case "sparkles": return "sparkles"
        default: return "square.fill"
        }
    }

    // MARK: Preview devices

    enum Device: String, CaseIterable, Identifiable {
        case phone, tablet, desktop
        var id: String { rawValue }
        var width: Double { switch self { case .phone: return 390; case .tablet: return 820; case .desktop: return 1366 } }
        var title: String { switch self { case .phone: return "Handy"; case .tablet: return "Tablet"; case .desktop: return "Desktop" } }
        var symbol: String { switch self { case .phone: return "iphone"; case .tablet: return "ipad"; case .desktop: return "desktopcomputer" } }
        /// Scale that fits the simulated width into the available width (never enlarges).
        func scale(available: Double) -> Double { available <= 0 ? 1 : Swift.min(1, available / width) }
    }

    // MARK: Server settings

    static let cloudflarePorts = [80, 8080, 8880, 2052, 2082, 2086, 2095]

    /// nil when the port is acceptable, otherwise a German explanation (the plugin checks again).
    static func portProblem(_ text: String, minecraftPort: Int) -> String? {
        guard let port = Int(text.trimmingCharacters(in: .whitespaces)), (1...65535).contains(port) else { return "Port muss zwischen 1 und 65535 liegen." }
        if port == minecraftPort { return "Das ist der Minecraft-Port – bitte einen eigenen Port wählen." }
        return nil
    }

    static func portHint(_ port: Int) -> String {
        cloudflarePorts.contains(port)
            ? "Dieser Port funktioniert auch hinter Cloudflare (orange Wolke)."
            : "Hinter Cloudflare (orange Wolke) gehen nur 80, 8080, 8880, 2052, 2082, 2086 und 2095 – sonst die Domain nur als DNS-Eintrag (graue Wolke) nutzen."
    }

    static func serverStatus(_ server: JSON) -> (title: String, symbol: String, ok: Bool) {
        if !server["enabled"].bool { return ("Ausgeschaltet", "power.circle", false) }
        if server["running"].bool { return ("Online auf Port \(server["port"].int)", "checkmark.circle.fill", true) }
        let status = server["status"].string
        return (status.isEmpty ? "Startet nicht" : status, "exclamationmark.triangle.fill", false)
    }

    // MARK: Fields

    static let dayFormat = "yyyy-MM-dd"
    static let minuteFormat = "yyyy-MM-dd'T'HH:mm"

    static func date(_ text: String, withTime: Bool) -> Date? {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = withTime ? minuteFormat : dayFormat
        return formatter.date(from: text)
    }

    static func string(_ date: Date, withTime: Bool) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = withTime ? minuteFormat : dayFormat
        return formatter.string(from: date)
    }

    static func rgb(_ hex: String) -> (Double, Double, Double)? {
        let clean = hex.trimmingCharacters(in: .whitespaces).lowercased()
        guard clean.count == 7, clean.hasPrefix("#"), let value = Int(clean.dropFirst(), radix: 16) else { return nil }
        return (Double((value >> 16) & 0xff) / 255, Double((value >> 8) & 0xff) / 255, Double(value & 0xff) / 255)
    }

    static func hex(_ red: Double, _ green: Double, _ blue: Double) -> String {
        func part(_ value: Double) -> Int { Int((Swift.max(0, Swift.min(1, value)) * 255).rounded()) }
        return String(format: "#%02x%02x%02x", part(red), part(green), part(blue))
    }

    /// Image types the plugin accepts as-is; everything else (HEIC …) is re-encoded as JPEG by the app.
    static func imageType(_ data: Data) -> String? {
        let bytes = [UInt8](data.prefix(12))
        guard bytes.count >= 12 else { return nil }
        if bytes.starts(with: [0x89, 0x50, 0x4E, 0x47]) { return "image/png" }
        if bytes.starts(with: [0xFF, 0xD8, 0xFF]) { return "image/jpeg" }
        if bytes.starts(with: [0x47, 0x49, 0x46, 0x38]) { return "image/gif" }
        if bytes.starts(with: [0x52, 0x49, 0x46, 0x46]), Array(bytes[8..<12]) == [0x57, 0x45, 0x42, 0x50] { return "image/webp" }
        return nil
    }

    // MARK: AI

    /// Fields of a block the AI can fill: the long text fields.
    static func aiFields(_ type: BlockType) -> [Field] { type.fields.filter(\.isText) }

    /// Applies an `/v1/website/ai` answer like the web panel: title (when the block has one) plus the chosen text field.
    static func applyAI(_ block: JSON, result: JSON, field: Field, type: BlockType) -> JSON {
        var object = block.object
        let title = result["title"]
        if type.fields.contains(where: { $0.id == "title" }), !(title["de"].string.isEmpty && title["en"].string.isEmpty) { object["title"] = title }
        let body = field.kind == "i18n-html" ? result["html"] : result["text"]
        if body != .null { object[field.id] = body }
        return .object(object)
    }

    // MARK: Save conflicts

    static func saveBody(operation: String, site: JSON?, revision: Int) -> [String: JSON] {
        var body: [String: JSON] = ["operation": .string(operation), "expected": .number(Double(revision))]
        if let site { body["site"] = site }
        return body
    }
}
