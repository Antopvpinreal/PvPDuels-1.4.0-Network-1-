package fr.antopvp.duels;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

public final class DuelsPlugin extends JavaPlugin {
    private static final int INVENTORY_SIZE = 43;
    private Path kitsFile;
    private Path arenasFile;
    private YamlConfiguration kits;
    private YamlConfiguration arenas;
    private DuelMatches matches;
    DuelProfiles profiles;
    NetworkDuels network;

    @Override
    public void onEnable() {
        try {
            saveDefaultConfig();
            network = new NetworkDuels(this);
            kitsFile = getDataFolder().toPath().resolve("kits.yml");
            arenasFile = getDataFolder().toPath().resolve("arenas.yml");
            arenas = YamlStore.read(arenasFile);
            profiles = new DuelProfiles(getDataFolder().toPath().resolve("profiles.yml"));
            kits = YamlStore.read(kitsFile);
            if (Files.notExists(kitsFile)) {
                ItemStack[] classic = new ItemStack[INVENTORY_SIZE];
                classic[0] = new ItemStack(Material.IRON_SWORD);
                classic[1] = new ItemStack(Material.BOW);
                classic[2] = new ItemStack(Material.COOKED_BEEF, 8);
                classic[3] = new ItemStack(Material.ARROW, 16);
                classic[36] = new ItemStack(Material.IRON_BOOTS);
                classic[37] = new ItemStack(Material.IRON_LEGGINGS);
                classic[38] = new ItemStack(Material.IRON_CHESTPLATE);
                classic[39] = new ItemStack(Material.IRON_HELMET);
                classic[40] = new ItemStack(Material.SHIELD);
                storeKit("classic", classic, 0, "classic-v1");
            }
        } catch (IOException | RuntimeException exception) {
            getLogger().log(Level.SEVERE, "Impossible de charger les données de PvPDuels.", exception);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        Path terrain = getDataFolder().toPath().resolve("terrain");
        if (Files.isDirectory(terrain)) {
            try (var journals = Files.list(terrain)) {
                journals.filter(path -> path.getFileName().toString().endsWith(".log"))
                        .forEach(path -> ArenaTerrain.recover(this, path));
            } catch (IOException exception) {
                getLogger().log(Level.SEVERE, "Impossible de lire les sauvegardes des terrains.", exception);
            }
        }
        matches = new DuelMatches(this);
        network.register(matches);
        KitMenus menus = new KitMenus(this, matches);
        ChallengeMenus challenges = new ChallengeMenus(this, matches);
        ArenaMenus arenaMenus = new ArenaMenus(this, matches);
        DuelCommands commands = new DuelCommands(this, matches, menus, challenges, arenaMenus);
        for (String name : List.of("duel", "duelarena", "duelkit", "ff")) {
            var command = Objects.requireNonNull(getCommand(name));
            command.setExecutor(commands);
            command.setTabCompleter(commands);
        }
        getServer().getPluginManager().registerEvents(new DuelEvents(matches), this);
        getServer().getPluginManager().registerEvents(menus, this);
        getServer().getPluginManager().registerEvents(challenges, this);
        getServer().getPluginManager().registerEvents(arenaMenus, this);
        getServer().getScheduler().runTaskTimer(this, matches::tick, 1, 1);
        getServer().getOnlinePlayers().forEach(matches::recover);
    }

    @Override
    public void onDisable() {
        if (matches != null) {
            matches.shutdown();
        }
    }

    record Kit(ItemStack[] items, int heldSlot, String revision) {}

    String defaultKit() {
        return getConfig().getString("default-kit", "classic");
    }

    Set<String> kitIds() {
        return kits.getKeys(false);
    }

    Kit kit(String id) throws IOException {
        ConfigurationSection section = kits.getConfigurationSection(id);
        if (section == null) {
            return null;
        }
        int heldSlot = Math.clamp(section.getInt("held-slot"), 0, 8);
        return new Kit(PlayerBackup.items(section, INVENTORY_SIZE), heldSlot, section.getString("revision", "legacy"));
    }

    void storeKit(String id, ItemStack[] items, int slot) throws IOException {
        storeKit(id, items, slot, UUID.randomUUID().toString());
    }

    private void storeKit(String id, ItemStack[] items, int slot, String revision) throws IOException {
        YamlConfiguration updated = YamlStore.read(kitsFile);
        ConfigurationSection section = updated.createSection(id);
        ItemStack[] copy = Arrays.stream(items).map(item -> item == null ? null : item.clone())
                .toArray(ItemStack[]::new);
        section.set("items", Arrays.asList(copy));
        section.set("held-slot", slot);
        section.set("revision", revision);
        YamlStore.write(kitsFile, updated);
        kits = updated;
    }

    void deleteKit(String id) throws IOException {
        YamlConfiguration updated = YamlStore.read(kitsFile);
        updated.set(id, null);
        YamlStore.write(kitsFile, updated);
        kits = updated;
    }

    Set<String> arenaIds() {
        return arenas.getKeys(false);
    }

    Arena arena(String id) {
        ConfigurationSection section = arenas.getConfigurationSection(id);
        return section == null ? null : Arena.read(id, section);
    }

    YamlConfiguration editArenas() throws IOException {
        return YamlStore.read(arenasFile);
    }

    void storeArenas(YamlConfiguration updated) throws IOException {
        YamlStore.write(arenasFile, updated);
        arenas = updated;
    }

    Path terrainFile(String arena) {
        return getDataFolder().toPath().resolve("terrain").resolve(arena + ".log");
    }

    boolean terrainAvailable(String arena) {
        return Files.notExists(terrainFile(arena));
    }

    Path backup(UUID player) {
        return getDataFolder().toPath().resolve("recovery").resolve(player + ".yml");
    }

    static void say(CommandSender target, String message) {
        target.sendMessage(Component.text("[PvPDuels] ", NamedTextColor.GOLD)
                .append(Component.text(message, NamedTextColor.WHITE)));
    }
}
