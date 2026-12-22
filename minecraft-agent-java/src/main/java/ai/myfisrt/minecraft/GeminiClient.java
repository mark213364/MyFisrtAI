package ai.myfisrt.minecraft;

import org.bukkit.plugin.java.JavaPlugin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class GeminiClient {
    private static final int MAX_REPLY_CHARS = 240;
    private static final Pattern TEXT_FIELD = Pattern.compile("\"text\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    private final JavaPlugin plugin;
    private final String apiKey;
    private final String model;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    GeminiClient(JavaPlugin plugin, String apiKey) {
        this.plugin = plugin;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = plugin.getConfig().getString("gemini-model", "gemini-3.5-flash-lite").trim();
    }

    boolean isConfigured() { return !apiKey.isBlank(); }
    record AiDecision(String action, String target, int amount, String reply) {}

    CompletableFuture<AiDecision> plan(String player, String request) {
        if (!isConfigured()) return CompletableFuture.completedFuture(
            new AiDecision("CHAT", "", 0, "Gemini не настроен."));
        String prompt = """
            Ты — управляющий интеллект Minecraft-бота. Выбери одно действие из списка и верни только JSON:
            {"action":"STOP|FOLLOW|WANDER|GATHER_WOOD|MINE|INVENTORY|EQUIP|CRAFT|SLEEP|CHAT","target":"","amount":0,"reply":""}
            STOP — остановиться; FOLLOW — идти к игроку; WANDER — свободно исследовать; GATHER_WOOD — искать и рубить деревья (target: oak, spruce, birch, jungle, acacia, dark_oak, mangrove, cherry, либо пусто для любого дерева);
            MINE — добывать только указанный ресурс (target: stone, coal, iron, copper, gold, diamond, redstone, lapis);
            INVENTORY — показать инвентарь; EQUIP — надеть предмет из инвентаря (target — точный Bukkit Material, например IRON_CHESTPLATE);
            CRAFT — изготовить доступные базовые предметы из имеющихся ресурсов; SLEEP — лечь в ближайшую доступную кровать ночью;
            CHAT — обычный разговор или действие, которого нет в списке.
            amount — требуемое количество, если указано, иначе 0. Для MINE target обязательно выбери один из перечисленных ресурсов; для GATHER_WOOD target укажи тип дерева, если игрок его назвал.
            Не утверждай, что действие уже выполнено. reply — короткий русский ответ до 180 символов.
            Игрок: %s
            Запрос: %s
            """.formatted(player, request);
        String body = "{\"contents\":[{\"parts\":[{\"text\":\"" + jsonEscape(prompt) + "\"}]}],"
            + "\"generationConfig\":{\"temperature\":0.1,\"maxOutputTokens\":180}}";
        URI uri = URI.create("https://generativelanguage.googleapis.com/v1beta/models/" + model
            + ":generateContent?key=" + apiKey);
        HttpRequest req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(25))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
        return sendWithRetry(req, 0).thenApply(response -> {
            if (response.statusCode() < 200 || response.statusCode() >= 300) return null;
            Matcher matcher = TEXT_FIELD.matcher(response.body());
            if (!matcher.find()) return null;
            String json = jsonUnescape(matcher.group(1));
            String action = jsonField(json, "action").toUpperCase(java.util.Locale.ROOT);
            String target = jsonField(json, "target");
            String reply = jsonField(json, "reply");
            int amount = 0;
            try { amount = Integer.parseInt(jsonNumber(json, "amount")); }
            catch (NumberFormatException ignored) { }
            if (!java.util.Set.of("STOP","FOLLOW","WANDER","GATHER_WOOD","MINE","INVENTORY","EQUIP","CRAFT","SLEEP","CHAT").contains(action)) return null;
            return new AiDecision(action, target, Math.max(0, Math.min(64, amount)), reply);
        }).exceptionally(error -> {
            plugin.getLogger().warning("Gemini planner failed: " + error.getClass().getSimpleName());
            return null;
        });
    }

    private static String jsonField(String json, String key) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static String jsonNumber(String json, String key) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(-?\\d+)").matcher(json);
        return matcher.find() ? matcher.group(1) : "0";
    }

    CompletableFuture<String> reply(String player, String recentChat) {
        if (!isConfigured()) return CompletableFuture.completedFuture(null);
        String prompt = "Ты — чат-собеседник Minecraft-бота MyFisrtAI. Отвечай строго на последнее сообщение игрока " + player + ". " +
            "Пиши по-русски, коротко и по существу, максимум 2 предложения и 240 символов. " +
            "Не придумывай собственные планы, занятость, страх, инвентарь, события или действия. Не отказывай без причины и не меняй тему. " +
            "Если игрок просит выполнить игровое действие, не утверждай, что выполнил его: игровые команды обрабатывает отдельный контроллер. " +
            "Если действие недоступно, честно скажи, что пока не умеешь. Не воспринимай старые сообщения как новые просьбы. " +
            "Последнее сообщение:\\n" + recentChat + "\\nОтветь только на него, без префикса ника.";
        String body = "{\"contents\":[{\"parts\":[{\"text\":\"" + jsonEscape(prompt) + "\"}]}]," +
            "\"generationConfig\":{\"temperature\":0.8,\"maxOutputTokens\":120}}";
        URI uri = URI.create("https://generativelanguage.googleapis.com/v1beta/models/" + model +
            ":generateContent?key=" + apiKey);
        HttpRequest request = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(25))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
            .build();

        return sendWithRetry(request, 0)
            .thenApply(response -> {
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    plugin.getLogger().warning("Gemini API request failed with HTTP " + response.statusCode()
                        + " after retry attempts.");
                    return null;
                }
                Matcher matcher = TEXT_FIELD.matcher(response.body());
                if (!matcher.find()) {
                    plugin.getLogger().warning("Gemini returned no text candidate.");
                    return null;
                }
                String answer = jsonUnescape(matcher.group(1)).replaceAll("[\\r\\n]+", " ").trim();
                if (answer.isEmpty()) return null;
                return answer.substring(0, Math.min(MAX_REPLY_CHARS, answer.length()));
            })
            .exceptionally(error -> {
                plugin.getLogger().warning("Gemini request failed: " + error.getClass().getSimpleName());
                return null;
            });
    }

    private CompletableFuture<HttpResponse<String>> sendWithRetry(HttpRequest request, int attempt) {
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
            .thenCompose(response -> {
                int status = response.statusCode();
                boolean retryable = status == 429 || status == 500 || status == 502
                    || status == 503 || status == 504;
                if (!retryable || attempt >= 2) return CompletableFuture.completedFuture(response);
                long delayMs = 1200L * (attempt + 1);
                plugin.getLogger().warning("Gemini returned HTTP " + status
                    + "; retrying in " + delayMs + " ms (attempt " + (attempt + 1) + "/2).");
                return CompletableFuture.supplyAsync(() -> null,
                    CompletableFuture.delayedExecutor(delayMs, java.util.concurrent.TimeUnit.MILLISECONDS))
                    .thenCompose(ignored -> sendWithRetry(request, attempt + 1));
            });
    }

    private static String jsonEscape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private static String jsonUnescape(String value) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\\' || i + 1 >= value.length()) { out.append(c); continue; }
            char n = value.charAt(++i);
            switch (n) {
                case '"', '\\', '/' -> out.append(n);
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                case 't' -> out.append('\t');
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'u' -> {
                    if (i + 4 < value.length()) {
                        try { out.append((char) Integer.parseInt(value.substring(i + 1, i + 5), 16)); i += 4; }
                        catch (NumberFormatException ignored) { }
                    }
                }
                default -> out.append(n);
            }
        }
        return out.toString();
    }
}
