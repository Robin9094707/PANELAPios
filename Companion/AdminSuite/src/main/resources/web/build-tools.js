(function () {
  "use strict";
  var S = window.Simplex, h = S.h, P = S.pages;

  function details(title, subtitle, body) {
    return h("details", { class: "dossier-sec" }, h("summary", {}, h("b", { text: title }), h("small", { class: "muted", text: " · " + subtitle })), body);
  }

  P.homes = async function (param, query, alive) {
    S.title("Spieler-Homes");
    var list = h("div", { class: "list" }), term = "", sort = "", request = 0;
    async function draw(offset) {
      var mark = ++request;
      var data = await S.api("homes", { query: { q: term, offset: offset, sort: sort } });
      if (!alive() || mark !== request) return;
      var old = list.querySelector(".homes-more");
      if (old) old.remove();
      if (!offset) S.clear(list);
      if (!data.available) { S.add(list, S.notice("SimplexHomes ist auf diesem Server nicht aktiv.")); return; }
      if (!data.items.length && !offset) S.add(list, S.empty("map", "Keine Spieler gefunden"));
      for (var row of data.items) S.add(list, h("a", { class: "item row wrap", href: "#/homes-player/" + encodeURIComponent(row.uuid) },
        h("b", { class: "grow", text: row.name }), S.badge(row.count + " Homes", row.online ? "ok" : "")));
      if (data.next >= 0) S.add(list, h("div", { class: "homes-more" }, S.btn("Weitere Spieler laden", { onClick: function () { return draw(data.next); } })));
    }
    var timer;
    S.mount(S.card("Spieler suchen", { icon: "map" }, h("div", { class: "stack" },
      S.searchBox("Minecraft-Name suchen", function (value) {
        term = value;
        clearTimeout(timer);
        timer = setTimeout(function () { if (alive()) draw(0).catch(function (e) { S.toast(e.message, "err"); }); }, 250);
      }), S.segmented([["", "Name"], ["count", "Meiste Homes"]], sort, function (value) { sort = value; draw(0).catch(function (e) { S.toast(e.message, "err"); }); }), list)));
    await draw(0);
  };

  P["homes-player"] = async function (player, query, alive) {
    var data = await S.api("homes/player", { query: { player: player } });
    if (!alive()) return;
    S.title(data.name + " · Homes", "", h("a", { href: "#/homes", class: "btn" }, "Spieler-Homes"));
    S.mount(homeControls(data, S.reload));
  };

  S.playerHomesCard = function (player, alive) {
    var body = h("div", { class: "stack" }), loaded = false;
    var group = details("Homes", "Positionen, Favoriten und Limits", body);
    async function refresh() {
      loaded = true;
      try {
        var data = await S.api("homes/player", { query: { player: player }, quiet: true });
        if (alive()) S.clear(body).appendChild(homeControls(data, refresh));
      } catch (e) {
        if (alive()) S.clear(body).append(S.notice(e.message, "warn"), S.btn("Erneut laden", { onClick: refresh }));
      }
    }
    group.addEventListener("toggle", function () {
      if (!group.open || loaded) return;
      body.appendChild(S.skeleton(1));
      refresh();
    });
    return S.card(null, {}, group);
  };

  function homeControls(data, refresh) {
    var rows = h("div", { class: "stack" });
    async function apply(operation, row, fields) {
      await S.api("homes", { body: Object.assign({ player: data.uuid, home: row ? row.name : "",
        expected: row ? row.revision : data.limitRevision, operation: operation, confirmed: true }, fields || {}) });
      S.toast("Homes gespeichert", "ok");
      await refresh();
    }
    function edit(row) {
      var inputs = {};
      var body = h("div", { class: "grid two" }, ["world","x","y","z","yaw","pitch"].map(function (key) {
        inputs[key] = S.input({ value: String(row[key]), autocomplete: "off" });
        return S.field(key === "world" ? "Zielwelt" : key.toUpperCase(), inputs[key]);
      }));
      var dialog = S.modal("Position ändern · " + row.name, body, [S.btn("Speichern", { kind: "primary", onClick: async function () {
        var fields = {};
        Object.keys(inputs).forEach(function (key) { fields[key] = key === "world" ? inputs[key].value : inputs[key].value.replace(",", "."); });
        await apply("move", row, fields); dialog.close();
      } })]);
    }
    function draw(text) {
      S.clear(rows);
      var subset = data.items.filter(function (row) { return S.workspaceMatches(text, row.name + " " + row.world); });
      if (!subset.length) S.add(rows, S.empty("map", "Keine Homes gefunden"));
      for (var row of subset) S.add(rows, details(row.name, row.world + (row.favorite ? " · Favorit" : ""), h("div", { class: "stack" },
        S.kv([["Position", row.x + " / " + row.y + " / " + row.z], ["Welt", row.worldLoaded ? "Geladen" : "Derzeit nicht geladen"],
          ["Besitzer-Metadaten", row.ownerMismatch ? "Älterer Kontoeintrag" : ""]]),
        h("div", { class: "row wrap" },
          data.mayEdit ? S.btn("Position bearbeiten", { icon: "edit", onClick: function () { edit(row); } }) : null,
          data.mayEdit ? S.btn(row.favorite ? "Favorit entfernen" : "Favorisieren", { icon: "star", onClick: function () { return apply("favorite", row); } }) : null,
          data.mayDelete ? S.btn("Löschen", { kind: "danger", icon: "trash", onClick: async function () {
            if (await S.confirm("Home löschen?", "„" + row.name + "“ von " + data.name + " entfernen.", "Löschen", true)) await apply("delete", row);
          } }) : null))));
    }
    draw("");
    return S.card(data.count + " Homes · Limit " + data.limit, { icon: "map" }, h("div", { class: "stack" },
      data.mayLimit ? S.btn("Limit ändern", { icon: "edit", onClick: async function () {
        var value = await S.prompt("Persönliches Home-Limit", "0 bis " + data.limitCap + " · leer = Standard", data.customLimit == null ? "" : String(data.customLimit));
        if (value !== null) await apply("limit", null, { limit: value });
      } }) : null,
      S.searchBox("Home oder Welt suchen", draw), rows));
  }

  P.structures = async function (param, query, alive) {
    var data = await S.api("structures");
    if (!alive()) return;
    S.title("Bauwerkzeuge");
    var file = h("input", { type: "file", accept: ".nbt,.schem,.schematic,.litematic,.mcstructure,.sasbuild", class: "input" });
    var shield = h("input", { type: "checkbox" });
    var fileList = h("div", { class: "list" }), placed = h("div", { class: "stack" });
    var status = h("p", { class: "muted", "aria-live": "polite",
      text: data.online ? "Verknüpftes Minecraft-Konto online." : "Minecraft-Konto verbinden und dem Server beitreten." });
    var progress = h("div", { class: "stack", "aria-live": "polite" });
    var limit = h("p", { class: "muted", text: data.maxBlocks ? S.num(data.maxBlocks) + " Nicht-Luft-Blöcke pro Struktur" : "" });
    var term = "";
    function editing(job) {
      return !!job && !!job.stage && job.stage !== "done" && job.stage !== "failed";
    }
    function drawProgress() {
      S.clear(progress);
      var job = data.job;
      if (!job || !job.stage) return;
      var active = editing(job);
      S.add(progress, h("p", { text: active ? job.message : job.message + " · " + job.name }));
      if (active) S.add(progress, h("progress", { "aria-label": "Strukturfortschritt", max: job.total, value: job.processed }));
    }
    async function refreshProgress() {
      if (!alive()) return;
      try {
        var next = await S.api("structures", { quiet: true });
        if (!alive()) return;
        var before = data.job || {}, after = next.job || {};
        var changed = before.id !== after.id || editing(before) !== editing(after);
        data = next;
        drawProgress();
        if (changed) draw(term);
      } catch (error) {
        if (!alive()) return;
      }
      setTimeout(refreshProgress, editing(data.job) ? 2000 : 5000);
    }
    var upload = data.mayUpload ? h("div", { class: "row wrap" }, S.field("Strukturdatei auswählen", file),
      S.btn("Hochladen", { icon: "up", onClick: async function () {
        var chosen = file.files[0];
        if (!chosen || chosen.size < 1 || chosen.size > 8 * 1024 * 1024) throw new Error("Strukturdatei bis 8 MiB auswählen.");
        var result = await S.api("structures/upload", { body: chosen, type: "application/octet-stream", query: { name: chosen.name } });
        S.toast(result.title, "ok"); S.reload();
      } })) : null;
    async function mutate(row, op, label, explanation) {
      if (!await S.confirm(label + "?", explanation, "Bestätigen", op !== "protect")) return;
      var reply = await S.api("structures", { body: { operation: op, id: row.id, confirmed: true, protected: !row.protected } });
      S.toast(reply.title, "ok"); S.reload();
    }
    function draw(text) {
      term = text;
      S.clear(fileList); S.clear(placed);
      for (var name of data.files.filter(function (entry) { return S.workspaceMatches(text, entry); })) S.add(fileList,
        h("div", { class: "item row wrap" }, h("b", { class: "grow", text: name }),
          S.btn("Vorschau", { icon: "eye", disabled: !data.online || !data.mayPlace, onClick: async function () {
            var reply = await S.api("structures", { body: { operation: "preview", name: name, protected: shield.checked } });
            status.textContent = reply.description + " /sas struktur bestätigen";
          } })));
      for (var row of data.placements.filter(function (entry) { return S.workspaceMatches(text, entry.name + " " + entry.world); })) S.add(placed,
        details(row.name, row.count + " Blöcke · " + row.world + (row.protected ? " · geschützt" : ""), h("div", { class: "stack" },
          S.kv([["Position", row.x + " / " + row.y + " / " + row.z], ["Von", row.actor], ["Zeit", S.date(row.time)],
            ["Status", row.complete ? "Platziert" : editing(data.job) && data.job.id === row.id ? "Platzierung läuft" : "Unterbrochene Platzierung"]]),
          h("div", { class: "row wrap" },
            data.mayProtect ? S.btn(row.protected ? "Schutz deaktivieren" : "Schutz aktivieren", { icon: "lock", disabled: editing(data.job), onClick: function () {
              return mutate(row, "protect", "Schutz ändern", row.name);
            } }) : null,
            data.mayUndo ? S.btn("Rückgängig", { kind: "danger", icon: "trash", disabled: editing(data.job), onClick: function () {
              return mutate(row, "undo", "Rückgängig machen", "Vorherige Blöcke wiederherstellen, sofern die Platzierung unverändert ist.");
            } }) : null,
            data.mayUndo ? S.btn("Aus Liste entfernen", { disabled: editing(data.job), onClick: function () {
              return mutate(row, "forget", "Aus der Liste entfernen", "Schutz und Rückgängig-Daten werden entfernt. Die Blöcke bleiben in der Welt.");
            } }) : null))));
      if (!fileList.children.length) S.add(fileList, S.empty("box", "Keine Dateien gefunden"));
      if (!placed.children.length) S.add(placed, S.empty("box", "Keine Platzierungen gefunden"));
    }
    draw("");
    drawProgress();
    S.mount(h("div", { class: "stack" },
      S.card("Vorschau", { icon: "eye" }, status, limit, progress, upload,
        data.mayProtect ? h("label", { class: "check" }, shield, "Mit Strukturschutz platzieren") : null,
        S.searchBox("Datei oder Platzierung suchen", draw)),
      S.card("Dateien", { icon: "box" }, fileList),
      S.card("Platzierungen", { icon: "map" }, placed)));
    if (data.job) setTimeout(refreshProgress, editing(data.job) ? 2000 : 5000);
  };
})();
