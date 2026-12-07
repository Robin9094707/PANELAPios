/* Simplex Panel Web 10.29.0 – Website-Studio: öffentliche Server-Website bearbeiten, mit Live-Vorschau veröffentlichen. */
(function (S) {
  "use strict";
  var h = S.h, P = S.pages = S.pages || {};
  var DEVICES = [["phone", "Handy", 390], ["tablet", "Tablet", 820], ["desktop", "Desktop", 1366]];
  function copyOf(v) { return JSON.parse(JSON.stringify(v)); }
  function uid() { return "b" + Math.random().toString(16).slice(2, 12); }
  function fail(e) { S.toast(e && e.message ? e.message : String(e), "err"); }
  function textarea(props) { return h("textarea", Object.assign({ class: "input", spellcheck: "true" }, props || {})); }
  function select(options, value, onChange) {
    var s = h("select", { class: "input" }, options.map(function (o) { return h("option", { value: o.value, selected: o.value === value, text: o.label }); }));
    s.addEventListener("change", function () { onChange(s.value); });
    return s;
  }
  function i18nTitle(v) { return v && typeof v === "object" ? (v.de || v.en || "") : String(v || ""); }

  P.website = async function (param, query, alive) {
    if (!S.has("website-v1") || !S.can("data.website")) { S.mount(S.lockedPage("Website gesperrt", "data.website")); return; }
    var data, draft, catalog, manage = false, dirty = false, pageIndex = 0, tab = "content", device = "desktop", lang = "de";
    var openBlocks = {}, thumbs = {}, previewTimer = null, previewSeq = 0;
    var box = h("div", { class: "ws-editor" }), frame = h("iframe", { class: "ws-frame", title: "Website-Vorschau", sandbox: "allow-scripts allow-popups allow-popups-to-escape-sandbox", referrerpolicy: "no-referrer" });
    var frameWrap = h("div", { class: "ws-frame-wrap" }, frame), previewNote = h("div", { class: "small muted ws-preview-note" });
    var statusLine = h("div", { class: "row wrap ws-status" });

    async function load() {
      data = await S.api("website", { quiet: true });
      catalog = data.catalog; manage = !!data.manage; draft = copyOf(data.draft); dirty = false;
      if (pageIndex >= draft.pages.length) pageIndex = 0;
    }
    function changed() { dirty = true; paintStatus(); schedulePreview(); }
    function schedulePreview() { clearTimeout(previewTimer); previewTimer = setTimeout(refreshPreview, 700); }
    async function refreshPreview() {
      var seq = ++previewSeq, page = draft.pages[pageIndex] ? draft.pages[pageIndex].slug : "";
      try {
        var r = await S.api("website/preview", { body: { site: draft, page: page, lang: lang } });
        if (seq !== previewSeq || !alive()) return;
        frame.src = r.url; previewNote.textContent = "Vorschau des Entwurfs · aktualisiert " + new Date().toLocaleTimeString("de-DE");
      } catch (e) { previewNote.textContent = "Vorschau fehlgeschlagen: " + e.message; }
    }
    async function save(publish) {
      try {
        data = Object.assign(data, await S.api("website", { body: { operation: publish ? "publish" : "save", site: draft, expected: data.revision } }));
        draft = copyOf(data.draft); dirty = false;
        S.toast(publish ? "Website veröffentlicht" : "Entwurf gespeichert", "ok", publish ? "Besucher sehen die neue Fassung beim nächsten Laden." : null);
        paint();
      } catch (e) { if (e.status === 409) { S.toast(e.message, "err"); } else fail(e); }
    }
    async function op(body, msg) {
      try { data = Object.assign(data, await S.api("website", { body: body })); draft = copyOf(data.draft); dirty = false; if (msg) S.toast(msg, "ok"); paint(); } catch (e) { fail(e); }
    }

    // -------------------------------------------------------------- status & toolbar
    function paintStatus() {
      S.clear(statusLine);
      var srv = data.server || {};
      statusLine.append(
        S.badge(srv.running ? "Online · Port " + srv.port : srv.enabled ? "Startet / Fehler" : "Server aus", srv.running ? "ok" : srv.enabled ? "warn" : "", "globe"),
        dirty ? S.badge("Ungespeicherte Änderungen", "warn", "edit") : data.dirty ? S.badge("Entwurf nicht veröffentlicht", "warn", "clock") : S.badge("Veröffentlicht", "ok", "check"),
        data.publishedAt ? h("span", { class: "small muted", text: "Zuletzt veröffentlicht " + S.ago(data.publishedAt) + (data.publishedBy ? " von " + data.publishedBy.replace(/^Simplex Panel\//, "") : "") }) : null,
        h("div", { class: "grow" }),
        (data.server && (data.server.urls || [])[0]) ? h("a", { class: "btn sm", href: data.server.urls[0], target: "_blank", rel: "noopener" }, S.icon("external"), h("span", { text: "Website öffnen" })) : null,
        manage ? S.btn("Speichern", { size: "sm", icon: "check", disabled: !dirty, onClick: function () { return save(false); } }) : null,
        manage ? S.btn("Veröffentlichen", { size: "sm", kind: "primary", icon: "send", onClick: async function () {
          if (!await S.confirm("Website veröffentlichen?", "Der aktuelle Entwurf wird sofort für alle Besucher sichtbar.", "Veröffentlichen")) return;
          return save(true);
        } }) : null
      );
    }

    // -------------------------------------------------------------- generic form renderer
    function form(fields, obj, onChange, ctx) {
      var wrap = h("div", { class: "ws-form" });
      fields.forEach(function (f) { var node = fieldNode(f, obj, onChange, ctx); if (node) wrap.appendChild(node); });
      return wrap;
    }
    function fieldNode(f, obj, onChange, ctx) {
      var v = obj[f.id], disabled = !manage, hint = f.hint || null;
      function set(value) { obj[f.id] = value; onChange(); }
      switch (f.kind) {
        case "text": case "url": {
          var i = S.input({ value: v || "", disabled: disabled, type: f.kind === "url" ? "url" : "text", maxlength: f.max || (f.kind === "url" ? 500 : 200), placeholder: f.kind === "url" ? "https://… oder /seite" : "" });
          i.addEventListener("input", function () { set(i.value); }); return S.field(f.label, i, hint);
        }
        case "number": {
          var n = S.input({ type: "number", value: v == null ? "" : String(v), min: f.min, max: f.max, disabled: disabled, style: { maxWidth: "160px" } });
          n.addEventListener("input", function () { set(n.value === "" ? null : Number(n.value)); }); return S.field(f.label, n, hint);
        }
        case "i18n": case "i18n-long": case "i18n-html": {
          var val = v && typeof v === "object" ? v : { de: v || "", en: "" }; obj[f.id] = val;
          var long = f.kind !== "i18n", html = f.kind === "i18n-html";
          function one(code, label) {
            var input = long ? textarea({ value: val[code] || "", disabled: disabled, rows: html ? 10 : 4, class: "input" + (html ? " mono" : ""), maxlength: f.max || (html ? 60000 : 8000), placeholder: label }) : S.input({ value: val[code] || "", disabled: disabled, maxlength: f.max || 200, placeholder: label });
            input.addEventListener("input", function () { val[code] = input.value; onChange(); });
            return h("div", { class: "ws-lang" }, h("span", { class: "ws-flag", text: code.toUpperCase() }), input);
          }
          var row = h("div", { class: "ws-i18n" + (long ? " long" : "") }, one("de", "Deutsch"), one("en", "English"));
          var actions = null;
          if (manage && data.ai && long && ctx && ctx.block) actions = S.btn("Mit KI schreiben", { size: "sm", kind: "ghost", icon: "sparkles", onClick: function () { return aiFill(ctx.block, html ? "html" : "text", f.id); } });
          return h("div", { class: "field" }, h("div", { class: "row" }, h("span", { class: "grow", text: f.label }), actions), row, hint ? h("small", { text: hint }) : null);
        }
        case "bool": {
          return h("div", { class: "row ws-bool" }, h("span", { class: "grow", text: f.label }), S.sw(!!v, function (on) { set(on); }, disabled));
        }
        case "choice": {
          var opts = f.options || [];
          return S.field(f.label, select(opts, v || (opts[0] && opts[0].value), function (x) { set(x); }));
        }
        case "color": {
          var c = h("input", { type: "color", class: "ws-color", value: /^#[0-9a-f]{6}$/i.test(v || "") ? v : "#5bd65b", disabled: disabled });
          var ct = S.input({ value: v || "", placeholder: "#5bd65b", maxlength: 7, disabled: disabled, style: { maxWidth: "120px" } });
          c.addEventListener("input", function () { ct.value = c.value; set(c.value); });
          ct.addEventListener("input", function () { if (/^#[0-9a-f]{6}$/i.test(ct.value)) { c.value = ct.value; set(ct.value.toLowerCase()); } else if (!ct.value) set(""); });
          return S.field(f.label, h("div", { class: "row" }, c, ct));
        }
        case "date": case "datetime": {
          var d = S.input({ type: f.kind === "date" ? "date" : "datetime-local", value: v || "", disabled: disabled, style: { maxWidth: "240px" } });
          d.addEventListener("change", function () { set(d.value); }); return S.field(f.label, d, hint);
        }
        case "media": return S.field(f.label, mediaField(v, function (name) { set(name); }), hint);
        case "group": {
          var g = v && typeof v === "object" ? v : {}; obj[f.id] = g;
          return h("fieldset", { class: "ws-group" }, h("legend", { text: f.label }), form(f.fields, g, onChange, ctx));
        }
        case "list": return listField(f, obj, onChange, ctx);
        default: return null;
      }
    }
    function listField(f, obj, onChange, ctx) {
      var items = Array.isArray(obj[f.id]) ? obj[f.id] : (obj[f.id] = []), wrap = h("div", { class: "ws-list" }), open = {};
      function paintList() {
        S.clear(wrap);
        wrap.appendChild(h("div", { class: "row" }, h("b", { class: "grow", text: f.label + " (" + items.length + ")" }),
          manage && items.length < (f.max || 50) ? S.btn("Hinzufügen", { size: "sm", icon: "plus", onClick: function () { var it = { id: uid() }; items.push(it); open[it.id] = true; onChange(); paintList(); } }) : null));
        items.forEach(function (it, idx) {
          var title = f.title ? (typeof it[f.title] === "object" ? i18nTitle(it[f.title]) : it[f.title]) : "";
          var head = h("div", { class: "ws-item-head" },
            h("button", { class: "linklike grow", type: "button", text: (idx + 1) + ". " + (title || "Eintrag"), onClick: function () { open[it.id] = !open[it.id]; paintList(); } }),
            manage ? h("div", { class: "row" },
              S.btn("", { size: "sm icon", kind: "ghost", icon: "chevUp", title: "Nach oben", disabled: idx === 0, onClick: function () { items.splice(idx - 1, 0, items.splice(idx, 1)[0]); onChange(); paintList(); } }),
              S.btn("", { size: "sm icon", kind: "ghost", icon: "chevDown", title: "Nach unten", disabled: idx === items.length - 1, onClick: function () { items.splice(idx + 1, 0, items.splice(idx, 1)[0]); onChange(); paintList(); } }),
              S.btn("", { size: "sm icon", kind: "ghost", icon: "trash", title: "Entfernen", onClick: function () { items.splice(idx, 1); onChange(); paintList(); } })) : null);
          var item = h("div", { class: "ws-item" }, head);
          if (open[it.id]) item.appendChild(form(f.fields, it, function () { onChange(); }, ctx));
          wrap.appendChild(item);
        });
      }
      paintList();
      return wrap;
    }

    // -------------------------------------------------------------- media
    async function thumb(name, imgEl) {
      if (!name) return;
      try { if (!thumbs[name]) thumbs[name] = await S.blobUrl("website/media", { name: name }); imgEl.src = thumbs[name]; } catch (e) { imgEl.alt = "fehlt"; }
    }
    function mediaField(value, onPick) {
      var wrap = h("div", { class: "row ws-media-field" }), im = h("img", { class: "ws-thumb", alt: "" });
      function paintM() {
        S.clear(wrap);
        if (value) { im.src = ""; thumb(value, im); wrap.appendChild(im); }
        else wrap.appendChild(h("div", { class: "ws-thumb empty" }, S.icon("image")));
        if (manage) {
          wrap.appendChild(S.btn(value ? "Ändern" : "Bild wählen", { size: "sm", icon: "image", onClick: function () { pickMedia(function (name) { value = name; onPick(name); paintM(); }); } }));
          if (value) wrap.appendChild(S.btn("", { size: "sm icon", kind: "ghost", icon: "x", title: "Entfernen", onClick: function () { value = ""; onPick(""); paintM(); } }));
        }
      }
      paintM();
      return wrap;
    }
    function uploader(after) {
      var file = h("input", { type: "file", accept: "image/png,image/jpeg,image/webp,image/gif", multiple: true, class: "hidden" });
      file.addEventListener("change", async function () {
        var files = Array.prototype.slice.call(file.files || []), last = null;
        for (var i = 0; i < files.length; i++) {
          var f = files[i];
          if (f.size > (catalog.limits.mediaBytes || 8388608)) { S.toast(f.name + " ist größer als 8 MB", "err"); continue; }
          try { last = await S.api("website/media", { body: f, type: f.type || "application/octet-stream", query: { label: f.name.replace(/\.[^.]+$/, "") } }); data.media = [last].concat((data.media || []).filter(function (m) { return m.name !== last.name; })); }
          catch (e) { fail(e); }
        }
        file.value = "";
        if (last) { S.toast(files.length > 1 ? files.length + " Bilder hochgeladen" : "Bild hochgeladen", "ok"); after(last); }
      });
      return { input: file, button: S.btn("Hochladen", { icon: "download", kind: "primary", size: "sm", onClick: function () { file.click(); } }) };
    }
    function mediaGrid(onPick) {
      var grid = h("div", { class: "ws-media-grid" });
      (data.media || []).forEach(function (m) {
        var im = h("img", { alt: m.label || m.name, loading: "lazy" }); thumb(m.name, im);
        var tile = h("div", { class: "ws-media-tile" + (onPick ? " pick" : "") }, im,
          h("div", { class: "meta" }, h("b", { class: "ellipsis", text: m.label || m.name }), h("small", { class: "muted", text: (m.width ? m.width + "×" + m.height + " · " : "") + S.bytes(m.size) })));
        if (onPick) tile.addEventListener("click", function () { onPick(m.name); });
        else if (manage) tile.appendChild(h("div", { class: "row" },
          S.btn("", { size: "sm icon", kind: "ghost", icon: "edit", title: "Umbenennen", onClick: async function () { var l = await S.prompt("Bildname", "Name", m.label || ""); if (l == null) return; await op({ operation: "media-label", name: m.name, label: l }); } }),
          S.btn("", { size: "sm icon", kind: "ghost", icon: "trash", title: "Löschen", onClick: async function () { if (!await S.confirm("Bild löschen?", "Das Bild wird endgültig gelöscht.", "Löschen", true)) return; await op({ operation: "media-delete", name: m.name }, "Bild gelöscht"); } })));
        grid.appendChild(tile);
      });
      if (!(data.media || []).length) grid.appendChild(S.empty("image", "Noch keine Bilder", "PNG, JPG, WebP oder GIF bis 8 MB hochladen – Logo, Banner, Screenshots."));
      return grid;
    }
    function pickMedia(onPick) {
      var body = h("div", { class: "stack" }), dlg;
      function paintPick() {
        S.clear(body);
        var up = uploader(function (m) { dlg.close(); onPick(m.name); });
        body.append(h("div", { class: "row" }, h("span", { class: "grow muted small", text: "Bild antippen, um es zu verwenden." }), up.button, up.input), mediaGrid(function (name) { dlg.close(); onPick(name); }));
      }
      paintPick();
      dlg = S.modal("Bild wählen", body, [], { wide: true, icon: "image" });
    }

    // -------------------------------------------------------------- AI
    async function aiFill(block, kind, fieldId) {
      var input = textarea({ rows: 5, placeholder: kind === "html" ? "z. B. Eine Übersicht unserer drei Season-Welten als Karten mit Überschrift, kurzem Text und Plakette." : "z. B. Ankündigung: Am Samstag 20 Uhr startet das Halloween-Event mit Kürbisjagd und Preisen." });
      var result = await new Promise(function (resolve) {
        var dlg = S.modal(kind === "html" ? "HTML mit KI erzeugen" : "Text mit KI schreiben", h("div", { class: "stack" }, h("p", { class: "muted small", text: "Die KI liefert Deutsch und Englisch. Prüfe das Ergebnis vor dem Veröffentlichen – sie kennt nur Servername, Adresse und Slogan." }), S.field("Was soll entstehen?", input)),
          [S.btn("Abbrechen", { onClick: function () { dlg.close(); resolve(null); } }),
           S.btn("Erzeugen", { kind: "primary", icon: "sparkles", onClick: async function () {
             try { var r = await S.api("website/ai", { body: { kind: kind, prompt: input.value } }); dlg.close(); resolve(r); } catch (e) { fail(e); }
           } })], { wide: true, icon: "sparkles", onClose: function () { resolve(null); } });
      });
      if (!result) return;
      if (result.title && (result.title.de || result.title.en) && "title" in block) block.title = result.title;
      if (kind === "html") block[fieldId] = result.html; else block[fieldId] = result.text;
      S.toast("KI-Entwurf eingefügt", "ok"); changed(); paint();
    }

    // -------------------------------------------------------------- tabs
    function contentTab() {
      var pages = draft.pages, pageObj = pages[pageIndex], wrap = h("div", { class: "stack" });
      var pageBar = h("div", { class: "ws-pages" });
      pages.forEach(function (p, i) {
        pageBar.appendChild(h("button", { class: "ws-page" + (i === pageIndex ? " on" : "") + (p.hidden ? " hidden-page" : ""), type: "button", onClick: function () { pageIndex = i; paint(); schedulePreview(); } },
          h("span", { text: i18nTitle(p.title) || "Seite" }), h("small", { text: "/" + (p.slug || "") })));
      });
      if (manage && pages.length < (catalog.limits.pages || 16)) pageBar.appendChild(S.btn("Reiter", { size: "sm", icon: "plus", onClick: function () {
        pages.push({ id: uid(), slug: "seite-" + (pages.length + 1), title: { de: "Neue Seite", en: "New page" }, icon: "star", hidden: false, blocks: [] });
        pageIndex = pages.length - 1; changed(); paint();
      } }));
      wrap.appendChild(pageBar);
      if (!pageObj) return wrap;
      var pageForm = form(catalog.page, pageObj, changed, {});
      var pageActions = manage ? h("div", { class: "row wrap" },
        S.btn("Nach links", { size: "sm", icon: "chevLeft", disabled: pageIndex <= 1, onClick: function () { pages.splice(pageIndex - 1, 0, pages.splice(pageIndex, 1)[0]); pageIndex--; changed(); paint(); } }),
        S.btn("Nach rechts", { size: "sm", icon: "chevRight", disabled: pageIndex === 0 || pageIndex >= pages.length - 1, onClick: function () { pages.splice(pageIndex + 1, 0, pages.splice(pageIndex, 1)[0]); pageIndex++; changed(); paint(); } }),
        h("div", { class: "grow" }),
        pageIndex > 0 ? S.btn("Reiter löschen", { size: "sm", kind: "danger", icon: "trash", onClick: async function () { if (!await S.confirm("Reiter löschen?", "„" + i18nTitle(pageObj.title) + "“ mit allen Bausteinen entfernen? Erst beim Speichern endgültig.", "Löschen", true)) return; pages.splice(pageIndex, 1); pageIndex = 0; changed(); paint(); } }) : null) : null;
      wrap.appendChild(S.card("Reiter: " + (i18nTitle(pageObj.title) || "Seite"), { icon: "layers", sub: pageIndex === 0 ? "Startseite (Adresse /)" : "Ausgeblendete Reiter erscheinen in der Fußzeile – ideal für Impressum und Datenschutz." }, pageForm, pageActions));
      // blocks
      var blocks = pageObj.blocks = pageObj.blocks || [], types = {};
      catalog.blocks.forEach(function (b) { types[b.type] = b; });
      var list = h("div", { class: "stack ws-blocks" });
      blocks.forEach(function (b, idx) {
        var type = types[b.type]; if (!type) return;
        var isOpen = !!openBlocks[b.id];
        var summary = i18nTitle(b.title) || type.description;
        var head = h("div", { class: "ws-block-head" },
          h("button", { class: "ws-block-title", type: "button", onClick: function () { openBlocks[b.id] = !isOpen; paint(); } },
            h("span", { class: "ws-block-icon" }, S.icon(isOpen ? "chevDown" : "chevRight")),
            h("span", { class: "grow" }, h("b", { text: type.label }), h("small", { class: "muted ellipsis", text: summary })),
            b.hidden ? S.badge("Versteckt", "") : null),
          manage ? h("div", { class: "row ws-block-tools" },
            S.btn("", { size: "sm icon", kind: "ghost", icon: "chevUp", title: "Nach oben", disabled: idx === 0, onClick: function () { blocks.splice(idx - 1, 0, blocks.splice(idx, 1)[0]); changed(); paint(); } }),
            S.btn("", { size: "sm icon", kind: "ghost", icon: "chevDown", title: "Nach unten", disabled: idx === blocks.length - 1, onClick: function () { blocks.splice(idx + 1, 0, blocks.splice(idx, 1)[0]); changed(); paint(); } }),
            S.btn("", { size: "sm icon", kind: "ghost", icon: b.hidden ? "eye" : "bellOff", title: b.hidden ? "Einblenden" : "Ausblenden", onClick: function () { b.hidden = !b.hidden; changed(); paint(); } }),
            S.btn("", { size: "sm icon", kind: "ghost", icon: "copy", title: "Duplizieren", onClick: function () { var c = copyOf(b); c.id = uid(); (c.items || []).forEach(function (it) { it.id = uid(); }); blocks.splice(idx + 1, 0, c); changed(); paint(); } }),
            S.btn("", { size: "sm icon", kind: "ghost", icon: "trash", title: "Entfernen", onClick: async function () { if (!await S.confirm("Baustein entfernen?", type.label + " von dieser Seite entfernen?", "Entfernen", true)) return; blocks.splice(idx, 1); changed(); paint(); } })) : null);
        var card = h("section", { class: "card ws-block" + (isOpen ? " open" : "") }, head);
        if (isOpen) card.appendChild(form(type.fields, b, changed, { block: b }));
        list.appendChild(card);
      });
      if (!blocks.length) list.appendChild(S.empty("layers", "Leere Seite", "Füge den ersten Baustein hinzu."));
      wrap.appendChild(list);
      if (manage && blocks.length < (catalog.limits.blocks || 40)) wrap.appendChild(S.btn("Baustein hinzufügen", { icon: "plus", kind: "primary", block: true, onClick: function () { addBlock(blocks); } }));
      return wrap;
    }
    function addBlock(blocks) {
      var grid = h("div", { class: "ws-block-grid" }), dlg;
      catalog.blocks.forEach(function (t) {
        grid.appendChild(h("button", { class: "ws-block-choice", type: "button", onClick: function () {
          var b = Object.assign({ id: uid(), type: t.type }, copyOf(t.defaults || {}));
          blocks.push(b); openBlocks[b.id] = true; dlg.close(); changed(); paint();
        } }, h("b", { text: t.label }), h("small", { class: "muted", text: t.description })));
      });
      dlg = S.modal("Baustein hinzufügen", grid, [], { wide: true, icon: "plus" });
    }
    function designTab() {
      var fields = catalog.site;
      var general = fields.filter(function (f) { return ["name", "tagline", "description", "logo", "address", "bedrockAddress", "bedrockPort", "discord"].indexOf(f.id) >= 0; });
      var look = fields.filter(function (f) { return ["accent", "mood", "background"].indexOf(f.id) >= 0; });
      var rest = fields.filter(function (f) { return general.indexOf(f) < 0 && look.indexOf(f) < 0; });
      return h("div", { class: "stack" },
        S.card("Allgemein", { icon: "info", sub: "Name, Adressen und Links erscheinen überall auf der Website." }, form(general, draft, changed, {})),
        S.card("Aussehen", { icon: "palette", sub: "Der Himmel im Titelbereich kann der Tageszeit des Besuchers oder live der Ingame-Zeit folgen." }, form(look, draft, changed, {})),
        S.card("Ankündigung, Social Media, Datenschutz & Fußzeile", { icon: "bell" }, form(rest, draft, changed, {})),
        S.card("Für Fortgeschrittene", { icon: "terminal", sub: "Die ganze Website als JSON sichern oder einfügen (z. B. von einer KI überarbeiten lassen)." }, h("div", { class: "row wrap" },
          S.btn("Als JSON kopieren", { icon: "copy", onClick: function () { return S.copy(JSON.stringify(draft, null, 2), "Website-JSON"); } }),
          S.btn("JSON herunterladen", { icon: "download", onClick: function () { var a = h("a", { href: URL.createObjectURL(new Blob([JSON.stringify(draft, null, 2)], { type: "application/json" })), download: "website.json" }); document.body.appendChild(a); a.click(); a.remove(); } }),
          manage ? S.btn("JSON einfügen", { icon: "edit", onClick: importJson }) : null,
          manage ? S.btn("Vorlage laden", { icon: "refresh", kind: "danger", onClick: async function () { if (!await S.confirm("Vorlage laden?", "Der Entwurf wird durch die Simplex-Vorlage ersetzt. Die veröffentlichte Website bleibt, bis du veröffentlichst.", "Vorlage laden", true)) return; await op({ operation: "template" }, "Vorlage geladen"); } }) : null,
          manage && data.dirty ? S.btn("Entwurf verwerfen", { icon: "x", kind: "danger", onClick: async function () { if (!await S.confirm("Entwurf verwerfen?", "Alle nicht veröffentlichten Änderungen gehen verloren.", "Verwerfen", true)) return; await op({ operation: "discard" }, "Entwurf verworfen"); } }) : null)));
    }
    async function importJson() {
      var input = textarea({ rows: 14, class: "input mono", placeholder: "{ \"name\": … }" });
      var dlg = S.modal("Website-JSON einfügen", h("div", { class: "stack" }, h("p", { class: "muted small", text: "Unbekannte Felder und Bausteine werden beim Speichern entfernt, Texte gekürzt und Links geprüft." }), input),
        [S.btn("Abbrechen", { onClick: function () { dlg.close(); } }), S.btn("Übernehmen", { kind: "primary", onClick: function () {
          try { var v = JSON.parse(input.value); if (!v || !Array.isArray(v.pages)) throw new Error("„pages“ fehlt"); draft = v; pageIndex = 0; dlg.close(); changed(); paint(); }
          catch (e) { S.toast("Ungültiges JSON: " + e.message, "err"); }
        } })], { wide: true, icon: "edit" });
    }
    function mediaTab() {
      var up = uploader(function () { paint(); });
      return S.card("Mediathek", { icon: "image", sub: (data.media || []).length + " Bilder · höchstens 8 MB je Bild · eigene Logos, Banner und Screenshots", actions: manage ? [up.button, up.input] : null }, mediaGrid(null));
    }
    function serverTab() {
      var srv = data.server || {}, cfg = { enabled: !!srv.enabled, port: srv.port || 8080, bind: srv.bind || "0.0.0.0", publicUrl: srv.publicUrl || "", trustProxy: !!srv.trustProxy };
      var port = S.input({ type: "number", min: "1", max: "65535", value: String(cfg.port), disabled: !manage, style: { maxWidth: "140px" } });
      var bind = S.input({ value: cfg.bind, disabled: !manage, style: { maxWidth: "200px" } });
      var url = S.input({ value: cfg.publicUrl, placeholder: "https://simplexsmp.eu", disabled: !manage });
      var en = S.sw(cfg.enabled, function (v) { cfg.enabled = v; }, !manage), proxy = S.sw(cfg.trustProxy, function (v) { cfg.trustProxy = v; }, !manage);
      var cf = (srv.cloudflarePorts || []).join(", ");
      return h("div", { class: "stack" },
        S.card("Website-Server", { icon: "server", sub: srv.status || "" },
          h("div", { class: "row ws-bool" }, h("b", { class: "grow", text: "Website einschalten" }), en),
          S.field("Port", port, "Diesen Port beim Hoster öffnen. Minecraft-Port " + (srv.minecraftPort || "") + " und der App-API-Port sind nicht möglich."),
          S.field("Bind-Adresse", bind, "0.0.0.0 = alle Netzwerkkarten (Standard)."),
          S.field("Öffentliche Adresse", url, "Wenn deine Domain eingerichtet ist, z. B. https://simplexsmp.eu – für Vorschaubilder, Sitemap und den „Website öffnen“-Knopf."),
          h("div", { class: "row ws-bool" }, h("span", { class: "grow", text: "Hinter Cloudflare / Proxy (echte Besucher-IP)" }), proxy),
          manage ? h("div", { class: "row" }, h("div", { class: "grow" }), S.btn("Übernehmen", { kind: "primary", icon: "check", onClick: async function () {
            try { data.server = await S.api("website", { body: { operation: "server", enabled: cfg.enabled, port: Number(port.value), bind: bind.value, publicUrl: url.value, trustProxy: cfg.trustProxy } }); S.toast("Server-Einstellungen gespeichert", "ok", data.server.status); setTimeout(function () { load().then(paint).catch(function () { }); }, 1500); paint(); }
            catch (e) { fail(e); }
          } })) : null,
          (srv.urls || []).length ? S.kv((srv.urls || []).map(function (u) { return ["Erreichbar unter", h("a", { href: u, target: "_blank", rel: "noopener", text: u })]; })) : null),
        S.card("So kommt die Website unter deine Domain", { icon: "globe" }, h("ol", { class: "ws-steps" },
          h("li", { text: "Beim Hoster einen zusätzlichen Port freigeben. Bei UltraServers: Netzwerk → Allocation hinzufügen und den HTTP-Haken setzen, sonst filtert der DDoS-Schutz." }),
          h("li", { text: "Diesen Port oben eintragen, „Website einschalten“ aktivieren, Übernehmen." }),
          h("li", { text: "Test: http://<Server-IP>:<Port> im Browser öffnen." }),
          h("li", { text: "Ohne Port in der Adresse (empfohlen): Domain über Cloudflare mit orangener Wolke auf die Server-IP zeigen lassen und einen dieser Ports verwenden: " + cf + ". Mit Port 80 geht es auch ohne Cloudflare. Dann „Hinter Cloudflare“ einschalten und die öffentliche Adresse eintragen." }),
          h("li", { text: "Alternative: Cloudflare-Regel „Origin Rules → Ziel-Port ändern“ – dann ist jeder Port möglich." }))));
    }

    function paint() {
      if (!alive()) return;
      paintStatus();
      S.clear(box);
      var tabs = S.segmented([["content", "Inhalte"], ["design", "Allgemein & Design"], ["media", "Bilder"], ["server", "Server & Domain"]], tab, function (v) { tab = v; paint(); });
      box.append(tabs);
      if (!manage) box.append(S.notice("Nur Ansicht – Bearbeiten benötigt website.manage und Verwaltungszugriff.", "info"));
      box.append(tab === "content" ? contentTab() : tab === "design" ? designTab() : tab === "media" ? mediaTab() : serverTab());
    }

    var deviceBar = S.segmented(DEVICES.map(function (d) { return [d[0], d[1]]; }), device, function (v) { device = v; sizeFrame(); });
    var langBar = S.segmented([["de", "DE"], ["en", "EN"]], lang, function (v) { lang = v; refreshPreview(); });
    function sizeFrame() {
      var width = DEVICES.filter(function (d) { return d[0] === device; })[0][2], avail = frameWrap.clientWidth || 600;
      var scale = Math.min(1, avail / width), height = device === "phone" ? 780 : device === "tablet" ? 1000 : 860;
      frame.style.width = width + "px"; frame.style.height = height + "px"; frame.style.transform = "scale(" + scale + ")";
      frameWrap.style.height = Math.round(height * scale) + "px";
      frameWrap.classList.toggle("phone", device === "phone");
    }
    var preview = h("aside", { class: "ws-preview card" },
      h("div", { class: "row wrap" }, h("b", { class: "grow", text: "Live-Vorschau" }), deviceBar, langBar, S.btn("", { size: "sm icon", kind: "ghost", icon: "refresh", title: "Neu laden", onClick: refreshPreview })),
      frameWrap, previewNote);
    S.mount(h("div", { class: "row wrap" }, h("h1", { class: "grow", text: "Website" })), statusLine, h("div", { class: "ws-layout" }, box, preview));
    window.addEventListener("resize", sizeFrame);
    var leave = function (e) { if (dirty) { e.preventDefault(); e.returnValue = ""; } };
    window.addEventListener("beforeunload", leave);
    try { await load(); } catch (e) { S.mount(S.errorView(e)); return; }
    paint(); sizeFrame(); refreshPreview();
    var timer = setInterval(function () {
      if (!alive()) { clearInterval(timer); window.removeEventListener("resize", sizeFrame); window.removeEventListener("beforeunload", leave); return; }
    }, 2000);
  };
})(window.Simplex);
