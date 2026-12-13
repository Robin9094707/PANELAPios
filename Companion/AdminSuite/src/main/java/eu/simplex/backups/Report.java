package eu.simplex.backups;

import static eu.simplex.backups.Settings.*;

import java.time.Instant;
import java.util.Map;

final class Report {
  private long next;
  private boolean warned;

  void publish(String action, String id, String state, String text, boolean force) {
    if (!force && System.nanoTime() < next) return;
    next = System.nanoTime() + 3_000_000_000L;
    try {
      atomic(
          DATA.resolve("status.json"),
          JSON.toJson(
              Map.of(
                  "updatedUtc",
                  Instant.now().toString(),
                  "job",
                  action,
                  "snapshot",
                  id,
                  "state",
                  state,
                  "detail",
                  text)));
    } catch (Exception ex) {
      if (!warned)
        System.err.println("[SimplexBackups] status.json: " + ex.getClass().getSimpleName());
      warned = true;
    }
  }
}
