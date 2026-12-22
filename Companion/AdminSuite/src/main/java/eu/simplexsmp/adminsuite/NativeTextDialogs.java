package eu.simplexsmp.adminsuite;
import java.util.*;
import java.time.Duration;
import java.util.function.*;
import org.bukkit.entity.Player;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.event.ClickCallback;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.*;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
/** Native Paper text prompts and confirmations, with fallbacks handled by the caller. */
final class NativeTextDialogs {
    private static final Map<UUID,UUID> generations=new java.util.concurrent.ConcurrentHashMap<>();
    static boolean active(UUID player) { return generations.containsKey(player); }

    /** 10.34.0: Simplex accent (the app's mint) for dialog headers. */
    static final TextColor ACCENT = TextColor.color(0x4DE0BD);

    /** 10.34.0: bold accent header – identical on every Paper dialog. */
    static Component title(String value) {
        return Component.text(MenuStyle.plain(value == null ? "" : value).strip(), ACCENT, TextDecoration.BOLD);
    }

    /** 10.34.0: body text with the same structure as Bedrock forms – yellow headings, bullets, normal text. */
    static Component body(String value) {
        List<Component> lines = new ArrayList<>();
        for (String raw : MenuStyle.plain(value == null ? "" : value).split("\n", -1)) {
            String line = raw.strip();
            if (!line.isEmpty() && line.endsWith(":") && line.length() <= 48 && !line.contains("://"))
                lines.add(Component.text(line, NamedTextColor.YELLOW, TextDecoration.BOLD));
            else if (line.startsWith("- ") || line.startsWith("* "))
                lines.add(Component.text("• ", NamedTextColor.GRAY).append(Component.text(line.substring(2).strip())));
            else lines.add(Component.text(raw));
        }
        return Component.join(JoinConfiguration.newlines(), lines);
    }

    /** 10.34.0: destructive buttons are red, everything else keeps the native button colour. */
    static Component label(String value) {
        String text = MenuStyle.plain(value == null ? "" : value).strip();
        return MenuStyle.danger(text) ? Component.text(text, NamedTextColor.RED) : Component.text(text);
    }

    /** Long or multi-line values get a multi-line field instead of one cramped line. */
    static boolean multiline(String value) { return value != null && (value.indexOf('\n') >= 0 || value.length() > 80); }

    // Separate callbacks keep secrets out of commands, chat listeners and generic input history.
    static boolean credentials(SimplexAdminSuite plugin, Player p, String heading, boolean login, boolean recovery,
            BooleanSupplier allowed, Consumer<List<String>> submit, Runnable alternate) {
        UUID id=p.getUniqueId(), nonce=UUID.randomUUID();
        if(plugin.isBedrockClient(p)) return false;
        generations.put(id,nonce);
        try {
            var fields=new ArrayList<DialogInput>();
            fields.add(DialogInput.text("first",Component.text(login?"Passwort · Eingabe sichtbar":"Neues Passwort · Eingabe sichtbar")).width(300).maxLength(128).build());
            if(!login) fields.add(DialogInput.text("again",Component.text("Passwort wiederholen")).width(300).maxLength(128).build());
            if(recovery) fields.add(DialogInput.text("note",Component.text("Hinweis für Hauptadmin · IP wird mitgesendet")).width(300).maxLength(240).build());
            var options=ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(3)).build();
            var accept=DialogAction.customClick((view,audience)->{
                if(audience!=p || !generations.remove(id,nonce)) return;
                List<String> values=List.of(Objects.toString(view.getText("first"),""),login?"":Objects.toString(view.getText("again"),""),recovery?Objects.toString(view.getText("note"),""):"");
                plugin.runAdminTask(()->{if(org.bukkit.Bukkit.getPlayer(id)==p && allowed.getAsBoolean()) submit.accept(values);});
            },options);
            var other=DialogAction.customClick((view,audience)->{
                if(audience!=p || !generations.remove(id,nonce)) return;
                plugin.runAdminTask(()->{if(org.bukkit.Bukkit.getPlayer(id)==p && allowed.getAsBoolean()) alternate.run();});
            },options);
            Dialog dialog=Dialog.create(b->b.empty().base(DialogBase.builder(title(heading)).canCloseWithEscape(!login&&!recovery).inputs(fields).build())
                .type(DialogType.confirmation(
                    ActionButton.builder(label(login?"Anmelden":recovery?"Anfrage senden":"Speichern")).action(accept).build(),
                    ActionButton.builder(label(login?"Passwort vergessen?":recovery?"Zur Anmeldung":"Abbrechen")).action(other).build())));
            p.closeInventory();
            p.showDialog(dialog);
            org.bukkit.Bukkit.getScheduler().runTaskLater(plugin,()->generations.remove(id,nonce),3600);
            return true;
        } catch(LinkageError|RuntimeException failure) { generations.remove(id,nonce); return false; }
    }
    static boolean prompt(SimplexAdminSuite plugin,Player p,String title,String initial,BooleanSupplier allowed,Consumer<String> action){
        if(plugin.isBedrockClient(p))return false;
        try{
            UUID owner=p.getUniqueId(),generation=UUID.randomUUID();generations.put(owner,generation);String previous=initial==null?"":initial;
            var callback=DialogAction.customClick((view,audience)->{
                if(!(audience instanceof Player sender)||!sender.getUniqueId().equals(owner)||!generations.remove(owner,generation))return;
                String value=view.getText("value");plugin.runAdminTask(()->{if(p.isOnline()&&allowed.getAsBoolean()&&value!=null&&value.length()<=4000)action.accept(value);});
            },ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(5)).build());
            var input=DialogInput.text("value",Component.text(plugin.playerText(p,"Neuer Wert","New value"),NamedTextColor.GRAY)).initial(previous.substring(0,Math.min(4000,previous.length()))).maxLength(4000).width(320);
            if(multiline(previous))input.multiline(io.papermc.paper.registry.data.dialog.input.TextDialogInput.MultilineOptions.create(12,120));
            Dialog dialog=Dialog.create(builder->builder.empty().base(DialogBase.builder(title(title)).canCloseWithEscape(true).inputs(List.of(input.build())).build()).type(DialogType.confirmation(
                ActionButton.builder(Component.text(plugin.playerText(p,"Übernehmen","Apply"),ACCENT)).action(callback).build(),
                ActionButton.builder(Component.text(plugin.playerText(p,"Abbrechen","Cancel"))).build())));
            p.closeInventory();p.showDialog(dialog);org.bukkit.Bukkit.getScheduler().runTaskLater(plugin,()->generations.remove(owner,generation),6000);return true;
        }catch(LinkageError|RuntimeException unsupported){generations.remove(p.getUniqueId());return false;}
    }
    static boolean confirm(SimplexAdminSuite plugin, Player player, String title, String detail,
                           String label, BooleanSupplier allowed, Runnable accept) {
        return confirm(plugin, player, title, detail, label, allowed, accept, null);
    }

    static boolean confirm(SimplexAdminSuite plugin, Player player, String title, String detail,
                           String label, BooleanSupplier allowed, Runnable accept, Runnable cancel) {
        if (plugin.isBedrockClient(player) || org.bukkit.Bukkit.getPlayer(player.getUniqueId()) != player) return false;
        UUID owner = player.getUniqueId(), generation = UUID.randomUUID();
        try {
            generations.put(owner, generation);
            var callback = DialogAction.customClick((view, audience) -> {
                if (!(audience instanceof Player sender) || sender != player || !generations.remove(owner, generation)) return;
                plugin.runAdminTask(() -> { if (player.isOnline() && allowed.getAsBoolean()) accept.run(); });
            }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(2)).build());
            var dismiss = DialogAction.customClick((view, audience) -> {
                if (!(audience instanceof Player sender) || sender != player || !generations.remove(owner, generation)) return;
                plugin.runAdminTask(() -> { if (cancel != null && player.isOnline() && allowed.getAsBoolean()) cancel.run(); });
            }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(2)).build());
            Dialog dialog = Dialog.create(builder -> builder.empty().base(DialogBase.builder(title(title)).canCloseWithEscape(true)
                .body(List.of(io.papermc.paper.registry.data.dialog.body.DialogBody.plainMessage(body(detail)))).build())
                .type(DialogType.confirmation(ActionButton.builder(MenuStyle.danger(label) ? label(label) : Component.text(MenuStyle.plain(label), ACCENT)).action(callback).build(),
                    ActionButton.builder(Component.text(plugin.playerText(player, "Schließen", "Close"))).action(dismiss).build())));
            if (player.getOpenInventory().getTopInventory().getType() != org.bukkit.event.inventory.InventoryType.CRAFTING) player.closeInventory();
            player.showDialog(dialog);
            org.bukkit.Bukkit.getScheduler().runTaskLater(plugin, () -> generations.remove(owner, generation), 2400);
            return true;
        } catch (LinkageError | RuntimeException unsupported) {
            generations.remove(owner, generation);
            return false;
        }
    }

    /** 10.28.0: one dialog choice (label, hover text, action). */
    record Choice(String label, String tooltip, Runnable action) { }

    /**
     * 10.28.0: Paper dialog with several buttons – replaces chest menus for Java players. Returns false when the
     * client or server cannot show dialogs; the caller then opens the inventory menu as before.
     */
    static boolean choice(SimplexAdminSuite plugin, Player player, String title, String detail, List<Choice> choices, BooleanSupplier allowed) {
        if (plugin.isBedrockClient(player) || choices.isEmpty() || org.bukkit.Bukkit.getPlayer(player.getUniqueId()) != player) return false;
        UUID owner = player.getUniqueId(), generation = UUID.randomUUID();
        try {
            generations.put(owner, generation);
            List<ActionButton> buttons = new ArrayList<>();
            for (Choice c : choices) {
                var click = DialogAction.customClick((view, audience) -> {
                    if (!(audience instanceof Player sender) || sender != player || !generations.remove(owner, generation)) return;
                    plugin.runAdminTask(() -> {
                        if (!player.isOnline() || active(owner)) return;
                        try {
                            if (allowed.getAsBoolean()) c.action().run();
                        } finally {
                            // Wait for chained screens. A terminal action must release the waiting client.
                            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                                if (player.isOnline() && !active(owner)) player.closeDialog();
                            });
                        }
                    });
                }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(10)).build());
                var b = ActionButton.builder(label(c.label())).width(choices.size() > 4 ? 150 : 240).action(click);
                String tip = MenuStyle.plain(c.tooltip() == null ? "" : c.tooltip());
                if (!tip.isBlank()) b.tooltip(Component.text(tip.length() > 300 ? tip.substring(0, 300) + " …" : tip));
                buttons.add(b.build());
            }
            var dismiss = DialogAction.customClick((view, audience) -> {
                if (audience == player && generations.remove(owner, generation))
                    plugin.runAdminTask(() -> { if (player.isOnline() && !active(owner)) player.closeDialog(); });
            }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(10)).build());
            var close = ActionButton.builder(Component.text(plugin.playerText(player, "Schließen", "Close"), NamedTextColor.GRAY)).width(choices.size() > 4 ? 150 : 240).action(dismiss).build();
            var base = DialogBase.builder(title(title)).canCloseWithEscape(true)
                .afterAction(DialogBase.DialogAfterAction.WAIT_FOR_RESPONSE);
            if (detail != null && !detail.isBlank()) base.body(List.of(io.papermc.paper.registry.data.dialog.body.DialogBody.plainMessage(body(detail))));
            Dialog dialog = Dialog.create(builder -> builder.empty().base(base.build())
                    .type(DialogType.multiAction(buttons).columns(choices.size() > 4 ? 2 : 1).exitAction(close).build()));
            if (player.getOpenInventory().getTopInventory().getType() != org.bukkit.event.inventory.InventoryType.CRAFTING) player.closeInventory();
            player.showDialog(dialog);
            org.bukkit.Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (generations.remove(owner, generation) && player.isOnline()) player.closeDialog();
            }, 11980);
            return true;
        } catch (LinkageError | RuntimeException unsupported) {
            generations.remove(owner, generation);
            return false;
        }
    }
}
