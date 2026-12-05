package com.sdcote.gpxlab;

import coyote.commons.cfg.Config;
import coyote.commons.dataframe.DataFrame;
import com.sdcote.gpxlab.ui.KmlToGpxParametersDialog;
import io.jenetics.jpx.GPX;
import javafx.application.Platform;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.function.BiConsumer;

/** Launcher task for converting KML files into standard GPX 1.1 documents. */
public final class KmlToGpxTask {
    private static final String SECTION = "KmlToGpx";
    private static final String INPUT = "input";
    private static final String OUTPUT = "output";
    private static final String STATUS_TITLE = "KML to GPX Status";
    private static final String ERROR_TITLE = "KML to GPX Error";

    /**
     * Saved input and output paths; null values indicate no previous execution.
     *
     * @param input remembered KML input path, or null
     * @param output remembered GPX output path, or null
     */
    public record Settings(Path input, Path output) { }

    /** Prevents construction of the launcher-only task class. */
    private KmlToGpxTask() { }

    /** Displays the input dialog, saves only confirmed values, and starts conversion in a worker. */
    public static void display() {
        Settings settings = loadSettings(GPXLab.CONFIG);
        var dialog = new KmlToGpxParametersDialog(null, settings.input(), settings.output());
        dialog.showAndWait().ifPresent(parameters -> {
            saveSettings(GPXLab.CONFIG, new Settings(parameters.input(), parameters.output()));
            GPXLab.saveConfig();
            StatusDialog status = new StatusDialog(STATUS_TITLE);
            status.update(0, "Preparing to convert " + parameters.input());
            status.show();
            Thread worker = new Thread(() -> run(parameters, status), "gpx-kml-to-gpx");
            worker.setDaemon(true);
            worker.start();
        });
    }

    /**
     * Loads remembered paths without changing the master configuration.
     *
     * @param config master configuration, or null
     * @return saved paths or empty defaults
     */
    public static Settings loadSettings(Config config) {
        if (config == null || !(config.get(SECTION) instanceof DataFrame frame)) return new Settings(null, null);
        Config section = new Config(frame);
        return new Settings(readPath(section.getString(INPUT)), readPath(section.getString(OUTPUT)));
    }

    /**
     * Stores paths following an accepted Execute action while preserving unrelated configuration values.
     *
     * @param config master configuration
     * @param settings confirmed paths to save
     */
    public static void saveSettings(Config config, Settings settings) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(settings, "settings");
        Config section = config.get(SECTION) instanceof DataFrame frame ? new Config(frame) : new Config();
        section.removeAll(INPUT);
        section.removeAll(OUTPUT);
        if (settings.input() != null) section.put(INPUT, settings.input().toString());
        if (settings.output() != null) section.put(OUTPUT, settings.output().toString());
        config.removeAll(SECTION);
        if (settings.input() != null || settings.output() != null) config.put(SECTION, section);
    }

    /**
     * Converts a KML file to a GPX object and publishes it only after conversion and serialization succeed.
     *
     * @param input readable KML file
     * @param output GPX destination
     * @param overwrite whether replacement of an existing destination was approved
     * @param options conversion policies
     * @param progress conversion progress callback; may throw to cancel before publishing
     * @return destination path
     * @throws IOException if input, conversion, serialization, or publication fails
     */
    public static Path execute(Path input, Path output, boolean overwrite, KmlConversionOptions options,
                               BiConsumer<Double, String> progress) throws IOException {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(progress, "progress");
        Path source = input.toAbsolutePath().normalize();
        Path destination = output.toAbsolutePath().normalize();
        if (source.equals(destination) || (Files.exists(source) && Files.exists(destination) &&
                Files.isSameFile(source, destination))) {
            throw new IOException("The output file must be different from the input file");
        }
        if (Files.exists(destination) && !overwrite) throw new FileAlreadyExistsException(destination.toString());
        Path parent = destination.getParent();
        if (parent == null || !Files.isDirectory(parent) || !Files.isWritable(parent)) {
            throw new IOException("The output directory is not writable: " + parent);
        }

        progress.accept(0.02, "Reading KML from " + source);
        Path temporary = Files.createTempFile(parent, ".gpxlab-kml-", ".gpx");
        try {
            GPX gpx = KmlToGpx.convert(source, options,
                    (fraction, message) -> progress.accept(0.05 + fraction * 0.75, message));
            progress.accept(0.92, "Writing GPX to a temporary file");
            KmlToGpx.write(gpx, temporary);
            progress.accept(0.98, "Publishing completed GPX file");
            if (overwrite) {
                try {
                    Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                } catch (java.nio.file.AtomicMoveNotSupportedException exception) {
                    Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
                }
            } else {
                Files.move(temporary, destination);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
        progress.accept(1.0, "Finished converting " + source.getFileName());
        return destination;
    }

    /**
     * Suggests a sibling GPX filename by replacing the input's final extension.
     *
     * @param input KML file path
     * @return sibling path ending in {@code .gpx}
     */
    public static Path suggestedOutput(Path input) {
        Objects.requireNonNull(input, "input");
        Path filenamePath = input.getFileName();
        if (filenamePath == null) throw new IllegalArgumentException("Input path must include a filename");
        String filename = filenamePath.toString();
        int extension = filename.lastIndexOf('.');
        if (extension <= 0) extension = filename.length();
        return input.resolveSibling(filename.substring(0, extension) + ".gpx");
    }

    /**
     * Runs the task and coordinates final status or error dialogs on the JavaFX thread.
     *
     * @param parameters validated file and overwrite parameters
     * @param status visible status dialog
     */
    private static void run(KmlToGpxParametersDialog.Parameters parameters, StatusDialog status) {
        try {
            Path output = execute(parameters.input(), parameters.output(), parameters.overwriteApproved(),
                    KmlConversionOptions.defaults(), (progress, message) -> {
                        if (!message.startsWith("Finished") && status.isCanceled()) throw new CancellationException();
                        status.update(progress, message);
                    });
            status.complete("Completed: " + output);
        } catch (CancellationException canceled) {
            status.complete("KML conversion canceled");
        } catch (Exception exception) {
            status.fail("KML conversion failed");
            Platform.runLater(() -> {
                ErrorDialog error = ErrorDialog.show(status, ERROR_TITLE,
                        ErrorDialog.determineRootCause(exception), exception);
                error.setOnHidden(event -> status.close());
            });
        }
    }

    /**
     * Converts stored configuration text into a path, ignoring absent or invalid values.
     *
     * @param value persisted path text
     * @return path or null
     */
    private static Path readPath(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Path.of(value);
        } catch (InvalidPathException exception) {
            return null;
        }
    }
}