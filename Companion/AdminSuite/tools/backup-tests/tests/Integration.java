package eu.simplex.backups;

import static eu.simplex.backups.Restore.*;

import java.nio.file.*;
import java.util.concurrent.*;

public class Integration {
  static void check(boolean b) {
    if (!b) throw new AssertionError();
  }

  public static void main(String[] args) throws Exception {
    Settings s = new Settings();
    try (var store = Store.open(s)) {
      var e = new Engine(s, store, System.out::println);
      String target = e.history().getFirst();
      var snap = e.load(target);
      if (args[0].equals("cancel") || args[0].equals("countdown")) {
        var t = e.transfer;
        CountDownLatch reached = new CountDownLatch(1);
        t.observer =
            frame -> {
              if (args[0].equals("cancel")
                  ? frame.en().equals("Download") && frame.fraction() > 0 && frame.fraction() < 1
                  : frame.en().startsWith("Stopping")) {
                reached.countDown();
                try {
                  Thread.sleep(15000);
                } catch (InterruptedException ex) {
                  Thread.currentThread().interrupt();
                }
              }
            };
        var job = Executors.newSingleThreadExecutor();
        try {
          Future<Boolean> result =
              job.submit(
                  () -> {
                    t.attach();
                    try {
                      Prepared.download(e, target, snap.roots(), 3);
                      return false;
                    } catch (Exception cancelled) {
                      return t.cancelled;
                    } finally {
                      t.detach();
                    }
                  });
          check(reached.await(15, TimeUnit.SECONDS));
          check(t.cancel());
          check(!t.cancel());
          check(result.get(5, TimeUnit.SECONDS));
          check(!Files.exists(REQUEST) && !Files.exists(BLOCK) && !Files.exists(Prepared.PARTIAL));
          try (var files = Files.list(WORK)) {
            check(files.findAny().isEmpty());
          }
        } finally {
          job.shutdownNow();
        }
        System.out.println("PASS " + args[0]);
      } else {
        double[] ratio = {-1};
        e.transfer.observer =
            frame -> {
              if (frame.en().equals("Download")) {
                check(frame.fraction() >= ratio[0]);
                ratio[0] = frame.fraction();
              }
            };
        Prepared.download(e, target, snap.roots(), 0);
        check(ratio[0] == 1d);
        check(!e.transfer.cancel());
        check(Files.exists(REQUEST));
        System.out.println("PASS prepared, accurate progress, commit locked");
      }
    }
  }
}
