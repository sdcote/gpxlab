package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.ui.LoadPointsParametersDialog;
import coyote.commons.cfg.Config;
import coyote.commons.dataframe.DataFrame;
import coyote.commons.log.Log;
import io.jenetics.jpx.WayPoint;
import javafx.application.Platform;
import org.jsoup.Jsoup;
import org.jsoup.parser.Parser;
import org.xml.sax.Attributes;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.Locator;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Imports every top-level waypoint in a GPX file as a new point of interest. */
public final class LoadPoints {
    private static final String SECTION = "LoadPoints";
    private static final String ENCODED_CONFIG_VALUE_PREFIX = "gpxlab:utf8:";
    private static final String INPUT = "input";
    private static final String REGION = "region";
    private static final String SYMBOL = "symbol";
    private static final String TAGS = "tags";
    private static final String COLLECTIONS = "collections";
    private static final String GPX_ROOT = "gpx";
    private static final String WAYPOINT = "wpt";
    private static final String EXTENSIONS = "extensions";
    private static final String WAYPOINT_EXTENSION = "WaypointExtension";
    private static final String CATEGORIES = "Categories";
    private static final String CATEGORY = "Category";
    private static final String ADDRESS = "Address";
    private static final String STATE = "State";
    private static final Pattern FILE_NAME_SEPARATOR = Pattern.compile("[\\s_()\\p{Pd}]+");
    private static final Pattern APOSTROPHE = Pattern.compile("['’‘ʼ]");
    private static final Set<String> IGNORED_FILE_TOKENS = Set.of("a", "an", "the", "about", "above", "across",
            "after", "against", "along", "among", "around", "at", "before", "behind", "below", "beneath",
            "beside", "between", "beyond", "but", "by", "concerning", "considering", "despite", "down",
            "during", "except", "excluding", "following", "for", "from", "in", "inside", "into", "like",
            "minus", "near", "of", "off", "on", "onto", "opposite", "out", "outside", "over", "past",
            "per", "plus", "regarding", "round", "save", "since", "than", "through", "throughout", "till",
            "to", "toward", "under", "underneath", "unlike", "until", "unto", "up", "upon", "versus", "via",
            "with", "within", "without", "as",
            "area", "areas", "gpx", "region", "regions", "list", "lists");
    private static final List<String> STATES = List.of("Alabama", "Alaska", "Arizona", "Arkansas", "California",
            "Colorado", "Connecticut", "Delaware", "Florida", "Georgia", "Hawaii", "Idaho", "Illinois",
            "Indiana", "Iowa", "Kansas", "Kentucky", "Louisiana", "Maine", "Maryland", "Massachusetts",
            "Michigan", "Minnesota", "Mississippi", "Missouri", "Montana", "Nebraska", "Nevada",
            "New Hampshire", "New Jersey", "New Mexico", "New York", "North Carolina", "North Dakota",
            "Ohio", "Oklahoma", "Oregon", "Pennsylvania", "Rhode Island", "South Carolina", "South Dakota",
            "Tennessee", "Texas", "Utah", "Vermont", "Virginia", "Washington", "West Virginia", "Wisconsin",
            "Wyoming");
    private static final Map<String, String> STATE_ABBREVIATIONS = Map.ofEntries(
            Map.entry("AL", "Alabama"), Map.entry("AK", "Alaska"), Map.entry("AZ", "Arizona"),
            Map.entry("AR", "Arkansas"), Map.entry("CA", "California"), Map.entry("CO", "Colorado"),
            Map.entry("CT", "Connecticut"), Map.entry("DE", "Delaware"), Map.entry("FL", "Florida"),
            Map.entry("GA", "Georgia"), Map.entry("HI", "Hawaii"), Map.entry("ID", "Idaho"),
            Map.entry("IL", "Illinois"), Map.entry("IN", "Indiana"), Map.entry("IA", "Iowa"),
            Map.entry("KS", "Kansas"), Map.entry("KY", "Kentucky"), Map.entry("LA", "Louisiana"),
            Map.entry("ME", "Maine"), Map.entry("MD", "Maryland"), Map.entry("MA", "Massachusetts"),
            Map.entry("MI", "Michigan"), Map.entry("MN", "Minnesota"), Map.entry("MS", "Mississippi"),
            Map.entry("MO", "Missouri"), Map.entry("MT", "Montana"), Map.entry("NE", "Nebraska"),
            Map.entry("NV", "Nevada"), Map.entry("NH", "New Hampshire"), Map.entry("NJ", "New Jersey"),
            Map.entry("NM", "New Mexico"), Map.entry("NY", "New York"), Map.entry("NC", "North Carolina"),
            Map.entry("ND", "North Dakota"), Map.entry("OH", "Ohio"), Map.entry("OK", "Oklahoma"),
            Map.entry("OR", "Oregon"), Map.entry("PA", "Pennsylvania"), Map.entry("RI", "Rhode Island"),
            Map.entry("SC", "South Carolina"), Map.entry("SD", "South Dakota"), Map.entry("TN", "Tennessee"),
            Map.entry("TX", "Texas"), Map.entry("UT", "Utah"), Map.entry("VT", "Vermont"),
            Map.entry("VA", "Virginia"), Map.entry("WA", "Washington"), Map.entry("WV", "West Virginia"),
            Map.entry("WI", "Wisconsin"), Map.entry("WY", "Wyoming"));
    private static final String DOCTYPE_FEATURE = "http://apache.org/xml/features/disallow-doctype-decl";
    private static final String EXTERNAL_GENERAL_FEATURE = "http://xml.org/sax/features/external-general-entities";
    private static final String EXTERNAL_PARAMETER_FEATURE = "http://xml.org/sax/features/external-parameter-entities";
    private static final Set<String> XML_ENTITIES = Set.of("amp", "lt", "gt", "apos", "quot");
    private static final Pattern NAMED_ENTITY_REFERENCE = Pattern.compile("&([A-Za-z][A-Za-z0-9]+);");

    /** Saved dialog values; all fields except the file path are optional. */
    record Settings(Path path, String region, String symbol, List<String> tags, List<String> collections) {
        /**
         * Copies list fields to make the remembered settings immutable.
         *
         * @throws NullPointerException if either list is null
         */
        Settings {
            tags = List.copyOf(tags);
            collections = List.copyOf(collections);
        }
    }

    /**
     * Summary of one complete import run.
     *
     * @param recordsRead number of top-level waypoint records in the source GPX
     * @param pointsSaved number of records successfully inserted with their requested relationships
     */
    public record Result(int recordsRead, int pointsSaved) {
        /**
         * Validates nonnegative import counts.
         *
         * @throws IllegalArgumentException if either count is negative or saved exceeds read
         */
        public Result {
            if (recordsRead < 0 || pointsSaved < 0 || pointsSaved > recordsRead) {
                throw new IllegalArgumentException("Import counts must be nonnegative and saved cannot exceed read");
            }
        }
    }

    /** Prevents construction. */
    private LoadPoints() { }

    /** Displays parameters and runs the import on a background thread. */
    public static void display() {
        Settings settings = loadSettings(GPXLab.CONFIG);
        LoadPointsParametersDialog dialog = new LoadPointsParametersDialog(null, settings.path(), settings.region(),
                settings.symbol(), settings.tags(), settings.collections());
        dialog.showAndWait().ifPresent(parameters -> {
            saveSettings(GPXLab.CONFIG, parameters);
            GPXLab.saveConfig();
            StatusDialog status = new StatusDialog("Load Points Status");
            status.update(0, "Preparing to load points from " + parameters.path());
            status.show();
            Thread worker = new Thread(() -> runImport(parameters, status), "gpx-load-points");
            worker.setDaemon(true);
            worker.start();
        });
    }

    /**
     * Loads remembered settings without modifying the configuration.
     *
     * @param config master configuration, or {@code null}
     * @return remembered settings or defaults
     */
    static Settings loadSettings(Config config) {
        if (config == null || !(config.get(SECTION) instanceof DataFrame frame)) {
            return new Settings(null, null, null, List.of(), List.of());
        }
        Config section = new Config(frame);
        return new Settings(readPath(decodeConfigValue(section.getString(INPUT))),
                readOptional(decodeConfigValue(section.getString(REGION))),
                readOptional(decodeConfigValue(section.getString(SYMBOL))), readNames(section.get(TAGS)),
                readNames(section.get(COLLECTIONS)));
    }

    /**
     * Saves confirmed values while preserving unrelated configuration entries.
     *
     * @param config master configuration
     * @param parameters validated dialog result
     * @throws NullPointerException if either argument is null
     */
    static void saveSettings(Config config, LoadPointsParametersDialog.Parameters parameters) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(parameters, "parameters");
        Config section = config.get(SECTION) instanceof DataFrame frame ? new Config(frame) : new Config();
        section.removeAll(INPUT);
        section.removeAll(REGION);
        section.removeAll(SYMBOL);
        section.removeAll(TAGS);
        section.removeAll(COLLECTIONS);
        section.put(INPUT, encodeConfigValue(parameters.path().toString()));
        if (parameters.region() != null) section.put(REGION, encodeConfigValue(parameters.region()));
        if (parameters.symbol() != null) section.put(SYMBOL, encodeConfigValue(parameters.symbol()));
        writeNames(section, TAGS, parameters.tags());
        writeNames(section, COLLECTIONS, parameters.collections());
        config.removeAll(SECTION);
        config.put(SECTION, section);
    }

    /**
     * Imports every top-level waypoint from a securely parsed GPX document.
     *
     * @param parameters validated import settings
     * @param progress callback receiving progress and a detailed status message
     * @return records read and successfully saved
     * @throws IOException if the file cannot be read
     * @throws ParserConfigurationException if a secure XML parser cannot be configured
     * @throws SAXException if the XML is malformed, unsafe, or not a GPX document
     * @throws RuntimeException if a waypoint or repository operation fails
     * @throws NullPointerException if either argument is null
     */
    public static Result execute(LoadPointsParametersDialog.Parameters parameters,
                                 BiConsumer<Double, String> progress)
            throws IOException, ParserConfigurationException, SAXException {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(progress, "progress");
        Path input = parameters.path();
        if (Files.isDirectory(input)) {
            return executeBatch(parameters, progress);
        }
        return executeFile(parameters, input, null, List.of(), null, progress);
    }

    /**
     * Imports direct GPX files from a directory in filename order.
     *
     * @param parameters validated batch settings
     * @param progress callback receiving batch progress and detailed status
     * @return aggregate records read and successfully saved
     * @throws IOException if the directory or any selected GPX file cannot be read
     * @throws ParserConfigurationException if a secure XML parser cannot be configured
     * @throws SAXException if a selected file is malformed, unsafe, or not a GPX document
     */
    private static Result executeBatch(LoadPointsParametersDialog.Parameters parameters,
                                       BiConsumer<Double, String> progress)
            throws IOException, ParserConfigurationException, SAXException {
        Path directory = parameters.path();
        if (!Files.isReadable(directory)) throw new IOException("The GPX directory is not readable: " + directory);
        List<Path> files;
        try (var entries = Files.list(directory)) {
            files = entries.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".gpx"))
                    .sorted(Comparator.comparing((Path path) -> path.getFileName().toString(),
                                    String.CASE_INSENSITIVE_ORDER)
                            .thenComparing(path -> path.getFileName().toString()))
                    .toList();
        }
        Map<String, String> knownTags = new HashMap<>();
        for (String tag : PointOfInterest.findTags()) knownTags.putIfAbsent(tag.toLowerCase(Locale.ROOT), tag);
        int recordsRead = 0;
        int pointsSaved = 0;
        int fileCount = files.size();
        for (int index = 0; index < fileCount; index++) {
            Path file = files.get(index);
            try {
                FilenameMetadata metadata = filenameMetadata(file);
                double fileOffset = fileCount == 0 ? 0 : (double) index / fileCount;
                progress.accept(fileOffset, "Starting file " + (index + 1) + " of " + fileCount + ": " + file.getFileName());
                BiConsumer<Double, String> fileProgress = (amount, message) -> {
                    double scaled = amount < 0 ? fileOffset : fileOffset + amount / fileCount;
                    progress.accept(scaled, file.getFileName() + ": " + message);
                };
                Result result = executeFile(parameters, file, metadata.region(), metadata.tags(), knownTags, fileProgress);
                recordsRead += result.recordsRead();
                pointsSaved += result.pointsSaved();
            } catch (CancellationException canceled) {
                throw canceled;
            } catch (Exception error) {
                throw new BatchFileException(file, error);
            }
        }
        Result result = new Result(recordsRead, pointsSaved);
        progress.accept(1.0, "Completed batch: " + fileCount + " GPX files; " + recordsRead
                + " records read; " + pointsSaved + " points saved");
        return result;
    }

    /**
     * Imports all top-level waypoints from one GPX file.
     *
     * @param parameters common import settings
     * @param input GPX file
     * @param filenameRegion optional filename-derived region for batch imports
     * @param filenameTags filename-derived tags for batch imports
     * @param knownTags existing global tag names, or {@code null} for single-file imports
     * @param progress file-local progress callback
     * @return records read and successfully saved
     * @throws IOException if the file cannot be read
     * @throws ParserConfigurationException if a secure XML parser cannot be configured
     * @throws SAXException if the XML is malformed, unsafe, or not a GPX document
     */
    private static Result executeFile(LoadPointsParametersDialog.Parameters parameters, Path input,
                                      String filenameRegion, List<String> filenameTags,
                                      Map<String, String> knownTags, BiConsumer<Double, String> progress)
            throws IOException, ParserConfigurationException, SAXException {
        try {
            if (!Files.isRegularFile(input) || !Files.isReadable(input)) {
                throw new IOException("The GPX file is not a readable regular file: " + input);
            }
            progress.accept(-1.0, "Opening GPX file " + input);
            ParsedDocument parsed = parseDocument(input);
            List<Element> waypoints = topLevelWaypoints(parsed.document());
            int recordsRead = waypoints.size();
            progress.accept(recordsRead == 0 ? 1.0 : 0.05,
                    "Read " + recordsRead + " top-level waypoint record" + (recordsRead == 1 ? "" : "s"));
            Map<String, String> existingCategories = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            PointOfInterest.findCategories().forEach(category -> existingCategories.putIfAbsent(
                    category.name(), category.name()));
            LinkedHashSet<String> importTags = new LinkedHashSet<>();
            if (knownTags != null) {
                for (String tag : parameters.tags()) {
                    importTags.add(knownTags.computeIfAbsent(tag.toLowerCase(Locale.ROOT), ignored -> tag));
                }
                for (String tag : filenameTags) {
                    String key = tag.toLowerCase(Locale.ROOT);
                    String existingTag = knownTags.computeIfAbsent(key, ignored -> tag);
                    importTags.add(existingTag);
                }
            } else {
                importTags.addAll(parameters.tags());
            }
            int pointsSaved = 0;
            for (int index = 0; index < recordsRead; index++) {
                Element source = waypoints.get(index);
                PointDiagnostic point = parsed.points().get(index);
                double currentProgress = 0.05 + 0.9 * index / recordsRead;
                progress.accept(currentProgress, "Reading waypoint " + (index + 1) + " of " + recordsRead);
                try {
                    WayPoint waypoint = createWaypoint(source, parameters.symbol());
                    LinkedHashSet<String> requestedCategories = new LinkedHashSet<>(parameters.collections());
                    requestedCategories.addAll(extensionCategories(source));
                    LinkedHashSet<String> pointCollections = new LinkedHashSet<>();
                    for (String category : requestedCategories) {
                        String canonicalName = ensureCategory(category, existingCategories);
                        pointCollections.add(canonicalName);
                        progress.accept(currentProgress, "Ensured category '" + canonicalName + "' for waypoint "
                                + (index + 1) + " of " + recordsRead);
                    }
                    String extensionRegion = extensionRegion(source);
                    String region = extensionRegion == null
                            ? filenameRegion == null ? parameters.region() : filenameRegion
                            : extensionRegion;
                    PointOfInterest.Entry entry = PointOfInterest.insert(waypoint, region);
                    progress.accept(currentProgress, "Saved waypoint " + (index + 1) + " of " + recordsRead
                            + " as point " + entry.id());
                    for (String tag : importTags) {
                        PointOfInterest.addTag(entry.id(), tag);
                        progress.accept(currentProgress, "Applied tag '" + tag + "' to point " + entry.id());
                    }
                    for (String collection : pointCollections) {
                        PointOfInterest.addToCollection(entry.id(), collection);
                        progress.accept(currentProgress,
                                "Added point " + entry.id() + " to collection '" + collection + "'");
                    }
                    pointsSaved++;
                    progress.accept(0.05 + 0.9 * pointsSaved / recordsRead,
                            "Processed waypoint " + pointsSaved + " of " + recordsRead + "; " + pointsSaved
                                    + " points saved");
                } catch (RuntimeException error) {
                    addDiagnostic(error, new DiagnosticContext(input, point.position(), point));
                    throw error;
                }
            }
            progress.accept(1.0, "Completed: " + recordsRead + " records read; " + pointsSaved + " points saved");
            return new Result(recordsRead, pointsSaved);
        } catch (IOException | ParserConfigurationException | SAXException | RuntimeException error) {
            if (!hasDiagnostic(error)) addDiagnostic(error, new DiagnosticContext(input, null, null));
            throw error;
        }
    }

    /**
     * Runs the import and applies task lifecycle updates to the status dialog.
     *
     * @param parameters validated import settings
     * @param status visible status dialog
     */
    private static void runImport(LoadPointsParametersDialog.Parameters parameters, StatusDialog status) {
        try {
            Result result = execute(parameters, (amount, message) -> {
                if (status.isCanceled()) throw new CancellationException("Load Points canceled");
                status.update(amount, message);
            });
            status.update(1.0, "Completed: " + result.recordsRead() + " records read; "
                    + result.pointsSaved() + " points saved");
            status.complete();
        } catch (CancellationException canceled) {
            status.complete("Loading points canceled");
        } catch (Exception error) {
            Log.error("Loading points from " + parameters.path() + " failed", error);
            status.fail("Loading points failed");
            Platform.runLater(() -> {
                ErrorDialog errorDialog = ErrorDialog.show(status, "Load Points Error",
                        errorDescription(error), error);
                errorDialog.setOnHidden(event -> status.close());
            });
        }
    }

    /**
     * Builds a detailed Error Dialog description from the root issue and retained file/waypoint context.
     *
     * @param error task failure
     * @return human-readable error summary
     */
    static String errorDescription(Throwable error) {
        StringBuilder description = new StringBuilder("Issue: ").append(ErrorDialog.determineRootCause(error));
        DiagnosticContext diagnostic = findDiagnostic(error);
        if (diagnostic != null) {
            description.append("\nFile: ").append(diagnostic.file());
            if (diagnostic.position() != null) {
                description.append("\nLocation: ").append(diagnostic.position().format());
            }
            PointDiagnostic point = diagnostic.point();
            if (point != null) {
                description.append("\nCurrent point:");
                appendDetail(description, "Name", point.name());
                appendDetail(description, "Comment", point.comment());
                appendDetail(description, "Description", point.description());
                appendDetail(description, "Latitude", point.latitude());
                appendDetail(description, "Longitude", point.longitude());
                if (point.position() != null) {
                    description.append("\nWaypoint start tag ends at ").append(point.position().format());
                }
            }
        } else if (error instanceof BatchFileException batchError) {
            description.append("\nFile: ").append(batchError.file().getFileName());
        }
        return description.toString();
    }

    private static void appendDetail(StringBuilder description, String label, String value) {
        if (value != null && !value.isBlank()) description.append("\n  ").append(label).append(": ").append(value);
    }

    private static boolean hasDiagnostic(Throwable error) {
        return findDiagnostic(error) != null;
    }

    private static DiagnosticContext findDiagnostic(Throwable error) {
        Set<Throwable> visited = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        List<Throwable> pending = new ArrayList<>();
        if (error != null) pending.add(error);
        while (!pending.isEmpty()) {
            Throwable current = pending.removeLast();
            if (!visited.add(current)) continue;
            if (current instanceof DiagnosticMarker marker) return marker.context();
            if (current.getCause() != null) pending.add(current.getCause());
            pending.addAll(List.of(current.getSuppressed()));
        }
        return null;
    }

    private static void addDiagnostic(Throwable error, DiagnosticContext context) {
        if (!hasDiagnostic(error)) error.addSuppressed(new DiagnosticMarker(context));
    }

    private static final class BatchFileException extends IOException {
        private final Path file;

        private BatchFileException(Path file, Exception cause) {
            super("Failed to load GPX file '" + file.getFileName() + "'", cause);
            this.file = file;
        }

        private Path file() { return file; }
    }

    private record DiagnosticContext(Path file, SourcePosition position, PointDiagnostic point) { }

    private static final class DiagnosticMarker extends Exception {
        private final DiagnosticContext context;

        private DiagnosticMarker(DiagnosticContext context) {
            super(null, null, false, false);
            this.context = context;
        }

        private DiagnosticContext context() { return context; }
    }

    private record SourcePosition(int line, int column, long byteOffset) {
        private String format() {
            return "line " + line + ", column " + column + ", byte offset " + byteOffset;
        }
    }

    private record PointDiagnostic(String name, String comment, String description, String latitude,
                                   String longitude, SourcePosition position) { }

    private record ParsedDocument(Document document, List<PointDiagnostic> points) { }

    private record NormalizedSource(byte[] bytes, SourceMap sourceMap) { }

    private record SourceEdit(int normalizedStart, int normalizedEnd, int originalStart, int originalEnd,
                              int deltaAfter) { }

    private static final class SourceMap {
        private final SourceEdit[] edits;
        private final int[] originalByteOffsets;
        private final LineMap normalizedLines;
        private final LineMap originalLines;

        private SourceMap(String original, String normalized, SourceEdit[] edits, Charset charset, int bomBytes) {
            this.edits = edits;
            this.originalByteOffsets = byteOffsets(original, charset, bomBytes);
            this.normalizedLines = lineMap(normalized);
            this.originalLines = lineMap(original);
        }

        private SourcePosition position(int line, int column) {
            if (line < 1 || column < 1) return null;
            if (line > normalizedLines.starts().length) return null;
            int normalizedIndex = Math.min(normalizedLines.starts()[line - 1] + column - 1,
                    normalizedLines.ends()[line - 1]);
            int originalIndex = originalIndex(normalizedIndex);
            int originalLineIndex = Arrays.binarySearch(originalLines.starts(), originalIndex);
            if (originalLineIndex < 0) originalLineIndex = -originalLineIndex - 2;
            originalLineIndex = Math.max(0, originalLineIndex);
            int originalLine = originalLineIndex + 1;
            int originalColumn = originalIndex - originalLines.starts()[originalLineIndex] + 1;
            return new SourcePosition(originalLine, originalColumn, originalByteOffsets[originalIndex]);
        }

        private int originalIndex(int normalizedIndex) {
            int low = 0;
            int high = edits.length - 1;
            int candidate = -1;
            while (low <= high) {
                int middle = (low + high) >>> 1;
                if (edits[middle].normalizedStart() <= normalizedIndex) {
                    candidate = middle;
                    low = middle + 1;
                } else {
                    high = middle - 1;
                }
            }
            if (candidate < 0) return normalizedIndex;
            SourceEdit edit = edits[candidate];
            if (normalizedIndex < edit.normalizedEnd()) return edit.originalStart();
            return normalizedIndex + edit.deltaAfter();
        }

        private static LineMap lineMap(String text) {
            List<Integer> starts = new ArrayList<>();
            List<Integer> ends = new ArrayList<>();
            starts.add(0);
            for (int index = 0; index < text.length(); index++) {
                char character = text.charAt(index);
                if (character == '\r') {
                    ends.add(index);
                    if (index + 1 < text.length() && text.charAt(index + 1) == '\n') index++;
                    starts.add(index + 1);
                } else if (character == '\n') {
                    ends.add(index);
                    starts.add(index + 1);
                }
            }
            ends.add(text.length());
            return new LineMap(starts.stream().mapToInt(Integer::intValue).toArray(),
                    ends.stream().mapToInt(Integer::intValue).toArray());
        }

        private static int[] byteOffsets(String text, Charset charset, int bomBytes) {
            int[] offsets = new int[text.length() + 1];
            int byteOffset = bomBytes;
            for (int index = 0; index < text.length();) {
                offsets[index] = byteOffset;
                char character = text.charAt(index);
                int codePoint = character;
                int charCount = 1;
                if (Character.isHighSurrogate(character) && index + 1 < text.length()
                        && Character.isLowSurrogate(text.charAt(index + 1))) {
                    codePoint = Character.toCodePoint(character, text.charAt(index + 1));
                    charCount = 2;
                    offsets[index + 1] = byteOffset;
                }
                if (charset.equals(StandardCharsets.UTF_8)) {
                    byteOffset += codePoint <= 0x7f ? 1 : codePoint <= 0x7ff ? 2 : codePoint <= 0xffff ? 3 : 4;
                } else {
                    byteOffset += new String(Character.toChars(codePoint)).getBytes(charset).length;
                }
                index += charCount;
                offsets[index] = byteOffset;
            }
            return offsets;
        }
    }

    private record LineMap(int[] starts, int[] ends) { }

    private static final class PointDiagnosticBuilder {
        private final String latitude;
        private final String longitude;
        private final SourcePosition position;
        private final Map<String, StringBuilder> values = new HashMap<>();
        private String activeField;

        private PointDiagnosticBuilder(String latitude, String longitude, SourcePosition position) {
            this.latitude = latitude;
            this.longitude = longitude;
            this.position = position;
        }

        private void startField(String name) {
            if (values.containsKey(name)) return;
            values.put(name, new StringBuilder());
            activeField = name;
        }

        private void append(char[] characters, int start, int length) {
            if (activeField != null) values.get(activeField).append(characters, start, length);
        }

        private void endField() { activeField = null; }

        private PointDiagnostic snapshot() {
            return new PointDiagnostic(value("name"), plainText(value("cmt")), plainText(value("desc")),
                    latitude, longitude, position);
        }

        private String value(String name) {
            StringBuilder value = values.get(name);
            if (value == null) return null;
            if (name.equals(activeField)) return value.toString();
            return value.toString();
        }

        private String plainText(String value) {
            return value == null ? null : toPlainText(value);
        }
    }

    private static final class WaypointDiagnosticHandler extends DefaultHandler {
        private final SourceMap sourceMap;
        private final Deque<String> elements = new ArrayDeque<>();
        private final List<PointDiagnostic> points = new ArrayList<>();
        private Locator locator;
        private PointDiagnosticBuilder current;

        private WaypointDiagnosticHandler(SourceMap sourceMap) { this.sourceMap = sourceMap; }

        @Override
        public void setDocumentLocator(Locator locator) { this.locator = locator; }

        @Override
        public void startElement(String uri, String localName, String qualifiedName, Attributes attributes) {
            String name = localName.isEmpty() ? stripPrefix(qualifiedName) : localName;
            if (current == null && elements.size() == 1 && GPX_ROOT.equals(elements.peek())
                    && WAYPOINT.equals(name)) {
                current = new PointDiagnosticBuilder(attributes.getValue("lat"), attributes.getValue("lon"),
                        locator == null ? null : sourceMap.position(locator.getLineNumber(), locator.getColumnNumber()));
            } else if (current != null && elements.size() == 2
                    && Set.of("name", "cmt", "desc").contains(name)) {
                current.startField(name);
            }
            elements.push(name);
        }

        @Override
        public void characters(char[] characters, int start, int length) {
            if (current != null) current.append(characters, start, length);
        }

        @Override
        public void endElement(String uri, String localName, String qualifiedName) {
            String name = localName.isEmpty() ? stripPrefix(qualifiedName) : localName;
            if (current != null && elements.size() == 3 && Set.of("name", "cmt", "desc").contains(name)) {
                current.endField();
            }
            if (current != null && elements.size() == 2 && WAYPOINT.equals(name)) {
                points.add(current.snapshot());
                current = null;
            }
            if (!elements.isEmpty()) elements.pop();
        }

        private PointDiagnostic currentPoint() { return current == null ? null : current.snapshot(); }

        private List<PointDiagnostic> points() { return List.copyOf(points); }
    }

    private static String stripPrefix(String name) {
        int separator = name.indexOf(':');
        return separator < 0 ? name : name.substring(separator + 1);
    }

    /**
     * Creates a namespace-aware XML parser with DTD and external entity access disabled.
     *
     * @return configured document builder
     * @throws ParserConfigurationException if a secure feature is unavailable
     */
    private static DocumentBuilder documentBuilder() throws ParserConfigurationException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature(DOCTYPE_FEATURE, true);
        factory.setFeature(EXTERNAL_GENERAL_FEATURE, false);
        factory.setFeature(EXTERNAL_PARAMETER_FEATURE, false);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        DocumentBuilder builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new XmlErrorHandler());
        return builder;
    }

    /**
     * Parses a GPX file securely and records waypoint positions and partial fields before DOM import.
     *
     * @param input source GPX path
     * @return parsed XML document with source waypoint diagnostics
     * @throws IOException if the file cannot be read
     * @throws ParserConfigurationException if a secure XML parser cannot be created
     * @throws SAXException if the file is malformed or attempts unsafe XML features
     */
    private static ParsedDocument parseDocument(Path input)
            throws IOException, ParserConfigurationException, SAXException {
        NormalizedSource source = normalizeNamedEntities(Files.readAllBytes(input));
        WaypointDiagnosticHandler diagnostics = new WaypointDiagnosticHandler(source.sourceMap());
        try (InputStream stream = new ByteArrayInputStream(source.bytes())) {
            XMLReader reader = diagnosticXmlReader();
            reader.setContentHandler(diagnostics);
            reader.setErrorHandler(new DiagnosticParseErrorHandler());
            reader.setEntityResolver((publicId, systemId) -> {
                throw new SAXException("External entity resolution is disabled");
            });
            reader.parse(new InputSource(stream));
        } catch (SAXParseException error) {
            SourcePosition position = source.sourceMap().position(error.getLineNumber(), error.getColumnNumber());
            addDiagnostic(error, new DiagnosticContext(input, position, diagnostics.currentPoint()));
            throw error;
        } catch (SAXException error) {
            addDiagnostic(error, new DiagnosticContext(input, null, diagnostics.currentPoint()));
            throw error;
        }

        try (InputStream stream = new ByteArrayInputStream(source.bytes())) {
            Document document = documentBuilder().parse(stream);
            return new ParsedDocument(document, diagnostics.points());
        } catch (SAXParseException error) {
            SourcePosition position = source.sourceMap().position(error.getLineNumber(), error.getColumnNumber());
            addDiagnostic(error, new DiagnosticContext(input, position, null));
            throw error;
        } catch (SAXException error) {
            addDiagnostic(error, new DiagnosticContext(input, null, null));
            throw error;
        }
    }

    private static XMLReader diagnosticXmlReader() throws ParserConfigurationException, SAXException {
        SAXParserFactory factory = SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setXIncludeAware(false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature(DOCTYPE_FEATURE, true);
        factory.setFeature(EXTERNAL_GENERAL_FEATURE, false);
        factory.setFeature(EXTERNAL_PARAMETER_FEATURE, false);
        XMLReader reader = factory.newSAXParser().getXMLReader();
        reader.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        reader.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return reader;
    }

    /**
     * Converts HTML named references for XML parsing and maps transformed parser positions to the original source.
     * XML's five predefined references and numeric references are left unchanged.
     *
     * @param source original XML bytes
     * @return normalized bytes with a source-position map
     */
    private static NormalizedSource normalizeNamedEntities(byte[] source) {
        SourceEncoding encoding = sourceEncoding(source);
        String original = new String(source, encoding.bomBytes(), source.length - encoding.bomBytes(), encoding.charset());
        Matcher matcher = NAMED_ENTITY_REFERENCE.matcher(original);
        StringBuilder normalized = new StringBuilder(original.length());
        List<SourceEdit> edits = new ArrayList<>();
        int copiedThrough = 0;
        int delta = 0;
        while (matcher.find()) {
            String name = matcher.group(1);
            if (XML_ENTITIES.contains(name)) continue;
            normalized.append(original, copiedThrough, matcher.start());
            int normalizedStart = normalized.length();
            String reference = matcher.group();
            String decoded = Parser.unescapeEntities(reference, false);
            String replacement;
            if (reference.equals(decoded)) {
                Log.append(Log.WARN_EVENTS, "Stripping unrecognized named entity " + reference + " from GPX input");
                replacement = "";
            } else {
                replacement = numericReferences(decoded);
            }
            normalized.append(replacement);
            delta += matcher.end() - matcher.start() - replacement.length();
            edits.add(new SourceEdit(normalizedStart, normalized.length(), matcher.start(), matcher.end(), delta));
            copiedThrough = matcher.end();
        }
        normalized.append(original, copiedThrough, original.length());
        String normalizedText = normalized.toString();
        byte[] normalizedBody = normalizedText.getBytes(encoding.charset());
        byte[] bytes = Arrays.copyOf(source, encoding.bomBytes() + normalizedBody.length);
        System.arraycopy(normalizedBody, 0, bytes, encoding.bomBytes(), normalizedBody.length);
        SourceMap sourceMap = new SourceMap(original, normalizedText, edits.toArray(SourceEdit[]::new), encoding.charset(),
                encoding.bomBytes());
        return new NormalizedSource(bytes, sourceMap);
    }

    private record SourceEncoding(Charset charset, int bomBytes) { }

    private static SourceEncoding sourceEncoding(byte[] source) {
        if (startsWith(source, 0xEF, 0xBB, 0xBF)) return new SourceEncoding(StandardCharsets.UTF_8, 3);
        if (startsWith(source, 0x00, 0x00, 0xFE, 0xFF)) {
            return new SourceEncoding(Charset.forName("UTF-32BE"), 4);
        }
        if (startsWith(source, 0xFF, 0xFE, 0x00, 0x00)) {
            return new SourceEncoding(Charset.forName("UTF-32LE"), 4);
        }
        if (startsWith(source, 0xFE, 0xFF)) return new SourceEncoding(StandardCharsets.UTF_16BE, 2);
        if (startsWith(source, 0xFF, 0xFE)) return new SourceEncoding(StandardCharsets.UTF_16LE, 2);
        if (startsWith(source, 0x00, 0x3C, 0x00, 0x3F)) return new SourceEncoding(StandardCharsets.UTF_16BE, 0);
        if (startsWith(source, 0x3C, 0x00, 0x3F, 0x00)) return new SourceEncoding(StandardCharsets.UTF_16LE, 0);
        String prefix = new String(source, 0, Math.min(source.length, 512), StandardCharsets.ISO_8859_1);
        Matcher declaration = Pattern.compile("encoding\\s*=\\s*['\"]([^'\"]+)['\"]").matcher(prefix);
        if (declaration.find()) {
            try {
                Charset charset = Charset.forName(declaration.group(1));
                if (charset.name().equalsIgnoreCase("UTF-16")) charset = StandardCharsets.UTF_16BE;
                if (charset.name().equalsIgnoreCase("UTF-32")) charset = Charset.forName("UTF-32BE");
                return new SourceEncoding(charset, 0);
            } catch (IllegalArgumentException ignored) {
                return new SourceEncoding(StandardCharsets.UTF_8, 0);
            }
        }
        return new SourceEncoding(StandardCharsets.UTF_8, 0);
    }

    private static boolean startsWith(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) return false;
        for (int index = 0; index < prefix.length; index++) {
            if ((bytes[index] & 0xFF) != prefix[index]) return false;
        }
        return true;
    }

    private static final class DiagnosticParseErrorHandler implements ErrorHandler {
        @Override
        public void warning(SAXParseException exception) { }

        @Override
        public void error(SAXParseException exception) throws SAXParseException { throw exception; }

        @Override
        public void fatalError(SAXParseException exception) throws SAXParseException { throw exception; }
    }

    /**
     * Encodes each Unicode code point as a numeric XML character reference.
     *
     * @param value decoded HTML entity value
     * @return XML-safe numeric references
     */
    private static String numericReferences(String value) {
        StringBuilder references = new StringBuilder();
        value.codePoints().forEach(codePoint -> references.append("&#").append(codePoint).append(';'));
        return references.toString();
    }

    /**
     * Returns only waypoint nodes that are direct children of the GPX document root.
     *
     * @param document parsed GPX document
     * @return immutable list of top-level waypoint elements
     * @throws SAXException if the root element is not {@code gpx}
     */
    private static List<Element> topLevelWaypoints(Document document) throws SAXException {
        Element root = document.getDocumentElement();
        if (root == null || !GPX_ROOT.equals(localName(root))) {
            throw new SAXException("The input document does not have a GPX root element");
        }
        List<Element> waypoints = new ArrayList<>();
        for (Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element && WAYPOINT.equals(localName(element))) waypoints.add(element);
        }
        return List.copyOf(waypoints);
    }

    /**
     * Builds a repository waypoint from the supported GPX fields.
     *
     * @param source source {@code wpt} element
     * @param symbolOverride optional symbol applied to every imported point
     * @return constructed GPX waypoint
     */
    private static WayPoint createWaypoint(Element source, String symbolOverride) {
        String latitude = source.getAttribute("lat");
        String longitude = source.getAttribute("lon");
        if (latitude.isBlank() || longitude.isBlank()) {
            throw new IllegalArgumentException("Waypoint is missing a required lat or lon attribute");
        }
        WayPoint.Builder builder = WayPoint.builder().lat(Double.parseDouble(latitude)).lon(Double.parseDouble(longitude));
        String elevation = childText(source, "ele");
        if (elevation != null && !elevation.isBlank()) builder.ele(Double.parseDouble(elevation.trim()));
        String name = childText(source, "name");
        String comment = childText(source, "cmt");
        String description = childText(source, "desc");
        String symbol = symbolOverride == null ? childText(source, "sym") : symbolOverride;
        if (name != null) builder.name(name);
        if (comment != null) builder.cmt(toPlainText(comment));
        if (description != null) builder.desc(toPlainText(description));
        if (symbol != null && !symbol.isBlank()) builder.sym(normalizeSymbol(symbol));
        return builder.build();
    }

    /**
     * Finds the first direct child with the requested namespace-independent element name.
     *
     * @param parent parent element
     * @param name local element name
     * @return child text, or {@code null} if the element is absent
     */
    private static String childText(Element parent, String name) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element && name.equals(localName(element))) return element.getTextContent();
        }
        return null;
    }

    /**
     * Converts XML text containing HTML markup or character references to plain Unicode text.
     *
     * @param value decoded XML element content
     * @return text with HTML tags removed, entities decoded, and nonbreaking spaces normalized
     */
    private static String toPlainText(String value) {
        org.jsoup.nodes.Element body = Jsoup.parseBodyFragment(Parser.unescapeEntities(value, false)).body();
        body.select("script,style,iframe,object").remove();
        return body.wholeText().replace('\u00a0', ' ');
    }

    /**
     * Normalizes an absolute symbol URL to its resource basename without its final extension.
     *
     * @param symbol GPX symbol value
     * @return normalized basename for a URL, or the unchanged value otherwise
     */
    private static String normalizeSymbol(String symbol) {
        if (!symbol.contains("://")) return symbol;
        try {
            URI uri = URI.create(symbol.trim());
            String path = uri.getPath();
            if (!uri.isAbsolute() || uri.getRawAuthority() == null || path == null || path.isBlank()) return symbol;
            String filename = path.substring(path.lastIndexOf('/') + 1);
            int extension = filename.lastIndexOf('.');
            if (extension > 0) filename = filename.substring(0, extension);
            return filename.isBlank() ? symbol : filename;
        } catch (IllegalArgumentException exception) {
            Log.append(Log.WARN_EVENTS, "Could not normalize malformed GPX symbol URL '" + symbol + "': "
                    + exception.getMessage());
            return symbol;
        }
    }

    /**
     * Finds category names at the Garmin waypoint-extension path, independent of namespace prefix.
     *
     * @param waypoint source waypoint
     * @return immutable category names in document order
     */
    private static List<String> extensionCategories(Element waypoint) {
        Element extensions = childElement(waypoint, EXTENSIONS);
        Element waypointExtension = childElement(extensions, WAYPOINT_EXTENSION);
        Element categories = childElement(waypointExtension, CATEGORIES);
        if (categories == null) return List.of();
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (Node node = categories.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element && CATEGORY.equals(localName(element))) {
                String name = element.getTextContent().trim();
                if (!name.isEmpty()) names.add(name);
            }
        }
        return List.copyOf(names);
    }

    /**
     * Finds the first nonblank State at the Garmin waypoint-extension address path, independent of namespace prefix.
     *
     * @param waypoint source waypoint
     * @return trimmed extension state, or {@code null} if none is present
     */
    private static String extensionRegion(Element waypoint) {
        for (Element extensions : childElements(waypoint, EXTENSIONS)) {
            for (Element waypointExtension : childElements(extensions, WAYPOINT_EXTENSION)) {
                for (Element address : childElements(waypointExtension, ADDRESS)) {
                    Element state = childElement(address, STATE);
                    if (state == null) continue;
                    String region = state.getTextContent().trim();
                    if (!region.isEmpty()) return region;
                }
            }
        }
        return null;
    }

    /**
     * Derives batch tags and the first state region from a GPX filename.
     *
     * @param file GPX file
     * @return filename-derived metadata
     */
    private static FilenameMetadata filenameMetadata(Path file) {
        String basename = file.getFileName().toString();
        int extensionIndex = basename.lastIndexOf('.');
        String stem = extensionIndex > 0 ? basename.substring(0, extensionIndex) : basename;
        List<String> tokens = new ArrayList<>();
        for (String token : FILE_NAME_SEPARATOR.split(stem)) {
            String cleaned = APOSTROPHE.matcher(token).replaceAll("");
            if (!cleaned.isEmpty()) tokens.add(cleaned);
        }

        Set<Integer> stateTokenIndexes = new HashSet<>();
        String region = null;
        for (int index = 0; index < tokens.size(); index++) {
            String state = stateAt(tokens, index);
            if (state == null) continue;
            if (region == null) region = state;
            int tokenCount = stateTokenCount(tokens, index, state);
            for (int offset = 0; offset < tokenCount; offset++) stateTokenIndexes.add(index + offset);
            index += tokenCount - 1;
        }

        LinkedHashSet<String> tags = new LinkedHashSet<>();
        for (int index = 0; index < tokens.size(); index++) {
            if (stateTokenIndexes.contains(index)) continue;
            String token = tokens.get(index);
            if (!token.codePoints().allMatch(Character::isLetterOrDigit) || isNumeric(token)) continue;
            String normalized = token.toLowerCase(Locale.ROOT);
            if (normalized.codePointCount(0, normalized.length()) < 2 || IGNORED_FILE_TOKENS.contains(normalized)) {
                continue;
            }
            int firstCodePointLength = Character.charCount(normalized.codePointAt(0));
            String tag = normalized.substring(0, firstCodePointLength).toUpperCase(Locale.ROOT)
                    + normalized.substring(firstCodePointLength);
            tags.add(tag);
        }
        return new FilenameMetadata(List.copyOf(tags), region);
    }

    /**
     * Finds a state beginning at a token index, preferring full names over postal abbreviations.
     *
     * @param tokens filename tokens
     * @param start starting token index
     * @return canonical state name, or {@code null}
     */
    private static String stateAt(List<String> tokens, int start) {
        for (String state : STATES) {
            String[] stateTokens = state.split(" ");
            if (matchesStateTokens(tokens, start, stateTokens)) return state;
        }
        return start < tokens.size() ? STATE_ABBREVIATIONS.get(tokens.get(start)) : null;
    }

    /**
     * Returns the number of filename tokens in the state name found at an index.
     *
     * @param tokens filename tokens
     * @param start state start index
     * @param state canonical state name
     * @return matching token count
     */
    private static int stateTokenCount(List<String> tokens, int start, String state) {
        if (STATE_ABBREVIATIONS.containsValue(state) && state.equals(STATE_ABBREVIATIONS.get(tokens.get(start)))) {
            return 1;
        }
        return state.split(" ").length;
    }

    /**
     * Checks whether a state name's tokens match at a filename position, ignoring case.
     *
     * @param tokens filename tokens
     * @param start starting token index
     * @param stateTokens candidate state name tokens
     * @return {@code true} when every state name token matches
     */
    private static boolean matchesStateTokens(List<String> tokens, int start, String[] stateTokens) {
        if (start + stateTokens.length > tokens.size()) return false;
        for (int offset = 0; offset < stateTokens.length; offset++) {
            if (!stateTokens[offset].equalsIgnoreCase(tokens.get(start + offset))) return false;
        }
        return true;
    }

    /**
     * Checks a token for digits with at most one decimal point.
     *
     * @param token filename token
     * @return {@code true} if the token represents a number
     */
    private static boolean isNumeric(String token) {
        return token.matches("\\d+(?:\\.\\d+)?");
    }

    private record FilenameMetadata(List<String> tags, String region) { }

    /**
     * Finds all direct child elements with the requested local name.
     *
     * @param parent parent element, or {@code null}
     * @param name local element name
     * @return matching children in document order
     */
    private static List<Element> childElements(Element parent, String name) {
        if (parent == null) return List.of();
        List<Element> elements = new ArrayList<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element && name.equals(localName(element))) elements.add(element);
        }
        return elements;
    }

    /**
     * Finds the first direct child element with the requested local name.
     *
     * @param parent parent element, or {@code null}
     * @param name local element name
     * @return matching child, or {@code null}
     */
    private static Element childElement(Element parent, String name) {
        if (parent == null) return null;
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element && name.equals(localName(element))) return element;
        }
        return null;
    }

    /**
     * Resolves an imported category to its stored case-insensitive spelling, creating it when needed.
     *
     * @param name imported category name
     * @param existingNames category names already present or created during this import
     * @return canonical repository category name
     */
    private static String ensureCategory(String name, Map<String, String> existingNames) {
        String existing = existingNames.get(name);
        if (existing != null) return existing;
        if (PointOfInterest.createCategory(name)) {
            existingNames.put(name, name);
            return name;
        }
        String canonical = PointOfInterest.findCategories().stream()
                .map(PointOfInterest.CollectionInfo::name)
                .filter(category -> category.equalsIgnoreCase(name))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Category disappeared during import: " + name));
        existingNames.put(name, canonical);
        return canonical;
    }

    /**
     * Returns a node's local XML name with a prefix fallback for namespace-unaware nodes.
     *
     * @param node XML node
     * @return local element name
     */
    private static String localName(Node node) {
        String name = node.getLocalName();
        if (name != null) return name;
        String qualifiedName = node.getNodeName();
        int separator = qualifiedName.indexOf(':');
        return separator < 0 ? qualifiedName : qualifiedName.substring(separator + 1);
    }

    /**
     * Reads a configuration path without allowing invalid persisted text to prevent the dialog opening.
     *
     * @param value configured path, or {@code null}
     * @return valid path or {@code null}
     */
    private static Path readPath(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Path.of(value);
        } catch (InvalidPathException exception) {
            Log.append(Log.WARN_EVENTS, "Ignoring invalid saved Load Points input path: " + exception.getMessage());
            return null;
        }
    }

    /**
     * Reads a nonblank optional string from configuration.
     *
     * @param value saved value
     * @return trimmed value, or {@code null}
     */
    private static String readOptional(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * Reads one configured array or newline-delimited legacy string as an immutable list of names.
     *
     * @param value stored array, frame, or string value
     * @return normalized names
     */
    private static List<String> readNames(Object value) {
        List<String> names = new ArrayList<>();
        if (value instanceof DataFrame frame) {
            for (int index = 0; index < frame.getFieldCount(); index++) {
                addConfiguredName(names, frame.getField(index).getObjectValue());
            }
        } else if (value instanceof Object[] values) {
            for (Object item : values) addConfiguredName(names, item);
        } else if (value != null) {
            for (String line : value.toString().split("\\R")) addConfiguredName(names, line);
        }
        return List.copyOf(new LinkedHashSet<>(names));
    }

    /**
     * Adds one nonblank configuration value to the mutable read accumulator.
     *
     * @param names accumulator
     * @param value stored value
     */
    private static void addConfiguredName(List<String> names, Object value) {
        if (value != null) {
            String decoded = decodeConfigValue(value.toString());
            if (!decoded.isBlank()) names.add(decoded.trim());
        }
    }

    /**
     * Stores a list as an array-biased configuration frame to preserve arbitrary characters in names.
     *
     * @param section destination task configuration
     * @param key setting name
     * @param names names to store
     */
    private static void writeNames(Config section, String key, List<String> names) {
        if (names.isEmpty()) return;
        Config values = new Config();
        values.setArrayBias(true);
        names.stream().map(LoadPoints::encodeConfigValue).forEach(values::add);
        section.put(key, values);
    }

    /**
     * Encodes non-ASCII configuration text as URL-safe Base64 to avoid lossy shared-library file conversion.
     *
     * @param value setting value
     * @return ASCII-safe value when needed, or the unchanged value
     */
    private static String encodeConfigValue(String value) {
        if (value.startsWith(ENCODED_CONFIG_VALUE_PREFIX) || value.chars().anyMatch(character -> character > 0x7f)) {
            String encoded = java.util.Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(value.getBytes(StandardCharsets.UTF_8));
            return ENCODED_CONFIG_VALUE_PREFIX + encoded;
        }
        return value;
    }

    /**
     * Decodes task values written in the ASCII-safe format while leaving legacy plain text unchanged.
     *
     * @param value saved setting value
     * @return decoded value, or the original value if it is not valid encoded data
     */
    private static String decodeConfigValue(String value) {
        if (value == null || !value.startsWith(ENCODED_CONFIG_VALUE_PREFIX)) return value;
        try {
            byte[] decoded = java.util.Base64.getUrlDecoder()
                    .decode(value.substring(ENCODED_CONFIG_VALUE_PREFIX.length()));
            return new String(decoded, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException exception) {
            Log.append(Log.WARN_EVENTS, "Ignoring malformed encoded Load Points setting");
            return value;
        }
    }


    /**
     * Handles recoverable and fatal XML parser diagnostics.
     */
    private static final class XmlErrorHandler implements ErrorHandler {
        /**
         * Logs an XML warning and allows parsing to continue.
         *
         * @param exception parser warning
         */
        @Override
        public void warning(SAXParseException exception) {
            Log.append(Log.WARN_EVENTS, "GPX XML warning: " + exception.getMessage());
        }

        /**
         * Stops parsing after an XML error.
         *
         * @param exception parser error
         * @throws SAXParseException always, because an invalid XML document cannot be imported
         */
        @Override
        public void error(SAXParseException exception) throws SAXParseException {
            throw exception;
        }

        /**
         * Stops parsing after a fatal XML error.
         *
         * @param exception fatal parser error
         * @throws SAXParseException always, because parsing cannot continue
         */
        @Override
        public void fatalError(SAXParseException exception) throws SAXParseException {
            throw exception;
        }
    }
}