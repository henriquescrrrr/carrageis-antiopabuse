package pt.henrique.antiopabuse.command;

import com.mojang.brigadier.Command;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pt.henrique.antiopabuse.AntiOPAbuse;
import pt.henrique.antiopabuse.config.ConfigManager;
import pt.henrique.antiopabuse.config.LangManager;
import pt.henrique.antiopabuse.listener.CommandListener;

import java.util.List;

/**
 * AntiOPAbuseCommand — registers and handles {@code /antiopabuse}.
 *
 * <h2>Subcommands</h2>
 * <pre>
 *   /antiopabuse reload  — hot-reload config.yml + lang files
 *   /antiopabuse status  — display current monitoring settings
 *   /antiopabuse test    — fire a synthetic detection through all channels
 * </pre>
 *
 * <h2>Permission</h2>
 * <p>All subcommands require {@code antiopabuse.admin} (default: op).
 * Players without the permission receive the {@code command.no-permission}
 * lang message instead of a generic "Unknown command" error.
 *
 * <h2>Registration</h2>
 * <p>Uses Paper's Brigadier lifecycle API ({@link LifecycleEvents#COMMANDS}).
 * {@link #register()} must be called during {@code onEnable()}.
 */
public class AntiOPAbuseCommand {

    private static final String PERMISSION = "antiopabuse.admin";

    // ─── Dependencies ─────────────────────────────────────────────────────────
    private final AntiOPAbuse      plugin;
    private final ConfigManager    config;
    private final LangManager      lang;
    private final CommandListener  commandListener;

    // ─── Constructor ──────────────────────────────────────────────────────────

    public AntiOPAbuseCommand(AntiOPAbuse plugin,
                               ConfigManager config,
                               LangManager lang,
                               CommandListener commandListener) {
        this.plugin          = plugin;
        this.config          = config;
        this.lang            = lang;
        this.commandListener = commandListener;
    }

    // ─── Registration ─────────────────────────────────────────────────────────

    /**
     * Registers {@code /antiopabuse} (alias {@code /aoa}) via Paper's Brigadier
     * lifecycle API. Must be called during {@code onEnable()}.
     */
    public void register() {
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            final Commands commands = event.registrar();

            commands.register(
                    // Root literal — shows usage when called with no subcommand
                    Commands.literal("antiopabuse")
                            .executes(ctx -> handleRoot(ctx.getSource().getSender()))

                            // /antiopabuse reload
                            .then(Commands.literal("reload")
                                    .executes(ctx -> handleReload(ctx.getSource().getSender())))

                            // /antiopabuse status
                            .then(Commands.literal("status")
                                    .executes(ctx -> handleStatus(ctx.getSource().getSender())))

                            // /antiopabuse test
                            .then(Commands.literal("test")
                                    .executes(ctx -> handleTest(ctx.getSource().getSender())))

                            .build(),

                    /* description */ "Monitors and broadcasts privileged command usage.",
                    /* aliases     */ List.of("aoa")
            );
        });
    }

    // ─── Permission helper ────────────────────────────────────────────────────

    /**
     * Sends the no-permission message and returns {@code true} when the sender
     * lacks {@code antiopabuse.admin}. Returns {@code false} when they are
     * permitted (i.e. the command should continue executing).
     */
    private boolean denyIfNoPermission(CommandSender sender) {
        if (!sender.hasPermission(PERMISSION)) {
            lang.send(sender, "command.no-permission");
            return true;
        }
        return false;
    }

    // ─── Subcommand handlers ──────────────────────────────────────────────────

    /**
     * {@code /antiopabuse} — no subcommand given: show usage or no-permission.
     */
    private int handleRoot(CommandSender sender) {
        if (denyIfNoPermission(sender)) return Command.SINGLE_SUCCESS;
        lang.send(sender, "command.usage");
        return Command.SINGLE_SUCCESS;
    }

    /**
     * {@code /antiopabuse reload} — hot-reloads config.yml and all lang files.
     *
     * <p>After reload, the monitored-commands count reflects the new config
     * immediately without restarting the server.
     */
    private int handleReload(CommandSender sender) {
        if (denyIfNoPermission(sender)) return Command.SINGLE_SUCCESS;

        plugin.reloadPlugin();

        lang.send(sender, "command.reloaded",
                new String[]{"count", String.valueOf(config.getMonitoredCommands().size())});
        return Command.SINGLE_SUCCESS;
    }

    /**
     * {@code /antiopabuse status} — shows all active monitoring settings.
     *
     * <p>Each line is sent as its own message so that colour and spacing are
     * preserved cleanly in every client and console.
     */
    private int handleStatus(CommandSender sender) {
        if (denyIfNoPermission(sender)) return Command.SINGLE_SUCCESS;

        lang.send(sender, "command.status-header");

        lang.send(sender, "command.status-mode",
                new String[]{"mode", config.getMonitorMode()});

        lang.send(sender, "command.status-commands",
                new String[]{"count", String.valueOf(config.getMonitoredCommands().size())});

        lang.send(sender, "command.status-broadcast",
                new String[]{"broadcast", onOff(config.isBroadcastEnabled())},
                new String[]{"audience",  config.getBroadcastAudience()});

        lang.send(sender, "command.status-logging",
                new String[]{"logging", onOff(config.isFileLoggingEnabled())});

        lang.send(sender, "command.status-discord",
                new String[]{"discord", onOff(config.isDiscordEnabled())});

        lang.send(sender, "command.status-console",
                new String[]{"console", onOff(config.isConsoleLoggingEnabled())});

        return Command.SINGLE_SUCCESS;
    }

    /**
     * {@code /antiopabuse test} — fires a synthetic detection through every
     * active notification channel (chat broadcast, file log, console, Discord).
     *
     * <p>The test entry uses actor name {@code "CONSOLE"} / {@code senderName},
     * UUID {@code "TEST"}, IP {@code "0.0.0.0"}, and command {@code "/antiopabuse test"}.
     * The UUID {@code "TEST"} is filtered out of log entries by {@code CommandLogger}.
     */
    private int handleTest(CommandSender sender) {
        if (denyIfNoPermission(sender)) return Command.SINGLE_SUCCESS;

        boolean isConsole = !(sender instanceof Player);
        String  actorName = isConsole ? "CONSOLE" : sender.getName();

        // Route through the real detection pipeline — tests every channel at once
        commandListener.handleDetection(
                actorName, "TEST", "0.0.0.0",
                "/antiopabuse test",
                isConsole
        );

        lang.send(sender, "command.test-success");
        return Command.SINGLE_SUCCESS;
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    /** Returns {@code "ON"} or {@code "OFF"} for boolean config display. */
    private static String onOff(boolean value) {
        return value ? "ON" : "OFF";
    }
}



