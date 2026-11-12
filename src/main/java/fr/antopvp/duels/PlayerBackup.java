package fr.antopvp.duels;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

final class PlayerBackup {
    static void capture(Player player, ConfigurationSection data) {
        Location location = player.getLocation();
        data.set("world", location.getWorld().getName());
        data.set("x", location.getX());
        data.set("y", location.getY());
        data.set("z", location.getZ());
        data.set("yaw", location.getYaw());
        data.set("pitch", location.getPitch());
        data.set("items", Arrays.asList(player.getInventory().getContents()));
        data.set("slot", player.getInventory().getHeldItemSlot());
        data.set("mode", player.getGameMode().name());
        data.set("allow-flight", player.getAllowFlight());
        data.set("flying", player.isFlying());
        data.set("health", player.getHealth());
        data.set("absorption", player.getAbsorptionAmount());
        data.set("food", player.getFoodLevel());
        data.set("saturation", player.getSaturation());
        data.set("exhaustion", player.getExhaustion());
        data.set("exp", player.getExp());
        data.set("level", player.getLevel());
        data.set("total-exp", player.getTotalExperience());
        data.set("effects", List.copyOf(player.getActivePotionEffects()));
        data.set("fire", player.getFireTicks());
        data.set("freeze", player.getFreezeTicks());
        data.set("air", player.getRemainingAir());
        data.set("fall", player.getFallDistance());
    }

    static Location location(ConfigurationSection data, Player player) {
        var world = player.getServer().getWorld(data.getString("world", ""));
        if (world == null) {
            return player.getServer().getWorlds().getFirst().getSpawnLocation();
        }
        return new Location(world, data.getDouble("x"), data.getDouble("y"), data.getDouble("z"),
                (float) data.getDouble("yaw"), (float) data.getDouble("pitch"));
    }

    static void apply(Player player, ConfigurationSection data) throws IOException {
        ItemStack[] items = items(data, player.getInventory().getSize());
        GameMode mode = GameMode.valueOf(data.getString("mode", ""));
        player.closeInventory();
        player.setItemOnCursor(null);
        player.setGameMode(mode);
        player.setAllowFlight(data.getBoolean("allow-flight"));
        player.setFlying(player.getAllowFlight() && data.getBoolean("flying"));
        player.getInventory().setContents(items);
        player.getInventory().setHeldItemSlot(data.getInt("slot"));
        clearEffects(player);
        List<?> effects = data.getList("effects", List.of());
        for (Object effect : effects) {
            if (effect instanceof PotionEffect potion) {
                player.addPotionEffect(potion);
            }
        }
        player.setHealth(Math.min(data.getDouble("health"), maxHealth(player)));
        player.setAbsorptionAmount(data.getDouble("absorption"));
        player.setFoodLevel(data.getInt("food"));
        player.setSaturation((float) data.getDouble("saturation"));
        player.setExhaustion((float) data.getDouble("exhaustion"));
        player.setLevel(data.getInt("level"));
        player.setExp((float) data.getDouble("exp"));
        player.setTotalExperience(data.getInt("total-exp"));
        player.setFireTicks(data.getInt("fire"));
        player.setFreezeTicks(data.getInt("freeze"));
        player.setRemainingAir(data.getInt("air"));
        player.setFallDistance((float) data.getDouble("fall"));
    }

    static ItemStack[] items(ConfigurationSection data, int size) throws IOException {
        List<?> list = data.getList("items");
        if (list == null || list.size() != size) {
            throw new IOException("Inventaire enregistré invalide");
        }
        ItemStack[] items = new ItemStack[size];
        for (int slot = 0; slot < size; slot++) {
            Object value = list.get(slot);
            if (value instanceof ItemStack item) {
                items[slot] = item.clone();
            } else if (value != null) {
                throw new IOException("Objet enregistré invalide à l’emplacement " + slot);
            }
        }
        return items;
    }

    static void clearEffects(Player player) {
        for (PotionEffect effect : player.getActivePotionEffects()) {
            player.removePotionEffect(effect.getType());
        }
    }

    static double maxHealth(Player player) {
        return java.util.Objects.requireNonNull(player.getAttribute(Attribute.MAX_HEALTH)).getValue();
    }
}
