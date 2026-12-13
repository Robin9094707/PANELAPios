package eu.simplex.backups;

import static eu.simplex.backups.Restore.*;
import static eu.simplex.backups.Settings.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.*;

/** Temporary Java Edition status and login rejection during offline restore only. */
final class Maintenance implements AutoCloseable {
  final ThreadPoolExecutor clients =
      new ThreadPoolExecutor(0, 8, 2, TimeUnit.SECONDS, new SynchronousQueue<>());
  final ServerSocket server;
  final String contact;
  volatile String progress = "Wiederherstellung / Restore";

  Maintenance(Settings s) throws IOException {
    contact = s.get("discord", "");
    server = new ServerSocket();
    server.setReuseAddress(true);
    server.bind(
        new InetSocketAddress(
            s.get("maintenanceBind", "0.0.0.0"), s.num("maintenancePort", 0, 1, 65535)),
        16);
    Thread.ofPlatform()
        .daemon()
        .start(
            () -> {
              while (!server.isClosed())
                try {
                  Socket client = server.accept();
                  try {
                    clients.execute(() -> reply(client));
                  } catch (RejectedExecutionException full) {
                    client.close();
                  }
                } catch (IOException e) {
                  break;
                }
            });
  }

  static int number(DataInputStream in) throws IOException {
    int result = 0;
    for (int i = 0; i < 5; i++) {
      int b = in.readUnsignedByte();
      result |= (b & 127) << (7 * i);
      if (b < 128) return result;
    }
    throw new IOException("Invalid VarInt");
  }

  static void number(OutputStream out, int n) throws IOException {
    while ((n & ~127) != 0) {
      out.write(n & 127 | 128);
      n >>>= 7;
    }
    out.write(n);
  }

  static DataInputStream frame(DataInputStream in) throws IOException {
    int length = number(in);
    if (length < 1 || length > 2048) throw new IOException("Invalid length");
    byte[] bytes = new byte[length];
    in.readFully(bytes);
    return new DataInputStream(new ByteArrayInputStream(bytes));
  }

  static void write(OutputStream out, String json) throws IOException {
    var bytes = json.getBytes(StandardCharsets.UTF_8);
    var packet = new ByteArrayOutputStream();
    packet.write(0);
    number(packet, bytes.length);
    packet.write(bytes);
    number(out, packet.size());
    packet.writeTo(out);
    out.flush();
  }

  void reply(Socket client) {
    try (client) {
      client.setSoTimeout(2500);
      var in = new DataInputStream(client.getInputStream());
      var out = new DataOutputStream(client.getOutputStream());
      var hello = frame(in);
      if (number(hello) != 0) return;
      int protocol = number(hello);
      int len = number(hello);
      if (len < 0 || len > 1024) return;
      hello.skipNBytes(len + 2);
      int mode = number(hello);
      var msg =
          Map.of(
              "text",
              "Simplex SMP • " + progress + "\nTeam kontaktieren / Contact staff " + contact);
      var request = frame(in);
      if (number(request) != 0) return;
      if (mode == 1) {
        write(
            out,
            JSON.toJson(
                Map.of(
                    "version",
                    Map.of("name", "Simplex", "protocol", protocol),
                    "description",
                    msg,
                    "players",
                    Map.of("max", 0, "online", 0))));
        var ping = frame(in);
        if (number(ping) == 1) {
          out.writeByte(9);
          out.writeByte(1);
          out.writeLong(ping.readLong());
          out.flush();
        }
      } else if (mode == 2 || mode == 3) write(out, JSON.toJson(msg));
    } catch (IOException ignored) {
    }
  }

  void hold() throws Exception {
    progress = "Fehler / Restore failed";
    System.err.println("START BLOCKED • " + contact + " • stop process before manual recovery");
    while (Files.exists(BLOCK)) Thread.sleep(3000);
  }

  public void close() throws IOException {
    server.close();
    clients.shutdownNow();
  }
}
