package fr.antopvp.duels;

import static fr.antopvp.duels.DuelsPlugin.say;

import fr.antopvp.duels.ArenaRules.Option;

import java.util.Locale;

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.WindCharge;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.entity.AreaEffectCloudApplyEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.LingeringPotionSplashEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerEggThrowEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;

final class DuelEvents implements Listener {
    private final DuelMatches matches;

    DuelEvents(DuelMatches matches) {
        this.matches = matches;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoin(PlayerJoinEvent event) {
        matches.recover(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        matches.clearInvitations(player);
        matches.leave(player, true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (!restricted(player)) {
            return;
        }
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setKeepLevel(true);
        event.setDroppedExp(0);
        event.deathMessage(null);
        player.setItemOnCursor(null);
        matches.death(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRoundRespawn(PlayerRespawnEvent event) {
        Location spawn = matches.roundRespawn(event.getPlayer());
        if (spawn != null) {
            event.setRespawnLocation(spawn);
        }
    }

    @EventHandler
    public void onRespawn(PlayerPostRespawnEvent event) {
        Player player = event.getPlayer();
        if (matches.recovering(player) && matches.match(player) == null) {
            matches.recover(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!event.hasChangedPosition()) {
            return;
        }
        Player player = event.getPlayer();
        var match = matches.match(player);
        if (match != null) {
            if (!match.live || match.finishing || !match.arena.contains(event.getTo())) {
                Location stopped = event.getFrom().clone();
                stopped.setYaw(event.getTo().getYaw());
                stopped.setPitch(event.getTo().getPitch());
                event.setTo(stopped);
            }
        } else if (matches.recovering(player) || matches.at(event.getTo()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        Player player = event.getPlayer();
        if (matches.internalTeleport(player)) {
            return;
        }
        var match = matches.match(player);
        if (match != null) {
            boolean allowedCause = event.getCause() == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                    && match.arena.rules().allows(Option.PEARLS)
                    || event.getCause() == PlayerTeleportEvent.TeleportCause.CONSUMABLE_EFFECT;
            if (!allowedCause || !match.live || match.finishing || !match.arena.contains(event.getTo())) {
                event.setCancelled(true);
            }
        } else if (matches.recovering(player) || matches.at(event.getTo()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        Entity target = event.getEntity();
        Entity source = event.getDamageSource().getCausingEntity();
        if (source == null) {
            source = event.getDamageSource().getDirectEntity();
        }
        if (source instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
            source = shooter;
        }
        var match = target instanceof Player player ? matches.match(player) : null;
        boolean blockedDamage = match != null && switch (event.getCause()) {
            case FALL -> !match.arena.rules().allows(Option.FALL);
            case FIRE, FIRE_TICK, LAVA, HOT_FLOOR -> !match.arena.rules().allows(Option.FIRE);
            default -> false;
        };
        if (blockedDamage || !canAffect(source, target)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onRegain(EntityRegainHealthEvent event) {
        if (event.getEntity() instanceof Player player && restricted(player)
                && (waiting(player) || ((event.getRegainReason() == EntityRegainHealthEvent.RegainReason.SATIATED
                || event.getRegainReason() == EntityRegainHealthEvent.RegainReason.REGEN)
                && !matches.match(player).arena.rules().allows(Option.REGEN)))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && restricted(player)
                && (waiting(player) || event.getFoodLevel() < player.getFoodLevel()
                && !matches.match(player).arena.rules().allows(Option.HUNGER))) {
            event.setCancelled(true);
        }
    }

    private boolean canAffect(Entity source, Entity target) {
        var attacking = source instanceof Player player ? matches.match(player) : null;
        var defending = target instanceof Player player ? matches.match(player) : null;
        if (target instanceof Player player && matches.recovering(player)
                || source instanceof Player attacker && matches.recovering(attacker)) {
            return false;
        }
        if (attacking != null) {
            return attacking == defending && attacking.live && !attacking.finishing;
        }
        if (defending != null) {
            return defending.live && !defending.finishing && source == null;
        }
        return true;
    }

    @EventHandler(ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent event) {
        Projectile projectile = event.getEntity();
        if (projectile.getShooter() instanceof Player player && restricted(player)) {
            var match = matches.match(player);
            if (waiting(player) || projectile instanceof EnderPearl && !match.arena.rules().allows(Option.PEARLS)
                    || projectile instanceof ThrownPotion && !match.arena.rules().allows(Option.POTIONS)) {
                event.setCancelled(true);
            } else {
                match.projectiles.add(projectile);
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSplash(PotionSplashEvent event) {
        Entity source = event.getPotion().getShooter() instanceof Entity entity ? entity : null;
        event.getAffectedEntities().forEach(target -> {
            if (!canAffect(source, target)) {
                event.setIntensity(target, 0);
            }
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onLingering(LingeringPotionSplashEvent event) {
        if (event.getEntity().getShooter() instanceof Player player && restricted(player)) {
            if (waiting(player)) {
                event.setCancelled(true);
            } else {
                matches.match(player).projectiles.add(event.getAreaEffectCloud());
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCloud(AreaEffectCloudApplyEvent event) {
        Entity source = event.getEntity().getSource() instanceof Entity entity ? entity : null;
        event.getAffectedEntities().removeIf(target -> !canAffect(source, target));
    }

    @EventHandler(ignoreCancelled = true)
    public void onEgg(PlayerEggThrowEvent event) {
        if (restricted(event.getPlayer())) {
            event.setHatching(false);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (!restricted(event.getPlayer())) {
            return;
        }
        String command = event.getMessage().trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        if (!command.equals("/duel leave") && !command.equals("/pvpduels:duel leave")
                && !command.equals("/ff") && !command.equals("/pvpduels:ff")) {
            event.setCancelled(true);
            say(event.getPlayer(), "Utilise /ff ou /duel leave pour quitter le duel.");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && restricted(player)
                && (waiting(player) || event.getView().getType() != InventoryType.CRAFTING
                || event.getRawSlot() < 5 || event.getClick().isCreativeAction())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && restricted(player)
                && (waiting(player) || event.getView().getType() != InventoryType.CRAFTING
                || event.getRawSlots().stream().anyMatch(slot -> slot < 5))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player && restricted(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        boolean protectedBlock = event.getClickedBlock() != null && protectedBlock(event.getClickedBlock());
        if (restricted(player)) {
            Material material = event.getMaterial();
            var match = matches.match(player);
            if (waiting(player) || event.getAction() == Action.PHYSICAL || material == Material.FIREWORK_ROCKET
                    || material == Material.ENDER_EYE || material == Material.ARMOR_STAND
                    || material == Material.END_CRYSTAL || material == Material.FLINT_AND_STEEL
                    || material == Material.FIRE_CHARGE || material.name().endsWith("_SPAWN_EGG")
                    || material == Material.ENDER_PEARL && !match.arena.rules().allows(Option.PEARLS)
                    || potion(material) && !match.arena.rules().allows(Option.POTIONS)) {
                event.setCancelled(true);
            } else if (event.getClickedBlock() != null) {
                event.setUseInteractedBlock(Event.Result.DENY);
                if (match.arena.rules().editableTerrain() && event.getAction() == Action.RIGHT_CLICK_BLOCK
                        && !safeBlockUse(material)) {
                    event.setUseItemInHand(Event.Result.DENY);
                }
            }
        } else if (protectedBlock) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityInteract(PlayerInteractEntityEvent event) {
        if (restricted(event.getPlayer()) || matches.at(event.getRightClicked().getLocation()) != null) {
            event.setCancelled(true);
        }
    }

    private static boolean potion(Material material) {
        return material == Material.POTION || material == Material.SPLASH_POTION || material == Material.LINGERING_POTION;
    }

    private static boolean safeBlockUse(Material material) {
        return ArenaTerrain.safe(material) || material.isEdible() || potion(material)
                || switch (material) {
                    case SHIELD, BOW, CROSSBOW, TRIDENT, ENDER_PEARL, WIND_CHARGE -> true;
                    default -> false;
                };
    }

    @EventHandler(ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        Player player = event.getPlayer();
        var match = matches.match(player);
        if (waiting(player) || match != null && potion(event.getItem().getType())
                && !match.arena.rules().allows(Option.POTIONS)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (restricted(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && restricted(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        Block block = event.getBlockPlaced();
        if (!restricted(player)) {
            if (protectedBlock(block) || event instanceof BlockMultiPlaceEvent multi
                    && multi.getReplacedBlockStates().stream().anyMatch(state -> protectedBlock(state.getBlock()))) {
                event.setCancelled(true);
            }
            return;
        }
        var match = matches.match(player);
        if (waiting(player) || !match.arena.rules().allows(Option.PLACE) || !event.canBuild()
                || event instanceof BlockMultiPlaceEvent || !ArenaTerrain.safe(block.getType())
                || !ArenaTerrain.interior(match.arena, block) || !match.terrain.remember(event.getBlockReplacedState())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        Block block = event.getBlock();
        if (!restricted(player)) {
            if (protectedBlock(block)) {
                event.setCancelled(true);
            }
            return;
        }
        var match = matches.match(player);
        if (waiting(player) || !match.arena.rules().allows(Option.BREAK) || !ArenaTerrain.safe(block.getType())
                || !ArenaTerrain.interior(match.arena, block) || !match.terrain.remember(block.getState())) {
            event.setCancelled(true);
            return;
        }
        event.setDropItems(false);
        event.setExpToDrop(0);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPhysics(BlockPhysicsEvent event) {
        var match = matches.at(event.getBlock().getLocation());
        if (match != null && match.arena.rules().editableTerrain()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onLiquid(BlockFromToEvent event) {
        if (protectedBlock(event.getBlock()) || protectedBlock(event.getToBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (protectedBlock(event.getBlock()) || protectedBlock(event.getBlock().getRelative(event.getDirection()))
                || event.getBlocks().stream().anyMatch(block -> protectedBlock(block)
                || protectedBlock(block.getRelative(event.getDirection())))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (protectedBlock(event.getBlock()) || protectedBlock(event.getBlock().getRelative(event.getDirection()))
                || event.getBlocks().stream().anyMatch(block -> protectedBlock(block)
                || protectedBlock(block.getRelative(event.getDirection().getOppositeFace())))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        if (protectedBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent event) {
        if (protectedBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (protectedBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent event) {
        if (event.getPlayer() != null && restricted(event.getPlayer()) || protectedBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (restricted(event.getPlayer()) || protectedBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (restricted(event.getPlayer()) || protectedBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFish(PlayerFishEvent event) {
        if (restricted(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onVehicle(VehicleEnterEvent event) {
        if (event.getEntered() instanceof Player player && restricted(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplosion(EntityExplodeEvent event) {
        if (matches.at(event.getLocation()) != null) {
            if (event.getEntity() instanceof WindCharge) {
                event.blockList().clear();
            } else {
                event.setCancelled(true);
            }
        } else {
            event.blockList().removeIf(this::protectedBlock);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplosion(BlockExplodeEvent event) {
        if (protectedBlock(event.getBlock())) {
            event.setCancelled(true);
        } else {
            event.blockList().removeIf(this::protectedBlock);
        }
    }

    private boolean protectedBlock(Block block) {
        return matches.at(block.getLocation()) != null;
    }

    private boolean restricted(Player player) {
        return matches.match(player) != null || matches.recovering(player);
    }

    private boolean waiting(Player player) {
        var match = matches.match(player);
        return matches.recovering(player) || match != null && (!match.live || match.finishing);
    }
}
