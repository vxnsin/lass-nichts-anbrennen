package dev.vensin.lna.server.editor;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.Inventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** A chest menu whose slots are buttons. Clicks never move items; the editor cancels them and runs the action. */
final class Menu extends Inventory {

    static final int ROWS = 6;
    static final int SIZE = ROWS * 9;

    private final Map<Integer, Runnable> actions = new HashMap<>();

    Menu(String title) {
        super(InventoryType.CHEST_6_ROW, MiniMessage.miniMessage().deserialize(title));
    }

    Menu button(int slot, ItemStack icon, Runnable action) {
        setItemStack(slot, icon);
        actions.put(slot, action);
        return this;
    }

    Menu button(int slot, Material material, String name, Runnable action, String... lore) {
        return button(slot, icon(material, name, lore), action);
    }

    void click(int slot) {
        Runnable action = actions.get(slot);
        if (action != null) {
            action.run();
        }
    }

    void open(Player player) {
        player.openInventory(this);
    }

    static ItemStack icon(Material material, String name, String... lore) {
        return ItemStack.of(material)
                .with(DataComponents.CUSTOM_NAME, text(name))
                .with(DataComponents.LORE, Arrays.stream(lore).map(Menu::text).toList());
    }

    /** Puts a name and lore on an existing stack, e.g. a custom item shown in the catalogue. */
    static ItemStack relabel(ItemStack stack, String name, List<String> lore) {
        return stack.with(DataComponents.CUSTOM_NAME, text(name))
                .with(DataComponents.LORE, lore.stream().map(Menu::text).toList());
    }

    private static Component text(String miniMessage) {
        return MiniMessage.miniMessage().deserialize(miniMessage).decoration(TextDecoration.ITALIC, false);
    }
}
