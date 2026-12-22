# MyFisrtAI Paper plugin (Java 25 / Paper 26.3)

This replaces the separate Node.js process with a Java plugin installed on the Paper server.

## Important player model

The plugin uses **FakePlayerPlus** to create a server-side fake player which Paper and server plugins treat as a player. It is not a separately authenticated Minecraft client account and does not provide Microsoft account authentication. If a real online authenticated account is mandatory, a standalone client process is still required.

FakePlayerPlus supports Paper 26.3 and exposes player-like behavior and commands. Install its JAR first:
https://modrinth.com/project/fakeplayerplus

## Install

1. Install FakePlayerPlus for Paper 26.3 in the server's `plugins/` directory.
2. Install the MyFisrtAI plugin JAR from the GitHub Actions build artifact in the same directory.
3. Set the Cloudflare Worker secret `MINECRAFT_AGENT_TOKEN` to a new secret value. On MCServerHost, if environment variables are unavailable, open `plugins/MyFisrtAI/config.yml` and paste the same value into `agent-token`. The plugin checks the environment variable first, then this config value.
4. Keep `config.yml` private and never commit or share the token. Anyone with file access can read it.
5. Restart the server.

The plugin polls `/api/minecraft/agent` every 10 seconds, spawns/removes the configured player with FakePlayerPlus, and reports status. It never grants OP to the fake player. Console dispatch is restricted to fixed, validated FakePlayerPlus spawn/remove commands; there is no arbitrary command bridge.

## Telegram

Use:
- `/minecraft nick MyFisrtAI`
- `/minecraft start`
- `/minecraft stop`
- `/minecraft status`

## Current scope

Implemented in this first Java bridge:
- authenticated Worker polling and status reporting;
- owner-only Telegram commands remain enforced by the Worker;
- FakePlayerPlus spawn/remove lifecycle;
- bounded per-player chat context and nickname mention detection.

Not yet implemented:
- Gemini response generation and natural-language actions;
- movement/pathfinding policy;
- persistent player relationship memory;
- plugin command/feature discovery.

Do not give FakePlayerPlus administrative permissions to regular users. The AI action layer must use a strict allowlist and respect WorldGuard and normal player permissions.
