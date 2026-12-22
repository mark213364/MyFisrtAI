package ai.myfisrt.minecraft;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

final class ChatObserver implements Listener {
    private static final long PLAYER_COOLDOWN_MS = 8_000L;
    private final MyFisrtAIPlugin plugin;
    private final BotController bot;
    private final Map<String, ArrayDeque<String>> recentByPlayer = new ConcurrentHashMap<>();
    private final Map<String, Long> lastReplyByPlayer = new ConcurrentHashMap<>();

    ChatObserver(MyFisrtAIPlugin plugin, BotController bot) {
        this.plugin = plugin;
        this.bot = bot;
    }

    @EventHandler
    public void onChat(AsyncChatEvent event) {
        String player = event.getPlayer().getName();
        if (bot.isBot(player)) return;
        String message = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();
        if (message.isEmpty()) return;

        ArrayDeque<String> history = recentByPlayer.computeIfAbsent(player, ignored -> new ArrayDeque<>());
        synchronized (history) {
            history.addLast(message.substring(0, Math.min(message.length(), 240)));
            while (history.size() > 8) history.removeFirst();
        }

        String nick = BotController.currentNickname();
        Pattern mention = Pattern.compile("(?i)(?<![A-Za-z0-9_])" + Pattern.quote(nick) + "(?![A-Za-z0-9_])");
        if (!mention.matcher(message).find()) return;

        long now = System.currentTimeMillis();
        Long previous = lastReplyByPlayer.putIfAbsent(player, now);
        if (previous != null) {
            if (now - previous < PLAYER_COOLDOWN_MS) return;
            lastReplyByPlayer.put(player, now);
        }

        // Handle supported game commands first on the server thread. Do not ask
        // Gemini to improvise an answer to a command the controller can execute.
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player sender = Bukkit.getPlayerExact(player);
            if (sender == null || !sender.isOnline()) return;
            if (plugin.botLife().handleCommand(sender, message)) return;

            String context = "Игрок " + player + " попросил: " + message;
            plugin.getLogger().info("Sending Minecraft task to Gemini planner from " + player);
            plugin.gemini().plan(player, context).thenAccept(decision -> {
                if (decision == null) return;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    Player senderNow = Bukkit.getPlayerExact(player);
                    Player fakePlayer = Bukkit.getPlayerExact(BotController.currentNickname());
                    if (senderNow == null || fakePlayer == null || !fakePlayer.isOnline()) return;
                    plugin.botLife().executeAiAction(senderNow, decision);
                    String safeAnswer = decision.reply().replace("\\", "\\\\")
                        .replace("\"", "\\\"").replace("\\n", " ").replace("\\r", " ").trim();
                    if (safeAnswer.isEmpty()) return;
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                        "fp chat \"" + safeAnswer + "\" " + fakePlayer.getName());
                });
            });
        });
    }
}
