package fr.antopvp.duels;

import fr.antopvp.duels.wire.DuelWire.User;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

final class DuelProfiles {
    record Stats(String name, int wins, int losses, int draws, int streak, int best) {}

    private final Path file;
    private YamlConfiguration data;

    DuelProfiles(Path file) throws IOException {
        this.file = file;
        data = YamlStore.read(file);
    }

    private void change(java.util.function.Consumer<YamlConfiguration> edit) throws IOException {
        YamlConfiguration updated = YamlStore.read(file);
        edit.accept(updated);
        YamlStore.write(file, updated);
        data = updated;
    }

    private static String layoutPath(UUID player, String kit) {
        return "layouts." + player + "." + kit;
    }

    KitLayout layout(UUID player, String kit, DuelsPlugin.Kit base) {
        String path = layoutPath(player, kit);
        if (base.revision().equals(data.getString(path + ".revision"))) {
            KitLayout saved = KitLayout.read(data.getIntegerList(path + ".slots"), data.getInt(path + ".held", -1));
            if (saved != null) {
                return saved;
            }
        }
        return KitLayout.original(base.heldSlot());
    }

    void saveLayout(UUID player, String kit, String revision, KitLayout layout) throws IOException {
        String path = layoutPath(player, kit);
        change(updated -> {
            updated.set(path + ".revision", revision);
            updated.set(path + ".slots", layout.slots());
            updated.set(path + ".held", layout.held());
        });
    }

    void resetLayout(UUID player, String kit) throws IOException {
        change(updated -> updated.set(layoutPath(player, kit), null));
    }

    boolean acceptsInvites(Player player) {
        return data.getBoolean("invites." + player.getUniqueId(), true);
    }

    void setInvites(Player player, boolean enabled) throws IOException {
        change(updated -> updated.set("invites." + player.getUniqueId(), enabled ? null : false));
    }

    Stats stats(Player player) {
        return readStats(player.getUniqueId().toString(), player.getName());
    }

    List<Stats> leaderboard() {
        var section = data.getConfigurationSection("stats");
        if (section == null) {
            return List.of();
        }
        return section.getKeys(false).stream().map(id -> readStats(id, id))
                .sorted(Comparator.comparingInt(Stats::wins).reversed()
                        .thenComparingInt(Stats::losses).thenComparing(Stats::name, String.CASE_INSENSITIVE_ORDER))
                .limit(10).toList();
    }

    private Stats readStats(String id, String fallbackName) {
        String key = "stats." + id + ".";
        return new Stats(data.getString(key + "name", fallbackName), data.getInt(key + "wins"),
                data.getInt(key + "losses"), data.getInt(key + "draws"), data.getInt(key + "streak"),
                data.getInt(key + "best"));
    }

    void record(List<Player> players, Player winner, String kit) throws IOException {
        User first = new User(players.getFirst().getUniqueId(), players.getFirst().getName());
        User second = new User(players.getLast().getUniqueId(), players.getLast().getName());
        User victor = winner == null ? null : winner.getUniqueId().equals(first.id()) ? first : second;
        change(updated -> updateResult(updated, first, second, victor, kit));
    }

    boolean recordNetwork(UUID id, User first, User second, User winner, String kit) throws IOException {
        String receipt = "network-results." + id;
        if (data.contains(receipt)) {
            return false;
        }
        long now = System.currentTimeMillis();
        change(updated -> {
            var receipts = updated.getConfigurationSection("network-results");
            if (receipts != null) {
                for (String key : receipts.getKeys(false)) {
                    if (receipts.getLong(key) < now - 86_400_000L) {
                        receipts.set(key, null);
                    }
                }
            }
            updated.set(receipt, now);
            updateResult(updated, first, second, winner, kit);
        });
        return true;
    }

    private static void updateResult(YamlConfiguration updated, User first, User second, User winner, String kit) {
        for (User player : List.of(first, second)) {
            String path = "stats." + player.id() + ".";
            boolean won = player.equals(winner);
            String result = winner == null ? "draws" : won ? "wins" : "losses";
            updated.set(path + "name", player.name());
            updated.set(path + result, updated.getInt(path + result) + 1);
            int streak = won ? updated.getInt(path + "streak") + 1 : 0;
            updated.set(path + "streak", streak);
            updated.set(path + "best", Math.max(streak, updated.getInt(path + "best")));
            User opponent = first.equals(player) ? second : first;
            String label = winner == null ? "Nul" : won ? "Victoire" : "Défaite";
            var history = new ArrayList<>(updated.getStringList(path + "history"));
            history.addFirst(label + " contre " + opponent.name() + " • " + kit);
            updated.set(path + "history", new ArrayList<>(history.subList(0, Math.min(5, history.size()))));
        }
    }

    List<String> history(Player player) {
        return data.getStringList("stats." + player.getUniqueId() + ".history");
    }
}
