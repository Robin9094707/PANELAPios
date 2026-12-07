import Foundation

/// 5.21.0: pure logic for Beitrittsschutz, Live-Modus, Befehls-Sichtbarkeit and the Weltansicht bridge (no SwiftUI, unit-tested).
enum SuiteShieldModel {
    /// "noch 1 h 05 min" / "noch 12 min" for an absolute end time in epoch milliseconds.
    static func remaining(until: Double, now: Date = Date()) -> String {
        let minutes = max(0, Int(((until / 1000) - now.timeIntervalSince1970) / 60 + 0.5))
        if minutes >= 60 { return String(format: "noch %d h %02d min", minutes / 60, minutes % 60) }
        return "noch \(minutes) min"
    }

    /// Settings sent to POST /v1/join-shield, clamped exactly like the plugin does.
    static func clampedSetting(_ key: String, _ value: Int) -> Int {
        switch key {
        case "maxPerIp": return min(100, max(1, value))
        case "scanLockMinutes", "banMinutes": return min(1440, max(1, value))
        case "newAccountHours": return min(720, max(1, value))
        case "windowMinutes": return min(240, max(1, value))
        default: return value
        }
    }

    /// Live mode durations offered in the app (0 = until disconnect).
    struct LiveDuration: Hashable { let minutes: Int; let title: String }
    static let liveDurations: [LiveDuration] = [LiveDuration(minutes: 30, title: "30 Minuten"), LiveDuration(minutes: 60, title: "1 Stunde"),
                                                LiveDuration(minutes: 120, title: "2 Stunden"), LiveDuration(minutes: 0, title: "Bis Verbindungsende")]

    static func liveSummary(_ state: JSON) -> String {
        guard state["active"].bool else { return "Aus" }
        let time = state["untilDisconnect"].bool ? "bis Verbindungsende" : remaining(until: state["until"].double)
        return time + (state["hideChat"].bool ? " · Chat ausgeblendet" : "")
    }

    /// Visible state of one row of /v1/command-visibility.
    static func commandState(_ row: JSON) -> String {
        if row["hidden"].bool { return "Versteckt" }
        if row["always"].bool { return "Immer sichtbar" }
        switch row["visibleForPreview"] {
        case .bool(true): return "Sichtbar"
        case .bool(false): return "Ausgeblendet"
        default: return row["permission"].string.isEmpty ? "Smart" : "Nach Recht"
        }
    }

    // MARK: Weltansicht bridge

    /// Only these API paths may be requested by the embedded renderer.
    static let bridgePaths: Set<String> = ["world/info", "world/players", "world/blocks", "world/atlas", "world/tile", "world/chunk", "world/chunks", "world"]

    struct BridgeRequest: Equatable {
        let kind: String
        let path: String
        let query: [String: String]
    }

    /// Validates a message from the web view; nil when it must be rejected.
    static func bridgeRequest(_ body: Any) -> BridgeRequest? {
        guard let dict = body as? [String: Any], let kind = dict["kind"] as? String, let path = dict["path"] as? String,
              ["json", "bytes", "post"].contains(kind), bridgePaths.contains(path) else { return nil }
        if kind == "post", path != "world" { return nil }
        var query: [String: String] = [:]
        for (key, value) in (dict["query"] as? [String: Any]) ?? [:] {
            guard key.count <= 16, key.allSatisfy({ $0.isLetter }) else { return nil }
            let text: String
            if let n = value as? NSNumber { text = n.stringValue } else if let s = value as? String { text = s } else { continue }
            // 5.21.1: a chunk batch list ("cx,cz;…", 12 pairs) is longer than other values.
            guard text.count <= (key == "list" ? 400 : 80) else { return nil }
            if !text.isEmpty { query[key] = text }
        }
        return BridgeRequest(kind: kind, path: path, query: query)
    }

    /// Bootstrap page for the embedded renderer. The script is the plugin's own web/world.js.
    static func viewerPage(script: String, focus: String?, mode: String, canTeleport: Bool) -> String {
        let options: [String: Any] = ["focus": focus ?? "", "mode": mode, "canTeleport": canTeleport, "touch": true, "alwaysOn": true, "distance": 4]
        let json = (try? JSONSerialization.data(withJSONObject: options)).flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
        // "</script" inside the script would end the tag early.
        let safe = script.replacingOccurrences(of: "</script", with: "<\\/script")
        return """
        <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no,viewport-fit=cover">
        <style>html,body{margin:0;height:100%;background:#0b1020;overflow:hidden;-webkit-user-select:none;-webkit-touch-callout:none}#v{position:fixed;inset:0}</style></head>
        <body><div id="v"></div><script>
        (function(){
          // 5.21.2: script errors appear on screen instead of an empty view.
          function show(m){var d=document.getElementById("e");if(!d){d=document.createElement("div");d.id="e";d.style.cssText="position:fixed;left:10px;right:10px;bottom:50px;z-index:9;background:rgba(120,20,30,.88);color:#fff;font:12px -apple-system,sans-serif;padding:8px 10px;border-radius:10px";document.body.appendChild(d);}d.textContent="Weltansicht-Fehler: "+m;}
          window.addEventListener("error",function(e){show(e.message||"unbekannt");});
          window.addEventListener("unhandledrejection",function(e){show((e.reason&&e.reason.message)||String(e.reason));});
          function call(kind,path,query,body){return window.webkit.messageHandlers.suite.postMessage({kind:kind,path:path,query:query||{},body:body||null});}
          function bin(b64){var s=atob(b64),u=new Uint8Array(s.length);for(var i=0;i<s.length;i++)u[i]=s.charCodeAt(i);return u;}
          window.SimplexAppTransport={
            json:async function(p,q){return JSON.parse(await call("json",p,q));},
            bytes:async function(p,q){return bin(await call("bytes",p,q));},
            post:async function(p,b){return JSON.parse(await call("post",p,null,b));}
          };
        })();
        </script><script>\(safe)</script><script>
        (function(){var o=\(json);if(!o.focus)delete o.focus;o.transport=window.SimplexAppTransport;window.viewer=SimplexWorld.mount(document.getElementById("v"),o);})();
        </script></body></html>
        """
    }
}
