package eu.simplexsmp.adminsuite;

import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** 10.28.0: Weltansicht-Chunkformat, Beitrittsschutz-Helfer, Alt-Anzeige, interne IPs und Menürahmen. */
final class Release1280Harness {
    public static void main(String[] args) throws Exception {
        chunkFormat();
        joinShield();
        alts();
        internalIps();
        menus();
        batchList();
        System.out.println("PASS 10.28.0 world chunk format, join shield helpers, alt display, internal IPs and menu frames");
    }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    /** Fake snapshot: stone up to y=63, water at 64, air above; a cave_air pocket at y=10. */
    static ChunkSnapshot snapshot() {
        return (ChunkSnapshot) Proxy.newProxyInstance(Release1280Harness.class.getClassLoader(), new Class<?>[]{ChunkSnapshot.class}, (proxy, method, a) -> switch (method.getName()) {
            case "isSectionEmpty" -> (int) a[0] > 8;            // sections above y=80 are empty
            case "getBlockType" -> {
                int y = (int) a[1];
                if (y == 10 && (int) a[0] == 3) yield Material.CAVE_AIR;
                yield y <= 63 ? Material.STONE : y == 64 ? Material.WATER : Material.AIR;
            }
            case "getBlockData" -> throw new UnsupportedOperationException("no server");
            case "hashCode" -> 1;
            case "equals" -> proxy == a[0];
            case "toString" -> "FakeSnapshot";
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    static void chunkFormat() throws Exception {
        byte[] gz = WorldViewer.encode(snapshot(), -64, 320, 3, -7);
        check(gz.length > 0 && (gz[0] & 0xff) == 0x1f && (gz[1] & 0xff) == 0x8b, "chunks are gzip compressed");
        byte[] raw;
        try (var in = new GZIPInputStream(new ByteArrayInputStream(gz))) { raw = in.readAllBytes(); }
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        byte[] magic = new byte[4]; b.get(magic);
        check(new String(magic).equals("SXW1"), "magic SXW1");
        check(b.getInt() == 3 && b.getInt() == -7, "chunk coordinates");
        check(b.getShort() == -64, "minY");
        int sections = b.getShort();
        check(sections == 9, "sections up to the highest non-empty one (y=64 is in section 8), got " + sections);
        int palette = b.getShort();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < palette; i++) { int len = b.get() & 0xff; byte[] n = new byte[len]; b.get(n); names.add(new String(n)); b.get(); b.get(); b.get(); }
        check(names.get(0).equals("air") && names.get(1).equals("cave_air"), "air and cave_air are fixed palette entries");
        check(names.contains("stone") && names.contains("water"), "palette contains blocks: " + names);
        // section 0 (y -64..-49) is all stone → uniform
        check(b.get() == 1 && b.getShort() == names.indexOf("stone"), "uniform sections use one index");
        for (int s = 1; s < 4; s++) { check(b.get() == 1, "uniform stone section " + s); b.getShort(); }
        // section 4 (y 0..15) holds the cave_air block at y=10, x=3
        check(b.get() == 2, "mixed section stores all indices");
        byte[] ids = new byte[4096]; b.get(ids);
        check(ids[(10 << 8) | 3] == 1 && ids[(10 << 8) | 4] == names.indexOf("stone"), "cave air keeps its own id so caves can be hidden");
        check(WorldViewer.encode(null, -64, 320, 0, 0).length > 0, "unloaded chunk encodes as empty");
    }

    static void joinShield() {
        check(JoinShield.mask("93.184.216.34").equals("93.184.216.*"), "IPv4 is masked");
        check(JoinShield.mask("2a02:810d:4b3f:e100::1").equals("2a02:810d:4b3f::*"), "IPv6 is masked");
        check(JoinShield.minutes("30m", 5) == 30 && JoinShield.minutes("2h", 5) == 120 && JoinShield.minutes("x", 5) == 5, "duration parser");
        check(JoinShield.similarNames(List.of("botman1", "botman2", "botman_3", "Steve")) == 3, "bot-like names are detected");
        check(JoinShield.similarNames(List.of("Alex", "Steve", "Notch")) == 0, "different names are not similar");
    }

    static void alts() {
        long now = System.currentTimeMillis();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        // A strong signal (same IP history) is displayed.
        var pa = new AltMatchCacheEngine.Profile(a, "A", 1L, Map.of("93.184.216.34", now), Map.of(), Map.of(), Map.of(), Set.of(), Set.of(), Set.of());
        var pb = new AltMatchCacheEngine.Profile(b, "B", 1L, Map.of("93.184.216.34", now), Map.of(), Map.of(), Map.of(), Set.of(), Set.of(), Set.of());
        var r = AltMatchCacheEngine.build(List.of(pa, pb), 1, 100, 1, now);
        check(!r.matches.getOrDefault(a, List.of()).isEmpty(), "shared IP history is an alt");
        check(AltMatchCacheEngine.EXPERIMENTAL_ONLY_MINIMUM >= 40, "experimental-only hints need a high score");
    }

    static void internalIps() {
        for (String ip : List.of("127.0.0.1", "10.1.2.3", "192.168.0.5", "172.16.0.1", "100.64.1.1", "169.254.3.4", "0.0.0.0", "::1", "fd12:3456::1", "fe80::1"))
            check(AltIpExclusions.internal(ip), "internal: " + ip);
        for (String ip : List.of("93.184.216.34", "8.8.8.8", "2a02:810d:4b3f:e100::1"))
            check(!AltIpExclusions.internal(ip), "public: " + ip);
    }

    static void batchList() {
        var list = WorldViewer.batchList("1,2;-3,4;1,2");
        check(list.size() == 2 && list.get(1)[0] == -3 && list.get(1)[1] == 4, "batch list parses and drops duplicates");
        StringBuilder many = new StringBuilder();
        for (int i = 0; i <= WorldViewer.BATCH; i++) many.append(i).append(",0;");
        for (String bad : List.of("", "1", "a,b", many.toString())) {
            try { WorldViewer.batchList(bad); check(false, "rejected: " + bad); } catch (AppApiManager.ApiError expected) { }
        }
    }

    static void menus() {
        check(MenuStyle.frame(0, 54) == Material.LIGHT_BLUE_STAINED_GLASS_PANE && MenuStyle.frame(53, 54) == Material.LIGHT_BLUE_STAINED_GLASS_PANE, "corners are accented");
        check(MenuStyle.frame(4, 54) == Material.BLACK_STAINED_GLASS_PANE && MenuStyle.frame(9, 54) == Material.BLACK_STAINED_GLASS_PANE, "border is dark");
        check(MenuStyle.frame(10, 54) == Material.GRAY_STAINED_GLASS_PANE, "inner area stays light");
        check(CommandVisibility.DEFAULT_ALWAYS.contains("help") && CommandVisibility.DEFAULT_ALWAYS.contains("msg"), "standard commands stay visible by default");
    }
}
