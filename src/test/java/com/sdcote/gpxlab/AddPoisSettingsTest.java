package com.sdcote.gpxlab;

import com.sdcote.gpxlab.ui.AddPoisParametersDialog;
import coyote.commons.cfg.Config;
import coyote.commons.cfg.ConfigUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AddPoisSettingsTest {
    /** Checks defaults, persistence, replacement, and preservation of unrelated settings. */
    @Test
    void settingsRoundTrip(@TempDir Path directory) throws Exception {
        List<String> sources = List.of("First", "Second");
        Config config = new Config();
        config.set("unrelated", "keep");
        var defaults = AddPois.loadSettings(config, sources);
        assertNull(defaults.input());
        assertNull(defaults.output());
        assertNull(defaults.sourceNames());
        assertEquals(1.5, defaults.margin());
        assertFalse(defaults.addAnonymous());
        var parameters = new AddPoisParametersDialog.Parameters(directory.resolve("in.gpx"),
                directory.resolve("out.gpx"), List.of("Second"), 2.75, true, true);
        AddPois.saveSettings(config, parameters, sources);
        Path file = directory.resolve("config.json");
        ConfigUtil.writeConfig(config, file.toString());
        Config restored = ConfigUtil.readConfig(file.toString());
        var settings = AddPois.loadSettings(restored, sources);
        assertEquals(parameters.path(), settings.input());
        assertEquals(parameters.outputPath(), settings.output());
        assertEquals(parameters.sourceNames(), settings.sourceNames());
        assertEquals(parameters.margin(), settings.margin());
        assertTrue(settings.addAnonymous());
        assertEquals("keep", restored.getString("unrelated"));
        AddPois.saveSettings(restored, new AddPoisParametersDialog.Parameters(parameters.path(),
                parameters.outputPath(), List.of("First"), 0, false, false), sources);
        assertEquals(List.of("First"), AddPois.loadSettings(restored, sources).sourceNames());
        assertEquals(0, AddPois.loadSettings(restored, sources).margin());
        assertFalse(AddPois.loadSettings(restored, sources).addAnonymous());
    }
}