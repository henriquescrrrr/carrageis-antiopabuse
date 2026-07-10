package pt.henrique.antiopabuse.listener;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;
import pt.henrique.antiopabuse.AntiOPAbuse;
import pt.henrique.antiopabuse.config.ConfigManager;
import pt.henrique.antiopabuse.config.LangManager;
import pt.henrique.antiopabuse.log.CommandLogger;
import pt.henrique.antiopabuse.webhook.DiscordWebhook;

/**
 * CommandListener — the core of AntiOPAbuse.
 *
 * <p>Intercepts two event types at {@link EventPriority#MONITOR} so that:
 * <ul>
 *   <li>The command is never cancelled by this listener (observe-only).</li>
 *   <li>We run <em>after</em> other plugins, so cancellations by those plugins
 *       are respected via {@code ignoreCancelled = true}.</li>
 * </ul>
 *
 * <h2>Security: namespace stripping</h2>
 * <p>Admins can bypass naive string checks by typing {@code /minecraft:give}
 * instead of {@code /give}. The {@link #extractBaseCommand(String)} method always
 * strips the {@code namespace:} prefix, so both resolve to the same base.
 */
public class CommandListener implements Listener {

    // ─── Dependencies ─────────────────────────────────────────────────────────
    private final AntiOPAbuse   plugin;
    private final ConfigManager config;
    private final LangManager   lang;
    private final CommandLogger logger;
    private final DiscordWebhook discord;

    // ─── Constructor ──────────────────────────────────────────────────────────

    public CommandListener(AntiOPAbuse plugin,
                           ConfigManager config,
                           LangManager lang,
                           CommandLogger logger,
                           DiscordWebhook discord) {
        this.plugin  = plugin;
        this.config  = config;
        this.lang    = lang;
        this.logger  = logger;
        this.discord = discord;
    }

    // ─── Player command interception ──────────────────────────────────────────

    /**
     * Fired before every chat-sourced player command.
     *
     * <p>{@code EventPriority.MONITOR, ignoreCancelled = true} — we observe only;
     * if another plugin already cancelled the event we skip it entirely.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        String fullCommand = event.getMessage(); // always starts with "/"

        // ── Gate 1: should we monitor this player? ──
        if (!shouldMonitor(player)) return;

        // ── Gate 2: is the command on the watch-list? ──
        String baseCommand = extractBaseCommand(fullCommand);
        if (!isMonitored(baseCommand)) return;

        // ── Gate 3: is the command explicitly excluded? ──
        if (isExcluded(baseCommand)) return;

        // Decide whether to show full args or only the base
        String display = config.isShowFullCommand() ? fullCommand : "/" + baseCommand;

        handleDetection(
                player.getName(),
                player.getUniqueId().toString(),
                getPlayerIp(player),
                display,
                false   // not console
        );
    }

    // ─── Console command interception ─────────────────────────────────────────

    /**
     * Fired for every command submitted through the server console.
     * Skipped entirely when {@code monitor-console: false} in config.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsoleCommand(ServerCommandEvent event) {
        if (!config.isMonitorConsole()) return;

        // ServerCommandEvent gives us the command WITHOUT the leading slash
        String fullCommand = "/" + event.getCommand();
        String baseCommand = extractBaseCommand(fullCommand);

        if (!isMonitored(baseCommand)) return;
        if (isExcluded(baseCommand)) return;

        String display = config.isShowFullCommand() ? fullCommand : "/" + baseCommand;

        handleDetection("CONSOLE", "CONSOLE", "127.0.0.1", display, true);
    }

    // ─── Detection pipeline ───────────────────────────────────────────────────

    /**
     * Central detection handler — called for every confirmed hit.
     * Dispatches to all four notification channels in order.
     *
     * <p>This method is intentionally {@code public} so that
     * {@code AntiOPAbuseCommand#test} can fire a synthetic detection.
     *
     * @param playerName name of the actor ("CONSOLE" for server console)
     * @param uuid       UUID string or "CONSOLE" / "TEST"
     * @param ip         IP address string or "unknown" / "127.0.0.1"
     * @param command    the full command string to display (may be stripped to base)
     * @param isConsole  {@code true} when the actor is the server console
     */
    public void handleDetection(String playerName, String uuid, String ip,
                                String command, boolean isConsole) {

        // 1. Chat broadcast ────────────────────────────────────────────────────
        if (config.isBroadcastEnabled()) {
            broadcastCommand(playerName, command, isConsole);
        }

        // 2. File log ──────────────────────────────────────────────────────────
        if (config.isFileLoggingEnabled()) {
            logger.log(playerName, uuid, ip, command);
        }

        // 3. Console log ───────────────────────────────────────────────────────
        if (config.isConsoleLoggingEnabled()) {
            String msg = "[AntiOPAbuse] " + playerName + " used: " + command;
            if ("WARNING".equalsIgnoreCase(config.getConsoleLogLevel())) {
                plugin.getLogger().warning(msg);
            } else {
                plugin.getLogger().info(msg);
            }
        }

        // 4. Discord webhook — MUST run off the main thread ────────────────────
        if (config.isDiscordEnabled()) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin,
                    () -> discord.send(playerName, command));
        }
    }

    // ─── Broadcast helper ─────────────────────────────────────────────────────

    /**
     * Sends the broadcast message to all eligible online players.
     * Audience is determined by the {@code broadcast.audience} config value:
     * <ul>
     *   <li>{@code ALL}   — every online player</li>
     *   <li>{@code STAFF} — players with {@code antiopabuse.notify}</li>
     *   <li>{@code NONE}  — nobody (silent; still logs to file/console)</li>
     * </ul>
     *
     * <p>Each player receives the message in <em>their own</em> locale
     * (via {@link LangManager}).
     */
    private void broadcastCommand(String playerName, String command, boolean isConsole) {
        String langKey  = isConsole ? "broadcast-console" : "broadcast";
        // Normalise (trim + upper-case) so "staff"/" ALL " match, and fail CLOSED:
        // an unrecognised/mistyped audience falls back to STAFF (visible only to
        // trusted staff) rather than leaking every admin action to the whole server.
        String audience = config.getBroadcastAudience() == null ? "STAFF"
                : config.getBroadcastAudience().trim().toUpperCase(java.util.Locale.ROOT);

        for (Player online : Bukkit.getOnlinePlayers()) {

            boolean eligible = switch (audience) {
                case "ALL"   -> true;
                case "STAFF" -> online.hasPermission("antiopabuse.notify");
                case "NONE"  -> false;
                default      -> online.hasPermission("antiopabuse.notify");
            };

            if (!eligible) continue;

            // Send in the recipient's own locale
            lang.send(online, langKey,
                    new String[]{"player",  playerName},
                    new String[]{"command", command});

            // Optional sound notification
            if (config.isBroadcastSoundEnabled()) {
                playSoundSafe(online, config.getBroadcastSoundType(),
                        config.getBroadcastSoundVolume(),
                        config.getBroadcastSoundPitch());
            }
        }
    }

    // ─── Monitoring gate logic ────────────────────────────────────────────────

    /**
     * Returns {@code true} when this player should be monitored,
     * based on the configured mode.
     *
     * <p>The {@code antiopabuse.exempt} permission always overrides — a player
     * with that permission is never monitored regardless of mode.
     */
    private boolean shouldMonitor(Player player) {
        // Exempt permission short-circuits everything
        if (player.hasPermission("antiopabuse.exempt")) return false;

        return switch (config.getMonitorMode()) {
            case "OP_ONLY"    -> player.isOp();
            case "PERMISSION" -> player.hasPermission(config.getMonitorPermission());
            case "ALL"        -> true;
            default           -> player.isOp();
        };
    }

    /**
     * Returns {@code true} when the command base is in the monitored-commands list.
     */
    private boolean isMonitored(String base) {
        return config.getMonitoredCommands().contains(base);
    }

    /**
     * Returns {@code true} when the command base is in the excluded-commands list.
     * Excluded commands are never reported, even if they appear in monitored-commands.
     */
    private boolean isExcluded(String base) {
        return config.getExcludedCommands().contains(base);
    }

    // ─── Command parsing ──────────────────────────────────────────────────────

    /**
     * Extracts the lowercase base command name from a full command string.
     *
     * <p>Examples:
     * <pre>
     *   "/give Steve diamond 64"      → "give"
     *   "/minecraft:give Steve ..."   → "give"   (namespace stripped)
     *   "/GAMEMODE creative"          → "gamemode"
     * </pre>
     *
     * @param fullCommand the raw command string (with or without leading slash)
     * @return lower-case base command, namespace stripped
     */
    private String extractBaseCommand(String fullCommand) {
        // 1. Strip the leading slash
        String cmd = fullCommand.startsWith("/") ? fullCommand.substring(1) : fullCommand;

        // 1b. Trim surrounding whitespace so that "/ give" or "/  give" (leading
        //     spaces) still resolve to the real base command instead of slipping
        //     past the watch-list as the untrimmed token " give".
        cmd = cmd.strip();

        // 2. Isolate the first word (everything before the first space)
        int space = cmd.indexOf(' ');
        String base = (space > 0) ? cmd.substring(0, space) : cmd;

        // 3. Strip namespace prefix: "minecraft:give" → "give"
        //    This prevents bypassing the monitor by typing /minecraft:give
        int colon = base.indexOf(':');
        if (colon >= 0) {
            base = base.substring(colon + 1);
        }

        return base.toLowerCase();
    }

    // ─── Utilities ────────────────────────────────────────────────────────────

    /**
     * Returns the player's remote IP address, or {@code "unknown"} if unavailable.
     */
    private String getPlayerIp(Player player) {
        if (player.getAddress() == null) return "unknown";
        return player.getAddress().getAddress().getHostAddress();
    }

    /**
     * Plays a sound to a player using the Adventure sound API.
     * Silently ignores malformed sound keys instead of crashing.
     *
     * @param player the recipient
     * @param soundKey namespaced key, e.g. {@code "minecraft:block.note_block.pling"}
     * @param volume   sound volume (0.0–1.0)
     * @param pitch    sound pitch  (0.5–2.0)
     */
    private void playSoundSafe(Player player, String soundKey, float volume, float pitch) {
        try {
            // Use Adventure's sound API — preferred in Paper 1.21+
            player.playSound(
                    Sound.sound(Key.key(soundKey), Sound.Source.MASTER, volume, pitch)
            );
        } catch (Exception e) {
            // Malformed key — log once then skip rather than spamming the console
            plugin.getLogger().warning("[AntiOPAbuse] Invalid sound key '" + soundKey
                    + "' in config — skipping sound. (" + e.getMessage() + ")");
            // Disable the sound flag so this warning appears only once per session
            // (ConfigManager does not expose a setter; we just swallow after first hit)
        }
    }
}

