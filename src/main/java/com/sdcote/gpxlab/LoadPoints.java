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
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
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
        if (!Files.isRegularFile(input) || !Files.isReadable(input)) {
            throw new IOException("The GPX file is not a readable regular file: " + input);
        }
        progress.accept(-1.0, "Opening GPX file " + input);
        Document document = parseDocument(input);
        List<Element> waypoints = topLevelWaypoints(document);
        int recordsRead = waypoints.size();
        progress.accept(recordsRead == 0 ? 1.0 : 0.05,
                "Read " + recordsRead + " top-level waypoint record" + (recordsRead == 1 ? "" : "s"));
        Set<String> existingCollections = new HashSet<>();
        PointOfInterest.findCollections().forEach(collection -> existingCollections.add(collection.name()));
        int pointsSaved = 0;
        for (int index = 0; index < recordsRead; index++) {
            Element source = waypoints.get(index);
            double currentProgress = 0.05 + 0.9 * index / recordsRead;
            progress.accept(currentProgress, "Reading waypoint " + (index + 1) + " of " + recordsRead);
            WayPoint waypoint = createWaypoint(source, parameters.symbol());
            LinkedHashSet<String> pointCollections = new LinkedHashSet<>(parameters.collections());
            pointCollections.addAll(extensionCategories(source));
            for (String collection : pointCollections) {
                ensureCollection(collection, existingCollections);
                progress.accept(currentProgress, "Ensured collection '" + collection + "' for waypoint "
                        + (index + 1) + " of " + recordsRead);
            }
            PointOfInterest.Entry entry = PointOfInterest.insert(waypoint, parameters.region());
            progress.accept(currentProgress, "Saved waypoint " + (index + 1) + " of " + recordsRead
                    + " as point " + entry.id());
            for (String tag : parameters.tags()) {
                PointOfInterest.addTag(entry.id(), tag);
                progress.accept(currentProgress, "Applied tag '" + tag + "' to point " + entry.id());
            }
            for (String collection : pointCollections) {
                PointOfInterest.addToCollection(entry.id(), collection);
                progress.accept(currentProgress, "Added point " + entry.id() + " to collection '" + collection + "'");
            }
            pointsSaved++;
            progress.accept(0.05 + 0.9 * pointsSaved / recordsRead,
                    "Processed waypoint " + pointsSaved + " of " + recordsRead + "; " + pointsSaved + " points saved");
        }
        progress.accept(1.0, "Completed: " + recordsRead + " records read; " + pointsSaved + " points saved");
        return new Result(recordsRead, pointsSaved);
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
                        ErrorDialog.determineRootCause(error), error);
                errorDialog.setOnHidden(event -> status.close());
            });
        }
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
     * Parses a GPX file while reporting parser diagnostics through the logging framework.
     *
     * @param input source GPX path
     * @return parsed XML document
     * @throws IOException if the file cannot be read
     * @throws ParserConfigurationException if a secure parser cannot be created
     * @throws SAXException if the file is malformed or attempts unsafe XML features
     */
    private static Document parseDocument(Path input)
            throws IOException, ParserConfigurationException, SAXException {
        byte[] source = Files.readAllBytes(input);
        try (InputStream stream = new ByteArrayInputStream(normalizeNamedEntities(source))) {
            return documentBuilder().parse(stream);
        }
    }

    /**
     * Converts raw HTML named references into XML numeric references while preserving the original file bytes.
     * XML's five predefined references and numeric references are left for the XML parser to process.
     *
     * @param source original XML bytes
     * @return bytes with recognized HTML references made valid for XML parsing
     */
    private static byte[] normalizeNamedEntities(byte[] source) {
        String xml = new String(source, StandardCharsets.ISO_8859_1);
        Matcher matcher = NAMED_ENTITY_REFERENCE.matcher(xml);
        StringBuffer normalized = new StringBuffer(xml.length());
        while (matcher.find()) {
            String reference = matcher.group();
            String name = matcher.group(1);
            if (XML_ENTITIES.contains(name)) continue;
            String decoded = Parser.unescapeEntities(reference, false);
            String replacement;
            if (reference.equals(decoded)) {
                Log.append(Log.WARN_EVENTS, "Stripping unrecognized named entity " + reference + " from GPX input");
                replacement = "";
            } else {
                replacement = numericReferences(decoded);
            }
            matcher.appendReplacement(normalized, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(normalized);
        return normalized.toString().getBytes(StandardCharsets.ISO_8859_1);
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
     * Creates a collection only when its exact name is not already present.
     *
     * @param name collection name
     * @param existingNames names already present or created during this import
     */
    private static void ensureCollection(String name, Set<String> existingNames) {
        if (existingNames.add(name)) PointOfInterest.createCollection(name, null);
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