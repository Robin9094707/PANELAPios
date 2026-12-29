package eu.simplexsmp.adminsuite;

import java.util.Locale;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;

/**
 * 11.0.0: One calm restart notice for every kind of restart. A boss bar per language counts down, a few
 * chat hints mark the important moments; there is no title every second any more. Works for Java and Bedrock.
 */
final class RestartBar {
    /** The bar appears for the last minutes only, longer waits are announced in chat. */
    static final int VISIBLE_SECONDS = 300;
    private static final Set<Integer> MILESTONES = Set.of(1800, 900, 600, 300, 120, 60, 30, 10);
    private final SimplexAdminSuite plugin;
    private BossBar german, english;
    private int total = 1;

    RestartBar(SimplexAdminSuite plugin) { this.plugin = plugin; }

    static String time(int seconds) {
        int s = Math.max(0, seconds);
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60) : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }
    static BarColor color(int seconds) {
        return seconds <= 10 ? BarColor.RED : seconds <= 30 ? BarColor.YELLOW : seconds <= 60 ? BarColor.PURPLE : BarColor.BLUE;
    }
    static boolean milestone(int seconds) { return MILESTONES.contains(seconds); }
    static double progress(int seconds, int total) {
        int span = Math.max(1, Math.min(VISIBLE_SECONDS, total));
        return Math.max(0, Math.min(1, seconds / (double) span));
    }
    static String title(boolean de, int seconds, String reason) {
        String accent = seconds <= 10 ? "§c" : seconds <= 30 ? "§e" : "§b";
        String base = seconds <= 0 ? (de ? "§c§lServer startet neu …" : "§c§lServer is restarting …")
            : (de ? "§f§lServerneustart in " : "§f§lServer restart in ") + accent + "§l" + time(seconds);
        String detail = reason == null ? "" : reason.strip();
        if (detail.length() > 60) detail = detail.substring(0, 59) + "…";
        return detail.isEmpty() || seconds <= 0 ? base : base + " §8• §7" + detail;
    }
    static String span(boolean de, int seconds) {
        if (seconds >= 120 && seconds % 60 == 0) return seconds / 60 + (de ? " Minuten" : " minutes");
        if (seconds == 60) return de ? "einer Minute" : "one minute";
        if (seconds > 120) return time(seconds) + (de ? " Minuten" : " minutes");
        return seconds + (de ? " Sekunden" : " seconds");
    }

    void start(int seconds, String de, String en) {
        total = Math.max(1, seconds);
        for (Player p : Bukkit.getOnlinePlayers()) {
            boolean german = german(p);
            String reason = pick(german, de, en);
            say(p, (german ? "§b§lNeustart §8» §fDer Server startet in §b" + span(true, seconds) + "§f neu." : "§b§lRestart §8» §fThe server restarts in §b" + span(false, seconds) + "§f.")
                + (reason.isEmpty() ? "" : " §7" + reason));
            sound(p, Sound.BLOCK_NOTE_BLOCK_CHIME, 1f);
        }
        show(seconds, de, en);
    }

    void tick(int seconds, String de, String en) {
        show(seconds, de, en);
        boolean hint = seconds != total && milestone(seconds), last = seconds > 0 && seconds <= 5;
        if (!hint && !last) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (hint) say(p, german(p) ? "§b§lNeustart §8» §fNoch §b" + span(true, seconds) + "§f. Bitte in Sicherheit gehen." : "§b§lRestart §8» §b" + span(false, seconds) + "§f left. Please get to safety.");
            sound(p, last ? Sound.BLOCK_NOTE_BLOCK_HAT : Sound.BLOCK_NOTE_BLOCK_PLING, last ? 1.4f : 1.1f);
        }
    }

    /** Called right before the server stops. */
    void now(String de, String en) {
        if (german != null) show(0, de, en);
        for (Player p : Bukkit.getOnlinePlayers()) {
            say(p, german(p) ? "§b§lNeustart §8» §fDer Server startet jetzt neu. Bis gleich!" : "§b§lRestart §8» §fThe server is restarting now. See you in a moment!");
            sound(p, Sound.BLOCK_BEACON_DEACTIVATE, 1f);
        }
    }

    private void show(int seconds, String de, String en) {
        if (seconds > VISIBLE_SECONDS) return;
        if (german == null) {
            BarStyle style = total <= 60 ? BarStyle.SEGMENTED_6 : BarStyle.SEGMENTED_10;
            german = Bukkit.createBossBar("", color(seconds), style);
            english = Bukkit.createBossBar("", color(seconds), style);
        }
        if (german == null || english == null) return; // a missing bar must never stop the restart itself
        double value = progress(seconds, total);
        german.setTitle(title(true, seconds, pick(true, de, en))); english.setTitle(title(false, seconds, pick(false, de, en)));
        for (BossBar bar : new BossBar[]{german, english}) { bar.setColor(color(seconds)); bar.setProgress(value); }
        for (Player p : Bukkit.getOnlinePlayers()) {
            boolean ger = german(p);
            BossBar shown = ger ? german : english, other = ger ? english : german;
            other.removePlayer(p);
            if (!shown.getPlayers().contains(p)) shown.addPlayer(p);
        }
    }

    void clear() {
        if (german != null) german.removeAll();
        if (english != null) english.removeAll();
        german = null; english = null;
        total = 1;
    }

    static String pick(boolean de, String german, String english) {
        String first = de ? german : english, second = de ? english : german;
        return first != null && !first.isBlank() ? first.strip() : second == null ? "" : second.strip();
    }
    private boolean german(Player p) { return plugin.playerText(p, "de", "en").equals("de"); }
    private static void say(Player p, String text) { p.sendMessage(text); }
    private void sound(Player p, Sound sound, float pitch) {
        if (!plugin.getConfig().getBoolean("operations.restart.sounds", true)) return;
        try { p.playSound(p.getLocation(), sound, 0.6f, pitch); } catch (RuntimeException ignored) { }
    }
}
