package eu.simplex.backups;

import com.jcraft.jsch.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

interface Store extends AutoCloseable {
  Set<String> names();

  default long length(String name) throws Exception {
    return -1;
  }

  InputStream read(String name) throws Exception;

  void put(String name, Path file) throws Exception;

  void delete(String name) throws Exception;

  default void close() {}

  static Store open(Settings s) throws Exception {
    return switch (s.get("backend", "drive")) {
      case "drive" -> new Drive(s);
      case "sftp" -> new Sftp(s);
      case "mount" -> new Mount(s);
      default -> throw new IOException("Unknown backend");
    };
  }

  default void check(String n, Path file) throws Exception {
    try (var in = read(n)) {
      if (!Engine.hash(in).equals(Engine.hash(file)))
        throw new IOException("Remote checksum: " + n);
    }
  }
}

class Mount implements Store {
  final Path root;
  final Set<String> index = new HashSet<>();

  Mount(Settings s) throws Exception {
    root = Path.of(s.need("mount")).toRealPath();
    if (root.startsWith(Settings.ROOT) || !Files.isRegularFile(root.resolve(".simplex-target")))
      throw new IOException("External mount marker missing");
    try (var ls = Files.list(root)) {
      ls.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
          .forEach(p -> index.add(p.getFileName().toString()));
    }
  }

  public Set<String> names() {
    return index;
  }

  public long length(String n) throws IOException {
    return Files.size(root.resolve(n));
  }

  public InputStream read(String n) throws Exception {
    return Files.newInputStream(root.resolve(n), LinkOption.NOFOLLOW_LINKS);
  }

  public void put(String n, Path file) throws Exception {
    Path tmp = Files.createTempFile(root, ".upload-", ".tmp");
    try {
      Files.copy(file, tmp, StandardCopyOption.REPLACE_EXISTING);
      check(tmp.getFileName().toString(), file);
      Files.move(tmp, root.resolve(n), StandardCopyOption.ATOMIC_MOVE);
      index.add(n);
    } finally {
      Files.deleteIfExists(tmp);
    }
  }

  public void delete(String n) throws Exception {
    Files.delete(root.resolve(n));
    index.remove(n);
  }
}

class Sftp implements Store {
  Session ssh;
  ChannelSftp ch;
  final Map<String, Long> sizes = new HashMap<>();

  public long length(String n) {
    return sizes.getOrDefault(n, -1L);
  }

  final Set<String> index = new HashSet<>();

  Sftp(Settings s) throws Exception {
    try {
      JSch j = new JSch();
      j.setKnownHosts(Settings.DATA.resolve("known_hosts").toString());
      if (Files.exists(Settings.DATA.resolve("id_key")))
        j.addIdentity(Settings.DATA.resolve("id_key").toString(), s.get("passphrase", ""));
      ssh = j.getSession(s.need("user"), s.need("host"), s.num("port", 22, 1, 65535));
      if (!s.get("password", "").isEmpty()) ssh.setPassword(s.need("password"));
      ssh.setConfig("StrictHostKeyChecking", "yes");
      ssh.setTimeout(90000);
      ssh.setServerAliveInterval(15000);
      ssh.connect(15000);
      ch = (ChannelSftp) ssh.openChannel("sftp");
      ch.connect(15000);
      ch.cd(s.need("directory"));
      for (var e : ch.ls("."))
        if (!e.getAttrs().isDir() && !e.getAttrs().isLink()) {
          index.add(e.getFilename());
          sizes.put(e.getFilename(), e.getAttrs().getSize());
        }
    } catch (Exception e) {
      close();
      throw e;
    }
  }

  public Set<String> names() {
    return index;
  }

  public InputStream read(String n) throws Exception {
    return ch.get(n);
  }

  public void put(String n, Path file) throws Exception {
    String tmp = ".simplex-" + UUID.randomUUID() + ".part";
    try {
      try (var in = Files.newInputStream(file)) {
        ch.put(in, tmp);
      }
      check(tmp, file);
      ch.rename(tmp, n);
      index.add(n);
    } finally {
      try {
        ch.rm(tmp);
      } catch (SftpException ignored) {
      }
    }
  }

  public void delete(String n) throws Exception {
    ch.rm(n);
    index.remove(n);
  }

  public void close() {
    if (ch != null) ch.disconnect();
    if (ssh != null) ssh.disconnect();
  }
}
