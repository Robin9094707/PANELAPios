import Foundation
import Combine

/// One directory for the home screen, Admin tab, direct accounts and Shortcuts.
enum SuiteTool: String, CaseIterable, Identifiable, Codable {
    case overview, briefing, powerBot, players, advertising, tickets, events, adminLog, histories, staffChat, tasks
    case assistant, diagnostics, lagMap, spark, crashes, console, operations, suiteBackups, worldTrim, serverEvents
    case discordStatus, scoreboard, discord, luckperms, lands, locks, commands
    case management, team, appSettings, settings, access, account, bark, quiet, memory, links, crossplay, functions
    case reports, bans, vpn, alts, ultrabans, statistics, menu, ticketSettings, online, dependencies
    case chat, restart, pairing
    case locker, smartRestart, automations, quickCenter
    case chatSilence
    case banCenter, communityTools, accountTransfer
    case serverUpdater, antiLag, adminAccess, homes, structures
    case worldViewer, joinShield, liveMode, commandVisibility
    case website
    case antiSpam
    case clientGuard
    case pluginUpdates, adminTeam, resourcePacks, shop, discordBot
    var id: String { rawValue }
    var title: String { metadata.0 }
    var symbol: String { metadata.1 }
    var group: String { metadata.2 }
    var permission: String { metadata.3 }
    var feature: String { metadata.4 }
    private var metadata: (String, String, String, String, String) {
        switch self {
        case .overview: return ("Admin Suite", "shield.lefthalf.filled", "Übersicht", "", "")
        case .briefing: return ("Rückblick", "sun.horizon.fill", "Übersicht & Verläufe", "", "")
        case .advertising: return ("Werbe-Zentrale", "megaphone.fill", "Kommunikation & Studio", "data.discord-ads", "ad-hub-v1")
        case .players: return ("Spieler", "person.2.fill", "Spieler & Rechte", "data.players", "")
        case .tickets: return ("Tickets", "ticket.fill", "Kommunikation & Studio", "data.tickets", "tickets-v1")
        case .events: return ("Ereignisse", "bell.badge.fill", "Übersicht & Verläufe", "data.events", "events-v1")
        case .adminLog: return ("Admin-Log", "list.bullet.clipboard.fill", "Übersicht & Verläufe", "data.admin-log", "admin-log-v1")
        case .histories: return ("Verläufe verwalten", "archivebox.fill", "Übersicht & Verläufe", "", "history-management-v1")
        case .staffChat: return ("Staff-Chat", "bubble.left.and.text.bubble.right.fill", "Kommunikation & Studio", "data.staff-chat", "staff-chat-v1")
        case .tasks: return ("Staff-Aufgaben", "checklist", "Kommunikation & Studio", "data.staff-tasks", "staff-tasks-v1")
        case .assistant: return ("KI-Assistent", "sparkles", "Server & Diagnose", "", "")
        case .diagnostics: return ("Diagnose", "waveform.path.ecg", "Server & Diagnose", "data.diagnostics", "diagnostics-v1")
        case .lagMap: return ("Lag-Karte", "map.fill", "Server & Diagnose", "data.diagnostics", "lag-map-v1")
        case .spark: return ("Spark-Profiler", "flame.fill", "Server & Diagnose", "data.diagnostics", "spark-v1")
        case .crashes: return ("Abstürze", "bolt.trianglebadge.exclamationmark.fill", "Server & Diagnose", "data.diagnostics", "crash-manager-v1")
        case .console: return ("Diagnose-Konsole", "terminal.fill", "Server & Diagnose", "data.diagnostics", "diagnostics-v1")
        case .powerBot: return ("PowerBot-Zentrale", "shield.lefthalf.filled", "Moderation & PowerBot", "data.powerbot", "powerbot-v1")
        case .serverEvents: return ("Event-Modus & Lockdown", "calendar.badge.clock", "Server & Diagnose", "data.server-events", "server-events-v1")
        case .operations: return ("Serverbetrieb & Neustart", "arrow.clockwise.circle.fill", "Server & Diagnose", "data.overview", "overview")
        case .suiteBackups: return ("Simplex Backups", "externaldrive.badge.timemachine", "Server & Diagnose", "", "simplex-backups-v1")
        case .worldTrim: return ("Welten-Trimmer", "scissors", "Server & Diagnose", "data.world-trim", "world-trim-v1")
        case .discordStatus: return ("Discord-Status", "paintpalette.fill", "Kommunikation & Studio", "data.discord-status", "discord-status-designer-v1")
        case .scoreboard: return ("Scoreboard", "list.bullet.rectangle.fill", "Kommunikation & Studio", "data.scoreboard", "scoreboard-designer-v1")
        case .discord: return ("Discord-Kanäle", "bubble.left.and.bubble.right.fill", "Kommunikation & Studio", "data.discord-channels", "")
        case .luckperms: return ("Ränge & Rechte", "crown.fill", "Spieler & Rechte", "data.luckperms", "luckperms-v1")
        case .homes: return ("Spieler-Homes", "house.fill", "Spieler & Rechte", "data.homes", "simplex-homes-admin-v1")
        case .structures: return ("Bauwerkzeuge", "cube.fill", "Server & Diagnose", "data.structures", "build-structures-v1")
        case .lands: return ("Länder", "map.fill", "Spieler & Rechte", "data.lands", "lands-v1")
        case .locks: return ("Rechte & Sperren", "lock.shield.fill", "Spieler & Rechte", "data.access-locks", "access-locks-v1")
        case .commands: return ("Befehle", "terminal.fill", "Spieler & Rechte", "data.commands", "command-rights-v1")
        case .management: return ("Suite-Verwaltung", "wrench.and.screwdriver.fill", "Einstellungen & Zugänge", "data.management", "")
        case .team: return ("Admin-Rollen", "person.badge.shield.checkmark.fill", "Einstellungen & Zugänge", "data.management", "admin-roles-v3")
        case .appSettings: return ("App-Einstellungen", "switch.2", "Einstellungen & Zugänge", "data.app-settings", "app-settings-v1")
        case .settings: return ("Suite-Einstellungen", "slider.horizontal.3", "Einstellungen & Zugänge", "data.settings", "")
        case .adminAccess: return ("Admin-Zugänge & Kontoverknüpfung", "person.badge.key.fill", "Einstellungen & Zugänge", "", "admin-delegation-v1")
        case .access: return ("Benutzer & Sitzungen", "person.badge.key.fill", "Einstellungen & Zugänge", "", "accounts-v1")
        case .account: return ("Konto & Sicherheit", "lock.shield.fill", "Einstellungen & Zugänge", "", "accounts-v2")
        case .bark: return ("Bark-Zentrale", "bell.badge.fill", "Einstellungen & Zugänge", "action.notifications.update", "events-v1")
        case .quiet: return ("Ruhezeiten", "moon.zzz.fill", "Einstellungen & Zugänge", "action.notifications.update", "quiet-hours-v1")
        case .memory: return ("RAM-Notfallneustart", "memorychip.fill", "Einstellungen & Zugänge", "data.memory", "memory-restart-v1")
        case .links: return ("Discord-Verknüpfungen", "link", "Einstellungen & Zugänge", "data.links", "links-v1")
        case .crossplay: return ("Geyser & Floodgate", "gamecontroller.fill", "Server & Diagnose", "data.crossplay", "crossplay-v1")
        case .functions: return ("Alle Funktionen", "square.grid.2x2.fill", "Weitere Funktionen", "", "")
        case .reports: return ("Reports", "flag.fill", "Moderation & PowerBot", "data.reports", "moderation-center-v1")
        case .bans: return ("Banns & Freigaben", "hand.raised.fill", "Moderation & PowerBot", "data.bans", "moderation-center-v1")
        case .vpn: return ("VPN-Schutz", "network", "Moderation & PowerBot", "data.vpn-whitelist", "moderation-center-v1")
        case .alts: return ("Alt-Accounts", "person.2.badge.key.fill", "Moderation & PowerBot", "data.alt-dashboard", "")
        case .ultrabans: return ("Ultrabanns", "shield.slash.fill", "Moderation & PowerBot", "data.ultrabans", "")
        case .statistics: return ("Statistiken", "chart.bar.xaxis", "Server & Diagnose", "data.statistics", "statistics")
        case .menu: return ("Java-/Bedrock-Adminmenüs", "gamecontroller.fill", "Weitere Funktionen", "action.menu.action", "")
        case .ticketSettings: return ("Ticket-Einstellungen", "ticket.fill", "Einstellungen & Zugänge", "data.ticket-settings", "tickets-v1")
        case .online: return ("Beitrittshinweise", "person.badge.plus", "Einstellungen & Zugänge", "data.online-settings", "online-notifications-v1")
        case .dependencies: return ("Plugin-Bibliotheken", "shippingbox.fill", "Server & Diagnose", "data.management", "")
        case .chat: return ("Serverchat", "bubble.left.and.bubble.right.fill", "Kommunikation & Studio", "data.chat", "public-chat-v1")
        case .restart: return ("Neustart planen", "arrow.clockwise.circle.fill", "Server & Diagnose", "data.operations", "restart-v1")
        case .pairing: return ("Kopplung & Verbindung", "key.horizontal.fill", "Einstellungen & Zugänge", "", "")
        case .locker: return ("Einbehaltungsablage", "archivebox.fill", "Moderation & PowerBot", "data.inventory", "item-locker-v1")
        case .smartRestart: return ("Smart-Neustart", "clock.arrow.2.circlepath", "Server & Diagnose", "data.operations", "smart-restart-v1")
        case .automations: return ("Automationen", "wand.and.stars", "Server & Diagnose", "data.server-events", "automations-v1")
        case .quickCenter: return ("Schnellzentrale", "bolt.circle.fill", "Übersicht & Verläufe", "", "quick-center-v1")
        case .chatSilence: return ("Chat-Ruhe & Stummschaltung", "bell.slash.fill", "Kommunikation & Studio", "data.chat-silence", "chat-silence-v1")
        case .banCenter: return ("Bann-Zentrale", "shield.slash.fill", "Moderation & PowerBot", "data.ban-center", "ban-center-v1")
        case .communityTools: return ("Community-Verwaltung", "storefront.fill", "Kommunikation & Studio", "data.community-tools", "community-tools-v1")
        case .accountTransfer: return ("Account-Transfer", "arrow.right.arrow.left.circle.fill", "Spieler & Rechte", "", "account-transfer-v1")
        case .serverUpdater: return ("Server-Updater", "arrow.down.app.fill", "Server & Diagnose", "data.server-updater", "server-updater-v1")
        case .antiLag: return ("Smart Anti-Lag", "bolt.shield.fill", "Server & Diagnose", "data.anti-lag", "smart-anti-lag-v1")
        case .worldViewer: return ("Weltansicht", "globe.europe.africa.fill", "Server & Diagnose", "data.world-viewer", "world-viewer-v1")
        case .joinShield: return ("Notfallbann & IP-Limit", "exclamationmark.shield.fill", "Moderation & PowerBot", "data.join-shield", "join-shield-v1")
        case .liveMode: return ("Live-Modus", "dot.radiowaves.left.and.right", "Kommunikation & Studio", "", "live-mode-v1")
        case .commandVisibility: return ("Befehls-Sichtbarkeit", "eye.slash.fill", "Spieler & Rechte", "data.commands", "command-visibility-v1")
        case .website: return ("Website", "globe", "Kommunikation & Studio", "data.website", "website-v1")
        case .antiSpam: return ("Anti-Spam & Link-Filter", "text.badge.xmark", "Moderation & PowerBot", "data.anti-spam", "anti-spam-v2")
        case .clientGuard: return ("Client-Schutz & Vanilla-Pflicht", "checkmark.shield.fill", "Moderation & PowerBot", "data.client-guard", "client-guard-v1")
        case .pluginUpdates: return ("Update-Zentrale", "arrow.down.circle.fill", "Server & Diagnose", "data.plugins", "plugin-updates-v1")
        case .adminTeam: return ("Admin-Team", "person.3.fill", "Spieler & Rechte", "", "admin-team-v1")
        case .resourcePacks: return ("Ressourcenpakete", "photo.stack.fill", "Kommunikation & Studio", "data.resource-packs", "resource-packs-v1")
        case .shop: return ("Shop", "cart.fill", "Kommunikation & Studio", "data.community-tools", "shop-admin-v2")
        case .discordBot: return ("Discord-Bot", "bubble.left.and.bubble.right.fill", "Kommunikation & Studio", "data.discord-channels", "discord-bot-admin-v1")
        }
    }
    func matches(_ query: String) -> Bool {
        let extra: String
        switch self {
        case .advertising: extra = " Werbung werben kopieren Anzeige Shortcut Kurzbefehle"
        case .powerBot: extra = " AutoMod Moderation Streit Mute Chatpause Fälle Systemanweisung KI"
        case .briefing: extra = " Übersicht Nacht Zusammenfassung letzter Besuch Neuigkeiten"
        case .locker: extra = " Items einbehalten gestohlen Diebstahl zurückgeben Inventar Ablage"
        case .smartRestart: extra = " Neustart automatisch Intervall Spieler online Countdown"
        case .automations: extra = " Wenn dann Regeln Ingame-Tag Zeitplan Auslöser Aktionen planen"
        case .quickCenter: extra = " Kacheln Neustart Wartung Ankündigung schnell Aktionen anpassen"
        case .chatSilence: extra = " Chat stummschalten stumm Ruhe Mute Erwähnungen Flüstern Spieler aufheben Töne Sounds ignorieren blockieren"
        case .serverUpdater: extra = " Paper Build Version Update aktualisieren server.jar Changelog Neuerungen"
        case .antiLag: extra = " Lag Lagmaschine Hotspot Mobs Redstone Trichter TPS MSPT Verursacher Teleport"
        case .worldViewer: extra = " Karte Map 3D Welt begehen laufen fliegen Texturen Spielerpositionen live Chunks"
        case .joinShield: extra = " Bot Botwelle Notfall Notfallbann IP Limit Scan Beitritt Schutz Angriff"
        case .liveMode: extra = " Stream Streamer Aufnahme stumm Tickets Staff Meldungen Chat ausblenden"
        case .website: extra = " Webseite Homepage Domain simplexsmp.eu Port Seiten Reiter News Banner Ankündigung Galerie Geschichte Regeln HTML Bilder Vorschau veröffentlichen"
        case .antiSpam: extra = " Spam Link Links Werbung Domain IP Regex Muster Filter Chat bereinigen Zalgo Unicode Lookalike Discord Einladung Servername"
        case .clientGuard: extra = " Meteor Wurst Hack Cheat Client Mods Fabric Forge Vanilla Pflicht nur Vanilla Brand Kanal Voice Chat Fingerabdruck Schild Probe Keybind Mod-Erkennung Baritone Freecam"
        case .pluginUpdates: extra = " Plugin Plugins Update aktualisieren Modrinth Hangar Spigot GitHub Geyser Bibliotheken veraltet Version"
        case .adminTeam: extra = " Admins Rollen Discord Minecraft Panel verknüpfen Setup-Link hinzufügen Operator"
        case .resourcePacks: extra = " Resource Pack Texturen Texturepack Bedrock Java Geyser mcpack zip hochladen"
        case .shop: extra = " Artikel Angebot Preise Points Kauf Erstattung Items verkaufen Bestand"
        case .discordBot: extra = " Discord Token Kanäle Befehle Meldungen Protokoll verbinden"
        case .commandVisibility: extra = " Tab Vervollständigung WorldEdit verstecken ausblenden LuckPerms Befehle sichtbar"
        case .banCenter: extra = " Bann Banns gesperrt entsperren aufheben Alt-Konto Alts IP LiteBans Migration Sperren Hauptbann"
        case .homes: extra = " SimplexHomes Koordinaten Favoriten Limit"
        case .structures: extra = " Struktur Schematic Kopieren Plattform Bauen Platzierungen Rückgängig"
        case .communityTools: extra = " Simplex Points Punkte Shop Angebot Bestand Quick Delivery Zustellung Discord Einladung Spieltag Scoreboard"
        case .adminAccess: extra = " Minecraft Discord Admins Unteradmins deaktivieren pausieren delegieren verbinden"
        case .access: extra = " Zugänge Serverregeln App-Benutzer Geräte Sitzungen Staff-Chat Rechte"
        case .accountTransfer: extra = " Spieler Profil Daten umziehen Inventar transferieren tauschen Rechte LuckPerms Homes"
        default: extra = ""
        }
        return SuiteSearch.matches(query, in: title + " " + group + " " + rawValue + extra)
    }
}

/// 5.16.1: tools that already live inside another tool are not shown a second time in the directory grid.
/// They stay reachable by search, Shortcuts and links.
enum SuiteToolCatalog {
    static func nested(_ tool: SuiteTool, features: Set<String>, live: Bool) -> Bool {
        switch tool {
        case .lagMap, .spark, .crashes, .console: return features.contains("diagnostics-v1")   // inside Diagnose
        case .bans, .ultrabans: return features.contains("ban-center-v1")                      // inside the Bann-Zentrale (5.27.0: Ultrabanns too)
        case .statistics: return !live                                                         // identical to Serverbetrieb without live data
        case .team: return features.contains("admin-team-v1")                                  // 6.0.0: inside Admin-Team
        case .discord: return features.contains("discord-bot-admin-v1")                        // 6.0.0: inside Discord-Bot
        case .dependencies: return features.contains("plugin-updates-v1")                      // 6.0.0: replaced by the Update-Zentrale
        default: return false
        }
    }
}

enum SuiteSearch {
    static func matches(_ query: String, in text: String) -> Bool {
        let locale = Locale(identifier: "de_DE")
        let haystack = text.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: locale)
        return query.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: locale)
            .split(whereSeparator: { $0.isWhitespace }).allSatisfy { haystack.contains($0) }
    }
}

struct SuiteLaunchRequest: Identifiable, Equatable {
    let id = UUID()
    var tool: SuiteTool = .overview
    var connection: UUID? = nil
    var place: String? = nil
    var prepareAd = false
    static func parse(_ url: URL) -> SuiteLaunchRequest? {
        guard url.scheme == "panel", url.host == "suite", url.path.isEmpty || url.path == "/",
              let components = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return nil }
        let items = components.queryItems ?? []
        guard Set(items.map(\.name)).count == items.count else { return nil }
        func value(_ name: String) -> String? { items.first { $0.name == name }?.value }
        guard let tool = SuiteTool(rawValue: value("tool") ?? "overview") else { return nil }
        if let id = value("connection"), UUID(uuidString: id) == nil { return nil }
        if let place = value("place"), place.range(of: "^[A-Za-z0-9_-]{1,40}$", options: .regularExpression) == nil { return nil }
        return SuiteLaunchRequest(tool: tool, connection: value("connection").flatMap(UUID.init(uuidString:)), place: value("place"), prepareAd: value("prepare") == "1")
    }
    var url: URL {
        var components = URLComponents(); components.scheme = "panel"; components.host = "suite"
        components.queryItems = [URLQueryItem(name: "tool", value: tool.rawValue)]
        if let connection { components.queryItems?.append(URLQueryItem(name: "connection", value: connection.uuidString)) }
        if let place { components.queryItems?.append(URLQueryItem(name: "place", value: place)) }
        if prepareAd { components.queryItems?.append(URLQueryItem(name: "prepare", value: "1")) }
        return components.url!
    }
}

@MainActor final class SuiteNavigationInbox: ObservableObject {
    static let shared = SuiteNavigationInbox()
    @Published var request: SuiteLaunchRequest?
    @discardableResult func open(_ url: URL) -> Bool {
        guard let request = SuiteLaunchRequest.parse(url) else { return false }
        self.request = request; return true
    }
}
