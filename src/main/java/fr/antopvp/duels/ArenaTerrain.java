package fr.antopvp.duels;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;

final class ArenaTerrain {
    private static final int LIMIT = 2048;
    private static final List<BlockFace> SIDES = List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST,
            BlockFace.WEST, BlockFace.UP, BlockFace.DOWN);
    private static final Set<Material> BASIC = Set.of(Material.STONE, Material.COBBLESTONE, Material.DIRT,
            Material.GRASS_BLOCK, Material.COARSE_DIRT, Material.DEEPSLATE, Material.COBBLED_DEEPSLATE,
            Material.ANDESITE, Material.DIORITE, Material.GRANITE, Material.STONE_BRICKS, Material.GLASS,
            Material.TERRACOTTA, Material.OBSIDIAN, Material.NETHERRACK, Material.BRICKS,
            Material.SANDSTONE, Material.RED_SANDSTONE, Material.END_STONE, Material.CLAY);

    private final DuelsPlugin plugin;
    private final Path file;
    private final LinkedHashMap<Location, BlockData> originals = new LinkedHashMap<>();
    private boolean writeFailed;

    ArenaTerrain(DuelsPlugin plugin, String arena) {
        this.plugin = plugin;
        file = plugin.terrainFile(arena);
    }

    static boolean safe(Material material) {
        String name = material.name();
        return BASIC.contains(material) || name.endsWith("_PLANKS") || name.endsWith("_WOOL")
                || name.endsWith("_CONCRETE") || name.endsWith("_TERRACOTTA")
                || name.endsWith("_STAINED_GLASS");
    }

    static boolean interior(Arena arena, Block block) {
        return arena.contains(block.getLocation())
                && SIDES.stream().allMatch(side -> arena.contains(block.getRelative(side).getLocation()));
    }

    boolean remember(BlockState original) {
        Location point = original.getLocation();
        if (originals.containsKey(point)) {
            return !writeFailed;
        }
        if (writeFailed || originals.size() >= LIMIT || original.getBlockData() instanceof Waterlogged
                || (!original.getType().isAir() && !safe(original.getType()))) {
            return false;
        }
        BlockData data = original.getBlockData();
        String line = point.getWorld().getUID() + " " + point.getBlockX() + " " + point.getBlockY() + " "
                + point.getBlockZ() + " " + data.getAsString() + "\n";
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.SYNC);
            originals.put(point, data);
            return true;
        } catch (IOException e) {
            writeFailed = true;
            plugin.getLogger().log(Level.WARNING, "Modification bloquée dans " + file.getFileName(), e);
            return false;
        }
    }

    boolean reset(boolean finish) {
        try {
            for (var entry : originals.sequencedEntrySet().reversed()) {
                entry.getKey().getBlock().setBlockData(entry.getValue(), false);
            }
            if (finish && (!originals.isEmpty() || writeFailed)) {
                if (!originals.isEmpty()) {
                    originals.firstEntry().getKey().getWorld().save();
                }
                Files.deleteIfExists(file);
                originals.clear();
                writeFailed = false;
            }
            return true;
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Restauration du terrain impossible : " + file.getFileName(), e);
            return false;
        }
    }

    static void recover(DuelsPlugin plugin, Path file) {
        try {
            String[] lines = Files.readString(file).split("\n", -1);
            // A partial last record was never applied. Every completed record can be replayed.
            org.bukkit.World changedWorld = null;
            for (int i = lines.length - 2; i >= 0; i--) {
                String[] parts = lines[i].split(" ", 5);
                var world = Bukkit.getWorld(UUID.fromString(parts[0]));
                if (world == null) {
                    throw new IOException("Monde indisponible pour " + file.getFileName());
                }
                world.getBlockAt(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]))
                        .setBlockData(Bukkit.createBlockData(parts[4]), false);
                changedWorld = world;
            }
            if (changedWorld != null) {
                changedWorld.save();
            }
            Files.delete(file);
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Arène bloquée tant que son terrain ne peut pas être restauré : "
                    + file.getFileName(), e);
        }
    }
}
