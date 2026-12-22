const DENIED_COMMANDS = new Set([
  "op", "deop", "stop", "reload", "restart", "lp", "luckperms",
  "worldedit", "we", "worldguard", "rg", "region", "minecraft:op"
]);

export function canUsePublicChatCommand(rawCommand) {
  const command = String(rawCommand || "").trim().replace(/^\//, "").split(/\s+/)[0].toLowerCase();
  if (!command) return false;
  return !DENIED_COMMANDS.has(command);
}

export function assessRetaliation({ attackedByBot, repeatedAttacks, inSafeZone, targetIsOwner }) {
  // MVP safety: defensive response only to a confirmed, repeated direct attack.
  // Never initiate combat based only on sentiment, insults, rumors, or relationship score.
  if (inSafeZone || targetIsOwner || !attackedByBot || repeatedAttacks < 2) return "disengage";
  return "defend";
}
