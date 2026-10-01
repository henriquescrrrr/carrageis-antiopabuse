package pt.henrique.antiopabuse.config;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.List;

/**
 * ConfigManager — reads and caches every value from config.yml.
 *
 * <p>All callers should use the getters below instead of touching
 * {@link FileConfiguration} directly; this ensures a single point of access
 * and makes reloading trivial via {@link #reload(FileConfiguration)}.
 */
public class ConfigManager {

    private FileConfiguration config;

    // ─── Language ─────────────────────────────────────────────────────────────
    private String language;

    // ─── Monitoring ───────────────────────────────────────────────────────────
    private String monitorMode;
    private String monitorPermission;
    private boolean monitorConsole;
    private boolean monitorCommandBlocks;
    private List<String> monitoredCommands;
    private List<String> excludedCommands;

    // ─── State changes without a command ──────────────────────────────────────
    private boolean stateGameRule;
    private boolean stateGameMode;
    private List<String> stateGameModeCauses;
    private boolean stateReportPluginChanges;
    private boolean stateIgnoreMonitorMode;
    private boolean stateWarnOnJoin;
    private List<String> stateWarnPermissions;

    // ─── Broadcast ────────────────────────────────────────────────────────────
    private boolean broadcastEnabled;
    private String broadcastAudience;
    private boolean showFullCommand;
    private boolean broadcastSoundEnabled;
    private String broadcastSoundType;
    private float broadcastSoundVolume;
    private float broadcastSoundPitch;

    // ─── File logging ─────────────────────────────────────────────────────────
    private boolean fileLoggingEnabled;
    private String logFilePath;
    private int logMaxSizeMB;
    private boolean logIncludeUuid;
    private boolean logIncludeIp;
    private String logDateFormat;

    // ─── Discord webhook ──────────────────────────────────────────────────────
    private boolean discordEnabled;
    private String discordWebhookUrl;
    private String discordUsername;
    private int discordEmbedColor;
    private int discordRateLimitSeconds;

    // ─── Console logging ──────────────────────────────────────────────────────
    private boolean consoleLoggingEnabled;
    private String consoleLogLevel;

    // ─── Constructor ─────────────────────────────────────────────────────────

    public ConfigManager(FileConfiguration config) {
        this.config = config;
        loadValues();
    }

    // ─── Reload ──────────────────────────────────────────────────────────────

    /**
     * Replace the underlying configuration and re-cache all values.
     * Called after {@code plugin.reloadConfig()}.
     *
     * @param config the freshly loaded FileConfiguration
     */
    public void reload(FileConfiguration config) {
        this.config = config;
        loadValues();
    }

    // ─── Internal value loading ───────────────────────────────────────────────

    private void loadValues() {

        // Language — pt_PT is the default (Portuguese-first plugin).
        language = config.getString("language", "pt_PT");

        // Monitoring
        monitorMode            = config.getString("monitoring.mode", "OP_ONLY");
        monitorPermission      = config.getString("monitoring.monitor-permission", "antiopabuse.monitored");
        monitorConsole         = config.getBoolean("monitoring.monitor-console", true);
        monitorCommandBlocks   = config.getBoolean("monitoring.monitor-command-blocks", false);
        monitoredCommands      = config.getStringList("monitored-commands");
        excludedCommands       = config.getStringList("excluded-commands");

        // State changes without a command. A config.yml written before this section
        // existed has none of these keys, and getStringList returns an empty list
        // rather than null — so the two lists fall back to their defaults explicitly,
        // otherwise an upgraded server would silently stop reporting.
        stateGameRule            = config.getBoolean("state-changes.gamerule", true);
        stateGameMode            = config.getBoolean("state-changes.gamemode", true);
        stateGameModeCauses      = listOrDefault("state-changes.gamemode-causes",
                List.of("GAMEMODE_SWITCHER", "PLUGIN", "UNKNOWN"));
        stateReportPluginChanges = config.getBoolean("state-changes.report-plugin-changes", false);
        stateIgnoreMonitorMode   = config.getBoolean("state-changes.ignore-monitor-mode", true);
        stateWarnOnJoin          = config.getBoolean("state-changes.warn-on-join", true);
        stateWarnPermissions     = listOrDefault("state-changes.warn-permissions",
                List.of("minecraft.command.gamerule",
                        "minecraft.command.gamemode",
                        "minecraft.nbt.copy"));

        // Broadcast
        broadcastEnabled       = config.getBoolean("broadcast.enabled", true);
        broadcastAudience      = config.getString("broadcast.audience", "ALL");
        showFullCommand        = config.getBoolean("broadcast.show-full-command", true);
        broadcastSoundEnabled  = config.getBoolean("broadcast.sound.enabled", false);
        broadcastSoundType     = config.getString("broadcast.sound.type", "minecraft:block.note_block.pling");
        broadcastSoundVolume   = (float) config.getDouble("broadcast.sound.volume", 0.5);
        broadcastSoundPitch    = (float) config.getDouble("broadcast.sound.pitch", 1.0);

        // File logging
        fileLoggingEnabled     = config.getBoolean("logging.enabled", true);
        logFilePath            = config.getString("logging.file", "logs/commands.log");
        logMaxSizeMB           = config.getInt("logging.max-size-mb", 10);
        logIncludeUuid         = config.getBoolean("logging.include-uuid", true);
        logIncludeIp           = config.getBoolean("logging.include-ip", false);
        logDateFormat          = config.getString("logging.date-format", "yyyy-MM-dd HH:mm:ss");

        // Discord webhook
        discordEnabled         = config.getBoolean("discord.enabled", false);
        discordWebhookUrl      = config.getString("discord.webhook-url", "");
        discordUsername        = config.getString("discord.username", "AntiOPAbuse");
        discordEmbedColor      = config.getInt("discord.embed-color", 16744256);
        discordRateLimitSeconds = config.getInt("discord.rate-limit-seconds", 2);

        // Console logging
        consoleLoggingEnabled  = config.getBoolean("console.enabled", true);
        consoleLogLevel        = config.getString("console.level", "WARNING");
    }

    /** Returns the configured list, or {@code fallback} when the path is absent. */
    private List<String> listOrDefault(String path, List<String> fallback) {
        return config.isSet(path) ? config.getStringList(path) : fallback;
    }

    // ─── Getters — Language ───────────────────────────────────────────────────

    public String getLanguage() { return language; }

    // ─── Getters — Monitoring ─────────────────────────────────────────────────

    /** Returns the monitoring mode string: OP_ONLY, PERMISSION, or ALL. */
    public String getMonitorMode()          { return monitorMode; }
    public String getMonitorPermission()    { return monitorPermission; }
    public boolean isMonitorConsole()       { return monitorConsole; }
    public boolean isMonitorCommandBlocks() { return monitorCommandBlocks; }

    /**
     * Returns the list of lower-case command base names that are monitored.
     * The list is read directly from config — not defensively copied.
     */
    public List<String> getMonitoredCommands() { return monitoredCommands; }
    public List<String> getExcludedCommands()   { return excludedCommands; }

    // ─── Getters — State changes without a command ────────────────────────────

    public boolean isStateGameRuleEnabled()      { return stateGameRule; }
    public boolean isStateGameModeEnabled()      { return stateGameMode; }
    public List<String> getStateGameModeCauses() { return stateGameModeCauses; }
    public boolean isStateReportPluginChanges()  { return stateReportPluginChanges; }
    public boolean isStateIgnoreMonitorMode()    { return stateIgnoreMonitorMode; }
    public boolean isStateWarnOnJoin()           { return stateWarnOnJoin; }
    public List<String> getStateWarnPermissions() { return stateWarnPermissions; }

    // ─── Getters — Broadcast ──────────────────────────────────────────────────

    public boolean isBroadcastEnabled()      { return broadcastEnabled; }
    public String getBroadcastAudience()     { return broadcastAudience; }
    public boolean isShowFullCommand()       { return showFullCommand; }
    public boolean isBroadcastSoundEnabled() { return broadcastSoundEnabled; }
    public String getBroadcastSoundType()    { return broadcastSoundType; }
    public float getBroadcastSoundVolume()   { return broadcastSoundVolume; }
    public float getBroadcastSoundPitch()    { return broadcastSoundPitch; }

    // ─── Getters — File logging ───────────────────────────────────────────────

    public boolean isFileLoggingEnabled() { return fileLoggingEnabled; }
    public String getLogFilePath()        { return logFilePath; }
    public int getLogMaxSizeMB()          { return logMaxSizeMB; }
    public boolean isLogIncludeUuid()     { return logIncludeUuid; }
    public boolean isLogIncludeIp()       { return logIncludeIp; }
    public String getLogDateFormat()      { return logDateFormat; }

    // ─── Getters — Discord webhook ────────────────────────────────────────────

    public boolean isDiscordEnabled()        { return discordEnabled; }
    public String getDiscordWebhookUrl()     { return discordWebhookUrl; }
    public String getDiscordUsername()       { return discordUsername; }
    public int getDiscordEmbedColor()        { return discordEmbedColor; }
    public int getDiscordRateLimitSeconds()  { return discordRateLimitSeconds; }

    // ─── Getters — Console logging ────────────────────────────────────────────

    public boolean isConsoleLoggingEnabled() { return consoleLoggingEnabled; }
    public String getConsoleLogLevel()       { return consoleLogLevel; }
}

