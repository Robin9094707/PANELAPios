package eu.simplex.backups;

import static eu.simplex.backups.Engine.*;
import static eu.simplex.backups.Settings.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

final class Restore {
  static final Path WORK = ROOT.resolve(".simplex-suite-restore"),
      BLOCK = DATA.resolve("BLOCKED"),
      REQUEST = DATA.resolve("restore.request");

  record Chunk(Item item, long position, Part part) {}

  static Path staged(Path base, String name) throws IOException {
    safe(name);
    return base.resolve(name);
  }

  static void verify(Engine engine, Snapshot snap, Path base) throws Exception {
    Transfer t = engine.transfer;
    t.set("Vorbereiten", "Preparing", -1, "" + snap.time());
    validateRoots(snap.roots());
    Map<Integer, List<Chunk>> map = new TreeMap<>();
    long total = 0;
    var seen = new HashSet<String>();
    for (var f : snap.items()) {
      t.check();
      safe(f.path());
      if (!seen.add(f.path())
          || snap.roots().stream().noneMatch(r -> f.path().startsWith(r + "/"))
          || excluded(f.path(), snap.excludes())) throw new IOException("Unexpected entry");
      long pos = 0;
      for (var p : f.parts()) {
        if (p.pack() < 0 || p.pack() >= snap.packs().size() || p.offset() < 0 || p.size() <= 0)
          throw new IOException("Bad part");
        map.computeIfAbsent(p.pack(), k -> new ArrayList<>()).add(new Chunk(f, pos, p));
        pos += p.size();
      }
      if (pos != f.bytes()) throw new IOException("Invalid file length");
      total = Math.addExact(total, pos);
    }
    if (base != null) {
      if (Files.getFileStore(base).getUsableSpace() < total + 268435456L)
        throw new IOException("Insufficient staging space: " + size(total));
      for (var f : snap.items()) {
        t.check();
        Path path = staged(base, f.path());
        Files.createDirectories(path.getParent());
        Files.createFile(path);
      }
    }
    long length = 0;
    for (int key : map.keySet()) {
      long n = engine.store.length(snap.packs().get(key));
      if (n < 0) {
        length = -1;
        break;
      }
      length = Math.addExact(length, n);
    }
    t.begin(length);
    int done = 0;
    try {
      for (var entry : map.entrySet()) {
        active();
        String name = snap.packs().get(entry.getKey());
        t.download(0, done, map.size(), true);
        try (var in = engine.store.read(name);
            var out = Files.newOutputStream(engine.temp)) {
          int n;
          while ((n = in.read(engine.buf)) != -1) {
            t.download(n, done, map.size(), false);
            out.write(engine.buf, 0, n);
          }
        }
        t.download(0, done + 1, map.size(), true);
        if (!name.equals(snap.generation() + "-" + hash(engine.temp) + ".pack"))
          throw new IOException("Corrupt pack: " + name);
        if (base != null)
          try (var in = new GZIPInputStream(Files.newInputStream(engine.temp), BUFFER)) {
            entry.getValue().sort(Comparator.comparingInt(c -> c.part().offset()));
            long off = 0;
            for (var c : entry.getValue()) {
              t.check();
              int start = c.part().offset();
              if (start < off) throw new IOException("Overlapping parts");
              in.skipNBytes(start - off);
              try (var file = new RandomAccessFile(staged(base, c.item().path()).toFile(), "rw")) {
                file.seek(c.position());
                int left = c.part().size();
                while (left > 0) {
                  int n = Math.min(left, engine.buf.length);
                  if (in.readNBytes(engine.buf, 0, n) != n) throw new EOFException();
                  file.write(engine.buf, 0, n);
                  left -= n;
                }
              }
              off = (long) start + c.part().size();
            }
          }
        done++;
        engine.progress(
            "Verify " + done + "/" + map.size() + " • " + (100L * done / map.size()) + "%");
      }
      int checked = 0;
      if (base != null)
        for (var f : snap.items()) {
          t.set(
              "Dateien prüfen",
              "Checking files",
              (double) checked / snap.items().size(),
              (++checked) + "/" + snap.items().size());
          Path p = staged(base, f.path());
          if (Files.size(p) != f.bytes() || !hash(p).equals(f.hash()))
            throw new IOException("File checksum failed: " + f.path());
          sync(p);
        }
    } finally {
      Files.deleteIfExists(engine.temp);
    }
  }

  static void preserve(Path live, Path dest) throws Exception {
    if (Files.isSymbolicLink(live)) throw new IOException("Excluded symlink");
    if (Files.isDirectory(live)) {
      Files.createDirectories(dest);
      try (var ls = Files.list(live)) {
        for (Path child : ls.toList()) preserve(child, dest.resolve(child.getFileName()));
      }
    } else {
      Files.createDirectories(dest.getParent());
      Files.copy(live, dest, StandardCopyOption.COPY_ATTRIBUTES);
    }
  }

  static void apply(Engine engine, Snapshot snap, List<String> allowed) throws Exception {
    if (!new TreeSet<>(allowed).equals(new TreeSet<>(snap.roots()))
        || !engine.cfg.list("exclude").equals(snap.excludes()))
      throw new IOException("Root or exclusion settings changed; review scope");
    if (Files.isSymbolicLink(WORK)) throw new IOException("Unsafe restore workspace");
    Files.createDirectories(WORK);
    Path run = Files.createTempDirectory(WORK, snap.time() + "-");
    Path stage = Files.createDirectory(run.resolve("new")),
        old = Files.createDirectory(run.resolve("old"));
    atomic(BLOCK, "STAGING " + run);
    verify(engine, snap, stage);
    swap(engine, snap, run, stage, old);
  }

  static void swap(Engine engine, Snapshot snap, Path run, Path stage, Path old) throws Exception {
    engine.log.accept("Restore • Switching folders");
    for (String r : snap.roots()) {
      Path live = safe(r);
      if (!Files.isDirectory(stage.resolve(r))
          || !Files.isDirectory(live)
          || !Files.getFileStore(live).equals(Files.getFileStore(stage)))
        throw new IOException("Missing root or cross-device move: " + r);
      for (String x : snap.excludes())
        if (x.startsWith(r + "/") && Files.exists(safe(x)) && Files.notExists(stage.resolve(x)))
          preserve(safe(x), stage.resolve(x));
      Files.createDirectories(old.resolve(r).getParent());
    }
    var moved = new ArrayList<String>();
    try {
      for (String r : snap.roots()) {
        atomic(BLOCK, "SWAP " + run + " " + r);
        Files.move(safe(r), old.resolve(r), StandardCopyOption.ATOMIC_MOVE);
        moved.add(r);
        Files.move(stage.resolve(r), safe(r), StandardCopyOption.ATOMIC_MOVE);
      }
      int checked = 0;
      engine.nextLog = 0;
      for (Item f : snap.items()) {
        engine.progress(
            "Verify active "
                + (++checked)
                + "/"
                + snap.items().size()
                + " • "
                + (100L * checked / snap.items().size())
                + "%");
        if (!hash(safe(f.path())).equals(f.hash()))
          throw new IOException("Post-restore verification: " + f.path());
      }
      Files.deleteIfExists(REQUEST);
      Files.delete(BLOCK);
    } catch (Exception e) {
      for (String r : moved.reversed())
        try {
          if (Files.exists(safe(r)))
            Files.move(safe(r), stage.resolve(r), StandardCopyOption.ATOMIC_MOVE);
          Files.move(old.resolve(r), safe(r), StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception rollback) {
          e.addSuppressed(rollback);
        }
      throw e;
    }
    engine.log.accept("Restore verified. Previous folders retained in " + old);
  }
}
