package com.sdcote.gpxlab;

import coyote.commons.cfg.Config;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class GpxEditorTaskTest {
    /** Stores and reloads an executed file choice without changing unrelated settings. */
    @Test
    void storesLastExecutedInputAndPreservesOtherConfiguration() {
        Config config = new Config();
        config.put("unrelated", "keep");
        Path input = Path.of("/tmp/sample.gpx");

        GpxEditorTask.saveSettings(config, new GpxEditorTask.Settings(input));

        assertEquals(input, GpxEditorTask.loadSettings(config).input());
        assertEquals("keep", config.getString("unrelated"));
    }

    /** Removes empty task settings without disturbing unrelated configuration values. */
    @Test
    void removesClearedEditorSettingAndKeepsOtherSettings() {
        Config config = new Config();
        GpxEditorTask.saveSettings(config, new GpxEditorTask.Settings(Path.of("/tmp/sample.gpx")));

        GpxEditorTask.saveSettings(config, new GpxEditorTask.Settings(null));

        assertNull(GpxEditorTask.loadSettings(config).input());
        assertNull(config.get("GpxEditor"));
    }
}