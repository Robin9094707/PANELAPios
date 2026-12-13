package eu.simplex.backups;

import static eu.simplex.backups.Engine.*;
import static eu.simplex.backups.Restore.*;
import static eu.simplex.backups.Settings.*;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

final class Prepared {
  static final Path PARTIAL = DATA.resolve("preparing-v2");

  static Path directory(String key) throws IOException {
    if (!key.matches("download-[0-9a-f-]{36}")
        || Files.isSymbolicLink(WORK)
        || Files.isSymbolicLink(WORK.resolve(key)))
      throw new IOException("Invalid staging directory");
    return WORK.resolve(key);
  }

  // This marker only covers uncommitted downloads. Never remove an old live world.
  static void discard() throws IOException {
    if (!Files.notExists(REQUEST) || !Files.notExists(BLOCK) || Files.notExists(PARTIAL)) return;
    Path run = directory(read("preparing-v2"));
    if (Files.exists(run.resolve("old"))) throw new IOException("Rollback folder protected");
    if (Files.exists(run))
      Files.walkFileTree(
          run,
          new SimpleFileVisitor<Path>() {
            public FileVisitResult visitFile(Path file, BasicFileAttributes a) throws IOException {
              Files.delete(file);
              return FileVisitResult.CONTINUE;
            }

            public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
              if (e != null) throw e;
              Files.delete(d);
              return FileVisitResult.CONTINUE;
            }
          });
    Files.deleteIfExists(PARTIAL);
  }

  static void download(Engine e, String name, List<String> allowed, int seconds) throws Exception {
    if (Files.exists(REQUEST) || Files.exists(BLOCK))
      throw new IOException("Restore already pending");
    discard();
    Transfer t = e.transfer;
    String key = "download-" + UUID.randomUUID();
    Path run = directory(key);
    Files.createDirectories(WORK);
    atomic(PARTIAL, key);
    try {
      Files.createDirectory(run);
      Path stage = Files.createDirectory(run.resolve("new"));
      Path manifest = run.resolve(name);
      t.set("Index prüfen", "Checking index", -1, "" + time(name));
      try (var stream = e.store.read(name)) {
        Files.copy(stream, manifest);
      }
      sync(manifest);
      Snapshot snap = e.decode(manifest, name);
      scope(e, snap, allowed);
      verify(e, snap, stage);
      for (int remaining = seconds; remaining > 0; remaining--) {
        t.set(
            "Stopp in " + remaining + " s",
            "Stopping in " + remaining + " s",
            (double) (seconds - remaining) / seconds,
            "/sbackup cancel");
        Thread.sleep(1000);
      }
      t.seal();
      atomic(REQUEST, "v2 " + key + " " + name);
    } finally {
      if (Files.notExists(REQUEST)) {
        Thread.interrupted();
        discard();
      }
    }
  }

  static void scope(Engine e, Snapshot snap, List<String> roots) throws IOException {
    if (!new TreeSet<>(roots).equals(new TreeSet<>(snap.roots()))
        || !e.cfg.list("exclude").equals(snap.excludes()))
      throw new IOException("Restore scope differs");
  }

  static void install(Engine e, String request, List<String> roots) throws Exception {
    String[] tokens = request.split(" ");
    if (tokens.length != 3 || !tokens[0].equals("v2") || !tokens[2].matches(SNAP))
      throw new IOException("Invalid staged restore");
    Path run = directory(tokens[1]), manifest = run.resolve(tokens[2]), stage = run.resolve("new");
    if (!Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)
        || !Files.isDirectory(stage, LinkOption.NOFOLLOW_LINKS))
      throw new IOException("Staged data unavailable");
    var snap = e.decode(manifest, tokens[2]);
    scope(e, snap, roots);
    validateRoots(snap.roots());
    atomic(BLOCK, "RECHECK " + run);
    Set<String> expected = new HashSet<>();
    for (var f : snap.items()) {
      if (!expected.add(f.path())
          || snap.roots().stream().noneMatch(r -> f.path().startsWith(r + "/"))
          || excluded(f.path(), snap.excludes())) throw new IOException("Invalid path in index");
    }
    try (var files = Files.walk(stage)) {
      for (var it = files.iterator(); it.hasNext(); ) {
        Path p = it.next();
        if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) continue;
        if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)
            || !expected.remove(stage.relativize(p).toString().replace(File.separatorChar, '/')))
          throw new IOException("Unexpected file in staging");
      }
    }
    if (!expected.isEmpty()) throw new IOException("Incomplete staging");
    int i = 0;
    for (var f : snap.items()) {
      Path file = staged(stage, f.path());
      if (Files.size(file) != f.bytes() || !hash(file).equals(f.hash()))
        throw new IOException("Invalid staged file: " + f.path());
      e.progress(
          "Verify "
              + (++i)
              + "/"
              + snap.items().size()
              + " • "
              + (100L * i / snap.items().size())
              + "%");
    }
    Files.deleteIfExists(PARTIAL);
    swap(e, snap, run, stage, Files.createDirectory(run.resolve("old")));
  }
}
