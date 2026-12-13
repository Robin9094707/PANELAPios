package eu.simplex.backups;

import static eu.simplex.backups.Engine.*;

import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

final class Transfer {
  record Frame(String de, String en, double fraction, String details) {
    String render(boolean german) {
      return (german ? de : en)
          + (fraction >= 0 ? "  " + (int) (fraction * 100) + "%" : "")
          + (details.isEmpty() ? "" : "  •  " + details);
    }
  }

  volatile Frame frame = new Frame("Verbinden", "Connecting", -1, "");
  volatile boolean cancelled, sealed;
  private Thread worker;
  long started, bytes, total, last;
  Consumer<Frame> observer = f -> {};

  synchronized void attach() {
    worker = Thread.currentThread();
    check();
  }

  synchronized void detach() {
    worker = null;
  }

  synchronized boolean cancel() {
    if (sealed || cancelled) return false;
    cancelled = true;
    if (worker != null) worker.interrupt();
    return true;
  }

  synchronized void seal() {
    check();
    sealed = true;
  }

  void check() {
    if (cancelled || Thread.currentThread().isInterrupted()) throw new CancellationException();
  }

  void set(String de, String en, double ratio, String details) {
    check();
    frame = new Frame(de, en, Math.min(1, ratio), details);
    observer.accept(frame);
  }

  void begin(long length) {
    started = System.nanoTime();
    total = length;
    bytes = last = 0;
  }

  static String units(long n) {
    if (n >= 1073741824L) return String.format(java.util.Locale.ROOT, "%.2f GiB", n / 1073741824d);
    if (n < 1048576L) return (n / 1024) + " KiB";
    return size(n);
  }

  void download(int n, int index, int count, boolean force) {
    check();
    bytes += n;
    long now = System.nanoTime();
    if (!force && now - last < 150000000L) return;
    last = now;
    double seconds = Math.max(.01, (now - started) / 1e9);
    long speed = (long) (bytes / seconds);
    String eta =
        total > bytes && speed > 0 && seconds > 1
            ? "  ~" + ((total - bytes + speed - 1) / speed) + "s"
            : "";
    set(
        "Download",
        "Download",
        total > 0 ? (double) bytes / total : (double) index / count,
        units(bytes)
            + (total > 0 ? " / " + units(total) : "")
            + "  •  "
            + units(speed)
            + "/s"
            + eta);
  }
}
