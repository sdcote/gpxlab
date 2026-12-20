package com.sdcote.gpxlab;

import coyote.commons.cfg.Config;
import coyote.commons.dataframe.DataFrame;
import com.sdcote.gpxlab.editor.GpxDocument;
import com.sdcote.gpxlab.ui.GpxEditorDialog;
import com.sdcote.gpxlab.ui.GpxEditorParametersDialog;
import javafx.scene.control.Alert;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Objects;

/** Launcher task for loading and visually editing a GPX file. */
public final class GpxEditorTask {
    private static final String SECTION = "GpxEditor";
    private static final String INPUT = "input";
    private static final String UNDO_LIMIT = "undoLimit";
    public static final int DEFAULT_UNDO_HISTORY_LIMIT = GpxDocument.DEFAULT_MAP_MOVE_HISTORY_LIMIT;

    /** Prevents construction of this launcher-only task class. */
    private GpxEditorTask() { }

    /** Prompts for a GPX input, remembers only confirmed values, and opens the editor. */
    public static void display() {
        Settings saved = loadSettings(GPXLab.CONFIG);
        new GpxEditorParametersDialog(null, saved.input()).showAndWait().ifPresent(parameters -> {
            Settings settings = new Settings(parameters.input());
            saveSettings(GPXLab.CONFIG, settings);
            GPXLab.saveConfig();
            try {
                GpxDocument document = GpxDocument.read(parameters.input());
                document.setMapMoveHistoryLimit(undoHistoryLimit(GPXLab.CONFIG));
                new GpxEditorDialog(parameters.input(), document).show();
            } catch (IOException | RuntimeException exception) {
                Alert error = new Alert(Alert.AlertType.ERROR);
                error.setTitle("GPX Editor");
                error.setHeaderText("Could not open the GPX file");
                error.setContentText(exception.getMessage());
                error.showAndWait();
            }
        });
    }

    /** Loads the previously executed input path without changing configuration. */
    public static Settings loadSettings(Config config) {
        if (config == null || !(config.get(SECTION) instanceof DataFrame frame)) return new Settings(null);
        String value = new Config(frame).getString(INPUT);
        if (value == null || value.isBlank()) return new Settings(null);
        try {
            return new Settings(Path.of(value));
        } catch (InvalidPathException exception) {
            return new Settings(null);
        }
    }

    /** Returns the configured map-move history size, or the default when the setting is absent or invalid.
     *
     * @param config global application configuration, or null when configuration has not been loaded
     * @return nonnegative history size; zero disables map-move undo
     */
    public static int undoHistoryLimit(Config config) {
        if (config == null) return DEFAULT_UNDO_HISTORY_LIMIT;
        Config section = config.getSection(SECTION);
        if (section == null) return DEFAULT_UNDO_HISTORY_LIMIT;
        try {
            int limit = Integer.parseInt(section.getString(UNDO_LIMIT));
            return limit < 0 ? DEFAULT_UNDO_HISTORY_LIMIT : limit;
        } catch (NumberFormatException exception) {
            return DEFAULT_UNDO_HISTORY_LIMIT;
        }
    }

    /** Stores a selected input path while preserving other GPX Editor settings and configuration sections. */
    public static void saveSettings(Config config, Settings settings) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(settings, "settings");
        Config section = config.getSection(SECTION);
        if (section == null) section = new Config();
        section.removeAll(INPUT);
        if (settings.input() != null) {
            section.put(INPUT, settings.input().toString());
        }
        if (section.getFields().isEmpty()) {
            config.removeAll(SECTION);
        } else {
            config.removeAll(SECTION);
            config.put(SECTION, section);
        }
    }

    /** Stores the last GPX file selected by an accepted Execute action. */
    public record Settings(Path input) { }

    /** Stores the validated input path returned by the parameter dialog. */
    public record Parameters(Path input) {
        /** Requires a selected input file. */
        public Parameters {
            Objects.requireNonNull(input, "input");
        }
    }
}