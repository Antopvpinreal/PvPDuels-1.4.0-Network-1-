package fr.antopvp.duels.proxy;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.PlayerChooseInitialServerEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;

import fr.antopvp.duels.wire.DuelWire;
import fr.antopvp.duels.wire.DuelWire.End;
import fr.antopvp.duels.wire.DuelWire.Request;
import fr.antopvp.duels.wire.DuelWire.Result;
import fr.antopvp.duels.wire.DuelWire.Signal;
import fr.antopvp.duels.wire.DuelWire.SignalKind;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

public final class DuelProxy {
    private static final MinecraftChannelIdentifier CHANNEL = MinecraftChannelIdentifier.from(DuelWire.CHANNEL);
    private enum Phase { STARTING, ACTIVE, RETURNING }

    private static final class Route {
        final Request request;
        final List<UUID> players;
        final Set<UUID> connecting = new HashSet<>();
        Phase phase = Phase.STARTING;
        long deadline = deadline(18);
        long missingPlayerDeadline;

        Route(Request request) {
            this.request = request;
            players = List.of(request.first().id(), request.second().id());
        }
    }

    private record Delivery(Result result, long deadline) {}

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path directory;
    private final Map<UUID, Route> routes = new HashMap<>();
    private final Map<UUID, Route> byPlayer = new HashMap<>();
    private final Map<UUID, Delivery> results = new HashMap<>();
    private RegisteredServer lobby;
    private RegisteredServer arena;

    @Inject
    public DuelProxy(ProxyServer proxy, Logger logger, @DataDirectory Path directory) {
        this.proxy = proxy;
        this.logger = logger;
        this.directory = directory;
    }

    @Subscribe
    public void onInitialize(ProxyInitializeEvent event) throws IOException {
        Files.createDirectories(directory);
        Path file = directory.resolve("config.properties");
        if (Files.notExists(file)) {
            Files.writeString(file, "lobby=spawn-duel\narena=duel\n");
        }
        Properties config = new Properties();
        try (var input = Files.newInputStream(file)) {
            config.load(input);
        }
        lobby = proxy.getServer(config.getProperty("lobby", "spawn-duel").strip()).orElse(null);
        arena = proxy.getServer(config.getProperty("arena", "duel").strip()).orElse(null);
        proxy.getChannelRegistrar().register(CHANNEL);
        if (lobby == null || arena == null || lobby.equals(arena)) {
            logger.error("Configure deux serveurs Velocity distincts dans {} puis redémarre.", file);
            lobby = null;
            return;
        }
        proxy.getScheduler().buildTask(this, this::tick).repeat(Duration.ofMillis(500)).schedule();
        logger.info("PvPDuels actif entre {} et {}.", lobby.getServerInfo().getName(), arena.getServerInfo().getName());
    }

    @Subscribe
    public synchronized void onMessage(PluginMessageEvent event) {
        if (!CHANNEL.equals(event.getIdentifier())) {
            return;
        }
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (lobby == null || !(event.getSource() instanceof ServerConnection source)) {
            return;
        }
        UUID carrier = source.getPlayer().getUniqueId();
        try {
            DuelWire.Packet packet = DuelWire.decode(event.getData());
            if (source.getServer().equals(lobby)) {
                if (packet instanceof Request request && request.first().id().equals(carrier)) {
                    transfer(request);
                } else if (packet instanceof Signal signal && signal.kind() == SignalKind.RESULT_ACK) {
                    Delivery delivery = results.get(signal.id());
                    if (delivery != null && delivery.result.request().includes(carrier)) {
                        results.remove(signal.id());
                    }
                }
            } else if (source.getServer().equals(arena)) {
                Route route = routes.get(packet.id());
                if (route == null || route.phase == Phase.RETURNING || !route.request.includes(carrier)) {
                    return;
                }
                if (packet instanceof Signal signal && signal.kind() == SignalKind.STARTED) {
                    route.phase = Phase.ACTIVE;
                } else if (packet instanceof End end) {
                    returnToLobby(route, end, false);
                }
            }
        } catch (IOException | RuntimeException e) {
            logger.warn("Message réseau PvPDuels invalide.", e);
        }
    }

    private void transfer(Request request) {
        if (routes.containsKey(request.id()) || results.containsKey(request.id())) {
            return;
        }
        Route route = new Route(request);
        if (route.players.stream().anyMatch(id -> byPlayer.containsKey(id) || connection(id, lobby) == null)) {
            results.put(request.id(), new Delivery(new Result(request, new End(request.id(), DuelWire.NO_RESULT,
                    "Les deux joueurs doivent être disponibles au lobby des duels.")), deadline(30)));
            return;
        }
        routes.put(request.id(), route);
        for (UUID id : route.players) {
            byPlayer.put(id, route);
        }
        for (UUID id : route.players) {
            if (route.phase == Phase.STARTING) {
                connect(route, id, arena);
            }
        }
    }

    private void connect(Route route, UUID id, RegisteredServer server) {
        Player player = proxy.getPlayer(id).orElse(null);
        if (player == null || !route.connecting.add(id)) {
            return;
        }
        player.createConnectionRequest(server).connect().whenComplete((result, error) -> {
            synchronized (this) {
                route.connecting.remove(id);
                if (routes.get(route.request.id()) != route) {
                    return;
                }
                if (server.equals(arena) && route.phase == Phase.STARTING
                        && (error != null || result == null || !result.isSuccessful())
                        && connection(id, arena) == null) {
                    returnToLobby(route, new End(route.request.id(), DuelWire.NO_RESULT,
                            "Connexion au serveur d’arènes impossible."), true);
                }
            }
        });
    }

    @Subscribe
    public synchronized void onReconnect(PlayerChooseInitialServerEvent event) {
        if (lobby != null && byPlayer.containsKey(event.getPlayer().getUniqueId())) {
            event.setInitialServer(lobby);
        }
    }

    @Subscribe
    public synchronized void onConnect(ServerPreConnectEvent event) {
        Route route = byPlayer.get(event.getPlayer().getUniqueId());
        if (route != null && route.phase == Phase.RETURNING && event.getOriginalServer().equals(arena)) {
            event.setResult(ServerPreConnectEvent.ServerResult.allowed(lobby));
        }
    }

    private synchronized void tick() {
        long now = System.nanoTime();
        for (Route route : new ArrayList<>(routes.values())) {
            switch (route.phase) {
                case STARTING -> {
                    if (now >= route.deadline) {
                        returnToLobby(route, new End(route.request.id(), DuelWire.NO_RESULT,
                                "Le serveur d’arènes n’a pas confirmé le duel."), true);
                    } else {
                        ServerConnection first = connection(route.players.getFirst(), arena);
                        if (first != null && connection(route.players.getLast(), arena) != null) {
                            send(first, route.request);
                        }
                    }
                }
                case ACTIVE -> {
                    long present = route.players.stream().filter(id -> connection(id, arena) != null).count();
                    if (present == 2) {
                        route.missingPlayerDeadline = 0;
                    } else if (route.missingPlayerDeadline == 0) {
                        route.missingPlayerDeadline = deadline(8);
                    } else if (now >= route.missingPlayerDeadline) {
                        returnToLobby(route, new End(route.request.id(), DuelWire.NO_RESULT,
                                "Connexion au duel interrompue."), true);
                    }
                }
                case RETURNING -> {
                    List<UUID> stillInArena = route.players.stream()
                            .filter(id -> connection(id, arena) != null).toList();
                    if (now >= route.deadline || stillInArena.isEmpty() && route.connecting.isEmpty()) {
                        for (UUID id : stillInArena) {
                            proxy.getPlayer(id).ifPresent(player -> player.sendMessage(Component.text(
                                    "Retour impossible. Réessaie avec /server " + lobby.getServerInfo().getName())));
                        }
                        routes.remove(route.request.id());
                        route.players.forEach(id -> byPlayer.remove(id, route));
                    } else {
                        stillInArena.forEach(id -> connect(route, id, lobby));
                    }
                }
            }
        }
        results.values().removeIf(delivery -> delivery.deadline <= now);
        for (Delivery delivery : new ArrayList<>(results.values())) {
            Result result = delivery.result;
            Route route = routes.get(result.id());
            if (route != null) {
                continue;
            }
            ServerConnection target = connection(result.request().first().id(), lobby);
            if (target == null) {
                target = connection(result.request().second().id(), lobby);
            }
            if (target != null) {
                send(target, result);
            }
        }
    }

    private void returnToLobby(Route route, End end, boolean cancelArena) {
        route.phase = Phase.RETURNING;
        route.deadline = deadline(20);
        if (cancelArena) {
            for (UUID id : route.players) {
                ServerConnection connection = connection(id, arena);
                if (connection != null) {
                    send(connection, new Signal(end.id(), SignalKind.CANCEL));
                }
            }
        }
        results.put(end.id(), new Delivery(new Result(route.request, end), deadline(300)));
    }

    private ServerConnection connection(UUID id, RegisteredServer server) {
        return proxy.getPlayer(id).flatMap(Player::getCurrentServer)
                .filter(current -> current.getServer().equals(server)).orElse(null);
    }

    private static void send(ServerConnection target, DuelWire.Packet packet) {
        target.sendPluginMessage(CHANNEL, DuelWire.encode(packet));
    }

    private static long deadline(int seconds) {
        return System.nanoTime() + seconds * 1_000_000_000L;
    }
}
