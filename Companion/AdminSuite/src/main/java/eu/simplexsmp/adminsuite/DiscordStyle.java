package eu.simplexsmp.adminsuite;

import java.util.Map;

/**
 * 10.34.0: one visual language for every Discord embed of the bot – shared colours, a consistent footer
 * ("Brand · Bereich · v10.34.0") and a timestamp. Pure helper without Bukkit or network access.
 */
final class DiscordStyle {
  static final int BRAND = 0x4DE0BD;
  static final int INFO = 0x5865F2;
  static final int SUCCESS = 0x57F287;
  static final int WARNING = 0xFEE75C;
  static final int DANGER = 0xED4245;
  static final int NEUTRAL = 0x99AAB5;
  static final int AI = 0x8B5CF6;
  static final int STAFF = 0x14B8A6;

  private DiscordStyle() {}

  /** "Simplex SMP · Sicherheitswarnung · v10.34.0" – blank parts are skipped, never longer than 2048 chars. */
  static String footer(String brand, String area, String version) {
    StringBuilder out = new StringBuilder();
    for (String part : new String[] {brand, area, version == null || version.isBlank() ? "" : "v" + version.strip()}) {
      String value = part == null ? "" : part.replaceAll("[\\p{Cntrl}]", " ").strip();
      if (value.isEmpty()) continue;
      if (out.length() > 0) out.append(" · ");
      out.append(value);
    }
    String text = out.length() == 0 ? "Simplex Admin Suite" : out.toString();
    return text.length() > 2048 ? text.substring(0, 2047) + "…" : text;
  }

  static Map<String, Object> footerMap(SimplexAdminSuite plugin, String area) {
    return DiscordBotManager.mapOf("text", footer(plugin.brandName(), area, plugin.getDescription().getVersion()));
  }

  static String now() { return java.time.Instant.now().toString(); }
}
