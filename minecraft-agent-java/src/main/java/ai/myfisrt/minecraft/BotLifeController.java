package ai.myfisrt.minecraft;

import io.papermc.paper.entity.LookAnchor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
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

    BotLifeController(MyFisrtAIPlugin plugin) {
        this.plugin = plugin;
    }

    void start(Player player) {
        stop();
        if (!plugin.getConfig().getBoolean("autonomy.enabled", true)) return;
        destination = null;
        lastPosition = player.getLocation().clone();
        lastProgressTick = 0L;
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
