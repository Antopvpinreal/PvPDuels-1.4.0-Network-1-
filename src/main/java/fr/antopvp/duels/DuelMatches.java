package fr.antopvp.duels;

import static fr.antopvp.duels.DuelsPlugin.say;

import fr.antopvp.duels.wire.DuelWire;
import fr.antopvp.duels.wire.DuelWire.Request;
import fr.antopvp.duels.wire.DuelWire.Result;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

final class DuelMatches {
    record Rules(int rounds, int countdown, int roundSeconds) {
        String description() {
            return (rounds == 1 ? "1 manche" : rounds + " manches")
                    + " • " + roundSeconds + " s par manche";
        }
    }

    private record Invitation(UUID challenger, String kit, String arena, Rules rules, long expiry) {}
    private record Rematch(UUID opponent, String kit, Rules rules, long expiry) {}

    static final class Match {
        final Player first;
        final Player second;
        final Arena arena;
        final String kit;
        final Rules rules;
        final UUID networkId;
        ArenaTerrain terrain;
        final DuelsPlugin.Kit equipment;
        final KitLayout firstLayout;
        final KitLayout secondLayout;
        long start;
        long end;
        long resetAt;
        long respawnDeadline;
        int completedRounds;
        int firstWins;
        int secondWins;
        boolean started;
        final Set<Entity> projectiles = new HashSet<>();
        int lastCountdown = -1;
        boolean live;
        boolean finishing;

        Match(Player first, Player second, Arena arena, String kit, Rules rules, DuelsPlugin.Kit equipment,
              KitLayout firstLayout, KitLayout secondLayout, UUID networkId) {
            this.first = first;
            this.second = second;
            this.arena = arena;
            this.kit = kit;
            this.rules = rules;
            this.networkId = networkId;
            this.equipment = equipment;
            this.firstLayout = firstLayout;
            this.secondLayout = secondLayout;
        }

        String score() {
            return first.getName() + " " + firstWins + " – " + secondWins + " " + second.getName();
        }

        Location spawn(Player player) {
            return first.equals(player) ? arena.spawn1() : arena.spawn2();
        }

        Player opponent(Player player) {
            return first.equals(player) ? second : first;
        }

        List<Player> players() {
            return List.of(first, second);
        }
    }

    final DuelsPlugin plugin;
    private final Map<UUID, Match> players = new HashMap<>();
    private final Map<String, Match> arenas = new HashMap<>();
    private final Map<UUID, Invitation> invitations = new HashMap<>();
    private final Map<UUID, String> queue = new LinkedHashMap<>();
    private final Map<UUID, Rematch> rematches = new HashMap<>();
    private final boolean queueEnabled;
    private final Set<UUID> recovering = new HashSet<>();
    private final Set<UUID> internalTeleport = new HashSet<>();
    private final int invitationSeconds;
    private final Rules defaults;
    private final int maxRounds;
    private long ticks;

    DuelMatches(DuelsPlugin plugin) {
        this.plugin = plugin;
        queueEnabled = plugin.getConfig().getBoolean("queue-enabled", true);
        invitationSeconds = Math.clamp(plugin.getConfig().getInt("invitation-seconds", 45), 5, 300);
        maxRounds = Math.clamp(plugin.getConfig().getInt("max-rounds", 255), 1, 255);
        defaults = new Rules(1, Math.clamp(plugin.getConfig().getInt("countdown-seconds", 5), 1, 30),
                Math.clamp(plugin.getConfig().getInt("match-seconds", 300), 15, 3600));
    }

    Match match(Player player) {
        return players.get(player.getUniqueId());
    }

    Match at(Location location) {
        for (Match match : arenas.values()) {
            if (match.arena.contains(location)) {
                return match;
            }
        }
        return null;
    }

    boolean busy(String id) {
        return arenas.containsKey(id);
    }

    boolean recovering(Player player) {
        return recovering.contains(player.getUniqueId());
    }

    boolean internalTeleport(Player player) {
        return internalTeleport.contains(player.getUniqueId());
    }

    boolean available(Player player) {
        return player.isOnline() && !player.isDead() && !player.isInsideVehicle() && player.isEmpty()
                && !player.isGliding() && player.getGameMode() != GameMode.SPECTATOR
                && match(player) == null && !plugin.network.pending(player) && !recovering(player) && !Files.exists(plugin.backup(player.getUniqueId()));
    }

    int maxRounds() {
        return maxRounds;
    }

    Rules defaults() {
        return defaults;
    }

    boolean canChallenge(Player from, Player to) {
        if (to == null || from.equals(to) || !canPair(from, to)) {
            say(from, "Adversaire indisponible. Les deux joueurs doivent être libres et à pied.");
            return false;
        }
        if (!plugin.profiles.acceptsInvites(to)) {
            say(from, "Ce joueur a désactivé ses invitations.");
            return false;
        }
        return true;
    }

    boolean invite(Player from, Player to, String kit, String arena, Rules rules) {
        if (!canChallenge(from, to)) {
            return false;
        }
        if (!plugin.kitIds().contains(kit)) {
            say(from, "Le kit sélectionné est introuvable.");
            return false;
        }
        long now = System.nanoTime();
        Invitation current = invitations.get(to.getUniqueId());
        if ((current != null && current.expiry > now) || invitations.values().stream()
                .anyMatch(i -> i.challenger.equals(from.getUniqueId()) && i.expiry > now)) {
            say(from, "Une invitation est déjà en attente.");
            return false;
        }
        if (plugin.network.lobby() && arena != null && !plugin.network.arenaNames().contains(arena)) {
            say(from, "Cette arène ne figure pas dans la liste du lobby.");
            return false;
        }
        if (!plugin.network.lobby() && findArena(arena, from, to, kit, rules.rounds()) == null) {
            say(from, "Aucune arène libre compatible avec le kit et le nombre de manches.");
            return false;
        }
        invitations.put(to.getUniqueId(), new Invitation(from.getUniqueId(), kit, arena, rules,
                now + Duration.ofSeconds(invitationSeconds).toNanos()));
        say(from, "Invitation envoyée à " + to.getName() + " pour le kit " + kit + ".");
        say(to, from.getName() + " te défie avec le kit " + kit
                + (arena == null ? " • arène automatique" : " • arène " + arena) + ".");
        say(to, rules.description() + ". Invitation valable " + invitationSeconds + " s.");
        to.sendMessage(Component.text("[Accepter]", NamedTextColor.GREEN)
                .clickEvent(ClickEvent.runCommand("/duel accept " + from.getName()))
                .append(Component.space())
                .append(Component.text("[Refuser]", NamedTextColor.RED)
                        .clickEvent(ClickEvent.runCommand("/duel deny " + from.getName()))));
        return true;
    }

    void respond(Player to, String challengerName, boolean accept) throws IOException {
        Invitation invitation = invitations.get(to.getUniqueId());
        if (invitation == null || invitation.expiry <= System.nanoTime()) {
            invitations.remove(to.getUniqueId());
            say(to, "Tu n’as aucune invitation valide.");
            return;
        }
        Player from = plugin.getServer().getPlayer(invitation.challenger);
        if (from == null || (challengerName != null && !from.getName().equalsIgnoreCase(challengerName))) {
            say(to, "Tu n’as pas d’invitation valide de ce joueur.");
            return;
        }
        if (!accept) {
            invitations.remove(to.getUniqueId());
            say(to, "Invitation refusée.");
            say(from, to.getName() + " a refusé ton invitation.");
            return;
        }
        if (!canPair(from, to)) {
            say(to, "Les deux joueurs doivent être libres et à pied.");
            return;
        }
        DuelsPlugin.Kit kit = plugin.kit(invitation.kit);
        if (kit == null) {
            invitations.remove(to.getUniqueId());
            say(to, "Le kit choisi a été supprimé.");
            return;
        }
        if (!cursorEmpty(from) || !cursorEmpty(to)) {
            say(to, "Les deux joueurs doivent vider le curseur de leur inventaire.");
            say(from, "Les deux joueurs doivent vider le curseur de leur inventaire.");
            return;
        }
        if (plugin.network.lobby()) {
            if (prepareInventories(from, to)) {
                transfer(from, to, invitation.kit, kit, invitation.arena, invitation.rules);
            }
            return;
        }
        Arena arena = findArena(invitation.arena, from, to, invitation.kit, invitation.rules.rounds());
        if (arena == null) {
            say(to, "Aucune arène libre compatible avec le kit et le nombre de manches.");
            return;
        }
        if (prepareInventories(from, to)) {
            start(from, to, arena, kit, invitation.kit, invitation.rules);
        }
    }

    private void transfer(Player first, Player second, String kitId, DuelsPlugin.Kit kit, String arena, Rules rules) {
        plugin.network.transfer(first, second, kitId, kit, arena, rules);
        for (Player player : List.of(first, second)) {
            queue.remove(player.getUniqueId());
            rematches.remove(player.getUniqueId());
            clearInvitations(player);
        }
    }

    private boolean canPair(Player first, Player second) {
        return available(first) && available(second) && first.canSee(second) && second.canSee(first)
                && first.hasPermission("pvpduels.play") && second.hasPermission("pvpduels.play");
    }

    private boolean prepareInventories(Player first, Player second) {
        if (!cursorEmpty(first) || !cursorEmpty(second)) {
            return false;
        }
        first.closeInventory();
        second.closeInventory();
        return canPair(first, second) && cursorEmpty(first) && cursorEmpty(second);
    }

    void joinQueue(Player player, String kit) {
        if (!queueEnabled || !available(player)) {
            say(player, queueEnabled ? "Tu dois être libre et à pied." : "La file est désactivée.");
            return;
        }
        UUID id = player.getUniqueId();
        if (kit.equals(queue.get(id))) {
            say(player, "Tu attends déjà un adversaire pour " + kit + ".");
            return;
        }
        queue.remove(id);
        queue.put(id, kit);
        say(player, "Tu attends un adversaire pour " + kit + ". Utilise /duel queue leave pour quitter.");
    }

    void queueStatus(Player player) {
        String kit = queue.get(player.getUniqueId());
        if (kit == null) {
            say(player, "Tu n’es pas dans la file.");
            return;
        }
        long count = queue.values().stream().filter(kit::equals).count();
        say(player, "File " + kit + " • " + count + " joueur(s) en attente, toi compris.");
    }

    void leaveQueue(Player player) {
        say(player, queue.remove(player.getUniqueId()) == null
                ? "Tu n’es pas dans la file." : "Tu as quitté la file.");
    }

    private void processQueue() {
        var candidates = new ArrayList<>(queue.entrySet());
        for (int i = 0; i < candidates.size(); i++) {
            var entry = candidates.get(i);
            Player first = plugin.getServer().getPlayer(entry.getKey());
            String kitId = entry.getValue();
            if (first == null || !queue.containsKey(entry.getKey()) || !available(first)) {
                continue;
            }
            for (int j = i + 1; j < candidates.size(); j++) {
                var candidate = candidates.get(j);
                Player second = plugin.getServer().getPlayer(candidate.getKey());
                if (!kitId.equals(candidate.getValue()) || !queue.containsKey(candidate.getKey())
                        || second == null || !canPair(first, second) || !cursorEmpty(first) || !cursorEmpty(second)) {
                    continue;
                }
                Arena arena = plugin.network.lobby() ? null : findArena(null, first, second, kitId, defaults.rounds());
                if (arena == null && !plugin.network.lobby()) {
                    continue;
                }
                try {
                    var kit = plugin.kit(kitId);
                    if (kit != null && prepareInventories(first, second)) {
                        if (plugin.network.lobby()) {
                            transfer(first, second, kitId, kit, null, defaults);
                        } else {
                            start(first, second, arena, kit, kitId, defaults);
                        }
                        break;
                    }
                } catch (IOException | RuntimeException exception) {
                    queue.remove(entry.getKey());
                    queue.remove(candidate.getKey());
                    plugin.getLogger().log(Level.WARNING, "Échec du duel automatique.", exception);
                    say(first, "Duel automatique impossible. Tu peux rejoindre la file à nouveau.");
                    say(second, "Duel automatique impossible. Tu peux rejoindre la file à nouveau.");
                    break;
                }
            }
        }
    }

    void cancelIncoming(Player player) {
        invitations.remove(player.getUniqueId());
    }

    void requestRematch(Player player) throws IOException {
        Rematch rematch = rematches.get(player.getUniqueId());
        Player other = rematch == null ? null : plugin.getServer().getPlayer(rematch.opponent);
        if (other == null || rematch.expiry <= System.nanoTime() || !canPair(player, other)
                || plugin.kit(rematch.kit) == null) {
            say(player, "Aucune revanche disponible.");
            return;
        }
        invite(player, other, rematch.kit, null, rematch.rules);
    }

    void showMatches(org.bukkit.command.CommandSender sender) {
        var visible = arenas.values().stream().filter(match -> !(sender instanceof Player viewer)
                || viewer.canSee(match.first) && viewer.canSee(match.second))
                .sorted(java.util.Comparator.comparing(match -> match.arena.id())).toList();
        if (visible.isEmpty()) {
            say(sender, "Aucun duel en cours.");
        }
        for (Match match : visible) {
            say(sender, match.first.getName() + " contre " + match.second.getName() + " • " + match.kit
                    + " • " + match.arena.id() + " • " + match.firstWins + "–" + match.secondWins
                    + (match.live ? "" : " • préparation"));
        }
    }

    boolean stop(String arenaId) {
        Match match = arenas.get(arenaId);
        if (match == null || match.finishing) {
            return false;
        }
        finish(match, null, "Duel arrêté par un administrateur.", false);
        return true;
    }

    private static boolean cursorEmpty(Player player) {
        return player.getItemOnCursor().getType().isAir();
    }

    private Arena findArena(String requested, Player first, Player second, String kit, int rounds) {
        var ids = requested == null ? plugin.arenaIds().stream().sorted().toList() : List.of(requested);
        for (String id : ids) {
            Arena arena = plugin.arena(id);
            if (arena == null || !arena.ready() || busy(id) || !arena.pvpEnabled()
                    || !arena.rules().supports(kit, rounds) || !plugin.terrainAvailable(id)
                    || arenas.values().stream().anyMatch(active -> arena.overlaps(active.arena))) {
                continue;
            }
            boolean occupied = arena.spawn1().getWorld().getPlayers().stream()
                    .anyMatch(p -> !p.equals(first) && !p.equals(second) && arena.contains(p.getLocation()));
            if (!occupied) {
                return arena;
            }
        }
        return null;
    }

    String startNetwork(Request request) throws IOException {
        Player first = plugin.getServer().getPlayer(request.first().id());
        Player second = plugin.getServer().getPlayer(request.second().id());
        if (first == null || second == null || !canPair(first, second)) {
            return "Les deux joueurs doivent être disponibles sur le serveur d’arènes.";
        }
        Arena arena = findArena(request.arena(), first, second, request.kit(), request.rounds());
        if (arena == null) {
            return "Aucune arène libre compatible avec le kit et le nombre de manches.";
        }
        var kit = plugin.kit(request.kit());
        if (kit == null) {
            return "Kit introuvable sur le serveur d’arènes.";
        }
        if (!prepareInventories(first, second)) {
            return "Impossible de préparer les inventaires.";
        }
        start(new Match(first, second, arena, request.kit(), NetworkDuels.rules(request), kit,
                NetworkDuels.layout(request.firstLayout(), kit), NetworkDuels.layout(request.secondLayout(), kit),
                request.id()));
        return null;
    }

    boolean runningNetwork(UUID id) {
        return arenas.values().stream().anyMatch(match -> id.equals(match.networkId));
    }

    void cancelNetwork(UUID id, Player carrier) {
        Match match = match(carrier);
        if (match != null && id.equals(match.networkId)) {
            finish(match, null, "Transfert annulé.", false);
        }
    }

    void networkResult(Result result) throws IOException {
        Request request = result.request();
        DuelWire.User winner = switch (result.end().outcome()) {
            case 0 -> request.first();
            case 1 -> request.second();
            default -> null;
        };
        if (!plugin.profiles.recordNetwork(result.id(), request.first(), request.second(), winner, request.kit())) {
            return;
        }
        long expires = System.nanoTime() + Duration.ofMinutes(2).toNanos();
        for (DuelWire.User user : List.of(request.first(), request.second())) {
            DuelWire.User opponent = user.equals(request.first()) ? request.second() : request.first();
            rematches.put(user.id(), new Rematch(opponent.id(), request.kit(), NetworkDuels.rules(request), expires));
            Player player = plugin.getServer().getPlayer(user.id());
            if (player != null) {
                say(player, winner == null ? "Match nul." : "Victoire de " + winner.name() + ".");
                player.sendMessage(Component.text("[Demander une revanche]", NamedTextColor.AQUA)
                        .clickEvent(ClickEvent.runCommand("/duel rematch")));
            }
        }
    }

    private void start(Player first, Player second, Arena arena, DuelsPlugin.Kit kit, String kitId,
                       Rules rules) throws IOException {
        var firstLayout = plugin.profiles.layout(first.getUniqueId(), kitId, kit);
        var secondLayout = plugin.profiles.layout(second.getUniqueId(), kitId, kit);
        start(new Match(first, second, arena, kitId, rules, kit, firstLayout, secondLayout, null));
    }

    private void start(Match match) throws IOException {
        // Persist both originals before equipping either player.
        try {
            for (Player player : match.players()) {
                YamlConfiguration data = new YamlConfiguration();
                PlayerBackup.capture(player, data);
                YamlStore.write(plugin.backup(player.getUniqueId()), data);
            }
        } catch (IOException | RuntimeException exception) {
            match.players().forEach(this::recover);
            throw exception;
        }

        match.terrain = new ArenaTerrain(plugin, match.arena.id());
        arenas.put(match.arena.id(), match);
        for (Player player : match.players()) {
            players.put(player.getUniqueId(), match);
            queue.remove(player.getUniqueId());
            rematches.remove(player.getUniqueId());
            clearInvitations(player);
        }
        if (prepareRound(match)) {
            for (Player player : match.players()) {
                say(player, "Duel contre " + match.opponent(player).getName() + " • " + match.kit + " • " + match.arena.id());
                say(player, match.rules.description());
            }
        }
    }

    private boolean prepareRound(Match match) {
        try {
            for (Player player : match.players()) {
                if (!teleport(player, match.spawn(player)) || !match.arena.contains(player.getLocation())) {
                    finish(match, null, "Duel annulé : téléportation refusée.", false);
                    return false;
                }
                player.setItemOnCursor(null);
                player.closeInventory();
                equip(player, match.equipment, player.equals(match.first) ? match.firstLayout : match.secondLayout,
                        match.arena.rules().editableTerrain());
            }
            match.resetAt = 0;
            match.lastCountdown = -1;
            match.start = ticks + match.rules.countdown() * 20L;
            match.end = match.start + match.rules.roundSeconds() * 20L;
            return true;
        } catch (RuntimeException exception) {
            plugin.getLogger().log(Level.SEVERE, "Impossible de préparer la manche.", exception);
            finish(match, null, "Duel annulé : erreur de préparation.", false);
            return false;
        }
    }

    private static void equip(Player player, DuelsPlugin.Kit kit, KitLayout layout, boolean editableTerrain) {
        player.clearActiveItem();
        player.setGameMode(editableTerrain ? GameMode.SURVIVAL : GameMode.ADVENTURE);
        player.setFlying(false);
        player.setAllowFlight(false);
        player.getInventory().setContents(Arrays.stream(layout.apply(kit.items()))
                .map(item -> item == null ? null : item.clone()).toArray(ItemStack[]::new));
        player.getInventory().setHeldItemSlot(layout.held());
        PlayerBackup.clearEffects(player);
        player.setHealth(PlayerBackup.maxHealth(player));
        player.setAbsorptionAmount(0);
        player.setFoodLevel(20);
        player.setSaturation(5);
        player.setExhaustion(0);
        player.setLevel(0);
        player.setExp(0);
        player.setTotalExperience(0);
        player.setFireTicks(0);
        player.setFreezeTicks(0);
        player.setRemainingAir(player.getMaximumAir());
        player.setFallDistance(0);
        player.setNoDamageTicks(0);
        player.setVelocity(new Vector());
    }

    private boolean teleport(Player player, Location destination) {
        UUID id = player.getUniqueId();
        internalTeleport.add(id);
        try {
            return player.teleport(destination, TeleportCause.PLUGIN);
        } finally {
            internalTeleport.remove(id);
        }
    }

    void recover(Player player) {
        UUID id = player.getUniqueId();
        var file = plugin.backup(id);
        if (Files.notExists(file)) {
            recovering.remove(id);
            return;
        }
        recovering.add(id);
        if (player.isDead()) {
            return;
        }
        try {
            YamlConfiguration data = YamlStore.read(file);
            Location destination = PlayerBackup.location(data, player);
            if (!teleport(player, destination)) {
                throw new IOException("Téléportation de retour refusée");
            }
            PlayerBackup.apply(player, data);
            player.setVelocity(new Vector());
            player.saveData();
            Files.delete(file);
            recovering.remove(id);
        } catch (IOException | RuntimeException exception) {
            plugin.getLogger().log(Level.SEVERE, "Récupération de " + player.getName() + " à réessayer.", exception);
            say(player, "Récupération bloquée. Un administrateur doit vérifier la console avant ta reconnexion.");
        }
    }

    void clearInvitations(Player player) {
        UUID id = player.getUniqueId();
        invitations.remove(id);
        invitations.values().removeIf(i -> i.challenger.equals(id));
    }

    void leave(Player player, boolean disconnecting) {
        boolean wasQueued = queue.remove(player.getUniqueId()) != null;
        if (disconnecting) {
            rematches.remove(player.getUniqueId());
        }
        Match match = match(player);
        if (match == null) {
            if (!disconnecting) {
                int count = invitations.size();
                clearInvitations(player);
                say(player, count != invitations.size() ? "Invitation annulée."
                        : wasQueued ? "Tu as quitté la file." : "Tu n’es pas en duel.");
            }
            return;
        }
        finish(match, match.opponent(player), player.getName() + " a déclaré forfait.", match.started);
    }

    void death(Player player) {
        Match match = match(player);
        if (match == null || match.finishing || match.resetAt != 0) {
            return;
        }
        match.live = false;
        match.finishing = true;
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (arenas.get(match.arena.id()) != match) {
                return;
            }
            Player opponent = match.opponent(player);
            endRound(match, opponent.isDead() ? null : opponent, player.getName() + " a été éliminé.");
        });
    }

    Location roundRespawn(Player player) {
        Match match = match(player);
        return match != null && match.resetAt != 0 ? match.spawn(player) : null;
    }

    private void endRound(Match match, Player winner, String reason) {
        match.live = false;
        match.completedRounds++;
        if (match.first.equals(winner)) {
            match.firstWins++;
        } else if (match.second.equals(winner)) {
            match.secondWins++;
        }
        if (match.rules.rounds() > 1) {
            match.players().forEach(player -> say(player, "Manche " + match.completedRounds + " • " + reason
                    + " • " + match.score()));
        }
        if (match.completedRounds == match.rules.rounds()) {
            Player matchWinner = match.firstWins == match.secondWins ? null
                    : match.firstWins > match.secondWins ? match.first : match.second;
            String result = match.rules.rounds() == 1 ? reason : "Score final • " + match.score();
            finish(match, matchWinner, matchWinner == null ? "Match nul • " + result : result, true);
            return;
        }
        if (!match.terrain.reset(false)) {
            finish(match, null, "Duel arrêté : restauration du terrain impossible.", false);
            return;
        }
        match.projectiles.forEach(Entity::remove);
        match.projectiles.clear();
        match.resetAt = ticks + 40;
        match.respawnDeadline = ticks + 600;
        match.finishing = false;
        for (Player player : match.players()) {
            if (player.isDead()) {
                say(player, "Clique sur Réapparaître pour la prochaine manche. Tu as 30 secondes.");
            }
        }
    }

    private void nextRound(Match match) {
        if (!match.first.isDead() && !match.second.isDead()) {
            prepareRound(match);
        } else if (ticks >= match.respawnDeadline) {
            Player winner = match.first.isDead() == match.second.isDead() ? null
                    : match.first.isDead() ? match.second : match.first;
            finish(match, winner, "Temps de réapparition écoulé.", true);
        }
    }

    private void finish(Match match, Player winner, String reason, boolean countResult) {
        if (!arenas.remove(match.arena.id(), match)) {
            return;
        }
        match.finishing = true;
        match.projectiles.forEach(Entity::remove);
        match.terrain.reset(true);
        if (countResult && match.networkId == null) {
            try {
                plugin.profiles.record(match.players(), winner, match.kit);
            } catch (IOException | RuntimeException exception) {
                plugin.getLogger().log(Level.WARNING, "Échec de l’enregistrement des statistiques.", exception);
                match.players().forEach(player -> say(player, "Le résultat n’a pas été enregistré."));
            }
        }
        boolean offerRematch = countResult && match.networkId == null && match.first.isOnline() && match.second.isOnline();
        long expires = System.nanoTime() + Duration.ofMinutes(2).toNanos();
        for (Player player : match.players()) {
            players.remove(player.getUniqueId(), match);
            if (player.isOnline()) {
                player.clearActiveItem();
                player.setItemOnCursor(null);
                recover(player);
                say(player, reason);
                if (offerRematch) {
                    rematches.put(player.getUniqueId(), new Rematch(match.opponent(player).getUniqueId(), match.kit, match.rules, expires));
                    player.sendMessage(Component.text("[Demander une revanche]", NamedTextColor.AQUA)
                            .clickEvent(ClickEvent.runCommand("/duel rematch")));
                }
                if (winner != null) {
                    boolean won = winner.equals(player);
                    say(player, "Victoire de " + winner.getName() + ".");
                    if (!player.isDead()) {
                        title(player, won ? "Victoire !" : "Défaite", won ? NamedTextColor.GREEN : NamedTextColor.RED);
                    }
                }
            }
        }
        if (match.networkId != null) {
            plugin.network.finish(match, winner, reason, countResult);
        }
    }

    void tick() {
        ticks++;
        if (ticks % 20 == 0) {
            plugin.network.tick();
            long now = System.nanoTime();
            invitations.values().removeIf(i -> i.expiry <= now);
            rematches.values().removeIf(rematch -> rematch.expiry <= now);
            queue.entrySet().removeIf(entry -> {
                Player player = plugin.getServer().getPlayer(entry.getKey());
                if (player == null || !player.hasPermission("pvpduels.play")) {
                    return true;
                }
                if (!plugin.kitIds().contains(entry.getValue())) {
                    say(player, "Le kit de ta file a été supprimé.");
                    return true;
                }
                return false;
            });
            if (queue.size() >= 2) {
                processQueue();
            }
        }
        for (Match match : List.copyOf(arenas.values())) {
            if (match.finishing) {
                continue;
            }
            if (match.resetAt != 0) {
                if (ticks >= match.resetAt) {
                    nextRound(match);
                }
            } else if (ticks >= match.end) {
                endRound(match, null, "Temps écoulé.");
            } else if (!match.live && ticks >= match.start) {
                match.live = true;
                match.started = true;
                match.players().forEach(p -> title(p, "Combat !", NamedTextColor.GREEN));
            } else if (!match.live) {
                int seconds = (int) ((match.start - ticks + 19) / 20);
                if (seconds != match.lastCountdown) {
                    match.lastCountdown = seconds;
                    match.players().forEach(p -> title(p, Integer.toString(seconds), NamedTextColor.GOLD));
                }
            } else if (ticks % 20 == 0) {
                match.projectiles.removeIf(entity -> !entity.isValid());
                for (Player player : match.players()) {
                    long seconds = (match.end - ticks + 19) / 20;
                    String round = match.rules.rounds() == 1 ? "" : "Manche " + (match.completedRounds + 1)
                            + "/" + match.rules.rounds() + " • " + match.firstWins + "–" + match.secondWins + " • ";
                    player.sendActionBar(Component.text(round + seconds + " s restantes", NamedTextColor.YELLOW));
                }
            }
        }
    }

    private static void title(Player player, String text, NamedTextColor color) {
        player.showTitle(Title.title(Component.text(text, color), Component.empty(),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(850), Duration.ofMillis(150))));
    }

    void shutdown() {
        for (Match match : List.copyOf(arenas.values())) {
            finish(match, null, "Duel annulé : arrêt du plugin.", false);
        }
    }
}
