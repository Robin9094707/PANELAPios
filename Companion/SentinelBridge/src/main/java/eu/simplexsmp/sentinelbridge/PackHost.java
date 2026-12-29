package eu.simplexsmp.sentinelbridge;

import org.geysermc.geyser.api.event.bedrock.SessionLoadResourcePacksEvent;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.pack.PackCodec;
import org.geysermc.geyser.api.pack.ResourcePack;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 1.7.0: offers the Bedrock packs from {@code extensions/simplexsentinelbridge/packs} to every new session, so a
 * changed pack only needs a rejoin. Uses public Geyser API only; if it ever changes, the rest of the bridge keeps
 * working and the suite falls back to Geyser's own pack folder.
 */
final class PackHost {
    private final Extension extension;
    private final Path folder;
    private final String version;
    private final AtomicLong sessions = new AtomicLong();
    private volatile List<ResourcePack> packs = List.of();
    private volatile String error = "";
    private Map<String, String> known = Map.of();

    PackHost(Extension extension, String version) throws Exception {
        this.extension = extension; this.version = version;
        folder = extension.dataFolder().resolve("packs");
        Files.createDirectories(folder);
        extension.eventBus().subscribe(SessionLoadResourcePacksEvent.class, this::offer);
        refresh();
    }

    private void offer(SessionLoadResourcePacksEvent event) {
        for (ResourcePack pack : packs) {
            try { event.register(pack); }
            catch (RuntimeException | LinkageError failure) { error = clean(failure); }
        }
        sessions.incrementAndGet();
    }

    /** Runs on the bridge's own thread; reads archives only when a file changed. */
    void refresh() {
        try {
            Map<String, String> now = new LinkedHashMap<>();
            List<Path> files;
            try (var list = Files.list(folder)) {
                files = list.filter(p -> p.getFileName().toString().matches("(?i)[^.].*\\.(mcpack|zip)") && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).sorted().toList();
            }
            for (Path p : files) now.put(p.getFileName().toString(), Files.size(p) + ":" + Files.getLastModifiedTime(p).toMillis());
            if (!now.equals(known)) {
                List<ResourcePack> fresh = new ArrayList<>();
                String problem = "";
                for (Path p : files) {
                    try {
                        // Geyser streams packs while a session loads; a private copy keeps running downloads intact.
                        Path copy = Files.createDirectories(folder.resolve(".live")).resolve(now.get(p.getFileName().toString()).replace(':', '-') + "-" + p.getFileName());
                        if (!Files.exists(copy)) Files.copy(p, copy);
                        fresh.add(ResourcePack.create(PackCodec.path(copy)));
                    } catch (Exception | LinkageError failure) { problem = p.getFileName() + ": " + clean(failure); extension.logger().warning("Bedrock pack skipped: " + problem); }
                }
                packs = List.copyOf(fresh); known = now; error = problem;
                prune(now);
                extension.logger().info("Bedrock packs ready: " + fresh.size() + ". Active for players on their next join.");
            }
        } catch (Exception failure) { error = clean(failure); }
        writeStatus(true);
    }

    private void prune(Map<String, String> now) {
        long old = System.currentTimeMillis() - 3_600_000L;
        try (var list = Files.list(folder.resolve(".live"))) {
            for (Path p : list.toList()) {
                boolean used = now.entrySet().stream().anyMatch(e -> p.getFileName().toString().equals(e.getValue().replace(':', '-') + "-" + e.getKey()));
                if (!used && Files.getLastModifiedTime(p).toMillis() < old) Files.deleteIfExists(p);
            }
        } catch (Exception ignored) { /* next refresh */ }
    }

    void writeStatus(boolean ready) {
        Properties p = new Properties();
        p.setProperty("ready", Boolean.toString(ready));
        p.setProperty("heartbeat", Long.toString(System.currentTimeMillis()));
        p.setProperty("version", version);
        p.setProperty("geyser", geyserVersion());
        p.setProperty("packs", Integer.toString(packs.size()));
        p.setProperty("sessions", Long.toString(sessions.get()));
        p.setProperty("error", error);
        Path target = folder.resolve("status.properties"), part = folder.resolve(".status.tmp");
        try {
            try (OutputStream out = Files.newOutputStream(part)) { p.store(out, "SimplexSentinelBridge packs"); }
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ignored) { /* only information for the suite */ }
    }

    static String geyserVersion() {
        try (InputStream in = Extension.class.getClassLoader().getResourceAsStream("git.properties")) {
            Properties p = new Properties();
            if (in != null) p.load(in);
            String v = p.getProperty("git.build.version", ""), n = p.getProperty("git.build.number", "");
            return (v + (n.isBlank() ? "" : " build " + n)).trim();
        } catch (Exception | LinkageError ignored) { return ""; }
    }

    private static String clean(Throwable t) { String s = t.getClass().getSimpleName() + ": " + t.getMessage(); return s.replaceAll("[\\r\\n]", " ").substring(0, Math.min(200, s.length())); }
}
