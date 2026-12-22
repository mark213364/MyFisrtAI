# MyFisrtAI Bridge (Paper 26.3)

This optional Paper plugin supervises the separate Node.js Mineflayer agent. The agent connects as its own Minecraft account; the Paper plugin does not grant it OP, permissions, console access, WorldEdit, WorldGuard bypass, or administrative commands.

## Build

Requires JDK 25 and internet access for Gradle dependency resolution.

```bash
gradle build
```

The plugin JAR is created in `build/libs/`.

## Install on MCServerHost

1. Upload `MyFisrtAI-Bridge-0.1.0.jar` into `plugins/`.
2. Start the server once so the plugin creates `plugins/MyFisrtAI-Bridge/config.yml`.
3. Upload the contents of the repository's `minecraft-agent/` folder into `plugins/MyFisrtAI-Bridge/agent/`.
4. Install Node.js dependencies in that agent directory (`npm install`) using an environment where Node.js and outbound TCP are permitted.
5. Configure the agent's `.env` file. Do not send Microsoft credentials or bot secrets to anyone; use Mineflayer's Microsoft device authentication flow.
6. Confirm with MCServerHost that the server container permits child processes and outbound TCP connections. The plugin cannot bypass hosting restrictions.
7. Only after confirming Node.js works, set `agent.enabled: true` in the plugin config and restart.

The default is deliberately `false`: installing the plugin alone will not launch anything.

## Safety and limitations

- The executable is passed directly to `ProcessBuilder`; no shell or chat-controlled command is executed.
- Working directory and entrypoint are server-owner configuration only.
- Process output is forwarded to the Paper console.
- Crashed processes are restarted after a delay when enabled.
- The process is stopped when the plugin disables.
- CPU/RAM limits are still imposed by the hosting container.
- The bridge does not yet expose server events or privileged APIs to the Mineflayer agent.
