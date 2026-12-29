package eu.simplex.launcher;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.util.jar.JarFile;

public final class SimplexStart {
  static final String RELEASE = "2.2.0";

  /** An old JAR left in plugins is moved aside, so an update by hand never blocks the start. */
  static Path newest(java.util.List<Path> jars) throws IOException {
    var versions = new java.util.HashMap<Path, int[]>();
    for (Path jar : jars) {
      try (var file = new JarFile(jar.toFile())) {
        var entry = file.getEntry("plugin.yml");
        if (entry == null || file.getEntry("eu/simplex/backups/SimplexBackups.class") == null)
          throw new IOException("Wrong Admin Suite JAR: " + jar);
        String yaml = new String(file.getInputStream(entry).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        var match = java.util.regex.Pattern.compile("(?m)^version:\\s*['\"]?(\\d+)\\.(\\d+)\\.(\\d+)").matcher(yaml);
        if (!match.find()) throw new IOException("Admin Suite version unreadable: " + jar);
        versions.put(jar, new int[] {Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)), Integer.parseInt(match.group(3))});
      }
    }
    var sorted = new java.util.ArrayList<>(jars);
    sorted.sort((a, b) -> java.util.Arrays.compare(versions.get(b), versions.get(a)));
    if (java.util.Arrays.equals(versions.get(sorted.get(0)), versions.get(sorted.get(1))))
      throw new IOException("The same SimplexAdminSuite version exists twice in plugins");
    Path old = Path.of("plugins", "SimplexAdminSuite", "old-jars");
    Files.createDirectories(old);
    for (Path jar : sorted.subList(1, sorted.size())) {
      Files.move(jar, old.resolve(jar.getFileName()), StandardCopyOption.REPLACE_EXISTING);
      System.out.println("[SimplexStart] Older JAR moved to " + old + ": " + jar.getFileName());
    }
    return sorted.get(0);
  }

  public static void main(String[] args) throws Throwable {
    Path paper = Path.of("server.jar").toRealPath();
    Path data = Path.of("plugins", "SimplexAdminSuite", "backups");
    Path plugin;
    try (var files = Files.list(Path.of("plugins"))) {
      var jars =
          files
              .filter(p -> p.getFileName().toString().matches("(?i)SimplexAdminSuite.*[.]jar"))
              .toList();
      if (jars.isEmpty()) throw new IOException("No SimplexAdminSuite JAR in plugins");
      plugin = jars.size() == 1 ? jars.getFirst() : newest(jars);
    }
    try (var jar = new JarFile(plugin.toFile())) {
      if (jar.getEntry("plugin.yml") == null
          || jar.getEntry("eu/simplex/backups/SimplexBackups.class") == null)
        throw new IOException("Wrong Admin Suite JAR");
    }
    String name;
    try (var jar = new JarFile(paper.toFile())) {
      name = jar.getManifest().getMainAttributes().getValue("Main-Class");
      if (name == null
          || name.equals(SimplexStart.class.getName())
          || name.startsWith("eu.simplex."))
        throw new IOException("server.jar must be the original Paper JAR");
    }
    Class<?> entry = Class.forName(name, false, ClassLoader.getSystemClassLoader());
    if (!Files.isSameFile(
        Path.of(entry.getProtectionDomain().getCodeSource().getLocation().toURI()), paper))
      throw new IOException("Paper entry point outside server.jar");
    var launch = entry.getMethod("main", String[].class);
    Path request = data.resolve("restore.request");
    long started = System.nanoTime();
    boolean recovering = Files.exists(request);
    System.out.println("[SimplexStart] v" + RELEASE + " • Preflight: " + plugin);
    if (recovering)
      System.out.println(
          "[SimplexStart] Restore pending • "
              + (Files.readString(request).startsWith("v2 ")
                  ? "local verified download"
                  : "legacy remote request"));
    Files.deleteIfExists(data.resolve("boot.ticket"));
    var thread = Thread.currentThread();
    var original = thread.getContextClassLoader();
    try (var isolated =
        new URLClassLoader(
            new URL[] {plugin.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
      thread.setContextClassLoader(isolated);
      isolated
          .loadClass("eu.simplex.backups.Cli")
          .getMethod("main", String[].class)
          .invoke(null, (Object) new String[] {"preflight"});
    } catch (InvocationTargetException failure) {
      System.err.println("[SimplexStart] STOP: Preflight failed. Paper will not start.");
      throw failure.getCause();
    } finally {
      thread.setContextClassLoader(original);
    }
    if (!Files.notExists(data.resolve("BLOCKED"))
        || !Files.notExists(data.resolve("restore.request"))
        || !Files.isRegularFile(data.resolve("boot.ticket")))
      throw new IOException("Incomplete preflight. Paper startup blocked.");
    if (recovering)
      System.out.println(
          "[SimplexStart] Restore completed • "
              + ((System.nanoTime() - started) / 1000000)
              + " ms");
    // Launcher protocol, checked by every Admin Suite since 10.33. The release number is separate.
    System.setProperty("simplex.start.version", "2.1.0");
    System.setProperty("simplex.start.release", RELEASE);
    System.setProperty("simplex.serverJar", paper.toString());
    System.out.println("[SimplexStart] Preflight OK - starting server.jar");
    try {
      launch.invoke(null, (Object) args);
    } catch (InvocationTargetException failure) {
      throw failure.getCause();
    }
  }
}
