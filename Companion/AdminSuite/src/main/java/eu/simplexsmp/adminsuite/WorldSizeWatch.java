package eu.simplexsmp.adminsuite;

import java.io.IOException;
import java.nio.file.*;
import java.util.Properties;

/** One global limit per dimension. No reference to the trim execution path. */
final class WorldSizeWatch {
    private final Path file;
    private Properties state = new Properties();

    WorldSizeWatch(Path file) throws IOException {
        this.file = file;
        if (Files.exists(file)) try (var in = Files.newBufferedReader(file)) { state.load(in); }
        validate(limit(), channel());
    }

    synchronized int limit() { return Integer.parseInt(state.getProperty("limit", "0")); }
    synchronized String channel() { return state.getProperty("channel", "bark"); }

    private static void validate(int limit, String channel) {
        if (limit < 0 || limit > 1000000 || !java.util.Set.of("bark","discord","both").contains(channel))
            throw new IllegalArgumentException("0–1.000.000 GiB und gültigen Benachrichtigungskanal wählen.");
    }

    synchronized void configure(int limit, String channel) throws IOException {
        validate(limit, channel);
        if (limit == limit() && channel.equals(channel())) return;
        Properties next = new Properties();
        next.setProperty("limit", Integer.toString(limit));
        next.setProperty("channel", channel);
        save(next);
    }

    synchronized boolean crossing(String id, long bytes) throws IOException {
        long threshold = limit() * (1L << 30);
        if (threshold == 0) return false;
        String key = "sent." + id;
        boolean sent = state.containsKey(key);
        if (sent ? bytes >= threshold - threshold / 20 : bytes < threshold) return false;
        Properties next = new Properties();
        next.putAll(state);
        if (sent) next.remove(key); else next.setProperty(key, "true");
        save(next);
        return !sent;
    }

    private void save(Properties next) throws IOException {
        AtomicState.save(file, next, "World size alerts, GiB");
        state = next;
    }
}
