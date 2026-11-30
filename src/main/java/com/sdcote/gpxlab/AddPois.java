package com.sdcote.gpxlab;

import coyote.commons.cfg.Config;
import coyote.commons.dataframe.DataFrame;

import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.poi.BoundingBox;
import com.sdcote.gpxlab.poi.OverpassPoiSource;
import com.sdcote.gpxlab.poi.Poi;
import com.sdcote.gpxlab.poi.PoiSource;
import com.sdcote.gpxlab.ui.AddPoisParametersDialog;
import io.jenetics.jpx.GPX;
import io.jenetics.jpx.WayPoint;
import javafx.application.Platform;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/** Enriches a GPX file with points from selected sources without modifying the input. */
public final class AddPois {
    private static final String OPENSTREETMAP = "OpenStreetMap (Overpass API)";
    private static final String SECTION = "AddPois";
    private static final String INPUT = "input";
    private static final String OUTPUT = "output";
    private static final String MARGIN = "marginKm";
    private static final String ADD_ANONYMOUS = "addAnonymous";
    private static final String CACHE_POIS = "cachePois";
    private static final String SOURCE_PREFIX = "source:";
    private static final double DEFAULT_MARGIN = 1.5;
    private static final double EARTH_RADIUS_KM = 6371.0;
    private record Choice(String name, Supplier<PoiSource> factory) { }
    private static final List<Choice> SOURCES = List.of(new Choice(OPENSTREETMAP, OverpassPoiSource::new));

    /** Saved dialog values; null source names indicate the default selection.
     * @param input input path, or null
     * @param output output path, or null
     * @param sourceNames selected source names, or null for defaults
     * @param margin search margin in kilometers
     * @param addAnonymous whether unnamed POIs are included
     * @param cachePois whether retrieved POIs should be saved in the repository
     */
    record Settings(Path input, Path output, List<String> sourceNames, double margin, boolean addAnonymous,
                    boolean cachePois) { }

    /** Prevents construction. */
    private AddPois() { }

    /** Displays parameters and runs the task on a background thread. */
    public static void display() {
        List<String> names = SOURCES.stream().map(Choice::name).toList();
        Settings settings = loadSettings(GPXLab.CONFIG, names);
        var dialog = new AddPoisParametersDialog(null, names, settings.input(), settings.output(),
                settings.sourceNames(), settings.margin(), settings.addAnonymous(), settings.cachePois());
        dialog.showAndWait().ifPresent(parameters -> {
            saveSettings(GPXLab.CONFIG, parameters, names);
            GPXLab.saveConfig();
            var status = new StatusDialog("Add POIs Status");
            status.update(0, "Preparing to add points of interest");
            status.show();
            Thread worker = new Thread(() -> {
                try {
                    List<Supplier<PoiSource>> selected = SOURCES.stream()
                            .filter(choice -> parameters.sourceNames().contains(choice.name()))
                            .map(Choice::factory).toList();
                    Path output = execute(parameters.path(), parameters.outputPath(), parameters.overwriteApproved(),
                            parameters.margin(), parameters.addAnonymous(), parameters.cachePois(), selected,
                            (progress, message) -> {
                                if (status.isCanceled()) throw new CancellationException();
                                status.update(progress, message);
                            });
                    status.update(1, "Completed: " + output);
                    status.complete();
                } catch (CancellationException canceled) {
                    status.complete("Adding POIs canceled");
                } catch (Exception error) {
                    status.fail("Adding POIs failed");
                    Platform.runLater(() -> {
                        ErrorDialog errorDialog = ErrorDialog.show(status, "Add POIs Error",
                                ErrorDialog.determineRootCause(error), error);
                        errorDialog.setOnHidden(event -> status.close());
                    });
                }
            }, "gpx-add-pois");
            worker.setDaemon(true);
            worker.start();
        });
    }

    /** Loads remembered settings without modifying the configuration.
     * @param config master configuration, or null
     * @param names available source names
     * @return remembered settings or defaults
     */
    static Settings loadSettings(Config config, List<String> names) {
        if (config == null || !(config.get(SECTION) instanceof DataFrame frame)) {
            return new Settings(null, null, null, DEFAULT_MARGIN, false, true);
        }
        Config section = new Config(frame);
        double margin = DEFAULT_MARGIN;
        try {
            double value = Double.parseDouble(section.getString(MARGIN));
            if (Double.isFinite(value) && value >= 0) margin = value;
        } catch (NumberFormatException | NullPointerException ignored) { }
        List<String> selected = names.stream().filter(name -> Boolean.parseBoolean(section.getString(SOURCE_PREFIX + name))).toList();
        String cacheSetting = section.getString(CACHE_POIS);
        return new Settings(readPath(section.getString(INPUT)), readPath(section.getString(OUTPUT)), selected, margin,
                Boolean.parseBoolean(section.getString(ADD_ANONYMOUS)),
                cacheSetting == null || Boolean.parseBoolean(cacheSetting));
    }

    /** Saves confirmed values while preserving other configuration entries.
     * @param config master configuration
     * @param parameters validated dialog result
     * @param names available source names
     */
    static void saveSettings(Config config, AddPoisParametersDialog.Parameters parameters, List<String> names) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(parameters, "parameters");
        Config section = config.get(SECTION) instanceof DataFrame frame ? new Config(frame) : new Config();
        section.removeAll(INPUT);
        section.removeAll(OUTPUT);
        section.removeAll(MARGIN);
        section.removeAll(ADD_ANONYMOUS);
        section.removeAll(CACHE_POIS);
        section.put(INPUT, parameters.path().toString());
        section.put(OUTPUT, parameters.outputPath().toString());
        section.put(MARGIN, Double.toString(parameters.margin()));
        section.put(ADD_ANONYMOUS, parameters.addAnonymous());
        section.put(CACHE_POIS, parameters.cachePois());
        for (String name : names) {
            String key = SOURCE_PREFIX + name;
            section.removeAll(key);
            section.put(key, parameters.sourceNames().contains(name));
        }
        config.removeAll(SECTION);
        config.put(SECTION, section);
    }

    /** Converts stored path text to a path.
     * @param value stored path, possibly null
     * @return path or null for absent or invalid text
     */
    private static Path readPath(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Path.of(value);
        } catch (InvalidPathException ex) {
            return null;
        }
    }

    /** Executes with anonymous POIs excluded.
     * @param input input GPX path
     * @param output destination distinct from the input
     * @param overwrite whether the destination may be replaced
     * @param margin search margin in kilometers
     * @param factories selected source factories
     * @param status progress and status callback
     * @return destination path
     * @throws IOException if reading, querying or publishing fails
     * @throws InterruptedException if a source query is interrupted
     */
    public static Path execute(Path input, Path output, boolean overwrite, double margin,
                               List<Supplier<PoiSource>> factories, BiConsumer<Double, String> status)
            throws IOException, InterruptedException {
        return execute(input, output, overwrite, margin, false, false, factories, status);
    }

    /**
     * Reads tracks, queries each source and publishes a complete GPX file only after all work succeeds.
     * Sources are created and closed individually, including when a query fails.
     *
     * @param input input GPX path
     * @param output destination distinct from the input
     * @param overwrite whether an existing destination may be replaced
     * @param margin search margin in kilometers
     * @param addAnonymous whether to include POIs with missing or blank names
     * @param factories selected source factories
     * @param status progress and status callback; may throw to cancel before publication
     * @return destination path
     * @throws IOException if reading, querying or publishing fails
     * @throws InterruptedException if a source query is interrupted
     */
    public static Path execute(Path input, Path output, boolean overwrite, double margin, boolean addAnonymous,
                               List<Supplier<PoiSource>> factories, BiConsumer<Double, String> status)
            throws IOException, InterruptedException {
        return execute(input, output, overwrite, margin, addAnonymous, false, factories, status);
    }

    /**
     * Reads tracks, queries each source and publishes a complete GPX file only after all work succeeds.
     * When caching is enabled, every returned POI is upserted before the anonymous-name filter runs.
     * Sources are created and closed individually, including when a query or repository operation fails.
     *
     * @param input input GPX path
     * @param output destination distinct from the input
     * @param overwrite whether an existing destination may be replaced
     * @param margin search margin in kilometers
     * @param addAnonymous whether to include POIs with missing or blank names
     * @param cachePois whether to upsert every returned POI in the repository
     * @param factories selected source factories
     * @param status progress and status callback; may throw to cancel before publication
     * @return destination path
     * @throws IOException if reading, querying or publishing fails
     * @throws InterruptedException if a source query is interrupted
     */
    public static Path execute(Path input, Path output, boolean overwrite, double margin, boolean addAnonymous,
                               boolean cachePois, List<Supplier<PoiSource>> factories,
                               BiConsumer<Double, String> status)
            throws IOException, InterruptedException {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(status, "status");
        factories = List.copyOf(factories);
        if (factories.isEmpty()) throw new IllegalArgumentException("Select at least one POI source");
        if (!Double.isFinite(margin) || margin < 0) throw new IllegalArgumentException("Invalid margin");
        if (input.toAbsolutePath().normalize().equals(output.toAbsolutePath().normalize()) ||
                (Files.exists(output) && Files.isSameFile(input, output))) {
            throw new IllegalArgumentException("Output must be different from the source file");
        }
        status.accept(0.05, "Reading " + input);
        GPX gpx = GPX.read(input);
        status.accept(0.1, "Calculating track search area");
        BoundingBox bounds = bounds(gpx, margin);
        GPX.Builder builder = gpx.toBuilder();
        for (int i = 0; i < factories.size(); i++) {
            double progress = 0.15 + 0.65 * i / factories.size();
            status.accept(progress, "Connecting to POI source " + (i + 1) + " of " + factories.size());
            try (PoiSource source = Objects.requireNonNull(factories.get(i).get(), "source")) {
                status.accept(progress + 0.02, "Searching for points of interest");
                List<Poi> pois = source.query(bounds);
                status.accept(progress + 0.04, "Processing " + pois.size() + " points of interest");
                for (Poi poi : pois) {
                    if (cachePois) PointOfInterest.upsert(poi);
                    String name = poi.tags().get("name");
                    if (!addAnonymous && (name == null || name.isBlank())) continue;
                    var point = WayPoint.builder().lat(poi.latitude()).lon(poi.longitude());
                    if (name != null) point.name(name);
                    String description = poi.tags().get("description");
                    if (description != null) point.desc(description);
                    builder.addWayPoint(point.build());
                }
                status.accept(progress + 0.06, "Closing POI source");
            }
        }
        status.accept(0.85, "Serializing enriched GPX");
        Path temporary = Files.createTempFile(output.toAbsolutePath().getParent(), ".gpx-poi-", ".gpx");
        try {
            GPX.write(builder.build(), temporary);
            status.accept(0.95, "Publishing " + output);
            if (overwrite) Files.move(temporary, output, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(temporary, output);
        } finally {
            Files.deleteIfExists(temporary);
        }
        return output;
    }

    /**
     * Calculates a conservative geographic search box around all track points.
     *
     * @param gpx input document
     * @param margin expansion in kilometers
     * @return geographic search box
     * @throws IllegalArgumentException if no track points exist
     */
    static BoundingBox bounds(GPX gpx, double margin) {
        List<WayPoint> points = gpx.tracks().flatMap(track -> track.segments())
                .flatMap(segment -> segment.points()).toList();
        if (points.isEmpty()) throw new IllegalArgumentException("The GPX file contains no track points");
        double south = 90, north = -90, west = 180, east = -180;
        for (WayPoint point : points) {
            double lat = point.getLatitude().doubleValue(), lon = point.getLongitude().doubleValue();
            south = Math.min(south, lat); north = Math.max(north, lat);
            west = Math.min(west, lon); east = Math.max(east, lon);
        }
        double latitudeMargin = Math.toDegrees(margin / EARTH_RADIUS_KM);
        south = Math.max(-90, south - latitudeMargin);
        north = Math.min(90, north + latitudeMargin);
        double cos = Math.cos(Math.toRadians(Math.max(Math.abs(south), Math.abs(north))));
        double longitudeMargin = cos < 1e-12 ? 180 : Math.min(180, latitudeMargin / cos);
        if (west - longitudeMargin < -180 || east + longitudeMargin > 180) {
            return new BoundingBox(south, -180, north, 180);
        }
        return new BoundingBox(south, Math.max(-180, west - longitudeMargin), north, Math.min(180, east + longitudeMargin));
    }
}