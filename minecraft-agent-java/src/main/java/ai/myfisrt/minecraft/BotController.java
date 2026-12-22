package ai.myfisrt.minecraft;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.regex.Pattern;

final class BotController {
    private static final Pattern VALID_NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
    private static volatile String nickname = "MyFisrtAI";
    private final JavaPlugin plugin;
    private boolean spawned;

    BotController(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    static String currentNickname() {
        return nickname == null ? "MyFisrtAI" : nickname;
    }

    void start(String requestedName) {
        if (!VALID_NAME.matcher(requestedName).matches()) {
            plugin.reportStatus("error", "Invalid Minecraft nickname received.");
            return;
        }
        if (spawned && nickname.equals(requestedName)) return;
        if (spawned) stop();

        nickname = requestedName;
        plugin.reportStatus("connecting", "");
        // FakePlayerPlus provides server-side player instances. The console executes only this
        // fixed, validated spawn command; the bot itself is never granted OP or admin permissions.
        boolean accepted = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "fp spawn " + nickname);
        if (accepted) {
            spawned = true;
            plugin.reportStatus("online", "");
            plugin.getLogger().info("Spawn request sent for " + nickname);
        } else {
            plugin.reportStatus("error", "FakePlayerPlus did not accept the spawn command.");
        }
    }

    void stop() {
        if (!spawned) return;
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "fp remove " + nickname);
        spawned = false;
        plugin.reportStatus("offline", "");
        plugin.getLogger().info("Remove request sent for " + nickname);
    }

    boolean isBot(String name) {
        return nickname.equalsIgnoreCase(name);
    }
}
