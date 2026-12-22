package ai.myfisrt.minecraft;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

final class ChatObserver implements Listener {
    private final JavaPlugin plugin;
    private final BotController bot;
    private final Map<String, ArrayDeque<String>> recentByPlayer = new ConcurrentHashMap<>();

    ChatObserver(JavaPlugin plugin, BotController bot) {
        this.plugin = plugin;
        this.bot = bot;
    }

    @EventHandler
    public void onChat(AsyncChatEvent event) {
        String player = event.getPlayer().getName();
        if (bot.isBot(player)) return;
        String message = PlainTextComponentSerializer.plainText().serialize(event.message());
        ArrayDeque<String> history = recentByPlayer.computeIfAbsent(player, ignored -> new ArrayDeque<>());
        synchronized (history) {
            history.addLast(message.substring(0, Math.min(message.length(), 300)));
            while (history.size() > 12) history.removeFirst();
        }

        String nick = BotController.currentNickname();
        Pattern mention = Pattern.compile("(?i)(?<![A-Za-z0-9_])" + Pattern.quote(nick) + "(?![A-Za-z0-9_])");
        if (mention.matcher(message).find()) {
            plugin.getLogger().info("Chat mention of " + nick + " by " + player + ": " + message);
            // AI response integration will be connected through the authenticated Worker endpoint.
        }
    }
}
