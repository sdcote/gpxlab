package com.sdcote.gpxlab;

import com.sdcote.gpxlab.ui.AnonymousPointsParametersDialog.Mode;
import coyote.commons.cfg.Config;
import coyote.commons.dataframe.DataFrame;
import coyote.commons.log.Log;

import java.util.Objects;

/** Persistence for the last executed Anonymous Points parameters. */
public final class AnonymousPointsSettings {
    private static final String SECTION_NAME = "AnonymousPoints";
    private static final String MODE_KEY = "mode";
    private static final String EXCLUDE_DESCRIPTIVE_KEY = "excludeDescriptive";

    private AnonymousPointsSettings() { }

    /** Parameters restored from the global application configuration. */
    public record Settings(Mode mode, boolean excludeDescriptive) {
        /**
         * Validates the selected processing mode.
         *
         * @throws NullPointerException if mode is null
         */
        public Settings {
            Objects.requireNonNull(mode, "mode");
        }
    }

    /**
     * Loads saved parameters, defaulting to report-only mode and including all anonymous points.
     *
     * @param config global configuration, or null when no configuration is available
     * @return restored settings or safe defaults
     */
    public static Settings load(Config config) {
        if (config == null || !(config.get(SECTION_NAME) instanceof DataFrame frame)) {
            return new Settings(Mode.REPORT_ONLY, false);
        }
        Config section = new Config(frame);
        Mode mode = readMode(section.getString(MODE_KEY));
        String excludeValue = section.getString(EXCLUDE_DESCRIPTIVE_KEY);
        boolean excludeDescriptive = false;
        if (excludeValue != null) {
            if ("true".equalsIgnoreCase(excludeValue) || "false".equalsIgnoreCase(excludeValue)) {
                excludeDescriptive = Boolean.parseBoolean(excludeValue);
            } else {
                Log.append(Log.WARN_EVENTS, "Ignoring invalid saved Anonymous Points exclusion setting");
            }
        }
        return new Settings(mode, excludeDescriptive);
    }

    /**
     * Saves the executed parameters while preserving unrelated values in the section.
     *
     * @param config global configuration to update
     * @param settings executed parameters
     * @throws NullPointerException if config or settings is null
     */
    public static void save(Config config, Settings settings) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(settings, "settings");
        Config section = config.get(SECTION_NAME) instanceof DataFrame frame ? new Config(frame) : new Config();
        section.removeAll(MODE_KEY);
        section.removeAll(EXCLUDE_DESCRIPTIVE_KEY);
        section.put(MODE_KEY, settings.mode().name());
        section.put(EXCLUDE_DESCRIPTIVE_KEY, settings.excludeDescriptive());
        config.removeAll(SECTION_NAME);
        config.put(SECTION_NAME, section);
    }

    /**
     * Parses a saved mode, using the non-destructive default when the value is absent or invalid.
     *
     * @param value saved enum name
     * @return valid mode or report-only mode
     */
    private static Mode readMode(String value) {
        if (value == null) return Mode.REPORT_ONLY;
        try {
            return Mode.valueOf(value);
        } catch (IllegalArgumentException exception) {
            Log.append(Log.WARN_EVENTS, "Ignoring invalid saved Anonymous Points mode");
            return Mode.REPORT_ONLY;
        }
    }
}