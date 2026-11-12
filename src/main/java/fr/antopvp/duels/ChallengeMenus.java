package fr.antopvp.duels;

import static fr.antopvp.duels.DuelsPlugin.say;
import static fr.antopvp.duels.KitMenus.icon;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

final class ChallengeMenus implements Listener {
    private static final int PAGE_SIZE = 45;
    private static final int ARENA = 10;
    private static final int KIT = 11;
    private static final int ROUNDS_SLOT = 13;
    private static final int DURATION = 15;
    private static final int CANCEL = 18;
    private static final int SEND = 26;

    private enum Screen { SETTINGS, ARENAS, KITS }

    private static final class Draft {
        final UUID target;
        final String name;
        String kit;
        String arena;
        int rounds;
        int duration;
        final int countdown;

        Draft(Player target, String kit, String arena, DuelMatches.Rules defaults) {
            this.target = target.getUniqueId();
            this.name = target.getName();
            this.kit = kit;
            this.arena = arena;
            rounds = defaults.rounds();
            duration = defaults.roundSeconds();
            countdown = defaults.countdown();
        }

        DuelMatches.Rules rules() {
            return new DuelMatches.Rules(rounds, countdown, duration);
        }
    }

    private final DuelsPlugin plugin;
    private final DuelMatches matches;
    private final List<Integer> durations;

    ChallengeMenus(DuelsPlugin plugin, DuelMatches matches) {
        this.plugin = plugin;
        this.matches = matches;
        durations = Stream.of(60, 120, 180, 300, 600, matches.defaults().roundSeconds()).distinct().sorted().toList();
    }

    void open(Player player, Player target, String kit, String arena) {
        if (!matches.canChallenge(player, target)) {
            return;
        }
        if (!player.getItemOnCursor().getType().isAir()) {
            say(player, "Dépose d’abord l’objet sur ton curseur.");
            return;
        }
        show(player, new Draft(target, kit, arena, matches.defaults()), Screen.SETTINGS, 0);
    }

    private void show(Player player, Draft draft, Screen screen, int page) {
        List<String> options = switch (screen) {
            case SETTINGS -> List.of();
            case ARENAS -> plugin.network.lobby() ? plugin.network.arenaNames() : plugin.arenaIds().stream().filter(id -> {
                Arena arena = plugin.arena(id);
                return arena != null && arena.ready() && arena.pvpEnabled() && arena.rules().allows(ArenaRules.Option.OPEN);
            }).sorted().toList();
            case KITS -> {
                Arena arena = draft.arena == null || plugin.network.lobby() ? null : plugin.arena(draft.arena);
                yield plugin.kitIds().stream().filter(id -> arena == null || arena.rules().allKits()
                        || arena.rules().kits().contains(id)).sorted().toList();
            }
        };
        player.openInventory(new Menu(draft, screen, page, options).getInventory());
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Menu menu)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() != menu.inventory
                || (!event.getClick().isLeftClick() && !event.getClick().isRightClick())) {
            return;
        }
        int slot = event.getRawSlot();
        int step = (event.getClick().isRightClick() ? -1 : 1) * (event.isShiftClick() ? 10 : 1);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && player.hasPermission("pvpduels.play") && matches.available(player)
                    && player.getOpenInventory().getTopInventory() == menu.inventory) {
                menu.click(player, slot, step);
            }
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Menu) {
            event.setCancelled(true);
        }
    }

    private static int cycle(List<Integer> values, int current, int step) {
        return values.get(Math.floorMod(values.indexOf(current) + step, values.size()));
    }

    private final class Menu implements InventoryHolder {
        final Inventory inventory;
        final Draft draft;
        final Screen screen;
        final int page;
        final List<String> options;
        final boolean nextPage;

        Menu(Draft draft, Screen screen, int requestedPage, List<String> options) {
            this.draft = draft;
            this.screen = screen;
            page = Math.clamp(requestedPage, 0, Math.max(0, (options.size() - 1) / PAGE_SIZE));
            int first = page * PAGE_SIZE;
            this.options = options.subList(first, Math.min(first + PAGE_SIZE, options.size()));
            nextPage = first + PAGE_SIZE < options.size();
            String title = switch (screen) {
                case SETTINGS -> "Défier " + draft.name;
                case ARENAS -> "Choisir l’arène • " + (page + 1);
                case KITS -> "Choisir le kit • " + (page + 1);
            };
            inventory = Bukkit.createInventory(this, screen == Screen.SETTINGS ? 27 : 54, Component.text(title));
            if (screen == Screen.SETTINGS) {
                draft.rounds = Math.min(draft.rounds, roundLimit());
                renderSettings();
            } else {
                renderOptions();
            }
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        private int roundLimit() {
            Arena arena = draft.arena == null || plugin.network.lobby() ? null : plugin.arena(draft.arena);
            return arena == null ? matches.maxRounds() : Math.min(matches.maxRounds(), arena.rules().maxRounds());
        }

        void renderSettings() {
            inventory.setItem(ARENA, icon(Material.GRASS_BLOCK,
                    "Arène • " + (draft.arena == null ? "Automatique" : draft.arena), "Clique pour choisir."));
            inventory.setItem(KIT, icon(Material.IRON_SWORD, "Kit • " + draft.kit, "Clique pour choisir."));
            inventory.setItem(ROUNDS_SLOT, icon(Material.PAPER,
                    "Manches • " + draft.rounds + " / " + roundLimit(),
                    "Toutes les manches choisies sont jouées.",
                    "Clic gauche +1 • clic droit −1 • Maj : ±10"));
            inventory.setItem(DURATION, icon(Material.CLOCK, "Durée par manche • " + draft.duration + " s",
                    "Clic gauche suivant • clic droit précédent"));
            inventory.setItem(CANCEL, icon(Material.BARRIER, "Annuler"));
            inventory.setItem(SEND, icon(Material.LIME_DYE, "Envoyer le défi à " + draft.name,
                    draft.rules().description()));
        }

        void renderOptions() {
            for (int slot = 0; slot < options.size(); slot++) {
                String id = options.get(slot);
                String status = screen == Screen.ARENAS && matches.busy(id)
                        ? "Occupée pour le moment." : "Clique pour sélectionner.";
                inventory.setItem(slot, icon(screen == Screen.ARENAS ? Material.GRASS_BLOCK : Material.IRON_SWORD,
                        id, status));
            }
            inventory.setItem(45, icon(Material.BARRIER, "Retour aux paramètres"));
            if (page > 0) {
                inventory.setItem(47, icon(Material.ARROW, "Page précédente"));
            }
            if (screen == Screen.ARENAS) {
                inventory.setItem(49, icon(Material.COMPASS, "Arène automatique", "Utilise une arène libre."));
            }
            if (nextPage) {
                inventory.setItem(51, icon(Material.ARROW, "Page suivante"));
            }
        }

        void click(Player player, int slot, int step) {
            if (screen != Screen.SETTINGS) {
                selectOption(player, slot);
                return;
            }
            switch (slot) {
                case ARENA -> show(player, draft, Screen.ARENAS, 0);
                case KIT -> show(player, draft, Screen.KITS, 0);
                case ROUNDS_SLOT -> draft.rounds = Math.clamp(draft.rounds + step, 1, roundLimit());
                case DURATION -> draft.duration = cycle(durations, draft.duration, Integer.signum(step));
                case CANCEL -> player.closeInventory();
                case SEND -> {
                    Player target = Bukkit.getPlayer(draft.target);
                    if (matches.invite(player, target, draft.kit, draft.arena, draft.rules())) {
                        player.closeInventory();
                    }
                }
                default -> { }
            }
            if (player.getOpenInventory().getTopInventory() == inventory) {
                renderSettings();
            }
        }

        void selectOption(Player player, int slot) {
            if (slot >= 0 && slot < options.size()) {
                if (screen == Screen.ARENAS) {
                    draft.arena = options.get(slot);
                    draft.rounds = Math.min(draft.rounds, roundLimit());
                } else {
                    draft.kit = options.get(slot);
                }
                show(player, draft, Screen.SETTINGS, 0);
            } else if (slot == 45 || slot == 49 && screen == Screen.ARENAS) {
                if (slot == 49) {
                    draft.arena = null;
                }
                show(player, draft, Screen.SETTINGS, 0);
            } else if (slot == 47 && page > 0) {
                show(player, draft, screen, page - 1);
            } else if (slot == 51 && nextPage) {
                show(player, draft, screen, page + 1);
            }
        }
    }
}
