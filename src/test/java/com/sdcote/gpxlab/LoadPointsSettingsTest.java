package com.sdcote.gpxlab;

import com.sdcote.gpxlab.ui.LoadPointsParametersDialog.Parameters;
import coyote.commons.cfg.Config;
import coyote.commons.cfg.ConfigUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Tests persisted settings for the Load Points task. */
class LoadPointsSettingsTest {
    /**
     * Verifies defaults, configuration serialization, list values, replacement, and unrelated-setting retention.
     *
     * @param directory isolated settings directory
     * @throws Exception if the configuration cannot be written or read
     */
    @Test
    void settingsRoundTrip(@TempDir Path directory) throws Exception {
        Config config = new Config();
        config.set("unrelated", "keep");
        LoadPoints.Settings defaults = LoadPoints.loadSettings(config);
        assertNull(defaults.path());
        assertNull(defaults.region());
        assertNull(defaults.symbol());
        assertTrue(defaults.tags().isEmpty());
        assertTrue(defaults.collections().isEmpty());

        Parameters parameters = new Parameters(directory.resolve("points.gpx"), "Québec", "Trailhead",
                List.of("bulk import", "reviewed"), List.of("North", "Favorites"));
        LoadPoints.saveSettings(config, parameters);
        Path settingsFile = directory.resolve("settings.json");
        ConfigUtil.writeConfig(config, settingsFile.toString());
        Config restored = ConfigUtil.readConfig(settingsFile.toString());
        LoadPoints.Settings settings = LoadPoints.loadSettings(restored);

        assertEquals(parameters.path(), settings.path());
        assertEquals(parameters.region(), settings.region());
        assertEquals(parameters.symbol(), settings.symbol());
        assertEquals(parameters.tags(), settings.tags());
        assertEquals(parameters.collections(), settings.collections());
        assertEquals("keep", restored.getString("unrelated"));

        Parameters replacement = new Parameters(parameters.path(), null, null, List.of("new tag"), List.of());
        LoadPoints.saveSettings(restored, replacement);
        LoadPoints.Settings replaced = LoadPoints.loadSettings(restored);
        assertNull(replaced.region());
        assertNull(replaced.symbol());
        assertEquals(List.of("new tag"), replaced.tags());
        assertTrue(replaced.collections().isEmpty());
    }
}