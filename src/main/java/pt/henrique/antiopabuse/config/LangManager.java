package pt.henrique.antiopabuse.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import pt.henrique.antiopabuse.AntiOPAbuse;
import pt.henrique.antiopabuse.hook.PlayerSettingsHook;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * LangManager — multi-locale message provider.
 *
 * <h2>Locale resolution order</h2>
 * <ol>
 *   <li>Per-player language returned by {@link PlayerSettingsHook} (when available)</li>
 *   <li>Global language set in {@code config.yml → language}</li>
 *   <li>Hard-coded fallback locale {@code en_US}</li>
 *   <li>Return the raw key if nothing is found (never throws)</li>
 * </ol>
 *
 * <h2>Placeholders</h2>
 * <p>Lang strings support both MiniMessage tags and {@code {placeholder}} tokens.
 * The special {@code {prefix}} token is resolved to the {@code prefix} key of the
 * same locale before any other placeholder substitution.
 *
 * <h2>Thread safety</h2>
 * <p>After construction, all fields are immutable until {@link #reload()} is called
 * on the main thread. Do not call {@code reload()} asynchronously.
 */
public class LangManager {

    // ─── Supported locales ───────────────────────────────────────────────────
    // pt_PT first: it is the default/fallback locale for this Portuguese-first plugin.
    private static final String[] SUPPORTED_LOCALES = {"pt_PT", "en_US", "fr_FR"};
    private static final String   FALLBACK_LOCALE   = "pt_PT";

    // ─── Dependencies ────────────────────────────────────────────────────────
    private final AntiOPAbuse     plugin;
    private final PlayerSettingsHook settingsHook;
    private final MiniMessage     mm = MiniMessage.miniMessage();

    /**
     * Outer key = locale code (e.g. "en_US").
     * Inner key = flattened YAML path (e.g. "command.reloaded").
     * Inner value = raw MiniMessage string with {placeholders}.
     */
    private final Map<String, Map<String, String>> locales = new HashMap<>();

    /**
     * Same shape as {@link #locales}, but read from the copies bundled in the JAR
     * rather than from disk. A lang file written by an earlier version does not
     * contain keys added later, and {@code saveResource} never overwrites it; without
     * this map those keys would render as the raw key name in chat.
     */
    private final Map<String, Map<String, String>> bundled = new HashMap<>();

    // ─── Constructor ─────────────────────────────────────────────────────────

    public LangManager(AntiOPAbuse plugin, PlayerSettingsHook settingsHook) {
        this.plugin       = plugin;
        this.settingsHook = settingsHook;
        reload();
    }

    // ─── Reload ──────────────────────────────────────────────────────────────

    /**
     * Clears the cache and re-reads all lang files from disk.
     * Safe to call after {@code plugin.reloadConfig()}.
     */
    public void reload() {
        locales.clear();
        bundled.clear();
        for (String locale : SUPPORTED_LOCALES) {
            loadLocale(locale);
        }
    }

    // ─── Internal loading ────────────────────────────────────────────────────

    /**
     * Saves the default lang file from the JAR (if missing on disk),
     * then loads it into the locales cache.
     */
    private void loadLocale(String locale) {
        // Ensure the lang/ directory exists inside the plugin data folder
        File langDir = new File(plugin.getDataFolder(), "lang");
        if (!langDir.exists() && !langDir.mkdirs()) {
            plugin.getLogger().warning("[AntiOPAbuse] Failed to create lang/ directory.");
        }

        File langFile = new File(langDir, locale + ".yml");

        // Extract default from JAR only when the file does not exist yet
        if (!langFile.exists()) {
            plugin.saveResource("lang/" + locale + ".yml", false);
        }

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(langFile);

        Map<String, String> entries = new HashMap<>();
        flattenSection(yaml, "", entries);
        locales.put(locale, entries);

        loadBundledLocale(locale);

        plugin.getLogger().info("[AntiOPAbuse] Loaded language: " + locale
                + " (" + entries.size() + " entries)");
    }

    /** Reads the JAR copy of a lang file into {@link #bundled}. */
    private void loadBundledLocale(String locale) {
        try (java.io.InputStream in = plugin.getResource("lang/" + locale + ".yml")) {
            if (in == null) return;
            try (java.io.Reader reader = new java.io.InputStreamReader(
                    in, java.nio.charset.StandardCharsets.UTF_8)) {
                Map<String, String> entries = new HashMap<>();
                flattenSection(YamlConfiguration.loadConfiguration(reader), "", entries);
                bundled.put(locale, entries);
            }
        } catch (java.io.IOException e) {
            plugin.getLogger().warning("[AntiOPAbuse] Could not read bundled lang/"
                    + locale + ".yml: " + e.getMessage());
        }
    }

    /**
     * Recursively flattens a {@link org.bukkit.configuration.ConfigurationSection}
     * into a {@code Map<String, String>} using dot-separated keys.
     *
     * <p>Example: {@code command.reloaded} → {@code "<green>Reloaded..."}.
     */
    private void flattenSection(org.bukkit.configuration.ConfigurationSection section,
                                 String prefix,
                                 Map<String, String> out) {
        for (String key : section.getKeys(false)) {
            String fullKey = prefix.isEmpty() ? key : prefix + "." + key;
            if (section.isConfigurationSection(key)) {
                org.bukkit.configuration.ConfigurationSection child = section.getConfigurationSection(key);
                if (child != null) flattenSection(child, fullKey, out);
            } else {
                out.put(fullKey, section.getString(key, ""));
            }
        }
    }

    // ─── Raw string retrieval (with fallback chain) ───────────────────────────

    /**
     * Returns the raw (unparsed) string for {@code key} in the given locale,
     * walking the fallback chain: locale → global config locale → en_US → key.
     */
    private String getRaw(String locale, String key) {
        // 1. Requested locale
        Map<String, String> map = locales.get(locale);
        if (map != null && map.containsKey(key)) return map.get(key);

        // 2. Global config locale
        String globalLocale = plugin.getConfigManager().getLanguage();
        if (!globalLocale.equals(locale)) {
            map = locales.get(globalLocale);
            if (map != null && map.containsKey(key)) return map.get(key);
        }

        // 3. Hard-coded en_US fallback
        if (!FALLBACK_LOCALE.equals(locale) && !FALLBACK_LOCALE.equals(globalLocale)) {
            map = locales.get(FALLBACK_LOCALE);
            if (map != null && map.containsKey(key)) return map.get(key);
        }

        // 4. JAR copy, in the same order. Covers keys added by a newer version that
        //    are absent from the lang files already on disk.
        for (String candidate : new String[]{locale, globalLocale, FALLBACK_LOCALE}) {
            map = bundled.get(candidate);
            if (map != null && map.containsKey(key)) return map.get(key);
        }

        // 5. Return the key itself as last resort
        return key;
    }

    // ─── Locale resolution ───────────────────────────────────────────────────

    /**
     * Determines the best locale for the given player:
     * PlayerSettings result → global config locale.
     */
    private String resolveLocale(Player player) {
        if (settingsHook.isAvailable()) {
            String locale = settingsHook.getLanguage(player.getUniqueId());
            if (locale != null && locales.containsKey(locale)) {
                return locale;
            }
        }
        return plugin.getConfigManager().getLanguage();
    }

    // ─── Public parse / send API ─────────────────────────────────────────────

    /**
     * Parses the lang entry identified by {@code key} for the given locale
     * and applies all placeholder replacements.
     *
     * <p>The special {@code {prefix}} token is resolved first so that every
     * message automatically inherits the correct prefix string.
     *
     * @param locale       locale code, e.g. {@code "en_US"}
     * @param key          flattened key, e.g. {@code "command.reloaded"}
     * @param replacements zero or more {@code String[2]} arrays: {@code {"placeholder", "value"}}
     * @return parsed Adventure {@link Component}
     */
    public Component parse(String locale, String key, String[]... replacements) {
        String raw = getRaw(locale, key);

        // Resolve {prefix} from the same locale before anything else
        if (raw.contains("{prefix}")) {
            raw = raw.replace("{prefix}", getRaw(locale, "prefix"));
        }

        // Apply all caller-supplied placeholder substitutions.
        // Values may be attacker-controlled (e.g. the detected command string, or a
        // Bedrock/Geyser player name): escape MiniMessage tags so they can never
        // inject <click>/<hover>/formatting into the broadcast and forge the audit line.
        for (String[] pair : replacements) {
            if (pair.length == 2) {
                String value = (pair[1] == null) ? "" : mm.escapeTags(pair[1]);
                raw = raw.replace("{" + pair[0] + "}", value);
            }
        }

        return mm.deserialize(raw);
    }

    // ─── Convenience overloads ───────────────────────────────────────────────

    /**
     * Returns a {@link Component} for a {@link Player} using their resolved locale.
     *
     * @param player       the recipient (used only for locale resolution)
     * @param key          message key
     * @param replacements placeholder pairs
     */
    public Component parse(Player player, String key, String[]... replacements) {
        return parse(resolveLocale(player), key, replacements);
    }

    /**
     * Returns a {@link Component} using the global config locale.
     *
     * @param key          message key
     * @param replacements placeholder pairs
     */
    public Component parse(String key, String[]... replacements) {
        return parse(plugin.getConfigManager().getLanguage(), key, replacements);
    }

    // ─── Send helpers ────────────────────────────────────────────────────────

    /**
     * Parses and sends a message to a {@link Player} in their own locale.
     *
     * @param player       the recipient
     * @param key          message key
     * @param replacements placeholder pairs
     */
    public void send(Player player, String key, String[]... replacements) {
        player.sendMessage(parse(resolveLocale(player), key, replacements));
    }

    /**
     * Parses and sends a message to any {@link CommandSender}.
     * Players receive the message in their own locale; console uses the global locale.
     *
     * @param sender       the recipient
     * @param key          message key
     * @param replacements placeholder pairs
     */
    public void send(CommandSender sender, String key, String[]... replacements) {
        if (sender instanceof Player player) {
            send(player, key, replacements);
        } else {
            // Console sender — use global config locale
            sender.sendMessage(parse(plugin.getConfigManager().getLanguage(), key, replacements));
        }
    }
}



