import java.nio.file.*;

public class Probe {
  public static void main(String[] args) throws Exception {
    if (!Files.exists(Path.of("plugins/SimplexAdminSuite/backups/boot.ticket"))) throw new AssertionError();
    Files.writeString(Path.of("started"), String.join(" ", args));
  }
}
