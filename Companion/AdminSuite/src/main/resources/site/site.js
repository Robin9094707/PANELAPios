/* Simplex Admin Suite 10.29.0 – öffentliche Server-Website. Rendert Inhalte aus #simplex-site, lädt Live-Daten von /api/live. */
(function () {
  "use strict";
  var source = document.getElementById("simplex-site");
  if (!source) return;
  var DATA;
  try { DATA = JSON.parse(source.textContent); } catch (e) { return; }
  var SITE = DATA.site || {}, PREVIEW = DATA.mode === "preview", MEDIA = DATA.media || {}, HEADS = DATA.heads || {};
  var root = document.getElementById("site");
  var live = DATA.live || null, liveFailures = 0, binders = [], timers = [], scenes = [];
  var page = DATA.page || "";
  var reduced = window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  var lang = pickLang();
  var sceneTime = null;
  document.documentElement.classList.remove("no-js");
  if (PREVIEW) document.documentElement.classList.add("preview");
  if (reduced) document.documentElement.classList.add("no-motion");

  // ------------------------------------------------------------------ texts
  var T = {
    de: {
      online: "online", players: "Spieler", copy: "Kopieren", copied: "Adresse kopiert!", offline: "Offline", serverOnline: "Online", reach: "Server nicht erreichbar",
      lagging: "Antwortet langsam", playersOnline: "Spieler online", performance: "Leistung", version: "Version", uptime: "Läuft seit", day: "Spieltag",
      excellent: "Läuft hervorragend", good: "Läuft gut", busy: "Etwas ausgelastet", strained: "Stark ausgelastet", tps: "TPS", nobody: "Gerade ist niemand online.",
      total: "Spieler insgesamt", newToday: "Neu in 24 h", active: "Aktiv (7 Tage)", hours: "Spielstunden", peak: "Rekord online", age: "Tage online", founded: "seit",
      history: "Spieler online", h24: "24 h", d7: "7 Tage", readMore: "Weiterlesen", less: "Weniger", pinned: "Angeheftet", search: "Spieler suchen …",
      days: "Tage", hoursShort: "Std", minutes: "Min", seconds: "Sek", java: "Java Edition", bedrock: "Bedrock Edition", address: "Adresse", port: "Port",
      join: "Jetzt beitreten", discord: "Discord", menu: "Menü", close: "Schließen", liveData: "Live-Daten", lastUpdate: "Stand", notFound: "Seite nicht gefunden",
      home: "Zur Startseite", playVideo: "Video abspielen", videoNote: "Beim Abspielen werden Daten an YouTube übertragen.", madeWith: "Betrieben mit Simplex Admin Suite",
      now: "jetzt", weatherClear: "Klar", weatherRain: "Regen", weatherThunder: "Gewitter", morning: "Morgen", noon: "Mittag", evening: "Abend", night: "Nacht",
      eventRunning: "Event läuft", noDiscord: "Discord-Link in den Website-Einstellungen eintragen.", previewNote: "Vorschau", onlineNow: "gerade online",
      legal: "Rechtliches", pages: "Seiten", community: "Community", update: "Update", event: "Event", info: "Info", important: "Wichtig", patch: "Fix", record: "am"
    },
    en: {
      online: "online", players: "players", copy: "Copy", copied: "Address copied!", offline: "Offline", serverOnline: "Online", reach: "Server unreachable",
      lagging: "Responding slowly", playersOnline: "Players online", performance: "Performance", version: "Version", uptime: "Up for", day: "In-game day",
      excellent: "Running great", good: "Running well", busy: "A bit busy", strained: "Under heavy load", tps: "TPS", nobody: "Nobody is online right now.",
      total: "Total players", newToday: "New in 24 h", active: "Active (7 days)", hours: "Hours played", peak: "Online record", age: "Days online", founded: "since",
      history: "Players online", h24: "24 h", d7: "7 days", readMore: "Read more", less: "Less", pinned: "Pinned", search: "Search players …",
      days: "days", hoursShort: "hrs", minutes: "min", seconds: "sec", java: "Java Edition", bedrock: "Bedrock Edition", address: "Address", port: "Port",
      join: "Join now", discord: "Discord", menu: "Menu", close: "Close", liveData: "Live data", lastUpdate: "Updated", notFound: "Page not found",
      home: "Back to home", playVideo: "Play video", videoNote: "Playing sends data to YouTube.", madeWith: "Powered by Simplex Admin Suite",
      now: "now", weatherClear: "Clear", weatherRain: "Rain", weatherThunder: "Thunderstorm", morning: "Morning", noon: "Noon", evening: "Evening", night: "Night",
      eventRunning: "Event running", noDiscord: "Add a Discord link in the website settings.", previewNote: "Preview", onlineNow: "online now",
      legal: "Legal", pages: "Pages", community: "Community", update: "Update", event: "Event", info: "Info", important: "Important", patch: "Fix", record: "on"
    }
  };
  function t(key) { return (T[lang] && T[lang][key]) || T.de[key] || key; }
  function pickLang() {
    var stored = null;
    try { stored = window.localStorage.getItem("simplex-lang"); } catch (e) { stored = null; }
    if (stored === "de" || stored === "en") return stored;
    if (PREVIEW && (DATA.lang === "de" || DATA.lang === "en")) return DATA.lang;
    var list = navigator.languages && navigator.languages.length ? navigator.languages : [navigator.language || DATA.lang || "de"];
    for (var i = 0; i < list.length; i++) { var l = String(list[i]).toLowerCase(); if (l.indexOf("de") === 0) return "de"; if (l.indexOf("en") === 0) return "en"; }
    return "en";
  }
  function tx(value) {
    if (value == null) return "";
    if (typeof value === "string") return value;
    var v = value[lang]; if (!v || !String(v).trim()) v = value[lang === "de" ? "en" : "de"];
    return v ? String(v) : "";
  }
  var nf = function (n) { try { return new Intl.NumberFormat(lang === "de" ? "de-DE" : "en-GB").format(n); } catch (e) { return String(n); } };
  function fmtDate(iso, withYear) {
    if (!iso) return "";
    var d = new Date(iso.length === 10 ? iso + "T12:00:00" : iso);
    if (isNaN(d)) return iso;
    try { return d.toLocaleDateString(lang === "de" ? "de-DE" : "en-GB", { day: "numeric", month: "long", year: withYear === false ? undefined : "numeric" }); } catch (e) { return iso; }
  }
  function duration(ms) {
    var m = Math.floor(ms / 60000), d = Math.floor(m / 1440), h = Math.floor((m % 1440) / 60);
    if (d > 0) return d + " " + (lang === "de" ? (d === 1 ? "Tag" : "Tage") : (d === 1 ? "day" : "days")) + (h ? " " + h + " h" : "");
    if (h > 0) return h + " h " + (m % 60) + " min";
    return Math.max(1, m) + " min";
  }

  // ------------------------------------------------------------------ dom helpers
  function el(tag, cls, kids) {
    var e = tag.indexOf("svg:") === 0 ? document.createElementNS("http://www.w3.org/2000/svg", tag.slice(4)) : document.createElement(tag);
    if (cls) { if (e instanceof SVGElement) e.setAttribute("class", cls); else e.className = cls; }
    if (kids != null) add(e, kids);
    return e;
  }
  function add(e, kids) {
    if (kids == null || kids === false) return e;
    if (Array.isArray(kids)) { kids.forEach(function (k) { add(e, k); }); return e; }
    e.appendChild(kids instanceof Node ? kids : document.createTextNode(String(kids)));
    return e;
  }
  function attr(e, map) { for (var k in map) if (map[k] != null && map[k] !== false) e.setAttribute(k, map[k] === true ? "" : map[k]); return e; }
  function on(e, type, fn) { e.addEventListener(type, fn); return e; }
  function clear(e) { while (e.firstChild) e.removeChild(e.firstChild); return e; }
  function media(name) { if (!name) return ""; if (PREVIEW) return MEDIA[name] || ""; return "/media/" + encodeURIComponent(name); }
  function img(name, cls, alt) {
    var src = media(name); if (!src) return null;
    var i = el("img", cls); attr(i, { src: src, alt: alt || "", loading: "lazy", decoding: "async" }); return i;
  }
  function link(href, cls, kids) {
    var a = el("a", cls, kids); href = href || "#";
    var internal = href.charAt(0) === "/" && href.charAt(1) !== "/";
    a.setAttribute("href", href);
    if (internal) on(a, "click", function (ev) { if (ev.metaKey || ev.ctrlKey) return; ev.preventDefault(); go(href.slice(1).split(/[?#]/)[0]); });
    else if (href.charAt(0) !== "#") attr(a, { target: "_blank", rel: "noopener noreferrer" });
    return a;
  }

  // ------------------------------------------------------------------ safe markdown
  function md(text, cls) {
    var wrap = el("div", cls || "prose");
    var blocks = String(text || "").replace(/\r/g, "").split(/\n{2,}/);
    blocks.forEach(function (raw) {
      var lines = raw.split("\n").filter(function (l) { return l.trim() !== ""; });
      if (!lines.length) return;
      if (lines.every(function (l) { return /^\s*[-*•]\s+/.test(l); })) {
        var ul = el("ul"); lines.forEach(function (l) { ul.appendChild(inline(el("li"), l.replace(/^\s*[-*•]\s+/, ""))); }); wrap.appendChild(ul); return;
      }
      var hm = /^(#{2,4})\s+(.*)$/.exec(lines[0]);
      if (hm && lines.length === 1) { wrap.appendChild(inline(el(hm[1].length === 2 ? "h3" : "h4"), hm[2])); return; }
      var p = el("p");
      lines.forEach(function (l, i) { if (i) p.appendChild(el("br")); inline(p, l); });
      wrap.appendChild(p);
    });
    return wrap;
  }
  function inline(target, s) {
    var re = /(\*\*([^*]+)\*\*|\*([^*]+)\*|`([^`]+)`|\[([^\]]+)\]\(([^)\s]+)\))/g, last = 0, m;
    while ((m = re.exec(s))) {
      if (m.index > last) target.appendChild(document.createTextNode(s.slice(last, m.index)));
      if (m[2]) target.appendChild(el("strong", null, m[2]));
      else if (m[3]) target.appendChild(el("em", null, m[3]));
      else if (m[4]) target.appendChild(el("code", null, m[4]));
      else if (m[5]) { var href = safeUrl(m[6]); target.appendChild(href ? link(href, null, m[5]) : document.createTextNode(m[5])); }
      last = re.lastIndex;
    }
    if (last < s.length) target.appendChild(document.createTextNode(s.slice(last)));
    return target;
  }
  function safeUrl(u) {
    u = String(u || "").trim();
    if (/^https?:\/\//i.test(u) || /^mailto:/i.test(u)) return u;
    if (/^\/[A-Za-z0-9\/_#?=&.%-]*$/.test(u) && u.indexOf("//") !== 0) return u;
    if (/^#[A-Za-z0-9_-]*$/.test(u)) return u;
    return "";
  }

  // ------------------------------------------------------------------ html sanitizer (allow-list, no scripts, no inline styles, no handlers)
  var ALLOWED = { H2: 1, H3: 1, H4: 1, P: 1, UL: 1, OL: 1, LI: 1, STRONG: 1, B: 1, EM: 1, I: 1, U: 1, S: 1, A: 1, IMG: 1, BLOCKQUOTE: 1, TABLE: 1, THEAD: 1, TBODY: 1, TR: 1, TH: 1, TD: 1,
    DIV: 1, SPAN: 1, SECTION: 1, FIGURE: 1, FIGCAPTION: 1, HR: 1, BR: 1, DETAILS: 1, SUMMARY: 1, CODE: 1, PRE: 1, KBD: 1, MARK: 1, SMALL: 1, SUP: 1, SUB: 1, CENTER: 1 };
  var DROP = { SCRIPT: 1, STYLE: 1, IFRAME: 1, OBJECT: 1, EMBED: 1, FORM: 1, INPUT: 1, BUTTON: 1, TEXTAREA: 1, SELECT: 1, LINK: 1, META: 1, BASE: 1, SVG: 1, MATH: 1, TEMPLATE: 1, NOSCRIPT: 1, FRAME: 1, FRAMESET: 1, AUDIO: 1, VIDEO: 1 };
  function sanitize(html) {
    var doc;
    try { doc = new DOMParser().parseFromString("<body>" + String(html || "") + "</body>", "text/html"); } catch (e) { return document.createTextNode(""); }
    var out = document.createDocumentFragment();
    function walk(node, parent) {
      for (var c = node.firstChild; c; c = c.nextSibling) {
        if (c.nodeType === 3) { parent.appendChild(document.createTextNode(c.nodeValue)); continue; }
        if (c.nodeType !== 1) continue;
        var tag = c.tagName.toUpperCase();
        if (DROP[tag]) continue;
        if (!ALLOWED[tag]) { walk(c, parent); continue; }
        var n = document.createElement(tag === "CENTER" ? "div" : tag.toLowerCase());
        if (tag === "CENTER") n.className = "mc-center";
        var cls = c.getAttribute("class");
        if (cls) { var keep = cls.split(/\s+/).filter(function (x) { return /^(mc-[a-z-]+|prose|muted|small|chip|tag|card|grid|two|three|four)$/.test(x); }); if (keep.length) n.className = (n.className ? n.className + " " : "") + keep.join(" "); }
        if (tag === "A") { var href = safeUrl(c.getAttribute("href")); if (href) { n.setAttribute("href", href); if (!/^[\/#]/.test(href)) { n.setAttribute("target", "_blank"); n.setAttribute("rel", "noopener noreferrer"); } } }
        if (tag === "IMG") {
          var src = String(c.getAttribute("src") || "").trim();
          var ok = /^https:\/\//i.test(src) || /^\/media\/[a-f0-9]{24}\.(png|jpg|webp|gif)$/.test(src);
          if (!ok) continue;
          if (PREVIEW && src.indexOf("/media/") === 0) { var inl = MEDIA[src.slice(7)]; if (!inl) continue; src = inl; }
          n.setAttribute("src", src); n.setAttribute("alt", c.getAttribute("alt") || ""); n.setAttribute("loading", "lazy");
          ["width", "height"].forEach(function (a) { var v = c.getAttribute(a); if (v && /^\d{1,4}$/.test(v)) n.setAttribute(a, v); });
        }
        if (tag === "TD" || tag === "TH") ["colspan", "rowspan"].forEach(function (a) { var v = c.getAttribute(a); if (v && /^\d{1,2}$/.test(v)) n.setAttribute(a, v); });
        if (tag === "DETAILS" && c.hasAttribute("open")) n.setAttribute("open", "");
        if (c.getAttribute("title")) n.setAttribute("title", String(c.getAttribute("title")).slice(0, 200));
        walk(c, n);
        parent.appendChild(n);
      }
    }
    if (doc && doc.body) walk(doc.body, out);
    return out;
  }

  // ------------------------------------------------------------------ pixel art: icons, font, textures
  var PAL = { k: "#1d1d1d", w: "#f2f2f2", s: "#9e9e9e", n: "#4b5263", b: "#9b6a3c", d: "#5e3c1e", r: "#e8433b", R: "#9c1f1f", y: "#ffd33f", Y: "#c08a14",
    c: "#5ce8ec", C: "#1f9ea3", g: "#62d65b", G: "#2f8f2f", p: "#b46cf0", P: "#6b2fa8", o: "#ff8c1a", B: "#4c9dff", D: "#1f4fa3", x: "#5865f2" };
  var ICONS = {
    sword: [".......s", "......sw", ".....sw.", ".y..sw..", "..ysw...", "..by....", ".b..y...", "b......."],
    pickaxe: ["..ccccc.", ".c...bc.", ".....b.c", "....b..c", "...b....", "..b.....", ".b......", "b......."],
    heart: [".RR.RR..", "RrwRrrR.", "RrrrrrR.", "RrrrrrR.", ".RrrrR..", "..RrR...", "...R....", "........"],
    shield: [".nnnnnn.", "nDDDyDDn", "nDBByBDn", "nyyyyyyn", "nDBByBDn", ".nDByDn.", "..nDyn..", "...nn..."],
    star: ["...yy...", "...yy...", "yyyyyyyy", ".yyYyyy.", "..yyyy..", ".yyyyyy.", ".yy..yy.", "y......y"],
    diamond: ["..cccc..", ".cwcccc.", "cwcccccc", "cccccccC", ".ccccCC.", "..cCCC..", "...CC...", "........"],
    home: ["...RR...", "..RRRR..", ".RRRRRR.", "RRRRRRRR", ".bbbbbb.", ".bwbddb.", ".bbbddb.", ".bbbddb."],
    fire: ["....o...", "...oo...", "..ooo.o.", ".oooyoo.", ".ooyyoo.", "oooyyyoo", "ooyyyyoo", ".oyyyyo."],
    clock: ["..yyyy..", ".ywwwwy.", "ywwkwwwy", "ywwkwwwy", "ywwkkkwy", "ywwwwwwy", ".ywwwwy.", "..yyyy.."],
    trophy: ["yyyyyyyy", "yYyyyyYy", ".yyyyyy.", "..yyyy..", "...yy...", "...yy...", "..yyyy..", ".YYYYYY."],
    chat: [".wwwwww.", "wwwwwwww", "wnwnwnww", "wwwwwwww", ".wwwwww.", "..ww....", ".w......", "........"],
    book: [".bbbbbb.", "bwwwwwwb", "bwnnnnwb", "bwwwwwwb", "bwnnnwwb", "bwwwwwwb", "bbbbbbbb", ".dddddd."],
    map: ["yyyyyyyy", "yGgggBBy", "ygGggBBy", "yggrgBgy", "yggggggy", "yBBgggGy", "yBBggGgy", "yyyyyyyy"],
    users: [".bbb....", ".www.dd.", ".www.dww", "..w..dww", ".ggg..w.", "gggggBB.", "gggBBBBB", "gggBBBBB"],
    crown: ["........", "y..y...y", "yy.yy.yy", "yyyyyyyy", "yryycyyy", "yyyyyyyy", "YYYYYYYY", "........"],
    bolt: ["....yy..", "...yy...", "..yy....", ".yyyyyy.", "....yy..", "...yy...", "..yy....", ".y......"],
    globe: ["..BBBB..", ".BgBBgB.", "BggBBBgB", "BgggBBBB", "BBggBgBB", "BBBBggBB", ".BBBBgB.", "..BBBB.."],
    calendar: [".k....k.", "rrrrrrrr", "rrrrrrrr", "wwwwwwww", "wkwkwkww", "wwwwwwww", "wkwkwkww", "wwwwwwww"],
    gift: [".r..r...", "..rr....", "BBBrrBBB", "BBBrrBBB", "DDDrrDDD", "BBBrrBBB", "BBBrrBBB", "........"],
    leaf: ["......gg", "....gggg", "..gggGgg", ".ggGGggg", ".gGggggg", "gGgggggg", "Gggggg..", "G......."],
    potion: ["...bb...", "...ww...", "..w..w..", ".wppppw.", "wpppwppw", "wppppppw", "wPppppPw", ".wwwwww."],
    music: ["...kkkkk", "...k...k", "...k...k", "...k...k", ".kkk.kkk", "kkkkkkkk", "kkk.kkk.", "........"],
    camera: ["..nnn...", "nnnnnnnn", "nwwnnnnn", "nnnwwnnn", "nnwBBwnn", "nnwBBwnn", "nnnwwnnn", "nnnnnnnn"],
    rocket: ["......ww", ".....wBw", "....wBw.", ".r.wBw..", "..wBw...", ".rwwr...", "oor.r...", "oo......"],
    pc: ["nnnnnnnn", "nBBBBBBn", "nBDBBBBn", "nBBBBBBn", "nnnnnnnn", "...nn...", "..nnnn..", "........"],
    phone: [".nnnnn..", ".nBBBn..", ".nBDBn..", ".nBBBn..", ".nBBBn..", ".nBBBn..", ".nnwnn..", "........"],
    tablet: ["nnnnnnnn", "nBBBBBBn", "nBDBBBBn", "nBBBBBBn", "nBBBBBBn", "nBBBBBBn", "nnnnwnnn", "........"],
    console: ["........", ".nnnnnn.", "nnwnnnrn", "nwwwnBng", "nnwnnnyn", "nnnnnnnn", "nn....nn", "........"],
    check: ["........", ".......g", "......gg", "g....gg.", "gg..gg..", ".gggg...", "..gg....", "........"],
    copy: ["..wwwww.", "..w...w.", "www...w.", "w.w...w.", "w.wwwww.", "w...w...", "wwwww...", "........"],
    menu: ["........", "wwwwwwww", "........", "wwwwwwww", "........", "wwwwwwww", "........", "........"],
    close: ["ww....ww", ".ww..ww.", "..wwww..", "...ww...", "..wwww..", ".ww..ww.", "ww....ww", "........"],
    arrow: ["...w....", "...ww...", "wwwwww..", "wwwwwww.", "wwwwww..", "...ww...", "...w....", "........"],
    down: ["........", "w......w", "ww....ww", ".ww..ww.", "..wwww..", "...ww...", "........", "........"],
    play: [".w......", ".www....", ".wwwww..", ".wwwwwww", ".wwwww..", ".www....", ".w......", "........"],
    discord: ["........", ".ww..ww.", "wwwwwwww", "wwxwwxww", "wwxwwxww", "wwwwwwww", ".ww..ww.", "........"],
    youtube: ["........", ".rrrrrr.", "rrrwrrrr", "rrrwwrrr", "rrrwrrrr", ".rrrrrr.", "........", "........"],
    sun: ["...y....", ".y.y.y..", "..yyy...", "yyyyyyy.", "..yyy...", ".y.y.y..", "...y....", "........"],
    moon: ["..wwww..", ".wwssww.", "wwwwwsww", "wswwwwww", "wwwwswww", "wwwwwwsw", ".wwswww.", "..wwww.."],
    rain: [".nnnnn..", "nnnnnnn.", "nnnnnnnn", "........", ".B..B...", "...B..B.", ".B..B...", "........"],
    cloud: ["........", "..www...", ".wwwww..", "wwwwwwww", "wwwwwwww", ".wwwwww.", "........", "........"],
    signal: ["......g.", "......g.", "....g.g.", "....g.g.", "..g.g.g.", "..g.g.g.", "g.g.g.g.", "........"],
    external: ["....wwww", "......ww", ".....w.w", "....w..w", "wwww....", "w..w....", "w..w....", "wwww...."]
  };
  var BRAND = { tiktok: ["#111", "T"], instagram: ["#d62976", "I"], twitch: ["#9146ff", "T"], x: ["#000", "X"], website: ["#2563eb", "W"], store: ["#16a34a", "S"] };
  function icon(name, cls) {
    var rows = ICONS[name] || ICONS.star;
    var svg = el("svg:svg", "mc-icon" + (cls ? " " + cls : ""));
    attr(svg, { viewBox: "0 0 8 8", "aria-hidden": "true", "shape-rendering": "crispEdges" });
    rows.forEach(function (row, y) {
      var x = 0;
      while (x < row.length) {
        var ch = row.charAt(x);
        if (ch === "." || ch === " ") { x++; continue; }
        var start = x; while (x < row.length && row.charAt(x) === ch) x++;
        var r = el("svg:rect"); attr(r, { x: start, y: y, width: x - start, height: 1, fill: PAL[ch] || "#fff" }); svg.appendChild(r);
      }
    });
    return svg;
  }
  function brandIcon(type) {
    if (type === "discord") return icon("discord");
    if (type === "youtube") return icon("youtube");
    var b = BRAND[type] || BRAND.website;
    var svg = el("svg:svg", "mc-icon"); attr(svg, { viewBox: "0 0 9 9", "aria-hidden": "true", "shape-rendering": "crispEdges" });
    var bg = el("svg:rect"); attr(bg, { x: 0, y: 0, width: 9, height: 9, fill: b[0] }); svg.appendChild(bg);
    pixelText(svg, b[1], 2, 1, "#fff");
    return svg;
  }

  var FONT = {
    A: "01110100011000111111100011000110001", B: "11110100011000111110100011000111110", C: "01110100011000010000100001000101110",
    D: "11110100011000110001100011000111110", E: "11111100001000011110100001000011111", F: "11111100001000011110100001000010000",
    G: "01110100011000010111100011000101111", H: "10001100011000111111100011000110001", I: "01110001000010000100001000010001110",
    J: "00111000100001000010000101001001100", K: "10001100101010011000101001001010001", L: "10000100001000010000100001000011111",
    M: "10001110111010110101100011000110001", N: "10001110011010110011100011000110001", O: "01110100011000110001100011000101110",
    P: "11110100011000111110100001000010000", Q: "01110100011000110001101011001001101", R: "11110100011000111110101001001010001",
    S: "01111100001000001110000010000111110", T: "11111001000010000100001000010000100", U: "10001100011000110001100011000101110",
    V: "10001100011000110001100010101000100", W: "10001100011000110101101011010101010", X: "10001100010101000100010101000110001",
    Y: "10001100010101000100001000010000100", Z: "11111000010001000100010001000011111",
    "0": "01110100011001110101110011000101110", "1": "00100011000010000100001000010001110", "2": "01110100010000100010001000100011111",
    "3": "11110000010000101110000010000111110", "4": "00010001100101010010111110001000010", "5": "11111100001111000001000011000101110",
    "6": "00110010001000011110100011000101110", "7": "11111000010001000100010000100001000", "8": "01110100011000101110100011000101110",
    "9": "01110100011000101111000010001001100", "Ä": "01010000000111010001111111000110001", "Ö": "01010000000111010001100011000101110",
    "Ü": "01010000001000110001100011000101110", "?": "01110100010000100010001000000000100", "&": "01100100101010001000101011001001101",
    "+": "00000001000010011111001000010000000", "/": "00001000100001000100010001000010000", "#": "01010111110101001010010101111101010",
    "-": "00000000000000011111000000000000000"
  };
  var NARROW = { ".": ["0", "0", "0", "0", "0", "0", "1"], ",": ["00", "00", "00", "00", "00", "01", "10"], "!": ["1", "1", "1", "1", "1", "0", "1"],
    ":": ["0", "1", "0", "0", "0", "1", "0"], "'": ["1", "1", "0", "0", "0", "0", "0"], "(": ["01", "10", "10", "10", "10", "10", "01"], ")": ["10", "01", "01", "01", "01", "01", "10"] };
  function glyph(ch) {
    if (FONT[ch]) { var s = FONT[ch], rows = []; for (var i = 0; i < 7; i++) rows.push(s.substr(i * 5, 5)); return rows; }
    if (NARROW[ch]) return NARROW[ch];
    if (ch === " ") return ["000", "000", "000", "000", "000", "000", "000"];
    return null;
  }
  function pixelable(text) { var up = String(text).toUpperCase().replace(/ß/g, "SS"); for (var i = 0; i < up.length; i++) if (!glyph(up.charAt(i))) return false; return up.length > 0 && up.length <= 40; }
  function pixelText(svg, text, ox, oy, color) {
    var up = String(text).toUpperCase().replace(/ß/g, "SS"), x = ox;
    for (var i = 0; i < up.length; i++) {
      var g = glyph(up.charAt(i)); if (!g) continue;
      for (var y = 0; y < 7; y++) for (var c = 0; c < g[y].length; c++) if (g[y].charAt(c) === "1") { var r = el("svg:rect"); attr(r, { x: x + c, y: oy + y, width: 1, height: 1, fill: color }); svg.appendChild(r); }
      x += g[0].length + 1;
    }
    return x - ox - 1;
  }
  /** Big pixel headline: one line per word group, shadow layer, accent shine on the top row. */
  function pixelTitle(text) {
    var words = String(text).toUpperCase().replace(/ß/g, "SS").split(/\s+/), lines = [], cur = "";
    words.forEach(function (w) { if ((cur + " " + w).trim().length > 14 && cur) { lines.push(cur); cur = w; } else cur = (cur + " " + w).trim(); });
    if (cur) lines.push(cur);
    var widths = lines.map(function (l) { var w = 0; for (var i = 0; i < l.length; i++) { var g = glyph(l.charAt(i)); w += (g ? g[0].length : 3) + 1; } return w - 1; });
    var maxW = Math.max.apply(null, widths), H = lines.length * 9 - 2;
    var svg = el("svg:svg", "pixel-title"); attr(svg, { viewBox: "-1 -1 " + (maxW + 3) + " " + (H + 3), role: "img", "aria-label": text, "shape-rendering": "crispEdges" });
    var shade = el("svg:g", "shade"), face = el("svg:g", "face"), shine = el("svg:g", "shine");
    lines.forEach(function (line, li) {
      var x = Math.round((maxW - widths[li]) / 2), y0 = li * 9;
      for (var i = 0; i < line.length; i++) {
        var g = glyph(line.charAt(i)); if (!g) { x += 4; continue; }
        for (var y = 0; y < 7; y++) for (var c = 0; c < g[y].length; c++) if (g[y].charAt(c) === "1") {
          var s = el("svg:rect"); attr(s, { x: x + c + .5, y: y0 + y + .5, width: 1, height: 1 }); shade.appendChild(s);
          var f = el("svg:rect"); attr(f, { x: x + c, y: y0 + y, width: 1, height: 1 }); (y === 0 ? shine : face).appendChild(f);
        }
        x += g[0].length + 1;
      }
    });
    svg.appendChild(shade); svg.appendChild(face); svg.appendChild(shine);
    return svg;
  }

  // Seeded random + procedural block textures (no external images needed).
  function rng(seed) { var s = seed >>> 0 || 1; return function () { s ^= s << 13; s >>>= 0; s ^= s >> 17; s ^= s << 5; s >>>= 0; return s / 4294967296; }; }
  function hash(str) { var h = 2166136261; for (var i = 0; i < str.length; i++) { h ^= str.charCodeAt(i); h = Math.imul(h, 16777619); } return h >>> 0; }
  function shade(hex, amt) { var n = parseInt(hex.slice(1), 16), r = (n >> 16) & 255, g = (n >> 8) & 255, b = n & 255; r = Math.max(0, Math.min(255, r + amt)); g = Math.max(0, Math.min(255, g + amt)); b = Math.max(0, Math.min(255, b + amt)); return "rgb(" + r + "," + g + "," + b + ")"; }
  function texture(kind, seed) {
    var c = document.createElement("canvas"); c.width = 16; c.height = 16;
    var g = c.getContext("2d"); if (!g) return "";
    var r = rng(seed || 7);
    for (var y = 0; y < 16; y++) for (var x = 0; x < 16; x++) {
      var v = r(), col;
      if (kind === "dirt") col = shade("#7a5230", Math.round((v - .5) * 46));
      else if (kind === "stone") col = shade("#7d7d7d", Math.round((v - .5) * 40));
      else if (kind === "noise") col = "rgba(255,255,255," + (v > .93 ? .05 : v < .06 ? .0 : .012) + ")";
      else {
        var top = y < 3 || (y === 3 && v > .35) || (y === 4 && v > .7);
        col = top ? shade("#5fbf3b", Math.round((v - .5) * 40)) : shade("#7a5230", Math.round((r() - .5) * 46));
      }
      g.fillStyle = col; g.fillRect(x, y, 1, 1);
    }
    try { return "url(" + c.toDataURL("image/png") + ")"; } catch (e) { return ""; }
  }

  // ------------------------------------------------------------------ hero scene: animated pixel landscape
  function Scene(canvas, mood) {
    var ctx = canvas.getContext("2d"), W = 0, H = 0, raf = 0, last = 0, t0 = performance.now(), visible = true, seed = hash(SITE.name || "simplex");
    var stars = [], clouds = [], drops = [], layers = [];
    function resize() {
      var rect = canvas.getBoundingClientRect(), scale = rect.width > 1400 ? 4 : rect.width > 700 ? 3 : 2;
      W = Math.max(120, Math.round(rect.width / scale)); H = Math.max(80, Math.round(rect.height / scale));
      canvas.width = W; canvas.height = H; build();
    }
    function build() {
      var r = rng(seed);
      stars = []; for (var i = 0; i < W * H / 90; i++) stars.push([r() * W, r() * H * .62, r() * 6.28, r() > .9 ? 2 : 1]);
      clouds = []; for (var j = 0; j < Math.max(4, W / 55); j++) clouds.push([r() * W * 1.4, 6 + r() * H * .28, 14 + r() * 26, 4 + Math.floor(r() * 4), .25 + r() * .5]);
      drops = []; for (var k = 0; k < W * .8; k++) drops.push([r() * W, r() * H, .6 + r() * .6]);
      layers = [terrain(r, .52, 7, 1), terrain(r, .62, 5, 2), terrain(r, .74, 4, 3)];
    }
    function terrain(r, base, block, depth) {
      var cols = Math.ceil(W * 3 / block) + 4, heights = [], h = 0, trees = [];
      var a = r() * 10, b = r() * 10;
      for (var i = 0; i < cols; i++) {
        h = Math.sin(i * .09 + a) * 2.4 + Math.sin(i * .031 + b) * 3.6 + Math.sin(i * .21) * .9;
        heights.push(Math.round(h));
        if (depth === 3 && r() > .9 && i > 2) trees.push(i);
      }
      return { base: base, block: block, depth: depth, heights: heights, trees: trees, speed: depth * .9 };
    }
    function phase() {
      if (mood === "nether" || mood === "end" || mood === "night" || mood === "day" || mood === "sunset") return { kind: mood, f: mood === "night" ? .75 : mood === "sunset" ? .5 : .25 };
      var hour;
      if (mood === "server" && live && live.world) {
        var ticks = (live.world.time + 6000) % 24000; hour = ticks / 1000;
      } else { var d = new Date(); hour = d.getHours() + d.getMinutes() / 60; }
      var kind = hour >= 7 && hour < 17.5 ? "day" : hour >= 17.5 && hour < 20 ? "sunset" : hour >= 5 && hour < 7 ? "dawn" : "night";
      return { kind: kind, f: hour / 24 };
    }
    var SKY = {
      day: ["#6fb4ff", "#a7d4ff", "#cfe8ff"], dawn: ["#3b4a8f", "#e88a6d", "#ffd0a0"], sunset: ["#2b3a7a", "#c75b6b", "#ffb36b"],
      night: ["#040714", "#0b1330", "#1a2350"], nether: ["#1a0505", "#4a0d0d", "#8a2a12"], end: ["#05030c", "#140a26", "#26143d"]
    };
    var GROUND = {
      day: [["#7fa6d9", "#6f95c9"], ["#4f9a3c", "#3d7f2f"], ["#5fbf3b", "#7a5230"]],
      dawn: [["#6a6fa8", "#5b5f96"], ["#3f7a3a", "#33662f"], ["#4f9a33", "#6a4728"]],
      sunset: [["#6b5a8f", "#5a4c7c"], ["#3c6b37", "#30572c"], ["#4b8f31", "#5e3e22"]],
      night: [["#1c2647", "#18203d"], ["#16351f", "#122b19"], ["#1f4a1a", "#2c1d10"]],
      nether: [["#3a0d0d", "#300b0b"], ["#5e1414", "#4a1010"], ["#8a2020", "#5a1212"]],
      end: [["#2a2140", "#221a36"], ["#bfbf86", "#9e9e6c"], ["#e6e6a8", "#c2c28a"]]
    };
    function draw(now) {
      var p = phase(), kind = p.kind, time = (now - t0) / 1000, storm = mood === "server" && live && live.world && live.world.storm;
      var sky = SKY[kind] || SKY.day, grd = ctx.createLinearGradient(0, 0, 0, H);
      grd.addColorStop(0, sky[0]); grd.addColorStop(.6, sky[1]); grd.addColorStop(1, sky[2]);
      ctx.fillStyle = grd; ctx.fillRect(0, 0, W, H);
      if (storm) { ctx.fillStyle = "rgba(40,48,60,.55)"; ctx.fillRect(0, 0, W, H); }
      // stars
      if (kind === "night" || kind === "end" || kind === "dawn") {
        stars.forEach(function (s) { var a = .35 + .65 * Math.abs(Math.sin(s[2] + time * .8)); ctx.fillStyle = kind === "end" ? "rgba(200,170,255," + a + ")" : "rgba(255,255,255," + a * (kind === "dawn" ? .4 : 1) + ")"; ctx.fillRect(Math.round(s[0]), Math.round(s[1]), s[3], s[3]); });
      }
      // sun / moon
      if (kind !== "nether" && kind !== "end") {
        var sz = Math.max(8, Math.round(H * .12)), sx = Math.round(W * (kind === "day" ? .78 : kind === "sunset" ? .86 : kind === "dawn" ? .14 : .2)), sy = Math.round(H * (kind === "day" ? .16 : kind === "night" ? .14 : .42));
        if (kind === "night") { ctx.fillStyle = "#e8ecf5"; ctx.fillRect(sx, sy, sz, sz); ctx.fillStyle = "#c6ccd8"; ctx.fillRect(sx + Math.round(sz * .2), sy + Math.round(sz * .25), Math.round(sz * .25), Math.round(sz * .25)); ctx.fillRect(sx + Math.round(sz * .6), sy + Math.round(sz * .55), Math.round(sz * .2), Math.round(sz * .2)); }
        else if (!storm) { ctx.fillStyle = kind === "day" ? "rgba(255,240,150,.35)" : "rgba(255,170,90,.35)"; ctx.fillRect(sx - 3, sy - 3, sz + 6, sz + 6); ctx.fillStyle = kind === "day" ? "#fff6a8" : "#ffc16b"; ctx.fillRect(sx, sy, sz, sz); }
      } else if (kind === "end") {
        ctx.fillStyle = "rgba(180,120,255,.12)"; for (var e = 0; e < 3; e++) ctx.fillRect(0, Math.round(H * (.2 + e * .12)), W, 2);
      }
      // clouds
      if (kind !== "nether" && kind !== "end") clouds.forEach(function (c) {
        var x = ((c[0] - time * c[4] * 6) % (W * 1.4) + W * 1.4) % (W * 1.4) - W * .2, w = c[2], hh = c[3];
        ctx.fillStyle = kind === "night" ? "rgba(180,190,220,.18)" : storm ? "rgba(90,96,108,.85)" : "rgba(255,255,255,.85)";
        ctx.fillRect(Math.round(x), Math.round(c[1]), Math.round(w), hh);
        ctx.fillRect(Math.round(x + w * .2), Math.round(c[1] - hh / 2), Math.round(w * .5), Math.ceil(hh / 2));
      });
      // terrain layers (parallax)
      var colors = GROUND[kind] || GROUND.day;
      layers.forEach(function (L, li) {
        var b = L.block, off = reduced ? 0 : (time * L.speed) % b, shift = reduced ? 0 : Math.floor(time * L.speed / b), cols = Math.ceil(W / b) + 2;
        var top = colors[li][0], fill = colors[li][1];
        for (var i = 0; i < cols; i++) {
          var idx = (i + shift) % L.heights.length, hgt = L.heights[idx];
          var x = Math.round(i * b - off), y = Math.round(H * L.base + hgt * b * .55);
          ctx.fillStyle = fill; ctx.fillRect(x, y, b, H - y);
          ctx.fillStyle = top; ctx.fillRect(x, y, b, Math.max(1, Math.round(b * (li === 2 ? .45 : 1))));
          if (li === 2) {
            // dirt speckles + stone band for the front layer
            ctx.fillStyle = "rgba(0,0,0,.12)"; if ((idx * 7) % 3 === 0) ctx.fillRect(x + 1, y + b, 1, 1);
            ctx.fillStyle = kind === "nether" ? "#3d0b0b" : kind === "end" ? "#a8a874" : "rgba(90,90,90,.85)"; ctx.fillRect(x, y + b * 3, b, H);
            if (kind === "nether" && idx % 11 === 0) { ctx.fillStyle = "#ff7a1a"; ctx.fillRect(x, y + b * 3, b, b); }
            if (L.trees.indexOf(idx) >= 0 && kind !== "nether" && kind !== "end") {
              ctx.fillStyle = "#6b4a26"; ctx.fillRect(x + 1, y - b * 3, Math.max(1, b - 2), b * 3);
              ctx.fillStyle = kind === "night" ? "#163a17" : "#2f8f2f"; ctx.fillRect(x - b, y - b * 5, b * 3, b * 2); ctx.fillRect(x, y - b * 6, b, b);
            }
            if (kind === "end" && idx % 17 === 0) { ctx.fillStyle = "#1b1029"; ctx.fillRect(x, y - b * 8, b * 2, b * 8); }
          }
        }
        if (li === 0 && kind !== "nether") { ctx.fillStyle = "rgba(255,255,255,.06)"; ctx.fillRect(0, Math.round(H * L.base), W, H); }
      });
      // weather & particles
      if (storm) { ctx.fillStyle = "rgba(170,200,255,.55)"; drops.forEach(function (d) { var y = (d[1] + time * 90 * d[2]) % H, x = (d[0] - time * 10) % W; ctx.fillRect(Math.round((x + W) % W), Math.round(y), 1, 3); }); }
      if (kind === "nether") { drops.forEach(function (d, i) { if (i % 3) return; var y = (d[1] + time * 6 * d[2]) % H; ctx.fillStyle = i % 2 ? "rgba(255,140,40,.6)" : "rgba(80,80,80,.6)"; ctx.fillRect(Math.round(d[0]), Math.round(y), 1, 1); }); }
      if (mood === "server" && live && live.world && live.world.thunder && Math.sin(time * 1.7) > .995) { ctx.fillStyle = "rgba(255,255,255,.5)"; ctx.fillRect(0, 0, W, H); }
    }
    function loop(now) {
      raf = 0;
      if (!visible || document.hidden) return;
      if (now - last > 66) { last = now; draw(now); }
      raf = requestAnimationFrame(loop);
    }
    function start() { if (!raf && !reduced) raf = requestAnimationFrame(loop); }
    resize(); draw(performance.now());
    var ro = window.ResizeObserver ? new ResizeObserver(function () { resize(); draw(performance.now()); }) : null; if (ro) ro.observe(canvas);
    var io = window.IntersectionObserver ? new IntersectionObserver(function (es) { visible = es[0].isIntersecting; if (visible) start(); }) : null; if (io) io.observe(canvas);
    document.addEventListener("visibilitychange", start);
    start();
    return { destroy: function () { if (raf) cancelAnimationFrame(raf); raf = 0; if (ro) ro.disconnect(); if (io) io.disconnect(); document.removeEventListener("visibilitychange", start); }, redraw: function () { draw(performance.now()); } };
  }

  // ------------------------------------------------------------------ heads
  function headImg(uuid, name, cls) {
    var i = el("img", cls); attr(i, { alt: name || "", loading: "lazy", decoding: "async", width: 64, height: 64 });
    var fallback = fakeHead(name || uuid || "?");
    var src = uuid ? (PREVIEW ? HEADS[uuid] : "/api/head/" + uuid + ".png") : null;
    if (src) { i.src = src; on(i, "error", function () { i.src = fallback; }); } else i.src = fallback;
    return i;
  }
  var headCache = {};
  function fakeHead(name) {
    if (headCache[name]) return headCache[name];
    var c = document.createElement("canvas"); c.width = 8; c.height = 8; var g = c.getContext("2d"); if (!g) return "";
    var r = rng(hash(name)), skin = ["#c58c5c", "#e0ac69", "#8d5524", "#f1c27d", "#a26b4a"][Math.floor(r() * 5)], hair = ["#3b2414", "#1d1d1d", "#a0662f", "#e5c07b", "#6d3b8e", "#2b5d8a"][Math.floor(r() * 6)];
    var eye = ["#3a6fd8", "#3d8f3d", "#5a3a1e", "#7a7a7a"][Math.floor(r() * 4)];
    g.fillStyle = skin; g.fillRect(0, 0, 8, 8);
    g.fillStyle = hair; g.fillRect(0, 0, 8, 2); g.fillRect(0, 2, 1, 2); g.fillRect(7, 2, 1, 2); if (r() > .5) g.fillRect(1, 2, 2, 1);
    g.fillStyle = "#fff"; g.fillRect(1, 4, 2, 1); g.fillRect(5, 4, 2, 1);
    g.fillStyle = eye; g.fillRect(2, 4, 1, 1); g.fillRect(5, 4, 1, 1);
    g.fillStyle = shade(skin, -40); g.fillRect(3, 5, 2, 1);
    g.fillStyle = "#6b3a2a"; g.fillRect(2, 6, 4, 1);
    try { headCache[name] = c.toDataURL("image/png"); } catch (e) { headCache[name] = ""; }
    return headCache[name];
  }

  // ------------------------------------------------------------------ live data
  function fetchLive() {
    if (PREVIEW) return;
    var ctrl = window.AbortController ? new AbortController() : null, timer = setTimeout(function () { if (ctrl) ctrl.abort(); }, 8000);
    fetch("/api/live", { cache: "no-store", signal: ctrl ? ctrl.signal : undefined }).then(function (r) { if (!r.ok) throw new Error(r.status); return r.json(); })
      .then(function (data) { clearTimeout(timer); live = data; liveFailures = 0; notify(); })
      .catch(function () { clearTimeout(timer); liveFailures++; if (liveFailures >= 2) notify(); });
  }
  function state() {
    if (!live) return PREVIEW ? "online" : "loading";
    if (liveFailures >= 2) return "offline";
    if (!PREVIEW && live.at && Date.now() - live.at > 45000) return "lagging";
    return "online";
  }
  function notify() { binders.forEach(function (fn) { try { fn(live); } catch (e) { /* keep others running */ } }); }
  function bind(fn) { binders.push(fn); if (live) { try { fn(live); } catch (e) { } } }

  // ------------------------------------------------------------------ copy & feedback
  var toastEl;
  function toast(text) {
    if (!toastEl) { toastEl = el("div", "toast"); attr(toastEl, { role: "status", "aria-live": "polite" }); document.body.appendChild(toastEl); }
    clear(toastEl); toastEl.appendChild(icon("check")); toastEl.appendChild(document.createTextNode(text));
    toastEl.classList.add("show"); clearTimeout(toastEl._t); toastEl._t = setTimeout(function () { toastEl.classList.remove("show"); }, 1800);
  }
  function orbs(x, y) {
    if (reduced) return;
    for (var i = 0; i < 14; i++) (function (i) {
      var o = el("div", "orb"), a = (i / 14) * Math.PI * 2, d = 40 + Math.random() * 50;
      o.style.left = x + "px"; o.style.top = y + "px"; document.body.appendChild(o);
      var anim = o.animate ? o.animate([{ transform: "translate(0,0) scale(1)", opacity: 1 }, { transform: "translate(" + Math.cos(a) * d + "px," + (Math.sin(a) * d - 30) + "px) scale(.4)", opacity: 0 }], { duration: 700 + Math.random() * 300, easing: "cubic-bezier(.2,.8,.2,1)" }) : null;
      setTimeout(function () { o.remove(); }, anim ? 1000 : 10);
    })(i);
  }
  function copy(text, ev) {
    function done() { toast(t("copied")); if (ev) orbs(ev.clientX || window.innerWidth / 2, ev.clientY || window.innerHeight / 2); }
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).then(done, fallback); else fallback();
    function fallback() { var ta = el("textarea"); ta.value = text; ta.setAttribute("readonly", ""); ta.style.position = "fixed"; ta.style.opacity = "0"; document.body.appendChild(ta); ta.select(); try { document.execCommand("copy"); } catch (e) { } ta.remove(); done(); }
  }
  function addressChip(label, value) {
    var b = el("button", "address"); attr(b, { type: "button", title: t("copy") + ": " + value });
    b.appendChild(el("span", "label", label)); b.appendChild(el("span", "value", value));
    var c = el("span", "copy"); c.appendChild(icon("copy")); b.appendChild(c);
    on(b, "click", function (ev) { copy(value, ev); b.classList.add("copied"); setTimeout(function () { b.classList.remove("copied"); }, 1200); });
    return b;
  }

  // ------------------------------------------------------------------ small widgets
  function heartsFor(tps) {
    var wrap = el("div", "hearts"), value = Math.max(0, Math.min(20, tps || 0));
    for (var i = 0; i < 10; i++) {
      var hp = value - i * 2, kind = hp >= 2 ? "full" : hp >= 1 ? "half" : "empty";
      var s = el("svg:svg"); attr(s, { viewBox: "0 0 9 9", "aria-hidden": "true" });
      var rows = ["..kk.kk..", ".kRRkRRk.", "kRwrRrrRk", "kRrrrrrRk", "kRrrrrrRk", ".kRrrrRk.", "..kRrRk..", "...kRk...", "....k...."];
      rows.forEach(function (row, y) {
        for (var x = 0; x < row.length; x++) {
          var ch = row.charAt(x); if (ch === ".") continue;
          var fill = ch === "k" ? "#1a0000" : kind === "empty" ? "#3a1a1a" : kind === "half" && x > 4 ? "#3a1a1a" : ch === "w" ? "#ffd6d6" : ch === "R" ? "#a81c1c" : "#e8312b";
          var r = el("svg:rect"); attr(r, { x: x, y: y, width: 1, height: 1, fill: fill }); s.appendChild(r);
        }
      });
      wrap.appendChild(s);
    }
    attr(wrap, { role: "img", "aria-label": (Math.round(value * 10) / 10) + " TPS" });
    if (value >= 19) wrap.classList.add("beat");
    return wrap;
  }
  function xpBar(value, max) {
    var bar = el("div", "xp"), fill = el("i"); bar.appendChild(fill);
    fill.style.width = "calc(" + (max > 0 ? Math.min(100, value / max * 100) : 0) + "% - 4px)";
    return bar;
  }
  function deviceIcon(system) {
    var s = String(system || "");
    if (s === "Java") return icon("pc");
    if (s === "iOS" || s === "Android" || s === "Fire OS") return icon("phone");
    if (s === "Xbox" || s === "PlayStation" || s === "Switch") return icon("console");
    if (s === "Windows" || s === "macOS" || s === "Linux") return icon("pc");
    return icon("tablet");
  }
  var DEVICE_COLORS = { Java: "#ff8c1a", iOS: "#e5e7eb", Android: "#62d65b", Windows: "#4c9dff", Xbox: "#22c55e", PlayStation: "#3b82f6", Switch: "#ef4444", "Fire OS": "#f59e0b", macOS: "#a3a3a3", Bedrock: "#8fc2ff" };
  function countUp(node, value, suffix) {
    var target = Number(value) || 0;
    if (reduced || PREVIEW || node._shown === target) { node.textContent = nf(target) + (suffix || ""); node._shown = target; return; }
    var from = node._shown || 0, start = performance.now(), dur = 900; node._shown = target;
    (function step(now) { var p = Math.min(1, (now - start) / dur), e = 1 - Math.pow(1 - p, 3); node.textContent = nf(Math.round(from + (target - from) * e)) + (suffix || ""); if (p < 1) requestAnimationFrame(step); })(start);
  }
  function sectionHead(title, sub) {
    var title_ = tx(title); if (!title_ && !sub) return null;
    var wrap = el("div"); if (title_) { var h = el("div", "section-head"); h.appendChild(el("h2", "section-title", title_)); wrap.appendChild(h); }
    if (sub) wrap.appendChild(md(sub, "prose section-sub"));
    return wrap;
  }
  function stat(k, iconName) { var c = el("div", "card stat"); var kk = el("div", "k"); if (iconName) kk.appendChild(icon(iconName)); kk.appendChild(document.createTextNode(k)); c.appendChild(kk); var v = el("div", "v"); c.appendChild(v); var d = el("div", "d"); c.appendChild(d); return { card: c, v: v, d: d, k: kk }; }

  // ------------------------------------------------------------------ blocks
  var R = {};
  R.hero = function (b) {
    var section = el("section", "hero " + (b.height || "tall")), container = el("div", "container");
    var image = img(b.image, "hero-img", "");
    if (image) { section.classList.add("has-img"); section.appendChild(image); }
    else { var canvas = el("canvas", "scene"); attr(canvas, { "aria-hidden": "true" }); section.appendChild(canvas); setTimeout(function () { if (canvas.isConnected) scenes.push(Scene(canvas, SITE.mood || "auto")); }, 0); }
    var logo = img(SITE.logo, "hero-logo", SITE.name); if (logo) { logo.removeAttribute("loading"); container.appendChild(logo); }
    var tag = tx(SITE.tagline); if (tag) container.appendChild(el("div", "hero-tagline", tag));
    var title = tx(b.title) || SITE.name || "";
    if (b.pixelTitle && pixelable(title)) { var h1 = el("h1", "sr-only", title); container.appendChild(h1); container.appendChild(pixelTitle(title)); }
    else container.appendChild(el("h1", "hero-title", title));
    var sub = tx(b.subtitle); if (sub) container.appendChild(add(el("p", "hero-sub"), sub));
    if (b.showStatus) {
      var st = el("div", "hero-status"), dot = el("span", "live-dot"), label = el("span"), sep = el("span", "sep"), count = el("span", "count"), plabel = el("span", "muted");
      add(st, [dot, label, sep, count, plabel]); container.appendChild(st);
      bind(function () {
        var s = state(), p = live && live.players ? live.players : { online: 0, max: 0 };
        dot.className = "live-dot " + (s === "online" ? "on" : s === "offline" ? "off" : "warn");
        label.textContent = s === "offline" ? t("reach") : s === "lagging" ? t("lagging") : t("serverOnline");
        count.textContent = s === "offline" ? "–" : nf(p.online || 0) + (p.max ? " / " + nf(p.max) : "");
        plabel.textContent = t("players");
        if (live && live.event) label.textContent = t("serverOnline") + " · " + t("eventRunning");
      });
      if (!live && !PREVIEW) { label.textContent = "…"; dot.className = "live-dot"; }
    }
    var actions = el("div", "hero-actions");
    if (b.showAddress && SITE.address) actions.appendChild(addressChip("Java", SITE.address));
    var bt = tx(b.buttonText); if (bt && b.buttonUrl) { var a = link(b.buttonUrl, "btn", [document.createTextNode(bt), icon("arrow")]); actions.appendChild(a); }
    if (SITE.discord) { var d = link(SITE.discord, "btn discord", [icon("discord"), document.createTextNode(t("discord"))]); actions.appendChild(d); }
    if (actions.firstChild) container.appendChild(actions);
    if (b.showAddress && SITE.bedrockAddress) { var bed = el("div", "small muted"); bed.textContent = "Bedrock: " + SITE.bedrockAddress + (SITE.bedrockPort ? " · " + t("port") + " " + SITE.bedrockPort : ""); container.appendChild(bed); }
    section.appendChild(container);
    if ((b.height || "tall") !== "normal") { var hint = el("div", "scroll-hint"); hint.appendChild(icon("down")); attr(hint, { "aria-hidden": "true" }); section.appendChild(hint); }
    return section;
  };
  R.status = function (b) {
    var wrap = el("div", "container"); var head = sectionHead(b.title); if (head) wrap.appendChild(head);
    var grid = el("div", "status-grid"); wrap.appendChild(grid);
    var s1 = stat(t("liveData"), "signal"); s1.card.classList.add("wide"); var big = el("div", "big-state"); big.appendChild(el("span", "block-dot")); var bigLabel = el("span", "v"); big.appendChild(bigLabel); s1.v.replaceWith(big); grid.appendChild(s1.card);
    var s2 = stat(t("playersOnline"), "users"); s2.card.classList.add("wide"); var xpWrap = el("div"); s2.card.insertBefore(xpWrap, s2.d); grid.appendChild(s2.card);
    var s3 = b.showPerformance ? stat(t("performance"), "heart") : null; var heartsWrap = el("div"); if (s3) { s3.v.replaceWith(heartsWrap); grid.appendChild(s3.card); }
    var s4 = b.showVersion ? stat(t("version"), "book") : null; if (s4) grid.appendChild(s4.card);
    var s5 = b.showVersion ? stat(t("uptime"), "clock") : null; if (s5) grid.appendChild(s5.card);
    var s6 = live && live.world || !PREVIEW ? stat(t("day"), "sun") : null; if (s6) grid.appendChild(s6.card);
    bind(function () {
      var s = state(); big.className = "big-state" + (s === "offline" ? " off" : "");
      bigLabel.textContent = s === "offline" ? t("offline") : s === "lagging" ? t("lagging") : t("serverOnline");
      bigLabel.className = "v " + (s === "offline" ? "state-offline" : s === "lagging" ? "state-busy" : "state-online");
      var addr = SITE.address ? SITE.address : ""; s1.d.textContent = (addr ? addr + " · " : "") + (live && live.at ? t("lastUpdate") + " " + new Date(live.at).toLocaleTimeString(lang === "de" ? "de-DE" : "en-GB", { hour: "2-digit", minute: "2-digit", second: "2-digit" }) : "");
      var p = live && live.players || { online: 0, max: 0, java: 0, bedrock: 0 };
      clear(s2.v); s2.v.appendChild(document.createTextNode(nf(p.online || 0))); if (p.max) s2.v.appendChild(el("small", null, " / " + nf(p.max)));
      clear(xpWrap); xpWrap.appendChild(xpBar(p.online || 0, p.max || 1));
      s2.d.textContent = "Java " + nf(p.java || 0) + " · Bedrock " + nf(p.bedrock || 0);
      if (s3) {
        var perf = live && live.performance || { tps: 20, state: "excellent" };
        clear(heartsWrap); heartsWrap.appendChild(heartsFor(perf.tps));
        s3.d.textContent = t(perf.state || "excellent") + " · " + (perf.tps || 20).toFixed(1) + " " + t("tps") + (perf.mspt ? " · " + perf.mspt.toFixed(1) + " ms" : "");
      }
      if (s4) { s4.v.textContent = live && live.version ? live.version : "–"; s4.d.textContent = "Java & Bedrock"; }
      if (s5) { s5.v.textContent = live && live.uptime ? duration(live.uptime) : "–"; s5.d.textContent = ""; }
      if (s6 && live && live.world) {
        var ticks = (live.world.time + 6000) % 24000, hour = Math.floor(ticks / 1000), min = Math.floor((ticks % 1000) * .06);
        s6.v.textContent = nf(live.world.day || 0);
        var part = hour >= 6 && hour < 11 ? t("morning") : hour >= 11 && hour < 15 ? t("noon") : hour >= 15 && hour < 20 ? t("evening") : t("night");
        var weather = live.world.thunder ? t("weatherThunder") : live.world.storm ? t("weatherRain") : t("weatherClear");
        s6.d.textContent = part + " · " + (hour < 10 ? "0" : "") + hour + ":" + (min < 10 ? "0" : "") + min + " · " + weather;
        var ki = s6.k.querySelector("svg"); var ni = icon(live.world.storm ? "rain" : hour >= 6 && hour < 19 ? "sun" : "moon"); if (ki) ki.replaceWith(ni);
      }
    });
    return el("section", "block", wrap);
  };
  R.players = function (b) {
    var wrap = el("div", "container"); var head = sectionHead(b.title); if (head) wrap.appendChild(head);
    var devices = el("div", "devices"), bar = el("div", "device-bar"), toolbar = el("div"), grid = el("div", "players-grid"), empty = el("div", "card empty");
    var search = el("input", "search"); attr(search, { type: "search", placeholder: t("search"), "aria-label": t("search") });
    empty.appendChild(icon("leaf")); empty.appendChild(el("div", null, tx(b.emptyText) || t("nobody")));
    if (b.showDevices) { wrap.appendChild(devices); wrap.appendChild(bar); }
    toolbar.style.marginBottom = "16px"; wrap.appendChild(toolbar); wrap.appendChild(grid); wrap.appendChild(empty);
    var filter = "";
    on(search, "input", function () { filter = search.value.trim().toLowerCase(); paint(); });
    var known = {};
    function paint() {
      var p = live && live.players || { list: [], online: 0 }, list = (p.list || []).slice().sort(function (a, b) { return a.name.localeCompare(b.name); });
      if (b.showDevices && live && live.devices) {
        clear(devices); clear(bar);
        var keys = Object.keys(live.devices).sort(function (a, c) { return live.devices[c] - live.devices[a]; }), total = 0;
        keys.forEach(function (k) { total += live.devices[k]; });
        keys.forEach(function (k) {
          var chip = el("div", "device-chip"), slot = el("span", "slot dark"); slot.appendChild(deviceIcon(k)); chip.appendChild(slot);
          chip.appendChild(el("b", null, nf(live.devices[k]))); chip.appendChild(el("span", "muted", k)); devices.appendChild(chip);
          var seg = el("i"); seg.style.width = (total ? live.devices[k] / total * 100 : 0) + "%"; seg.style.background = DEVICE_COLORS[k] || "#9aa6b8"; attr(seg, { title: k + ": " + live.devices[k] }); bar.appendChild(seg);
        });
        bar.style.display = total ? "" : "none";
      }
      clear(toolbar); if (list.length > 12) toolbar.appendChild(search);
      var shown = list.filter(function (pl) { return !filter || pl.name.toLowerCase().indexOf(filter) >= 0; });
      clear(grid);
      shown.forEach(function (pl) {
        var card = el("div", "player"); card.appendChild(headImg(pl.head ? pl.uuid : null, pl.name, "head pixel-img"));
        var meta = el("div", "meta"); meta.appendChild(el("div", "pname", pl.name));
        var badges = el("div", "badges"); badges.appendChild(el("span", "chip " + pl.platform, pl.platform === "bedrock" ? "Bedrock" : "Java"));
        if (pl.device && pl.device !== "Java") { var dc = el("span", "chip"); dc.appendChild(deviceIcon(pl.device)); dc.appendChild(document.createTextNode(pl.model || pl.device)); badges.appendChild(dc); }
        meta.appendChild(badges); card.appendChild(meta);
        if (pl.signal) { var sig = el("div", "signal s" + pl.signal); for (var i = 0; i < 4; i++) sig.appendChild(el("i")); attr(sig, { title: ["", "●", "●●", "●●●", "●●●●"][pl.signal] }); card.appendChild(sig); }
        if (known[pl.uuid || pl.name]) card.style.animation = "none";
        grid.appendChild(card);
      });
      known = {}; list.forEach(function (pl) { known[pl.uuid || pl.name] = 1; });
      var none = !list.length;
      empty.style.display = none ? "" : "none"; grid.style.display = none ? "none" : "";
      if (none && p.online > 0) { clear(empty); empty.appendChild(icon("users")); empty.appendChild(el("div", null, nf(p.online) + " " + t("onlineNow"))); empty.style.display = ""; }
    }
    bind(paint);
    return el("section", "block", wrap);
  };
  R.stats = function (b) {
    var wrap = el("div", "container"); var head = sectionHead(b.title); if (head) wrap.appendChild(head);
    var counters = el("div", "counters"); wrap.appendChild(counters);
    var items = [["players", t("total"), "users"], ["newToday", t("newToday"), "star"], ["active7d", t("active"), "fire"], ["playHours", t("hours"), "clock"], ["peak", t("peak"), "trophy"]];
    if (b.founded) items.push(["founded", t("age"), "calendar"]);
    var nodes = {};
    items.forEach(function (it) { var s = stat(it[1], it[2]); s.card.classList.add("counter"); counters.appendChild(s.card); nodes[it[0]] = s; });
    var chartCard = null, chartBox, range = "24h";
    if (b.showChart) {
      chartCard = el("div", "card chart-card"); var ch = el("div", "chart-head"); ch.appendChild(el("b", null, t("history")));
      var seg = el("div", "seg"); [["24h", t("h24")], ["7d", t("d7")]].forEach(function (o) { var bt = el("button", o[0] === range ? "on" : "", o[1]); attr(bt, { type: "button" }); on(bt, "click", function () { range = o[0]; Array.prototype.forEach.call(seg.children, function (c) { c.classList.toggle("on", c === bt); }); drawChart(); }); seg.appendChild(bt); });
      ch.appendChild(seg); chartCard.appendChild(ch); chartBox = el("div", "chart"); chartCard.appendChild(chartBox); wrap.appendChild(chartCard);
    }
    function drawChart() {
      if (!chartBox) return;
      var pts = (live && live.history || []).filter(function (p) { return p[0] >= Date.now() - (range === "24h" ? 86400000 : 7 * 86400000); });
      if (live && live.players) pts = pts.concat([[live.at || Date.now(), live.players.online || 0]]);
      chartBox.parentNode.style.display = pts.length < 2 ? "none" : "";
      if (pts.length < 2) return;
      if (range === "7d" && pts.length > 400) { var bucket = Math.ceil(pts.length / 336), merged = []; for (var i = 0; i < pts.length; i += bucket) { var mx = 0; for (var j = i; j < Math.min(pts.length, i + bucket); j++) mx = Math.max(mx, pts[j][1]); merged.push([pts[i][0], mx]); } pts = merged; }
      clear(chartBox);
      var w = chartBox.clientWidth || 800, hh = chartBox.clientHeight || 220, padL = 34, padB = 22, padT = 10;
      var t0 = pts[0][0], t1 = pts[pts.length - 1][0], maxV = Math.max(4, Math.max.apply(null, pts.map(function (p) { return p[1]; })));
      maxV = Math.ceil(maxV / 4) * 4;
      function X(tm) { return padL + (t1 === t0 ? 0 : (tm - t0) / (t1 - t0)) * (w - padL - 6); }
      function Y(v) { return padT + (1 - v / maxV) * (hh - padT - padB); }
      var svg = el("svg:svg"); attr(svg, { viewBox: "0 0 " + w + " " + hh, preserveAspectRatio: "none" });
      var defs = el("svg:defs"), lg = el("svg:linearGradient"); attr(lg, { id: "chartFill", x1: 0, y1: 0, x2: 0, y2: 1 });
      var st1 = el("svg:stop"); attr(st1, { offset: "0", "stop-color": getComputedStyle(document.documentElement).getPropertyValue("--accent").trim() || "#5bd65b", "stop-opacity": ".45" });
      var st2 = el("svg:stop"); attr(st2, { offset: "1", "stop-color": "#000", "stop-opacity": "0" }); lg.appendChild(st1); lg.appendChild(st2); defs.appendChild(lg); svg.appendChild(defs);
      for (var g = 0; g <= 4; g++) { var v = maxV / 4 * g, y = Y(v); var ln = el("svg:line", "grid-line"); attr(ln, { x1: padL, x2: w - 6, y1: y, y2: y }); svg.appendChild(ln); var lb = el("svg:text", "axis"); attr(lb, { x: padL - 8, y: y + 4, "text-anchor": "end" }); lb.textContent = nf(v); svg.appendChild(lb); }
      var ticks = range === "24h" ? 6 : 7;
      for (var k = 0; k <= ticks; k++) { var tm = t0 + (t1 - t0) * k / ticks, d = new Date(tm), lab = el("svg:text", "axis"); attr(lab, { x: X(tm), y: hh - 4, "text-anchor": k === 0 ? "start" : k === ticks ? "end" : "middle" }); lab.textContent = range === "24h" ? d.toLocaleTimeString(lang === "de" ? "de-DE" : "en-GB", { hour: "2-digit", minute: "2-digit" }) : d.toLocaleDateString(lang === "de" ? "de-DE" : "en-GB", { weekday: "short" }); svg.appendChild(lab); }
      var path = "", area = "";
      pts.forEach(function (p, i) { var x = X(p[0]), y = Y(p[1]); if (i === 0) { path = "M" + x + " " + y; } else { path += " H" + x + " V" + y; } });
      area = path + " V" + Y(0) + " H" + X(pts[0][0]) + " Z";
      var ar = el("svg:path", "area"); attr(ar, { d: area }); svg.appendChild(ar);
      var li = el("svg:path", "line"); attr(li, { d: path }); svg.appendChild(li);
      var cursor = el("svg:line", "cursor"), dot = el("svg:rect", "dot"); attr(cursor, { y1: padT, y2: hh - padB, visibility: "hidden" }); attr(dot, { width: 8, height: 8, visibility: "hidden" }); svg.appendChild(cursor); svg.appendChild(dot);
      chartBox.appendChild(svg);
      var tip = el("div", "tip"); tip.style.display = "none"; chartBox.appendChild(tip);
      function move(ev) {
        var rect = svg.getBoundingClientRect(), px = (ev.touches ? ev.touches[0].clientX : ev.clientX) - rect.left, sx = px * w / rect.width;
        var best = pts[0]; pts.forEach(function (p) { if (Math.abs(X(p[0]) - sx) < Math.abs(X(best[0]) - sx)) best = p; });
        var x = X(best[0]), y = Y(best[1]);
        attr(cursor, { x1: x, x2: x, visibility: "visible" }); attr(dot, { x: x - 4, y: y - 4, visibility: "visible" });
        tip.style.display = ""; tip.style.left = (x / w * 100) + "%"; tip.style.top = (y / hh * 100) + "%";
        tip.textContent = nf(best[1]) + " " + t("online") + " · " + new Date(best[0]).toLocaleString(lang === "de" ? "de-DE" : "en-GB", { weekday: "short", hour: "2-digit", minute: "2-digit" });
      }
      on(svg, "mousemove", move); on(svg, "touchstart", move); on(svg, "mouseleave", function () { tip.style.display = "none"; attr(cursor, { visibility: "hidden" }); attr(dot, { visibility: "hidden" }); });
    }
    bind(function () {
      var s = live && live.stats || {};
      ["players", "newToday", "active7d", "playHours"].forEach(function (k) { if (nodes[k]) { countUp(nodes[k].v, s[k] || 0); nodes[k].d.textContent = ""; } });
      if (nodes.peak) { countUp(nodes.peak.v, s.peak || 0); nodes.peak.d.textContent = s.peakAt ? t("record") + " " + fmtDate(new Date(s.peakAt).toISOString().slice(0, 10)) : ""; }
      if (nodes.founded) { var days = Math.max(0, Math.floor((Date.now() - new Date(b.founded + "T00:00:00").getTime()) / 86400000)); countUp(nodes.founded.v, days); nodes.founded.d.textContent = t("founded") + " " + fmtDate(b.founded); }
      drawChart();
    });
    if (window.ResizeObserver && chartBox) { var ro = new ResizeObserver(function () { drawChart(); }); ro.observe(chartBox); }
    return el("section", "block", wrap);
  };
  R.news = function (b) {
    var wrap = el("div", "container"); var head = sectionHead(b.title); if (head) wrap.appendChild(head);
    var items = (b.items || []).slice().sort(function (a, c) { if (!!c.pinned !== !!a.pinned) return c.pinned ? 1 : -1; return String(c.date || "").localeCompare(String(a.date || "")); }).slice(0, b.limit || 6);
    var grid = el("div", "news-grid");
    items.forEach(function (n, i) {
      var card = el("article", "card news hover reveal" + (n.pinned ? " pinned" : "") + (i === 0 && items.length > 2 && n.image ? " featured" : ""));
      var cover = img(n.image, "cover", tx(n.title)); if (cover) card.appendChild(cover);
      var body = el("div", "body"), top = el("div", "top");
      top.appendChild(el("span", "tag " + (n.tag || "info"), t(n.tag || "info"))); if (n.date) top.appendChild(el("time", null, fmtDate(n.date)));
      if (n.pinned) { var pin = el("span", "chip accent"); pin.appendChild(icon("star")); pin.appendChild(document.createTextNode(t("pinned"))); top.appendChild(pin); }
      body.appendChild(top); body.appendChild(el("h3", null, tx(n.title)));
      var text = md(tx(n.text), "prose clamp"); body.appendChild(text);
      var long = tx(n.text).length > 260 || tx(n.text).split("\n").length > 4;
      if (long) { var more = el("button", "more", t("readMore")); attr(more, { type: "button" }); on(more, "click", function () { var openNow = text.classList.toggle("clamp"); more.textContent = openNow ? t("readMore") : t("less"); }); body.appendChild(more); }
      card.appendChild(body); grid.appendChild(card);
    });
    wrap.appendChild(grid);
    return el("section", "block", wrap);
  };
  R.text = function (b) {
    var wrap = el("div", "container"), side = b.imageSide || "right", image = img(b.image, null, tx(b.title));
    var box = el("div", (b.style === "plain" ? "" : "card ") + (b.style === "highlight" ? "highlight " : "") + "reveal");
    var inner = el("div", "text-block" + (image ? " with-img " + side : ""));
    var col = el("div"); var title = tx(b.title); if (title) col.appendChild(el("h2", "section-title", title)); if (title) col.lastChild.style.marginBottom = "22px";
    col.appendChild(md(tx(b.text))); inner.appendChild(col);
    if (image) { var m = el("div", "media"); m.appendChild(image); inner.appendChild(m); }
    box.appendChild(inner); wrap.appendChild(box);
    return el("section", "block", wrap);
  };
  R.features = function (b) {
    var wrap = el("div", "container"); var head = sectionHead(b.title, tx(b.intro)); if (head) wrap.appendChild(head);
    var grid = el("div", "grid three");
    (b.items || []).forEach(function (f) { var c = el("div", "card feature hover reveal"), s = el("div", "slot"); s.appendChild(icon(f.icon || "star")); c.appendChild(s); c.appendChild(el("h3", null, tx(f.title))); c.appendChild(md(tx(f.text), "prose muted")); grid.appendChild(c); });
    wrap.appendChild(grid);
    return el("section", "block", wrap);
  };
  R.timeline = function (b) {
    var wrap = el("div", "container"); var head = sectionHead(b.title); if (head) wrap.appendChild(head);
    var tl = el("div", "timeline");
    (b.items || []).forEach(function (it, i) {
      var row = el("div", "tl-item reveal"), node = el("div", "tl-node"), s = el("div", "slot"); s.appendChild(icon(["star", "home", "sword", "trophy", "diamond", "crown"][i % 6])); node.appendChild(s); row.appendChild(node);
      var c = el("div", "card"); if (it.date) c.appendChild(el("div", "tl-date", it.date)); c.appendChild(el("h3", null, tx(it.title))); c.appendChild(md(tx(it.text)));
      var im = img(it.image, null, tx(it.title)); if (im) c.appendChild(im);
      row.appendChild(c); tl.appendChild(row);
    });
    wrap.appendChild(tl);
    return el("section", "block", wrap);
  };
  R.gallery = function (b) {
    var wrap = el("div", "container"); var head = sectionHead(b.title); if (head) wrap.appendChild(head);
    var g = el("div", "gallery"), items = (b.items || []).filter(function (it) { return media(it.image); });
    items.forEach(function (it, i) { var f = el("figure", "reveal"), im = img(it.image, null, tx(it.caption)); f.appendChild(im); if (tx(it.caption)) f.appendChild(el("figcaption", null, tx(it.caption))); attr(f, { tabindex: "0", role: "button" }); on(f, "click", function () { lightbox(items, i); }); on(f, "keydown", function (e) { if (e.key === "Enter") lightbox(items, i); }); g.appendChild(f); });
    wrap.appendChild(g);
    return el("section", "block", wrap);
  };
  function lightbox(items, index) {
    var box = el("div", "lightbox"), fig = el("figure"), im = el("img"), cap = el("figcaption");
    fig.appendChild(im); fig.appendChild(cap); box.appendChild(fig);
    function show(i) { index = (i + items.length) % items.length; im.src = media(items[index].image); im.alt = tx(items[index].caption); cap.textContent = tx(items[index].caption); }
    function close() { box.remove(); document.removeEventListener("keydown", key); }
    function key(e) { if (e.key === "Escape") close(); if (e.key === "ArrowRight") show(index + 1); if (e.key === "ArrowLeft") show(index - 1); }
    var prev = el("button", "prev"), next = el("button", "next"), x = el("button", "close"); prev.appendChild(icon("arrow")); next.appendChild(icon("arrow")); x.appendChild(icon("close"));
    attr(prev, { type: "button", "aria-label": "←" }); attr(next, { type: "button", "aria-label": "→" }); attr(x, { type: "button", "aria-label": t("close") });
    on(prev, "click", function (e) { e.stopPropagation(); show(index - 1); }); on(next, "click", function (e) { e.stopPropagation(); show(index + 1); }); on(x, "click", close);
    on(box, "click", function (e) { if (e.target === box) close(); });
    if (items.length > 1) { box.appendChild(prev); box.appendChild(next); } box.appendChild(x);
    document.addEventListener("keydown", key); document.body.appendChild(box); show(index);
  }
  R.banner = function (b) {
    var wrap = el("div", "container"), ban = el("div", "banner reveal " + (b.tone || "event")), image = img(b.image, null, ""); if (image) ban.appendChild(image);
    var inner = el("div", "inner"); inner.appendChild(el("h2", null, tx(b.title))); if (tx(b.text)) inner.appendChild(md(tx(b.text)));
    if (tx(b.buttonText) && b.buttonUrl) inner.appendChild(link(b.buttonUrl, "btn", [document.createTextNode(tx(b.buttonText)), icon("arrow")]));
    ban.appendChild(inner); wrap.appendChild(ban);
    return el("section", "block", wrap);
  };
  R.countdown = function (b) {
    var wrap = el("div", "container"), card = el("div", "card countdown reveal"); card.appendChild(el("h2", null, tx(b.title)));
    var digits = el("div", "digits"), parts = [["d", t("days")], ["h", t("hoursShort")], ["m", t("minutes")], ["s", t("seconds")]], cells = {};
    parts.forEach(function (p) { var d = el("div", "digit"), s = el("div", "slot"), sp = el("span", null, "0"); s.appendChild(sp); d.appendChild(s); d.appendChild(el("small", null, p[1])); digits.appendChild(d); cells[p[0]] = sp; });
    card.appendChild(digits); if (tx(b.text)) card.appendChild(md(tx(b.text), "prose muted"));
    var doneEl = el("div", "section-title", tx(b.doneText)); doneEl.style.display = "none"; card.appendChild(doneEl);
    var target = b.target ? new Date(b.target).getTime() : 0;
    function tick() {
      var left = Math.max(0, target - Date.now());
      if (!target || left <= 0) { digits.style.display = "none"; doneEl.style.display = tx(b.doneText) ? "" : "none"; return; }
      cells.d.textContent = Math.floor(left / 86400000); cells.h.textContent = Math.floor(left / 3600000) % 24; cells.m.textContent = Math.floor(left / 60000) % 60; cells.s.textContent = Math.floor(left / 1000) % 60;
    }
    tick(); timers.push(setInterval(tick, 1000));
    if (b.target) { var when = el("div", "small muted"); try { when.textContent = new Date(b.target).toLocaleString(lang === "de" ? "de-DE" : "en-GB", { dateStyle: "full", timeStyle: "short" }); } catch (e) { when.textContent = b.target; } card.appendChild(when); }
    wrap.appendChild(card);
    return el("section", "block", wrap);
  };
  R.rules = function (b) {
    var wrap = el("div", "container"); var head = sectionHead(b.title, tx(b.intro)); if (head) wrap.appendChild(head);
    var list = el("div", "rules");
    (b.items || []).forEach(function (r, i) { var row = el("div", "card rule reveal"), num = el("div", "slot num"), sp = el("span", null, String(i + 1)); num.appendChild(sp); row.appendChild(num); var col = el("div"); col.appendChild(el("h3", null, tx(r.title))); col.appendChild(md(tx(r.text))); row.appendChild(col); list.appendChild(row); });
    wrap.appendChild(list);
    return el("section", "block", wrap);
  };
  R.faq = function (b) {
    var wrap = el("div", "container"); var head = sectionHead(b.title); if (head) wrap.appendChild(head);
    var list = el("div", "faq");
    (b.items || []).forEach(function (q, i) { var d = el("details", "reveal"), s = el("summary"); s.appendChild(el("span", null, tx(q.question))); s.appendChild(icon("down")); d.appendChild(s); d.appendChild(md(tx(q.answer), "prose answer")); if (i === 0) d.open = true; list.appendChild(d); });
    wrap.appendChild(list);
    return el("section", "block", wrap);
  };
  R.team = function (b) {
    var wrap = el("div", "container"); var head = sectionHead(b.title); if (head) wrap.appendChild(head);
    var grid = el("div", "grid four"), cards = [];
    (b.items || []).forEach(function (m) {
      var c = el("div", "card team-card hover reveal"), holder = el("div"); c.appendChild(holder);
      c.appendChild(el("h3", null, m.name || "")); var role = el("div", "role", tx(m.role)); if (m.color) role.style.color = m.color; c.appendChild(role);
      if (tx(m.text)) c.appendChild(el("p", null, tx(m.text)));
      grid.appendChild(c); cards.push([holder, m]);
    });
    wrap.appendChild(grid);
    bind(function () { var map = live && live.team || {}; cards.forEach(function (p) { var uuid = map[String(p[1].name || "").toLowerCase()]; if (p[0]._uuid === (uuid || "-")) return; p[0]._uuid = uuid || "-"; clear(p[0]); p[0].appendChild(headImg(uuid, p[1].name, "head pixel-img")); }); });
    if (!live) cards.forEach(function (p) { p[0].appendChild(headImg(null, p[1].name, "head pixel-img")); });
    return el("section", "block", wrap);
  };
  R.join = function (b) {
    var wrap = el("div", "container"); var head = sectionHead(b.title); if (head) wrap.appendChild(head);
    var grid = el("div", "grid two");
    var java = el("div", "card join-card reveal"), jt = el("div", "top"), js = el("div", "slot"); js.appendChild(icon("pc")); jt.appendChild(js); jt.appendChild(el("h3", null, t("java"))); java.appendChild(jt);
    var jc = el("div", "chips"); if (SITE.address) jc.appendChild(addressChip(t("address"), SITE.address)); java.appendChild(jc); if (tx(b.javaText)) java.appendChild(md(tx(b.javaText)));
    var bed = el("div", "card join-card reveal"), bt = el("div", "top"), bs = el("div", "slot"); bs.appendChild(icon("phone")); bt.appendChild(bs); bt.appendChild(el("h3", null, t("bedrock"))); bed.appendChild(bt);
    var bc = el("div", "chips"); var bAddr = SITE.bedrockAddress || SITE.address; if (bAddr) bc.appendChild(addressChip(t("address"), bAddr)); if (SITE.bedrockPort) bc.appendChild(addressChip(t("port"), String(SITE.bedrockPort))); bed.appendChild(bc);
    if (tx(b.bedrockText)) bed.appendChild(md(tx(b.bedrockText)));
    var version = el("div", "small muted"); java.appendChild(version); bind(function () { version.textContent = live && live.version ? t("version") + " " + live.version : ""; });
    grid.appendChild(java); grid.appendChild(bed); wrap.appendChild(grid);
    return el("section", "block", wrap);
  };
  R.discord = function (b) {
    var wrap = el("div", "container"), card = el("div", "card discord-card reveal"), ic = el("div", "icon"); ic.appendChild(icon("discord")); card.appendChild(ic);
    var txt = el("div", "txt"); txt.appendChild(el("h2", null, tx(b.title))); if (tx(b.text)) txt.appendChild(md(tx(b.text), "prose muted")); card.appendChild(txt);
    var count = el("div", "small muted");
    if (SITE.discord) card.appendChild(link(SITE.discord, "btn discord", [icon("discord"), document.createTextNode(tx(b.buttonText) || t("discord"))]));
    else if (PREVIEW) card.appendChild(el("div", "notice-line", t("noDiscord")));
    bind(function () { count.textContent = live && live.players ? nf(live.players.online || 0) + " " + t("onlineNow") : ""; });
    txt.appendChild(count); wrap.appendChild(card);
    return el("section", "block", wrap);
  };
  R.video = function (b) {
    var wrap = el("div", "container"); var head = sectionHead(b.title); if (head) wrap.appendChild(head);
    var m = /(?:youtu\.be\/|v=|embed\/|shorts\/)([A-Za-z0-9_-]{11})/.exec(String(b.url || "")), box = el("div", "video reveal");
    var play = el("button", "play"); attr(play, { type: "button" }); var big = el("span", "big"); big.appendChild(icon("play")); play.appendChild(big); play.appendChild(el("span", null, t("playVideo"))); play.appendChild(el("small", null, t("videoNote")));
    on(play, "click", function () { if (!m) return; var f = el("iframe"); attr(f, { src: "https://www.youtube-nocookie.com/embed/" + m[1] + "?autoplay=1&rel=0", allow: "autoplay; encrypted-media; picture-in-picture; fullscreen", allowfullscreen: true, title: tx(b.title) || "Video", referrerpolicy: "strict-origin-when-cross-origin" }); clear(box); box.appendChild(f); });
    box.appendChild(play); wrap.appendChild(box);
    if (tx(b.caption)) { var c = el("p", "muted"); c.textContent = tx(b.caption); wrap.appendChild(c); }
    return el("section", "block", wrap);
  };
  R.html = function (b) {
    var wrap = el("div", "container"); var head = sectionHead(b.title); if (head) wrap.appendChild(head);
    var box = el("div", (b.framed ? "card " : "") + "html-block reveal"); box.appendChild(sanitize(tx(b.html))); wrap.appendChild(box);
    return el("section", "block", wrap);
  };
  R.divider = function (b) { var d = el("div", "divider " + (b.style || "grass")); attr(d, { "aria-hidden": "true" }); return el("section", "block", d); };

  // ------------------------------------------------------------------ layout
  function pages() { return SITE.pages || []; }
  function currentPage() { var p = pages().filter(function (x) { return x.slug === page; })[0]; return p || null; }
  function theme() {
    var accent = /^#[0-9a-f]{6}$/i.test(SITE.accent || "") ? SITE.accent : "#5bd65b", n = parseInt(accent.slice(1), 16), r = (n >> 16) & 255, g = (n >> 8) & 255, b = n & 255;
    var rootStyle = document.documentElement.style;
    rootStyle.setProperty("--accent", accent); rootStyle.setProperty("--accent-rgb", r + ", " + g + ", " + b);
    rootStyle.setProperty("--accent-ink", (r * .299 + g * .587 + b * .114) > 150 ? "#0b130b" : "#ffffff");
    rootStyle.setProperty("--grass", texture("grass", 3)); rootStyle.setProperty("--stone", texture("stone", 5)); rootStyle.setProperty("--dirt", texture("dirt", 9)); rootStyle.setProperty("--noise", texture("noise", 11));
    var bg = media(SITE.background); if (bg) { document.body.classList.add("has-bg"); document.body.style.setProperty("--site-bg", "url(" + JSON.stringify(bg) + ")"); }
    var meta = document.querySelector('meta[name="theme-color"]'); if (meta) meta.setAttribute("content", accent);
  }
  function announcement() {
    var a = SITE.announcement || {}; if (!a.enabled || !tx(a.text)) return null;
    var key = "simplex-ann-" + hash(tx(a.text)); try { if (!PREVIEW && sessionStorage.getItem(key)) return null; } catch (e) { }
    var bar = el("div", "announce " + (a.tone || "info")), c = el("div", "container");
    var body = a.link ? link(a.link, null, el("span", "text", tx(a.text))) : el("span", "text", tx(a.text)); if (a.link) body.style.flex = "1";
    c.appendChild(body);
    var x = el("button", "x"); attr(x, { type: "button", "aria-label": t("close") }); x.appendChild(icon("close")); on(x, "click", function () { bar.remove(); try { sessionStorage.setItem(key, "1"); } catch (e) { } }); c.appendChild(x);
    bar.appendChild(c); return bar;
  }
  var headerEl, drawerEl;
  function header() {
    var hd = el("header", "header"), c = el("div", "container");
    var brand = link("/", "brand"); var logo = img(SITE.logo, "logo", ""); if (logo) { logo.removeAttribute("loading"); brand.appendChild(logo); } else { var fav = el("span"); fav.appendChild(icon("leaf", "logo")); brand.appendChild(fav.firstChild); }
    brand.appendChild(el("span", "name", SITE.name || "")); c.appendChild(brand);
    var nav = el("nav", "nav"); attr(nav, { "aria-label": t("pages") });
    var drawer = el("div", "drawer"); attr(drawer, { id: "drawer" });
    pages().forEach(function (p) {
      if (p.hidden) return;
      var a = link("/" + p.slug, p.slug === page ? "on" : ""); a.appendChild(icon(p.icon || "star")); a.appendChild(el("span", "label", tx(p.title))); if (p.slug === page) attr(a, { "aria-current": "page" }); nav.appendChild(a);
      var d = link("/" + p.slug, p.slug === page ? "on" : ""); d.appendChild(icon(p.icon || "star")); d.appendChild(document.createTextNode(tx(p.title))); drawer.appendChild(d);
    });
    c.appendChild(nav);
    var tools = el("div", "tools"), pill = el("a", "live-pill"), dot = el("span", "live-dot"), count = el("span"), lbl = el("span", "live-label muted", t("online"));
    attr(pill, { href: "#", "aria-label": t("playersOnline") }); add(pill, [dot, count, lbl]);
    on(pill, "click", function (e) { e.preventDefault(); var target = pages().filter(function (p) { return (p.blocks || []).some(function (b) { return b.type === "players" && !b.hidden; }); })[0]; if (target) go(target.slug); });
    bind(function () { var s = state(); dot.className = "live-dot " + (s === "online" ? "on" : s === "offline" ? "off" : "warn"); count.textContent = s === "offline" ? t("offline") : nf(live && live.players ? live.players.online || 0 : 0); lbl.style.display = s === "offline" ? "none" : ""; });
    tools.appendChild(pill);
    var langs = el("div", "lang"); ["de", "en"].forEach(function (l) { var bt = el("button", l === lang ? "on" : "", l.toUpperCase()); attr(bt, { type: "button", "aria-pressed": l === lang ? "true" : "false", lang: l }); on(bt, "click", function () { setLang(l); }); langs.appendChild(bt); });
    tools.appendChild(langs);
    var burger = el("button", "burger"); attr(burger, { type: "button", "aria-label": t("menu"), "aria-expanded": "false", "aria-controls": "drawer" }); burger.appendChild(icon("menu"));
    on(burger, "click", function () { var open = !drawer.classList.contains("open"); drawer.classList.toggle("open", open); burger.setAttribute("aria-expanded", String(open)); clear(burger); burger.appendChild(icon(open ? "close" : "menu")); });
    tools.appendChild(burger); c.appendChild(tools); hd.appendChild(c);
    var foot = el("div", "drawer-foot"), langs2 = langs.cloneNode(true); Array.prototype.forEach.call(langs2.children, function (bt) { on(bt, "click", function () { setLang(bt.getAttribute("lang")); }); }); foot.appendChild(langs2); drawer.appendChild(foot);
    headerEl = hd; drawerEl = drawer;
    return [hd, drawer];
  }
  function footer() {
    var f = el("footer", "footer"); f.appendChild(el("div", "ground")); var soil = el("div", "soil"), c = el("div", "container");
    var col1 = el("div"), bl = el("div", "brandline"); var logo = img(SITE.logo, null, ""); if (logo) bl.appendChild(logo); bl.appendChild(document.createTextNode(SITE.name || "")); col1.appendChild(bl);
    if (tx(SITE.tagline)) col1.appendChild(el("div", "muted", tx(SITE.tagline)));
    if ((SITE.socials || []).length || SITE.discord) {
      var so = el("div", "socials"); so.style.marginTop = "16px";
      var list = (SITE.socials || []).slice(); if (SITE.discord && !list.some(function (s) { return s.type === "discord"; })) list.unshift({ type: "discord", url: SITE.discord });
      list.forEach(function (s) { if (!s.url) return; var a = link(s.url, null, brandIcon(s.type)); attr(a, { "aria-label": s.type, title: s.type }); so.appendChild(a); });
      col1.appendChild(so);
    }
    c.appendChild(col1);
    var col2 = el("div"); col2.appendChild(el("h4", null, t("pages"))); var l2 = el("div", "links"); pages().forEach(function (p) { if (!p.hidden) l2.appendChild(link("/" + p.slug, null, tx(p.title))); }); col2.appendChild(l2); c.appendChild(col2);
    var col3 = el("div"); col3.appendChild(el("h4", null, t("community"))); var l3 = el("div", "links");
    if (SITE.address) { var ad = el("a"); attr(ad, { href: "#" }); ad.appendChild(icon("copy")); ad.appendChild(document.createTextNode(SITE.address)); on(ad, "click", function (e) { e.preventDefault(); copy(SITE.address, e); }); l3.appendChild(ad); }
    var hidden = pages().filter(function (p) { return p.hidden; });
    hidden.forEach(function (p) { l3.appendChild(link("/" + p.slug, null, tx(p.title))); });
    col3.appendChild(l3); c.appendChild(col3);
    var legal = el("div", "legal"); var left = el("div"); left.appendChild(md(tx(SITE.footer), "prose small muted")); legal.appendChild(left);
    var right = el("div", null, "© " + new Date().getFullYear() + " " + (SITE.name || "") + " · " + t("madeWith")); legal.appendChild(right);
    c.appendChild(legal); soil.appendChild(c); f.appendChild(soil);
    return f;
  }
  function notFound() {
    var s = el("section", "block page-404"), c = el("div", "container"); c.appendChild(el("div", "code", "404")); c.appendChild(el("h1", null, t("notFound")));
    c.appendChild(link("/", "btn", [icon("home"), document.createTextNode(t("home"))])); s.appendChild(c); return s;
  }
  function renderPage(main) {
    var p = currentPage();
    if (!p) { main.appendChild(notFound()); return; }
    (p.blocks || []).forEach(function (b) {
      if (b.hidden || !R[b.type]) return;
      try { var node = R[b.type](b); if (b.type === "hero") { var s = el("div", "block hero-block"); s.appendChild(node); node = s; } attr(node, { id: "b-" + b.id, "data-block": b.type }); main.appendChild(node); }
      catch (e) { if (PREVIEW) { var err = el("div", "container"); err.appendChild(el("div", "notice-line", b.type + ": " + e.message)); main.appendChild(err); } }
    });
    if (!(p.blocks || []).length) { var c = el("div", "container block"); c.appendChild(el("div", "card empty", "…")); main.appendChild(c); }
  }
  var revealIO = null;
  function reveal() {
    if (reduced || PREVIEW || !window.IntersectionObserver) { document.querySelectorAll(".reveal").forEach(function (n) { n.classList.add("in"); }); return; }
    if (revealIO) revealIO.disconnect();
    revealIO = new IntersectionObserver(function (entries) { entries.forEach(function (e) { if (e.isIntersecting) { e.target.classList.add("in"); revealIO.unobserve(e.target); } }); }, { rootMargin: "0px 0px -8% 0px" });
    document.querySelectorAll(".reveal").forEach(function (n) { revealIO.observe(n); });
  }
  function render() {
    scenes.forEach(function (s) { s.destroy(); }); scenes = []; binders = []; timers.forEach(clearInterval); timers = [];
    clear(root); document.documentElement.lang = lang;
    var ann = announcement(); if (ann) root.appendChild(ann);
    header().forEach(function (n) { root.appendChild(n); });
    var main = el("main"); attr(main, { id: "main" }); renderPage(main); root.appendChild(main);
    root.appendChild(footer());
    var p = currentPage(), name = SITE.name || "";
    document.title = p && p.slug ? tx(p.title) + " · " + name : name + (tx(SITE.tagline) ? " – " + tx(SITE.tagline) : "");
    var first = main.firstChild; headerEl.classList.toggle("inner", !(first && first.getAttribute && first.getAttribute("data-block") === "hero"));
    onScroll(); reveal();
  }
  function onScroll() { if (headerEl) headerEl.classList.toggle("solid", window.scrollY > 24); }
  window.addEventListener("scroll", onScroll, { passive: true });
  function go(slug) {
    slug = String(slug || "").replace(/^\/+|\/+$/g, "");
    if (!PREVIEW) { try { history.pushState({ page: slug }, "", "/" + slug); } catch (e) { location.href = "/" + slug; return; } }
    page = slug; render(); window.scrollTo(0, 0);
    if (drawerEl) drawerEl.classList.remove("open");
  }
  function setLang(l) { lang = l; try { localStorage.setItem("simplex-lang", l); } catch (e) { } render(); }
  window.addEventListener("popstate", function () { page = location.pathname.replace(/^\/+|\/+$/g, ""); render(); });

  theme();
  render();
  if (!PREVIEW) {
    fetchLive();
    setInterval(function () { if (!document.hidden) fetchLive(); }, 10000);
    document.addEventListener("visibilitychange", function () { if (!document.hidden) fetchLive(); });
  }
})();
