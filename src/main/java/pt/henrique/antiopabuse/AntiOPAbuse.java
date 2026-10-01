package pt.henrique.antiopabuse;

import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import pt.henrique.antiopabuse.command.AntiOPAbuseCommand;
import pt.henrique.antiopabuse.config.ConfigManager;
import pt.henrique.antiopabuse.config.LangManager;
import pt.henrique.antiopabuse.hook.PlayerSettingsHook;
import pt.henrique.antiopabuse.listener.CommandListener;
import pt.henrique.antiopabuse.listener.StateChangeListener;
import pt.henrique.antiopabuse.log.CommandLogger;
import pt.henrique.antiopabuse.webhook.DiscordWebhook;

/**
 * AntiOPAbuse — Admin Command Transparency Plugin
 *
 * <p>Every time an OP (or configured audience) uses a sensitive command the plugin:
 * <ul>
 *   <li>Broadcasts a chat message to the configured audience</li>
 *   <li>Writes an entry to logs/commands.log</li>
 *   <li>Logs a warning to the server console</li>
 *   <li>Optionally sends a Discord webhook embed</li>
 * </ul>
 */
public final class AntiOPAbuse extends JavaPlugin {

    // ─── Core components (initialised in onEnable) ────────────────────────────
    private ConfigManager      configManager;
    private LangManager        langManager;
    private PlayerSettingsHook settingsHook;
    private CommandLogger      commandLogger;
    private DiscordWebhook     discord;
    private CommandListener    commandListener;
    private AntiOPAbuseCommand adminCommand;

    // ─── Lifecycle ───────────────────────────────────────────────────────────

    @Override
    public void onEnable() {
        // Write config.yml to disk if it does not already exist
        saveDefaultConfig();

        // ── 0. Register permissions IN CODE ────────────────────────────────────
        // paper-plugin.yml's `permissions:` block is IGNORED by Paper (unlike the
        // legacy plugin.yml), so we MUST register nodes at runtime. This is a
        // security boundary, not cosmetics: without an explicit registration the
        // `antiopabuse.exempt` node is undeclared, and undeclared nodes are
        // implicitly granted to every OP — meaning `hasPermission("antiopabuse.exempt")`
        // would return true for all operators and silently exempt them from ALL
        // monitoring (with the default OP_ONLY mode the plugin would then watch
        // nobody). Declaring `exempt` as FALSE closes that bypass.
        registerPermissions();

        // ── 1. Config ──────────────────────────────────────────────────────────
        this.configManager = new ConfigManager(getConfig());

        // ── 2. PlayerSettings soft-dependency hook ─────────────────────────────
        // Provides per-player language resolution.
        // Gracefully no-ops when the PlayerSettings plugin is absent.
        this.settingsHook = new PlayerSettingsHook();
        this.settingsHook.init(getLogger());

        // ── 3. Language manager ────────────────────────────────────────────────
        // Loads all lang/*.yml files from the plugin data folder.
        this.langManager = new LangManager(this, settingsHook);

        // ── 4. File logger (Phase 3 fills the implementation) ─────────────────
        this.commandLogger = new CommandLogger(getDataFolder(), configManager);

        // ── 5. Discord webhook (Phase 3 fills the implementation) ─────────────
        this.discord = new DiscordWebhook(configManager);

        // ── 6. Command listener — the core detection engine ────────────────────
        this.commandListener = new CommandListener(
                this, configManager, langManager, commandLogger, discord);
        getServer().getPluginManager().registerEvents(commandListener, this);

        // ── 6b. State-change listener — the non-command paths ──────────────────
        // 26.x lets a client set a game rule or its own game mode by packet, gated
        // on minecraft.command.gamerule / minecraft.command.gamemode rather than op.
        // No command event fires for either, so CommandListener alone leaves a hole.
        getServer().getPluginManager().registerEvents(
                new StateChangeListener(this, configManager, commandListener), this);

        // ── 7. Admin command /antiopabuse ──────────────────────────────────────
        this.adminCommand = new AntiOPAbuseCommand(
                this, configManager, langManager, commandListener);
        adminCommand.register();

        getLogger().info("AntiOPAbuse enabled — monitoring "
                + configManager.getMonitoredCommands().size() + " commands.");
    }

    @Override
    public void onDisable() {
        getLogger().info("AntiOPAbuse disabled.");
    }

    // ─── Permission registration ─────────────────────────────────────────────

    /**
     * Registers the plugin's permission nodes at runtime.
     *
     * <p>Required because {@code paper-plugin.yml} does not honour a
     * {@code permissions:} block (only the legacy {@code plugin.yml} does).
     * Each node is registered defensively — if it somehow already exists we
     * skip it rather than throwing on {@code addPermission}.
     *
     * <ul>
     *   <li>{@code antiopabuse.exempt} → {@link PermissionDefault#FALSE}
     *       so operators are NOT exempt by default (this is the load-bearing
     *       node — see {@code onEnable}).</li>
     *   <li>{@code antiopabuse.admin} / {@code antiopabuse.notify} →
     *       {@link PermissionDefault#OP}.</li>
     * </ul>
     */
    private void registerPermissions() {
        PluginManager pm = getServer().getPluginManager();
        registerPermission(pm, "antiopabuse.exempt", PermissionDefault.FALSE,
                "Exempt this player from command monitoring entirely.");
        registerPermission(pm, "antiopabuse.admin", PermissionDefault.OP,
                "Access to /antiopabuse admin commands (reload, status, test).");
        registerPermission(pm, "antiopabuse.notify", PermissionDefault.OP,
                "Receives broadcast notifications when audience is set to STAFF.");
    }

    private void registerPermission(PluginManager pm, String node,
                                    PermissionDefault def, String description) {
        if (pm.getPermission(node) != null) return; // already registered — leave it
        pm.addPermission(new Permission(node, description, def));
    }

    // ─── Public reload helper (used by /antiopabuse reload) ──────────────────

    /**
     * Hot-reloads configuration and language files without restarting the server.
     * Called by {@code AntiOPAbuseCommand} (Phase 4).
     */
    public void reloadPlugin() {
        reloadConfig();
        configManager.reload(getConfig());
        langManager.reload();
        commandLogger.reload(configManager); // Phase 3: re-parses date format
    }

    // ─── Accessors ───────────────────────────────────────────────────────────

    /** Returns the parsed, cached configuration wrapper. */
    public ConfigManager getConfigManager()       { return configManager; }

    /** Returns the multi-locale message manager. */
    public LangManager getLangManager()           { return langManager; }

    /** Returns the reflection-based PlayerSettings API hook. */
    public PlayerSettingsHook getSettingsHook()   { return settingsHook; }

    /** Returns the file-based command logger. */
    public CommandLogger getCommandLogger()       { return commandLogger; }

    /** Returns the Discord webhook sender. */
    public DiscordWebhook getDiscord()            { return discord; }

    /**
     * Returns the active {@link CommandListener}.
     * Used by {@code AntiOPAbuseCommand#test} to fire synthetic detections.
     */
    public CommandListener getCommandListener()   { return commandListener; }
}

