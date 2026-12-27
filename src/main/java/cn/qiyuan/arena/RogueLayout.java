package cn.qiyuan.arena;

import io.papermc.paper.datacomponent.DataComponentTypes;
import java.util.Arrays;
import java.util.HashSet;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/** A single player's preferences for one draft. Never retains stacks, quantities or enchantments. */
final class RogueLayout {
    private static final int SIZE = 41;
    private final String[] preferred = new String[SIZE];

    static String family(Material material, String potion) {
        String name = material.name();
        // A tier change or a new enchantment does not move an existing piece of equipment.
        int split = name.lastIndexOf('_');
        if (split >= 0) {
            String kind = name.substring(split + 1);
            switch (kind) {
                case "AXE", "SWORD", "HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS" -> { return kind; }
                default -> { }
            }
        }
        return potion.isEmpty() ? name : name + "/" + potion;
    }

    private static String[] families(ItemStack[] contents) {
        String[] keys = new String[SIZE];
        // Slot 41, when present, is the cursor. It counts for supply carry-over but isn't a destination.
        for (int i = 0; i < Math.min(SIZE, contents.length); i++) {
            ItemStack item = contents[i];
            if (item == null || item.isEmpty()) continue;
            var potion = item.getData(DataComponentTypes.POTION_CONTENTS);
            keys[i] = family(item.getType(), potion == null ? "" : String.valueOf(potion.potion()));
        }
        return keys;
    }

    void remember(ItemStack[] contents) { remember(families(contents)); }

    void remember(String[] current) {
        // Keep the preference of a fully consumed item until its slot is reused. When a family
        // is still present, replace all its previous positions (e.g. three potions became two).
        var seen = new HashSet<>(Arrays.asList(current));
        for (int i = 0; i < SIZE; i++) {
            if (current[i] != null || seen.contains(preferred[i])) preferred[i] = current[i];
        }
    }

    ItemStack[] arrange(ItemStack[] issued) {
        int[] order = order(families(issued));
        ItemStack[] result = new ItemStack[SIZE];
        for (int dest = 0; dest < SIZE; dest++) result[dest] = issued[order[dest]];
        remember(result);
        return result;
    }

    // A permutation of the newly earned loadout, never a copy of the previous round's inventory.
    int[] order(String[] issued) {
        int[] order = new int[SIZE];
        Arrays.fill(order, -1);
        boolean[] used = new boolean[SIZE];
        int freeStorage = 37; // 36 ordinary slots and one off-hand
        for (int src = 0; src < SIZE; src++) if (issued[src] != null && !armor(src)) freeStorage--;
        for (int dest = 0; dest < SIZE; dest++) {
            if (preferred[dest] == null) continue;
            for (int src = 0; src < SIZE; src++) {
                if (used[src] || !preferred[dest].equals(issued[src])) continue;
                if (armor(dest) && src != dest) continue;
                if (armor(src) && src != dest) {
                    // If new supplies filled the last free slot, put this piece back on instead.
                    if (freeStorage == 0) continue;
                    freeStorage--;
                }
                order[dest] = src;
                used[src] = true;
                break;
            }
        }
        // Preserve defaults for new cards where possible, then resolve collisions into open storage.
        for (int src = 0; src < SIZE; src++) {
            if (used[src] || order[src] >= 0 || issued[src] == null) continue;
            order[src] = src;
            used[src] = true;
        }
        int dest = 0;
        for (int src = 0; src < SIZE; src++) {
            if (used[src] || issued[src] == null) continue;
            while (armor(dest) || order[dest] >= 0) dest++;
            order[dest] = src;
            used[src] = true;
        }
        int empty = 0;
        for (int i = 0; i < SIZE; i++) {
            if (order[i] >= 0) continue;
            while (used[empty]) empty++;
            order[i] = empty++;
        }
        return order;
    }

    private static boolean armor(int slot) { return slot >= 36 && slot < 40; }
}
