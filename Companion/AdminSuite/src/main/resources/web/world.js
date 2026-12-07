/* Simplex Panel – 10.28.0 Weltansicht: 2D-Karte, begehbare 3D-Welt und Live-Positionen.
 * Ein Renderer für Webpanel und iOS-App (die App bettet diese Datei ein und liefert die Daten über ihre
 * gesicherte Verbindung). Keine Fremdbibliotheken: WebGL 1/2, Greedy-Meshing, Chunks werden nach Bedarf
 * geladen und hinter dem Sichtbereich wieder freigegeben. */
(function (root) {
  "use strict";

  // ------------------------------------------------------------------ small DOM helpers (CSSOM only – CSP safe)
  function el(tag, styles, text) {
    var e = document.createElement(tag);
    if (styles) for (var k in styles) e.style[k] = styles[k];
    if (text !== undefined && text !== null) e.textContent = text;
    return e;
  }
  function button(label, onClick, extra) {
    var b = el("button", Object.assign({ background: "rgba(20,26,44,.82)", color: "#fff", border: "1px solid rgba(255,255,255,.18)", borderRadius: "12px",
      padding: "8px 12px", font: "600 13px system-ui,-apple-system,sans-serif", cursor: "pointer", backdropFilter: "blur(10px)", webkitBackdropFilter: "blur(10px)",
      touchAction: "manipulation", userSelect: "none", webkitUserSelect: "none" }, extra || {}), label);
    b.type = "button";
    b.addEventListener("click", function (e) { e.preventDefault(); e.stopPropagation(); onClick(e); });
    return b;
  }
  function clamp(v, a, b) { return v < a ? a : v > b ? b : v; }
  function hash(str) { var h = 2166136261; for (var i = 0; i < str.length; i++) { h ^= str.charCodeAt(i); h = Math.imul(h, 16777619); } return h >>> 0; }

  async function gunzip(bytes) {
    if (bytes.length > 2 && bytes[0] === 0x1f && bytes[1] === 0x8b) {
      if (typeof DecompressionStream !== "function") throw new Error("Dieser Browser kann komprimierte Chunks nicht lesen.");
      var stream = new Blob([bytes]).stream().pipeThrough(new DecompressionStream("gzip"));
      return new Uint8Array(await new Response(stream).arrayBuffer());
    }
    return bytes;
  }

  /**
   * 10.28.2: PNG bytes → drawable image without blob: URLs. The iOS app hosts this page without an origin
   * (loadHTMLString), and WebKit refuses to load "blob:null/…" URLs there – tiles and the atlas never appeared.
   * createImageBitmap needs no URL; data: URLs are the fallback for older engines.
   */
  async function decodePng(bytes) {
    if (typeof createImageBitmap === "function") {
      try { return await createImageBitmap(new Blob([bytes], { type: "image/png" })); } catch (e) { /* fall through */ }
    }
    var parts = [], step = 0x8000;
    for (var i = 0; i < bytes.length; i += step) parts.push(String.fromCharCode.apply(null, bytes.subarray(i, i + step)));
    var img = new Image();
    await new Promise(function (ok, fail) { img.onload = ok; img.onerror = function () { fail(new Error("Bild konnte nicht gelesen werden")); }; img.src = "data:image/png;base64," + btoa(parts.join("")); });
    return img;
  }

  // ------------------------------------------------------------------ chunk format (see WorldViewer.encode)
  function parseChunk(buf) {
    var dv = new DataView(buf.buffer, buf.byteOffset, buf.byteLength), o = 0;
    var magic = String.fromCharCode(buf[0], buf[1], buf[2], buf[3]); o = 4;
    if (magic !== "SXW1") throw new Error("Unbekanntes Chunk-Format");
    var cx = dv.getInt32(o, true); o += 4; var cz = dv.getInt32(o, true); o += 4;
    var minY = dv.getInt16(o, true); o += 2; var sections = dv.getInt16(o, true); o += 2; var psize = dv.getUint16(o, true); o += 2;
    var names = new Array(psize), colors = new Array(psize), dec = new TextDecoder();
    for (var i = 0; i < psize; i++) {
      var len = buf[o++]; names[i] = dec.decode(buf.subarray(o, o + len)); o += len;
      colors[i] = [buf[o], buf[o + 1], buf[o + 2]]; o += 3;
    }
    var wide = psize > 256, n = sections * 4096;
    var blocks = wide ? new Uint16Array(n) : new Uint8Array(n);
    for (var s = 0; s < sections; s++) {
      var kind = buf[o++], base = s * 4096;
      if (kind === 0) continue;
      if (kind === 1) { var v = dv.getUint16(o, true); o += 2; blocks.fill(v, base, base + 4096); continue; }
      if (wide) { for (var j = 0; j < 4096; j++) { blocks[base + j] = dv.getUint16(o, true); o += 2; } }
      else { blocks.set(buf.subarray(o, o + 4096), base); o += 4096; }
    }
    return { cx: cx, cz: cz, minY: minY, sections: sections, height: sections * 16, names: names, colors: colors, blocks: blocks };
  }

  // ------------------------------------------------------------------ block registry
  // kind: 0 air, 1 cube (opaque), 2 glass (transparent cube), 3 leaves, 4 cross, 5 slab, 6 flat, 7 water, 8 lava, 9 cave air
  var KIND = { cube: 1, glass: 2, leaves: 3, cross: 4, slab: 5, flat: 6 };
  function Registry(blocks) {
    this.blocks = (blocks && blocks.blocks) || {};
    this.columns = (blocks && blocks.columns) || 64;
    this.width = (blocks && blocks.width) || 1024;
    this.height = (blocks && blocks.height) || 16;
    this.tile = (blocks && blocks.tile) || 16;
    this.textured = !!(blocks && blocks.textured);
    this.cache = {};
    this.extraTiles = []; // colour tiles created on the client for unknown blocks
  }
  Registry.prototype.info = function (key, color) {
    var c = this.cache[key];
    if (c) return c;
    var bar = key.indexOf("|"), name = bar < 0 ? key : key.substring(0, bar), state = bar < 0 ? "" : key.substring(bar + 1);
    var b = this.blocks[name], kind, tiles, tint = 0, height = 1;
    if (name === "air") kind = 0; else if (name === "cave_air") kind = 9;
    else if (name === "water" || name === "bubble_column") kind = 7;
    else if (name === "lava") kind = 8;
    else if (b) kind = b.s === "liquid" ? 7 : (KIND[b.s] || 1);
    else kind = 1;
    if (b) { tiles = b.t; tint = b.c || 0; } else tiles = null;
    if (kind === 5) { height = state === "double" ? 1 : 0.5; if (state === "double") kind = 1; }
    if (name === "snow") { kind = 6; height = Math.max(1, parseInt(state || "1", 10)) / 8; }
    c = { kind: kind, tiles: tiles, tint: tint, top: state === "top", height: height, color: color || [128, 128, 128], name: name };
    this.cache[key] = c;
    return c;
  };

  // ------------------------------------------------------------------ math
  function perspective(fovy, aspect, near, far) {
    var f = 1 / Math.tan(fovy / 2), nf = 1 / (near - far);
    return new Float32Array([f / aspect, 0, 0, 0, 0, f, 0, 0, 0, 0, (far + near) * nf, -1, 0, 0, 2 * far * near * nf, 0]);
  }
  function multiply(a, b) {
    var o = new Float32Array(16);
    for (var i = 0; i < 4; i++) for (var j = 0; j < 4; j++) {
      o[j * 4 + i] = a[i] * b[j * 4] + a[4 + i] * b[j * 4 + 1] + a[8 + i] * b[j * 4 + 2] + a[12 + i] * b[j * 4 + 3];
    }
    return o;
  }
  function view(x, y, z, yaw, pitch) {
    // Minecraft convention: yaw 0 = +Z (south), 90 = -X (west); pitch positive = looking down.
    var cy = Math.cos(yaw), sy = Math.sin(yaw), cp = Math.cos(pitch), sp = Math.sin(pitch);
    var fx = -sy * cp, fy = -sp, fz = cy * cp;               // forward
    var rx = -cy, ry = 0, rz = -sy;                           // right   (forward × up)
    var ux = ry * fz - rz * fy, uy = rz * fx - rx * fz, uz = rx * fy - ry * fx; // up = right × forward
    return new Float32Array([rx, ux, -fx, 0, ry, uy, -fy, 0, rz, uz, -fz, 0,
      -(rx * x + ry * y + rz * z), -(ux * x + uy * y + uz * z), (fx * x + fy * y + fz * z), 1]);
  }

  // ------------------------------------------------------------------ shaders
  var VS = "attribute vec4 aPos;attribute vec4 aUv;attribute vec2 aTile;uniform mat4 uMvp;uniform vec3 uOrigin;uniform mediump vec2 uAtlas;uniform vec3 uTint[6];uniform vec3 uCam;" +
    "varying vec2 vLocal;varying vec2 vTile;varying vec3 vColor;varying float vDist;" +
    "void main(){vec3 p=aPos.xyz/16.0+uOrigin;gl_Position=uMvp*vec4(p,1.0);vec2 uv=aUv.xy;if(uv.x>127.5){uv=(uv-128.0)/16.0;}vLocal=uv;float t=aTile.x;vTile=vec2(mod(t,uAtlas.x),floor(t/uAtlas.x));" +
    "int ti=int(aUv.z+0.5);vec3 tint=vec3(1.0);for(int i=1;i<6;i++){if(i==ti)tint=uTint[i];}vColor=tint*(aPos.w/255.0);vDist=distance(p,uCam);}";
  var FS = "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n#else\nprecision mediump float;\n#endif\nuniform sampler2D uTex;uniform mediump vec2 uAtlas;uniform vec3 uFog;uniform vec2 uFogRange;uniform float uAlpha;" +
    "varying vec2 vLocal;varying vec2 vTile;varying vec3 vColor;varying float vDist;" +
    "void main(){vec2 f=clamp(fract(vLocal),0.002,0.998);vec4 c=texture2D(uTex,(vTile+f)/uAtlas);if(c.a<0.45)discard;" +
    "vec3 col=c.rgb*vColor;float fog=clamp((vDist-uFogRange.x)/(uFogRange.y-uFogRange.x),0.0,1.0);gl_FragColor=vec4(mix(col,uFog,fog),uAlpha);}";
  var BOX_VS = "attribute vec3 aPos;attribute vec3 aCol;uniform mat4 uMvp;varying vec3 vCol;void main(){gl_Position=uMvp*vec4(aPos,1.0);vCol=aCol;}";
  var BOX_FS = "precision mediump float;varying vec3 vCol;void main(){gl_FragColor=vec4(vCol,1.0);}";

  function compile(gl, vs, fs) {
    function sh(type, src) { var s = gl.createShader(type); gl.shaderSource(s, src); gl.compileShader(s); if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s)); return s; }
    var p = gl.createProgram(); gl.attachShader(p, sh(gl.VERTEX_SHADER, vs)); gl.attachShader(p, sh(gl.FRAGMENT_SHADER, fs)); gl.linkProgram(p);
    if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p));
    return p;
  }

  // ------------------------------------------------------------------ mesher
  // Face order: 0 up(+y) 1 down(-y) 2 north(-z) 3 south(+z) 4 west(-x) 5 east(+x)
  var SHADE = [255, 130, 205, 205, 170, 170];
  function Mesher(world) { this.w = world; }
  Mesher.prototype.build = function (ch) {
    var reg = this.w.registry, showCaves = this.w.options.caves, self = this;
    var infos = ch.names.map(function (n, i) { return reg.info(n, ch.colors[i]); });
    var tileOf = function (info, face) {
      if (info.tiles) return info.tiles[face === 0 ? 0 : face === 1 ? 2 : 1];
      return self.w.colorTile(info.color);
    };
    var H = ch.height, blocks = ch.blocks, minY = ch.minY;
    var nb = [this.w.chunk(ch.cx, ch.cz - 1), this.w.chunk(ch.cx, ch.cz + 1), this.w.chunk(ch.cx - 1, ch.cz), this.w.chunk(ch.cx + 1, ch.cz)];
    function kindAt(x, y, z) {
      if (y < 0) return 1;
      if (y >= H) return 0;
      if (x < 0 || x > 15 || z < 0 || z > 15) {
        var n = z < 0 ? nb[0] : z > 15 ? nb[1] : x < 0 ? nb[2] : nb[3];
        if (!n) return 1; // unknown neighbour: assume solid, remeshed when it arrives
        var wy = y + minY - n.minY;
        if (wy < 0) return 1; if (wy >= n.height) return 0;
        var id2 = n.blocks[(wy << 8) | ((z & 15) << 4) | (x & 15)];
        var i2 = n.infos ? n.infos[id2] : reg.info(n.names[id2], n.colors[id2]);
        return i2.kind === 9 ? (showCaves ? 0 : 1) : i2.kind;
      }
      var info = infos[blocks[(y << 8) | (z << 4) | x]];
      return info.kind === 9 ? (showCaves ? 0 : 1) : info.kind;
    }
    ch.infos = infos;
    // visible: does a face of block kind k show against neighbour kind n?
    function visible(k, n) {
      if (n === 0 || n === 4 || n === 5 || n === 6) return true;
      if (n === 1 || n === 8) return false;
      if (n === 3) return k !== 3 && k !== 1 ? true : k !== 3 ? false : false;
      if (n === 2) return k !== 2;
      if (n === 7) return k !== 7;
      return true;
    }
    var opaque = [], water = [];
    var q = this;
    // --- greedy meshing of full cube faces (kinds 1,2,3,8)
    var mask = new Int32Array(16 * Math.max(16, H));
    for (var face = 0; face < 6; face++) {
      var axis = face < 2 ? 1 : face < 4 ? 2 : 0, dir = (face === 0 || face === 3 || face === 5) ? 1 : -1;
      var size = axis === 1 ? H : 16;
      for (var d = 0; d < size; d++) {
        // build mask over the two other axes (u,v)
        var U = axis === 0 ? 16 : 16, V = axis === 1 ? 16 : H; // u is x or z, v is z or y
        mask.fill(0);
        for (var v = 0; v < V; v++) for (var u = 0; u < U; u++) {
          var x, y, z;
          if (axis === 1) { x = u; z = v; y = d; } else if (axis === 2) { x = u; y = v; z = d; } else { z = u; y = v; x = d; }
          var id = blocks[(y << 8) | (z << 4) | x], info = infos[id], k = info.kind;
          if (k !== 1 && k !== 2 && k !== 3 && k !== 8) continue;
          var nx = x + (axis === 0 ? dir : 0), ny = y + (axis === 1 ? dir : 0), nz = z + (axis === 2 ? dir : 0);
          if (!visible(k, kindAt(nx, ny, nz))) continue;
          var tile = tileOf(info, face);
          mask[v * U + u] = 1 + tile * 8 + (info.tint & 7);
        }
        for (var vv = 0; vv < V; vv++) for (var uu = 0; uu < U; ) {
          var m = mask[vv * U + uu];
          if (!m) { uu++; continue; }
          var w = 1; while (uu + w < U && mask[vv * U + uu + w] === m) w++;
          var hgt = 1, done = false;
          while (vv + hgt < V && hgt < 64 && !done) {
            for (var t = 0; t < w; t++) if (mask[(vv + hgt) * U + uu + t] !== m) { done = true; break; }
            if (!done) hgt++;
          }
          for (var a = 0; a < hgt; a++) for (var b2 = 0; b2 < w; b2++) mask[(vv + a) * U + uu + b2] = 0;
          q.quad(opaque, axis, face, d + (dir > 0 ? 1 : 0), uu, vv, w, hgt, (m - 1) >> 3, (m - 1) & 7, minY);
          uu += w;
        }
      }
    }
    // --- special shapes (not greedy): cross, slab, flat, water
    for (var y3 = 0; y3 < H; y3++) for (var z3 = 0; z3 < 16; z3++) for (var x3 = 0; x3 < 16; x3++) {
      var inf = infos[blocks[(y3 << 8) | (z3 << 4) | x3]], kk = inf.kind;
      if (kk === 0 || kk === 1 || kk === 2 || kk === 3 || kk === 8 || kk === 9) continue;
      var wy3 = y3 + minY;
      if (kk === 4) { q.cross(opaque, x3, wy3, z3, tileOf(inf, 2), inf.tint); continue; }
      if (kk === 7) {
        var above = kindAt(x3, y3 + 1, z3);
        var topH = above === 7 ? 1 : 0.875;
        if (above !== 7 && above !== 1) q.box(water, x3, wy3, z3, 1, topH, 1, tileOf(inf, 0), 3, [0]);
        var sides = [];
        if (visible(7, kindAt(x3, y3, z3 - 1))) sides.push(2); if (visible(7, kindAt(x3, y3, z3 + 1))) sides.push(3);
        if (visible(7, kindAt(x3 - 1, y3, z3))) sides.push(4); if (visible(7, kindAt(x3 + 1, y3, z3))) sides.push(5);
        if (visible(7, kindAt(x3, y3 - 1, z3))) sides.push(1);
        if (sides.length) q.box(water, x3, wy3, z3, 1, topH, 1, tileOf(inf, 2), 3, sides);
        continue;
      }
      var hh = inf.height, y0 = kk === 5 && inf.top ? 0.5 : 0;
      var faces = [0];
      if (kindAt(x3, y3 - 1, z3) !== 1 || y0 > 0) faces.push(1);
      for (var f2 = 2; f2 < 6; f2++) faces.push(f2);
      q.boxFaces(opaque, x3, wy3 + y0, z3, 1, hh, 1, inf, faces, tileOf);
    }
    return { opaque: new Uint8Array(opaque.length ? new Int16Array(opaque).buffer : new ArrayBuffer(0)), water: water.length ? new Uint8Array(new Int16Array(water).buffer) : null, count: opaque.length / 8, waterCount: water.length / 8 };
  };
  // Every vertex = 8 int16: x,y,z,shade | u,v (bytes) packed as two int16 → we write raw int16 words.
  // Layout per vertex (16 bytes): int16 x, int16 y, int16 z, int16 shade, uint8 u, uint8 v, uint8 tint, uint8 0, uint16 tile, uint16 0
  function pushVertex(out, x, y, z, shade, u, v, tint, tile) {
    out.push(x, y, z, shade, (u & 255) | ((v & 255) << 8), (tint & 255), tile, 0);
  }
  Mesher.prototype.quad = function (out, axis, face, plane, u0, v0, w, h, tile, tint, minY) {
    var shade = SHADE[face], c = [];
    // corners in (u,v) space
    var pts = [[u0, v0], [u0 + w, v0], [u0 + w, v0 + h], [u0, v0 + h]];
    for (var i = 0; i < 4; i++) {
      var u = pts[i][0], v = pts[i][1], x, y, z;
      if (axis === 1) { x = u; z = v; y = plane + minY; }
      else if (axis === 2) { x = u; y = v + minY; z = plane; }
      else { z = u; y = v + minY; x = plane; }
      c.push([x, y, z, u - u0, v - v0]);
    }
    // texture orientation: side faces use v upwards
    var flipV = axis !== 1;
    var order = (face === 1 || face === 3 || face === 4) ? [0, 1, 2, 0, 2, 3] : [0, 2, 1, 0, 3, 2];
    for (var k = 0; k < 6; k++) {
      var p = c[order[k]];
      var tu = axis === 0 ? (face === 4 ? p[3] : w - p[3]) : (face === 2 ? w - p[3] : p[3]);
      var tv = flipV ? h - p[4] : p[4];
      pushVertex(out, p[0] * 16, p[1] * 16, p[2] * 16, shade, tu, tv, tint, tile);
    }
  };
  Mesher.prototype.box = function (out, x, y, z, w, h, d, tile, tint, faces) {
    var info = { tiles: [tile, tile, tile], tint: tint };
    this.boxFaces(out, x, y, z, w, h, d, info, faces, function (inf, f) { return inf.tiles[f === 0 ? 0 : f === 1 ? 2 : 1]; });
  };
  Mesher.prototype.boxFaces = function (out, x, y, z, w, h, d, info, faces, tileOf) {
    // positions are stored ×16 (1/16 block precision) – the shader divides by 16
    var X0 = x * 16, Y0 = Math.round(y * 16), Z0 = z * 16, X1 = X0 + w * 16, Y1 = Y0 + Math.round(h * 16), Z1 = Z0 + d * 16;
    var hv = Math.max(1, Math.round(h * 16));
    for (var i = 0; i < faces.length; i++) {
      var f = faces[i], tile = tileOf(info, f), shade = SHADE[f], q;
      // uv in 1/16 units → stored as tile-local 0..16 in "uv16"; we use 16 = one repeat (shader divides)
      if (f === 0) q = [[X0, Y1, Z0, 0, 0], [X1, Y1, Z0, 16, 0], [X1, Y1, Z1, 16, 16], [X0, Y1, Z1, 0, 16]];
      else if (f === 1) q = [[X0, Y0, Z1, 0, 0], [X1, Y0, Z1, 16, 0], [X1, Y0, Z0, 16, 16], [X0, Y0, Z0, 0, 16]];
      else if (f === 2) q = [[X1, Y0, Z0, 0, 16], [X0, Y0, Z0, 16, 16], [X0, Y1, Z0, 16, 16 - hv], [X1, Y1, Z0, 0, 16 - hv]];
      else if (f === 3) q = [[X0, Y0, Z1, 0, 16], [X1, Y0, Z1, 16, 16], [X1, Y1, Z1, 16, 16 - hv], [X0, Y1, Z1, 0, 16 - hv]];
      else if (f === 4) q = [[X0, Y0, Z0, 0, 16], [X0, Y0, Z1, 16, 16], [X0, Y1, Z1, 16, 16 - hv], [X0, Y1, Z0, 0, 16 - hv]];
      else q = [[X1, Y0, Z1, 0, 16], [X1, Y0, Z0, 16, 16], [X1, Y1, Z0, 16, 16 - hv], [X1, Y1, Z1, 0, 16 - hv]];
      var order = f < 2 ? [0, 2, 1, 0, 3, 2] : [0, 1, 2, 0, 2, 3];
      for (var k = 0; k < 6; k++) { var p = q[order[k]]; out.push(p[0], p[1], p[2], shade, (p[3] | 0x80) | ((p[4] | 0x80) << 8), info.tint & 255, tile, 0); }
    }
  };
  Mesher.prototype.cross = function (out, x, y, z, tile, tint) {
    var X0 = x * 16 + 2, X1 = x * 16 + 14, Z0 = z * 16 + 2, Z1 = z * 16 + 14, Y0 = y * 16, Y1 = y * 16 + 16;
    var planes = [[[X0, Y0, Z0], [X1, Y0, Z1], [X1, Y1, Z1], [X0, Y1, Z0]], [[X0, Y0, Z1], [X1, Y0, Z0], [X1, Y1, Z0], [X0, Y1, Z1]]];
    var uv = [[0, 16], [16, 16], [16, 0], [0, 0]];
    for (var p = 0; p < 2; p++) for (var side = 0; side < 2; side++) {
      var order = side ? [0, 2, 1, 0, 3, 2] : [0, 1, 2, 0, 2, 3];
      for (var k = 0; k < 6; k++) { var c = planes[p][order[k]], t = uv[order[k]]; out.push(c[0], c[1], c[2], 220, (t[0] | 0x80) | ((t[1] | 0x80) << 8), tint & 255, tile, 0); }
    }
  };

  // ------------------------------------------------------------------ viewer
  function WorldViewer(container, options) {
    this.container = container;
    this.options = Object.assign({ distance: 4, caves: false, fly: true, mode: "map", fov: 75 }, options || {});
    this.transport = this.options.transport;
    this.chunks = new Map(); this.pending = new Set(); this.failed = new Map();
    this.meshQueue = []; this.players = []; this.alive = true; this.colorTiles = {};
    this.cam = { x: 0, y: 100, z: 0, yaw: 0, pitch: 0.35, vy: 0, ground: false };
    this.keys = {}; this.touch = { move: null, look: null, dx: 0, dz: 0 };
    this.mapView = { x: 0, z: 0, scale: 2 };
    this.tiles = new Map();
    this.build();
  }

  WorldViewer.prototype.chunk = function (cx, cz) { return this.chunks.get(cx + "," + cz) || null; };

  WorldViewer.prototype.build = function () {
    var self = this, c = this.container;
    c.style.position = "relative"; c.style.overflow = "hidden"; c.style.background = "#0b1020"; c.style.touchAction = "none";
    c.style.userSelect = "none"; c.style.webkitUserSelect = "none";
    this.canvas = el("canvas", { position: "absolute", inset: "0", width: "100%", height: "100%", display: "block" });
    this.map = el("canvas", { position: "absolute", inset: "0", width: "100%", height: "100%", display: "block" });
    this.labels = el("div", { position: "absolute", inset: "0", pointerEvents: "none", overflow: "hidden" });
    this.hud = el("div", { position: "absolute", left: "10px", right: "10px", top: "10px", display: "flex", gap: "8px", flexWrap: "wrap", alignItems: "center", zIndex: "3" });
    this.status = el("div", { position: "absolute", left: "10px", bottom: "10px", color: "#cfd6ea", font: "12px ui-monospace,SFMono-Regular,Menlo,monospace",
      background: "rgba(10,14,28,.65)", padding: "6px 9px", borderRadius: "10px", pointerEvents: "none", zIndex: "3", maxWidth: "70%" });
    this.side = el("div", { position: "absolute", right: "10px", top: "58px", bottom: "10px", width: "230px", overflowY: "auto", display: "none", zIndex: "3",
      background: "rgba(10,14,28,.78)", borderRadius: "14px", padding: "10px", color: "#fff", font: "13px system-ui,-apple-system,sans-serif", backdropFilter: "blur(12px)", webkitBackdropFilter: "blur(12px)" });
    c.append(this.canvas, this.map, this.labels, this.hud, this.status, this.side);
    this.worldSelect = el("select", { background: "rgba(20,26,44,.82)", color: "#fff", border: "1px solid rgba(255,255,255,.18)", borderRadius: "12px", padding: "8px", font: "600 13px system-ui,sans-serif" });
    this.worldSelect.addEventListener("change", function () { self.setWorld(self.worldSelect.value, true); });
    this.modeButton = button("3D betreten", function () { self.setMode(self.mode === "map" ? "3d" : "map"); });
    this.flyButton = button("Fliegen", function () { self.options.fly = !self.options.fly; self.flyButton.textContent = self.options.fly ? "Fliegen" : "Laufen"; self.cam.vy = 0; });
    this.caveButton = button("Höhlen aus", function () { self.options.caves = !self.options.caves; self.caveButton.textContent = self.options.caves ? "Höhlen an" : "Höhlen aus"; self.remeshAll(); });
    this.playersButton = button("Spieler", function () { self.side.style.display = self.side.style.display === "none" ? "block" : "none"; self.paintSide(); });
    this.distanceButton = button("Sicht " + this.options.distance, function () {
      var steps = [2, 3, 4, 6, 8, 10, 12].filter(function (v) { return v <= (self.maxDistance || 8); });
      var i = steps.indexOf(self.options.distance); self.options.distance = steps[(i + 1) % steps.length];
      self.distanceButton.textContent = "Sicht " + self.options.distance; self.unloadFar();
    });
    this.hud.append(this.worldSelect, this.modeButton, this.playersButton, this.flyButton, this.caveButton, this.distanceButton);
    this.buildTouch();
    this.bindInput();
    var ro = typeof ResizeObserver === "function" ? new ResizeObserver(function () { self.resize(); }) : null;
    if (ro) ro.observe(c); else window.addEventListener("resize", function () { self.resize(); });
    this.ro = ro;
  };

  WorldViewer.prototype.buildTouch = function () {
    var self = this;
    this.touchLayer = el("div", { position: "absolute", left: "0", right: "0", bottom: "0", height: "45%", pointerEvents: "none", zIndex: "2", display: "none" });
    this.stick = el("div", { position: "absolute", left: "24px", bottom: "34px", width: "120px", height: "120px", borderRadius: "60px", background: "rgba(255,255,255,.10)",
      border: "1px solid rgba(255,255,255,.25)", pointerEvents: "auto" });
    this.knob = el("div", { position: "absolute", left: "40px", top: "40px", width: "40px", height: "40px", borderRadius: "20px", background: "rgba(255,255,255,.45)" });
    this.stick.append(this.knob);
    var up = button("▲", function () { }, { position: "absolute", right: "24px", bottom: "110px", width: "64px", height: "56px", fontSize: "20px", pointerEvents: "auto" });
    var down = button("▼", function () { }, { position: "absolute", right: "24px", bottom: "40px", width: "64px", height: "56px", fontSize: "20px", pointerEvents: "auto" });
    function hold(btn, key) {
      btn.addEventListener("pointerdown", function (e) { e.preventDefault(); e.stopPropagation(); self.keys[key] = true; if (key === "Space" && !self.options.fly && self.cam.ground) self.cam.vy = 8.5; });
      ["pointerup", "pointercancel", "pointerleave"].forEach(function (n) { btn.addEventListener(n, function () { self.keys[key] = false; }); });
    }
    hold(up, "Space"); hold(down, "ShiftLeft");
    this.touchLayer.append(this.stick, up, down);
    this.container.append(this.touchLayer);
    var stickId = null;
    this.stick.addEventListener("pointerdown", function (e) { e.preventDefault(); e.stopPropagation(); stickId = e.pointerId; self.stick.setPointerCapture(e.pointerId); move(e); });
    function move(e) {
      if (e.pointerId !== stickId) return;
      var r = self.stick.getBoundingClientRect(), dx = e.clientX - (r.left + 60), dy = e.clientY - (r.top + 60), len = Math.hypot(dx, dy), max = 46;
      if (len > max) { dx = dx / len * max; dy = dy / len * max; }
      self.knob.style.left = (40 + dx) + "px"; self.knob.style.top = (40 + dy) + "px";
      self.touch.dx = dx / max; self.touch.dz = dy / max;
    }
    this.stick.addEventListener("pointermove", move);
    ["pointerup", "pointercancel"].forEach(function (n) { self.stick.addEventListener(n, function (e) { if (e.pointerId !== stickId) return; stickId = null; self.touch.dx = 0; self.touch.dz = 0; self.knob.style.left = "40px"; self.knob.style.top = "40px"; }); });
  };

  WorldViewer.prototype.bindInput = function () {
    var self = this, c = this.container, drag = null, pinch = new Map(), pinchStart = 0, scaleStart = 1;
    this.onKey = function (e) {
      if (!self.alive || self.mode !== "3d") return;
      var t = e.target; if (t && (t.tagName === "INPUT" || t.tagName === "TEXTAREA" || t.tagName === "SELECT")) return;
      var down = e.type === "keydown";
      self.keys[e.code] = down;
      if (down && e.code === "Space" && !self.options.fly && self.cam.ground) self.cam.vy = 8.5;
      if (down && e.code === "KeyF") self.flyButton.click();
      if (["Space", "ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight"].indexOf(e.code) >= 0) e.preventDefault();
    };
    window.addEventListener("keydown", this.onKey); window.addEventListener("keyup", this.onKey);
    this.onMouse = function (e) {
      if (document.pointerLockElement !== self.canvas || self.mode !== "3d") return;
      self.cam.yaw += e.movementX * 0.0025; self.cam.pitch = clamp(self.cam.pitch + e.movementY * 0.0025, -1.55, 1.55);
    };
    document.addEventListener("mousemove", this.onMouse);
    c.addEventListener("pointerdown", function (e) {
      if (e.target !== self.canvas && e.target !== self.map) return;
      if (self.mode === "3d" && e.pointerType === "mouse") { if (self.canvas.requestPointerLock) self.canvas.requestPointerLock(); return; }
      pinch.set(e.pointerId, { x: e.clientX, y: e.clientY });
      if (pinch.size === 2) { var pts = Array.from(pinch.values()); pinchStart = Math.hypot(pts[0].x - pts[1].x, pts[0].y - pts[1].y); scaleStart = self.mapView.scale; drag = null; return; }
      drag = { id: e.pointerId, x: e.clientX, y: e.clientY, moved: 0, t: Date.now() };
      try { c.setPointerCapture(e.pointerId); } catch (err) { /* ignore */ }
    });
    c.addEventListener("pointermove", function (e) {
      if (pinch.has(e.pointerId)) pinch.set(e.pointerId, { x: e.clientX, y: e.clientY });
      if (pinch.size === 2 && self.mode === "map") {
        var pts = Array.from(pinch.values()), dist = Math.hypot(pts[0].x - pts[1].x, pts[0].y - pts[1].y);
        if (pinchStart > 0) self.mapView.scale = clamp(scaleStart * dist / pinchStart, 0.125, 12);
        return;
      }
      if (!drag || drag.id !== e.pointerId) return;
      var dx = e.clientX - drag.x, dy = e.clientY - drag.y; drag.x = e.clientX; drag.y = e.clientY; drag.moved += Math.abs(dx) + Math.abs(dy);
      if (self.mode === "map") { self.mapView.x -= dx / self.mapView.scale; self.mapView.z -= dy / self.mapView.scale; self.following = null; }
      else { self.cam.yaw += dx * 0.006; self.cam.pitch = clamp(self.cam.pitch + dy * 0.006, -1.55, 1.55); }
    });
    function end(e) {
      pinch.delete(e.pointerId); if (pinch.size < 2) pinchStart = 0;
      if (!drag || drag.id !== e.pointerId) return;
      if (self.mode === "map" && drag.moved < 6 && Date.now() - drag.t < 400) self.mapClick(e);
      drag = null;
    }
    c.addEventListener("pointerup", end); c.addEventListener("pointercancel", end);
    c.addEventListener("wheel", function (e) {
      if (self.mode !== "map") return; e.preventDefault();
      var r = self.map.getBoundingClientRect(), mx = e.clientX - r.left - r.width / 2, my = e.clientY - r.top - r.height / 2;
      var before = { x: self.mapView.x + mx / self.mapView.scale, z: self.mapView.z + my / self.mapView.scale };
      self.mapView.scale = clamp(self.mapView.scale * Math.pow(1.0015, -e.deltaY), 0.125, 12);
      self.mapView.x = before.x - mx / self.mapView.scale; self.mapView.z = before.z - my / self.mapView.scale;
    }, { passive: false });
  };

  WorldViewer.prototype.resize = function () {
    var dpr = Math.min(window.devicePixelRatio || 1, 2), r = this.container.getBoundingClientRect();
    var w = Math.max(1, Math.round(r.width * dpr)), h = Math.max(1, Math.round(r.height * dpr));
    // 3D renders at a slightly lower resolution on phones to save battery and memory.
    var scale3d = (window.devicePixelRatio || 1) > 2 ? 0.75 : 1;
    if (this.canvas.width !== Math.round(w * scale3d)) { this.canvas.width = Math.round(w * scale3d); this.canvas.height = Math.round(h * scale3d); }
    if (this.map.width !== w) { this.map.width = w; this.map.height = h; }
    this.dpr = dpr;
  };

  WorldViewer.prototype.start = async function () {
    var self = this;
    this.resize();
    this.setStatus("Lade Welten …");
    this.info = await this.transport.json("world/info");
    this.maxDistance = this.info.maxRenderDistance || 8;
    this.options.distance = Math.min(this.options.distance, this.maxDistance);
    this.distanceButton.textContent = "Sicht " + this.options.distance;
    this.worldSelect.innerHTML = "";
    (this.info.worlds || []).forEach(function (w) { var o = el("option", null, w.name + " · " + w.players); o.value = w.name; self.worldSelect.append(o); });
    var first = (this.info.players || [])[0];
    var initial = this.options.world || (first ? first.world : (this.info.worlds[0] || {}).name);
    this.worldSelect.value = initial;
    this.setWorld(initial, false);
    if (this.options.focus) this.focusPlayer(this.options.focus);
    else if (first && first.world === initial) { this.mapView.x = first.x; this.mapView.z = first.z; }
    this.setMode(this.options.mode === "3d" ? "3d" : "map");
    this.loadTexturesRetry();
    this.pollPlayers();
    this.loop = this.frame.bind(this);
    this.last = performance.now();
    requestAnimationFrame(this.loop);
  };

  /** 10.28.1: textures are required for 3D – a busy server (503/429) must not leave the view empty. */
  WorldViewer.prototype.loadTexturesRetry = async function () {
    for (var attempt = 0; this.alive && !this.registry; attempt++) {
      try { await this.loadTextures(); return; }
      catch (e) {
        this.setStatus("Texturen: " + (e && e.message || e) + " – neuer Versuch …");
        await new Promise(function (ok) { setTimeout(ok, Math.min(30000, 2000 * Math.pow(1.6, attempt))); });
      }
    }
  };

  /** Rate limits and busy answers pause all chunk requests for a moment instead of hammering the server. */
  function throttled(e) {
    var m = String(e && e.message || e || "");
    return (e && (e.status === 429 || e.status === 503)) || /429|503|zu viele|limit|ausgelastet|vorbereitet/i.test(m);
  }

  WorldViewer.prototype.setStatus = function (text) { this.status.textContent = text; };

  WorldViewer.prototype.setWorld = function (name, reset) {
    this.worldName = name;
    var w = (this.info.worlds || []).find(function (x) { return x.name === name; }) || {};
    this.worldInfo = w;
    if (reset !== false) {
      this.clearChunks(); this.tiles.clear();
      if (w.spawn) { this.mapView.x = w.spawn.x; this.mapView.z = w.spawn.z; this.cam.x = w.spawn.x + 0.5; this.cam.z = w.spawn.z + 0.5; this.cam.y = w.spawn.y + 2; }
    } else if (w.spawn) { this.mapView.x = w.spawn.x; this.mapView.z = w.spawn.z; this.cam.x = w.spawn.x + 0.5; this.cam.z = w.spawn.z + 0.5; this.cam.y = w.spawn.y + 2; }
    this.sky = w.environment === "nether" ? [0.20, 0.05, 0.05] : w.environment === "the_end" ? [0.08, 0.06, 0.12] : [0.62, 0.78, 0.98];
  };

  WorldViewer.prototype.setMode = function (mode) {
    this.mode = mode;
    var three = mode === "3d";
    this.canvas.style.display = three ? "block" : "none";
    this.map.style.display = three ? "none" : "block";
    this.modeButton.textContent = three ? "Karte" : "3D betreten";
    this.flyButton.style.display = three ? "" : "none"; this.caveButton.style.display = three ? "" : "none"; this.distanceButton.style.display = three ? "" : "none";
    var coarse = window.matchMedia && window.matchMedia("(pointer: coarse)").matches;
    this.touchLayer.style.display = three && (coarse || this.options.touch) ? "block" : "none";
    if (three) {
      if (!this.gl) { try { this.initGL(); } catch (e) { this.setStatus("3D nicht verfügbar: " + e.message); this.setMode("map"); return; } }
      if (this.mapView && !this.enteredAt) { this.cam.x = this.mapView.x; this.cam.z = this.mapView.z; }
      this.enteredAt = Date.now();
    } else { this.enteredAt = 0; if (document.exitPointerLock && document.pointerLockElement) document.exitPointerLock(); }
    this.labels.innerHTML = "";
  };

  // ------------------------------------------------------------------ data
  WorldViewer.prototype.loadTextures = async function () {
    var blocks = await this.transport.json("world/blocks");
    var registry = new Registry(blocks);
    var bytes = await this.transport.bytes("world/atlas");
    var img;
    try { img = await decodePng(bytes); } catch (e) { throw new Error("Atlas konnte nicht geladen werden"); }
    // client side colour tiles for unknown blocks go into extra rows of a copy of the atlas
    this.atlasImage = img;
    this.atlasRows = Math.max(1, Math.round(registry.height / registry.tile));
    this.extraStart = registry.columns * this.atlasRows;
    this.atlasCanvas = el("canvas"); this.atlasCanvas.width = registry.width; this.atlasCanvas.height = registry.height + 16 * 8;
    this.atlasCanvas.getContext("2d").drawImage(img, 0, 0);
    this.atlasDirty = true;
    this.registry = registry;
    this.remeshAll();
  };

  WorldViewer.prototype.colorTile = function (rgb) {
    var key = rgb.join(","), t = this.colorTiles[key];
    if (t !== undefined) return t;
    var index = Object.keys(this.colorTiles).length;
    var cols = this.registry ? this.registry.columns : 64, start = this.extraStart || 0;
    if (index >= cols * 8) return 0;
    t = start + index; this.colorTiles[key] = t;
    if (this.atlasCanvas) {
      var g = this.atlasCanvas.getContext("2d"), x = (t % cols) * 16, y = Math.floor(t / cols) * 16;
      g.fillStyle = "rgb(" + key + ")"; g.fillRect(x, y, 16, 16);
      this.atlasDirty = true;
    }
    return t;
  };

  WorldViewer.prototype.clearChunks = function () {
    var gl = this.gl;
    this.chunks.forEach(function (c) { if (gl && c.mesh) { gl.deleteBuffer(c.mesh.buf); if (c.mesh.wbuf) gl.deleteBuffer(c.mesh.wbuf); } });
    this.chunks.clear(); this.pending.clear(); this.meshQueue = [];
  };

  WorldViewer.prototype.remeshAll = function () { var self = this; this.chunks.forEach(function (c) { self.queueMesh(c); }); };
  WorldViewer.prototype.queueMesh = function (c) { if (c && !c.queued) { c.queued = true; this.meshQueue.push(c); } };

  WorldViewer.prototype.wanted = function () {
    var r = this.options.distance, ccx = Math.floor(this.cam.x / 16), ccz = Math.floor(this.cam.z / 16), out = [];
    for (var dz = -r; dz <= r; dz++) for (var dx = -r; dx <= r; dx++) if (dx * dx + dz * dz <= r * r + 1) out.push([ccx + dx, ccz + dz, dx * dx + dz * dz]);
    // look direction first
    var fx = -Math.sin(this.cam.yaw), fz = Math.cos(this.cam.yaw);
    out.sort(function (a, b) {
      var da = a[2] - ((a[0] - ccx) * fx + (a[1] - ccz) * fz) * 0.8, db = b[2] - ((b[0] - ccx) * fx + (b[1] - ccz) * fz) * 0.8;
      return da - db;
    });
    return out;
  };

  WorldViewer.prototype.pump = function () {
    if (!this.registry || this.mode !== "3d") return;
    var self = this, now = Date.now();
    if (now < (this.pauseUntil || 0)) return;
    var batch = (this.info && this.info.batch) || 0;
    var max = batch ? 2 : 3;
    if ((this.inflight || 0) >= max) return;
    var list = this.wanted(), group = [];
    for (var i = 0; i < list.length && (this.inflight || 0) < max; i++) {
      var key = list[i][0] + "," + list[i][1];
      if (this.chunks.has(key) || this.pending.has(key)) continue;
      var f = this.failed.get(key); if (f && now - f < 8000) continue;
      if (!batch) { this.fetchChunk(list[i][0], list[i][1], key); continue; }
      group.push([list[i][0], list[i][1], key]);
      if (group.length >= batch) { this.fetchBatch(group); group = []; }
    }
    if (group.length && (this.inflight || 0) < max) this.fetchBatch(group);
    void self;
  };

  WorldViewer.prototype.backoff = function (e) {
    if (!throttled(e)) return;
    this.pauseStep = Math.min(20000, (this.pauseStep || 1000) * 2);
    this.pauseUntil = Date.now() + this.pauseStep;
    this.setStatus("Server bremst – lade gleich weiter …");
  };

  WorldViewer.prototype.accept = async function (cx, cz, key, raw) {
    var data = parseChunk(await gunzip(raw));
    this.chunks.set(key, data);
    this.queueMesh(data);
    var n = [this.chunk(cx + 1, cz), this.chunk(cx - 1, cz), this.chunk(cx, cz + 1), this.chunk(cx, cz - 1)];
    for (var i = 0; i < 4; i++) if (n[i] && n[i].mesh) this.queueMesh(n[i]);
  };

  /** 10.28.1: up to info.batch chunks per request ("SXWB" frame, big-endian). */
  WorldViewer.prototype.fetchBatch = async function (group) {
    var world = this.worldName, self = this;
    group.forEach(function (g) { self.pending.add(g[2]); });
    this.inflight = (this.inflight || 0) + 1;
    try {
      var list = group.map(function (g) { return g[0] + "," + g[1]; }).join(";");
      var raw = await this.transport.bytes("world/chunks", { world: world, list: list });
      if (!this.alive || world !== this.worldName) return;
      var v = new DataView(raw.buffer, raw.byteOffset, raw.byteLength);
      if (String.fromCharCode(raw[0], raw[1], raw[2], raw[3]) !== "SXWB") throw new Error("Ungültige Chunkantwort");
      var count = v.getInt32(4), off = 8, got = {};
      for (var i = 0; i < count; i++) {
        var cx = v.getInt32(off), cz = v.getInt32(off + 4), len = v.getInt32(off + 8); off += 12;
        var key = cx + "," + cz;
        if (len > 0) { await this.accept(cx, cz, key, raw.subarray(off, off + len)); got[key] = 1; }
        off += len;
      }
      group.forEach(function (g) { if (!got[g[2]]) self.failed.set(g[2], Date.now()); });
      this.pauseStep = 0;
    } catch (e) {
      group.forEach(function (g) { self.failed.set(g[2], Date.now()); });
      this.backoff(e);
    } finally {
      group.forEach(function (g) { self.pending.delete(g[2]); });
      this.inflight--;
    }
  };

  WorldViewer.prototype.fetchChunk = async function (cx, cz, key) {
    var world = this.worldName;
    this.pending.add(key);
    this.inflight = (this.inflight || 0) + 1;
    try {
      var raw = await this.transport.bytes("world/chunk", { world: world, cx: cx, cz: cz });
      if (!this.alive || world !== this.worldName) return;
      await this.accept(cx, cz, key, raw);
      this.pauseStep = 0;
    } catch (e) {
      this.failed.set(key, Date.now());
      this.backoff(e);
    } finally { this.pending.delete(key); this.inflight--; }
  };

  WorldViewer.prototype.unloadFar = function () {
    var r = this.options.distance + 2, ccx = Math.floor(this.cam.x / 16), ccz = Math.floor(this.cam.z / 16), gl = this.gl, self = this;
    this.chunks.forEach(function (c, key) {
      if (Math.abs(c.cx - ccx) > r || Math.abs(c.cz - ccz) > r) {
        if (gl && c.mesh) { gl.deleteBuffer(c.mesh.buf); if (c.mesh.wbuf) gl.deleteBuffer(c.mesh.wbuf); }
        self.chunks.delete(key);
      }
    });
  };

  WorldViewer.prototype.pollPlayers = async function () {
    var self = this;
    while (this.alive) {
      try {
        var r = await this.transport.json("world/players", { world: "" });
        var now = performance.now();
        var prev = {}; (this.players || []).forEach(function (p) { prev[p.uuid] = p; });
        this.players = (r.players || []).map(function (p) {
          var o = prev[p.uuid]; p.fromX = o ? o.drawX : p.x; p.fromY = o ? o.drawY : p.y; p.fromZ = o ? o.drawZ : p.z; p.t0 = now; return p;
        });
        if (this.following) { var f = this.players.find(function (p) { return p.uuid === self.following; }); if (f && f.world !== this.worldName) { this.worldSelect.value = f.world; this.setWorld(f.world, true); } }
        if (this.side.style.display !== "none") this.paintSide();
      } catch (e) { /* keep polling */ }
      await new Promise(function (ok) { setTimeout(ok, self.mode === "3d" ? 1000 : 1500); });
    }
  };

  WorldViewer.prototype.focusPlayer = function (uuidOrName) {
    var p = (this.players.length ? this.players : this.info.players || []).find(function (x) { return x.uuid === uuidOrName || x.name.toLowerCase() === String(uuidOrName).toLowerCase(); });
    if (!p) return;
    if (p.world !== this.worldName) { this.worldSelect.value = p.world; this.setWorld(p.world, true); }
    this.following = p.uuid;
    this.mapView.x = p.x; this.mapView.z = p.z;
    this.cam.x = p.x; this.cam.y = p.y + 1.62; this.cam.z = p.z; this.cam.yaw = (p.yaw || 0) * Math.PI / 180; this.cam.pitch = (p.pitch || 0) * Math.PI / 180;
  };

  WorldViewer.prototype.paintSide = function () {
    var self = this, s = this.side; s.innerHTML = "";
    s.append(el("div", { font: "700 14px system-ui,sans-serif", marginBottom: "8px" }, "Spieler online (" + this.players.length + ")"));
    this.players.slice().sort(function (a, b) { return a.name.localeCompare(b.name); }).forEach(function (p) {
      var row = el("div", { display: "flex", alignItems: "center", gap: "8px", padding: "7px 6px", borderRadius: "10px", cursor: "pointer", background: self.following === p.uuid ? "rgba(120,160,255,.25)" : "transparent" });
      var dot = el("span", { width: "10px", height: "10px", borderRadius: "5px", background: self.playerColor(p), flex: "none" });
      var name = el("span", { flex: "1", overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }, p.name + (p.vanished ? " (Vanish)" : ""));
      var where = el("span", { opacity: ".6", fontSize: "11px" }, p.world === self.worldName ? Math.round(p.x) + " " + Math.round(p.z) : p.world);
      row.append(dot, name, where);
      row.addEventListener("click", function () { self.focusPlayer(p.uuid); self.paintSide(); });
      s.append(row);
    });
    if (this.options.canTeleport && this.mode === "3d") {
      s.append(el("div", { marginTop: "10px", opacity: ".7", fontSize: "12px" }, "Teleport: Spieler wählen, dann „Zu mir“."));
      if (this.following) s.append(button("Zu meiner Kamera teleportieren", async function () {
        try { await self.transport.post("world", { operation: "teleport", player: self.following, world: self.worldName, x: self.cam.x, y: self.cam.y - 1.62, z: self.cam.z }); self.setStatus("Teleportiert."); }
        catch (e) { self.setStatus("Teleport fehlgeschlagen: " + e.message); }
      }, { width: "100%", marginTop: "6px" }));
    }
  };

  WorldViewer.prototype.playerColor = function (p) { var h = hash(p.uuid) % 360; return "hsl(" + h + ",80%,60%)"; };

  // ------------------------------------------------------------------ 2D map
  WorldViewer.prototype.mapClick = function (e) {
    var r = this.map.getBoundingClientRect(), mx = e.clientX - r.left - r.width / 2, my = e.clientY - r.top - r.height / 2;
    var wx = this.mapView.x + mx / this.mapView.scale, wz = this.mapView.z + my / this.mapView.scale;
    // click near a player → follow
    var self = this, hit = null;
    this.players.forEach(function (p) { if (p.world !== self.worldName) return; var dx = (p.x - wx) * self.mapView.scale, dz = (p.z - wz) * self.mapView.scale; if (dx * dx + dz * dz < 300) hit = p; });
    if (hit) { this.focusPlayer(hit.uuid); return; }
    this.cam.x = wx; this.cam.z = wz; this.cam.y = Math.max(this.cam.y, 90);
    this.marker = { x: wx, z: wz, t: Date.now() };
    this.setStatus("Ziel " + Math.round(wx) + " / " + Math.round(wz) + " – „3D betreten“ startet dort.");
    this.enteredAt = 0;
  };

  WorldViewer.prototype.tileImage = function (tx, tz) {
    var key = this.worldName + ":" + tx + "," + tz, t = this.tiles.get(key), self = this;
    if (t) { t.used = Date.now(); return t.img; }
    if (this.tileLoads >= 4) return null;
    t = { img: null, used: Date.now() }; this.tiles.set(key, t);
    this.tileLoads = (this.tileLoads || 0) + 1;
    this.transport.bytes("world/tile", { world: this.worldName, tx: tx, tz: tz }).then(function (bytes) {
      return decodePng(bytes).then(function (img) { t.img = img; });
    }).catch(function () { setTimeout(function () { self.tiles.delete(key); }, 5000); })
      .finally(function () { self.tileLoads--; });
    if (this.tiles.size > 96) {
      var oldest = Array.from(this.tiles.entries()).sort(function (a, b) { return a[1].used - b[1].used; }).slice(0, this.tiles.size - 96);
      oldest.forEach(function (o) { self.tiles.delete(o[0]); });
    }
    return null;
  };

  WorldViewer.prototype.drawMap = function () {
    var g = this.map.getContext("2d"), W = this.map.width, H = this.map.height, dpr = this.dpr || 1, s = this.mapView.scale * dpr, self = this;
    g.fillStyle = "#0b1020"; g.fillRect(0, 0, W, H);
    g.imageSmoothingEnabled = this.mapView.scale < 1;
    var left = this.mapView.x - W / 2 / s, top = this.mapView.z - H / 2 / s;
    var t0x = Math.floor(left / 128), t0z = Math.floor(top / 128), t1x = Math.floor((left + W / s) / 128), t1z = Math.floor((top + H / s) / 128);
    for (var tz = t0z; tz <= t1z; tz++) for (var tx = t0x; tx <= t1x; tx++) {
      var img = this.tileImage(tx, tz);
      var px = (tx * 128 - left) * s, pz = (tz * 128 - top) * s;
      if (img) g.drawImage(img, Math.floor(px), Math.floor(pz), Math.ceil(128 * s) + 1, Math.ceil(128 * s) + 1);
      else { g.fillStyle = "rgba(255,255,255,.03)"; g.fillRect(px + 1, pz + 1, 128 * s - 2, 128 * s - 2); }
    }
    // grid / coordinates
    g.fillStyle = "rgba(255,255,255,.55)"; g.font = (11 * dpr) + "px ui-monospace,monospace";
    g.fillText(Math.round(this.mapView.x) + " / " + Math.round(this.mapView.z) + "  ·  " + (this.mapView.scale >= 1 ? this.mapView.scale.toFixed(1) + " px/Block" : "1:" + Math.round(1 / this.mapView.scale)), 10 * dpr, H - 34 * dpr);
    if (this.marker) {
      var mx = (this.marker.x - left) * s, mz = (this.marker.z - top) * s;
      g.strokeStyle = "#ffd34d"; g.lineWidth = 2 * dpr; g.beginPath(); g.arc(mx, mz, 9 * dpr, 0, Math.PI * 2); g.stroke();
    }
    var now = performance.now();
    this.players.forEach(function (p) {
      if (p.world !== self.worldName) return;
      var k = clamp((now - p.t0) / 1500, 0, 1), x = p.fromX + (p.x - p.fromX) * k, z = p.fromZ + (p.z - p.fromZ) * k;
      p.drawX = x; p.drawY = p.y; p.drawZ = z;
      var px = (x - left) * s, pz = (z - top) * s, yaw = (p.yaw || 0) * Math.PI / 180;
      g.save(); g.translate(px, pz); g.rotate(yaw);
      g.fillStyle = self.playerColor(p); g.strokeStyle = "#000"; g.lineWidth = 1.5 * dpr;
      g.beginPath(); g.moveTo(0, 9 * dpr); g.lineTo(6 * dpr, -6 * dpr); g.lineTo(0, -3 * dpr); g.lineTo(-6 * dpr, -6 * dpr); g.closePath(); g.fill(); g.stroke();
      g.restore();
      g.font = "600 " + (12 * dpr) + "px system-ui,sans-serif"; g.textAlign = "center";
      g.lineWidth = 3 * dpr; g.strokeStyle = "rgba(0,0,0,.75)"; g.strokeText(p.name, px, pz - 13 * dpr); g.fillStyle = "#fff"; g.fillText(p.name, px, pz - 13 * dpr); g.textAlign = "left";
    });
    if (this.following) { var f = this.players.find(function (p) { return p.uuid === self.following; }); if (f && f.world === this.worldName && f.drawX !== undefined) { this.mapView.x += (f.drawX - this.mapView.x) * 0.15; this.mapView.z += (f.drawZ - this.mapView.z) * 0.15; } }
    this.setStatus(this.worldName + " · " + this.players.filter(function (p) { return p.world === self.worldName; }).length + " Spieler · Tippen: Spieler folgen oder Ziel setzen");
  };

  // ------------------------------------------------------------------ 3D
  WorldViewer.prototype.initGL = function () {
    var gl = this.canvas.getContext("webgl2", { antialias: false, powerPreference: "high-performance" }) || this.canvas.getContext("webgl", { antialias: false });
    if (!gl) throw new Error("WebGL wird nicht unterstützt");
    this.gl = gl;
    this.prog = compile(gl, VS, FS); this.boxProg = compile(gl, BOX_VS, BOX_FS);
    var p = this.prog;
    this.loc = { aPos: gl.getAttribLocation(p, "aPos"), aUv: gl.getAttribLocation(p, "aUv"), aTile: gl.getAttribLocation(p, "aTile"),
      uMvp: gl.getUniformLocation(p, "uMvp"), uOrigin: gl.getUniformLocation(p, "uOrigin"), uAtlas: gl.getUniformLocation(p, "uAtlas"), uTint: gl.getUniformLocation(p, "uTint"),
      uCam: gl.getUniformLocation(p, "uCam"), uTex: gl.getUniformLocation(p, "uTex"), uFog: gl.getUniformLocation(p, "uFog"), uFogRange: gl.getUniformLocation(p, "uFogRange"), uAlpha: gl.getUniformLocation(p, "uAlpha") };
    this.bloc = { aPos: gl.getAttribLocation(this.boxProg, "aPos"), aCol: gl.getAttribLocation(this.boxProg, "aCol"), uMvp: gl.getUniformLocation(this.boxProg, "uMvp") };
    this.tex = gl.createTexture();
    this.boxBuf = gl.createBuffer();
    gl.enable(gl.DEPTH_TEST); gl.enable(gl.CULL_FACE); gl.cullFace(gl.BACK); gl.frontFace(gl.CCW);
  };

  WorldViewer.prototype.uploadAtlas = function () {
    var gl = this.gl; if (!gl || !this.atlasCanvas || !this.atlasDirty) return;
    gl.bindTexture(gl.TEXTURE_2D, this.tex);
    gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, this.atlasCanvas);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
    this.atlasDirty = false;
  };

  WorldViewer.prototype.meshSome = function (budget) {
    if (!this.registry || !this.gl) return;
    var start = performance.now(), gl = this.gl, mesher = this.mesher || (this.mesher = new Mesher(this));
    var ccx = Math.floor(this.cam.x / 16), ccz = Math.floor(this.cam.z / 16);
    this.meshQueue.sort(function (a, b) { return (Math.abs(a.cx - ccx) + Math.abs(a.cz - ccz)) - (Math.abs(b.cx - ccx) + Math.abs(b.cz - ccz)); });
    while (this.meshQueue.length && performance.now() - start < budget) {
      var c = this.meshQueue.shift(); c.queued = false;
      if (this.chunks.get(c.cx + "," + c.cz) !== c) continue;
      var m = mesher.build(c);
      if (c.mesh) { gl.deleteBuffer(c.mesh.buf); if (c.mesh.wbuf) gl.deleteBuffer(c.mesh.wbuf); }
      var buf = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, buf); gl.bufferData(gl.ARRAY_BUFFER, m.opaque, gl.STATIC_DRAW);
      var wbuf = null; if (m.water) { wbuf = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, wbuf); gl.bufferData(gl.ARRAY_BUFFER, m.water, gl.STATIC_DRAW); }
      c.mesh = { buf: buf, count: m.count, wbuf: wbuf, wcount: m.waterCount };
    }
  };

  WorldViewer.prototype.blockAt = function (x, y, z) {
    var c = this.chunk(Math.floor(x / 16), Math.floor(z / 16));
    if (!c) return -1;
    var ly = Math.floor(y) - c.minY; if (ly < 0) return 1; if (ly >= c.height) return 0;
    var info = (c.infos || [])[c.blocks[(ly << 8) | ((Math.floor(z) & 15) << 4) | (Math.floor(x) & 15)]];
    if (!info) return 0;
    return info.kind;
  };
  WorldViewer.prototype.solid = function (x, y, z) { var k = this.blockAt(x, y, z); return k === 1 || k === 2 || k === 3 || k === 5 || k === -1 && !this.options.fly; };

  WorldViewer.prototype.physics = function (dt) {
    var c = this.cam, k = this.keys, speed = (k.ControlLeft || k.ControlRight ? 2 : 1) * (this.options.fly ? 11 : 4.3);
    var fwd = (k.KeyW || k.ArrowUp ? 1 : 0) - (k.KeyS || k.ArrowDown ? 1 : 0) - this.touch.dz;
    var strafe = (k.KeyD || k.ArrowRight ? 1 : 0) - (k.KeyA || k.ArrowLeft ? 1 : 0) + this.touch.dx;
    var fx = -Math.sin(c.yaw), fz = Math.cos(c.yaw), rx = -Math.cos(c.yaw), rz = -Math.sin(c.yaw);
    var mx = (fx * fwd + rx * strafe) * speed * dt, mz = (fz * fwd + rz * strafe) * speed * dt, my = 0;
    if (this.options.fly) {
      my = ((k.Space ? 1 : 0) - (k.ShiftLeft || k.ShiftRight || k.KeyC ? 1 : 0)) * speed * dt;
      c.vy = 0;
    } else {
      var loaded = this.blockAt(c.x, c.y - 1.7, c.z) !== -1;
      if (loaded) c.vy = Math.max(-40, c.vy - 28 * dt); else c.vy = 0;
      my = c.vy * dt;
    }
    var self = this;
    function free(x, y, z) {
      if (self.options.fly && self.options.noclip) return true;
      for (var dy = 0; dy < 2; dy++) for (var ox = -0.3; ox <= 0.3; ox += 0.6) for (var oz = -0.3; oz <= 0.3; oz += 0.6)
        if (self.solid(x + ox, y - 1.62 + dy * 0.9 + (dy ? 0.75 : 0.01), z + oz)) return false;
      return true;
    }
    if (free(c.x + mx, c.y, c.z)) c.x += mx;
    if (free(c.x, c.y, c.z + mz)) c.z += mz;
    c.ground = false;
    if (free(c.x, c.y + my, c.z)) c.y += my;
    else { if (my < 0) { c.ground = true; c.y = Math.floor(c.y - 1.62 + my) + 1 + 1.62 + 0.001; } c.vy = 0; }
    // auto step up one block while walking
    if (!this.options.fly && c.ground && (mx || mz) && !free(c.x + mx * 3, c.y, c.z + mz * 3) && free(c.x + mx * 3, c.y + 1.05, c.z + mz * 3)) c.vy = 7.2;
    var minY = (this.worldInfo && this.worldInfo.minY) || -64, maxY = (this.worldInfo && this.worldInfo.maxY) || 320;
    c.y = clamp(c.y, minY + 2, maxY + 64);
    if (this.following && (fwd || strafe || my)) this.following = null;
    if (this.following) {
      var f = this.players.find(function (p) { return p.uuid === self.following; });
      if (f && f.world === this.worldName) { c.x += (f.x - c.x) * 0.2; c.y += (f.y + 1.62 - c.y) * 0.2; c.z += (f.z - c.z) * 0.2; }
    }
  };

  WorldViewer.prototype.draw3d = function () {
    var gl = this.gl, W = this.canvas.width, H = this.canvas.height, L = this.loc, self = this;
    this.uploadAtlas();
    gl.viewport(0, 0, W, H);
    var sky = this.sky || [0.6, 0.75, 0.95];
    gl.clearColor(sky[0], sky[1], sky[2], 1); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
    if (!this.registry) { this.setStatus("Lade Texturen …"); return; }
    var dist = this.options.distance * 16;
    var proj = perspective(this.options.fov * Math.PI / 180, W / H, 0.05, dist + 48), mv = view(this.cam.x, this.cam.y, this.cam.z, this.cam.yaw, this.cam.pitch);
    var mvp = multiply(proj, mv);
    this.mvp = mvp;
    gl.useProgram(this.prog);
    gl.uniformMatrix4fv(L.uMvp, false, mvp);
    gl.uniform2f(L.uAtlas, this.registry.columns, this.atlasCanvas.height / 16);
    gl.uniform3fv(L.uTint, new Float32Array([1, 1, 1, 0.49, 0.74, 0.42, 0.37, 0.65, 0.25, 0.25, 0.46, 0.89, 0.38, 0.60, 0.38, 0.50, 0.65, 0.33]));
    gl.uniform3f(L.uCam, this.cam.x, this.cam.y, this.cam.z);
    gl.uniform3f(L.uFog, sky[0], sky[1], sky[2]); gl.uniform2f(L.uFogRange, dist * 0.55, dist);
    gl.uniform1f(L.uAlpha, 1);
    gl.activeTexture(gl.TEXTURE0); gl.bindTexture(gl.TEXTURE_2D, this.tex); gl.uniform1i(L.uTex, 0);
    gl.enableVertexAttribArray(L.aPos); gl.enableVertexAttribArray(L.aUv); gl.enableVertexAttribArray(L.aTile);
    var fx = -Math.sin(this.cam.yaw) * Math.cos(this.cam.pitch), fz = Math.cos(this.cam.yaw) * Math.cos(this.cam.pitch);
    var drawn = 0, faces = 0, waters = [];
    function bind(buf) {
      gl.bindBuffer(gl.ARRAY_BUFFER, buf);
      gl.vertexAttribPointer(L.aPos, 4, gl.SHORT, false, 16, 0);
      gl.vertexAttribPointer(L.aUv, 4, gl.UNSIGNED_BYTE, false, 16, 8);
      gl.vertexAttribPointer(L.aTile, 2, gl.UNSIGNED_SHORT, false, 16, 12);
    }
    this.chunks.forEach(function (c) {
      if (!c.mesh) return;
      var dx = c.cx * 16 + 8 - self.cam.x, dz = c.cz * 16 + 8 - self.cam.z, d = Math.hypot(dx, dz);
      if (d > dist + 24) return;
      if (d > 24 && (dx * fx + dz * fz) / d < -0.55 && Math.abs(self.cam.pitch) < 1.1) return; // behind the camera
      gl.uniform3f(L.uOrigin, c.cx * 16, 0, c.cz * 16);
      if (c.mesh.count) { bind(c.mesh.buf); gl.drawArrays(gl.TRIANGLES, 0, c.mesh.count); drawn++; faces += c.mesh.count / 6; }
      if (c.mesh.wbuf) waters.push(c);
    });
    if (waters.length) {
      gl.enable(gl.BLEND); gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA); gl.depthMask(false); gl.disable(gl.CULL_FACE);
      gl.uniform1f(L.uAlpha, 0.72);
      waters.forEach(function (c) { gl.uniform3f(L.uOrigin, c.cx * 16, 0, c.cz * 16); bind(c.mesh.wbuf); gl.drawArrays(gl.TRIANGLES, 0, c.mesh.wcount); });
      gl.depthMask(true); gl.disable(gl.BLEND); gl.enable(gl.CULL_FACE);
    }
    gl.disableVertexAttribArray(L.aPos); gl.disableVertexAttribArray(L.aUv); gl.disableVertexAttribArray(L.aTile);
    this.drawPlayers(mvp);
    this.statsText = drawn + " Chunks · " + Math.round(faces) + " Flächen";
  };

  WorldViewer.prototype.drawPlayers = function (mvp) {
    var gl = this.gl, B = this.bloc, verts = [], self = this, now = performance.now();
    this.players.forEach(function (p) {
      if (p.world !== self.worldName) return;
      var k = clamp((now - p.t0) / 1000, 0, 1), x = p.fromX + (p.x - p.fromX) * k, y = p.fromY + (p.y - p.fromY) * k, z = p.fromZ + (p.z - p.fromZ) * k;
      p.drawX = x; p.drawY = y; p.drawZ = z;
      if (Math.hypot(x - self.cam.x, z - self.cam.z) > self.options.distance * 16 + 16) return;
      if (Math.hypot(x - self.cam.x, y + 1.6 - self.cam.y, z - self.cam.z) < 0.6) return;
      var col = hsl(hash(p.uuid) % 360 / 360, 0.65, 0.5);
      cuboid(verts, x - 0.3, y, z - 0.18, x + 0.3, y + 1.4, z + 0.18, col);
      cuboid(verts, x - 0.25, y + 1.4, z - 0.25, x + 0.25, y + 1.9, z + 0.25, [0.93, 0.78, 0.62]);
    });
    if (verts.length) {
      gl.useProgram(this.boxProg);
      gl.uniformMatrix4fv(B.uMvp, false, mvp);
      gl.bindBuffer(gl.ARRAY_BUFFER, this.boxBuf); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(verts), gl.DYNAMIC_DRAW);
      gl.enableVertexAttribArray(B.aPos); gl.enableVertexAttribArray(B.aCol);
      gl.vertexAttribPointer(B.aPos, 3, gl.FLOAT, false, 24, 0); gl.vertexAttribPointer(B.aCol, 3, gl.FLOAT, false, 24, 12);
      gl.drawArrays(gl.TRIANGLES, 0, verts.length / 6);
      gl.disableVertexAttribArray(B.aPos); gl.disableVertexAttribArray(B.aCol);
    }
    this.paintLabels(mvp);
  };

  function hsl(h, s, l) {
    function f(n) { var k = (n + h * 12) % 12, a = s * Math.min(l, 1 - l); return l - a * Math.max(-1, Math.min(k - 3, 9 - k, 1)); }
    return [f(0), f(8), f(4)];
  }
  function cuboid(out, x0, y0, z0, x1, y1, z1, c) {
    var f = [[[x0, y1, z0], [x0, y1, z1], [x1, y1, z1], [x1, y1, z0], 1], [[x0, y0, z0], [x1, y0, z0], [x1, y0, z1], [x0, y0, z1], 0.5],
      [[x0, y0, z0], [x0, y1, z0], [x1, y1, z0], [x1, y0, z0], 0.8], [[x0, y0, z1], [x1, y0, z1], [x1, y1, z1], [x0, y1, z1], 0.8],
      [[x0, y0, z0], [x0, y0, z1], [x0, y1, z1], [x0, y1, z0], 0.65], [[x1, y0, z0], [x1, y1, z0], [x1, y1, z1], [x1, y0, z1], 0.65]];
    f.forEach(function (q) { [0, 1, 2, 0, 2, 3].forEach(function (i) { out.push(q[i][0], q[i][1], q[i][2], c[0] * q[4], c[1] * q[4], c[2] * q[4]); }); });
  }

  WorldViewer.prototype.paintLabels = function (mvp) {
    var self = this, r = this.canvas.getBoundingClientRect(), used = 0;
    if (!this.labelPool) this.labelPool = [];
    this.players.forEach(function (p) {
      if (p.world !== self.worldName || p.drawX === undefined || used >= 40) return;
      var x = p.drawX, y = p.drawY + 2.2, z = p.drawZ;
      var cx = mvp[0] * x + mvp[4] * y + mvp[8] * z + mvp[12], cy = mvp[1] * x + mvp[5] * y + mvp[9] * z + mvp[13], cw = mvp[3] * x + mvp[7] * y + mvp[11] * z + mvp[15];
      if (cw <= 0.1) return;
      var sx = (cx / cw * 0.5 + 0.5) * r.width, sy = (1 - (cy / cw * 0.5 + 0.5)) * r.height;
      if (sx < -50 || sy < -20 || sx > r.width + 50 || sy > r.height + 20) return;
      var label = self.labelPool[used];
      if (!label) { label = el("div", { position: "absolute", transform: "translate(-50%,-100%)", color: "#fff", background: "rgba(0,0,0,.55)", padding: "2px 6px", borderRadius: "6px", font: "600 12px system-ui,sans-serif", whiteSpace: "nowrap" }); self.labelPool.push(label); self.labels.append(label); }
      label.style.display = "block"; label.style.left = sx + "px"; label.style.top = sy + "px";
      var dist = Math.round(Math.hypot(x - self.cam.x, z - self.cam.z));
      if (label.textContent !== p.name + " · " + dist + " m") label.textContent = p.name + " · " + dist + " m";
      used++;
    });
    for (var i = used; i < this.labelPool.length; i++) this.labelPool[i].style.display = "none";
  };

  WorldViewer.prototype.frame = function (t) {
    if (!this.alive) return;
    var dt = Math.min(0.1, (t - this.last) / 1000); this.last = t;
    if (this.container.offsetParent === null && !this.options.alwaysOn) { requestAnimationFrame(this.loop); return; }
    if (this.mode === "3d") {
      this.physics(dt);
      this.pump();
      this.meshSome(this.meshQueue.length > 20 ? 10 : 6);
      if (Math.random() < 0.02) this.unloadFar();
      this.draw3d();
      var loading = this.pending.size + this.meshQueue.length;
      this.setStatus(Math.round(this.cam.x) + " " + Math.round(this.cam.y - 1.62) + " " + Math.round(this.cam.z) + " · " + (this.statsText || "") + (loading ? " · lädt " + loading : "") + (this.options.fly ? " · Flug" : " · Laufen") + (this.registry && !this.registry.textured ? " · Kartenfarben" : ""));
    } else this.drawMap();
    requestAnimationFrame(this.loop);
  };

  WorldViewer.prototype.destroy = function () {
    this.alive = false;
    window.removeEventListener("keydown", this.onKey); window.removeEventListener("keyup", this.onKey);
    document.removeEventListener("mousemove", this.onMouse);
    if (this.ro) this.ro.disconnect();
    this.clearChunks();
    if (this.gl) { var ext = this.gl.getExtension("WEBGL_lose_context"); if (ext) ext.loseContext(); }
  };

  root.SimplexWorld = {
    mount: function (container, options) { var v = new WorldViewer(container, options); v.start().catch(function (e) { v.setStatus("Fehler: " + (e && e.message ? e.message : e)); }); return v; },
    parseChunk: parseChunk, Registry: Registry, Mesher: Mesher, version: 1
  };

  // ------------------------------------------------------------------ web panel page
  var S = root.Simplex;
  if (S && S.pages !== undefined) {
    var P = S.pages = S.pages || {};
    P.world = async function (param, query, alive) {
      if (!S.has("world-viewer-v1") || !S.can("data.world-viewer")) { S.mount(S.lockedPage("Weltansicht gesperrt", "data.world-viewer")); return; }
      var info = null;
      try { info = await S.api("world/info", { quiet: true }); } catch (e) { S.mount(S.notice(e.message, "danger")); return; }
      var box = S.h("div", { class: "world-viewer" });
      box.style.height = "calc(100vh - 140px)"; box.style.minHeight = "420px"; box.style.borderRadius = "18px";
      var transport = {
        json: function (path, q) { return S.api(path, { query: q, quiet: true }); },
        bytes: async function (path, q) { var r = await S.api(path, { query: q, raw: true, quiet: true }); return new Uint8Array(await r.arrayBuffer()); },
        post: function (path, body) { return S.api(path, { body: body }); }
      };
      var tex = info.textures || {}, head = S.h("div", { class: "row wrap" });
      if (tex.state !== "minecraft" && S.can("world-viewer.textures")) head.append(S.btn(tex.building ? "Texturen werden geladen …" : "Echte Minecraft-Texturen laden", { icon: "download", onClick: async function () {
        if (!await S.confirm("Minecraft-Texturen laden?", "Die Suite lädt den offiziellen Minecraft-Client " + (tex.version || "") + " von Mojang (ca. 30 MB), entnimmt nur die Blocktexturen für die Weltansicht und löscht die Datei danach. Es gelten die Mojang-Nutzungsbedingungen (EULA).", "Laden")) return;
        try { await S.api("world", { body: { operation: "textures", accept: true } }); S.toast("Texturen werden im Hintergrund erstellt – Seite in einer Minute neu öffnen."); } catch (e) { S.toast(e.message, "err"); }
      } }));
      if (tex.message) head.append(S.h("span", { class: "small muted", text: tex.message }));
      S.mount(S.h("div", { class: "stack" }, S.pageHead ? S.pageHead("Weltansicht", "Karte, 3D-Welt und Live-Positionen") : S.h("h1", { text: "Weltansicht" }), head, box));
      var viewer = root.SimplexWorld.mount(box, { transport: transport, focus: query && query.player, mode: query && query.mode, canTeleport: S.can("world-viewer.teleport") });
      var timer = setInterval(function () { if (!alive()) { clearInterval(timer); viewer.destroy(); } }, 1000);
    };
  }
})(window);
