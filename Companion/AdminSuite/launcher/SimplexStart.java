package eu.simplex.launcher;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.util.jar.JarFile;

public final class SimplexStart {
  public static void main(String[] args) throws Throwable {
    Path paper = Path.of("server.jar").toRealPath();
    Path data = Path.of("plugins", "SimplexAdminSuite", "backups");
    Path plugin;
    try (var files = Files.list(Path.of("plugins"))) {
      var jars =
          files
              .filter(p -> p.getFileName().toString().matches("(?i)SimplexAdminSuite.*[.]jar"))
              .toList();
      if (jars.size() != 1)
        throw new IOException(
            "Expected exactly one SimplexAdminSuite JAR in plugins, found " + jars.size());
      plugin = jars.getFirst();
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
    System.out.println("[SimplexStart] v2.1.0 • Preflight: " + plugin);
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
    System.setProperty("simplex.start.version","2.1.0");
    System.out.println("[SimplexStart] Preflight OK - starting server.jar");
    try {
      launch.invoke(null, (Object) args);
    } catch (InvocationTargetException failure) {
      throw failure.getCause();
    }
  }
}
