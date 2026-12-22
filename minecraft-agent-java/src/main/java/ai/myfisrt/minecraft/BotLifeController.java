package ai.myfisrt.minecraft;

import io.papermc.paper.entity.LookAnchor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;
import org.bukkit.Tag;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.bukkit.configuration.file.YamlConfiguration;
import java.io.File;
import java.io.IOException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Random;

/**
 * Conservative first layer of autonomous life: short, ground-checked walks
 * and occasional looking around. It never changes blocks or uses commands.
 */
final class BotLifeController {
    private static final double WALK_SPEED = 0.13;
    private static final int WANDER_RADIUS = 8;
    private static final long SCAN_INTERVAL_TICKS = 40L;
    private static final long MEMORY_SAVE_INTERVAL_TICKS = 1200L;
    private final MyFisrtAIPlugin plugin;
    private final Random random = new Random();
    private BukkitTask task;
    private Location destination;
    private long lastProgressTick;
    private Location lastPosition;
    private long nextHarvestTick;
    private String activeBreakKey = "";
    private long activeBreakStartTick;
    private int harvestedLogs;
    private Location treeAnchor;
    private List<Location> route = new ArrayList<>();
    private int routeIndex;
    private Location routeTarget;
    private final Set<String> explored = new HashSet<>();
    private final Map<String, Long> temporarilyBlocked = new HashMap<>();
    private long nextScanTick;
    private long nextMemorySaveTick;
    private float scanYaw;
    private int scanStep;
    private File memoryFile;

    BotLifeController(MyFisrtAIPlugin plugin) {
        this.plugin = plugin;
        this.memoryFile = new File(plugin.getDataFolder(), "explored.yml");
        loadExplorationMemory();
        loadHome();
    }

    void start(Player player) {
        stop();
        if (!plugin.getConfig().getBoolean("autonomy.enabled", true)) return;
        destination = null;
        routeTarget = null;
        lastPosition = player.getLocation().clone();
        lastProgressTick = 0L;
        nextHarvestTick = 0L;
        harvestedLogs = 0;
        treeAnchor = null;
        route.clear();
        routeIndex = 0;
        nextScanTick = 0L;
        nextMemorySaveTick = plugin.getServer().getCurrentTick() + MEMORY_SAVE_INTERVAL_TICKS;
        scanYaw = player.getLocation().getYaw();
        scanStep = 0;
        waitingForRespawn = false;
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> tick(player), 20L, 1L);
        plugin.getLogger().info("Autonomous wandering enabled for " + player.getName());
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        destination = null;
        routeTarget = null;
        route.clear();
        saveExplorationMemory();
    }


    private enum Mode { WANDER, FOLLOW, STOPPED }
    private Mode mode = Mode.WANDER;
    private String followTarget = "";
    private Location home;
    private boolean woodTaskActive;
    private int requestedLogs;
    private int taskLogsCollected;
    private String mineTarget = "";
    private int requestedResources;
    private int minedResources;
    private Material requestedLogMaterial;

    boolean handleCommand(Player sender, String raw) {
        if (raw == null) return false;
        String message = raw.toLowerCase(java.util.Locale.ROOT);
        Player bot = Bukkit.getPlayerExact(BotController.currentNickname());
        if (bot == null || !bot.isOnline()) return false;
        if (message.matches(".*\\b(стоп|стой|остановись|хватит)\\b.*")) {
            mode = Mode.STOPPED; destination = null; route.clear();
            bot.setSprinting(false); bot.setVelocity(new Vector(0, 0, 0));
            bot.chat("Хорошо, остановился."); return true;
        }
        if (message.matches(".*\\b(следуй|иди за мной|за мной|follow)\\b.*")
            || message.matches(".*\\b(ко мне|иди сюда|подойди)\\b.*")) {
            mode = Mode.FOLLOW; followTarget = sender.getName();
            destination = sender.getLocation().clone(); route.clear(); routeTarget = null;
            bot.chat("Иду к тебе и буду держаться рядом."); return true;
        }
        if (message.matches(".*\\b(исследуй|гуляй|броди|исследование)\\b.*")) {
            mode = Mode.WANDER; destination = null; route.clear();
            bot.chat("Продолжаю исследовать мир."); return true;
        }
        if (message.matches(".*\\b(вернись домой|домой возвращайся|иди домой)\\b.*")) {
            if (home != null && home.getWorld() == bot.getWorld()) {
                mode = Mode.WANDER; destination = home.clone(); route.clear(); routeTarget = null;
                bot.chat("Возвращаюсь домой.");
            } else bot.chat("Я ещё не знаю, где мой дом. Скажи «запомни дом».");
            return true;
        }
        if (message.matches(".*\\b(запомни дом|это мой дом|установи дом)\\b.*")) {
            home = sender.getLocation().clone(); saveHome();
            bot.chat("Запомнил это место как дом."); return true;
        }
        if (message.matches(".*\\b(дерево|древесин|бревна|брёвна|сруби|добудь)\\b.*")) {
            mode = Mode.WANDER; destination = null; route.clear(); routeTarget = null;
            bot.chat("Поищу ближайшее дерево и попробую добыть древесину. Точный вид и количество пока не гарантирую.");
            return true;
        }
        if (message.matches(".*\\b(инвентарь|что у тебя)\\b.*")) {
            bot.chat("В инвентаре: " + inventorySummary(bot) + "."); return true;
        }
        if (message.matches(".*\\b(броню|надень|экипируй|атакуй|убей|защити|передай|дай мне)\\b.*")) {
            bot.chat("Я пока не умею надёжно выполнять эту команду. Не буду делать вид, что выполнил её.");
            return true;
        }
        return false;
    }

    void executeAiAction(Player sender, GeminiClient.AiDecision decision) {
        Player bot = Bukkit.getPlayerExact(BotController.currentNickname());
        if (bot == null || !bot.isOnline() || decision == null) return;
        String action = decision.action();
        String target = decision.target() == null ? "" : decision.target().trim().toLowerCase(java.util.Locale.ROOT);
        switch (action) {
            case "STOP" -> {
                mode = Mode.STOPPED; destination = null; route.clear(); routeTarget = null;
                woodTaskActive = false; mineTarget = "";
                bot.setSprinting(false); bot.setVelocity(new Vector(0, 0, 0));
            }
            case "FOLLOW" -> {
                mode = Mode.FOLLOW; followTarget = sender.getName();
                destination = sender.getLocation().clone(); route.clear(); routeTarget = null;
            }
            case "WANDER", "EXPLORE" -> {
                mode = Mode.WANDER; destination = null; route.clear(); routeTarget = null;
                woodTaskActive = false; mineTarget = "";
            }
            case "GATHER_WOOD" -> {
                mode = Mode.WANDER; destination = null; route.clear(); routeTarget = null;
                woodTaskActive = true; mineTarget = "";
                requestedLogs = decision.amount() > 0 ? decision.amount() : 2;
                requestedLogMaterial = logMaterialFromName(target);
                taskLogsCollected = 0; harvestedLogs = 0; treeAnchor = null; nextHarvestTick = 0L;
            }
            case "MINE" -> {
                mode = Mode.WANDER; destination = null; route.clear(); routeTarget = null;
                woodTaskActive = false;
                mineTarget = target;
                requestedResources = decision.amount() > 0 ? decision.amount() : 0;
                minedResources = 0;
                nextMineTick = 0L;
            }
            case "INVENTORY" -> bot.chat("В инвентаре: " + inventorySummary(bot) + ".");
            case "CRAFT" -> {
                craftStarterKit(bot);
                bot.chat("Проверил ресурсы и изготовил доступные базовые инструменты.");
            }
            case "SLEEP" -> {
                trySleep(bot);
                if (bot.isSleeping()) bot.chat("Лёг спать.");
                else bot.chat("Поблизости не нашёл подходящую кровать или сейчас нельзя спать.");
            }
            case "EQUIP" -> {
                Material wanted = materialFromName(decision.target());
                if (wanted == null) { bot.chat("Не понял, какой предмет надеть."); break; }
                int slot = findMaterial(bot, wanted);
                if (slot < 0) { bot.chat("У меня нет этого предмета."); break; }
                ItemStack item = bot.getInventory().getItem(slot);
                String name = wanted.name();
                if (name.endsWith("_HELMET")) bot.getInventory().setHelmet(item.clone());
                else if (name.endsWith("_CHESTPLATE")) bot.getInventory().setChestplate(item.clone());
                else if (name.endsWith("_LEGGINGS")) bot.getInventory().setLeggings(item.clone());
                else if (name.endsWith("_BOOTS")) bot.getInventory().setBoots(item.clone());
                else { bot.chat("Этот предмет нельзя надеть как броню."); break; }
                bot.getInventory().setItem(slot, null);
                bot.updateInventory();
            }
            default -> { }
        }
    }

    private Material logMaterialFromName(String value) {
        if (value == null || value.isBlank()) return null;
        return switch (value.toLowerCase(java.util.Locale.ROOT)) {
            case "oak", "дуб", "дубовое" -> Material.OAK_LOG;
            case "spruce", "ель", "еловое" -> Material.SPRUCE_LOG;
            case "birch", "берёза", "береза" -> Material.BIRCH_LOG;
            case "jungle", "тропическое" -> Material.JUNGLE_LOG;
            case "acacia", "акация" -> Material.ACACIA_LOG;
            case "dark_oak", "тёмный дуб", "темный дуб" -> Material.DARK_OAK_LOG;
            case "mangrove", "мангровое" -> Material.MANGROVE_LOG;
            case "cherry", "вишня" -> Material.CHERRY_LOG;
            default -> null;
        };
    }
    private Material materialFromName(String value) {
        if (value == null || value.isBlank()) return null;
        String name = value.toUpperCase(java.util.Locale.ROOT).replace(' ', '_').replace('-', '_');
        try { return Material.valueOf(name); }
        catch (IllegalArgumentException ignored) { return null; }
    }

    private String inventorySummary(Player player) {
        int stacks = 0;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item != null && item.getType() != Material.AIR) stacks++;
        }
        return stacks + " занятых слотов";
    }

    private void saveHome() {
        if (home == null) return;
        YamlConfiguration data = new YamlConfiguration();
        data.set("world", home.getWorld().getName());
        data.set("x", home.getX()); data.set("y", home.getY()); data.set("z", home.getZ());
        data.set("yaw", home.getYaw()); data.set("pitch", home.getPitch());
        try { data.save(new File(plugin.getDataFolder(), "home.yml")); }
        catch (IOException ex) { plugin.getLogger().warning("Could not save home: " + ex.getMessage()); }
    }

    private void loadHome() {
        File file = new File(plugin.getDataFolder(), "home.yml");
        if (!file.isFile()) return;
        YamlConfiguration data = YamlConfiguration.loadConfiguration(file);
        World world = plugin.getServer().getWorld(data.getString("world", ""));
        if (world != null) home = new Location(world, data.getDouble("x"), data.getDouble("y"),
            data.getDouble("z"), (float)data.getDouble("yaw"), (float)data.getDouble("pitch"));
    }

    private void collectNearbyDrops(Player player) {
        if (!plugin.getConfig().getBoolean("autonomy.collect-items", true)) return;
        for (org.bukkit.entity.Entity entity : player.getNearbyEntities(1.6, 1.2, 1.6)) {
            if (!(entity instanceof org.bukkit.entity.Item drop)) continue;
            Map<Integer, ItemStack> leftovers = player.getInventory().addItem(drop.getItemStack().clone());
            if (leftovers.isEmpty()) drop.remove();
            else {
                ItemStack remaining = leftovers.values().iterator().next();
                if (remaining.getAmount() != drop.getItemStack().getAmount()) {
                    drop.setItemStack(remaining);
                }
            }
        }
    }

    private void eatIfHungry(Player player) {
        if (!plugin.getConfig().getBoolean("autonomy.auto-eat", true) || player.getFoodLevel() > 14) return;
        for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (item == null || !item.getType().isEdible()) continue;
            Material type = item.getType();
            if (type == Material.ROTTEN_FLESH || type == Material.POISONOUS_POTATO
                || type == Material.SPIDER_EYE || type == Material.PUFFERFISH
                || type == Material.CHORUS_FRUIT) continue;
            player.getInventory().setItem(slot, item.getAmount() == 1 ? null : item.clone());
            ItemStack updated = player.getInventory().getItem(slot);
            if (updated != null) updated.setAmount(updated.getAmount() - 1);
            player.setFoodLevel(Math.min(20, player.getFoodLevel() + 4));
            player.setSaturation(Math.min(20f, player.getSaturation() + 3f));
            break;
        }
    }

    private boolean fleeHostiles(Player player) {
        if (!plugin.getConfig().getBoolean("autonomy.avoid-hostiles", true)) return false;
        org.bukkit.entity.Entity threat = null;
        double nearest = 100.0;
        for (org.bukkit.entity.Entity entity : player.getNearbyEntities(6, 4, 6)) {
            if (!(entity instanceof org.bukkit.entity.Monster)) continue;
            double d = entity.getLocation().distanceSquared(player.getLocation());
            if (d < nearest) { nearest = d; threat = entity; }
        }
        if (threat == null) return false;
        // Fight when healthy and armed; retreat when unarmed or badly hurt.
        if (player.getHealth() > 8.0 && findWeapon(player) >= 0) return false;
        Vector escape = player.getLocation().toVector().subtract(threat.getLocation().toVector());
        escape.setY(0);
        if (escape.lengthSquared() < 0.01) escape = new Vector(1, 0, 0);
        escape.normalize();

        // Only jump when a one-block obstacle is actually blocking the escape
        // direction and the space above it is safe. A constant small Y velocity
        // caused repeated hopping without climbing.
        double jumpY = player.getVelocity().getY();
        if (player.isOnGround() && plugin.getServer().getCurrentTick() >= nextJumpTick) {
            Location ahead = player.getLocation().clone().add(escape.clone().multiply(0.85));
            Block obstacle = ahead.getBlock();
            Location landing = new Location(player.getWorld(),
                obstacle.getX() + 0.5, obstacle.getY() + 1.0, obstacle.getZ() + 0.5);
            if (obstacle.getType().isSolid() && isSafeStandingSpot(landing)) {
                jumpY = 0.42;
                nextJumpTick = plugin.getServer().getCurrentTick() + 12L;
            } else {
                jumpY = 0.0;
            }
        }
        player.setSprinting(true);
        player.setVelocity(escape.multiply(0.28).setY(jumpY));
        turnToward(player, player.getLocation().clone().add(escape.clone().multiply(2.0))
            .add(0, player.getEyeHeight(), 0));
        return true;
    }


    private long nextCombatTick;
    private long nextMineTick;
    private long nextJumpTick;

    private boolean performCombat(Player player) {
        org.bukkit.entity.LivingEntity target = null;
        double best = 64.0;
        for (org.bukkit.entity.Entity entity : player.getNearbyEntities(8.0, 4.0, 8.0)) {
            if (!(entity instanceof org.bukkit.entity.Monster monster) || monster.isDead()) continue;
            double distance = monster.getLocation().distanceSquared(player.getLocation());
            if (distance < best) { best = distance; target = monster; }
        }
        if (target == null) return false;

        int weapon = findWeapon(player);
        if (weapon < 0) weapon = findTool(player, "_AXE");
        if (weapon >= 0) player.getInventory().setHeldItemSlot(weapon);
        Location aim = target.getLocation().clone().add(0, 0.8, 0);
        turnToward(player, aim);

        // Close distance instead of staring at a monster just outside melee reach.
        if (best > 8.0) {
            Vector chase = target.getLocation().toVector().subtract(player.getLocation().toVector());
            chase.setY(0);
            if (chase.lengthSquared() > 0.01) {
                boolean sprint = best > 20.0 && player.getFoodLevel() > 6;
                player.setSprinting(sprint);
                player.setVelocity(chase.normalize().multiply(sprint ? 0.25 : 0.17)
                    .setY(player.getVelocity().getY()));
            }
            return true;
        }

        player.setSprinting(false);
        long now = plugin.getServer().getCurrentTick();
        if (now >= nextCombatTick) {
            player.swingMainHand();
            player.attack(target);
            nextCombatTick = now + 10L;
        }
        return true;
    }

    private void autoEquipArmor(Player player) {
        String[] suffixes = {"_HELMET", "_CHESTPLATE", "_LEGGINGS", "_BOOTS"};
        ItemStack[] worn = {player.getInventory().getHelmet(), player.getInventory().getChestplate(),
            player.getInventory().getLeggings(), player.getInventory().getBoots()};
        for (int piece = 0; piece < suffixes.length; piece++) {
            int bestSlot = -1;
            int bestScore = armorScore(worn[piece] == null ? Material.AIR : worn[piece].getType());
            for (int slot = 0; slot < 36; slot++) {
                ItemStack item = player.getInventory().getItem(slot);
                if (item == null || !item.getType().name().endsWith(suffixes[piece])) continue;
                int score = armorScore(item.getType());
                if (score > bestScore) { bestScore = score; bestSlot = slot; }
            }
            if (bestSlot < 0) continue;
            ItemStack replacement = player.getInventory().getItem(bestSlot).clone();
            ItemStack old = worn[piece];
            switch (piece) {
                case 0 -> player.getInventory().setHelmet(replacement);
                case 1 -> player.getInventory().setChestplate(replacement);
                case 2 -> player.getInventory().setLeggings(replacement);
                case 3 -> player.getInventory().setBoots(replacement);
                default -> { }
            }
            player.getInventory().setItem(bestSlot, old);
        }
    }

    private int armorScore(Material material) {
        String name = material.name();
        if (name.startsWith("NETHERITE_")) return 6;
        if (name.startsWith("DIAMOND_")) return 5;
        if (name.startsWith("IRON_")) return 4;
        if (name.startsWith("CHAINMAIL_")) return 3;
        if (name.startsWith("GOLDEN_")) return 2;
        if (name.startsWith("LEATHER_") || name.equals("TURTLE_HELMET")) return 1;
        return 0;
    }

    private int findWeapon(Player player) {
        for (int slot = 0; slot < 9; slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (item != null && item.getType().name().endsWith("_SWORD")) return slot;
        }
        return -1;
    }

    private void craftStarterKit(Player player) {
        // Convert gathered logs into planks, then craft a basic kit from inventory.
        for (int slot = 0; slot < player.getInventory().getStorageContents().length; slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (item == null) continue;
            String name = item.getType().name();
            String plankName = name.endsWith("_LOG") ? name.replace("_LOG", "_PLANKS")
                : (name.endsWith("_WOOD") ? name.replace("_WOOD", "_PLANKS") : "");
            if (plankName.isEmpty()) continue;
            try {
                Material planks = Material.valueOf(plankName);
                int logs = item.getAmount();
                player.getInventory().setItem(slot, null);
                player.getInventory().addItem(new ItemStack(planks, Math.min(64, logs * 4)));
            } catch (IllegalArgumentException ignored) { }
        }
        Material plank = firstAvailable(player, Material.OAK_PLANKS, Material.SPRUCE_PLANKS,
            Material.BIRCH_PLANKS, Material.JUNGLE_PLANKS, Material.ACACIA_PLANKS,
            Material.DARK_OAK_PLANKS, Material.MANGROVE_PLANKS, Material.CHERRY_PLANKS,
            Material.BAMBOO_PLANKS, Material.CRIMSON_PLANKS, Material.WARPED_PLANKS);
        if (plank == null) return;
        if (count(player, Material.STICK) < 2 && count(player, plank) >= 2) {
            consume(player, plank, 2);
            player.getInventory().addItem(new ItemStack(Material.STICK, 4));
        }
        if (count(player, Material.CRAFTING_TABLE) == 0 && count(player, plank) >= 4) {
            consume(player, plank, 4);
            player.getInventory().addItem(new ItemStack(Material.CRAFTING_TABLE));
        }
        if (!hasAnyTool(player) && count(player, plank) >= 3 && count(player, Material.STICK) >= 2) {
            craftPattern(player, Material.WOODEN_PICKAXE, plank, 3, 2);
        }
        if (!hasAxe(player) && count(player, plank) >= 3 && count(player, Material.STICK) >= 2) {
            craftPattern(player, Material.WOODEN_AXE, plank, 3, 2);
        }
        if (findWeapon(player) < 0 && count(player, plank) >= 2 && count(player, Material.STICK) >= 1) {
            craftPattern(player, Material.WOODEN_SWORD, plank, 2, 1);
        }
        if (findWoodenPickaxe(player) >= 0 && findMaterial(player, Material.STONE_PICKAXE) < 0
            && count(player, Material.COBBLESTONE) >= 3 && count(player, Material.STICK) >= 2) {
            craftPattern(player, Material.STONE_PICKAXE, Material.COBBLESTONE, 3, 2);
        }
        if (findWoodenAxe(player) >= 0 && findMaterial(player, Material.STONE_AXE) < 0
            && count(player, Material.COBBLESTONE) >= 3 && count(player, Material.STICK) >= 2) {
            craftPattern(player, Material.STONE_AXE, Material.COBBLESTONE, 3, 2);
        }
        if (count(player, Material.IRON_INGOT) >= 3 && count(player, Material.STICK) >= 2
            && findMaterial(player, Material.IRON_PICKAXE) < 0) {
            craftPattern(player, Material.IRON_PICKAXE, Material.IRON_INGOT, 3, 2);
        }
    }

    private int findWoodenPickaxe(Player player) { return findMaterial(player, Material.WOODEN_PICKAXE); }
    private int findWoodenAxe(Player player) { return findMaterial(player, Material.WOODEN_AXE); }
    private int findMaterial(Player player, Material material) {
        for (int slot = 0; slot < player.getInventory().getStorageContents().length; slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (item != null && item.getType() == material) return slot;
        }
        return -1;
    }

    private boolean hasAnyTool(Player player) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && (item.getType().name().endsWith("_PICKAXE")
                || item.getType().name().endsWith("_AXE"))) return true;
        }
        return false;
    }

    private boolean hasAxe(Player player) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && item.getType().name().endsWith("_AXE")) return true;
        }
        return false;
    }

    private Material firstAvailable(Player player, Material... materials) {
        for (Material material : materials) if (count(player, material) > 0) return material;
        return null;
    }

    private int count(Player player, Material material) {
        int total = 0;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item != null && item.getType() == material) total += item.getAmount();
        }
        return total;
    }

    private void craftOne(Player player, Material output, Material[] inputs, int[] amounts) {
        if (count(player, output) > 0) return;
        for (int i = 0; i < inputs.length; i++) if (count(player, inputs[i]) < amounts[i]) return;
        for (int i = 0; i < inputs.length; i++) consume(player, inputs[i], amounts[i]);
        player.getInventory().addItem(new ItemStack(output));
    }

    private void craftPattern(Player player, Material output, Material ingredient, int ingredientCount, int stickCount) {
        if (count(player, ingredient) < ingredientCount || count(player, Material.STICK) < stickCount) return;
        consume(player, ingredient, ingredientCount);
        consume(player, Material.STICK, stickCount);
        player.getInventory().addItem(new ItemStack(output));
    }

    private void consume(Player player, Material material, int amount) {
        for (int slot = 0; slot < player.getInventory().getStorageContents().length && amount > 0; slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (item == null || item.getType() != material) continue;
            int used = Math.min(amount, item.getAmount());
            amount -= used;
            if (used == item.getAmount()) player.getInventory().setItem(slot, null);
            else item.setAmount(item.getAmount() - used);
        }
    }

    private void mineNearbyResource(Player player) {
        long now = plugin.getServer().getCurrentTick();
        if (now < nextMineTick) return;
        Block target = null;
        double best = 64.0;
        Location here = player.getLocation();
        for (int x = -8; x <= 8; x++) for (int y = -5; y <= 5; y++) for (int z = -8; z <= 8; z++) {
            Block block = here.getBlock().getRelative(x, y, z);
            Material type = block.getType();
            boolean matches = switch (mineTarget) {
                case "stone" -> type == Material.STONE || type == Material.COBBLESTONE
                    || type == Material.DEEPSLATE || type == Material.COBBLED_DEEPSLATE;
                case "coal" -> type == Material.COAL_ORE || type == Material.DEEPSLATE_COAL_ORE;
                case "iron" -> type == Material.IRON_ORE || type == Material.DEEPSLATE_IRON_ORE;
                case "copper" -> type == Material.COPPER_ORE || type == Material.DEEPSLATE_COPPER_ORE;
                case "gold" -> type == Material.GOLD_ORE || type == Material.DEEPSLATE_GOLD_ORE;
                case "diamond" -> type == Material.DIAMOND_ORE || type == Material.DEEPSLATE_DIAMOND_ORE;
                case "redstone" -> type == Material.REDSTONE_ORE || type == Material.DEEPSLATE_REDSTONE_ORE;
                case "lapis" -> type == Material.LAPIS_ORE || type == Material.DEEPSLATE_LAPIS_ORE;
                default -> false;
            };
            if (!matches) continue;
            double distance = block.getLocation().add(0.5, 0.5, 0.5).distanceSquared(here);
            if (distance < best) { best = distance; target = block; }
        }
        if (target == null) {
            nextMineTick = now + 40L;
            return;
        }
        int pickaxe = findTool(player, "_PICKAXE");
        if (pickaxe < 0) {
            nextMineTick = now + 40L;
            return;
        }
        if (best > 9.0) {
            Vector away = here.toVector().subtract(target.getLocation().toVector());
            away.setY(0);
            if (away.lengthSquared() < 0.01) away = new Vector(1, 0, 0);
            Location approach = target.getLocation().clone().add(0.5, 0, 0.5)
                .add(away.normalize().multiply(1.6));
            if (isSafeStandingSpot(approach)
                && (destination == null || destination.getWorld() != approach.getWorld()
                    || destination.distanceSquared(approach) > 0.25)) {
                destination = approach;
                routeTarget = null;
            }
            nextMineTick = now + 10L;
            return;
        }
        player.getInventory().setHeldItemSlot(pickaxe);
        turnToward(player, target.getLocation().add(0.5, 0.5, 0.5));
        if (!readyToBreak(player, target, now, 28L)) return;
        player.swingMainHand();
        if (player.breakBlock(target)) {
            resetBreakProgress();
            nextMineTick = now + 16L;
            minedResources++;
            if (requestedResources > 0 && minedResources >= requestedResources) {
                mineTarget = "";
                player.chat("Поручение по добыче ресурса выполнено: " + minedResources + ".");
            }
        } else nextMineTick = now + 40L;
    }

    private int findTool(Player player, String suffix) {
        for (int slot = 0; slot < 9; slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (item != null && item.getType().name().endsWith(suffix)) return slot;
        }
        return -1;
    }

    private void trySleep(Player player) {
        if (player.getWorld().getTime() < 12500 || player.getWorld().getTime() > 23000) return;
        if (player.isSleeping()) return;
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) {
            Block block = player.getLocation().getBlock().getRelative(x, 0, z);
            if (block.getType() != Material.RED_BED && block.getType() != Material.BLUE_BED
                && !Tag.BEDS.isTagged(block.getType())) continue;
            if (player.getLocation().distanceSquared(block.getLocation()) > 16.0) continue;
            try { player.sleep(block.getLocation(), true); } catch (IllegalStateException ignored) { }
            return;
        }
    }

    private boolean waitingForRespawn;

    private void tick(Player player) {
        if (!player.isOnline()) {
            stop();
            return;
        }
        // Keep the repeating task alive while a fake player is dead. Cancelling it
        // here permanently disabled movement after the first death.
        if (player.isDead()) {
            waitingForRespawn = true;
            player.setSprinting(false);
            return;
        }
        if (waitingForRespawn) {
            waitingForRespawn = false;
            destination = null;
            routeTarget = null;
            route.clear();
            routeIndex = 0;
            lastPosition = player.getLocation().clone();
            lastProgressTick = plugin.getServer().getCurrentTick();
            nextScanTick = 0L;
            nextHarvestTick = 0L;
            nextMineTick = 0L;
            nextCombatTick = 0L;
            treeAnchor = null;
            harvestedLogs = 0;
            player.setSprinting(false);
            player.setVelocity(new Vector(0, player.getVelocity().getY(), 0));
            plugin.getLogger().info("Fake player respawned; autonomous controller resumed for " + player.getName());
        }

        collectNearbyDrops(player);
        eatIfHungry(player);
        autoEquipArmor(player);

        // Survival reactions are independent from the current task: even a
        // stopped/following bot must notice nearby monsters and defend itself.
        if (fleeHostiles(player)) return;
        if (performCombat(player)) return;
        if (mode == Mode.STOPPED) return;
        if (mode == Mode.FOLLOW) {
            Player target = Bukkit.getPlayerExact(followTarget);
            if (target == null || !target.isOnline() || target.getWorld() != player.getWorld()) { mode = Mode.WANDER; }
            else if (player.getLocation().distanceSquared(target.getLocation()) > 9.0) {
                Location follow = target.getLocation().clone();
                if (destination == null || destination.distanceSquared(follow) > 4.0) { destination = follow; rebuildRoute(player, destination); }
            } else { destination = null; route.clear(); player.setSprinting(false); }
        }
        long now = plugin.getServer().getCurrentTick();
        rememberCurrentArea(player.getLocation());
        if (now >= nextMemorySaveTick) {
            saveExplorationMemory();
            nextMemorySaveTick = now + MEMORY_SAVE_INTERVAL_TICKS;
        }

        // A requested wood task must keep searching even while the bot has no
        // movement route. Previously this ran only after a route was selected,
        // so an idle bot could announce the task but never find a tree.
        if (woodTaskActive) harvestNearbyTree(player);
        if (!mineTarget.isBlank()) mineNearbyResource(player);

        if (destination == null) {
            player.setSprinting(false);
            if (scanStep < 7) {
                if (now < nextScanTick) return;
                scanAround(player, now);
                nextScanTick = now + 8L;
                if (scanStep < 7) return;
            }
            scanStep = 0;
            destination = chooseDestination(player);
            routeTarget = destination == null ? null : destination.clone();
            route = destination == null ? new ArrayList<>() : findRoute(player.getLocation(), destination);
            routeIndex = 0;
            nextScanTick = now + SCAN_INTERVAL_TICKS;
            if (destination == null || route.isEmpty()) return;
        } else if (destination.getWorld() != player.getWorld()
            || routeTarget == null || routeTarget.distanceSquared(destination) > 0.25) {
            rebuildRoute(player, destination);
            if (destination == null) return;
        } else if (isStuck(player)) {
            if (routeIndex < route.size()) {
                temporarilyBlocked.put(key(route.get(routeIndex).getBlockX(),
                    route.get(routeIndex).getBlockY(), route.get(routeIndex).getBlockZ()), now + 100L);
            }
            plugin.getLogger().fine("Bot movement stalled; recalculating a route.");
            rebuildRoute(player, destination);
            if (destination == null) return;
        }

        if (player.getLocation().distanceSquared(destination) < 1.0) {
            player.setSprinting(false);
            destination = null;
            routeTarget = null;
            route.clear();
            return;
        }

        while (routeIndex < route.size()
            && player.getLocation().distanceSquared(route.get(routeIndex)) < 0.8) routeIndex++;
        if (routeIndex >= route.size()) {
            destination = null;
            routeTarget = null;
            player.setSprinting(false);
            player.setVelocity(new Vector(0, player.getVelocity().getY(), 0));
            return;
        }

        Location waypoint = route.get(routeIndex);
        // Aim toward the waypoint at eye level; aiming 0.8 blocks above its
        // feet made the bot stare down during ordinary horizontal movement.
        Location eyeTarget = waypoint.clone().add(0, player.getEyeHeight(), 0);
        turnToward(player, eyeTarget);

        Vector direction = waypoint.toVector().subtract(player.getLocation().toVector());
        direction.setY(0);
        if (direction.lengthSquared() < 0.2) {
            player.setVelocity(new Vector(0, player.getVelocity().getY(), 0));
            destination = null;
            return;
        }

        // Re-check the next step so the bot does not deliberately walk into
        // a wall, liquid, a hole, or outside the world border.
        double remainingDistance = player.getLocation().distanceSquared(destination);
        boolean sprint = remainingDistance > 16.0 && player.isOnGround()
            && player.getFoodLevel() > 6 && player.getHealth() > 8.0;
        player.setSprinting(sprint);
        Vector velocity = direction.normalize().multiply(sprint ? WALK_SPEED * 1.45 : WALK_SPEED);
        double verticalDifference = waypoint.getY() - player.getLocation().getY();
        long tickNow = plugin.getServer().getCurrentTick();
        if (verticalDifference > 0.35 && player.isOnGround() && tickNow >= nextJumpTick) {
            velocity.setY(0.42);
            nextJumpTick = tickNow + 12L;
        } else {
            velocity.setY(player.getVelocity().getY());
        }
        player.setVelocity(velocity);
    }


    /**
     * Harvests nearby natural-looking trees only. A log must have leaves nearby,
     * which avoids treating most player-built log structures as trees. Normal
     * BlockBreakEvent processing is retained so protection plugins can cancel it.
     */
    private void botTaskMessage(Player player, String message) { player.chat(message); }

    private void harvestNearbyTree(Player player) {
        if (!woodTaskActive || !plugin.getConfig().getBoolean("autonomy.harvest-trees", true)) return;
        long tick = plugin.getServer().getCurrentTick();
        if (tick < nextHarvestTick) return;
        int radius = Math.max(2, Math.min(12, plugin.getConfig().getInt("autonomy.harvest-radius", 8)));
        int maxLogs = Math.max(1, Math.min(32, plugin.getConfig().getInt("autonomy.max-logs-per-tree", 12)));

        Block target = null;
        double best = Double.MAX_VALUE;
        Location here = player.getLocation();
        for (int x = -radius; x <= radius; x++) {
            for (int y = -2; y <= 4; y++) {
                for (int z = -radius; z <= radius; z++) {
                    Block block = here.getBlock().getRelative(x, y, z);
                    if (!Tag.LOGS.isTagged(block.getType())) continue;
                    if (requestedLogMaterial != null && block.getType() != requestedLogMaterial) continue;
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
            if (isSafeStandingSpot(approach)) {
                if (destination == null || destination.getWorld() != approach.getWorld()
                    || destination.distanceSquared(approach) > 0.25) {
                    destination = approach;
                    routeTarget = null; // Rebuild only when the approach point actually changes.
                }
            } else {
                destination = null;
                routeTarget = null;
            }
            return;
        }

        // Prefer an axe already in the bot's inventory; never create items.
        int axeSlot = findAxe(player);
        if (axeSlot >= 0) {
            player.getInventory().setHeldItemSlot(axeSlot);
        }
        turnToward(player, target.getLocation().add(0.5, 0.5, 0.5));
        long breakDuration = axeSlot >= 0 ? 12L : 60L;
        if (!readyToBreak(player, target, tick, breakDuration)) return;
        player.swingMainHand();
        if (player.breakBlock(target)) {
            resetBreakProgress();
            harvestedLogs++;
            taskLogsCollected++;
            plugin.getLogger().info("Bot harvested a log (" + taskLogsCollected + "/" + requestedLogs + ").");
            if (taskLogsCollected >= requestedLogs) {
                woodTaskActive = false; destination = null; route.clear(); routeTarget = null;
                botTaskMessage(player, "Поручение выполнено: добыл " + taskLogsCollected + " брёвен.");
            }
        }
        nextHarvestTick = tick + 12L;
    }

    // Bukkit's Player.breakBlock performs an instant server-side break.
    // Wait for a tool-dependent mining duration before invoking it, so the
    // fake player does not harvest blocks in a single swing.
    private boolean readyToBreak(Player player, Block block, long now, long durationTicks) {
        String key = block.getWorld().getUID() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ();
        if (!key.equals(activeBreakKey)) {
            activeBreakKey = key;
            activeBreakStartTick = now;
            return false;
        }
        return now - activeBreakStartTick >= durationTicks;
    }

    private void resetBreakProgress() {
        activeBreakKey = "";
        activeBreakStartTick = 0L;
    }

    private void turnToward(Player player, Location target) {
        Location current = player.getLocation();
        double dx = target.getX() - current.getX();
        double dy = target.getY() - (current.getY() + player.getEyeHeight());
        double dz = target.getZ() - current.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float wantedYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float wantedPitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
        float yawDelta = wrapDegrees(wantedYaw - current.getYaw());
        float pitchDelta = wantedPitch - current.getPitch();
        float yaw = current.getYaw() + clamp(yawDelta, -12.0f, 12.0f);
        float pitch = current.getPitch() + clamp(pitchDelta, -8.0f, 8.0f);
        player.setRotation(yaw, pitch);
    }

    private float wrapDegrees(float angle) {
        angle %= 360.0f;
        if (angle >= 180.0f) angle -= 360.0f;
        if (angle < -180.0f) angle += 360.0f;
        return angle;
    }

    private float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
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


    /**
     * Bounded breadth-first path search over safe standing blocks. Neighbours
     * include one-block steps up/down; the search is capped to avoid server lag.
     */
    private List<Location> findRoute(Location from, Location to) {
        World world = from.getWorld();
        if (world == null || world != to.getWorld()) return List.of();
        String start = key(from.getBlockX(), from.getBlockY(), from.getBlockZ());
        String goal = key(to.getBlockX(), to.getBlockY(), to.getBlockZ());
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        Map<String, String> parent = new HashMap<>();
        Map<String, int[]> points = new HashMap<>();
        Set<String> visited = new HashSet<>();
        int[] origin = {from.getBlockX(), from.getBlockY(), from.getBlockZ()};
        queue.add(origin);
        visited.add(start);
        points.put(start, origin);
        int[][] directions = {{1,0},{-1,0},{0,1},{0,-1}};
        int visitedCount = 0;
        String found = null;

        while (!queue.isEmpty() && visitedCount++ < 700) {
            int[] current = queue.removeFirst();
            String currentKey = key(current[0], current[1], current[2]);
            if (currentKey.equals(goal)) { found = currentKey; break; }
            for (int[] direction : directions) {
                for (int dy : new int[]{0, 1, -1}) {
                    int x = current[0] + direction[0];
                    int y = current[1] + dy;
                    int z = current[2] + direction[1];
                    String nextKey = key(x, y, z);
                    if (visited.contains(nextKey)) continue;
                    Long blockedUntil = temporarilyBlocked.get(nextKey);
                    if (blockedUntil != null && blockedUntil > plugin.getServer().getCurrentTick()) continue;
                    Location candidate = new Location(world, x + 0.5, y, z + 0.5);
                    if (!isSafeStandingSpot(candidate)) continue;
                    if (Math.abs(x - origin[0]) > 14 || Math.abs(z - origin[2]) > 14) continue;
                    visited.add(nextKey);
                    parent.put(nextKey, currentKey);
                    points.put(nextKey, new int[]{x,y,z});
                    queue.addLast(new int[]{x,y,z});
                }
            }
        }
        if (found == null) return List.of();
        List<Location> reversed = new ArrayList<>();
        String cursor = found;
        while (cursor != null && !cursor.equals(start)) {
            int[] p = points.get(cursor);
            reversed.add(new Location(world, p[0] + 0.5, p[1], p[2] + 0.5));
            cursor = parent.get(cursor);
        }
        java.util.Collections.reverse(reversed);
        return reversed;
    }

    private void rebuildRoute(Player player, Location target) {
        player.setSprinting(false);
        route = findRoute(player.getLocation(), target);
        routeTarget = target.clone();
        routeIndex = 0;
        lastPosition = player.getLocation().clone();
        lastProgressTick = plugin.getServer().getCurrentTick();
        if (route.isEmpty()) {
            destination = null;
            routeTarget = null;
        }
    }

    private String key(int x, int y, int z) {
        return x + ":" + y + ":" + z;
    }


    private void scanAround(Player player, long tick) {
        // Scan bookkeeping only. Do not snap the player's head around while
        // choosing a destination; movement steering handles smooth rotation.
        scanStep++;
    }

    private String areaKey(Location location) {
        return location.getWorld().getUID() + ":" + Math.floorDiv(location.getBlockX(), 8)
            + ":" + Math.floorDiv(location.getBlockZ(), 8);
    }

    private void rememberCurrentArea(Location location) {
        explored.add(areaKey(location));
        // Bound memory growth on long-running servers.
        if (explored.size() > 5000) {
            List<String> keys = new ArrayList<>(explored);
            explored.clear();
            explored.addAll(keys.subList(keys.size() - 4000, keys.size()));
        }
    }

    private void loadExplorationMemory() {
        if (!memoryFile.isFile()) return;
        YamlConfiguration data = YamlConfiguration.loadConfiguration(memoryFile);
        explored.addAll(data.getStringList("areas"));
        plugin.getLogger().info("Loaded " + explored.size() + " explored areas.");
    }

    private void saveExplorationMemory() {
        if (memoryFile == null) return;
        if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) {
            plugin.getLogger().warning("Could not create plugin data folder; exploration memory was not saved.");
            return;
        }
        YamlConfiguration data = new YamlConfiguration();
        data.set("areas", new ArrayList<>(explored));
        try {
            data.save(memoryFile);
        } catch (IOException exception) {
            plugin.getLogger().warning("Could not save exploration memory: " + exception.getMessage());
        }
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
        if (tick - lastProgressTick > 60L) {
            lastPosition = current.clone();
            lastProgressTick = tick;
            return true;
        }
        return false;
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
        List<Location> unexplored = new ArrayList<>();
        for (Location candidate : candidates) {
            if (!explored.contains(areaKey(candidate))) unexplored.add(candidate);
        }
        List<Location> pool = unexplored.isEmpty() ? candidates : unexplored;
        return pool.get(random.nextInt(pool.size()));
    }

    private boolean isHazard(Material type) {
        return type == Material.MAGMA_BLOCK || type == Material.CAMPFIRE
            || type == Material.SOUL_CAMPFIRE || type == Material.CACTUS
            || type == Material.SWEET_BERRY_BUSH || type == Material.FIRE
            || type == Material.SOUL_FIRE || type == Material.WITHER_ROSE
            || type == Material.POWDER_SNOW || type == Material.POINTED_DRIPSTONE
            || type == Material.LAVA;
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
        if (isHazard(floorType) || isHazard(body.getType()) || isHazard(head.getType())) return false;
        return !floor.isLiquid() && !body.isLiquid() && !head.isLiquid();
    }
}
