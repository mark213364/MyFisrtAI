package ai.myfisrt.minecraft;

import org.bukkit.plugin.java.JavaPlugin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ControlClient {
    private static final Pattern NICK = Pattern.compile("\"nickname\"\\s*:\\s*\"([A-Za-z0-9_]{3,16})\"");
    private static final Pattern ENABLED = Pattern.compile("\"enabled\"\\s*:\\s*(true|false)");
    private final MyFisrtAIPlugin plugin;
    private final String token;
    private final URI endpoint;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    ControlClient(MyFisrtAIPlugin plugin, String token) {
        this.plugin = plugin;
        this.token = token;
        String base = plugin.getConfig().getString("control-url", "").replaceAll("/+$", "");
        this.endpoint = URI.create(base + "/api/minecraft/agent");
    }

    void poll() {
        try {
            HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(8))
                .header("Authorization", "Bearer " + token).GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IllegalStateException("Control API HTTP " + response.statusCode());
            String body = response.body();
            Matcher nick = NICK.matcher(body);
            Matcher enabled = ENABLED.matcher(body);
            if (!nick.find() || !enabled.find()) throw new IllegalStateException("Invalid control response");
            plugin.applyRemoteState(nick.group(1), Boolean.parseBoolean(enabled.group(1)));
        } catch (Exception e) {
            plugin.getLogger().warning("Control polling failed: " + e.getMessage());
        }
    }

    void report(String status, String message) {
        try {
            String safeStatus = status.replaceAll("[^a-z]", "");
            String body = "{\"status\":\"" + safeStatus + "\",\"nickname\":\"" +
                BotController.currentNickname().replaceAll("[^A-Za-z0-9_]", "") +
                "\",\"message\":\"" + jsonEscape(message) + "\"}";
            HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(8))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            http.send(request, HttpResponse.BodyHandlers.discarding());
        } catch (Exception e) {
            plugin.getLogger().fine("Could not report status: " + e.getMessage());
        }
    }

    private static String jsonEscape(String value) {
        if (value == null) return "";
        String escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", " ").replace("\r", " ");
        return escaped.substring(0, Math.min(escaped.length(), 180));
    }
}
