package ai.myfisrt.minecraft;

import org.bukkit.Bukkit;

import java.util.regex.Pattern;

final class BotController {
    private static final Pattern VALID_NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
    private static volatile String nickname = "MyFisrtAI";
    private final MyFisrtAIPlugin plugin;
    private boolean spawnRequested;

    BotController(MyFisrtAIPlugin plugin) {
        this.plugin = plugin;
    }

    static String currentNickname() {
        return nickname == null ? "MyFisrtAI" : nickname;
    }

    void start(String requestedName) {
        if (requestedName == null || !VALID_NAME.matcher(requestedName).matches()) {
            plugin.reportStatus("error", "Invalid Minecraft nickname received.");
            return;
        }
        if (spawnRequested && nickname.equals(requestedName)) return;
        if (spawnRequested) stop();

        nickname = requestedName;
        plugin.reportStatus("connecting", "");
        // Console dispatch is restricted to this fixed command and a validated nickname.
        // The fake player itself is not granted OP or administrative permissions.
        boolean accepted = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "fp spawn " + nickname);
        if (!accepted) {
            spawnRequested = false;
            plugin.reportStatus("error", "FakePlayerPlus rejected the spawn request.");
            return;
        }
        spawnRequested = true;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!spawnRequested) return;
            if (Bukkit.getPlayerExact(nickname) != null) {
                plugin.reportStatus("online", "");
                plugin.getLogger().info("Fake player is online: " + nickname);
                plugin.botLife().start(Bukkit.getPlayerExact(nickname));
            } else {
                plugin.reportStatus("error", "Spawn command was accepted but player is not visible in Bukkit yet.");
                plugin.getLogger().warning("Fake player was not found after spawn request: " + nickname);
            }
        }, 40L);
    }

    void stop() {
        if (plugin.botLife() != null) plugin.botLife().stop();
        if (!spawnRequested) return;
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "fp remove " + nickname);
        spawnRequested = false;
        plugin.reportStatus("offline", "");
        plugin.getLogger().info("Remove request sent for " + nickname);
    }

    boolean isBot(String name) {
        return nickname.equalsIgnoreCase(name);
    }
}
