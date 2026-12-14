package eu.simplexsmp.adminsuite;

import org.bukkit.Material;

/** 10.34.0: unified menu style (Bedrock, Java inventories, Paper dialogs) and Discord embeds. */
final class Release1340Harness {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] args) {
        // Java inventory tooltips: bold names, structured lore, red for destructive entries.
        check(MenuStyle.javaName("Spieler suchen").equals("§f§lSpieler suchen"), "names are bold white");
        check(MenuStyle.javaName("§aEintrag löschen").equals("§c§lEintrag löschen"), "destructive names are bold red");
        check(MenuStyle.javaLore("Zuletzt online vor 5 Minuten").startsWith("§7"), "details are grey");
        check(MenuStyle.javaLore("» Klicken zum Öffnen").startsWith("§b"), "arrow hints are aqua");
        check(MenuStyle.javaLore("Linksklick: teleportieren").startsWith("§b"), "click hints are aqua");
        check(MenuStyle.javaLore("Status: aktiv").startsWith("§a"), "positive state is green");
        check(MenuStyle.javaLore("Status: inaktiv").startsWith("§7"), "inaktiv is not mistaken for aktiv");
        check(MenuStyle.javaLore("Optionen:").startsWith("§e"), "short headings are yellow");
        check(MenuStyle.javaLore("⚠ Nicht rückgängig").startsWith("§c"), "warnings are red");
        check(MenuStyle.javaLore("").equals("§7"), "empty lore stays a spacer");
        check(MenuStyle.javaLore("Zeile 1\nZeile 2").equals("§7Zeile 1\n§7Zeile 2"), "multi-line lore keeps its colour");
        check(!MenuStyle.javaLore("§kX").contains("§k"), "caller formatting is stripped");
        // Frame colours from 10.28.0 stay unchanged.
        check(MenuStyle.frame(0, 54) == Material.LIGHT_BLUE_STAINED_GLASS_PANE, "frame corners unchanged");

        // Bedrock buttons: bold first line, regular detail lines, red for destructive actions.
        check(MenuStyle.button("Spieler\nOnline: 4").equals("§0§lSpieler\n§r§0Online: 4"), "two-line button");
        check(MenuStyle.button("Backup löschen").equals("§c§lBackup löschen"), "destructive button");
        check(MenuStyle.button("").equals("§0§l"), "empty button");
        // Bedrock body: headings and bullets.
        String body = MenuStyle.body("Einstellungen:\n- Chat aus\nNormaler Text");
        check(body.equals("§e§lEinstellungen:§r§f\n§7• §fChat aus\nNormaler Text"), "structured body: " + body);
        check(MenuStyle.body("Link: https://example.org/a:").contains("https://example.org/a:"), "URLs are never headings");
        check(MenuStyle.body("§cFehler").equals("§f§cFehler"), "error colour survives");
        // Bedrock icons: new mappings, old ones unchanged.
        check(MenuStyle.icon("Spieler-Homes").equals("textures/items/bed_red"), "homes icon");
        check(MenuStyle.icon("Tickets").equals("textures/items/paper"), "ticket icon");
        check(MenuStyle.icon("Shop & Punkte").equals("textures/items/emerald"), "shop icon");
        check(MenuStyle.icon("Länder verwalten").equals("textures/items/map_filled"), "lands icon");
        check(MenuStyle.icon("Zurück").equals("textures/ui/chevron_left"), "back icon unchanged");
        check(MenuStyle.icon("Nether").equals(MenuStyle.dimensionIcon("NETHER")), "nether icon unchanged");

        // Paper dialogs.
        check(NativeTextDialogs.multiline("a\nb") && NativeTextDialogs.multiline("x".repeat(81)), "long values are multi-line");
        check(!NativeTextDialogs.multiline("kurz") && !NativeTextDialogs.multiline(null), "short values stay single-line");
        var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
        check(plain.serialize(NativeTextDialogs.body("Optionen:\n- Eins\nText")).equals("Optionen:\n• Eins\nText"), "dialog body structure");
        check(NativeTextDialogs.title("§aBackups").color().equals(NativeTextDialogs.ACCENT), "dialog title uses the accent");
        check(NativeTextDialogs.label("Welt löschen").color() == net.kyori.adventure.text.format.NamedTextColor.RED, "destructive dialog button is red");
        check(NativeTextDialogs.label("Öffnen").color() == null, "normal dialog button keeps native colour");

        // Discord embeds.
        check(DiscordStyle.footer("Simplex SMP", "Sicherheitswarnung", "10.34.0").equals("Simplex SMP · Sicherheitswarnung · v10.34.0"), "footer format");
        check(DiscordStyle.footer("", null, "").equals("Simplex Admin Suite"), "empty footer falls back");
        check(DiscordStyle.footer("A\nB", "x".repeat(3000), "1").length() <= 2048, "footer within Discord limit");
        check(!DiscordStyle.footer("A\nB", "C", "1").contains("\n"), "no control characters in footer");
        System.out.println("PASS 10.34.0 menu style (Bedrock, Java, Paper dialogs) and Discord embeds");
    }
}
