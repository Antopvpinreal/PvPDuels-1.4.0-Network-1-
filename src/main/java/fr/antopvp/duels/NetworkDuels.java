package fr.antopvp.duels;

import static fr.antopvp.duels.DuelsPlugin.say;
import static fr.antopvp.duels.wire.DuelWire.CHANNEL;

import fr.antopvp.duels.wire.DuelWire;
import fr.antopvp.duels.wire.DuelWire.End;
import fr.antopvp.duels.wire.DuelWire.Request;
import fr.antopvp.duels.wire.DuelWire.Result;
import fr.antopvp.duels.wire.DuelWire.Signal;
import fr.antopvp.duels.wire.DuelWire.SignalKind;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

import org.bukkit.entity.Player;
import org.bukkit.plugin.messaging.PluginMessageListener;

final class NetworkDuels implements PluginMessageListener {
    enum Role { LOCAL, LOBBY, ARENA }

    private record Pending(Request request, long expires) {}
    private record Closed(End end, long expires) {}

    private final DuelsPlugin plugin;
    private final Role role;
    private final List<String> arenaNames;
    private final Map<UUID, Pending> pending = new HashMap<>();
    private final Map<UUID, Closed> closed = new HashMap<>();
    private DuelMatches matches;

    NetworkDuels(DuelsPlugin plugin) {
        this.plugin = plugin;
        role = Role.valueOf(plugin.getConfig().getString("network.role", "local").toUpperCase(Locale.ROOT));
        arenaNames = plugin.getConfig().getStringList("network.arena-names").stream()
                .filter(name -> name.matches("[a-z0-9_-]{1,24}")).distinct().sorted().toList();
    }

    void register(DuelMatches matches) {
        this.matches = matches;
        if (role != Role.LOCAL) {
            var messenger = plugin.getServer().getMessenger();
            messenger.registerIncomingPluginChannel(plugin, CHANNEL, this);
            messenger.registerOutgoingPluginChannel(plugin, CHANNEL);
        }
    }

    boolean lobby() {
        return role == Role.LOBBY;
    }

    boolean arena() {
        return role == Role.ARENA;
    }

    List<String> arenaNames() {
        return arenaNames;
    }

    boolean pending(Player player) {
        return pending.values().stream().anyMatch(entry -> entry.request.includes(player.getUniqueId()));
    }

    void transfer(Player first, Player second, String kitId, DuelsPlugin.Kit kit, String arena,
                  DuelMatches.Rules rules) {
        Request request = new Request(UUID.randomUUID(), user(first), user(second), kitId, arena,
                rules.rounds(), rules.countdown(), rules.roundSeconds(), layout(first, kitId, kit),
                layout(second, kitId, kit));
        pending.put(request.id(), new Pending(request, deadline(25)));
        send(first, request);
        say(first, "Connexion au serveur de duel…");
        say(second, "Connexion au serveur de duel…");
    }

    private DuelWire.Layout layout(Player player, String id, DuelsPlugin.Kit kit) {
        KitLayout layout = plugin.profiles.layout(player.getUniqueId(), id, kit);
        return new DuelWire.Layout(kit.revision(), layout.held(), layout.slots());
    }

    private static DuelWire.User user(Player player) {
        return new DuelWire.User(player.getUniqueId(), player.getName());
    }

    static DuelMatches.Rules rules(Request request) {
        return new DuelMatches.Rules(request.rounds(), request.countdown(), request.seconds());
    }

    static KitLayout layout(DuelWire.Layout received, DuelsPlugin.Kit kit) {
        KitLayout layout = kit.revision().equals(received.revision())
                ? KitLayout.read(received.slots(), received.held()) : null;
        return layout == null ? KitLayout.original(kit.heldSlot()) : layout;
    }

    @Override
    public void onPluginMessageReceived(String channel, Player carrier, byte[] bytes) {
        try {
            DuelWire.Packet packet = DuelWire.decode(bytes);
            if (lobby() && packet instanceof Result result && result.request().includes(carrier.getUniqueId())) {
                Pending transfer = pending.remove(result.id());
                if (result.end().outcome() == DuelWire.NO_RESULT && transfer != null) {
                    for (DuelWire.User user : List.of(result.request().first(), result.request().second())) {
                        Player player = plugin.getServer().getPlayer(user.id());
                        if (player != null) {
                            say(player, result.end().message());
                        }
                    }
                }
                if (result.end().outcome() != DuelWire.NO_RESULT) {
                    matches.networkResult(result);
                }
                send(carrier, new Signal(result.id(), SignalKind.RESULT_ACK));
            } else if (arena() && packet instanceof Request request && request.includes(carrier.getUniqueId())) {
                receiveStart(carrier, request);
            } else if (arena() && packet instanceof Signal signal && signal.kind() == SignalKind.CANCEL) {
                matches.cancelNetwork(signal.id(), carrier);
                closed.putIfAbsent(signal.id(), new Closed(new End(signal.id(), DuelWire.NO_RESULT,
                        "Transfert annulé."), deadline(60)));
            }
        } catch (IOException | RuntimeException exception) {
            plugin.getLogger().log(Level.WARNING, "Message réseau PvPDuels refusé.", exception);
        }
    }

    private void receiveStart(Player carrier, Request request) {
        Closed ended = closed.get(request.id());
        if (ended != null) {
            send(carrier, ended.end);
            return;
        }
        if (matches.runningNetwork(request.id())) {
            send(carrier, new Signal(request.id(), SignalKind.STARTED));
            return;
        }
        try {
            String error = matches.startNetwork(request);
            if (error == null) {
                if (matches.runningNetwork(request.id())) {
                    send(carrier, new Signal(request.id(), SignalKind.STARTED));
                }
                return;
            }
            reject(carrier, request.id(), error);
        } catch (IOException | RuntimeException exception) {
            plugin.getLogger().log(Level.WARNING, "Impossible de démarrer le duel réseau.", exception);
            reject(carrier, request.id(), "Impossible de préparer le duel sur le serveur d’arènes.");
        }
    }

    private void reject(Player carrier, UUID id, String message) {
        End end = new End(id, DuelWire.NO_RESULT, message);
        closed.put(id, new Closed(end, deadline(60)));
        send(carrier, end);
    }

    void finish(DuelMatches.Match match, Player winner, String reason, boolean countResult) {
        int outcome = !countResult ? DuelWire.NO_RESULT : winner == null ? DuelWire.DRAW
                : match.first.equals(winner) ? 0 : 1;
        End end = new End(match.networkId, outcome, reason);
        closed.put(end.id(), new Closed(end, deadline(60)));
        if (!plugin.isEnabled()) {
            sendEnd(match, end);
            return;
        }
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            for (Player player : match.players()) {
                if (player.isOnline() && player.isDead() && matches.recovering(player)) {
                    try {
                        player.spigot().respawn();
                    } catch (RuntimeException exception) {
                        plugin.getLogger().log(Level.WARNING, "Réapparition avant le retour au lobby impossible.", exception);
                    }
                }
            }
            sendEnd(match, end);
        }, 25);
    }

    private void sendEnd(DuelMatches.Match match, End end) {
        for (Player player : match.players()) {
            if (player.isOnline()) {
                send(player, end);
            }
        }
    }

    void tick() {
        long now = System.nanoTime();
        pending.values().removeIf(entry -> {
            if (entry.expires > now) {
                return false;
            }
            for (DuelWire.User user : List.of(entry.request.first(), entry.request.second())) {
                Player player = plugin.getServer().getPlayer(user.id());
                if (player != null) {
                    say(player, "Transfert expiré. Vérifie que le pont PvPDuels est actif sur Velocity.");
                }
            }
            return true;
        });
        closed.values().removeIf(entry -> entry.expires <= now);
    }

    private void send(Player carrier, DuelWire.Packet packet) {
        carrier.sendPluginMessage(plugin, CHANNEL, DuelWire.encode(packet));
    }

    private static long deadline(int seconds) {
        return System.nanoTime() + seconds * 1_000_000_000L;
    }
}
