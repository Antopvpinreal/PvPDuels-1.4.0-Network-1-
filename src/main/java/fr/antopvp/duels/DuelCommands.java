package fr.antopvp.duels;

import static fr.antopvp.duels.DuelsPlugin.say;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

final class DuelCommands implements TabExecutor {
    private static final List<String> DUEL_ACTIONS = List.of("accept", "deny", "leave", "queue", "rematch",
            "stats", "top", "history", "invites", "matches", "help");
    private static final List<String> KIT_ACTIONS = List.of("list", "preview", "editor", "reset", "help");
    private static final List<String> KIT_ADMIN = List.of("save", "update", "delete", "giveeditor");
    private static final List<String> ARENA_ACTIONS = List.of("create", "pos1", "pos2", "spawn1",
            "spawn2", "list", "delete", "stop", "settings", "help");

    private final DuelsPlugin plugin;
    private final DuelMatches matches;
    private final KitMenus menus;
    private final ChallengeMenus challenges;
    private final ArenaMenus arenaMenus;

    DuelCommands(DuelsPlugin plugin, DuelMatches matches, KitMenus menus, ChallengeMenus challenges, ArenaMenus arenaMenus) {
        this.plugin = plugin;
        this.matches = matches;
        this.menus = menus;
        this.challenges = challenges;
        this.arenaMenus = arenaMenus;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (sender instanceof Player player && matches.recovering(player)) {
            say(sender, "La récupération de ton inventaire est en attente.");
            return true;
        }
        try {
            switch (command.getName()) {
                case "duel" -> duel(sender, args);
                case "duelkit" -> kits(sender, args);
                case "duelarena" -> arenas(sender, args);
                case "ff" -> forfeit(sender, args);
                default -> throw new IllegalArgumentException("Commande inconnue.");
            }
        } catch (IllegalArgumentException exception) {
            say(sender, exception.getMessage());
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Opération PvPDuels impossible.", exception);
            say(sender, "Impossible de lire ou d’enregistrer les données. Vérifie la console.");
        }
        return true;
    }

    private void duel(CommandSender sender, String[] args) throws IOException {
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            say(sender, "/duel <joueur> (menu de défi) • /duel accept [joueur] • /duel deny [joueur] • /duel leave • /ff");
            say(sender, "/duel queue [join [kit]|leave|status] • /duel rematch • /duel matches");
            say(sender, "/duel stats [joueur] • /duel top • /duel history • /duel invites [on|off]");
            say(sender, "/duelkit help");
            return;
        }
        String action = lower(args[0]);
        switch (action) {
            case "top" -> {
                require(args.length == 1, "/duel top");
                var top = plugin.profiles.leaderboard();
                say(sender, top.isEmpty() ? "Aucun résultat enregistré." : "Top 10 par victoires");
                for (int i = 0; i < top.size(); i++) {
                    var entry = top.get(i);
                    say(sender, (i + 1) + ". " + entry.name() + " • " + entry.wins() + " victoire(s)");
                }
                return;
            }
            case "matches" -> {
                require(args.length == 1, "/duel matches");
                matches.showMatches(sender);
                return;
            }
            case "stats" -> {
                require(args.length <= 2, "/duel stats [joueur]");
                Player target = args.length == 1 ? player(sender) : Bukkit.getPlayerExact(args[1]);
                require(target != null && (!(sender instanceof Player viewer) || viewer.canSee(target)),
                        "Joueur introuvable ou hors ligne.");
                var stats = plugin.profiles.stats(target);
                say(sender, target.getName() + " • " + stats.wins() + " V / " + stats.losses() + " D / "
                        + stats.draws() + " N • série actuelle " + stats.streak() + " • record " + stats.best());
                return;
            }
            default -> { }
        }

        Player player = player(sender);
        if (plugin.network.arena() && !action.equals("leave")) {
            say(sender, "Les invitations et les files sont disponibles au lobby des duels.");
            return;
        }
        switch (action) {
            case "queue" -> queue(player, args);
            case "history" -> {
                require(args.length == 1, "/duel history");
                var history = plugin.profiles.history(player);
                say(player, history.isEmpty() ? "Aucun résultat enregistré." : "Tes cinq derniers résultats");
                history.forEach(result -> say(player, result));
            }
            case "rematch" -> {
                require(args.length == 1, "/duel rematch");
                matches.requestRematch(player);
            }
            case "invites" -> {
                require(args.length <= 2 && (args.length == 1 || List.of("on", "off").contains(lower(args[1]))),
                        "/duel invites [on|off]");
                if (args.length == 2) {
                    boolean enabled = args[1].equalsIgnoreCase("on");
                    plugin.profiles.setInvites(player, enabled);
                    if (!enabled) {
                        matches.cancelIncoming(player);
                    }
                }
                say(player, "Invitations " + (plugin.profiles.acceptsInvites(player) ? "activées." : "désactivées."));
            }
            case "accept", "deny" -> {
                require(args.length <= 2, "/duel " + args[0] + " [joueur]");
                matches.respond(player, args.length == 2 ? args[1] : null, args[0].equalsIgnoreCase("accept"));
            }
            case "leave" -> {
                require(args.length == 1, "/duel leave");
                matches.leave(player, false);
            }
            default -> {
                require(args.length <= 3, "/duel <joueur> [kit] [arène]");
                Player target = Bukkit.getPlayerExact(args[0]);
                require(target != null && target.canSee(player) && player.canSee(target)
                        && target.hasPermission("pvpduels.play"), "Joueur introuvable ou indisponible.");
                String kit = args.length > 1 ? id(args[1]) : plugin.defaultKit();
                if (args.length > 1) {
                    require(plugin.kitIds().contains(kit), "Kit introuvable. Utilise /duelkit list.");
                } else if (!plugin.kitIds().contains(kit)) {
                    kit = plugin.kitIds().stream().sorted().findFirst().orElse(kit);
                }
                String arena = args.length > 2 ? id(args[2]) : null;
                challenges.open(player, target, kit, arena);
            }
        }
    }

    private void forfeit(CommandSender sender, String[] args) {
        require(args.length == 0, "/ff");
        Player player = player(sender);
        if (matches.match(player) == null) {
            say(player, "Tu n’es pas en duel.");
            return;
        }
        matches.leave(player, false);
    }

    private void queue(Player player, String[] args) {
        String action = args.length == 1 ? "status" : lower(args[1]);
        require(args.length <= 3 && (args.length <= 2 || action.equals("join")),
                "/duel queue [join [kit]|leave|status]");
        switch (action) {
            case "status" -> matches.queueStatus(player);
            case "leave" -> matches.leaveQueue(player);
            case "join" -> {
                String kit = id(args.length == 3 ? args[2] : plugin.defaultKit());
                require(plugin.kitIds().contains(kit), "Kit introuvable. Utilise /duelkit list.");
                matches.joinQueue(player, kit);
            }
            default -> throw new IllegalArgumentException("/duel queue [join [kit]|leave|status]");
        }
    }

    private void kits(CommandSender sender, String[] args) throws IOException {
        String action = args.length == 0 ? "help" : lower(args[0]);
        if (action.equals("help")) {
            say(sender, "/duelkit list • /duelkit preview <kit> • /duelkit editor [kit] • /duelkit reset <kit>");
            if (admin(sender)) {
                say(sender, "/duelkit save <kit> • /duelkit update <kit> • /duelkit delete <kit> • /duelkit giveeditor [joueur]");
            }
            return;
        }
        if (action.equals("list")) {
            say(sender, plugin.kitIds().isEmpty() ? "Aucun kit enregistré."
                    : "Kits : " + String.join(", ", plugin.kitIds().stream().sorted().toList()));
            return;
        }
        if (KIT_ADMIN.contains(action)) {
            require(admin(sender), "Permission requise : pvpduels.admin.");
        }
        if (action.equals("giveeditor")) {
            require(args.length <= 2, "/duelkit giveeditor [joueur]");
            Player target = args.length == 1 ? player(sender) : Bukkit.getPlayerExact(args[1]);
            require(target != null, "Joueur introuvable ou hors ligne.");
            require(matches.available(target), "Le joueur doit être libre et à pied.");
            require(target.getInventory().addItem(menus.token()).isEmpty(), "L’inventaire du joueur est plein.");
            say(sender, "Éditeur donné à " + target.getName() + ".");
            if (!sender.equals(target)) {
                say(target, "Fais un clic droit avec ton livre pour ouvrir l’éditeur de kits.");
            }
            return;
        }
        if (action.equals("editor")) {
            require(args.length <= 2, "/duelkit editor [kit]");
            if (args.length == 1) {
                menus.openIndex(player(sender), 0);
            } else {
                menus.openKit(player(sender), id(args[1]), true);
            }
            return;
        }
        require(args.length == 2, "/duelkit " + action + " <kit>");
        String id = id(args[1]);
        boolean exists = plugin.kitIds().contains(id);
        switch (action) {
            case "save", "update" -> {
                Player player = player(sender);
                require(matches.match(player) == null, "Attends la fin de ton duel.");
                require(action.equals("update") == exists,
                        exists ? "Ce kit existe déjà. Utilise /duelkit update " + id + "." : "Kit introuvable.");
                ItemStack[] items = player.getInventory().getContents();
                require(Arrays.stream(items).anyMatch(item -> item != null && !item.getType().isAir()),
                        "Équipe ton kit dans l’inventaire avant de l’enregistrer.");
                require(Arrays.stream(items).noneMatch(menus::isToken),
                        "Range le livre Éditeur de kits avant d’enregistrer le kit.");
                plugin.storeKit(id, items, player.getInventory().getHeldItemSlot());
                say(sender, "Kit " + id + " enregistré avec ton inventaire, ton armure et ta main secondaire.");
            }
            case "preview" -> menus.openKit(player(sender), id, false);
            case "reset" -> {
                Player player = player(sender);
                require(matches.match(player) == null, "Attends la fin de ton duel.");
                require(exists, "Kit introuvable.");
                plugin.profiles.resetLayout(player.getUniqueId(), id);
                say(player, "Ta disposition pour " + id + " a été réinitialisée.");
            }
            case "delete" -> {
                require(exists, "Kit introuvable.");
                require(!id.equalsIgnoreCase(plugin.defaultKit()), "Change d’abord le kit par défaut dans config.yml.");
                plugin.deleteKit(id);
                say(sender, "Kit " + id + " supprimé.");
            }
            default -> say(sender, "Utilise /duelkit help.");
        }
    }

    private void arenas(CommandSender sender, String[] args) throws IOException {
        require(admin(sender), "Permission requise : pvpduels.admin.");
        String action = args.length == 0 ? "help" : lower(args[0]);
        if (action.equals("help")) {
            say(sender, "/duelarena create <nom> • /duelarena list • /duelarena delete <nom> • /duelarena stop <nom>");
            say(sender, "/duelarena pos1 <nom> • pos2 <nom> • spawn1 <nom> • spawn2 <nom>");
            return;
        }
        if (action.equals("list")) {
            if (plugin.arenaIds().isEmpty()) {
                say(sender, "Aucune arène. Utilise /duelarena create <nom>.");
            }
            for (String id : plugin.arenaIds().stream().sorted().toList()) {
                Arena arena = plugin.arena(id);
                String status = matches.busy(id) ? "occupée" : !plugin.terrainAvailable(id) ? "restauration requise"
                        : arena != null && !arena.rules().allows(ArenaRules.Option.OPEN) ? "fermée"
                        : arena != null && arena.ready()
                        ? (arena.pvpEnabled() ? "prête" : "PvP désactivé dans le monde")
                        : "points manquants, trop proches ou hors limites";
                say(sender, id + " • " + status);
            }
            return;
        }
        require(args.length == 2 && ARENA_ACTIONS.contains(action), "/duelarena help");
        String id = id(args[1]);
        if (action.equals("settings")) {
            arenaMenus.open(player(sender), id);
            return;
        }
        if (action.equals("stop")) {
            require(matches.stop(id), "Aucun duel à arrêter dans cette arène.");
            say(sender, "Duel arrêté dans " + id + ".");
            return;
        }
        require(!matches.busy(id) && plugin.terrainAvailable(id), "Cette arène est occupée ou son terrain doit être restauré.");
        var updated = plugin.editArenas();
        ConfigurationSection section = updated.getConfigurationSection(id);
        switch (action) {
            case "create" -> {
                require(section == null, "Cette arène existe déjà.");
                updated.createSection(id);
                plugin.storeArenas(updated);
                say(sender, "Arène " + id + " créée. Place pos1, pos2, spawn1 et spawn2.");
                if (sender instanceof Player player && !plugin.network.lobby()) {
                    arenaMenus.open(player, id);
                }
            }
            case "delete" -> {
                require(section != null, "Arène introuvable.");
                updated.set(id, null);
                plugin.storeArenas(updated);
                say(sender, "Arène " + id + " supprimée.");
            }
            default -> {
                require(section != null, "Arène introuvable. Utilise /duelarena create " + id + ".");
                Player player = player(sender);
                require(matches.match(player) == null, "Attends la fin de ton duel.");
                Arena.savePoint(section, action, player.getLocation());
                plugin.storeArenas(updated);
                say(sender, action + " enregistré pour " + id + "."
                        + (plugin.arena(id).ready() ? " Les quatre points sont valides." : ""));
            }
        }
    }

    private static Player player(CommandSender sender) {
        require(sender instanceof Player, "Cette commande s’utilise en jeu.");
        return (Player) sender;
    }

    private static boolean admin(CommandSender sender) {
        return sender.hasPermission("pvpduels.admin");
    }

    private static String id(String input) {
        String id = lower(input);
        require(id.matches("[a-z0-9_-]{1,24}"), "Nom invalide : 1 à 24 lettres, chiffres, tirets ou underscores.");
        return id;
    }

    private static String lower(String input) {
        return input.toLowerCase(Locale.ROOT);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 0) {
            return List.of();
        }
        List<String> suggestions = new ArrayList<>();
        switch (command.getName()) {
            case "duel" -> {
                if (args.length == 1) {
                    suggestions.addAll(DUEL_ACTIONS);
                    Bukkit.getOnlinePlayers().stream()
                            .filter(p -> !p.equals(sender) && (!(sender instanceof Player player) || player.canSee(p)))
                            .map(Player::getName).forEach(suggestions::add);
                } else if (args.length == 2 && args[0].equalsIgnoreCase("queue")) {
                    suggestions.addAll(List.of("join", "leave", "status"));
                } else if (args.length == 2 && args[0].equalsIgnoreCase("invites")) {
                    suggestions.addAll(List.of("on", "off"));
                } else if (args.length == 2 && List.of("stats", "accept", "deny").contains(lower(args[0]))) {
                    Bukkit.getOnlinePlayers().stream()
                            .filter(p -> !(sender instanceof Player player) || player.canSee(p))
                            .map(Player::getName).forEach(suggestions::add);
                } else if (args.length == 3 && args[0].equalsIgnoreCase("queue") && args[1].equalsIgnoreCase("join")) {
                    suggestions.addAll(plugin.kitIds());
                } else if (args.length == 2 && !DUEL_ACTIONS.contains(lower(args[0]))) {
                    suggestions.addAll(plugin.kitIds());
                } else if (args.length == 3 && !DUEL_ACTIONS.contains(lower(args[0]))) {
                    plugin.arenaIds().stream().filter(id -> {
                        Arena arena = plugin.arena(id);
                        return arena != null && arena.ready() && !matches.busy(id);
                    }).forEach(suggestions::add);
                }
            }
            case "duelkit" -> {
                if (args.length == 1) {
                    suggestions.addAll(KIT_ACTIONS);
                    if (admin(sender)) {
                        suggestions.addAll(KIT_ADMIN);
                    }
                } else if (args.length == 2 && admin(sender) && args[0].equalsIgnoreCase("giveeditor")) {
                    Bukkit.getOnlinePlayers().stream()
                            .filter(p -> !(sender instanceof Player player) || player.canSee(p))
                            .map(Player::getName).forEach(suggestions::add);
                } else if (args.length == 2 && (List.of("preview", "editor", "reset").contains(lower(args[0]))
                        || admin(sender) && List.of("update", "delete").contains(lower(args[0])))) {
                    suggestions.addAll(plugin.kitIds());
                }
            }
            case "duelarena" -> {
                if (admin(sender) && args.length == 1) {
                    suggestions.addAll(ARENA_ACTIONS);
                } else if (admin(sender) && args.length == 2 && !args[0].equalsIgnoreCase("create")) {
                    suggestions.addAll(plugin.arenaIds());
                }
            }
            default -> {
                return List.of();
            }
        }
        String prefix = lower(args[args.length - 1]);
        return suggestions.stream().filter(value -> lower(value).startsWith(prefix)).sorted().toList();
    }
}
