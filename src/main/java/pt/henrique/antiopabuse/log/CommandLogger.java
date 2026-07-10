package pt.henrique.antiopabuse.log;

import pt.henrique.antiopabuse.config.ConfigManager;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * CommandLogger — thread-safe file logger for detected commands.
 *
 * <h2>Log entry format</h2>
 * <pre>
 * [2025-04-01 14:30:15] Steve (UUID: abc-123, IP: 1.2.3.4) used: /give Steve diamond 64
 * </pre>
 * UUID and IP sections are omitted when disabled in config.
 *
 * <h2>Log rotation</h2>
 * <p>When the log file exceeds {@code logging.max-size-mb} the current file is
 * renamed to {@code commands.log.1}, previous {@code .1} becomes {@code .2}, and so
 * on up to {@code .9}. The oldest file ({@code .9} → overflow) is deleted.
 * Set {@code max-size-mb: 0} to disable rotation entirely.
 *
 * <h2>Thread safety</h2>
 * <p>{@link #log} is {@code synchronized} so that concurrent async calls (e.g.
 * from Discord webhook or future batch processors) never interleave entries.
 */
public class CommandLogger {

    // ─── State ────────────────────────────────────────────────────────────────
    private       File       logFile;
    private       ConfigManager config;
    private       DateTimeFormatter dateFormat;

    // Maximum number of rotated backup files kept
    private static final int MAX_ROTATIONS = 9;

    // ─── Constructor ─────────────────────────────────────────────────────────

    /**
     * @param dataFolder the plugin's data folder (e.g. {@code plugins/AntiOPAbuse/})
     * @param config     config wrapper — supplies path, date-format, and rotation settings
     */
    public CommandLogger(File dataFolder, ConfigManager config) {
        this.config     = config;
        this.dateFormat = parseDateFormat(config.getLogDateFormat());

        // Resolve absolute path: dataFolder + "logs/commands.log"
        this.logFile = new File(dataFolder, config.getLogFilePath());

        // Create parent directories (e.g. plugins/AntiOPAbuse/logs/)
        File parent = logFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            System.err.println("[AntiOPAbuse] Could not create log directory: " + parent.getAbsolutePath());
        }

        // Rotate immediately if an oversized log file already exists from a previous session
        rotateIfNeeded();
    }

    // ─── Public API ──────────────────────────────────────────────────────────

    /**
     * Appends a single log entry to the log file.
     *
     * <p>This method is {@code synchronized}: multiple threads (e.g. the main
     * thread from console commands and async threads from Discord) will never
     * produce interleaved or corrupted entries.
     *
     * @param playerName actor display name, or {@code "CONSOLE"} / {@code "TEST"}
     * @param uuid       UUID string, or {@code "CONSOLE"} / {@code "TEST"}
     * @param ip         IP address string, or {@code "unknown"} / {@code "127.0.0.1"}
     * @param command    the full command string that was detected
     */
    public synchronized void log(String playerName, String uuid, String ip, String command) {
        // Check rotation before every write
        rotateIfNeeded();

        try (PrintWriter writer = new PrintWriter(new FileWriter(logFile, /* append */ true))) {
            writer.println(buildEntry(playerName, uuid, ip, command));
        } catch (IOException e) {
            System.err.println("[AntiOPAbuse] Failed to write to log file '"
                    + logFile.getAbsolutePath() + "': " + e.getMessage());
        }
    }

    /**
     * Re-reads the date-format pattern after a config reload.
     * The log file path is intentionally kept stable across reloads.
     *
     * @param newConfig the freshly reloaded config wrapper
     */
    public void reload(ConfigManager newConfig) {
        this.config     = newConfig;
        this.dateFormat = parseDateFormat(newConfig.getLogDateFormat());
    }

    // ─── Entry builder ────────────────────────────────────────────────────────

    /**
     * Assembles the formatted log entry string.
     *
     * <p>Example outputs:
     * <pre>
     * [2025-04-01 14:30:15] Steve used: /give Steve diamond 64
     * [2025-04-01 14:30:15] Steve (UUID: abc-123) used: /give Steve diamond 64
     * [2025-04-01 14:30:15] Steve (UUID: abc-123, IP: 1.2.3.4) used: /give Steve diamond 64
     * </pre>
     */
    private String buildEntry(String playerName, String uuid, String ip, String command) {
        StringBuilder sb = new StringBuilder();

        // Timestamp
        sb.append('[').append(LocalDateTime.now().format(dateFormat)).append("] ");

        // Actor name
        sb.append(playerName);

        // Optional UUID and/or IP in parentheses
        StringBuilder meta = new StringBuilder();
        if (config.isLogIncludeUuid() && !"TEST".equals(uuid)) {
            meta.append("UUID: ").append(uuid);
        }
        if (config.isLogIncludeIp()) {
            if (!meta.isEmpty()) meta.append(", ");
            meta.append("IP: ").append(ip);
        }
        if (!meta.isEmpty()) {
            sb.append(" (").append(meta).append(')');
        }

        sb.append(" used: ").append(command);
        return sb.toString();
    }

    // ─── Log rotation ─────────────────────────────────────────────────────────

    /**
     * Rotates the current log file when it exceeds {@code max-size-mb}.
     *
     * <p>Rotation scheme (oldest file deleted first):
     * <pre>
     *   commands.log.9  → deleted
     *   commands.log.8  → commands.log.9
     *   …
     *   commands.log.1  → commands.log.2
     *   commands.log    → commands.log.1   (fresh file is created on next write)
     * </pre>
     *
     * <p>Must be called inside the {@code synchronized} context (or at
     * construction time before any threads have access to this instance).
     */
    private void rotateIfNeeded() {
        int maxSizeMB = config.getLogMaxSizeMB();
        if (maxSizeMB <= 0 || !logFile.exists()) return;

        long maxBytes = (long) maxSizeMB * 1024L * 1024L;
        if (logFile.length() < maxBytes) return;

        // Shift rotated files upward, deleting the oldest
        for (int i = MAX_ROTATIONS; i >= 1; i--) {
            File older = new File(logFile.getPath() + "." + i);
            if (!older.exists()) continue;

            if (i == MAX_ROTATIONS) {
                if (!older.delete()) {
                    System.err.println("[AntiOPAbuse] Could not delete oldest log backup: "
                            + older.getName());
                }
            } else {
                File newer = new File(logFile.getPath() + "." + (i + 1));
                if (!older.renameTo(newer)) {
                    System.err.println("[AntiOPAbuse] Could not rotate log backup: "
                            + older.getName() + " → " + newer.getName());
                }
            }
        }

        // Rename current log to .1
        File rotated = new File(logFile.getPath() + ".1");
        if (!logFile.renameTo(rotated)) {
            System.err.println("[AntiOPAbuse] Could not rotate current log file.");
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    /**
     * Parses a date-format pattern, falling back to the default if the pattern is invalid.
     */
    private static DateTimeFormatter parseDateFormat(String pattern) {
        try {
            return DateTimeFormatter.ofPattern(pattern);
        } catch (IllegalArgumentException e) {
            System.err.println("[AntiOPAbuse] Invalid date-format '" + pattern
                    + "' — falling back to default. (" + e.getMessage() + ")");
            return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        }
    }
}
