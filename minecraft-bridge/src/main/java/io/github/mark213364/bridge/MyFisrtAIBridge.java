package io.github.mark213364.bridge;

import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class MyFisrtAIBridge extends JavaPlugin {
    private final Object processLock = new Object();
    private volatile Process agentProcess;
    private volatile long nextRestartAtMillis;
    private BukkitTask monitorTask;
    private volatile boolean shuttingDown;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!getConfig().getBoolean("agent.enabled", false)) {
            getLogger().info("Node.js agent supervisor is disabled. Set agent.enabled=true after uploading and testing the agent.");
            return;
        }

        startAgent();
        monitorTask = getServer().getScheduler().runTaskTimerAsynchronously(
                this, this::monitorAgent, 40L, 40L
        );
    }

    private void monitorAgent() {
        if (shuttingDown || !getConfig().getBoolean("agent.enabled", false)) return;
        Process current = agentProcess;
        if (current != null && current.isAlive()) return;

        if (!getConfig().getBoolean("agent.restart.enabled", true)) return;
        if (System.currentTimeMillis() < nextRestartAtMillis) return;

        getLogger().warning("Node.js agent is not running; attempting a controlled restart.");
        startAgent();
    }

    private void startAgent() {
        synchronized (processLock) {
            if (shuttingDown) return;
            if (agentProcess != null && agentProcess.isAlive()) return;

            String executable = getConfig().getString("agent.executable", "node");
            String entrypoint = getConfig().getString("agent.entrypoint", "src/index.js");
            String workingDirectory = getConfig().getString(
                    "agent.working-directory", "plugins/MyFisrtAI-Bridge/agent"
            );

            if (executable == null || executable.isBlank()
                    || entrypoint == null || entrypoint.isBlank()
                    || workingDirectory == null || workingDirectory.isBlank()) {
                getLogger().severe("Invalid agent configuration. Check executable, entrypoint and working-directory.");
                return;
            }

            Path directory = Path.of(workingDirectory);
            if (!directory.isAbsolute()) directory = getServer().getWorldContainer().toPath().resolve(workingDirectory);
            directory = directory.normalize();
            Path script = directory.resolve(entrypoint).normalize();
            if (!script.startsWith(directory)) {
                getLogger().severe("Agent entrypoint must stay inside the configured working directory.");
                return;
            }

            if (!Files.isDirectory(directory) || !Files.isRegularFile(script)) {
                getLogger().severe("Agent files not found. Expected working directory " + directory
                        + " and entrypoint " + script + ". Upload the minecraft-agent folder first.");
                nextRestartAtMillis = System.currentTimeMillis() + restartDelayMillis();
                return;
            }

            try {
                ProcessBuilder builder = new ProcessBuilder(List.of(executable, entrypoint));
                builder.directory(directory.toFile());
                builder.redirectErrorStream(false);
                builder.environment().put("MYFIRSTAI_BRIDGE", "paper");
                Process started = builder.start();
                agentProcess = started;
                nextRestartAtMillis = System.currentTimeMillis() + restartDelayMillis();
                getLogger().info("Started MyFisrtAI Node.js agent (pid " + started.pid() + ").");
                pipeOutput(started.getInputStream(), "[agent]");
                pipeOutput(started.getErrorStream(), "[agent:err]");
            } catch (IOException exception) {
                agentProcess = null;
                nextRestartAtMillis = System.currentTimeMillis() + restartDelayMillis();
                getLogger().severe("Could not start Node.js. Check that Node.js is installed and executable: "
                        + exception.getMessage());
            }
        }
    }

    private long restartDelayMillis() {
        int seconds = Math.max(5, getConfig().getInt("agent.restart.delay-seconds", 15));
        return TimeUnit.SECONDS.toMillis(seconds);
    }

    private void pipeOutput(java.io.InputStream stream, String prefix) {
        Thread.ofVirtual().name("myfirstai-agent-log-" + prefix).start(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    getLogger().info(prefix + " " + line);
                }
            } catch (IOException exception) {
                if (!shuttingDown) getLogger().warning(prefix + " log stream closed: " + exception.getMessage());
            }
        });
    }

    @Override
    public void onDisable() {
        shuttingDown = true;
        if (monitorTask != null) monitorTask.cancel();
        stopAgent();
    }

    private void stopAgent() {
        synchronized (processLock) {
            Process current = agentProcess;
            agentProcess = null;
            if (current == null) return;

            current.descendants().forEach(ProcessHandle::destroy);
            current.destroy();
            int graceSeconds = Math.max(1, getConfig().getInt("agent.shutdown.grace-seconds", 5));
            try {
                if (!current.waitFor(graceSeconds, TimeUnit.SECONDS)) {
                    current.descendants().forEach(ProcessHandle::destroyForcibly);
                    current.destroyForcibly();
                    current.waitFor(2, TimeUnit.SECONDS);
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                current.destroyForcibly();
            }
            getLogger().info("Node.js agent stopped at " + Instant.now() + ".");
        }
    }
}
