package eu.simplexsmp.adminsuite;

import com.sun.net.httpserver.HttpExchange;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** 11.0.0: complete shop management for app and web, including the sold item itself. */
final class ShopAdmin {
    static final String FEATURE = "shop-admin-v2", VIEW = "data.community-tools", MANAGE = "shop.manage", ROUTE = "/v1/shop";
    private ShopAdmin() { }

    static boolean route(SimplexAdminSuite plugin, AppApiManager api, HttpExchange x, AppApiSecurity.Key key, String path, String method, long rev) throws Exception {
        if (!path.equals(ROUTE) && !path.equals(ROUTE + "/materials")) return false;
        api.requirePermission(key, VIEW);
        if (plugin.pointsEconomy == null || plugin.shop == null) throw new AppApiManager.ApiError(503, "Punkte und Shop nicht verfügbar.");
        boolean manage = api.allows(key, MANAGE) && AppApiSecurity.permitted(key, "manage");
        if (method.equals("GET")) {
            if (path.equals(ROUTE)) { AppApiManager.send(x, 200, api.onMain(rev, () -> data(plugin, manage))); return true; }
            String q = AppApiManager.query(x.getRequestURI()).getOrDefault("q", "").toLowerCase(Locale.ROOT).trim().replace(' ', '_');
            List<Object> items = new ArrayList<>();
            for (Material m : Material.values()) { if (items.size() >= 60) break; if (!m.isLegacy() && m.isItem() && !m.isAir() && m.getKey().getKey().contains(q)) items.add(SimplexAdminSuite.appMap("id", m.getKey().getKey(), "stack", m.getMaxStackSize())); }
            List<Object> enchantments = new ArrayList<>(); Registry.ENCHANTMENT.forEach(e -> enchantments.add(SimplexAdminSuite.appMap("id", e.getKey().getKey(), "max", e.getMaxLevel())));
            AppApiManager.send(x, 200, SimplexAdminSuite.appMap("items", items, "enchantments", enchantments)); return true;
        }
        if (!method.equals("POST") || !path.equals(ROUTE)) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt");
        if (!manage) throw new AppApiManager.ApiError(403, "Shop ändern benötigt das Recht " + MANAGE + ".");
        Map<String, Object> body = AppApiManager.body(x, 65_536); String actor = api.actorName(key);
        AppApiManager.send(x, 200, api.onMain(rev, () -> apply(plugin, actor, body)));
        return true;
    }

    private static Map<String, Object> data(SimplexAdminSuite plugin, boolean manage) throws Exception {
        EconomyStore store = plugin.pointsEconomy.store; var metas = store.metas(); var sales = store.sales();
        List<EconomyStore.Offer> offers = new ArrayList<>(store.offers()); offers.sort(SimplexShop.order(metas));
        List<Object> items = new ArrayList<>(), held = new ArrayList<>(), recent = new ArrayList<>(); Set<String> categories = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (var o : offers) {
            var m = metas.getOrDefault(o.id(), EconomyStore.Meta.NONE); if (!m.category().isBlank()) categories.add(m.category()); long[] sold = sales.getOrDefault(o.id(), new long[2]);
            items.add(SimplexAdminSuite.appMap("id", o.id(), "de", o.de(), "en", o.en(), "price", o.price(), "payment", o.itemPayment() ? "items" : "points", "currency", o.itemPayment() ? item(o.currency()) : null, "cost", SimplexShop.cost(o), "stock", o.stock(), "limit", o.limit(), "expires", o.expires(), "icon", o.icon(), "revision", o.revision(), "enabled", o.enabled(),
                "category", m.category(), "position", m.position(), "featured", m.featured(), "descriptionDE", m.de(), "descriptionEN", m.en(), "item", item(o.item()), "sold", sold[0], "revenue", sold[1]));
        }
        for (var r : store.held()) held.add(receipt(plugin, r));
        for (var r : store.recent(40)) recent.add(receipt(plugin, r));
        List<Object> hands = new ArrayList<>();
        if (manage) for (Player p : Bukkit.getOnlinePlayers()) { ItemStack i = p.getInventory().getItemInMainHand(); if (!i.getType().isAir()) hands.add(SimplexAdminSuite.appMap("id", p.getUniqueId().toString(), "name", p.getName(), "item", item(i))); }
        return SimplexAdminSuite.appMap("items", items, "categories", new ArrayList<>(categories), "held", held, "recent", recent, "hands", hands, "manage", manage, "enabled", plugin.getConfig().getBoolean("shop.enabled", true));
    }
    private static Map<String, Object> receipt(SimplexAdminSuite plugin, EconomyStore.Receipt r) { return SimplexAdminSuite.appMap("id", r.id(), "player", plugin.discordAdminPlayerName(r.owner()), "owner", r.owner().toString(), "offer", r.offer(), "item", item(r.item()), "cost", SimplexShop.cost(r), "payment", r.itemPayment() ? "items" : "points", "state", r.state(), "created", r.created()); }
    private static Map<String, Object> item(byte[] bytes) { try { return item(ItemStack.deserializeBytes(bytes)); } catch (RuntimeException e) { return SimplexAdminSuite.appMap("material", "barrier", "amount", 1, "name", "Item nicht lesbar", "lore", List.of(), "enchantments", Map.of(), "glint", false); } }
    private static Map<String, Object> item(ItemStack i) {
        var meta = i.getItemMeta(); Map<String, Object> enchantments = new LinkedHashMap<>();
        i.getEnchantments().forEach((e, l) -> enchantments.put(e.getKey().getKey(), l));
        if (meta instanceof org.bukkit.inventory.meta.EnchantmentStorageMeta book) book.getStoredEnchants().forEach((e, l) -> enchantments.put(e.getKey().getKey(), l));
        return SimplexAdminSuite.appMap("material", i.getType().getKey().getKey(), "amount", i.getAmount(), "name", meta != null && meta.hasDisplayName() ? meta.getDisplayName().replace('§', '&') : "", "lore", meta != null && meta.hasLore() ? meta.getLore().stream().map(l -> l.replace('§', '&')).toList() : List.of(),
            "enchantments", enchantments, "glint", !enchantments.isEmpty() || meta != null && meta.hasEnchantmentGlintOverride() && meta.getEnchantmentGlintOverride(), "unbreakable", meta != null && meta.isUnbreakable(), "max", i.getMaxStackSize());
    }
    /** Starts from the stored item, so data the editor does not show (potions, trims, custom data) is kept. */
    private static ItemStack build(SimplexAdminSuite plugin, Map<String, Object> v, byte[] existing) {
        Material material = Material.matchMaterial(String.valueOf(v.getOrDefault("material", "")));
        if (material == null || material.isAir() || !material.isItem()) throw new IllegalArgumentException("Dieses Item gibt es nicht.");
        ItemStack old = existing == null ? null : ItemStack.deserializeBytes(existing);
        ItemStack i = old != null && old.getType() == material ? old : new ItemStack(material);
        int amount = v.get("amount") instanceof Number n ? n.intValue() : 1;
        if (amount < 1 || amount > i.getMaxStackSize()) throw new IllegalArgumentException("Menge 1–" + i.getMaxStackSize() + " für dieses Item.");
        i.setAmount(amount); var meta = i.getItemMeta(); if (meta == null) return i;
        if (v.get("name") instanceof String s) { if (s.length() > 120) throw new IllegalArgumentException("Itemname zu lang."); meta.setDisplayName(s.isBlank() ? null : plugin.color(s)); }
        if (v.get("lore") instanceof List<?> l) { if (l.size() > 20) throw new IllegalArgumentException("Höchstens 20 Beschreibungszeilen."); meta.setLore(l.isEmpty() ? null : l.stream().map(s -> plugin.color(String.valueOf(s).replaceAll("\\p{Cntrl}", " "))).toList()); }
        if (v.get("unbreakable") instanceof Boolean b) meta.setUnbreakable(b);
        if (v.get("enchantments") instanceof Map<?, ?> m) {
            boolean book = meta instanceof org.bukkit.inventory.meta.EnchantmentStorageMeta;
            if (book) { var b = (org.bukkit.inventory.meta.EnchantmentStorageMeta) meta; for (Enchantment e : new ArrayList<>(b.getStoredEnchants().keySet())) b.removeStoredEnchant(e); } else for (Enchantment e : new ArrayList<>(meta.getEnchants().keySet())) meta.removeEnchant(e);
            for (var e : m.entrySet()) {
                NamespacedKey k = NamespacedKey.fromString(String.valueOf(e.getKey())); Enchantment enchantment = k == null ? null : Registry.ENCHANTMENT.get(k); int level = e.getValue() instanceof Number n ? n.intValue() : 0;
                if (enchantment == null || level < 1 || level > 255) throw new IllegalArgumentException("Verzauberung prüfen: " + e.getKey());
                if (book) ((org.bukkit.inventory.meta.EnchantmentStorageMeta) meta).addStoredEnchant(enchantment, level, true); else meta.addEnchant(enchantment, level, true);
            }
        }
        i.setItemMeta(meta); return i;
    }
    private static String text(Map<String, Object> b, String key, String fallback, int max) { if (!b.containsKey(key)) return fallback; String t = String.valueOf(b.get(key)).replaceAll("[\\p{Cntrl}§]", " ").strip(); if (t.length() > max) throw new IllegalArgumentException("Text zu lang (höchstens " + max + " Zeichen)."); return t; }
    private static long number(Map<String, Object> b, String key, long fallback) { return b.get(key) instanceof Number n ? n.longValue() : fallback; }

    private static Object apply(SimplexAdminSuite plugin, String actor, Map<String, Object> b) throws Exception {
        EconomyStore store = plugin.pointsEconomy.store; String op = String.valueOf(b.getOrDefault("operation", "")), id = String.valueOf(b.getOrDefault("id", ""));
        String notice;
        switch (op) {
            case "save" -> {
                EconomyStore.Offer old = id.isEmpty() ? null : store.offer(id);
                if (!id.isEmpty() && old == null) throw new AppApiManager.ApiError(404, "Artikel nicht gefunden.");
                if (old != null && old.revision() != number(b, "revision", -1)) throw new AppApiManager.ApiError(409, "Der Artikel wurde inzwischen geändert. Bitte neu laden.");
                byte[] item = old == null ? null : old.item();
                if (!String.valueOf(b.getOrDefault("fromHand", "")).isBlank()) item = hand(b.get("fromHand")).serializeAsBytes();
                else if (b.get("item") instanceof Map<?, ?>) item = build(plugin, AppApiManager.object(b.get("item")), item).serializeAsBytes();
                if (item == null) throw new IllegalArgumentException("Zuerst ein Item wählen.");
                byte[] currency = old == null || old.currency() == null ? new byte[0] : old.currency();
                if ("points".equals(b.get("payment"))) currency = new byte[0];
                if ("items".equals(b.get("payment"))) { if (b.get("currency") instanceof Map<?, ?>) { ItemStack c = build(plugin, AppApiManager.object(b.get("currency")), currency.length == 0 ? null : currency); c.setAmount(1); currency = c.serializeAsBytes(); } if (currency.length == 0) throw new IllegalArgumentException("Zahlungsitem wählen."); }
                ItemStack shown = ItemStack.deserializeBytes(item); String fallback = shown.getType().getKey().getKey().replace('_', ' ');
                String de = text(b, "de", old == null ? fallback : old.de(), 100), en = text(b, "en", old == null ? de : old.en(), 100);
                if (de.isBlank() || en.isBlank()) throw new IllegalArgumentException("Name auf Deutsch und Englisch eingeben.");
                String icon = text(b, "icon", old == null ? "" : old.icon(), 180);
                if (icon.isBlank()) icon = "textures/items/" + shown.getType().getKey().getKey(); if (!icon.matches("textures/[a-zA-Z0-9_/-]{1,160}")) throw new IllegalArgumentException("Bedrock-Icon: textures/items/…");
                long expires = number(b, "expires", old == null ? 0 : old.expires()); if (expires != 0 && old != null && expires != old.expires() && expires < System.currentTimeMillis()) throw new IllegalArgumentException("Das Ablaufdatum liegt in der Vergangenheit.");
                String target = old == null ? UUID.randomUUID().toString() : old.id(); EconomyStore.Meta m = store.metas().getOrDefault(target, EconomyStore.Meta.NONE);
                EconomyStore.Meta next = new EconomyStore.Meta(text(b, "category", m.category(), 60), Math.max(0, Math.min(9999, number(b, "position", m.position()))), b.get("featured") instanceof Boolean f ? f : m.featured(), text(b, "descriptionDE", m.de(), 300), text(b, "descriptionEN", m.en(), 300));
                store.put(new EconomyStore.Offer(target, de, en, item, number(b, "price", old == null ? 10 : old.price()), number(b, "stock", old == null ? -1 : old.stock()), number(b, "limit", old == null ? 0 : old.limit()), expires, icon, old == null ? 1 : old.revision(), b.get("enabled") instanceof Boolean e ? e : old == null || old.enabled(), currency));
                store.meta(target, next); id = target; notice = old == null ? "Artikel angelegt." : "Artikel gespeichert."; plugin.suiteAudit(actor, "Shop-Artikel gespeichert", de + " · " + target);
            }
            case "order" -> { if (!(b.get("ids") instanceof List<?> ids) || ids.size() > 1000) throw new IllegalArgumentException("Reihenfolge fehlt."); var metas = store.metas(); int n = 1; for (Object o : ids) { String one = String.valueOf(o); if (store.offer(one) == null) continue; var m = metas.getOrDefault(one, EconomyStore.Meta.NONE); store.meta(one, new EconomyStore.Meta(m.category(), n++, m.featured(), m.de(), m.en())); } notice = "Reihenfolge gespeichert."; plugin.suiteAudit(actor, "Shop sortiert", n - 1 + " Artikel"); }
            case "duplicate" -> { var o = store.offer(id); if (o == null) throw new AppApiManager.ApiError(404, "Artikel nicht gefunden."); String copy = UUID.randomUUID().toString(); store.put(new EconomyStore.Offer(copy, StaffChat.clip(o.de() + " (Kopie)", 100), StaffChat.clip(o.en() + " (copy)", 100), o.item(), o.price(), o.stock(), o.limit(), o.expires(), o.icon(), 1, false, o.currency())); store.meta(copy, store.metas().getOrDefault(id, EconomyStore.Meta.NONE)); id = copy; notice = "Kopie angelegt, noch ausgeschaltet."; plugin.suiteAudit(actor, "Shop-Artikel kopiert", o.de()); }
            case "delete" -> { if (!Boolean.TRUE.equals(b.get("confirmed"))) throw new IllegalArgumentException("Bestätigung fehlt"); var o = store.offer(id); if (o == null) throw new AppApiManager.ApiError(404, "Artikel nicht gefunden."); boolean gone = store.erase(id); notice = gone ? "Artikel gelöscht." : "Es gibt Käufe zu diesem Artikel. Er bleibt ausgeschaltet erhalten."; plugin.suiteAudit(actor, "Shop-Artikel gelöscht", o.de()); }
            case "settle" -> { if (!Boolean.TRUE.equals(b.get("confirmed"))) throw new IllegalArgumentException("Bestätigung fehlt"); notice = plugin.shop.settle(id, String.valueOf(b.get("action")), actor) ? "Kauf geklärt." : "Der Kauf wurde bereits geklärt."; }
            case "shop" -> { boolean on = Boolean.TRUE.equals(b.get("enabled")); plugin.getConfig().set("shop.enabled", on); plugin.saveConfig(); notice = on ? "Shop geöffnet." : "Shop geschlossen."; plugin.suiteAudit(actor, "Shop", notice); }
            default -> throw new IllegalArgumentException("Unbekannte Shop-Aktion.");
        }
        return SimplexAdminSuite.appMap("notice", notice, "id", id);
    }
    private static ItemStack hand(Object player) { Player p = Bukkit.getPlayer(UUID.fromString(String.valueOf(player))); ItemStack i = p == null ? null : p.getInventory().getItemInMainHand().clone(); if (i == null || i.getType().isAir()) throw new IllegalArgumentException("Der Spieler hält gerade kein Item in der Haupthand."); return i; }
}
