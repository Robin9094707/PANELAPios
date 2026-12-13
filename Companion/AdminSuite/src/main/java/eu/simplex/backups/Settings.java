package eu.simplex.backups;

import static java.nio.file.StandardOpenOption.*;

import com.google.gson.Gson;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;

class Settings {
  static final Path ROOT = Path.of("").toAbsolutePath().normalize(),
      DATA = ROOT.resolve("plugins/SimplexAdminSuite/backups");
  static final Gson JSON = new Gson();
  final Properties props = new Properties();

  Settings() throws IOException {
    Files.createDirectories(DATA);
    Path f = DATA.resolve("backup.properties");
    if (Files.notExists(f))
      try (var in = getClass().getResourceAsStream("/backup.properties")) {
        Files.copy(in, f);
      }
    try (var in = Files.newBufferedReader(f)) {
      props.load(in);
    }
    if (Files.exists(DATA.resolve("private.properties")))
      try (var in = Files.newBufferedReader(DATA.resolve("private.properties"))) {
        props.load(in);
      }
  }

  String get(String k, String def) {
    return props.getProperty(k, def).trim();
  }

  String need(String k) throws IOException {
    String v = get(k, "");
    if (v.isEmpty()) throw new IOException("Missing setting: " + k);
    return v;
  }

  int num(String k, int d, int min, int max) {
    int i = Integer.parseInt(get(k, "" + d));
    if (i < min || i > max) throw new IllegalArgumentException(k);
    return i;
  }

  boolean yes(String k) {
    return Boolean.parseBoolean(get(k, "false"));
  }

  List<String> list(String k) {
    return Arrays.stream(get(k, "").split(","))
        .map(String::trim)
        .filter(x -> !x.isBlank())
        .toList();
  }

  static void atomic(Path p, String value) throws IOException {
    Path t = Files.createTempFile(p.getParent(), ".new-", ".tmp");
    try {
      Files.writeString(t, value, TRUNCATE_EXISTING, WRITE);
      sync(t);
      move(t, p);
    } finally {
      Files.deleteIfExists(t);
    }
  }

  static void sync(Path p) throws IOException {
    try (var c = FileChannel.open(p, WRITE)) {
      c.force(true);
    }
  }

  static void move(Path a, Path b) throws IOException {
    Files.move(a, b, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
  }

  static String read(String name) throws IOException {
    Path f = DATA.resolve(name);
    return Files.notExists(f) ? "" : Files.readString(f).trim();
  }

  static Path safe(String key) throws IOException {
    if (key.isBlank()
        || key.contains("\\")
        || key.contains(":")
        || key.contains("\n")
        || key.startsWith("/")
        || key.contains("//")) throw new IOException("Unsafe path");
    Path p = ROOT;
    for (String part : key.split("/", -1)) {
      if (part.isEmpty() || part.equals(".") || part.equals(".."))
        throw new IOException("Unsafe path");
      p = p.resolve(part);
      if (Files.isSymbolicLink(p)) throw new IOException("Symbolic link: " + key);
    }
    if (p.startsWith(DATA)
        || p.startsWith(ROOT.resolve(".simplex-suite-restore"))
        || p.equals(ROOT.resolve("plugins"))) throw new IOException("Protected: " + key);
    return p;
  }

  static String relative(Path p) {
    return ROOT.relativize(p).toString().replace(File.separatorChar, '/');
  }
}
