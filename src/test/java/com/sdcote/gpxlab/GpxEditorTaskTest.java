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
        Config editorSettings = new Config();
        editorSettings.put("undoLimit", "24");
        editorSettings.put("futureSetting", "preserve");
        config.put("GpxEditor", editorSettings);
        Path input = Path.of("/tmp/sample.gpx");

        GpxEditorTask.saveSettings(config, new GpxEditorTask.Settings(input));

        assertEquals(input, GpxEditorTask.loadSettings(config).input());
        assertEquals("keep", config.getString("unrelated"));
        assertEquals("24", config.getSection("GpxEditor").getString("undoLimit"));
        assertEquals("preserve", config.getSection("GpxEditor").getString("futureSetting"));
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

    /** Verifies the undo-history configuration defaults to 99 and accepts nonnegative integer limits. */
    @Test
    void readsValidUndoHistoryLimitsAndUsesTheDefaultForInvalidValues() throws Exception {
        Config config = new Config();
        assertEquals(99, GpxEditorTask.undoHistoryLimit(config));
        Config editorSettings = new Config();
        editorSettings.put("undoLimit", "0");
        config.put("GpxEditor", editorSettings);
        assertEquals(0, GpxEditorTask.undoHistoryLimit(config));
        editorSettings.put("undoLimit", "12");
        config.put("GpxEditor", editorSettings);
        assertEquals(12, GpxEditorTask.undoHistoryLimit(config));
        editorSettings.put("undoLimit", "-1");
        config.put("GpxEditor", editorSettings);
        assertEquals(99, GpxEditorTask.undoHistoryLimit(config));
        editorSettings.put("undoLimit", "unlimited");
        config.put("GpxEditor", editorSettings);
        assertEquals(99, GpxEditorTask.undoHistoryLimit(config));
    }
}