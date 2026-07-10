package pt.henrique.antiopabuse.webhook;

import pt.henrique.antiopabuse.config.ConfigManager;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;

/**
 * DiscordWebhook — sends rich embed notifications to a Discord channel
 * via a plain HTTP POST (no external libraries required).
 *
 * <h2>Usage</h2>
 * <ol>
 *   <li>Create a Webhook in Discord: <em>Server Settings → Integrations → Webhooks</em></li>
 *   <li>Paste the URL into {@code discord.webhook-url} in {@code config.yml}</li>
 *   <li>Set {@code discord.enabled: true}</li>
 * </ol>
 *
 * <h2>Thread safety</h2>
 * <p>{@link #send} performs blocking I/O and <strong>must always be called
 * from an async thread</strong> — never from the Bukkit main thread.
 * {@code CommandListener} already dispatches via
 * {@code Bukkit.getScheduler().runTaskAsynchronously}.
 *
 * <h2>Rate limiting</h2>
 * <p>Discord enforces a 30-requests-per-minute limit per webhook.
 * The plugin enforces its own configurable minimum gap
 * ({@code discord.rate-limit-seconds}) so that rapid command bursts do
 * not trigger a Discord 429 response.
 */
public class DiscordWebhook {

    // ─── State ────────────────────────────────────────────────────────────────
    private final ConfigManager config;

    /**
     * Epoch-millisecond timestamp of the last successful (or attempted) send.
     * {@code volatile} because it is written from async threads.
     */
    private volatile long lastSentAt = 0L;

    // ─── Constructor ─────────────────────────────────────────────────────────

    /**
     * @param config config wrapper — read on every {@link #send} call so that
     *               changes made via {@code /antiopabuse reload} take effect
     *               immediately without restarting the plugin
     */
    public DiscordWebhook(ConfigManager config) {
        this.config = config;
    }

    // ─── Public API ──────────────────────────────────────────────────────────

    /**
     * Posts a command-detection embed to the configured Discord webhook URL.
     *
     * <p>Silently skips when any of the following are true:
     * <ul>
     *   <li>{@code discord.enabled} is {@code false}</li>
     *   <li>{@code discord.webhook-url} is blank</li>
     *   <li>The rate-limit window ({@code discord.rate-limit-seconds}) has not
     *       elapsed since the last send attempt</li>
     * </ul>
     *
     * <p><strong>MUST be called from an async thread.</strong>
     *
     * @param playerName actor display name or {@code "CONSOLE"}
     * @param command    the full command string that was detected
     */
    public void send(String playerName, String command) {
        // ── Guard 1: feature toggle ──
        if (!config.isDiscordEnabled()) return;

        // ── Guard 2: webhook URL configured ──
        String webhookUrl = config.getDiscordWebhookUrl();
        if (webhookUrl == null || webhookUrl.isBlank()) return;

        // ── Guard 2.5: SSRF defence — only real Discord webhook URLs allowed ──
        // The webhook-url is operator-controlled, but a mistyped/compromised config
        // must never turn this into a Server-Side Request Forgery primitive that
        // hits loopback (127.0.0.1), link-local cloud metadata (169.254.169.254),
        // or other internal services. We hard-restrict to https:// on Discord's own
        // webhook hosts, which is exactly the documented use case and nothing else.
        if (!isAllowedWebhookUrl(webhookUrl)) {
            System.err.println("[AntiOPAbuse] Refusing to send webhook: discord.webhook-url "
                    + "must be an https:// URL on discord.com / discordapp.com. "
                    + "Check your config.");
            return;
        }

        // ── Guard 3: rate limiting ──
        long now         = System.currentTimeMillis();
        long rateLimitMs = (long) config.getDiscordRateLimitSeconds() * 1_000L;
        if ((now - lastSentAt) < rateLimitMs) return;
        lastSentAt = now; // update before the request so back-to-back calls are still throttled

        // ── HTTP POST ──
        try {
            post(webhookUrl, buildPayload(playerName, command));
        } catch (Exception e) {
            // Log the exception TYPE only, not its message: an IOException message
            // (e.g. from a malformed URL) can echo the webhook URL, which embeds the
            // secret token. The type is enough to diagnose without leaking the secret.
            System.err.println("[AntiOPAbuse] Discord webhook error: "
                    + e.getClass().getSimpleName());
        }
    }

    // ─── HTTP layer ───────────────────────────────────────────────────────────

    /**
     * Opens an {@link HttpURLConnection}, writes the JSON body, and checks the
     * HTTP response code.  The response body is consumed and discarded to
     * ensure the connection is properly released.
     *
     * @param webhookUrl target Discord webhook URL
     * @param jsonBody   UTF-8 JSON string to POST
     * @throws Exception on any network or I/O error
     */
    private void post(String webhookUrl, String jsonBody) throws Exception {
        byte[] body = jsonBody.getBytes(StandardCharsets.UTF_8);

        HttpURLConnection conn = (HttpURLConnection) URI.create(webhookUrl)
                .toURL()
                .openConnection();

        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("Content-Length", String.valueOf(body.length));
        conn.setRequestProperty("User-Agent", "AntiOPAbuse-Plugin/1.0");
        conn.setDoOutput(true);
        conn.setConnectTimeout(5_000);
        conn.setReadTimeout(5_000);
        // Do NOT follow redirects: a 3xx could bounce a Discord URL to an internal
        // host (SSRF) and would not be re-validated by isAllowedWebhookUrl().
        conn.setInstanceFollowRedirects(false);

        try (OutputStream os = conn.getOutputStream()) {
            os.write(body);
        }

        int status = conn.getResponseCode();

        // Drain the response stream (required by HttpURLConnection)
        InputStream responseStream = (status >= 200 && status < 300)
                ? conn.getInputStream()
                : conn.getErrorStream();
        if (responseStream != null) {
            try (responseStream) {
                responseStream.transferTo(OutputStream.nullOutputStream());
            }
        }

        conn.disconnect();

        if (status < 200 || status >= 300) {
            // NEVER print the full webhook URL — the trailing path is a secret token.
            System.err.println("[AntiOPAbuse] Discord webhook returned HTTP " + status
                    + " (check discord.webhook-url).");
        }
    }

    // ─── JSON payload builder ─────────────────────────────────────────────────

    /**
     * Builds the Discord webhook JSON payload as a rich embed.
     *
     * <p>The embed contains:
     * <ul>
     *   <li>Title: ⚠ Command Detected</li>
     *   <li>Colour: from {@code discord.embed-color} (decimal)</li>
     *   <li>Field — Player (inline)</li>
     *   <li>Field — Command (full width)</li>
     *   <li>Timestamp: current UTC instant</li>
     * </ul>
     *
     * @param playerName actor display name
     * @param command    the detected command string
     * @return a valid JSON string ready to POST
     */
    private String buildPayload(String playerName, String command) {
        String username        = escapeJson(config.getDiscordUsername());
        int    color           = config.getDiscordEmbedColor();
        String escapedPlayer   = escapeJson(playerName);
        String escapedCommand  = escapeJson(command);
        String timestamp       = Instant.now().toString(); // ISO-8601, e.g. "2025-04-01T14:30:15.000Z"

        // Text-block with formatted substitutions — no external JSON library needed
        return """
                {
                    "username": "%s",
                    "embeds": [
                        {
                            "title": "\\u26A0 Command Detected",
                            "color": %d,
                            "fields": [
                                {
                                    "name": "Player",
                                    "value": "`%s`",
                                    "inline": true
                                },
                                {
                                    "name": "Command",
                                    "value": "`%s`",
                                    "inline": false
                                }
                            ],
                            "timestamp": "%s"
                        }
                    ]
                }
                """.formatted(username, color, escapedPlayer, escapedCommand, timestamp);
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    /**
     * Validates that {@code webhookUrl} is a genuine Discord webhook endpoint —
     * an {@code https://} URL whose host is (or is a sub-domain of) one of
     * Discord's known webhook hosts. This is an allowlist (SSRF defence): it
     * rejects {@code http://}, {@code file://}, IP-literal hosts, {@code localhost},
     * {@code 169.254.169.254} (cloud metadata), and every other internal target,
     * while permitting exactly the documented Discord use case.
     *
     * @param webhookUrl the configured URL (already non-blank)
     * @return {@code true} only for a well-formed https Discord webhook URL
     */
    static boolean isAllowedWebhookUrl(String webhookUrl) {
        final URL url;
        try {
            url = URI.create(webhookUrl.trim()).toURL();
        } catch (Exception e) {
            return false; // not even a parseable URL
        }

        // Scheme must be exactly https (blocks http/file/ftp/gopher/jar/...).
        if (!"https".equalsIgnoreCase(url.getProtocol())) return false;

        String host = url.getHost();
        if (host == null || host.isBlank()) return false;
        host = host.toLowerCase(Locale.ROOT);
        // Strip a trailing dot (FQDN form "discord.com." resolves the same).
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);

        // Host allowlist: the apex domain itself or any sub-domain of it
        // (covers canary./ptb./www. and discordapp.com legacy webhooks).
        for (String allowed : ALLOWED_WEBHOOK_HOSTS) {
            if (host.equals(allowed) || host.endsWith("." + allowed)) {
                return true;
            }
        }
        return false;
    }

    /** Discord's webhook host suffixes (apex domains). */
    private static final String[] ALLOWED_WEBHOOK_HOSTS = {
            "discord.com",
            "discordapp.com"
    };

    /**
     * Escapes the characters that have special meaning inside a JSON string value.
     * Handles backslash, double-quote, and common control characters.
     *
     * @param input raw string (may be {@code null})
     * @return JSON-safe string, never {@code null}
     */
    private static String escapeJson(String input) {
        if (input == null) return "";
        return input
                .replace("\\",  "\\\\")   // must be first
                .replace("\"",  "\\\"")
                .replace("\n",  "\\n")
                .replace("\r",  "\\r")
                .replace("\t",  "\\t")
                .replace("\b",  "\\b")
                .replace("\f",  "\\f");
    }
}
