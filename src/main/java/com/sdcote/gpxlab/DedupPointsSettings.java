package com.sdcote.gpxlab;

import com.sdcote.gpxlab.ui.DedupPointsParametersDialog.Mode;
import coyote.commons.cfg.Config;
import coyote.commons.dataframe.DataFrame;
import coyote.commons.log.Log;

import java.util.Objects;

/** Persistence for the last executed Dedup Points mode. */
public final class DedupPointsSettings {
    private DedupPointsSettings() { }

    public static Mode load(Config config) {
        if (config == null || !(config.get("DedupPoints") instanceof DataFrame frame)) return Mode.REPORT_ONLY;
        String value = new Config(frame).getString("mode");
        if (value == null) return Mode.REPORT_ONLY;
        try {
            return Mode.valueOf(value);
        } catch (IllegalArgumentException ex) {
            Log.append(Log.WARN_EVENTS, "Ignoring invalid saved Dedup Points mode");
            return Mode.REPORT_ONLY;
        }
    }

    public static void save(Config config, Mode mode) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(mode, "mode");
        Config section = config.get("DedupPoints") instanceof DataFrame frame ? new Config(frame) : new Config();
        section.removeAll("mode");
        section.put("mode", mode.name());
        config.removeAll("DedupPoints");
        config.put("DedupPoints", section);
    }
}