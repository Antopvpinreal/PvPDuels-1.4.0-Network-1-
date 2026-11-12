package fr.antopvp.duels;

import static fr.antopvp.duels.DuelsPlugin.say;
import static fr.antopvp.duels.KitMenus.icon;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

final class ArenaMenus implements Listener {
    private static final int PAGE_SIZE = 45;
    private static final List<String> POINTS = List.of("pos1", "pos2", "spawn1", "spawn2");

    private final DuelsPlugin plugin;
    private final DuelMatches matches;

    ArenaMenus(DuelsPlugin plugin, DuelMatches matches) {
        this.plugin = plugin;
        this.matches = matches;
    }

    void open(Player player, String id) {
        if (plugin.network.lobby()) {
            say(player, "Configure les arènes sur le serveur duel.");
        } else if (matches.match(player) != null || matches.recovering(player)) {
            say(player, "Quitte d’abord ton duel.");
        } else if (!player.getItemOnCursor().getType().isAir()) {
            say(player, "Dépose d’abord l’objet sur ton curseur.");
        } else {
            show(player, id, false, 0);
        }
    }

    private void show(Player player, String id, boolean kits, int page) {
        Arena arena = plugin.arena(id);
        if (arena == null) {
            say(player, "Arène introuvable.");
            return;
        }
        player.openInventory(new Menu(arena, kits, page).inventory);
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Menu menu)) {
            return;
        }
        event.setCancelled(true);
        ClickType click = event.getClick();
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() != menu.inventory
                || (click != ClickType.LEFT && click != ClickType.RIGHT
                && click != ClickType.SHIFT_LEFT && click != ClickType.SHIFT_RIGHT)) {
            return;
        }
        int slot = event.getRawSlot();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && player.hasPermission("pvpduels.admin") && matches.match(player) == null
                    && !matches.recovering(player) && player.getOpenInventory().getTopInventory() == menu.inventory) {
                try {
                    menu.click(player, slot, click);
                } catch (IOException e) {
                    plugin.getLogger().log(Level.WARNING, "Impossible d’enregistrer l’arène " + menu.id, e);
                    say(player, "Échec de l’enregistrement de l’arène.");
                }
            }
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Menu) {
            event.setCancelled(true);
        }
    }

    private final class Menu implements InventoryHolder {
        final Inventory inventory;
        final String id;
        final boolean kits;
        final int page;
        final List<String> choices;
        final boolean nextPage;

        Menu(Arena arena, boolean kits, int requestedPage) {
            id = arena.id();
            this.kits = kits;
            List<String> all = kits ? plugin.kitIds().stream().sorted().toList() : List.of();
            page = Math.clamp(requestedPage, 0, Math.max(0, (all.size() - 1) / PAGE_SIZE));
            int offset = page * PAGE_SIZE;
            choices = all.subList(offset, Math.min(all.size(), offset + PAGE_SIZE));
            nextPage = offset + PAGE_SIZE < all.size();
            inventory = Bukkit.createInventory(this, kits ? 54 : 27,
                    Component.text((kits ? "Kits autorisés • " : "Configurer • ") + id));
            render(arena);
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        private void render(Arena arena) {
            var rules = arena.rules();
            if (kits) {
                for (int slot = 0; slot < choices.size(); slot++) {
                    String kit = choices.get(slot);
                    boolean allowed = rules.allKits() || rules.kits().contains(kit);
                    inventory.setItem(slot, icon(allowed ? Material.LIME_DYE : Material.GRAY_DYE, kit,
                            rules.allKits() ? "Tous autorisés • Clique pour garder ce kit seul."
                                    : allowed ? "Autorisé • Clique pour retirer." : "Bloqué • Clique pour autoriser."));
                }
                inventory.setItem(45, icon(Material.ARROW, "Retour aux réglages"));
                inventory.setItem(49, icon(Material.CHEST, "Autoriser tous les kits"));
                if (page > 0) {
                    inventory.setItem(47, icon(Material.ARROW, "Page précédente"));
                }
                if (nextPage) {
                    inventory.setItem(51, icon(Material.ARROW, "Page suivante"));
                }
                return;
            }
            ArenaRules.Option[] options = ArenaRules.Option.values();
            for (int slot = 0; slot < options.length; slot++) {
                var option = options[slot];
                boolean active = rules.allows(option);
                inventory.setItem(slot, icon(active ? Material.LIME_DYE : Material.GRAY_DYE,
                        option.label + " • " + (active ? "Oui" : "Non"), "Clique pour changer."));
            }
            inventory.setItem(10, icon(Material.CHEST, "Kits autorisés",
                    rules.allKits() ? "Tous les kits." : rules.kits().size() + " kit(s) autorisé(s)."));
            inventory.setItem(12, icon(Material.PAPER, "Maximum de manches • " + rules.maxRounds(),
                    "Clic gauche +1 • clic droit −1 • Maj : ±10"));
            var points = java.util.Arrays.asList(arena.pos1(), arena.pos2(), arena.spawn1(), arena.spawn2());
            for (int index = 0; index < POINTS.size(); index++) {
                inventory.setItem(18 + index, icon(index < 2 ? Material.COMPASS : Material.ENDER_EYE,
                        POINTS.get(index) + (points.get(index) == null ? " • à placer" : " • enregistré"),
                        "Clique pour enregistrer ta position actuelle."));
            }
        }

        void click(Player player, int slot, ClickType click) throws IOException {
            if (kits && slot == 45) {
                show(player, id, false, 0);
                return;
            }
            if (!kits && slot == 10 || kits && (slot == 47 && page > 0 || slot == 51 && nextPage)) {
                show(player, id, true, !kits ? 0 : page + (slot == 47 ? -1 : 1));
                return;
            }
            if (matches.busy(id) || !plugin.terrainAvailable(id)) {
                say(player, "Cette arène est occupée ou son terrain doit être restauré.");
                return;
            }
            var data = plugin.editArenas();
            ConfigurationSection section = data.getConfigurationSection(id);
            if (section == null) {
                player.closeInventory();
                say(player, "Cette arène a été supprimée.");
                return;
            }
            ArenaRules rules = ArenaRules.read(section);
            if (kits && slot >= 0 && slot < choices.size()) {
                String kit = choices.get(slot);
                if (!plugin.kitIds().contains(kit)) {
                    show(player, id, true, page);
                    return;
                }
                var selected = new ArrayList<>(rules.kits());
                if (!selected.remove(kit)) {
                    selected.add(kit);
                }
                selected.sort(String::compareTo);
                section.set("rules.kits", selected);
            } else if (kits && slot == 49) {
                section.set("rules.kits", null);
            } else if (!kits && slot >= 0 && slot < ArenaRules.Option.values().length) {
                var option = ArenaRules.Option.values()[slot];
                section.set("rules." + option.key, !rules.allows(option));
            } else if (!kits && slot == 12) {
                int step = (click.isRightClick() ? -1 : 1) * (click.isShiftClick() ? 10 : 1);
                section.set("rules.max-rounds", Math.clamp(rules.maxRounds() + step, 1, 255));
            } else if (!kits && slot >= 18 && slot < 18 + POINTS.size()) {
                Arena.savePoint(section, POINTS.get(slot - 18), player.getLocation());
            } else {
                return;
            }
            plugin.storeArenas(data);
            render(plugin.arena(id));
            if (!kits && slot >= 18 && slot < 18 + POINTS.size()) {
                say(player, POINTS.get(slot - 18) + " enregistré.");
            }
        }
    }
}
