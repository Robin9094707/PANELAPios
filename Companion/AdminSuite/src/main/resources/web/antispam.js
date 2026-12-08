/* Simplex Panel Web 10.30.0 – Anti-Spam & Link-Filter: Einstellungen, Chat-Bereinigung, erlaubte Links, eigene Regex-Muster, Testfeld und Protokoll. */
(function (S) {
  "use strict";
  var h = S.h, P = S.pages = S.pages || {};
  function fail(e) { S.toast(e && e.message ? e.message : String(e), "err"); }
  function when(ms) { return ms ? new Date(ms).toLocaleString("de-DE", { dateStyle: "short", timeStyle: "short" }) : "–"; }
  function lines(text) { return String(text || "").split(/[\n,]+/).map(function (v) { return v.trim(); }).filter(Boolean); }

  P["anti-spam"] = async function (param, query, alive) {
    if (!S.has("anti-spam-v2") || !S.can("data.anti-spam")) { S.mount(S.lockedPage("Anti-Spam gesperrt", "data.anti-spam", "Benötigt Admin Suite 10.30.0.")); return; }
    var data, box = h("div", { class: "stack" }), testBox = h("div", { class: "stack" }), lastTest = "";
    async function load() { data = await S.api("anti-spam", { quiet: true, query: { log: 200 } }); if (alive()) paint(); }
    async function post(body, done) {
      try { var res = await S.api("anti-spam", { body: body }); data = Object.assign(data, res); S.toast(done || "Gespeichert.", "ok"); paint(); if (lastTest) runTest(lastTest); return true; }
      catch (e) { fail(e); return false; }
    }
    function toggle(label, key, hint) {
      var st = data.settings || {};
      return h("div", { class: "row wrap" }, h("div", { class: "grow" }, h("b", { text: label }), hint ? h("div", { class: "small muted", text: hint }) : null),
        S.sw(!!st[key], function (v) { var b = { operation: "settings" }; b[key] = v; post(b); }, !data.manage));
    }
    function number(label, key, min, max, step) {
      var st = data.settings || {};
      var i = S.input({ type: "number", min: String(min), max: String(max), step: String(step || 1), value: String(st[key]), style: { maxWidth: "120px" }, disabled: !data.manage });
      i.addEventListener("change", function () { var v = Math.max(min, Math.min(max, parseInt(i.value, 10) || min)); i.value = String(v); var b = { operation: "settings" }; b[key] = v; post(b); });
      return S.field(label, i);
    }
    async function runTest(text) {
      lastTest = text; S.clear(testBox);
      if (!text.trim()) return;
      try {
        var r = await S.api("anti-spam/test", { body: { message: text } });
        S.clear(testBox);
        testBox.append(r.blocked ? S.notice("Würde blockiert: " + ((r.findings || []).filter(function (f) { return !f.allowed; })[0] || {}).reason, "danger")
          : S.notice(r.linkFilterOn ? "Würde durchgelassen." : "Link-Filter ist aus – nichts würde blockiert.", "ok"));
        testBox.append(S.kv([["Nach Bereinigung", h("span", { class: "mono", text: r.cleaned })], ["Bereinigt", (r.changes || []).join(", ") || "nichts"], ["Prüftext", h("span", { class: "mono small", text: r.skeleton })]]));
        if ((r.findings || []).length) testBox.append(h("div", { class: "list" }, r.findings.map(function (f) {
          return h("div", { class: "item" }, h("div", { class: "meta grow" }, h("b", { class: "mono", text: f.canonical }), h("small", { text: f.kindLabel + " · " + f.reason })), S.badge(f.allowed ? "Erlaubt" : "Blockiert", f.allowed ? "ok" : "warn"));
        })));
      } catch (e) { fail(e); }
    }
    function paint() {
      S.clear(box);
      var st = data.settings || {}, manage = !!data.manage;
      // Test
      var testInput = h("textarea", { class: "input", rows: 2, placeholder: "Nachricht testen, z. B. „endrasmp (dot) eu“ oder „gut. Online gehen wir“", style: { width: "100%" } });
      testInput.value = lastTest;
      var t; testInput.addEventListener("input", function () { clearTimeout(t); t = setTimeout(function () { runTest(testInput.value); }, 300); });
      box.append(S.card("Nachricht testen", { icon: "search", sub: "Zeigt, was die Bereinigung entfernt und warum der Link-Filter etwas erkennt. Nichts wird gespeichert." }, h("div", { class: "stack" }, testInput, testBox)));
      // Allgemein
      box.append(S.card("Anti-Spam", { icon: "shield" }, h("div", { class: "stack" },
        toggle("Anti-Spam aktiv", "enabled", "Greift vor nachgelagerten Chat-Plugins. Recht zum Umgehen: simplexadminsuite.antispam.bypass"),
        h("div", { class: "row wrap" }, number("Mindestabstand (ms)", "minIntervalMillis", 0, 10000, 100), number("Burst-Limit (Nachrichten)", "burstLimit", 2, 30), number("Burst-Fenster (ms)", "burstWindowMillis", 1000, 60000, 500)),
        toggle("Wiederholungen blockieren", "duplicates", "Gleiche Nachricht – auch mit versteckten Zeichen oder Lookalikes – innerhalb des Fensters."),
        number("Wiederholungs-Fenster (ms)", "duplicateWindowMillis", 1000, 600000, 1000))));
      // Link-Filter
      box.append(S.card("Link-Filter", { icon: "link", sub: "Erkennt Domains mit echter Endung, IP-Adressen und getarnte Schreibweisen – normale Sätze wie „gut. Online“ oder „z.B.“ bleiben erlaubt." }, h("div", { class: "stack" },
        toggle("Links blockieren", "links"),
        toggle("IP-Adressen erkennen", "detectIps", "IPv4 und IPv6, auch mit Port und Abständen („45 . 13 . 227 . 10“)."),
        toggle("Getarnte Links erkennen", "detectObfuscated", "„(dot)“, „[.]“, „punkt“, „。“, „e n d r a s m p . e u“, Punkt mit Abstand."),
        toggle("Servernamen ohne Punkt erkennen", "detectServerNames", "z. B. „endrasmp eu“ oder „bestcraft net“ (Name mit smp/craft/mc/pvp …)."),
        toggle("Auch /msg, /r, /me, /mail prüfen", "checkPrivateMessages"),
        toggle("Erlaubte Links nur exakt", "strictUrls", "An: nur genau diese Links. Aus: erlaubte Links erlauben die ganze Seite."))));
      // Erlaubt
      var domains = h("textarea", { class: "input", rows: 3, placeholder: "eine Domain pro Zeile, z. B. simplexsmp.eu", disabled: !manage });
      domains.value = (st.allowedDomains || []).join("\n");
      var urls = h("textarea", { class: "input", rows: 3, placeholder: "ein Link pro Zeile, z. B. https://discord.gg/…", disabled: !manage });
      urls.value = (st.allowedUrls || []).join("\n");
      box.append(S.card("Erlaubte Links", { icon: "check" }, h("div", { class: "stack" },
        S.field("Erlaubte Domains (inkl. Subdomains)", domains), S.field("Erlaubte Links", urls),
        manage ? S.btn("Speichern", { kind: "primary", icon: "check", onClick: function () { return post({ operation: "settings", allowedDomains: lines(domains.value), allowedUrls: lines(urls.value) }, "Erlaubte Links gespeichert."); } }) : null)));
      // Eigene Muster
      var rules = data.rules || [];
      var pattern = S.input({ placeholder: "Regex, z. B. \\bendra\\w*", disabled: !manage, style: { fontFamily: "var(--mono, monospace)" } });
      var label = S.input({ placeholder: "Bezeichnung (optional)", disabled: !manage });
      var mode = "block";
      var modeSel = S.segmented([["block", "Blockieren"], ["allow", "Erlauben"]], mode, function (v) { mode = v; });
      var list = rules.length ? h("div", { class: "list" }, rules.map(function (r) {
        return h("div", { class: "item" }, h("div", { class: "meta grow" }, h("b", { class: "mono", text: r.pattern }),
          h("small", { text: (r.label ? r.label + " · " : "") + (r.mode === "allow" ? "erlaubt Treffer" : "blockiert") + " · " + (r.hits || 0) + " Treffer · " + (r.createdBy || "?") + ", " + when(r.createdAt) })),
          r.valid ? null : S.badge("Ungültig", "warn"),
          S.sw(!!r.enabled, function (v) { post({ operation: "rule-update", id: r.id, enabled: v }); }, !manage),
          manage ? S.btn("", { size: "sm", icon: "trash", title: "Löschen", onClick: async function () { if (await S.confirm("Muster löschen?", r.pattern, "Löschen", true)) await post({ operation: "rule-delete", id: r.id }, "Muster gelöscht."); } }) : null);
      })) : S.empty("filter", "Keine eigenen Muster", "Eigene Muster ergänzen die eingebaute Erkennung – z. B. bestimmte Servernamen blockieren oder einen Link-Typ erlauben.");
      box.append(S.card("Eigene Muster (Regex)", { icon: "filter", sub: "Groß-/Kleinschreibung egal. „Blockieren“ prüft die bereinigte Nachricht, „Erlauben“ gibt einen gefundenen Link frei. Langsame Muster werden abgelehnt." }, h("div", { class: "stack" },
        manage ? h("div", { class: "stack" }, h("div", { class: "row wrap" }, h("div", { class: "grow" }, pattern), label), h("div", { class: "row wrap" }, modeSel, h("div", { class: "grow" }),
          S.btn("Muster hinzufügen", { kind: "primary", icon: "plus", onClick: async function () {
            if (await post({ operation: "rule-add", pattern: pattern.value, label: label.value, mode: mode }, "Muster gespeichert.")) { pattern.value = ""; label.value = ""; }
          } }))) : null, list)));
      // Bereinigung
      box.append(S.card("Chat-Bereinigung", { icon: "sparkles", sub: "Macht aus jeder Nachricht eine normale Chatnachricht, bevor Filter prüfen – so lassen sich Wort- und Linkfilter nicht mit Sonderzeichen umgehen." }, h("div", { class: "stack" },
        toggle("Bereinigung aktiv", "clean"),
        toggle("Zierschriften normalisieren", "clean_unicode-fonts", "𝐅𝐞𝐭𝐭, ｖｏｌｌｂｒｅｉｔ, ⓔⓘⓝⓖⓔⓚⓡⓔⓘⓢⓣ, ᴋᴀᴘɪᴛäʟᴄʜᴇɴ → normale Buchstaben"),
        toggle("Unsichtbare Zeichen entfernen", "clean_invisible", "Zero-Width, Bidi-Steuerzeichen, Hangul-/Braille-Füller"),
        toggle("Zalgo & Durchstreich-Akzente entfernen", "clean_zalgo"),
        toggle("Lookalike-Buchstaben angleichen", "clean_lookalikes", "Kyrillisches „е“ in lateinischen Wörtern → „e“. Echter russischer oder griechischer Text bleibt."),
        toggle("Ressourcenpaket-Glyphen entfernen", "clean_private-use"),
        toggle("Emojis erlauben", "clean_emoji"))));
      // Meldungen
      var msgs = st.messages || {}, msgInputs = {};
      var msgRows = [["link", "Link blockiert"], ["too-fast", "Zu schnell"], ["burst", "Zu viele Nachrichten"], ["duplicate", "Wiederholung"]].map(function (m) {
        msgInputs[m[0]] = S.input({ value: msgs[m[0]] || "", disabled: !manage }); return S.field(m[1], msgInputs[m[0]]);
      });
      box.append(S.card("Meldungen an Spieler", { icon: "chat", sub: "Englischer Text; deutsche Spieler erhalten automatisch die Übersetzung." }, h("div", { class: "stack" }, msgRows,
        manage ? S.btn("Meldungen speichern", { icon: "check", onClick: function () { var m = {}; Object.keys(msgInputs).forEach(function (k) { m[k] = msgInputs[k].value; }); return post({ operation: "settings", messages: m }, "Meldungen gespeichert."); } }) : null)));
      // Protokoll
      var log = data.log || [];
      box.append(S.card("Protokoll", { icon: "list", sub: data.logSize + " blockierte Nachrichten gespeichert", actions: manage && log.length ? S.btn("Löschen", { size: "sm", icon: "trash", onClick: async function () {
        if (await S.confirm("Protokoll löschen?", "Alle Anti-Spam-Einträge werden dauerhaft entfernt.", "Löschen", true)) await post({ operation: "clear-log" }, "Protokoll gelöscht.");
      } }) : null }, log.length ? h("div", { class: "list" }, log.map(function (e) {
        return h("div", { class: "item" }, h("div", { class: "meta grow" }, h("b", { text: e.player + " · " + e.reason }), h("small", { class: "mono", text: e.message }), h("small", { class: "muted", text: when(e.at) })));
      })) : S.empty("check", "Noch nichts blockiert", "Blockierte Nachrichten erscheinen hier.")));
      if (data.keywordFilters) box.append(h("p", { class: "small muted", text: data.keywordFilters + " Wort-/Regex-Filter mit Strafen (Keyword-Filter) laufen zusätzlich – im Spiel unter /sas chatfilter." }));
    }
    S.mount(S.h("h1", { text: "Anti-Spam & Link-Filter" }), box);
    try { await load(); } catch (e) { S.mount(S.errorView(e)); }
  };
})(window.Simplex);
