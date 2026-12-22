package ai.myfisrt.minecraft;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public final class MyFisrtAIPlugin extends JavaPlugin {
    private ControlClient controlClient;
    private BotController botController;
    private ChatObserver chatObserver;
    private GeminiClient geminiClient;
    private BotLifeController botLifeController;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        String token = System.getenv("MINECRAFT_AGENT_TOKEN");
        if (token == null || token.isBlank()) {
            token = getConfig().getString("agent-token", "").trim();
        }
        if (token == null || token.isBlank()) {
            getLogger().severe("MINECRAFT_AGENT_TOKEN is missing. Remote control is disabled.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        controlClient = new ControlClient(this, token);
        geminiClient = new GeminiClient(this, getConfig().getString("gemini-api-key", "").trim());
        botLifeController = new BotLifeController(this);
        botController = new BotController(this);
        chatObserver = new ChatObserver(this, botController);

        getServer().getPluginManager().registerEvents(chatObserver, this);
        getServer().getScheduler().runTaskTimerAsynchronously(
            this, controlClient::poll, 20L, Math.max(20L, getConfig().getLong("poll-seconds", 10) * 20L)
        );
        if (!geminiClient.isConfigured()) getLogger().warning("Gemini API key is missing. Chat replies are disabled until gemini-api-key is configured.");
        getLogger().info("MyFisrtAI Paper bridge enabled. Waiting for Telegram settings.");
    }

    @Override
    public void onDisable() {
        if (botLifeController != null) botLifeController.stop();
        if (controlClient != null) controlClient.report("offline", "");
        if (botController != null) botController.stop();
    }

    public void applyRemoteState(String nickname, boolean enabled) {
        Bukkit.getScheduler().runTask(this, () -> {
            if (enabled) botController.start(nickname);
            else botController.stop();
        });
    }

    public void reportStatus(String status, String message) {
        if (controlClient != null) {
            Bukkit.getScheduler().runTaskAsynchronously(this, () -> controlClient.report(status, message));
        }
    }

    GeminiClient gemini() { return geminiClient; }
    BotLifeController botLife() { return botLifeController; }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.isOp() && !sender.hasPermission("myfisrtai.admin")) {
            sender.sendMessage("Only server console/admin can inspect this plugin.");
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("status")) {
            sender.sendMessage("MyFisrtAI Paper bridge is enabled. Remote control is polled from Cloudflare.");
        } else {
            sender.sendMessage("Usage: /myfisrtai status");
        }
        return true;
    }
}
