package eu.simplexsmp.adminsuite;
import java.util.*;
import java.time.Duration;
import java.util.function.*;
import org.bukkit.entity.Player;
import net.kyori.adventure.text.Component;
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

    static boolean prompt(SimplexAdminSuite plugin,Player p,String title,String initial,BooleanSupplier allowed,Consumer<String> action){
        if(plugin.isBedrockClient(p))return false;
        try{
            UUID owner=p.getUniqueId(),generation=UUID.randomUUID();generations.put(owner,generation);String previous=initial==null?"":initial;
            var callback=DialogAction.customClick((view,audience)->{
                if(!(audience instanceof Player sender)||!sender.getUniqueId().equals(owner)||!generations.remove(owner,generation))return;
                String value=view.getText("value");plugin.runAdminTask(()->{if(p.isOnline()&&allowed.getAsBoolean()&&value!=null&&value.length()<=4000)action.accept(value);});
            },ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(5)).build());
            Dialog dialog=Dialog.create(builder->builder.empty().base(DialogBase.builder(Component.text(title)).inputs(List.of(DialogInput.text("value",Component.text(plugin.playerText(p,"Neuer Wert","New value"))).initial(previous.substring(0,Math.min(4000,previous.length()))).maxLength(4000).width(300).build())).build()).type(DialogType.confirmation(
                ActionButton.builder(Component.text(plugin.playerText(p,"Übernehmen","Apply"))).action(callback).build(),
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
            Dialog dialog = Dialog.create(builder -> builder.empty().base(DialogBase.builder(Component.text(title))
                .body(List.of(io.papermc.paper.registry.data.dialog.body.DialogBody.plainMessage(Component.text(detail)))).build())
                .type(DialogType.confirmation(ActionButton.builder(Component.text(label)).action(callback).build(),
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
}
