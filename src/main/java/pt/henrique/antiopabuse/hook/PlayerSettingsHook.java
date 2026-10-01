package pt.henrique.antiopabuse.hook;

import org.bukkit.Bukkit;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * PlayerSettingsHook — reflection-based bridge to the PlayerSettings plugin API.
 *
 * <p>The API instance is published by PlayerSettings in the Bukkit
 * {@code ServicesManager} under {@code pt.henrique.playersettings.api.PlayerSettingsApi};
 * this hook resolves it from there. If the plugin is absent the hook silently
 * degrades: all calls to {@link #getLanguage(UUID)} return {@code null} and callers
 * fall back to the global config language.
 *
 * <p>No hard compile-time dependency on PlayerSettings is introduced; the plugin
 * remains fully functional without it.
 */
public class PlayerSettingsHook {

    private boolean available = false;
    private Object  apiInstance = null;
    private Method  getLanguageMethod = null;

    // ─── Initialisation ──────────────────────────────────────────────────────

    /**
     * Attempt to locate and cache the PlayerSettings API via reflection.
     * Must be called once during {@code onEnable}.
     *
     * @param logger the plugin logger — used for info/warning messages only
     */
    public void init(Logger logger) {
        try {
            if (Bukkit.getPluginManager().getPlugin("PlayerSettings") == null) {
                logger.info("[AntiOPAbuse] PlayerSettings not found — using global language fallback.");
                return;
            }

            // Locate the API class
            Class<?> apiClass = Class.forName("pt.henrique.playersettings.api.PlayerSettingsApi");

            // Retrieve the provider registered by PlayerSettings in the ServicesManager
            var registration = Bukkit.getServicesManager().getRegistration(apiClass);
            if (registration == null || registration.getProvider() == null) {
                logger.info("[AntiOPAbuse] PlayerSettings API not registered — using global language fallback.");
                return;
            }
            apiInstance = registration.getProvider();

            // Cache the getLanguage(UUID) method for later calls
            getLanguageMethod = apiClass.getMethod("getLanguage", UUID.class);

            available = true;
            logger.info("[AntiOPAbuse] PlayerSettings hook initialised — per-player language enabled.");

        } catch (ClassNotFoundException ignored) {
            // PlayerSettings is not installed — silent graceful degradation
            logger.info("[AntiOPAbuse] PlayerSettings not found — using global language fallback.");
        } catch (Exception e) {
            logger.warning("[AntiOPAbuse] PlayerSettings hook failed to initialise: " + e.getMessage()
                    + " — falling back to global language.");
        }
    }

    // ─── API ─────────────────────────────────────────────────────────────────

    /**
     * Returns {@code true} when the PlayerSettings API was found and linked
     * successfully.
     */
    public boolean isAvailable() {
        return available;
    }

    /**
     * Returns the language code stored in PlayerSettings for the given player,
     * or {@code null} if unavailable.
     *
     * <p>Example return values: {@code "en_US"}, {@code "pt_PT"}, {@code "fr_FR"}.
     *
     * @param playerUuid the player's UUID
     * @return locale string or {@code null}
     */
    public String getLanguage(UUID playerUuid) {
        if (!available || apiInstance == null || getLanguageMethod == null) {
            return null;
        }
        try {
            Object result = getLanguageMethod.invoke(apiInstance, playerUuid);
            return (result != null) ? result.toString() : null;
        } catch (Exception e) {
            // Reflection call failed; degrade silently
            return null;
        }
    }
}

