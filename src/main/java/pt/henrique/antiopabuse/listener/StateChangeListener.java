package pt.henrique.antiopabuse.listener;

import io.papermc.paper.event.world.WorldGameRuleChangeEvent;
import org.bukkit.Bukkit;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import pt.henrique.antiopabuse.AntiOPAbuse;
import pt.henrique.antiopabuse.config.ConfigManager;

import java.util.List;
import java.util.Locale;

/**
 * StateChangeListener — reports game-rule and game-mode changes that reach the
 * server without a command.
 *
 * <h2>Why this exists</h2>
 * <p>26.x accepts {@code ServerboundSetGameRulePacket} and
 * {@code ServerboundChangeGameModePacket} from a client. The server gates both on
 * the vanilla permission set <em>or</em> the Bukkit nodes
 * {@code minecraft.command.gamerule} / {@code minecraft.command.gamemode}, so a
 * player holding either node changes the world with no command line to intercept:
 * {@link org.bukkit.event.player.PlayerCommandPreprocessEvent} never fires and
 * {@link CommandListener} sees nothing.
 *
 * <h2>What the server does fire</h2>
 * <p>Both packets still run through CraftBukkit's event factory, so both changes
 * are observable:
 * <ul>
 *   <li>game rule — {@link WorldGameRuleChangeEvent}, with the acting player as
 *       the command sender, {@code null} when a plugin called
 *       {@code World#setGameRule};</li>
 *   <li>game mode — {@link PlayerGameModeChangeEvent} with cause
 *       {@code GAMEMODE_SWITCHER}, against {@code COMMAND} for {@code /gamemode}.</li>
 * </ul>
 *
 * <h2>Reporting</h2>
 * <p>Detections go through {@link CommandListener#handleDetection} so they reach
 * the same broadcast, file log, console and Discord channels as commands. A change
 * whose actor already had a command <em>reported</em> in the same tick is skipped,
 * which keeps {@code /gamerule} and {@code /execute run gamerule} from reporting
 * twice. A change whose actor ran a command that was seen but not reported is still
 * reported, tagged {@code [command]} rather than {@code [packet]}.
 */
public class StateChangeListener implements Listener {

    private final AntiOPAbuse    plugin;
    private final ConfigManager  config;
    private final CommandListener commands;

    public StateChangeListener(AntiOPAbuse plugin, ConfigManager config,
                               CommandListener commands) {
        this.plugin   = plugin;
        this.config   = config;
        this.commands = commands;
    }

    // ─── Game rules ───────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameRuleChange(WorldGameRuleChangeEvent event) {
        if (!config.isStateGameRuleEnabled()) return;

        CommandSender sender = event.getCommandSender();
        String detail = "gamerule " + event.getGameRule().getName()
                + " " + event.getValue()
                + " (world " + event.getWorld().getName() + ")";

        // Plugin call through World#setGameRule: CraftWorld passes no sender.
        if (sender == null) {
            if (!config.isStateReportPluginChanges()) return;
            report("PLUGIN", "PLUGIN", "unknown", detail + " [plugin]", true);
            return;
        }

        if (sender instanceof Player player) {
            if (commands.isExempt(player)) return;
            if (!config.isStateIgnoreMonitorMode() && !commands.shouldMonitor(player)) return;

            String actor = player.getUniqueId().toString();
            // Already reported this tick: the change came from a command the
            // CommandListener has just reported, so reporting it again would duplicate.
            if (commands.reportedThisTick(actor)) return;

            // A command that was seen but not reported (mode: OP_ONLY and a non-op,
            // or a base not on the watch-list) still explains the change. Report it,
            // but do not claim it arrived by packet.
            String origin = commands.ranCommandThisTick(actor) ? " [command]" : " [packet]";

            report(player.getName(), actor,
                    CommandListener.getPlayerIp(player), detail + origin, false);
            return;
        }

        if (sender instanceof BlockCommandSender) {
            if (!config.isMonitorCommandBlocks()) return;
            report("COMMAND_BLOCK", "COMMAND_BLOCK", "unknown", detail, true);
            return;
        }

        if (sender instanceof ConsoleCommandSender) {
            if (!config.isMonitorConsole()) return;
            if (commands.reportedThisTick("CONSOLE")) return;
            report("CONSOLE", "CONSOLE", "127.0.0.1", detail + " [console]", true);
        }
    }

    // ─── Game mode ────────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        if (!config.isStateGameModeEnabled()) return;

        String cause = event.getCause().name();
        if (!containsIgnoreCase(config.getStateGameModeCauses(), cause)) return;

        Player player = event.getPlayer();
        if (commands.isExempt(player)) return;
        if (!config.isStateIgnoreMonitorMode() && !commands.shouldMonitor(player)) return;

        String detail = "gamemode " + event.getNewGameMode().name().toLowerCase(Locale.ROOT)
                + " [" + cause.toLowerCase(Locale.ROOT) + "]";

        report(player.getName(), player.getUniqueId().toString(),
                CommandListener.getPlayerIp(player), detail, false);
    }

    // ─── Broad permission held by a non-op ────────────────────────────────────

    /**
     * Logs the permissions from {@code state-changes.warn-permissions} that a
     * joining non-op player holds. A role granting {@code minecraft} or
     * {@code minecraft.command} carries all three through Bukkit's child
     * expansion, so this is where a broad grant becomes visible.
     *
     * <p>Runs one tick after the join so it reads the attachment a permissions
     * plugin applies on its own join handler, whatever the listener order.
     * Console and file log only — never broadcast.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (!config.isStateWarnOnJoin()) return;

        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || player.isOp()) return;

            List<String> held = config.getStateWarnPermissions().stream()
                    .filter(player::hasPermission)
                    .toList();
            if (held.isEmpty()) return;

            String detail = "holds without op: " + String.join(", ", held);
            plugin.getLogger().warning("[AntiOPAbuse] " + player.getName() + " " + detail);

            if (config.isFileLoggingEnabled()) {
                plugin.getCommandLogger().log(player.getName(),
                        player.getUniqueId().toString(),
                        CommandListener.getPlayerIp(player), detail);
            }
        });
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    private void report(String actorName, String actorId, String ip,
                        String detail, boolean isConsole) {
        commands.handleDetection(actorName, actorId, ip, detail,
                isConsole ? "broadcast-state-console" : "broadcast-state",
                "changed", isConsole);
    }

    private static boolean containsIgnoreCase(List<String> values, String needle) {
        for (String value : values) {
            if (value != null && value.trim().equalsIgnoreCase(needle)) return true;
        }
        return false;
    }
}
