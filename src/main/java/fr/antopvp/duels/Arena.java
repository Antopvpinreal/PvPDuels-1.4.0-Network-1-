package fr.antopvp.duels;

import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;

record Arena(String id, Location pos1, Location pos2, Location spawn1, Location spawn2, ArenaRules rules) {
    static Arena read(String id, ConfigurationSection section) {
        return new Arena(id, point(section, "pos1"), point(section, "pos2"),
                point(section, "spawn1"), point(section, "spawn2"), ArenaRules.read(section));
    }

    private static Location point(ConfigurationSection section, String key) {
        String name = section.getString(key + ".world");
        var world = name == null ? null : Bukkit.getWorld(name);
        if (world == null) {
            return null;
        }
        return new Location(world, section.getDouble(key + ".x"), section.getDouble(key + ".y"),
                section.getDouble(key + ".z"), (float) section.getDouble(key + ".yaw"),
                (float) section.getDouble(key + ".pitch"));
    }

    static void savePoint(ConfigurationSection section, String key, Location point) {
        section.set(key + ".world", point.getWorld().getName());
        section.set(key + ".x", point.getX());
        section.set(key + ".y", point.getY());
        section.set(key + ".z", point.getZ());
        section.set(key + ".yaw", point.getYaw());
        section.set(key + ".pitch", point.getPitch());
    }

    private static boolean sameWorld(Location a, Location b) {
        return a != null && b != null && a.isWorldLoaded() && b.isWorldLoaded()
                && a.getWorld().equals(b.getWorld());
    }

    boolean ready() {
        return sameWorld(pos1, pos2) && contains(spawn1) && contains(spawn2)
                && spawn1.distanceSquared(spawn2) >= 4;
    }

    boolean pvpEnabled() {
        return Boolean.TRUE.equals(spawn1.getWorld().getGameRuleValue(GameRules.PVP));
    }

    boolean contains(Location point) {
        return sameWorld(pos1, pos2) && sameWorld(pos1, point)
                && inside(point.getBlockX(), pos1.getBlockX(), pos2.getBlockX())
                && inside(point.getBlockY(), pos1.getBlockY(), pos2.getBlockY())
                && inside(point.getBlockZ(), pos1.getBlockZ(), pos2.getBlockZ());
    }

    boolean overlaps(Arena other) {
        return ready() && other.ready() && sameWorld(pos1, other.pos1)
                && intersects(pos1.getBlockX(), pos2.getBlockX(), other.pos1.getBlockX(), other.pos2.getBlockX())
                && intersects(pos1.getBlockY(), pos2.getBlockY(), other.pos1.getBlockY(), other.pos2.getBlockY())
                && intersects(pos1.getBlockZ(), pos2.getBlockZ(), other.pos1.getBlockZ(), other.pos2.getBlockZ());
    }

    private static boolean inside(int point, int a, int b) {
        return point >= Math.min(a, b) && point <= Math.max(a, b);
    }

    private static boolean intersects(int a, int b, int c, int d) {
        return Math.max(Math.min(a, b), Math.min(c, d)) <= Math.min(Math.max(a, b), Math.max(c, d));
    }
}
