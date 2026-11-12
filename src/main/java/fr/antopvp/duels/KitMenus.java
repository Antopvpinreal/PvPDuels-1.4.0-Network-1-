package fr.antopvp.duels;

import static fr.antopvp.duels.DuelsPlugin.say;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

final class KitMenus implements Listener {
    private static final int PAGE_SIZE = 45;
    private static final int BACK = 45;
    private static final int INFO = 46;
    private static final int EDIT = 49;
    private static final int RESET = 51;
    private static final int SAVE = 53;
    private final DuelsPlugin plugin;
    private final DuelMatches matches;
    private final NamespacedKey key;

    KitMenus(DuelsPlugin plugin, DuelMatches matches) {
        this.plugin = plugin;
        this.matches = matches;
        key = new NamespacedKey(plugin, "kit_editor");
    }

    static ItemStack icon(Material material, String name, String... lore) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(Component.text(name, NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
            meta.lore(java.util.Arrays.stream(lore)
                    .map(line -> Component.text(line, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false))
                    .toList());
        });
        return item;
    }

    ItemStack token() {
        ItemStack item = icon(Material.WRITABLE_BOOK, "Éditeur de kits",
                "Clic droit pour organiser tes kits de duel.");
        item.editMeta(meta -> meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1));
        return item;
    }

    boolean isToken(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    private boolean canOpen(Player player) {
        return player.isOnline() && !player.isDead() && player.hasPermission("pvpduels.play")
                && matches.match(player) == null && !matches.recovering(player);
    }

    void openIndex(Player player, int requestedPage) {
        check(player);
        List<String> ids = plugin.kitIds().stream().sorted().toList();
        int page = Math.clamp(requestedPage, 0, Math.max(0, (ids.size() - 1) / PAGE_SIZE));
        player.openInventory(new Index(ids, page).getInventory());
    }

    void openKit(Player player, String id, boolean edit) throws IOException {
        check(player);
        DuelsPlugin.Kit kit = plugin.kit(id);
        if (kit == null) {
            throw new IllegalArgumentException("Kit introuvable.");
        }
        KitLayout layout = edit ? plugin.profiles.layout(player.getUniqueId(), id, kit)
                : KitLayout.original(kit.heldSlot());
        player.openInventory(new Editor(id, kit, layout, edit).getInventory());
    }

    private void check(Player player) {
        if (!canOpen(player)) {
            throw new IllegalArgumentException("L’éditeur de kits est disponible hors duel.");
        }
        if (!player.getItemOnCursor().getType().isAir()) {
            throw new IllegalArgumentException("Dépose d’abord l’objet sur ton curseur.");
        }
    }

    @EventHandler
    public void onUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !isToken(event.getItem())
                || (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK)) {
            return;
        }
        event.setCancelled(true);
        run(event.getPlayer(), () -> openIndex(event.getPlayer(), 0));
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Menu menu)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !canOpen(player)
                || event.getClickedInventory() != menu.getInventory()
                || (event.getClick() != ClickType.LEFT && event.getClick() != ClickType.RIGHT)) {
            return;
        }
        int slot = event.getRawSlot();
        boolean right = event.getClick() == ClickType.RIGHT;
        menu.click(player, slot, right);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Menu) {
            event.setCancelled(true);
        }
    }

    @FunctionalInterface
    private interface MenuAction {
        void run() throws IOException;
    }

    private void run(Player player, MenuAction action) {
        try {
            action.run();
        } catch (IllegalArgumentException exception) {
            say(player, exception.getMessage());
        } catch (IOException exception) {
            plugin.getLogger().log(Level.WARNING, "Impossible d’accéder à la disposition du kit.", exception);
            say(player, "Impossible de lire ou d’enregistrer la disposition.");
        }
    }

    private void nextTick(Player player, Inventory current, MenuAction action) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (canOpen(player) && player.getOpenInventory().getTopInventory() == current) {
                run(player, action);
            }
        });
    }

    private abstract class Menu implements InventoryHolder {
        private final Inventory inventory;

        Menu(String title) {
            inventory = Bukkit.createInventory(this, 54, Component.text(title));
        }

        @Override
        public final Inventory getInventory() {
            return inventory;
        }

        abstract void click(Player player, int slot, boolean right);
    }

    private final class Index extends Menu {
        private final List<String> ids;
        private final int page;

        Index(List<String> all, int page) {
            super("Tes kits • Page " + (page + 1));
            this.page = page;
            int start = page * PAGE_SIZE;
            ids = all.subList(start, Math.min(all.size(), start + PAGE_SIZE));
            for (int i = 0; i < ids.size(); i++) {
                getInventory().setItem(i, icon(Material.IRON_SWORD, ids.get(i), "Clique pour organiser ce kit."));
            }
            if (page > 0) {
                getInventory().setItem(BACK, icon(Material.ARROW, "Page précédente"));
            }
            if (start + PAGE_SIZE < all.size()) {
                getInventory().setItem(SAVE, icon(Material.ARROW, "Page suivante"));
            }
            getInventory().setItem(EDIT, icon(Material.WRITABLE_BOOK,
                    all.isEmpty() ? "Aucun kit disponible" : "Choisis un kit"));
        }

        @Override
        void click(Player player, int slot, boolean right) {
            if (slot >= 0 && slot < ids.size()) {
                nextTick(player, getInventory(), () -> openKit(player, ids.get(slot), true));
            } else if (slot == BACK && page > 0) {
                nextTick(player, getInventory(), () -> openIndex(player, page - 1));
            } else if (slot == SAVE && getInventory().getItem(SAVE) != null) {
                nextTick(player, getInventory(), () -> openIndex(player, page + 1));
            }
        }
    }

    private final class Editor extends Menu {
        private final String id;
        private final DuelsPlugin.Kit kit;
        private final boolean edit;
        private KitLayout layout;
        private int selected = -1;

        Editor(String id, DuelsPlugin.Kit kit, KitLayout layout, boolean edit) {
            super((edit ? "Disposition • " : "Aperçu • ") + id);
            this.id = id;
            this.kit = kit;
            this.layout = layout;
            this.edit = edit;
            render();
        }

        private void render() {
            Inventory inv = getInventory();
            var items = layout.apply(kit.items());
            for (int slot = 0; slot < KitLayout.STORAGE; slot++) {
                int index = layoutIndex(slot);
                inv.setItem(slot, items[index]);
            }
            for (int slot = 36; slot <= 39; slot++) {
                inv.setItem(slot, items[75 - slot]);
            }
            inv.setItem(40, items[KitLayout.OFF_HAND]);
            inv.setItem(41, items[41]);
            inv.setItem(42, items[42]);
            inv.setItem(BACK, icon(Material.ARROW, "Tous les kits"));
            inv.setItem(INFO, icon(Material.PAPER, "Inventaire, barre rapide, armure et main secondaire",
                    "L’armure reste fixe."));
            if (!edit) {
                inv.setItem(EDIT, icon(Material.WRITABLE_BOOK, "Modifier ma disposition"));
                return;
            }
            String selectedSlot = selected == -1 ? "Aucune case sélectionnée"
                    : selected == KitLayout.STORAGE ? "Main secondaire sélectionnée"
                    : "Case " + (selected + 1) + " sélectionnée";
            inv.setItem(EDIT, icon(Material.WRITABLE_BOOK, selectedSlot,
                    "Clique sur deux cases pour les échanger.",
                    "Clic droit sur la barre rapide pour choisir l’emplacement de départ.",
                    "Emplacement de départ : " + (layout.held() + 1)));
            inv.setItem(RESET, icon(Material.BARRIER, "Remettre la disposition d’origine", "Clique ensuite sur Enregistrer."));
            inv.setItem(SAVE, icon(Material.LIME_DYE, "Enregistrer ma disposition"));
        }

        @Override
        void click(Player player, int slot, boolean right) {
            if (slot == BACK) {
                nextTick(player, getInventory(), () -> openIndex(player, 0));
            } else if (!edit && slot == EDIT) {
                nextTick(player, getInventory(), () -> openKit(player, id, true));
            } else if (edit && slot == SAVE) {
                nextTick(player, getInventory(), () -> {
                    var current = plugin.kit(id);
                    if (current == null || !Objects.equals(current.revision(), kit.revision())) {
                        player.closeInventory();
                        throw new IllegalArgumentException("Le kit a changé. Rouvre l’éditeur.");
                    }
                    plugin.profiles.saveLayout(player.getUniqueId(), id, kit.revision(), layout);
                    player.closeInventory();
                    say(player, "Ta disposition pour " + id + " est enregistrée.");
                });
            } else if (edit && slot == RESET) {
                layout = KitLayout.original(kit.heldSlot());
                selected = -1;
                render();
            } else if (edit && (slot >= 0 && slot < KitLayout.STORAGE || slot == 40)) {
                int index = layoutIndex(slot);
                if (right && index < KitLayout.HOTBAR) {
                    layout.selectHotbar(index);
                } else if (!right && selected == -1) {
                    selected = index;
                } else if (!right) {
                    layout.swap(selected, index);
                    selected = -1;
                }
                render();
            }
        }

        private int layoutIndex(int slot) {
            if (slot == 40) {
                return KitLayout.STORAGE;
            }
            return slot < 27 ? slot + KitLayout.HOTBAR : slot - 27;
        }
    }
}
