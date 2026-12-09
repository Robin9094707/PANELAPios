/* Simplex Panel – preview and confirm a player account transfer (swap game state and/or copy or move SimplexHomes). */
(function () {
  "use strict";
  var S = window.Simplex, h = S.h, P = S.pages = S.pages || {};
  var integrations = [
    ["points", "Simplex Points"], ["luckPerms", "LuckPerms-Gruppen und Rechte"],
    ["homes", "Home-Dateien tauschen (Essentials / gestopptes Homes-Plugin)"], ["multiverse", "Multiverse-Inventories"]
  ];

  function radio(name, value, current, label, detail, disabled, change) {
    return h("label", { class: "check" }, h("input", { type: "radio", name: name, value: value, checked: current === value, disabled: disabled,
      onChange: function () { change(value); } }), h("span", { class: "meta" }, h("b", { text: label }), detail ? h("small", { text: detail }) : null));
  }

  function homeLine(home) {
    return home.name + " · " + home.world + " · " + home.x + " / " + home.y + " / " + home.z + (home.favorite ? " · ★" : "");
  }

  function pick(title, selected) {
    var field = S.input({ placeholder: "Name oder UUID", "aria-label": "Name oder UUID", autocomplete: "off" });
    var list = h("div", { class: "list", role: "status" });
    var dialog, revision = 0, timer;
    async function search() {
      var previous = ++revision;
      try {
        var result = await S.api("account-transfer/players", { query: { q: field.value.trim() }, quiet: true });
        if (previous !== revision || !list.isConnected) return;
        S.clear(list);
        var players = result.items || [];
        players.forEach(function (player) {
          list.appendChild(h("button", { type: "button", class: "item link", onClick: function () {
            dialog.close();
            selected(player);
          } }, S.avatar(player.name, "sm"), h("span", { class: "grow meta" },
            h("b", { text: player.name }), h("small", { text: player.online ? "Online · nur Homes übertragbar" : player.id }))));
        });
        if (!players.length) list.appendChild(S.empty("search", "Kein Spieler gefunden"));
      } catch (error) {
        if (previous === revision && list.isConnected) { S.clear(list); list.appendChild(S.notice(error.message, "danger")); }
      }
    }
    field.addEventListener("input", function () {
      revision++;
      clearTimeout(timer);
      timer = setTimeout(search, 250);
    });
    dialog = S.modal(title, h("div", { class: "stack" }, field, list), [], { onClose: function () { clearTimeout(timer); revision++; } });
    search();
  }

  P["account-transfer"] = async function (param, query, alive) {
    var caps = await S.api("account-transfer");
    if (!alive()) return;
    S.title("Account-Transfer");
    var from = null, to = null, preview = null, outcome = null, busy = false, issue = "", expires = 0;
    var options = { playerData: true, homeMode: "off", homeTarget: "merge", homeNames: [] };
    var content = h("div", { class: "stack" });
    integrations.forEach(function (option) { options[option[0]] = !!caps[option[0]]; });
    var homesOn = function () { return options.homeMode === "copy" || options.homeMode === "move"; };

    function choose(title, value, set) {
      return S.btn(value ? title + " · " + value.name : title + " wählen", { icon: "user", disabled: busy, onClick: function () {
        pick(title, function (player) {
          if (!alive()) return;
          set(player);
          issue = "";
          render();
        });
      } });
    }

    async function prepare() {
      if (busy || !from || !to || from.id === to.id) return;
      busy = true;
      issue = "";
      render();
      try {
        preview = await S.api("account-transfer/preview", {
          body: { old: from.id, new: to.id, options: payload() }, timeout: 40000
        });
        expires = Date.now() + preview.expiresIn * 1000;
      } catch (error) { issue = error.message; }
      finally { busy = false; if (alive()) render(); }
    }

    function payload() {
      var body = {};
      Object.keys(options).forEach(function (key) { body[key] = options[key]; });
      if (!body.playerData) integrations.forEach(function (item) { body[item[0]] = false; });
      return body;
    }

    async function execute(input) {
      if (busy || input !== "TAUSCHEN" || expires <= Date.now()) return;
      busy = true;
      issue = "";
      render();
      try {
        outcome = await S.api("account-transfer/execute", {
          body: { ticket: preview.ticket, confirm: input }, timeout: 90000
        });
      } catch (error) { issue = error.message; preview = null; }
      finally { busy = false; if (alive()) render(); }
    }

    function select() {
      return [
        S.card("Welche Accounts?", { icon: "users" }, h("div", { class: "stack" },
          h("p", { class: "muted", text: "Für den Spielstand-Tausch müssen beide Spieler offline sein. Nur Homes geht auch online." }),
          h("div", { class: "row wrap" }, choose("Alter Account", from, function (player) { from = player; }),
            choose("Neuer Account", to, function (player) { to = player; })),
          from && to && from.id === to.id ? S.notice("Wähle zwei verschiedene Accounts.", "warn") : null)),
        S.card("Spielerdaten", { icon: "box" }, h("div", { class: "stack" },
          h("label", { class: "check" }, h("input", { type: "checkbox", checked: options.playerData, disabled: busy,
            onChange: function (event) { options.playerData = event.target.checked; render(); } }),
            h("span", { class: "meta" }, h("b", { text: "Spielstand tauschen" }), h("small", { text: "Inventar, Endertruhe, Fortschritte und Statistiken beider Accounts werden vertauscht." }))),
          options.playerData ? integrations.filter(function (item) { return caps[item[0]]; }).map(function (item) {
            return h("label", { class: "check" }, h("input", { type: "checkbox", checked: options[item[0]], disabled: busy,
              onChange: function (event) { options[item[0]] = event.target.checked; } }), item[1]);
          }) : null,
          options.playerData && caps.multiverseDetected && !caps.multiverse ? S.notice("Multiverse läuft separat. Sein Profil kann beim nächsten Login die Paper-Ausrüstung wieder überschreiben.", "warn") : null)),
        homesCard(),
        !options.playerData && !homesOn() ? S.notice("Wähle Spielerdaten, Homes oder beides.", "warn") : null,
        S.btn("Vorschau berechnen", { kind: "primary", icon: "eye", disabled: busy || !from || !to || from.id === to.id || !caps.ready || (!options.playerData && !homesOn()),
          onClick: function () { options.homeNames = []; return prepare(); } })
      ];
    }

    function homesCard() {
      if (!caps.simplexHomes) {
        return S.card("SimplexHomes", { icon: "home" }, S.notice(caps.simplexHomesDetected
          ? "SimplexHomes ist installiert, aber nicht aktiv oder zu alt für die Home-Übertragung."
          : "SimplexHomes ist auf diesem Server nicht installiert."));
      }
      var set = function (key) { return function (value) { options[key] = value; render(); }; };
      return S.card("SimplexHomes übertragen", { icon: "home" }, h("div", { class: "stack" },
        h("p", { class: "muted", text: "Homes gehen vom alten auf den neuen Account. Das klappt auch, wenn die Spieler online sind und kein Spielstand getauscht wird." }),
        radio("homeMode", "off", options.homeMode, "Homes nicht übertragen", "", busy, set("homeMode")),
        radio("homeMode", "copy", options.homeMode, "Homes kopieren", "Der alte Account behält seine Homes.", busy, set("homeMode")),
        radio("homeMode", "move", options.homeMode, "Homes verschieben", "Die Homes werden beim alten Account entfernt.", busy, set("homeMode")),
        homesOn() ? h("div", { class: "stack" }, h("b", { text: "Wenn der neue Account schon Homes hat" }),
          radio("homeTarget", "merge", options.homeTarget, "Behalten und hinzufügen", "Gleiche Namen bekommen _2, _3 …", busy, set("homeTarget")),
          radio("homeTarget", "replace", options.homeTarget, "Komplett ersetzen", "Die bisherigen Homes des neuen Accounts werden gelöscht (Sicherung bleibt).", busy, set("homeTarget"))) : null));
    }

    function review() {
      var field = S.input({ placeholder: "TAUSCHEN", "aria-label": "TAUSCHEN eingeben", disabled: busy, autocomplete: "off" });
      var button = S.btn(preview.playerData === false ? "Homes jetzt übertragen" : "Daten jetzt übertragen", { icon: "shieldCheck", kind: "danger solid", disabled: true,
        onClick: function () { return execute(field.value.trim()); } });
      var timer = h("small", { class: "muted" });
      function tick() {
        var seconds = Math.max(0, Math.floor((expires - Date.now()) / 1000));
        timer.textContent = seconds ? "Vorschau noch " + seconds + " s gültig" : "Vorschau abgelaufen";
        button.disabled = busy || field.value.trim() !== "TAUSCHEN" || !seconds;
      }
      field.addEventListener("input", tick);
      tick();
      clearInterval(content.countdown);
      content.countdown = setInterval(function () {
        if (!timer.isConnected) clearInterval(content.countdown);
        else tick();
      }, 1000);
      var homes = preview.simplexHomes;
      return [
        S.card("Wohin gehen die Daten?", { icon: "users" }, h("div", { class: "stack" },
          preview.playerData !== false ? h("b", { text: preview.oldName + " erhält den Spielstand von " + preview.newName }) : null,
          preview.playerData !== false ? h("b", { text: preview.newName + " erhält den Spielstand von " + preview.oldName }) : null,
          homes ? h("b", { text: homes.transferred + " Homes werden von " + preview.oldName + " zu " + preview.newName
            + (homes.mode === "move" ? " verschoben" : " kopiert") }) : null)),
        homes ? homesReview(homes) : null,
        S.card("Bestand vor dem Tausch", { icon: "box" }, h("div", { class: "list" },
          (preview.rows || []).map(function (row) {
            return h("div", { class: "item stackable" }, h("div", { class: "meta grow" },
              h("b", { text: row.area }), row.path ? h("small", { text: row.path }) : null,
              h("span", { text: preview.oldName + " · " + row.old }), h("span", { text: preview.newName + " · " + row.new }),
              row.oldItems ? h("details", {}, h("summary", { text: "Items vergleichen" }),
                itemList(preview.oldName, row.oldItems), itemList(preview.newName, row.newItems)) : null));
          }))),
        S.card("Übertragung bestätigen", { icon: "shieldCheck" }, h("div", { class: "stack" },
          h("p", { class: "muted", text: "Sicherungen werden auf dem Server gespeichert. Während der Übertragung sind beide Accounts für Anmeldungen gesperrt." }),
          S.field("TAUSCHEN eingeben", field), timer,
          h("div", { class: "row wrap" }, button, S.btn("Auswahl bearbeiten", { disabled: busy, onClick: function () { preview = null; render(); } }))))
      ];
    }

    function homesReview(homes) {
      var chosen = {};
      (homes.source || []).forEach(function (home) { chosen[home.name] = !!home.selected; });
      var replace = homes.target === "replace";
      return S.card("Homes im Detail", { icon: "home" }, h("div", { class: "stack" },
        h("b", { text: preview.oldName + " · " + (homes.source || []).length + " Homes" }),
        h("div", { class: "list" }, (homes.source || []).map(function (home) {
          return h("label", { class: "check" }, h("input", { type: "checkbox", checked: !!home.selected, disabled: busy,
            onChange: function (event) { chosen[home.name] = event.target.checked; } }),
            h("span", { class: "meta" }, h("b", { text: home.name + (home.renamed ? " → " + home.result : "") }), h("small", { text: homeLine(home) })));
        })),
        S.btn("Auswahl übernehmen", { icon: "refresh", disabled: busy, onClick: function () {
          var names = Object.keys(chosen).filter(function (name) { return chosen[name]; });
          if (!names.length) { issue = "Mindestens ein Home auswählen."; render(); return; }
          options.homeNames = names.length === (homes.source || []).length ? [] : names;
          return prepare();
        } }),
        (homes.existing || []).length
          ? S.notice(preview.newName + " hat schon " + homes.existing.length + " Homes – " + (replace ? "diese werden ersetzt." : "diese bleiben erhalten."), replace ? "warn" : "")
          : h("small", { class: "muted", text: preview.newName + " hat noch keine Homes." }),
        (homes.existing || []).length ? h("details", {}, h("summary", { text: "Homes von " + preview.newName }),
          h("ul", {}, homes.existing.map(function (home) { return h("li", { text: homeLine(home) }); }))) : null,
        (homes.existing || []).length ? h("div", { class: "row wrap" },
          S.btn("Behalten und hinzufügen", { kind: replace ? "" : "primary", disabled: busy || !replace, onClick: function () { options.homeTarget = "merge"; return prepare(); } }),
          S.btn("Komplett ersetzen", { kind: replace ? "danger solid" : "", disabled: busy || replace, onClick: function () { options.homeTarget = "replace"; return prepare(); } })) : null,
        h("span", { text: "Danach: " + homes.resultCount + " Homes · Limit " + homes.limit + (homes.renamed ? " · " + homes.renamed + " umbenannt" : "") }),
        homes.overLimit ? S.notice("Über dem Home-Limit: der Spieler kann danach keine neuen Homes setzen, bis du das Limit erhöhst.", "warn") : null));
    }

    function itemList(name, items) {
      return h("div", {}, h("b", { text: name }), h("ul", {}, items.length
        ? items.map(function (item) { return h("li", { text: item }); }) : h("li", { text: "Leer" })));
    }

    function result() {
      return S.card(outcome.title, { icon: outcome.ok ? "check" : "alert" }, h("div", { class: "stack" },
        (outcome.completed || []).map(function (line) { return S.notice(line, "ok"); }),
        (outcome.errors || []).map(function (line) { return S.notice(line, "warn"); }),
        h("span", { text: "Sicherung " + outcome.backup }),
        S.btn("Weiteren Transfer vorbereiten", { onClick: function () { from = null; to = null; preview = null; outcome = null; render(); } })));
    }

    function render() {
      clearInterval(content.countdown);
      S.clear(content);
      if (issue) content.appendChild(S.notice(issue, "danger"));
      if (!caps.ready) content.appendChild(S.notice("Das Transfer-Journal muss auf dem Server geprüft werden.", "warn"));
      S.add(content, outcome ? result() : preview ? review() : select());
    }
    S.mount(content);
    render();
  };
})();
