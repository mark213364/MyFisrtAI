const MAX_CONTEXT_MESSAGES = 12;
const MAX_MESSAGE_LENGTH = 300;

function escapeRegExp(value) {
  return String(value).replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

export function normalizeMinecraftText(value) {
  return String(value ?? "")
    .normalize("NFKC")
    .replace(/[\u200B-\u200D\uFEFF]/g, "")
    .toLocaleLowerCase("en-US");
}

export function detectBotMention(message, botNickname) {
  const text = normalizeMinecraftText(message);
  const nickname = String(botNickname ?? "").trim();
  if (!nickname) return { mentioned: false, addressed: false, text: String(message ?? "") };

  const escaped = escapeRegExp(normalizeMinecraftText(nickname));
  // Minecraft nicknames are ASCII letters, digits and underscore. Require token boundaries
  // so "MyFisrtAI2" does not accidentally trigger a mention of "MyFisrtAI".
  const matcher = new RegExp(`(^|[^a-z0-9_])(${escaped})(?=$|[^a-z0-9_])`, "i");
  const match = matcher.exec(text);
  if (!match) return { mentioned: false, addressed: false, text: String(message ?? "") };

  const before = text.slice(0, match.index).trim();
  const after = text.slice(match.index + match[0].length).trim();
  const addressed = !before || /^(эй|ей|слушай|привет|хей|hey|hi|yo)[,!?.:;\\s]*$/i.test(before);
  const cleanedBefore = addressed ? "" : before;
  const remainder = [cleanedBefore, after].filter(Boolean).join(" ").replace(/^[,!?;:\\s]+|[,!?;:\\s]+$/g, "").slice(0, MAX_MESSAGE_LENGTH);
  return { mentioned: true, addressed, text: remainder || String(message ?? "").slice(0, MAX_MESSAGE_LENGTH) };
}

export class PlayerChatContext {
  constructor(limit = MAX_CONTEXT_MESSAGES) {
    this.limit = limit;
    this.messages = new Map();
  }

  add(username, message, timestamp = Date.now()) {
    const key = String(username ?? "").toLowerCase();
    if (!key) return;
    const history = this.messages.get(key) ?? [];
    history.push({ username: String(username), message: String(message).slice(0, MAX_MESSAGE_LENGTH), timestamp });
    if (history.length > this.limit) history.splice(0, history.length - this.limit);
    this.messages.set(key, history);
  }

  recent(username, count = 6) {
    return (this.messages.get(String(username ?? "").toLowerCase()) ?? []).slice(-count);
  }
}
