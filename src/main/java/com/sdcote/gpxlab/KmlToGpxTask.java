package com.sdcote.gpxlab;

import coyote.commons.cfg.Config;
import coyote.commons.dataframe.DataFrame;
import com.sdcote.gpxlab.ui.KmlToGpxParametersDialog;
import io.jenetics.jpx.GPX;
import javafx.application.Platform;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
    private static final String GENERATE_FRONTMATTER = "generateFrontmatter";
    private static final String STATUS_TITLE = "KML to GPX Status";
    private static final String ERROR_TITLE = "KML to GPX Error";

    /**
     * Saved input and output paths; null values indicate no previous execution.
     *
     * @param input remembered KML input path, or null
     * @param output remembered GPX output path, or null
     * @param generateFrontmatter whether YAML waypoint output was selected
     */
    public record Settings(Path input, Path output, boolean generateFrontmatter) {
        /** Retains compatibility for callers which only store the original two file paths. */
        public Settings(Path input, Path output) {
            this(input, output, false);
        }
    }

    /**
     * Published destinations produced from the same conversion.
     *
     * @param gpxOutput generated GPX path
     * @param frontmatterOutput generated YAML path, or null when YAML generation was disabled
     */
    public record ExecutionResult(Path gpxOutput, Path frontmatterOutput) { }

    /** Prevents construction of the launcher-only task class. */
    private KmlToGpxTask() { }

    /** Displays the input dialog, saves only confirmed values, and starts conversion in a worker. */
    public static void display() {
        Settings settings = loadSettings(GPXLab.CONFIG);
        var dialog = new KmlToGpxParametersDialog(null, settings.input(), settings.output(),
                settings.generateFrontmatter());
        dialog.showAndWait().ifPresent(parameters -> {
            saveSettings(GPXLab.CONFIG, new Settings(parameters.input(), parameters.output(),
                    parameters.generateFrontmatter()));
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
        return new Settings(readPath(section.getString(INPUT)), readPath(section.getString(OUTPUT)),
                Boolean.parseBoolean(section.getString(GENERATE_FRONTMATTER)));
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
        section.removeAll(GENERATE_FRONTMATTER);
        if (settings.input() != null) section.put(INPUT, settings.input().toString());
        if (settings.output() != null) section.put(OUTPUT, settings.output().toString());
        if (settings.input() != null || settings.output() != null || settings.generateFrontmatter()) {
            section.put(GENERATE_FRONTMATTER, Boolean.toString(settings.generateFrontmatter()));
        }
        config.removeAll(SECTION);
        if (settings.input() != null || settings.output() != null || settings.generateFrontmatter()) {
            config.put(SECTION, section);
        }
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
        return execute(input, output, false, overwrite, false, options, progress).gpxOutput();
    }

    /**
     * Converts a KML file and publishes its GPX output with optional Hugo waypoint frontmatter.
     * Both requested files are staged before either destination is changed.
     *
     * @param input readable KML file
     * @param output GPX destination
     * @param generateFrontmatter whether to publish a sibling YAML file
     * @param overwriteGpx whether replacement of an existing GPX destination was approved
     * @param overwriteFrontmatter whether replacement of an existing YAML destination was approved
     * @param options conversion policies
     * @param progress conversion progress callback; may throw to cancel before publishing
     * @return the published GPX and optional YAML paths
     * @throws IOException if validation, conversion, serialization, or publication fails
     */
    public static ExecutionResult execute(Path input, Path output, boolean generateFrontmatter,
                                          boolean overwriteGpx, boolean overwriteFrontmatter,
                                          KmlConversionOptions options, BiConsumer<Double, String> progress)
            throws IOException {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(progress, "progress");
        Path source = input.toAbsolutePath().normalize();
        Path gpxDestination = output.toAbsolutePath().normalize();
        Path yamlDestination = generateFrontmatter ? suggestedFrontmatterOutput(gpxDestination) : null;
        validateDestination(source, gpxDestination, overwriteGpx);
        if (yamlDestination != null) {
            validateDestination(source, yamlDestination, overwriteFrontmatter);
            ensureDistinctDestinations(gpxDestination, yamlDestination);
        }

        progress.accept(0.02, "Reading KML from " + source);
        Path gpxTemporary = createTemporaryFile(gpxDestination, ".gpxlab-kml-", ".gpx");
        Path yamlTemporary = null;
        try {
            if (yamlDestination != null) {
                yamlTemporary = createTemporaryFile(yamlDestination, ".gpxlab-kml-", ".yml");
            }
            KmlToGpx.ConversionResult conversion = KmlToGpx.convertWithFrontmatter(source, options,
                    (fraction, message) -> progress.accept(0.05 + fraction * 0.75, message));
            progress.accept(0.92, yamlTemporary == null
                    ? "Writing GPX to a temporary file"
                    : "Writing GPX and waypoint YAML to temporary files");
            KmlToGpx.write(conversion.gpx(), gpxTemporary);
            if (yamlTemporary != null) {
                Files.writeString(yamlTemporary, conversion.frontmatter(), StandardCharsets.UTF_8);
            }
            progress.accept(0.98, "Publishing completed conversion files");
            publishOutputs(gpxTemporary, gpxDestination, overwriteGpx,
                    yamlTemporary, yamlDestination, overwriteFrontmatter);
        } finally {
            Files.deleteIfExists(gpxTemporary);
            if (yamlTemporary != null) Files.deleteIfExists(yamlTemporary);
        }
        progress.accept(1.0, "Finished converting " + source.getFileName() +
                (yamlDestination == null ? "" : " with waypoint frontmatter"));
        return new ExecutionResult(gpxDestination, yamlDestination);
    }

    /**
     * Validates one destination before any temporary output is created.
     *
     * @param source normalized input path
     * @param destination normalized output path
     * @param overwrite whether replacement was explicitly approved
     * @throws IOException if the destination aliases the input, exists without approval, or is not writable
     */
    private static void validateDestination(Path source, Path destination, boolean overwrite) throws IOException {
        if (source.equals(destination) || (Files.exists(source) && Files.exists(destination) &&
                Files.isSameFile(source, destination))) {
            throw new IOException("An output file must be different from the input file: " + destination);
        }
        if (Files.exists(destination) && !overwrite) throw new FileAlreadyExistsException(destination.toString());
        Path parent = destination.getParent();
        if (parent == null || !Files.isDirectory(parent) || !Files.isWritable(parent)) {
            throw new IOException("The output directory is not writable: " + parent);
        }
        if (Files.exists(destination) && (!Files.isRegularFile(destination) || !Files.isWritable(destination))) {
            throw new IOException("The output file is not writable: " + destination);
        }
    }

    /**
     * Rejects output paths that refer to the same filesystem object.
     *
     * @param first first output path
     * @param second second output path
     * @throws IOException if the paths alias
     */
    private static void ensureDistinctDestinations(Path first, Path second) throws IOException {
        if (first.equals(second) || (Files.exists(first) && Files.exists(second) && Files.isSameFile(first, second))) {
            throw new IOException("The GPX and waypoint YAML outputs must be different files");
        }
    }

    /**
     * Creates a temporary file beside its intended destination.
     *
     * @param destination intended output path
     * @param prefix temporary filename prefix
     * @param suffix temporary filename suffix
     * @return newly created temporary file
     * @throws IOException if the destination parent is inaccessible
     */
    private static Path createTemporaryFile(Path destination, String prefix, String suffix) throws IOException {
        Path parent = destination.getParent();
        return Files.createTempFile(parent, prefix, suffix);
    }

    /**
     * Publishes all staged files, retaining backups until every destination has been replaced successfully.
     *
     * @param gpxTemporary staged GPX file
     * @param gpxDestination GPX destination
     * @param overwriteGpx whether replacing the GPX destination was approved
     * @param yamlTemporary staged YAML file, or null when disabled
     * @param yamlDestination YAML destination, or null when disabled
     * @param overwriteYaml whether replacing the YAML destination was approved
     * @throws IOException if publication fails; old outputs are restored when possible
     */
    private static void publishOutputs(Path gpxTemporary, Path gpxDestination, boolean overwriteGpx,
                                       Path yamlTemporary, Path yamlDestination, boolean overwriteYaml)
            throws IOException {
        Path gpxBackup = null;
        Path yamlBackup = null;
        boolean gpxPublished = false;
        boolean yamlPublished = false;
        boolean committed = false;
        try {
            if (overwriteGpx && Files.exists(gpxDestination)) {
                gpxBackup = reserveBackupPath(gpxDestination);
                movePath(gpxDestination, gpxBackup);
            }
            if (yamlDestination != null && overwriteYaml && Files.exists(yamlDestination)) {
                yamlBackup = reserveBackupPath(yamlDestination);
                movePath(yamlDestination, yamlBackup);
            }
            Files.move(gpxTemporary, gpxDestination);
            gpxPublished = true;
            if (yamlTemporary != null) {
                Files.move(yamlTemporary, yamlDestination);
                yamlPublished = true;
            }
            committed = true;
        } catch (IOException exception) {
            rollbackOutput(yamlDestination, yamlBackup, yamlPublished, exception);
            rollbackOutput(gpxDestination, gpxBackup, gpxPublished, exception);
            throw exception;
        } finally {
            if (committed) {
                if (gpxBackup != null) Files.deleteIfExists(gpxBackup);
                if (yamlBackup != null) Files.deleteIfExists(yamlBackup);
            }
        }
    }

    /**
     * Reserves a unique sibling path for an existing output backup.
     *
     * @param destination existing output destination
     * @return unused path in the destination directory
     * @throws IOException if a unique path cannot be created
     */
    private static Path reserveBackupPath(Path destination) throws IOException {
        Path backup = Files.createTempFile(destination.getParent(), ".gpxlab-backup-", ".tmp");
        Files.delete(backup);
        return backup;
    }

    /**
     * Moves a path atomically when supported, falling back to a normal move.
     *
     * @param source existing file
     * @param destination unused destination path
     * @throws IOException if moving fails
     */
    private static void movePath(Path source, Path destination) throws IOException {
        try {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException exception) {
            Files.move(source, destination);
        }
    }

    /**
     * Removes newly published output and restores its backup after a pair publication failure.
     *
     * @param destination published destination
     * @param backup previous output backup, or null
     * @param published whether this invocation published the destination
     * @param failure original publication failure to which rollback errors are attached
     */
    private static void rollbackOutput(Path destination, Path backup, boolean published, IOException failure) {
        try {
            if (published) Files.deleteIfExists(destination);
            if (backup != null && Files.exists(backup)) movePath(backup, destination);
        } catch (IOException rollbackFailure) {
            failure.addSuppressed(new IOException("Could not restore output backup " + backup, rollbackFailure));
        }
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
     * Suggests a sibling YAML filename based on the selected GPX filename.
     *
     * @param gpxOutput GPX destination path
     * @return sibling path ending in {@code .yml}
     */
    public static Path suggestedFrontmatterOutput(Path gpxOutput) {
        Objects.requireNonNull(gpxOutput, "gpxOutput");
        Path filenamePath = gpxOutput.getFileName();
        if (filenamePath == null) throw new IllegalArgumentException("Output path must include a filename");
        String filename = filenamePath.toString();
        int extension = filename.lastIndexOf('.');
        if (extension <= 0) extension = filename.length();
        return gpxOutput.resolveSibling(filename.substring(0, extension) + ".yml");
    }

    /**
     * Runs the task and coordinates final status or error dialogs on the JavaFX thread.
     *
     * @param parameters validated file and overwrite parameters
     * @param status visible status dialog
     */
    private static void run(KmlToGpxParametersDialog.Parameters parameters, StatusDialog status) {
        try {
            ExecutionResult result = execute(parameters.input(), parameters.output(),
                    parameters.generateFrontmatter(), parameters.overwriteGpxApproved(),
                    parameters.overwriteFrontmatterApproved(), KmlConversionOptions.defaults(), (progress, message) -> {
                        if (!message.startsWith("Finished") && status.isCanceled()) throw new CancellationException();
                        status.update(progress, message);
                    });
            status.complete("Completed: " + result.gpxOutput() +
                    (result.frontmatterOutput() == null ? "" : "\nWaypoint YAML: " + result.frontmatterOutput()));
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