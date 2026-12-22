import "dotenv/config";
import mineflayer from "@wp2508/mineflayer";
import { pathfinder } from "mineflayer-pathfinder";
import { RelationshipStore } from "./relationships.js";
import { assessRetaliation } from "./policy.js";
import { detectBotMention, PlayerChatContext } from "./chat-context.js";

const required = ["MC_HOST", "MC_USERNAME"];
for (const key of required) {
  if (!process.env[key]) {
    console.error(`Missing required environment variable: ${key}`);
    process.exit(1);
  }
}

const auth = (process.env.MC_AUTH || "offline").trim().toLowerCase();
if (!["offline", "microsoft"].includes(auth)) {
  console.error('MC_AUTH must be either "offline" or "microsoft".');
  process.exit(1);
}
if (auth === "offline") {
  console.warn("OFFLINE AUTH: the server must have online-mode=false. Names are not cryptographically verified; protect the bot name with server-side access controls.");
}

const relationships = new RelationshipStore();
const chatContext = new PlayerChatContext();
const ownerNames = new Set((process.env.BOT_OWNER_NAMES || "").split(",").map(x => x.trim().toLowerCase()).filter(Boolean));
const bot = mineflayer.createBot({
  host: process.env.MC_HOST,
  port: Number(process.env.MC_PORT || 25565),
  username: process.env.MC_USERNAME,
  auth,
  version: process.env.MC_VERSION || "26.3"
});

bot.loadPlugin(pathfinder);

bot.once("spawn", () => {
  console.log(`Connected as ${bot.username}. Autonomous mode: ${process.env.AUTONOMY_ENABLED === "true"}`);
  console.log("Agent is in safe observation mode; no autonomous actions are enabled yet.");
});

bot.on("chat", (username, message) => {
  if (!username || username === bot.username) return;
  const profile = relationships.get(username);
  chatContext.add(username, message);
  const mention = detectBotMention(message, bot.username);
  console.log(`[chat] <${username}> ${message.slice(0, 300)} | trust=${profile.trust} warmth=${profile.warmth} hostility=${profile.hostility}`);
  if (mention.mentioned) {
    const context = chatContext.recent(username, 6);
    console.log(`[mention] ${username} mentioned ${bot.username}; addressed=${mention.addressed}; context=${JSON.stringify(context)}`);
    // The future Gemini decision layer listens to this event. No automatic reply is sent yet.
    bot.emit("addressedChat", { username, message, addressed: mention.addressed, request: mention.text, context });
  }
});

bot.on("playerJoined", player => {
  if (player.username !== bot.username) {
    relationships.get(player.username);
    console.log(`[join] ${player.username}`);
  }
});

bot.on("playerLeft", player => console.log(`[leave] ${player}`));

bot.on("health", () => {
  if (bot.health !== undefined && bot.health <= 6) {
    console.warn("Low health: agent will avoid risky actions until survival logic is implemented.");
  }
});

bot.on("entityHurt", entity => {
  if (entity === bot.entity) {
    console.warn("Agent received damage. Defensive combat remains disabled until safe-zone and attacker attribution are implemented.");
  }
});

bot.on("kicked", reason => console.error("Kicked:", reason));
bot.on("error", error => console.error("Mineflayer error:", error));
bot.on("end", () => console.warn("Disconnected from Minecraft server."));

process.on("SIGINT", () => {
  try { bot.quit("MyFisrtAI shutting down"); } catch {}
  process.exit(0);
});

export { bot, relationships, assessRetaliation, ownerNames, chatContext };
