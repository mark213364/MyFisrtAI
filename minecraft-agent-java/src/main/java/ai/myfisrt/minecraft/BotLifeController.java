package ai.myfisrt.minecraft;

import io.papermc.paper.entity.LookAnchor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.Tag;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Conservative first layer of autonomous life: short, ground-checked walks
 * and occasional looking around. It never changes blocks or uses commands.
 */
final class BotLifeController {
    private static final double WALK_SPEED = 0.13;
    private static final int WANDER_RADIUS = 6;
    private final MyFisrtAIPlugin plugin;
    private final Random random = new Random();
    private BukkitTask task;
    private Location destination;
    private long lastProgressTick;
    private Location lastPosition;
    private long nextHarvestTick;
    private int harvestedLogs;
    private Location treeAnchor;

    BotLifeController(MyFisrtAIPlugin plugin) {
        this.plugin = plugin;
    }

    void start(Player player) {
        stop();
        if (!plugin.getConfig().getBoolean("autonomy.enabled", true)) return;
        destination = null;
        lastPosition = player.getLocation().clone();
        lastProgressTick = 0L;
        nextHarvestTick = 0L;
        harvestedLogs = 0;
        treeAnchor = null;
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> tick(player), 20L, 5L);
        plugin.getLogger().info("Autonomous wandering enabled for " + player.getName());
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        destination = null;
    }

    private void tick(Player player) {
        if (!player.isOnline() || player.isDead()) {
            stop();
            return;
        }

        if (destination == null || destination.getWorld() != player.getWorld()
            || player.getLocation().distanceSquared(destination) < 1.0
            || isStuck(player)) {
            player.setVelocity(new Vector(0, player.getVelocity().getY(), 0));
            destination = chooseDestination(player);
            if (destination == null) return;
        }

        harvestNearbyTree(player);

        Location eyeTarget = destination.clone().add(0, 0.8, 0);
        player.lookAt(eyeTarget, LookAnchor.EYES);

        Vector direction = destination.toVector().subtract(player.getLocation().toVector());
        direction.setY(0);
        if (direction.lengthSquared() < 0.2) {
            player.setVelocity(new Vector(0, player.getVelocity().getY(), 0));
            destination = null;
            return;
        }

        // Re-check the next step so the bot does not deliberately walk into
        // a wall, liquid, a hole, or outside the world border.
        Location next = player.getLocation().clone().add(direction.clone().normalize().multiply(1.0));
        if (!isSafeStandingSpot(next)) {
            destination = null;
            player.setVelocity(new Vector(0, player.getVelocity().getY(), 0));
            return;
        }

        Vector velocity = direction.normalize().multiply(WALK_SPEED);
        velocity.setY(player.getVelocity().getY());
        player.setVelocity(velocity);
    }


    /**
     * Harvests nearby natural-looking trees only. A log must have leaves nearby,
     * which avoids treating most player-built log structures as trees. Normal
     * BlockBreakEvent processing is retained so protection plugins can cancel it.
     */
    private void harvestNearbyTree(Player player) {
        if (!plugin.getConfig().getBoolean("autonomy.harvest-trees", true)) return;
        long tick = plugin.getServer().getCurrentTick();
        if (tick < nextHarvestTick) return;
        int radius = Math.max(2, Math.min(7, plugin.getConfig().getInt("autonomy.harvest-radius", 5)));
        int maxLogs = Math.max(1, Math.min(32, plugin.getConfig().getInt("autonomy.max-logs-per-tree", 12)));

        Block target = null;
        double best = Double.MAX_VALUE;
        Location here = player.getLocation();
        for (int x = -radius; x <= radius; x++) {
            for (int y = -2; y <= 4; y++) {
                for (int z = -radius; z <= radius; z++) {
                    Block block = here.getBlock().getRelative(x, y, z);
                    if (!Tag.LOGS.isTagged(block.getType())) continue;
                    double distance = block.getLocation().add(0.5, 0.5, 0.5).distanceSquared(here);
                    if (distance > radius * radius || distance >= best || !hasNearbyLeaves(block)) continue;
                    best = distance;
                    target = block;
                }
            }
        }

        if (target == null) {
            harvestedLogs = 0;
            treeAnchor = null;
            return;
        }

        if (treeAnchor == null || treeAnchor.distanceSquared(target.getLocation()) > 36.0) {
            treeAnchor = target.getLocation().clone();
            harvestedLogs = 0;
        }
        if (harvestedLogs >= maxLogs) return;

        if (best > 9.0) {
            Vector awayFromTree = here.toVector().subtract(target.getLocation().toVector());
            awayFromTree.setY(0);
            if (awayFromTree.lengthSquared() < 0.01) awayFromTree = new Vector(1, 0, 0);
            Location approach = target.getLocation().clone().add(0.5, 0, 0.5)
                .add(awayFromTree.normalize().multiply(1.6));
            if (isSafeStandingSpot(approach)) destination = approach;
            else destination = null;
            return;
        }

        // Prefer an axe already in the bot's inventory; never create items.
        int axeSlot = findAxe(player);
        if (axeSlot >= 0) {
            player.getInventory().setHeldItemSlot(axeSlot);
        }
        player.lookAt(target.getLocation().add(0.5, 0.5, 0.5), LookAnchor.EYES);
        player.swingMainHand();
        if (player.breakBlock(target)) {
            harvestedLogs++;
            plugin.getLogger().info("Bot harvested a log (" + harvestedLogs + "/" + maxLogs + ").");
        }
        nextHarvestTick = tick + 12L;
    }

    private boolean hasNearbyLeaves(Block log) {
        for (int x = -3; x <= 3; x++) {
            for (int y = -2; y <= 3; y++) {
                for (int z = -3; z <= 3; z++) {
                    if (Tag.LEAVES.isTagged(log.getRelative(x, y, z).getType())) return true;
                }
            }
        }
        return false;
    }

    private int findAxe(Player player) {
        for (int slot = 0; slot < 9; slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (item == null) continue;
            Material type = item.getType();
            if (type.name().endsWith("_AXE")) return slot;
        }
        return -1;
    }

    private boolean isStuck(Player player) {
        Location current = player.getLocation();
        if (lastPosition == null || !current.getWorld().equals(lastPosition.getWorld())) {
            lastPosition = current.clone();
            lastProgressTick = plugin.getServer().getCurrentTick();
            return false;
        }
        long tick = plugin.getServer().getCurrentTick();
        if (current.distanceSquared(lastPosition) > 0.16) {
            lastPosition = current.clone();
            lastProgressTick = tick;
            return false;
        }
        return tick - lastProgressTick > 60L;
    }

    private Location chooseDestination(Player player) {
        Location origin = player.getLocation();
        World world = player.getWorld();
        List<Location> candidates = new ArrayList<>();
        for (int attempt = 0; attempt < 28; attempt++) {
            int dx = random.nextInt(WANDER_RADIUS * 2 + 1) - WANDER_RADIUS;
            int dz = random.nextInt(WANDER_RADIUS * 2 + 1) - WANDER_RADIUS;
            int dy = random.nextInt(3) - 1;
            Location candidate = new Location(world,
                origin.getBlockX() + dx + 0.5,
                origin.getBlockY() + dy,
                origin.getBlockZ() + dz + 0.5);
            if (candidate.distanceSquared(origin) < 4.0 || !isSafeStandingSpot(candidate)) continue;
            candidates.add(candidate);
        }
        if (candidates.isEmpty()) return null;
        return candidates.get(random.nextInt(candidates.size()));
    }

    private boolean isSafeStandingSpot(Location feet) {
        World world = feet.getWorld();
        if (world == null || !world.getWorldBorder().isInside(feet)) return false;
        int x = feet.getBlockX();
        int y = feet.getBlockY();
        int z = feet.getBlockZ();
        Block floor = world.getBlockAt(x, y - 1, z);
        Block body = world.getBlockAt(x, y, z);
        Block head = world.getBlockAt(x, y + 1, z);
        if (!floor.getType().isSolid() || !body.isPassable() || !head.isPassable()) return false;
        Material floorType = floor.getType();
        if (floorType == Material.MAGMA_BLOCK || floorType == Material.CAMPFIRE
            || floorType == Material.SOUL_CAMPFIRE || floorType == Material.CACTUS
            || floorType == Material.SWEET_BERRY_BUSH) return false;
        return !body.isLiquid() && !head.isLiquid();
    }
}
