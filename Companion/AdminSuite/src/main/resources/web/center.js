/* Simplex Panel Web – 11.0.0: Update-Zentrale, Admin-Team, Ressourcenpakete, Shop und Discord-Bot. */
(function (S) {
  "use strict";
  var h = S.h, P = S.pages = S.pages || {};
  function fail(e) { S.toast(e && e.message ? e.message : String(e), "err"); }
  function mb(n) { return n ? (n / 1048576).toLocaleString("de-DE", { maximumFractionDigits: 1 }) + " MB" : ""; }
  function when(ms) { return ms ? new Date(ms).toLocaleString("de-DE", { dateStyle: "medium", timeStyle: "short" }) : "–"; }
  function toggle(label, value, change, hint) { return h("div", { class: "setting-row" }, h("div", { class: "grow" }, h("b", { text: label }), hint ? h("div", { class: "small muted", text: hint }) : null), S.sw(!!value, change)); }
  function select(options, value, change) {
    var s = h("select", { class: "input" }, options.map(function (o) { return h("option", { value: o[0], text: o[1] }); })); s.value = value;
    if (s.selectedIndex < 0 && options.length) { if (value) { s.appendChild(h("option", { value: value, text: value })); s.value = value; } else s.selectedIndex = 0; }
    if (change) s.addEventListener("change", function () { change(s.value); }); return s;
  }
  function row(ic, title, sub, badges, actions) {
    return h("div", { class: "item" }, typeof ic === "string" ? h("div", { class: "ico-tile" }, S.icon(ic)) : ic, h("div", { class: "meta grow" }, h("b", { text: title }), sub ? h("div", { class: "small muted", text: sub }) : null,
      badges && badges.filter(Boolean).length ? h("div", { class: "row wrap", style: { gap: "6px", marginTop: "5px" } }, badges) : null), actions ? h("div", { class: "row wrap" }, actions) : null);
  }
  /** Common page frame: load, paint, post with notice, reload. */
  function page(id, feature, perm, title, crumb, build) {
    P[id] = async function (param, query, alive) {
      if (!S.has(feature)) { S.mount(S.lockedPage(title, null, "Dieser Bereich braucht Admin Suite 11.0.0.")); return; }
      if (perm && !S.can(perm)) { S.mount(S.lockedPage(title + " gesperrt", perm)); return; }
      var ctx = { alive: alive, path: id, data: null, param: param };
      ctx.load = async function (quiet) { ctx.data = await S.api(ctx.path, { quiet: quiet }); if (alive()) ctx.paint(); };
      ctx.post = async function (body, reload) { try { var r = await S.api(ctx.path, { body: Object.assign({ confirmed: true }, body) }); S.toast((r && r.notice) || "Gespeichert"); if (reload !== false) await ctx.load(true); return r; } catch (e) { fail(e); return null; } };
      S.title(title, crumb); build(ctx);
      try { await ctx.load(false); } catch (e) { S.mount(S.errorView(e, function () { P[id](param, query, alive); })); }
    };
  }

  // ================================================================== Update-Zentrale
  var IMPORTANCE = { critical: ["Sicherheit", "danger", "alert"], important: ["Wichtig", "warn", "alert"], major: ["Großer Sprung", "warn"], normal: ["Update", "info"], minor: ["Klein", ""] };
  var SITES = { modrinth: "Modrinth", hangar: "Hangar", spigot: "SpigotMC", github: "GitHub", geysermc: "GeyserMC" };
  page("plugin-updates", "plugin-updates-v1", "data.plugins", "Update-Zentrale", "Plugins, Bibliotheken und Simplex-Dateien an einem Ort", function (c) {
    var filter = "open", text = "", timer = null, list = h("div", { class: "list" }), job = h("div");
    function paintJob(j) {
      S.clear(job); if (!j || !j.phase || j.phase === "idle") return;
      job.append(j.running ? h("div", { class: "card stack" }, h("div", { class: "row" }, h("span", { class: "spin" }), h("b", { text: j.message })), j.total ? S.bar(j.done, j.total, 101) : null)
        : S.notice(j.message + (j.errors && j.errors.length ? "\n" + j.errors.join("\n") : ""), j.phase === "failed" ? "danger" : j.phase === "partial" ? "warn" : "ok"));
    }
    function watch() {
      if (timer) return;
      timer = setInterval(async function () {
        if (!c.alive()) { clearInterval(timer); timer = null; return; }
        try { var r = await S.api("plugin-updates", { query: { job: "true" }, quiet: true }); paintJob(r.job); if (!r.job.running) { clearInterval(timer); timer = null; await c.load(true); } } catch (e) { /* next tick */ }
      }, 1500);
    }
    async function run(body) { var r = await c.post(body, false); if (r) { paintJob(r.job || { phase: "check", running: true, message: "Gestartet …" }); watch(); } }
    async function restart() {
      var choice = select([["60", "1 Minute"], ["300", "5 Minuten"], ["600", "10 Minuten"], ["1800", "30 Minuten"]], "300"), dlg;
      dlg = S.modal("Server neu starten", h("div", { class: "stack" }, S.field("Vorlauf", choice, "Spieler sehen einen Countdown als Bossleiste auf Deutsch oder Englisch.")), [S.btn("Neustart planen", { kind: "primary", onClick: async function () { dlg.close(); await c.post({ operation: "restart", seconds: Number(choice.value) }, false); } })]);
    }
    function details(r) {
      var link = S.input({ value: r.link || "", placeholder: "https://modrinth.com/plugin/…" }), dlg, m = c.data.manage;
      dlg = S.modal(r.name, h("div", { class: "stack" },
        S.kv([["Installiert", r.version], ["Verfügbar", r.latest], ["Vorgemerkt", r.staged], ["Datei", r.filename], ["Autoren", (r.authors || []).join(", ")], ["Minecraft", (r.gameVersions || []).slice(-8).join(", ")], ["Größe", mb(r.size)]]),
        r.error ? S.notice(r.error, "danger") : null, r.hint ? S.notice(r.hint, "info") : null,
        r.fits === "no" ? S.notice("Der Anbieter nennt Minecraft " + c.data.minecraft + " noch nicht als unterstützt.", "warn") : r.fits === "unknown" ? S.notice("Der Anbieter nennt keine unterstützten Minecraft-Versionen.", "warn") : null,
        (r.sites || []).length ? h("div", { class: "list" }, r.sites.map(function (s) { return row("globe", SITES[s.source] || s.source, s.title + " · " + s.version + (s.trust === "HASH" ? " · Datei eindeutig erkannt" : s.trust === "NAME" ? " · nur am Namen erkannt, bitte prüfen" : ""), null, s.page ? h("a", { class: "btn sm", href: s.page, target: "_blank", rel: "noopener noreferrer", text: "Öffnen" }) : null); })) : S.notice("Auf keiner unterstützten Seite gefunden. Du kannst unten einen Link hinterlegen.", "info"),
        r.changelog ? h("details", {}, h("summary", { text: "Änderungen" }), h("p", { class: "small", style: { whiteSpace: "pre-wrap" }, text: r.changelog })) : null,
        m ? S.field("Feste Quelle", link, "Leer = automatisch suchen. Möglich: Modrinth, Hangar, SpigotMC, GitHub.") : null), !m ? [] : [
        S.btn(r.ignored ? "Wieder prüfen" : "Ignorieren", { kind: "ghost", onClick: async function () { dlg.close(); await c.post({ operation: "ignore", plugin: r.name, enabled: !r.ignored }); } }),
        S.btn("Quelle speichern", { onClick: async function () { dlg.close(); await run({ operation: "link", plugin: r.name, link: link.value }); } }),
        r.status === "staged" ? S.btn("Vormerkung entfernen", { kind: "danger", onClick: async function () { dlg.close(); await c.post({ operation: "unstage", plugin: r.name }); } })
          : (r.status === "update" || r.status === "incompatible") && !r.manual ? S.btn("Vormerken", { kind: "primary", icon: "download", onClick: async function () { dlg.close(); if ((r.importance === "major" || r.status === "incompatible" || r.trust === "NAME") && !await S.confirm("Trotzdem vormerken?", "Dieses Update ist ein großer Versionssprung, nicht für deine Minecraft-Version angegeben oder nur am Namen erkannt. Vorher Änderungen lesen und ein Backup anlegen.", "Vormerken", true)) return; await run({ operation: "stage", plugins: [r.name] }); } }) : null].filter(Boolean), { wide: true, noFocus: true });
    }
    function paintList() {
      S.clear(list);
      var items = (c.data.items || []).filter(function (r) {
        var hit = !text || (r.name + " " + (r.source || "")).toLowerCase().indexOf(text.toLowerCase()) >= 0;
        return hit && (filter === "all" || filter === "open" && ["update", "staged"].indexOf(r.status) >= 0 || filter === "check" && ["unknown", "incompatible"].indexOf(r.status) >= 0);
      });
      items.forEach(function (r) {
        var imp = IMPORTANCE[r.importance], el = row("puzzle", r.name, r.status === "update" || r.status === "staged" ? r.version + " → " + (r.staged || r.latest) : r.version + (r.status === "self" ? " · eigene Dateien oben" : ""),
          [r.status === "staged" ? S.badge("Bereit für Neustart", "ok", "check") : r.status === "update" && imp ? S.badge(imp[0], imp[1], imp[2]) : r.status === "unknown" ? S.badge("Keine Quelle", "") : r.status === "incompatible" ? S.badge("Noch nicht für " + c.data.minecraft, "warn") : S.badge(r.ignored ? "Ignoriert" : "Aktuell", ""),
            r.source ? S.badge(SITES[r.source] || r.source, "info") : null, r.error ? S.badge("Fehler", "danger", "alert") : null], S.btn("Details", { size: "sm", onClick: function () { details(r); } }));
        list.append(el);
      });
      if (!items.length) list.append(S.empty(filter === "open" ? "check" : "puzzle", filter === "open" ? "Nichts offen" : "Keine Treffer", c.data.checkedAt ? "Zuletzt geprüft: " + when(c.data.checkedAt) : "Noch nicht geprüft."));
    }
    function settings() {
      var s = Object.assign({}, c.data.settings), dlg;
      dlg = S.modal("Updates einstellen", h("div", { class: "stack" },
        toggle("Täglich prüfen", s.enabled, function (v) { s.enabled = v; }), toggle("Sichere Updates automatisch vormerken", s.mode === "stage", function (v) { s.mode = v ? "stage" : "notify"; }, "Nur mit Prüfsumme, passender Minecraft-Version und ohne großen Versionssprung."),
        toggle("Simplex-Dateien automatisch vormerken", s.selfAutomatic, function (v) { s.selfAutomatic = v; }, "Suite, SimplexStart und Geyser-Brücken aus dem eigenen GitHub-Release."),
        toggle("Vorabversionen einbeziehen", s.includePrerelease, function (v) { s.includePrerelease = v; }), toggle("Admins im Spiel informieren", s.notifyIngame, function (v) { s.notifyIngame = v; })),
        [S.btn("Speichern", { kind: "primary", onClick: async function () { dlg.close(); await c.post(Object.assign({ operation: "settings" }, s)); } })]);
    }
    c.paint = function () {
      var d = c.data, m = d.manage, self = d.self || {}, staged = (d.items || []).some(function (r) { return r.status === "staged"; }) || (self.items || []).some(function (i) { return i.staged; });
      S.title("Update-Zentrale", d.checkedAt ? "Geprüft: " + when(d.checkedAt) : "", h("div", { class: "row" }, S.btn("Prüfen", { icon: "refresh", onClick: function () { return run({ operation: "check" }); } }), m ? S.btn("", { icon: "settings", title: "Einstellungen", onClick: settings }) : null));
      paintJob(d.job); if (d.job && d.job.running) watch(); paintList();
      var search = S.searchBox("Plugin suchen", function (v) { text = v; paintList(); }), old = (d.libraries || []).filter(function (l) { return l.outdated; });
      S.mount(h("div", { class: "stack" }, job,
        staged ? h("div", { class: "card row wrap" }, h("div", { class: "grow" }, h("b", { text: "Updates liegen bereit" }), h("div", { class: "small muted", text: "Paper tauscht die Dateien beim nächsten Start." })), m ? S.btn("Neustart planen", { kind: "primary", icon: "refresh", onClick: restart }) : null) : null,
        self.items ? S.card("Simplex", { icon: "sparkles", cls: "pad-list", sub: self.available ? "Neue Version " + self.version + " verfügbar" : "Alle Dateien sind aktuell", actions: self.available && m ? S.btn("Alle vormerken", { kind: "primary", size: "sm", onClick: function () { return run({ operation: "self", components: [] }); } }) : null }, h("div", { class: "list" }, self.items.map(function (i) { return row("box", i.name, i.installed + (i.newer ? " → " + i.latest : ""), [i.staged ? S.badge("Bereit für Neustart", "ok") : i.newer ? S.badge("Neu", "info") : S.badge("Aktuell", "")]); }))) : null,
        S.card("Plugins", { icon: "puzzle", cls: "pad-list", sub: d.summary || "Keine offenen Updates", actions: m && d.safe ? S.btn(d.safe + " sichere vormerken", { kind: "primary", size: "sm", onClick: function () { return run({ operation: "stage-safe" }); } }) : null },
          h("div", { class: "row wrap" }, S.segmented([["open", "Offen"], ["check", "Zu prüfen"], ["all", "Alle"]], filter, function (v) { filter = v; paintList(); }), search), list),
        (d.libraries || []).length ? S.card("Bibliotheken", { icon: "layers", cls: "pad-list", sub: old.length ? old.length + " haben eine neuere Version. Sie werden mit dem jeweiligen Plugin aktualisiert." : "Alle aktuell" }, h("details", {}, h("summary", { text: d.libraries.length + " Bibliotheken anzeigen" }), h("div", { class: "list" }, d.libraries.map(function (l) { return row("layers", l.id, l.version + (l.outdated ? " → " + l.latest : "") + " · " + (l.plugins || []).join(", ")); })))) : null,
        Object.keys(d.sourceErrors || {}).length ? S.notice("Nicht erreichbar: " + Object.keys(d.sourceErrors).map(function (k) { return (SITES[k] || k) + " (" + d.sourceErrors[k] + ")"; }).join(", "), "warn") : null));
    };
  });

  // ================================================================== Admin-Team
  page("admin-team", "admin-team-v1", null, "Admin-Team", "Minecraft, Discord und Panel-Konto jeder Person", function (c) {
    function setupLink(r) {
      if (!r || !r.setupLink) return;
      S.modal("Einmaliger Setup-Link", h("div", { class: "stack" }, S.notice("Nur an diese Person geben. Gültig für " + Math.round(r.minutes / 60) + " Stunden und genau einmal.", "warn"), r.username ? S.kv([["Benutzername", r.username]]) : null, S.input({ value: r.setupLink, readonly: true })), [S.btn("Kopieren", { kind: "primary", icon: "copy", onClick: function () { return S.copy(r.setupLink, "Setup-Link"); } })]);
    }
    function modes(none) { return (none ? [["", "Vorgabe (" + (c.data.modes.find(function (m) { return m.id === c.data.defaultMode; }) || {}).title + ")"]] : []).concat(c.data.modes.map(function (m) { return [m.id, m.title + " – " + m.explain]; })); }
    function roles() { return (c.data.roles || []).map(function (r) { return [r.id || r.key, r.name || r.id]; }); }
    function target(r) { return { minecraft: r.minecraft || "", username: r.username || "" }; }
    function edit(r) {
      var dlg, mode = select(modes(true), r.mode === c.data.defaultMode ? "" : r.mode), role = select([["NONE", "Keine Rolle im Spiel"]].concat(roles().filter(function (x) { return x[0] !== "NONE"; })), r.role || "NONE"),
        mc = S.input({ value: r.minecraftName || "", placeholder: "Minecraft-Name oder UUID" }), dc = S.input({ value: r.discord || "", placeholder: "Discord-Benutzer-ID", inputmode: "numeric" }), user = S.input({ placeholder: "Benutzername" }), preset = select((c.data.presets || []).map(function (p) { return [p.id, p.title]; }), "support");
      function act(label, body, kind) { return S.btn(label, { kind: kind || "", onClick: async function () { var x = await c.post(Object.assign(target(r), body())); if (x) { dlg.close(); setupLink(x); } } }); }
      dlg = S.modal(r.name, h("div", { class: "stack" }, r.exempt ? S.notice("Immer freigeschaltet: " + (r.owner ? "Hauptadmin" : r.operator ? "Server-Operator" : "gebundener Hauptadmin") + ".", "ok") : r.missing.length ? S.notice("Fehlt noch: " + r.missing.join(", ") + ". Rolle und Rechte bleiben gespeichert und pausieren so lange.", "warn") : S.notice("Alles verknüpft.", "ok"),
        r.exempt ? null : h("div", { class: "stack" }, S.field("Zugang", mode), act("Zugang speichern", function () { return { operation: "mode", mode: mode.value }; })),
        r.minecraft && !r.exempt ? h("div", { class: "stack" }, S.field("Rolle im Spiel", role), act("Rolle speichern", function () { return { operation: "role", role: role.value }; })) : null,
        r.username ? h("div", { class: "stack" }, S.field("Minecraft-Konto", mc), act("Minecraft verknüpfen", function () { return { operation: "minecraft", player: mc.value }; })) : null,
        r.minecraft ? h("div", { class: "stack" }, S.field("Discord", dc, "Entwicklermodus in Discord → Rechtsklick auf die Person → ID kopieren. Leer = trennen."), act("Discord verknüpfen", function () { return { operation: "discord", discord: dc.value }; })) : null,
        r.username ? h("div", { class: "row wrap" }, act("Setup-Link erstellen", function () { return { operation: "setup-link" }; }), h("a", { class: "btn", href: "#/admin-access", onClick: function () { dlg.close(); }, text: "Rechte im Panel" })) : h("div", { class: "stack" }, S.field("Panel-Konto anlegen oder zuordnen", user), S.field("Vorlage für Rechte", preset), act("Panel-Konto verbinden", function () { return { operation: "panel-user", newUser: user.value, preset: preset.value }; }, "primary"))), [], { wide: true, noFocus: true });
    }
    function add() {
      var dlg, mc = S.input({ placeholder: "Minecraft-Name oder UUID" }), dc = S.input({ placeholder: "optional", inputmode: "numeric" }), user = S.input({ placeholder: "optional" }), role = select(roles(), "SUPPORT"), mode = select(modes(false), c.data.defaultMode), preset = select((c.data.presets || []).map(function (p) { return [p.id, p.title]; }), "support");
      dlg = S.modal("Admin hinzufügen", h("div", { class: "stack" }, S.field("Minecraft", mc, "Die Person muss den Server schon einmal besucht haben."), S.field("Rolle im Spiel", role), S.field("Zugang", mode), S.field("Discord-Benutzer-ID", dc), S.field("Neues Panel-Konto", user), S.field("Rechte im Panel", preset)),
        [S.btn("Hinzufügen", { kind: "primary", onClick: async function () { var r = await c.post({ operation: "add", minecraft: mc.value, role: role.value, mode: mode.value, discord: dc.value, newUser: user.value, preset: preset.value }); if (r) { dlg.close(); setupLink(r); } } })], { wide: true });
    }
    c.paint = function () {
      var d = c.data;
      S.title("Admin-Team", d.incomplete ? d.incomplete + " unvollständig" : "Alle vollständig", d.manage ? S.btn("Admin hinzufügen", { kind: "primary", icon: "plus", onClick: add }) : null);
      S.mount(h("div", { class: "stack" }, d.manage ? S.card("Vorgabe", { icon: "shieldCheck" }, h("div", { class: "stack" }, toggle("Verknüpfung ist Pflicht", d.enforce, function (v) { c.post({ operation: "settings", enforce: v }); }, "Wer unvollständig ist, behält Rolle und Rechte. Sie pausieren bis zur Verknüpfung."), S.field("Standard für neue Admins", select(modes(false), d.defaultMode, function (v) { c.post({ operation: "settings", defaultMode: v }); })), d.discordAvailable ? null : S.notice("Der Discord-Bot ist aus. Discord wird deshalb gerade nicht verlangt.", "info"))) : null,
        S.card("Personen", { icon: "users", cls: "pad-list" }, h("div", { class: "list" }, d.items.map(function (r) {
          return row(S.avatar(r.name), r.name, [r.roleTitle, r.username ? "Panel: " + r.username : ""].filter(Boolean).join(" · "), [r.exempt ? S.badge(r.owner ? "Hauptadmin" : "Operator", "ok", "crown") : r.missing.length ? S.badge("Pausiert: " + r.missing.join(", ") + " fehlt", "warn") : S.badge("Aktiv", "ok", "check"),
            S.badge("Minecraft", r.minecraft ? "info" : "", r.minecraft ? "check" : "x"), S.badge("Discord", r.discord ? "info" : "", r.discord ? "check" : "x"), S.badge("Panel", r.username ? "info" : "", r.username ? "check" : "x"), r.online ? S.badge("Im Spiel", "ok") : null], d.manage ? S.btn("Bearbeiten", { size: "sm", onClick: function () { edit(r); } }) : null);
        })))));
    };
  });

  // ================================================================== Ressourcenpakete
  var ROUTE = { website: "Website", port: "Eigener Port", external: "Externer Host", manual: "Eigene Adresse", bridge: "Sentinel-Brücke", geyser: "Geyser-Ordner", "": "Kein Weg eingerichtet" };
  page("resource-packs", "resource-packs-v1", "data.resource-packs", "Ressourcenpakete", "Java und Bedrock gemeinsam verwalten", function (c) {
    function pick(replace, name) {
      var f = h("input", { type: "file", accept: ".zip,.mcpack" });
      f.addEventListener("change", async function () {
        var file = f.files[0]; if (!file) return; if (file.size > 250 * 1048576) { S.toast("Höchstens 250 MB", "err"); return; }
        S.toast("Paket wird hochgeladen …");
        try { var r = await S.api("resource-packs/upload", { body: file, type: "application/octet-stream", query: { name: name || file.name, replace: replace }, timeout: 900000 }); S.toast(r.notice); await c.load(true); } catch (e) { fail(e); }
      });
      f.click();
    }
    async function files(p) {
      var list = h("div", { class: "list" });
      async function find(q) { try { var r = await S.api("resource-packs/entries", { query: { id: p.id, q: q } }); S.clear(list); r.items.forEach(function (e) { list.append(row("list", e.name, mb(e.size) || e.size + " Byte", null, e.editable ? S.btn("Öffnen", { size: "sm", onClick: function () { return open(e.name); } }) : null)); }); if (!r.items.length) list.append(S.empty("search", "Nichts gefunden")); } catch (e) { fail(e); } }
      async function open(name) {
        var r = await S.api("resource-packs/entry", { query: { id: p.id, name: name } }), t = h("textarea", { class: "input", rows: 18, spellcheck: "false", readonly: !c.data.manage, style: { fontFamily: "monospace" } }), dlg; t.value = r.text;
        dlg = S.modal(name, t, c.data.manage ? [S.btn("Speichern und verteilen", { kind: "primary", onClick: async function () { try { var x = await S.api("resource-packs/entry", { body: { id: p.id, name: name, text: t.value, sha1: r.sha1 } }); S.toast(x.notice); dlg.close(); await c.load(true); } catch (e) { fail(e); } } })] : [], { wide: true });
      }
      S.modal("Dateien · " + p.name, h("div", { class: "stack" }, S.searchBox("Datei suchen", find), list), [], { wide: true, noFocus: true }); await find("");
    }
    function edit(p) {
      var dlg, java = p.type === "java", name = S.input({ value: p.name }), order = S.input({ type: "number", min: 0, max: 999, value: p.order }), de = S.input({ value: p.prompt }), en = S.input({ value: p.promptEN }), url = S.input({ value: p.manualUrl, placeholder: "https://…" }), required = p.required;
      dlg = S.modal(p.name, h("div", { class: "stack" }, S.field("Name", name), S.field("Reihenfolge", order, "Kleinere Zahlen werden zuerst geladen."), java ? toggle("Pflichtpaket", required, function (v) { required = v; }, "Wer ablehnt, wird vom Minecraft-Client getrennt.") : null, java ? S.field("Hinweis Deutsch", de) : null, java ? S.field("Hinweis Englisch", en) : null, java ? S.field("Eigene Download-Adresse", url, "Muss genau diese Datei ausliefern. Wird beim Speichern verglichen.") : null,
        S.kv([["Format", p.version], ["SHA-1", p.sha1], ["Geändert", when(p.updated)]])), [
        S.btn("Löschen", { kind: "danger", onClick: async function () { if (await S.confirm("Paket löschen?", p.name + " wird entfernt und nicht mehr verteilt.", "Löschen", true)) { dlg.close(); await c.post({ operation: "delete", id: p.id }); } } }), S.btn("Speichern", { kind: "primary", onClick: async function () { if (await c.post({ operation: "update", id: p.id, name: name.value, order: Number(order.value), required: required, prompt: de.value, promptEN: en.value, manualUrl: url.value })) dlg.close(); } })], { wide: true });
    }
    function settings() {
      var s = c.data.delivery, route = select([["auto", "Automatisch (empfohlen)"], ["website", "Website"], ["port", "Eigener Port"], ["external", "Externer Host"], ["manual", "Eigene Adresse"]], s.route), port = S.input({ type: "number", value: s.port }), host = S.input({ value: s.publicHost, placeholder: s.host || "play.example.de" }), ext = s.external, dlg;
      dlg = S.modal("Auslieferung", h("div", { class: "stack" }, S.field("Weg für Java-Spieler", route, "Automatisch nimmt den Weg, der bei Spielern funktioniert, und wechselt bei Fehlern."), S.field("Eigener Port (0 = aus)", port, "Beim Hoster als zusätzliche Allocation freigeben."), S.field("Öffentliche Domain oder IP", host), toggle("Externe Hosts erlauben", ext, function (v) { ext = v; }, "Lädt Pakete auf Knopfdruck öffentlich zu catbox.moe, ersatzweise 0x0.st.")),
        [S.btn("Speichern", { kind: "primary", onClick: async function () { if (await c.post({ operation: "settings", route: route.value, port: Number(port.value), publicHost: host.value, external: ext })) dlg.close(); } })]);
    }
    c.paint = function () {
      var d = c.data, s = d.delivery, m = d.manage;
      S.title("Ressourcenpakete", "", m ? h("div", { class: "row" }, S.btn("Hochladen", { kind: "primary", icon: "upload", onClick: function () { pick("", ""); } }), S.btn("", { icon: "settings", title: "Auslieferung", onClick: settings })) : null);
      function packs(type, title, sub) {
        var items = d.items.filter(function (p) { return p.type === type; });
        return S.card(title, { icon: "layers", cls: "pad-list", sub: sub }, h("div", { class: "list" }, items.length ? items.map(function (p) {
          return row("box", p.name, [p.description, mb(p.size)].filter(Boolean).join(" · "), [S.badge(p.enabled ? "Aktiv" : "Aus", p.enabled ? "ok" : ""), S.badge(ROUTE[p.route], p.route ? "info" : "warn"), p.loaded ? S.badge(p.loaded + " geladen", "ok") : null, p.failed ? S.badge(p.failed + " Fehler", "danger") : null, p.required ? S.badge("Pflicht", "warn") : null],
            [m ? S.btn(p.enabled ? "Ausschalten" : "Aktivieren", { size: "sm", kind: p.enabled ? "" : "primary", onClick: function () { return c.post({ operation: "update", id: p.id, enabled: !p.enabled }); } }) : null, S.btn("Dateien", { size: "sm", onClick: function () { return files(p); } }), m ? S.btn("Ersetzen", { size: "sm", onClick: function () { pick(p.id, p.name); } }) : null,
              m && type === "java" && s.external ? S.btn("Extern bereitstellen", { size: "sm", onClick: function () { return c.post({ operation: "external", id: p.id }, false); } }) : null, m ? S.btn("Bearbeiten", { size: "sm", onClick: function () { edit(p); } }) : null].filter(Boolean));
        }) : S.empty("layers", "Noch kein Paket", type === "java" ? "ZIP mit pack.mcmeta hochladen." : "MCPACK oder ZIP mit manifest.json hochladen.")));
      }
      S.mount(h("div", { class: "stack" }, packs("java", "Java", "Änderungen erscheinen sofort bei allen Spielern."), packs("bedrock", "Bedrock", !d.geyser ? "Geyser ist nicht installiert." : d.bridge.ready ? "Änderungen gelten beim nächsten Beitritt." : "Ohne Sentinel-Brücke 1.7 gelten Änderungen nach einem Neustart."),
        S.card("Auslieferung", { icon: "send", actions: m ? S.btn("Jetzt senden", { size: "sm", onClick: function () { return c.post({ operation: "push" }); } }) : null }, h("div", { class: "stack" }, S.kv([["Eigener Port", s.portStatus], ["Website", s.website ? "Bereit" : "Aus"], ["Öffentliche Adresse", s.host || "Nicht bekannt"], ["Externer Host", s.external ? s.externalStatus || "Erlaubt" : "Aus"], ["Sentinel-Brücke", d.bridge.ready ? "Bereit · " + d.bridge.packs + " Pakete · Geyser " + d.bridge.geyserVersion : "Nicht aktiv"], ["Server-Pack aus server.properties", d.serverPack]]), d.bridge.error ? S.notice(d.bridge.error, "warn") : null, d.geyserPacks.length ? S.notice("Weitere Pakete im Geyser-Ordner: " + d.geyserPacks.join(", "), "info") : null)),
        d.players.length ? S.card("Spieler", { icon: "users", cls: "pad-list" }, h("div", { class: "list" }, d.players.map(function (p) { var states = Object.values(p.packs); return row(S.avatar(p.name), p.name, p.bedrock ? "Bedrock" : "Java", p.bedrock ? null : states.length ? states.map(function (v) { var a = v.split("|"); return S.badge({ loaded: "Geladen", declined: "Abgelehnt", accepted: "Angenommen", downloaded: "Heruntergeladen", sent: "Gesendet", "download-failed": "Download fehlgeschlagen", "reload-failed": "Laden fehlgeschlagen", "no-route": "Kein Weg", failed: "Fehler", discarded: "Verworfen" }[a[0]] || a[0], a[0] === "loaded" ? "ok" : /fail|no-route/.test(a[0]) ? "danger" : ""); }) : [S.badge("Kein Paket", "")]); }))) : null));
    };
  });

  // ================================================================== Shop
  var iconCache = {};
  async function icons(names) {
    var need = names.filter(function (n, i) { return iconCache[n] === undefined && names.indexOf(n) === i; });
    for (var i = 0; i < need.length; i += 60) { var part = need.slice(i, i + 60); try { var r = await S.api("invsee/icons", { query: { items: part.join(",") }, quiet: true }); part.forEach(function (n) { iconCache[n] = r.icons[n] || ""; }); } catch (e) { part.forEach(function (n) { iconCache[n] = ""; }); } }
  }
  function itemIcon(item, big) { var src = item && iconCache[item.material], size = big ? 56 : 40; return h("div", { class: "ico-tile", style: { width: size + "px", height: size + "px", position: "relative", flex: "none" } }, src ? h("img", { src: "data:image/png;base64," + src, alt: "", style: { width: "80%", imageRendering: "pixelated" } }) : S.icon("box"), item && item.amount > 1 ? h("b", { class: "small", style: { position: "absolute", right: "3px", bottom: "0" }, text: String(item.amount) }) : null); }
  page("shop", "shop-admin-v2", "data.community-tools", "Shop", "Artikel, Preise und Käufe", function (c) {
    var category = "", text = "", grid = h("div", { class: "list" });
    function materialPicker(value, change) {
      var box = h("div", { class: "stack" }), list = h("div", { class: "row wrap" }), current = h("b", { text: value || "Kein Item gewählt" });
      async function find(q) { if (q.length < 2) { S.clear(list); return; } var r = await S.api("shop/materials", { query: { q: q } }), names = r.items.slice(0, 24); await icons(names.map(function (i) { return i.id; })); S.clear(list); names.forEach(function (i) { var b = h("button", { type: "button", class: "btn sm", title: i.id }, itemIcon({ material: i.id }), h("span", { text: i.id.replace(/_/g, " ") })); b.addEventListener("click", function () { current.textContent = i.id; S.clear(list); change(i.id); }); list.append(b); }); }
      box.append(current, S.searchBox("Item suchen, z. B. diamond", function (q) { find(q).catch(fail); }), list); return box;
    }
    async function edit(o) {
      var fresh = !o, item = o ? Object.assign({}, o.item) : { material: "", amount: 1, name: "", lore: [], enchantments: {}, unbreakable: false }, currency = o && o.currency ? Object.assign({}, o.currency) : null, payment = o ? o.payment : "points", enabled = o ? o.enabled : true, featured = o ? o.featured : false, unbreakable = item.unbreakable, dlg, touched = fresh;
      var de = S.input({ value: o ? o.de : "" }), en = S.input({ value: o ? o.en : "" }), dde = S.input({ value: o ? o.descriptionDE : "" }), den = S.input({ value: o ? o.descriptionEN : "" }), cat = S.input({ value: o ? o.category : "", placeholder: "z. B. Blöcke | Blocks", list: "shop-categories" }), price = S.input({ type: "number", min: 1, value: o ? o.price : 10 }), stock = S.input({ type: "number", min: -1, value: o ? o.stock : -1 }), limit = S.input({ type: "number", min: 0, value: o ? o.limit : 0 }), expires = S.input({ type: "datetime-local", value: o && o.expires ? new Date(o.expires - new Date(o.expires).getTimezoneOffset() * 60000).toISOString().slice(0, 16) : "" }), icon = S.input({ value: o ? o.icon : "", placeholder: "automatisch" });
      var amount = S.input({ type: "number", min: 1, value: item.amount }), iname = S.input({ value: item.name, placeholder: "&6Goldener Apfel" }), lore = h("textarea", { class: "input", rows: 3 }), ench = h("textarea", { class: "input", rows: 2, placeholder: "sharpness 5\nunbreaking 3" }), pay = h("div", { class: "stack" });
      lore.value = (item.lore || []).join("\n"); ench.value = Object.keys(item.enchantments || {}).map(function (k) { return k + " " + item.enchantments[k]; }).join("\n");
      [amount, iname, lore, ench].forEach(function (e) { e.addEventListener("input", function () { touched = true; }); });
      function paintPay() { S.clear(pay); if (payment === "items") pay.append(S.field("Zahlungsitem", materialPicker(currency && currency.material, function (v) { currency = { material: v, amount: 1 }; }))); } paintPay();
      var hands = select([["", "Item wie unten eingestellt"]].concat((c.data.hands || []).map(function (p) { return [p.id, "Aus der Haupthand von " + p.name + ": " + p.item.amount + " × " + p.item.material]; })), "");
      dlg = S.modal(fresh ? "Artikel anlegen" : o.de, h("div", { class: "stack" }, h("datalist", { id: "shop-categories" }, c.data.categories.map(function (k) { return h("option", { value: k }); })),
        h("div", { class: "grid two" }, S.field("Name Deutsch", de), S.field("Name Englisch", en), S.field("Beschreibung Deutsch", dde), S.field("Beschreibung Englisch", den), S.field("Kategorie", cat, "„Deutsch | Englisch“ zeigt jedem die passende Sprache."), S.field("Bestand", stock, "-1 = unbegrenzt"), S.field("Käufe je Spieler", limit, "0 = unbegrenzt"), S.field("Ende", expires)),
        toggle("Im Shop sichtbar", enabled, function (v) { enabled = v; }), toggle("Empfohlen", featured, function (v) { featured = v; }),
        S.card("Item", { icon: "box" }, h("div", { class: "stack" }, S.field("Quelle", hands), materialPicker(item.material, function (v) { item.material = v; touched = true; }), h("div", { class: "grid two" }, S.field("Menge", amount), S.field("Itemname", iname)), S.field("Beschreibungszeilen", lore), S.field("Verzauberungen", ench, "Je Zeile: Name und Stufe"), toggle("Unzerstörbar", unbreakable, function (v) { unbreakable = v; touched = true; }))),
        S.card("Preis", { icon: "star" }, h("div", { class: "stack" }, S.segmented([["points", "Simplex Points"], ["items", "Items"]], payment, function (v) { payment = v; paintPay(); }), S.field("Preis", price), pay)), S.field("Bedrock-Icon", icon)), [
        o ? S.btn("Löschen", { kind: "danger", onClick: async function () { if (await S.confirm("Artikel löschen?", "Artikel mit bisherigen Käufen bleiben ausgeschaltet erhalten.", "Löschen", true)) { dlg.close(); await c.post({ operation: "delete", id: o.id }); } } }) : null, o ? S.btn("Kopieren", { onClick: async function () { dlg.close(); await c.post({ operation: "duplicate", id: o.id }); } }) : null,
        S.btn("Speichern", { kind: "primary", onClick: async function () {
          var e = {}; ench.value.split("\n").forEach(function (l) { var a = l.trim().split(/[\s:]+/); if (a[0]) e[a[0]] = Number(a[1] || 1); });
          var b = { operation: "save", id: o ? o.id : "", revision: o ? o.revision : 0, de: de.value || item.material.replace(/_/g, " "), en: en.value || de.value || item.material.replace(/_/g, " "), descriptionDE: dde.value, descriptionEN: den.value, category: cat.value, price: Number(price.value), stock: Number(stock.value), limit: Number(limit.value), expires: expires.value ? new Date(expires.value).getTime() : 0, icon: icon.value, enabled: enabled, featured: featured, payment: payment };
          if (hands.value) b.fromHand = hands.value; else if (touched) b.item = { material: item.material, amount: Number(amount.value), name: iname.value, lore: lore.value ? lore.value.split("\n") : [], enchantments: e, unbreakable: unbreakable };
          if (payment === "items" && currency) b.currency = { material: currency.material, amount: 1 };
          if (await c.post(b)) dlg.close();
        } })].filter(Boolean), { wide: true });
    }
    async function move(o, delta) { var ids = c.data.items.map(function (i) { return i.id; }), at = ids.indexOf(o.id), to = at + delta; if (to < 0 || to >= ids.length) return; ids.splice(at, 1); ids.splice(to, 0, o.id); await c.post({ operation: "order", ids: ids }); }
    function paintGrid() {
      S.clear(grid); var items = c.data.items.filter(function (o) { return (!category || o.category === category) && (!text || (o.de + " " + o.en + " " + o.item.material).toLowerCase().indexOf(text.toLowerCase()) >= 0); });
      items.forEach(function (o) { grid.append(row(itemIcon(o.item, true), o.de, o.cost + " · " + (o.stock < 0 ? "unbegrenzt" : o.stock + " auf Lager") + " · " + o.sold + " verkauft", [o.enabled ? null : S.badge("Aus", ""), o.stock === 0 ? S.badge("Ausverkauft", "warn") : null, o.featured ? S.badge("Empfohlen", "accent", "star") : null, o.category ? S.badge(o.category, "info") : null, o.expires ? S.badge("bis " + when(o.expires), "") : null], c.data.manage ? [S.btn("", { size: "sm icon", icon: "chevUp", title: "Nach oben", onClick: function () { return move(o, -1); } }), S.btn("", { size: "sm icon", icon: "chevDown", title: "Nach unten", onClick: function () { return move(o, 1); } }), S.btn("Bearbeiten", { size: "sm", onClick: function () { return edit(o); } })] : null)); });
      if (!items.length) grid.append(S.empty("box", "Keine Artikel"));
    }
    c.paint = async function () {
      var d = c.data, m = d.manage; await icons(d.items.map(function (o) { return o.item.material; }).concat(d.recent.map(function (r) { return r.item.material; }))); if (!c.alive()) return; paintGrid();
      S.title("Shop", d.items.length + " Artikel", m ? S.btn("Artikel anlegen", { kind: "primary", icon: "plus", onClick: function () { return edit(null); } }) : null);
      function purchase(r, held) { return row(itemIcon(r.item), r.player, r.cost + " · " + when(r.created), [S.badge({ DELIVERED: "Zugestellt", PENDING: "Wartet auf Beitritt", DELIVERING: "Prüfen", REFUNDED: "Erstattet", REFUND_PENDING: "Erstattung offen", REFUNDING: "Erstattung prüfen" }[r.state] || r.state, r.state === "DELIVERED" ? "ok" : held ? "warn" : "")], held && m ? [["delivered", "Zugestellt"], ["refund", "Erstatten"]].filter(function (a) { return r.state !== "REFUNDING" || a[0] === "delivered"; }).map(function (a) { return S.btn(a[1], { size: "sm", onClick: async function () { if (await S.confirm("Kauf klären?", "Vorher prüfen, ob der Spieler die Ware wirklich hat.", a[1])) await c.post({ operation: "settle", id: r.id, action: a[0] }); } }); }) : null); }
      S.mount(h("div", { class: "stack" }, m ? S.card(null, {}, toggle("Shop für Spieler geöffnet", d.enabled, function (v) { c.post({ operation: "shop", enabled: v }); })) : null, d.held.length ? S.card("Käufe klären", { icon: "alert", cls: "pad-list", sub: "Hier war der Server während der Übergabe nicht erreichbar." }, h("div", { class: "list" }, d.held.map(function (r) { return purchase(r, true); }))) : null,
        S.card("Artikel", { icon: "box", cls: "pad-list" }, h("div", { class: "row wrap" }, S.searchBox("Artikel suchen", function (v) { text = v; paintGrid(); }), d.categories.length ? select([["", "Alle Kategorien"]].concat(d.categories.map(function (k) { return [k, k]; })), category, function (v) { category = v; paintGrid(); }) : null), grid),
        d.recent.length ? S.card("Letzte Käufe", { icon: "clock", cls: "pad-list" }, h("div", { class: "list" }, d.recent.slice(0, 15).map(function (r) { return purchase(r, false); }))) : null));
    };
  });

  // ================================================================== Discord-Bot
  page("discord-bot", "discord-bot-admin-v1", "data.discord-channels", "Discord-Bot", "Verbindung, Kanäle und Meldungen", function (c) {
    var changes = {}, saveBar = h("div");
    function change(key, value) { changes[key] = value; S.clear(saveBar); saveBar.append(h("div", { class: "card row wrap" }, h("b", { class: "grow", text: Object.keys(changes).length + " Änderungen" }), S.btn("Verwerfen", { onClick: function () { changes = {}; c.paint(); } }), S.btn("Speichern", { kind: "primary", onClick: async function () { if (await c.post({ operation: "save", values: changes }, false)) { changes = {}; await c.load(true); } } }))); }
    function multi(f, options) { var chosen = (f.value || []).slice(), box = h("div", { class: "row wrap" }); options.forEach(function (o) { var on = chosen.indexOf(o.id) >= 0, b = h("button", { type: "button", class: "btn sm" + (on ? " primary" : ""), text: o.name, "aria-pressed": String(on) }); b.addEventListener("click", function () { var i = chosen.indexOf(o.id); if (i >= 0) chosen.splice(i, 1); else chosen.push(o.id); b.classList.toggle("primary", i < 0); b.setAttribute("aria-pressed", String(i < 0)); change(f.key, chosen.slice()); }); box.append(b); }); return box; }
    function control(f) {
      if (f.kind === "bool") return toggle(f.title, f.value, function (v) { change(f.key, v); }, f.help);
      var channels = (c.data.channels || []).map(function (x) { return { id: x.id, name: "#" + x.name }; });
      if (f.kind === "channel") return S.field(f.title, select([["", "Aus"]].concat(channels.map(function (x) { return [x.id, x.name]; })), f.value, function (v) { change(f.key, v); }), f.help);
      if (f.kind === "roles" || f.kind === "channels") return h("div", { class: "field" }, h("span", { text: f.title }), multi(f, f.kind === "roles" ? c.data.roles || [] : channels), f.help ? h("small", { text: f.help }) : null);
      var i = S.input({ type: f.kind === "number" ? "number" : "text", value: f.value, min: f.kind === "number" ? f.min : null, max: f.kind === "number" ? f.max : null }); i.addEventListener("change", function () { change(f.key, f.kind === "number" ? Number(i.value) : i.value); }); return S.field(f.title, i, f.help);
    }
    function connection() { var token = S.input({ type: "password", placeholder: "Unverändert lassen: leer", autocomplete: "new-password" }), guild = S.input({ value: c.data.guildId, inputmode: "numeric" }), dlg = S.modal("Verbindung", h("div", { class: "stack" }, S.notice("Der Token wird nur gespeichert und nie wieder angezeigt.", "info"), S.field("Bot-Token", token), S.field("Discord-Server-ID", guild)), [S.btn("Speichern", { kind: "primary", onClick: async function () { if (await c.post({ operation: "connection", token: token.value, guild: guild.value })) dlg.close(); } })]); }
    c.paint = function () {
      var d = c.data, m = d.manage, groups = []; S.clear(saveBar); changes = {};
      d.fields.forEach(function (f) { if (groups.indexOf(f.group) < 0) groups.push(f.group); });
      S.title("Discord-Bot", d.name || "", m ? h("div", { class: "row" }, S.btn("Neu verbinden", { icon: "refresh", onClick: function () { return c.post({ operation: "reconnect" }); } })) : null);
      S.mount(h("div", { class: "stack" }, saveBar, S.card(d.name || "Bot", { icon: "send", actions: S.badge(d.connected ? "Verbunden" : d.enabled ? "Nicht verbunden" : "Aus", d.connected ? "ok" : d.enabled ? "danger" : "") }, h("div", { class: "stack" }, d.error || d.discordError ? S.notice(d.error || d.discordError, "warn") : null, S.kv([["Token", d.token], ["Server-ID", d.guildId], ["Befehle synchronisiert", when(d.lastCommandSync)], ["Befehle seit Start", d.interactions + (d.interactionFailures ? " · " + d.interactionFailures + " fehlgeschlagen" : "")], ["Nicht zugestellte Protokolle", d.droppedLogs || ""]]),
        m ? h("div", { class: "row wrap" }, S.btn(d.enabled ? "Ausschalten" : "Einschalten", { onClick: function () { return c.post({ operation: "enable", enabled: !d.enabled }); } }), S.btn("Befehle synchronisieren", { onClick: function () { return c.post({ operation: "commands" }); } }), S.btn("Statusnachricht neu", { onClick: function () { return c.post({ operation: "status-message" }); } }), S.btn("Kanal testen", { onClick: function () { var s = select((d.channels || []).map(function (x) { return [x.id, "#" + x.name]; }), ""), dlg = S.modal("Kanal testen", s, [S.btn("Testnachricht senden", { kind: "primary", onClick: async function () { if (await c.post({ operation: "test", channel: s.value }, false)) dlg.close(); } })]); } }), d.owner ? S.btn("Verbindung", { icon: "key", onClick: connection }) : null) : null)),
        m ? groups.map(function (g) { return S.card(g, {}, h("div", { class: "stack" }, d.fields.filter(function (f) { return f.group === g; }).map(control))); }) : S.notice("Einstellungen ändern braucht Vollzugriff.", "info")));
    };
  });
})(window.Simplex);
