package eu.simplexsmp.adminsuite;

import java.nio.file.Files;

final class Release1320Harness {
    public static void main(String[] args) throws Exception {
        var file = Files.createTempDirectory("size-watch").resolve("watch.properties");
        var watch = new WorldSizeWatch(file);
        long gib = 1L << 30;
        assert !watch.crossing("world", 100 * gib);
        watch.configure(10, "both");
        assert !watch.crossing("world", 10 * gib - 1);
        assert watch.crossing("world", 10 * gib);
        watch = new WorldSizeWatch(file);
        assert !watch.crossing("world", 11 * gib);
        assert watch.crossing("nether", 11 * gib);
        assert !watch.crossing("world", 10 * gib - 1);
        assert !watch.crossing("world", 11 * gib);
        assert !watch.crossing("world", 9 * gib);
        assert watch.crossing("world", 11 * gib);
        try { watch.configure(-1,"both"); throw new AssertionError(); } catch (IllegalArgumentException expected) {}
        assert watch.limit() == 10;
        assert AltMatchCacheEngine.networkPrefix("100.100.1.1").isEmpty();
        assert AltMatchCacheEngine.networkPrefix("172.31.0.1").isEmpty();
        assert !ClientProbeManager.usableReply("broken\u200bkey");
        assert ClientProbeManager.usableReply("Übersetzung");
        assert ClientBrands.known("optifine_hd_u_j5").equals("OptiFine");
        System.out.println("PASS 10.32.0 size watch, network hints, client checks");
    }
}
