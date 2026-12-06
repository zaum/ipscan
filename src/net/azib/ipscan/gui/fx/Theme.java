package net.azib.ipscan.gui.fx;

import javafx.scene.Scene;
import net.azib.ipscan.config.GUIConfig;
import net.azib.ipscan.config.Platform;

import java.util.logging.Logger;

/**
 * Applies the dark or the light variant of the application theme to a scene.
 *
 * <p>The theme can be forced from the preferences, or follow the operating
 * system (Windows 10/11 "app mode" setting).</p>
 */
public final class Theme {
    public static final String SYSTEM = "system";
    public static final String DARK = "dark";
    public static final String LIGHT = "light";

    static final Logger LOG = Logger.getLogger(Theme.class.getName());

    private Theme() {
    }

    /**
     * @return true if the light palette should be used for the given config
     */
    public static boolean isLight(GUIConfig guiConfig) {
        var theme = guiConfig.theme == null ? SYSTEM : guiConfig.theme;
        if (LIGHT.equals(theme)) return true;
        if (DARK.equals(theme)) return false;
        return isSystemLight();
    }

    /**
     * Replaces the stylesheets of the scene with the ones matching the configured theme.
     */
    public static void apply(Scene scene, GUIConfig guiConfig) {
        if (scene == null) return;
        scene.getStylesheets().clear();
        add(scene, "/css/cyberpunk.css");
        if (isLight(guiConfig)) {
            add(scene, "/css/cyberpunk-light.css");
        }
    }

    private static void add(Scene scene, String resource) {
        var url = Theme.class.getResource(resource);
        if (url != null) scene.getStylesheets().add(url.toExternalForm());
        else LOG.warning("Stylesheet not found: " + resource);
    }

    /**
     * Reads the Windows application theme mode from the registry.
     */
    private static boolean isSystemLight() {
        if (!Platform.WINDOWS) return false;
        try {
            var process = new ProcessBuilder("reg", "query",
                "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                "/v", "AppsUseLightTheme").redirectErrorStream(true).start();
            var output = new String(process.getInputStream().readAllBytes());
            process.waitFor();
            var idx = output.indexOf("AppsUseLightTheme");
            if (idx < 0) return false;
            var line = output.substring(idx);
            return line.contains("0x1");
        }
        catch (Exception e) {
            LOG.warning("Cannot read the system theme: " + e.getMessage());
            return false;
        }
    }
}
