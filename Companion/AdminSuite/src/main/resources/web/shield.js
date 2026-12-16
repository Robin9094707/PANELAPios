/* Simplex Panel Web 10.35.0 – Beitrittsschutz (IP-Limit, Notfall-Scan, Notfallbann), Client-Schutz & Vanilla-Pflicht, Live-Modus und Befehls-Sichtbarkeit. */
(function (S) {
  "use strict";
  var h = S.h, P = S.pages = S.pages || {};
  function fail(e) { S.toast(e && e.message ? e.message : String(e), "err"); }
  function when(ms) { return ms ? new Date(ms).toLocaleString("de-DE", { dateStyle: "short", timeStyle: "short" }) : "–"; }
  function left(ms) { var m = Math.max(0, Math.round((ms - Date.now()) / 60000)); return m >= 60 ? Math.floor(m / 60) + " h " + (m % 60) + " min" : m + " min"; }
  function number(label, value, min, max, onSave) {
    var i = S.input({ type: "number", min: String(min), max: String(max), value: String(value), style: { maxWidth: "110px" } });
    i.addEventListener("change", function () { var v = Math.max(min, Math.min(max, parseInt(i.value, 10) || min)); i.value = String(v); onSave(v); });
    return S.field(label, i);
  }

  // ------------------------------------------------------------------ Beitrittsschutz
  P["join-shield"] = async function (param, query, alive) {
    if (!S.has("join-shield-v1") || !S.can("data.join-shield")) { S.mount(S.lockedPage("Beitrittsschutz gesperrt", "data.join-shield")); return; }
    var data, box = h("div", { class: "stack" }), timer;
    async function load() { data = await S.api("join-shield", { quiet: true }); if (alive()) paint(); }
    async function post(body, done) {
      try { data = Object.assign(data, await S.api("join-shield", { body: body })); S.toast(done, "ok"); paint(); } catch (e) { fail(e); }
    }
    function paint() {
      S.clear(box);
      var e = data.emergency, st = data.settings || {}, manage = !!data.manage;
      // Notfallbann
      var emergency = e ? h("div", { class: "stack" },
        S.notice("Notfallbann aktiv seit " + when(e.started) + " von " + (e.actor || "?") + " – noch " + left(e.until) + ". Neue Konten" + (e.lockNewAccounts ? " und alle Beitritte unbekannter Konten" : "") + " werden abgewiesen.", "danger"),
        S.kv([["Gebannte Konten", String((e.accounts || []).length)], ["Betroffene IPs", String(e.ips || 0)], ["Grund", e.reason || "Bot-Welle"]]),
        (e.accounts || []).length ? h("div", { class: "list" }, e.accounts.map(function (a) {
          return h("div", { class: "item" }, h("div", { class: "meta grow" }, h("b", { text: a.name })), manage ? S.btn("Freigeben", { size: "sm", icon: "check", onClick: function () { post({ operation: "release", player: a.uuid }, a.name + " freigegeben."); } }) : null);
        })) : null,
        manage ? h("div", { class: "row wrap" },
          S.btn("Um 15 min verlängern", { icon: "clock", onClick: function () { post({ operation: "extend", minutes: 15 }, "Verlängert."); } }),
          S.btn("Notfallbann beenden", { kind: "primary", icon: "check", onClick: async function () {
            if (!await S.confirm("Notfallbann beenden?", "Alle im Notfallbann gesperrten Konten werden wieder freigegeben.", "Beenden")) return;
            post({ operation: "stop" }, "Notfallbann beendet.");
          } })) : null)
        : h("div", { class: "stack" }, h("p", { class: "muted", text: "Stoppt eine Bot-Welle mit einem Klick: Alle Konten, die in den letzten Minuten neu beigetreten sind, werden für die gewählte Dauer gebannt und neue Konten abgewiesen. Bekannte Spieler kommen weiter rein." }),
          manage ? h("div", { class: "row wrap" }, [15, 30, 60].map(function (m) {
            return S.btn(m + " min", { kind: m === (st.banMinutes || 30) ? "primary" : "", icon: "alert", onClick: async function () {
              if (!await S.confirm("Notfallbann starten?", "Alle Konten, die in den letzten " + (st.windowMinutes || 15) + " Minuten zum ersten Mal beigetreten sind, werden " + m + " Minuten gebannt. Neue Konten werden in dieser Zeit abgewiesen. Ausgeschlossene IPs zählen nicht.", "Starten", true)) return;
              post({ operation: "start", minutes: m }, "Notfallbann aktiv.");
            } });
          })) : null, h("p", { class: "small muted", text: "Im Spiel: /sas notfallbann [Dauer] · beenden mit /sas notfallbann aus" }));
      box.append(S.card("Notfallbann", { icon: "alert" }, emergency));
      // Einstellungen
      var settings = h("div", { class: "stack" },
        h("div", { class: "row wrap" }, h("b", { class: "grow", text: "IP-Limit" }), S.sw(!!st.ipLimit, function (v) { post({ operation: "settings", ipLimit: v }, "Gespeichert."); }, !manage)),
        number("Höchstens gleichzeitig online je IP", st.maxPerIp || 10, 1, 100, function (v) { post({ operation: "settings", maxPerIp: v }, "Gespeichert."); }),
        h("div", { class: "row wrap" }, h("b", { class: "grow", text: "Notfall-Scan bei Überschreitung" }), S.sw(!!st.scan, function (v) { post({ operation: "settings", scan: v }, "Gespeichert."); }, !manage)),
        number("Neue Konten dieser IP sperren (Minuten)", st.scanLockMinutes || 30, 1, 1440, function (v) { post({ operation: "settings", scanLockMinutes: v }, "Gespeichert."); }),
        number("Als „neu“ gilt ein Konto bis (Stunden)", st.newAccountHours || 24, 1, 720, function (v) { post({ operation: "settings", newAccountHours: v }, "Gespeichert."); }),
        number("Notfallbann: Standarddauer (Minuten)", st.banMinutes || 30, 1, 1440, function (v) { post({ operation: "settings", banMinutes: v }, "Gespeichert."); }),
        number("Notfallbann: erfasst Erstbeitritte der letzten (Minuten)", st.windowMinutes || 15, 1, 240, function (v) { post({ operation: "settings", windowMinutes: v }, "Gespeichert."); }),
        h("p", { class: "small muted", text: data.excludedIps + " ausgeschlossene IPs (Bann-Zentrale → Alt-Ausnahmen) zählen weder für das IP-Limit noch für Alts oder Banns." }));
      if (!manage) settings.querySelectorAll("input").forEach(function (i) { i.disabled = true; });
      box.append(S.card("IP-Limit & Notfall-Scan", { icon: "shield" }, settings));
      // Gesperrte IPs
      if ((data.ipLocks || []).length) box.append(S.card("Für neue Konten gesperrte IPs", { icon: "lock" }, h("div", { class: "list" }, data.ipLocks.map(function (l) {
        return h("div", { class: "item" }, h("div", { class: "meta grow" }, h("b", { text: l.ip }), h("small", { text: "noch " + left(l.until) })),
          manage ? S.btn("Entsperren", { size: "sm", onClick: function () { post({ operation: "unlock-ip", ip: l.ip }, "Entsperrt."); } }) : null);
      }))));
      // Geteilte Verbindungen
      box.append(S.card("Mehrere Konten an einer IP (online)", { icon: "users" }, (data.sharedConnections || []).length ? h("div", { class: "list" }, data.sharedConnections.map(function (c) {
        return h("div", { class: "item" }, h("div", { class: "meta grow" }, h("b", { text: c.ip + " · " + c.count + " Konten" }), h("small", { text: (c.players || []).join(", ") })),
          c.ignored ? S.badge("Ausgeschlossen", "") : c.count > (st.maxPerIp || 5) ? S.badge("Über Limit", "warn") : null);
      })) : S.empty("check", "Alles unauffällig", "Keine IP hat gerade mehrere Konten online.")));
      // Scans
      box.append(S.card("Letzte Notfall-Scans", { icon: "activity" }, (data.scans || []).length ? h("div", { class: "list" }, data.scans.map(function (s) {
        return h("div", { class: "item" }, h("div", { class: "meta grow" }, h("b", { text: (s.masked || "IP") + " · " + (s.verdict || "") }),
          h("small", { text: when(s.at) + " · ausgelöst von " + (s.trigger || "?") + " · " + (s.accounts || []).length + " online, " + (s.newAccounts || 0) + " neu, Punkte " + (s.score || 0) })),
          S.badge(s.bots ? "Gesperrt" : "OK", s.bots ? "warn" : "ok"));
      })) : S.empty("check", "Noch keine Scans", "Ein Scan startet automatisch, wenn eine IP das Limit überschreitet.")));
    }
    S.mount(S.h("h1", { text: "Beitrittsschutz" }), box);
    try { await load(); } catch (e) { S.mount(S.errorView(e)); return; }
    timer = setInterval(function () { if (!alive()) { clearInterval(timer); return; } load().catch(function () { }); }, 10000);
  };

  // ------------------------------------------------------------------ Live-Modus
  P["live-mode"] = async function (param, query, alive) {
    if (!S.has("live-mode-v1")) { S.mount(S.lockedPage("Live-Modus nicht verfügbar", null, "Benötigt Admin Suite 10.28.0.")); return; }
    var data, box = h("div", { class: "stack" });
    async function load() { data = await S.api("live-mode", { quiet: true }); if (alive()) paint(); }
    async function set(body, done) { try { await S.api("live-mode", { body: body }); S.toast(done, "ok"); await load(); } catch (e) { fail(e); } }
    function paint() {
      S.clear(box);
      var me = data.self;
      var own = me ? h("div", { class: "stack" },
        me.active ? S.notice("Live-Modus aktiv " + (me.untilDisconnect ? "bis du den Server verlässt" : "– noch " + left(me.until)) + (me.hideChat ? " · Chat ausgeblendet" : ""), "ok") : h("p", { class: "muted", text: "Für Streams und Aufnahmen: Staff-Meldungen, Tickets und Alarme bleiben stumm. Den öffentlichen Chat kannst du zusätzlich ausblenden." }),
        me.active ? S.btn("Live-Modus beenden", { kind: "primary", icon: "check", onClick: function () { set({ active: false }, "Beendet."); } })
          : h("div", { class: "row wrap" }, [[30, "30 min"], [60, "1 Stunde"], [120, "2 Stunden"], [0, "Bis Verbindungsende"]].map(function (o) {
            return S.btn(o[1], { icon: "bellOff", onClick: async function () {
              var hide = await S.confirm("Auch den Chat ausblenden?", "Zusätzlich den gesamten öffentlichen Chat für dich ausblenden? Staff-Meldungen sind in jedem Fall stumm.", "Ja, Chat ausblenden");
              set({ active: true, minutes: o[0], hideChat: hide }, "Live-Modus aktiv.");
            } });
          })))
        : S.notice("Verknüpfe dein Minecraft-Konto (Admin-Zugänge), um den Live-Modus von hier zu schalten. Im Spiel: /live", "info");
      box.append(S.card("Mein Live-Modus", { icon: "bellOff" }, own));
      box.append(S.card("Gerade im Live-Modus", { icon: "users" }, (data.active || []).length ? h("div", { class: "list" }, data.active.map(function (a) {
        return h("div", { class: "item" }, h("div", { class: "meta grow" }, h("b", { text: a.name }), h("small", { text: (a.untilDisconnect ? "bis Verbindungsende" : "noch " + left(a.until)) + (a.hideChat ? " · Chat aus" : "") })));
      })) : S.empty("check", "Niemand", "Kein Admin ist gerade im Live-Modus.")));
    }
    S.mount(S.h("h1", { text: "Live-Modus" }), box);
    try { await load(); } catch (e) { S.mount(S.errorView(e)); }
  };

  // ------------------------------------------------------------------ Befehls-Sichtbarkeit
  P["command-visibility"] = async function (param, query, alive) {
    if (!S.has("command-visibility-v1") || !S.can("data.commands")) { S.mount(S.lockedPage("Befehls-Sichtbarkeit gesperrt", "data.commands")); return; }
    var data, preview = (query && query.preview) || "", filter = "", box = h("div", { class: "stack" });
    async function load() { data = await S.api("command-visibility", { query: { preview: preview }, quiet: true }); if (alive()) paint(); }
    async function post(body) { try { data = Object.assign(data, await S.api("command-visibility", { body: body })); S.toast("Gespeichert – Spieler sehen die Änderung sofort.", "ok"); await load(); } catch (e) { fail(e); } }
    function paint() {
      S.clear(box);
      var manage = !!data.manage;
      box.append(S.card("Modus", { icon: "eye" }, h("div", { class: "stack" },
        S.segmented([["smart", "Smart (LuckPerms)"], ["permission", "Nur Bukkit-Rechte"], ["off", "Aus"]], data.mode, function (v) { if (manage) post({ operation: "settings", mode: v }); }),
        h("p", { class: "small muted", text: "Smart: Befehle ohne eigenes Recht (z. B. WorldEdit) sieht nur, wer ein Recht des Plugins hat. Ausführen regeln weiterhin die Rechte." }),
        h("div", { class: "row wrap" }, h("b", { class: "grow", text: "plugin:befehl-Varianten ausblenden" }), S.sw(!!data.hideNamespaced, function (v) { post({ operation: "settings", hideNamespaced: v }); }, !manage)))));
      var search = S.input({ placeholder: "Befehl oder Plugin filtern", value: filter });
      search.addEventListener("input", function () { filter = search.value.toLowerCase(); paintList(); });
      var previewInput = S.input({ placeholder: "Vorschau als Spieler (online)", value: preview });
      previewInput.addEventListener("change", function () { preview = previewInput.value.trim(); load().catch(fail); });
      var list = h("div", { class: "list" });
      function paintList() {
        S.clear(list);
        (data.commands || []).filter(function (c) { return !filter || c.command.indexOf(filter) >= 0 || (c.plugin || "").indexOf(filter) >= 0; }).slice(0, 300).forEach(function (c) {
          var state = c.hidden ? S.badge("Versteckt", "warn") : c.always ? S.badge("Immer sichtbar", "ok") : c.visibleForPreview === false ? S.badge("Für Vorschau unsichtbar", "") : c.visibleForPreview ? S.badge("Sichtbar", "info") : null;
          list.append(h("div", { class: "item" }, h("div", { class: "meta grow" }, h("b", { text: "/" + c.command }), h("small", { text: (c.plugin || "?") + (c.permission ? " · " + c.permission : " · kein Recht hinterlegt") })), state,
            manage ? h("div", { class: "row" },
              S.btn(c.always ? "Normal" : "Immer", { size: "sm", onClick: function () { post({ operation: c.always ? "unalways" : "always", command: c.command }); } }),
              S.btn(c.hidden ? "Zeigen" : "Verstecken", { size: "sm", onClick: function () { post({ operation: c.hidden ? "show" : "hide", command: c.command }); } })) : null));
        });
      }
      paintList();
      box.append(S.card("Befehle", { icon: "terminal" }, h("div", { class: "stack" }, h("div", { class: "row wrap" }, search, previewInput),
        data.preview ? S.notice(data.preview.player + " sieht " + data.preview.visible + " Befehle, " + data.preview.hidden + " sind ausgeblendet.", "info") : null,
        manage ? S.btn("Standardliste „immer sichtbar“ wiederherstellen", { size: "sm", onClick: function () { post({ operation: "reset-always" }); } }) : null, list)));
    }
    S.mount(S.h("h1", { text: "Befehls-Sichtbarkeit" }), box);
    try { await load(); } catch (e) { S.mount(S.errorView(e)); }
  };

  // ------------------------------------------------------------------ Client-Schutz & Vanilla-Pflicht (10.35.0)
  var ACTIONS = [["none", "Nichts"], ["notify", "Team benachrichtigen"], ["kick", "Trennen"], ["vanilla", "Vanilla-Pflicht auferlegen"], ["ban", "Bannen"]];
  var DURATIONS = [["30m", "30 Minuten"], ["6h", "6 Stunden"], ["1d", "1 Tag"], ["3d", "3 Tage"], ["7d", "7 Tage"], ["30d", "30 Tage"], ["0", "Dauerhaft"]];
  function tone(v) { return v === "VANILLA" ? "ok" : v === "MODDED" ? "warn" : v === "CHEAT" || v === "TAMPERED" ? "danger" : "info"; }
  function remaining(r) { if (r.permanent) return "dauerhaft"; var m = r.remainingMinutes || 0; return m >= 2880 ? "noch " + Math.floor(m / 1440) + " Tage" : m >= 120 ? "noch " + Math.floor(m / 60) + " h" : "noch " + Math.max(1, m) + " min"; }
  function choose(options, value, onChange, disabled) {
    var sel = h("select", { class: "input", disabled: !!disabled }, options.map(function (o) { return h("option", { value: o[0], text: o[1], selected: o[0] === value }); }));
    sel.addEventListener("change", function () { onChange(sel.value); });
    return sel;
  }
  P["client-guard"] = async function (param, query, alive) {
    if (!S.has("client-guard-v1") || !S.can("data.client-guard")) { S.mount(S.lockedPage("Client-Schutz gesperrt", "data.client-guard")); return; }
    var data, box = h("div", { class: "stack" }), timer;
    async function load() { data = await S.api("client-guard", { quiet: true }); if (alive()) paint(); }
    async function post(body, done) {
      try { await S.api("client-guard", { body: body }); S.toast(done, "ok"); await load(); } catch (e) { fail(e); }
    }
    async function restrict(uuid, name) {
      var minutes = await S.prompt("Vanilla-Pflicht für " + name, "Dauer in Minuten (0 = dauerhaft, 10080 = 7 Tage)", "10080", "Weiter", { type: "number", min: 0, max: 5256000 });
      if (minutes === null || minutes === undefined) return;
      var reason = await S.prompt("Grund", "Wird dem Spieler beim Trennen angezeigt", "Nur Vanilla-Client erlaubt", "Auferlegen");
      if (reason === null || reason === undefined) return;
      post({ operation: "restrict", player: uuid, minutes: Math.max(0, parseInt(minutes, 10) || 0), reason: String(reason) }, "Vanilla-Pflicht gesetzt.");
    }
    function paint() {
      S.clear(box);
      var st = data.settings || {}, manage = !!data.manage;
      box.append(S.card("Client-Schutz", { icon: "shield" }, h("div", { class: "stack" },
        h("p", { class: "muted", text: "Erkennt modifizierte Clients über Client-Brand, registrierte Mod-Kanäle (z. B. Voice Chat, Fabric API) und Schild-Proben auf Mod-Tastenbelegungen – auch Meteor mit Selbstschutz und Anti-Erkennungs-Mods (OpSec, Hidden-Meteor). Mit der Vanilla-Pflicht dürfen einzelne Java-Spieler nur noch mit unverändertem Client spielen." }),
        data.integrity && data.integrity.reliable === false ? S.notice("Integritätsproben pausiert: Auch Vanilla-Clients bestehen sie gerade nicht (neue Minecraft-Version?).", "warn") : null)));
      var diag = data.diagnostics || [], problems = diag.filter(function (d) { return d.level !== "info"; });
      if (data.diagnostics) box.append(S.card("Prüfstatus", { icon: problems.length ? "alert" : "check" }, h("div", { class: "stack" },
        problems.length ? null : S.notice("Prüfung beim Beitritt ist bereit.", "ok"),
        diag.map(function (d) { return S.notice(d.title + " – " + d.detail, d.level === "error" ? "danger" : d.level === "warning" ? "warn" : "info"); }),
        manage && problems.length ? S.btn("Prüfung beim Beitritt reparieren", { kind: "primary", icon: "settings", onClick: function () { post({ operation: "repair" }, "Prüfung beim Beitritt eingeschaltet."); } }) : null,
        h("p", { class: "small muted", text: "Im Spiel oder in der Konsole: /sas vanilla diagnose · /sas vanilla reparieren" }))));
      var rows = data.restrictions || [];
      box.append(S.card("Vanilla-Pflicht (" + rows.length + ")", { icon: "lock" }, rows.length ? h("div", { class: "list" }, rows.map(function (r) {
        return h("div", { class: "item" }, h("div", { class: "meta grow" }, h("b", { text: r.name + (r.online ? " ●" : "") }), h("small", { text: remaining(r) + " · " + r.reason + " · von " + r.actor })),
          manage ? S.btn("Aufheben", { size: "sm", icon: "check", onClick: function () { post({ operation: "lift", player: r.uuid }, "Vanilla-Pflicht aufgehoben."); } }) : null);
      })) : h("p", { class: "muted", text: "Für niemanden gilt die Vanilla-Pflicht. Im Spiel: /sas vanilla <Spieler> [7d|dauerhaft] [Grund]" })));
      var online = data.online || [];
      box.append(S.card("Java-Spieler online", { icon: "users" }, online.length ? h("div", { class: "list" }, online.map(function (p) {
        return h("div", { class: "item" },
          h("div", { class: "meta grow" }, h("b", { text: p.name }), h("small", { text: "Brand: " + (p.brand || "–") + ((p.mods || []).length ? " · " + p.mods.join(", ") : "") + (p.probe ? " · " + p.probe : "") })),
          S.badge(p.title, tone(p.verdict)), p.restricted ? S.badge("Vanilla-Pflicht", "warn") : null,
          manage ? S.btn("Prüfen", { size: "sm", onClick: function () { post({ operation: "probe", player: p.uuid }, "Prüfung gestartet."); } }) : null,
          manage && !p.restricted ? S.btn("Vanilla-Pflicht", { size: "sm", icon: "lock", onClick: function () { restrict(p.uuid, p.name); } }) : null);
      })) : h("p", { class: "muted", text: "Keine Java-Spieler online." })));
      function auto(label, kind) {
        var a = st[kind + "Action"], d = st[kind + "Duration"];
        return h("div", { class: "row wrap" }, h("b", { class: "grow", text: label }),
          choose(ACTIONS, a, function (v) { var b = { operation: "settings" }; b[kind + "Action"] = v; post(b, "Gespeichert."); }, !manage),
          a === "vanilla" || a === "ban" ? choose(DURATIONS.some(function (o) { return o[0] === d; }) ? DURATIONS : DURATIONS.concat([[d, d]]), d, function (v) { var b = { operation: "settings" }; b[kind + "Duration"] = v; post(b, "Gespeichert."); }, !manage) : null);
      }
      box.append(S.card("Automatische Maßnahmen (alle Spieler)", { icon: "alert" }, h("div", { class: "stack" },
        auto("Cheat-Client (Meteor, Wurst, Baritone …)", "cheat"), auto("Manipulierter Client (gefälschter Brand, Anti-Erkennung)", "tampered"), auto("Mods allgemein", "modded"),
        h("p", { class: "small muted", text: "Standard: nur Hinweise ans Team. Kick, Vanilla-Pflicht oder Bann lassen sich jederzeit einschalten." }))));
      var channels = h("input", { class: "input", placeholder: "Erlaubter Kanal, z. B. voicechat:*", disabled: !manage });
      box.append(S.card("Einstellungen", { icon: "settings" }, h("div", { class: "stack" },
        h("div", { class: "row wrap" }, h("b", { class: "grow", text: "Client-Schutz aktiv" }), S.sw(!!st.enabled, function (v) { post({ operation: "settings", enabled: v }, "Gespeichert."); }, !manage)),
        st.probeOnJoin === undefined ? null : h("div", { class: "row wrap" }, h("b", { class: "grow", text: "Jeden Java-Spieler beim Beitritt prüfen" }), S.sw(!!st.probeOnJoin, function (v) { post({ operation: "settings", probeOnJoin: v }, "Gespeichert."); }, !manage)),
        h("div", { class: "row wrap" }, h("b", { class: "grow", text: "Integritätsproben gegen Anti-Erkennungs-Mods" }), S.sw(!!st.integrityProbes, function (v) { post({ operation: "settings", integrityProbes: v }, "Gespeichert."); }, !manage)),
        h("div", { class: "row wrap" }, h("b", { class: "grow", text: "Vanilla-Pflicht: unbeantwortete Prüfung = trennen" }), S.sw(!!st.requireVerification, function (v) { post({ operation: "settings", requireVerification: v }, "Gespeichert."); }, !manage)),
        h("div", { class: "row wrap" }, (st.allowedChannels || []).map(function (c) {
          return S.btn(c + " ✕", { size: "sm", disabled: !manage, onClick: function () { post({ operation: "settings", allowedChannels: (st.allowedChannels || []).filter(function (x) { return x !== c; }) }, "Entfernt."); } });
        })),
        h("div", { class: "row wrap" }, channels, S.btn("Erlauben", { size: "sm", disabled: !manage, onClick: function () {
          var v = channels.value.trim().toLowerCase(); if (!v) return;
          post({ operation: "settings", allowedChannels: (st.allowedChannels || []).concat([v]) }, "Gespeichert.");
        } })),
        h("p", { class: "small muted", text: "Erlaubte Kanäle gelten trotz Vanilla-Pflicht nicht als Mod (Format namespace:pfad oder namespace:*)." }))));
      var events = data.events || [];
      box.append(S.card("Letzte Ereignisse", { icon: "clock" }, events.length ? h("div", { class: "list" }, events.slice(0, 40).map(function (e) {
        return h("div", { class: "item" }, h("div", { class: "meta grow" }, h("b", { text: (e.name || "") + " · " + e.title }), h("small", { text: (e.detail ? e.detail + " · " : "") + when(e.at) })));
      })) : h("p", { class: "muted", text: "Noch keine Ereignisse." })));
    }
    S.mount(S.h("h1", { text: "Client-Schutz & Vanilla-Pflicht" }), box);
    try { await load(); timer = setInterval(function () { if (!alive()) { clearInterval(timer); return; } load().catch(function () {}); }, 15000); } catch (e) { S.mount(S.errorView(e)); }
  };
})(window.Simplex);
