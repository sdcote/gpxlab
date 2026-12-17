package com.sdcote.gpxlab;

import com.sdcote.gpxlab.poi.BoundingBox;
import com.sdcote.gpxlab.ui.GetPointsParametersDialog.Parameters;
import coyote.commons.cfg.Config;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GetPointsSettingsTest {
    @Test
    void normalizesCriteriaAndRequiresAtLeastOne() {
        assertThrows(IllegalArgumentException.class, () -> new Parameters(" ", null, List.of(), List.of(), null));
        Parameters parameters = new Parameters("  Ohio  ", " ", List.of(" a ", "a", " "), List.of(), null);
        assertEquals("Ohio", parameters.region());
        assertNull(parameters.symbol());
        assertEquals(List.of("a"), parameters.tags());
        assertThrows(UnsupportedOperationException.class, () -> parameters.tags().add("b"));
    }

    @Test
    void savesAndReplacesCriteriaWithoutRemovingOtherSettings() {
        Config config = new Config();
        Config section = new Config();
        section.put("other", "keep");
        config.put("GetPoints", section);
        BoundingBox box = new BoundingBox(-10, -20, 30, 40);
        Parameters parameters = new Parameters("Québec", "gpxlab:utf8:test", List.of("café", "a,b"),
                List.of("été"), box);
        GetPointsSettings.save(config, parameters);
        GetPointsSettings loaded = GetPointsSettings.load(config);
        assertEquals(parameters.region(), loaded.region());
        assertEquals(parameters.symbol(), loaded.symbol());
        assertEquals(parameters.tags(), loaded.tags());
        assertEquals(parameters.collections(), loaded.collections());
        assertEquals(box, loaded.bounds());
        GetPointsSettings.save(config, new Parameters(null, "x", List.of(), List.of(), null));
        loaded = GetPointsSettings.load(config);
        assertNull(loaded.region());
        assertNull(loaded.bounds());
        assertTrue(loaded.tags().isEmpty());
        assertEquals("keep", new Config((coyote.commons.dataframe.DataFrame) config.get("GetPoints")).getString("other"));
    }

    @Test
    void toleratesMissingAndInvalidBounds() {
        assertEquals(new GetPointsSettings(null, null, List.of(), List.of(), null), GetPointsSettings.load(null));
        Config config = new Config();
        Config section = new Config();
        section.put("region", "Ohio");
        section.put("minLat", "NaN");
        section.put("minLon", "0");
        section.put("maxLat", "1");
        section.put("maxLon", "2");
        config.put("GetPoints", section);
        assertNull(GetPointsSettings.load(config).bounds());
        assertEquals("Ohio", GetPointsSettings.load(config).region());
    }

    /** Text criteria are individually sufficient, normalized, persisted, and cleared when omitted. */
    @Test
    void persistsTextCriteriaAndAcceptsEachAlone() {
        Config config = new Config();
        Parameters parameters = new Parameters("  café  ", "  gpxlab:utf8:text  ", " Water ",
                null, null, List.of(), List.of(), null);
        GetPointsSettings.save(config, parameters);
        GetPointsSettings loaded = GetPointsSettings.load(config);
        assertEquals("café", loaded.name());
        assertEquals("gpxlab:utf8:text", loaded.description());
        assertEquals("Water", loaded.comment());
        assertEquals("only", new Parameters(" only ", null, null, null, null, List.of(), List.of(), null).name());
        assertEquals("only", new Parameters(null, " only ", null, null, null, List.of(), List.of(), null).description());
        assertEquals("only", new Parameters(null, null, " only ", null, null, List.of(), List.of(), null).comment());
        assertThrows(IllegalArgumentException.class,
                () -> new Parameters(" ", " ", " ", null, null, List.of(), List.of(), null));
        GetPointsSettings.save(config, new Parameters(null, null, null, "Ohio", null, List.of(), List.of(), null));
        loaded = GetPointsSettings.load(config);
        assertNull(loaded.name());
        assertNull(loaded.description());
        assertNull(loaded.comment());
    }
}