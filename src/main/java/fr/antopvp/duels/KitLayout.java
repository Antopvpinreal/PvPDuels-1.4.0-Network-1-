package fr.antopvp.duels;

import java.util.Arrays;
import java.util.List;

import org.bukkit.inventory.ItemStack;

final class KitLayout {
    static final int HOTBAR = 9;
    static final int STORAGE = 36;
    static final int OFF_HAND = 40;
    private final int[] sourceSlots;
    private int held;

    private KitLayout(int[] sourceSlots, int held) {
        this.sourceSlots = sourceSlots;
        this.held = held;
    }

    static KitLayout original(int held) {
        int[] slots = new int[STORAGE + 1];
        Arrays.setAll(slots, KitLayout::inventorySlot);
        return new KitLayout(slots, held);
    }

    static KitLayout read(List<Integer> slots, int held) {
        if (slots.size() != STORAGE + 1 || held < 0 || held >= HOTBAR) {
            return null;
        }
        var expected = original(held).slots();
        if (!slots.stream().sorted().toList().equals(expected)) {
            return null;
        }
        return new KitLayout(slots.stream().mapToInt(Integer::intValue).toArray(), held);
    }

    static int inventorySlot(int index) {
        return index == STORAGE ? OFF_HAND : index;
    }

    int held() {
        return held;
    }

    void selectHotbar(int slot) {
        held = slot;
    }

    List<Integer> slots() {
        return Arrays.stream(sourceSlots).boxed().toList();
    }

    void swap(int first, int second) {
        int source = sourceSlots[first];
        sourceSlots[first] = sourceSlots[second];
        sourceSlots[second] = source;
    }

    ItemStack[] apply(ItemStack[] base) {
        ItemStack[] arranged = base.clone();
        for (int i = 0; i < sourceSlots.length; i++) {
            arranged[inventorySlot(i)] = base[sourceSlots[i]];
        }
        return arranged;
    }
}
