package eu.simplex.backups;

import static eu.simplex.backups.Settings.*;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.*;
import java.util.*;
import java.util.function.*;
import java.util.zip.*;
import javax.crypto.*;
import javax.crypto.spec.SecretKeySpec;

final class Engine {
  static final String HEX = "[a-f0-9]{64}",
      GEN = "[0-9]{13}",
      PACK = GEN + "-" + HEX + "\\.pack",
      SNAP = GEN + "-" + GEN + "-" + HEX + "\\.sxb";
  static final int BUFFER = 131072;

  record Part(int pack, int offset, int size) {}

  record Item(String path, long bytes, String modified, String hash, List<Part> parts) {}

  record Snapshot(
      long time,
      long generation,
      boolean full,
      List<String> roots,
      List<String> excludes,
      List<String> packs,
      List<Item> items) {}

  record Summary(
      String id, long time, boolean full, long bytes, long sent, int files, int reused) {}

  Transfer transfer = new Transfer();
  final Settings cfg;
  final Store store;
  final Consumer<String> log;
  final Path temp = DATA.resolve("transfer.tmp");
  final int limit;
  final byte[] key, buf = new byte[BUFFER];
  long sent, processed, nextLog, started;
  int count, reused, cursor;
  long generation;
  OutputStream out;
  List<String> packs = new ArrayList<>();
  Map<Integer, Integer> packIndex = new HashMap<>();

  Engine(Settings cfg, Store store, Consumer<String> log) throws Exception {
    this.cfg = cfg;
    this.store = store;
    this.log = log;
    limit = cfg.num("packMiB", 32, 1, 128) * 1048576;
    Path file = DATA.resolve("integrity.key");
    if (Files.notExists(file)) {
      if (store == null || !history().isEmpty())
        throw new IOException("Missing integrity.key — recover original key");
      byte[] random = new byte[32];
      new SecureRandom().nextBytes(random);
      atomic(file, HexFormat.of().formatHex(random));
    }
    key = HexFormat.of().parseHex(Settings.read("integrity.key"));
    if (key.length != 32) throw new IOException("Invalid key");
  }

  static String hex(byte[] b) {
    return HexFormat.of().formatHex(b);
  }

  static String hash(InputStream in) throws Exception {
    var md = MessageDigest.getInstance("SHA-256");
    in.transferTo(new DigestOutputStream(OutputStream.nullOutputStream(), md));
    return hex(md.digest());
  }

  static String hash(Path p) throws Exception {
    try (var in = Files.newInputStream(p)) {
      return hash(in);
    }
  }

  String sign(Path file) throws Exception {
    var mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(key, "HmacSHA256"));
    try (var in = Files.newInputStream(file)) {
      int n;
      while ((n = in.read(buf)) != -1) mac.update(buf, 0, n);
    }
    return hex(mac.doFinal());
  }

  List<String> history() {
    return store.names().stream()
        .filter(n -> n.matches(SNAP))
        .sorted(Comparator.reverseOrder())
        .toList();
  }

  static long time(String id) {
    return Long.parseLong(id.substring(0, 13));
  }

  static long gen(String id) {
    return Long.parseLong(id.substring(14, 27));
  }

  static String resolve(List<String> history, String id) throws IOException {
    if (!id.matches(GEN)) throw new IOException("Expected timestamp ID");
    var matches = history.stream().filter(n -> n.startsWith(id + "-")).toList();
    if (matches.size() != 1) throw new IOException("Snapshot missing or ambiguous: " + id);
    return matches.getFirst();
  }

  Snapshot load(String name) throws Exception {
    if (!name.matches(SNAP)) throw new IOException("Invalid snapshot ID");
    try {
      try (var in = store.read(name)) {
        Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
      }
      return decode(temp, name);
    } finally {
      Files.deleteIfExists(temp);
    }
  }

  Snapshot decode(Path file, String name) throws Exception {
    if (!name.matches(SNAP)) throw new IOException("Malformed manifest name");
    if (!name.equals(time(name) + "-" + gen(name) + "-" + sign(file) + ".sxb"))
      throw new IOException("Manifest signature failed: " + time(name));
    try (var in =
        new InputStreamReader(
            new GZIPInputStream(Files.newInputStream(file)),
            java.nio.charset.StandardCharsets.UTF_8)) {
      var snap = JSON.fromJson(in, Snapshot.class);
      if (snap.time != time(name) || snap.generation != gen(name))
        throw new IOException("Manifest ID mismatch");
      for (String p : snap.packs)
        if (!p.matches(PACK)
            || !p.startsWith(snap.generation + "-")
            || (store != null && !store.names().contains(p)))
          throw new IOException("Missing pack: " + p);
      return snap;
    }
  }

  // Every snapshot references complete pack names from its own generation.
  // Validate all sibling manifests before the first destructive operation.
  int removeSnapshot(String target) throws Exception {
    if (Files.exists(Restore.REQUEST) || Files.exists(Restore.BLOCK))
      throw new IOException("Restore pending");
    var candidates = new HashSet<>(load(target).packs());
    var peers = history().stream().filter(n -> !n.equals(target) && gen(n) == gen(target)).toList();
    int i = 0;
    for (String other : peers) {
      transfer.set(
          "Verweise prüfen", "Checking links", (double) i++ / peers.size(), "" + time(target));
      candidates.removeAll(load(other).packs());
    }
    transfer.check();
    store.delete(target);
    int deleted = 0;
    for (String name : candidates) {
      transfer.set(
          "Pakete löschen",
          "Deleting packs",
          (double) deleted / candidates.size(),
          deleted + "/" + candidates.size());
      store.delete(name);
      deleted++;
    }
    return deleted;
  }

  void progress(String msg) {
    if (System.currentTimeMillis() >= nextLog) {
      if (msg.startsWith("Scan") || msg.startsWith("Read"))
        transfer.set("Sichern", "Backup", -1, size(processed) + "  •  ↑ " + size(sent));
      log.accept(msg);
      nextLog = System.currentTimeMillis() + 10000;
    }
  }

  static String size(long n) {
    return String.format(Locale.ROOT, "%.1f MiB", n / 1048576.0);
  }

  static void active() throws InterruptedIOException {
    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Interrupted");
  }

  int index(Integer name) {
    return packIndex.computeIfAbsent(name, k -> packIndex.size());
  }

  void flush() throws Exception {
    if (out == null) return;
    out.close();
    out = null;
    String name = generation + "-" + hash(temp) + ".pack";
    transfer.set("Hochladen", "Uploading", -1, "↑ " + size(sent) + "  •  " + count + " files");
    if (!store.names().contains(name)) {
      store.put(name, temp);
      sent += Files.size(temp);
    } else store.check(name, temp);
    packs.add(name);
    cursor = 0;
    Files.deleteIfExists(temp);
  }

  void throttle() throws InterruptedException {
    int speed = cfg.num("readMiBps", 48, 0, 4096);
    if (speed > 0) {
      long delay = started + processed * 1000 / (speed * 1048576L) - System.currentTimeMillis();
      if (delay > 0) Thread.sleep(delay);
    }
  }

  Item capture(Path path, Item old, Snapshot prev) throws Exception {
    String name = relative(path);
    for (int attempt = 0; attempt < 4; attempt++) {
      active();
      var a = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      if (!a.isRegularFile()) throw new IOException("Unexpected file type: " + name);
      String stamp = a.lastModifiedTime().toString();
      if (old != null
          && a.size() == old.bytes
          && (cfg.yes("rehashAll") ? hash(path).equals(old.hash) : stamp.equals(old.modified))) {
        if (!Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS)
            .equals(a.lastModifiedTime())) continue;
        // Negative slots refer to the previous snapshot until pack order is finalized.
        var parts = new ArrayList<Part>();
        for (var x : old.parts) {
          int p = x.pack;

          parts.add(new Part(-1 - index(p), x.offset, x.size));
        }
        reused++;
        return new Item(name, a.size(), stamp, old.hash, parts);
      }
      // Keep normal region files within one pack to avoid a remote wait mid-read.
      if (cursor > 0 && a.size() > limit - cursor && a.size() <= limit) {
        flush();
        if (!Files.getLastModifiedTime(path).equals(a.lastModifiedTime())) continue;
      }
      if (cursor == limit) flush();
      var md = MessageDigest.getInstance("SHA-256");
      var parts = new ArrayList<Part>();
      long remaining = a.size();
      try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
        while (remaining > 0) {
          active();
          if (out == null)
            out =
                new GZIPOutputStream(
                    new BufferedOutputStream(Files.newOutputStream(temp), BUFFER), BUFFER) {
                  {
                    def.setLevel(1);
                  }
                };
          int want = (int) Math.min(remaining, limit - cursor);
          int off = cursor, slot = packs.size();
          while (cursor - off < want) {
            int n = input.read(buf, 0, Math.min(buf.length, want - (cursor - off)));
            if (n < 0) break;
            md.update(buf, 0, n);
            out.write(buf, 0, n);
            cursor += n;
            remaining -= n;
            processed += n;
            throttle();
            if (System.currentTimeMillis() >= nextLog)
              progress(
                  "Read "
                      + size(processed)
                      + " • ↑ "
                      + size(sent)
                      + " • "
                      + count
                      + " files • "
                      + (100 * (a.size() - remaining) / a.size())
                      + "% current file");
          }
          parts.add(new Part(slot, off, cursor - off));
          if (cursor == limit && remaining > 0) flush();
          if (cursor - off < want && out != null) break;
        }
      }
      var b = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      if (remaining == 0
          && a.size() == b.size()
          && a.lastModifiedTime().equals(b.lastModifiedTime())
          && Objects.equals(a.fileKey(), b.fileKey()))
        return new Item(name, a.size(), stamp, hex(md.digest()), parts);
      Thread.sleep(250L * (attempt + 1));
    }
    throw new IOException("File changing during capture: " + name);
  }

  static boolean excluded(String path, List<String> excludes) {
    if (path.equals("session.lock") || path.endsWith("/session.lock")) return true;
    for (String x : excludes) if (path.equals(x) || path.startsWith(x + "/")) return true;
    return false;
  }

  static void validateRoots(List<String> roots) throws Exception {
    if (roots.isEmpty()) throw new IOException("No backup roots selected");
    for (String r : roots) {
      safe(r);
      if (r.equalsIgnoreCase("plugins")
          || r.startsWith(".")
          || r.toLowerCase(Locale.ROOT).startsWith("plugins/simplexadminsuite") || r.toLowerCase(Locale.ROOT).startsWith("plugins/simplexbackups"))
        throw new IOException("Protected root: " + r);
      for (String other : roots)
        if (!r.equals(other) && r.startsWith(other + "/"))
          throw new IOException("Overlapping roots");
    }
  }

  static void walk(Path root, List<String> excludes, ConsumerWithError visitor) throws Exception {
    active();
    String path = relative(root);
    if (excluded(path, excludes)) return;
    if (Files.isSymbolicLink(root)) throw new IOException("Symlink in scope: " + path);
    if (Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
      try (var ls = Files.list(root)) {
        for (Path child : ls.sorted().toList()) walk(child, excludes, visitor);
      }
    } else visitor.accept(root);
  }

  interface ConsumerWithError {
    void accept(Path file) throws Exception;
  }

  Summary backup(List<String> roots, boolean force) throws Exception {
    validateRoots(roots);
    var excludes = cfg.list("exclude");
    for (String r : roots)
      if (excluded(r, excludes) || !Files.isDirectory(safe(r)))
        throw new IOException("Invalid or excluded folder: " + r);
    var hist = history();
    long now = System.currentTimeMillis();
    if (!hist.isEmpty() && now <= time(hist.getFirst()))
      throw new IOException("Clock moved backwards");
    boolean full =
        force
            || hist.isEmpty()
            || now - gen(hist.getFirst()) >= cfg.num("fullHours", 12, 1, 8760) * 3600000L;
    String pending = Settings.read("running");
    if (pending.matches(GEN)
        && Long.parseLong(pending) <= now
        && hist.stream().noneMatch(n -> gen(n) == Long.parseLong(pending))) {
      full = true;
      generation = Long.parseLong(pending);
    } else generation = full ? now : gen(hist.getFirst());
    atomic(DATA.resolve("running"), "" + generation);
    Snapshot prev = full ? null : load(hist.getFirst());
    if (full && !hist.isEmpty()) authenticate(hist.getFirst());
    Map<String, Item> old = new HashMap<>();
    if (prev != null) for (var f : prev.items) old.put(f.path, f);
    log.accept((full ? "FULL" : "DELTA") + " • " + roots);
    List<Item> items = new ArrayList<>();
    started = System.currentTimeMillis();
    try {
      for (String r : roots) {
        int before = items.size();
        walk(
            safe(r),
            excludes,
            p -> {
              safe(relative(p));
              items.add(capture(p, old.get(relative(p)), prev));
              count++;
              progress(
                  "Scan "
                      + count
                      + " • read "
                      + size(processed)
                      + " • uploaded "
                      + size(sent)
                      + " • reused "
                      + reused);
            });
        if (before == items.size()) throw new IOException("Refusing empty root: " + r);
      }
      flush();
      int base = packs.size();
      packs.addAll(Collections.nCopies(packIndex.size(), ""));
      packIndex.forEach((name, slot) -> packs.set(base + slot, prev.packs.get(name)));
      for (var item : items)
        for (int j = 0; j < item.parts.size(); j++) {
          var part = item.parts.get(j);
          if (part.pack < 0)
            item.parts.set(j, new Part(base - 1 - part.pack, part.offset, part.size));
        }
      var snap = new Snapshot(now, generation, full, roots, excludes, packs, items);
      try (var writer =
          new OutputStreamWriter(
              new GZIPOutputStream(Files.newOutputStream(temp)),
              java.nio.charset.StandardCharsets.UTF_8)) {
        JSON.toJson(snap, writer);
      }
      String name = now + "-" + generation + "-" + sign(temp) + ".sxb";
      store.put(name, temp);
      Files.deleteIfExists(DATA.resolve("running"));
      return new Summary(
          "" + now, now, full, items.stream().mapToLong(Item::bytes).sum(), sent, count, reused);
    } finally {
      if (out != null) out.close();
      Files.deleteIfExists(temp);
    }
  }

  void authenticate(String name) throws Exception {
    try {
      try (var in = store.read(name)) {
        Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
      }
      if (!name.endsWith("-" + sign(temp) + ".sxb"))
        throw new IOException("Wrong integrity.key or damaged manifest");
    } finally {
      Files.deleteIfExists(temp);
    }
  }

  void prune() throws Exception {
    long cutoff = System.currentTimeMillis() - cfg.num("keepDays", 7, 1, 3650) * 86400000L;
    var hist = history();
    if (hist.isEmpty()) return;
    Set<Long> live = new HashSet<>();
    for (String n : hist) {
      if (time(n) >= cutoff || n.equals(hist.getFirst())) live.add(gen(n));
      else {
        authenticate(n);
        store.delete(n);
      }
    }
    String pending = Settings.read("running");
    if (pending.matches(GEN)) live.add(Long.parseLong(pending));
    for (String n : new HashSet<>(store.names()))
      if (n.matches(PACK) && time(n) < cutoff && !live.contains(time(n))) {
        active();
        store.delete(n);
      }
  }
}
