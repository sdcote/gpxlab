package com.sdcote.gpxlab;

import coyote.commons.log.Log;
import io.jenetics.jpx.Bounds;
import io.jenetics.jpx.Email;
import io.jenetics.jpx.GPX;
import io.jenetics.jpx.Link;
import io.jenetics.jpx.Metadata;
import io.jenetics.jpx.Person;
import io.jenetics.jpx.Route;
import io.jenetics.jpx.Track;
import io.jenetics.jpx.TrackSegment;
import io.jenetics.jpx.WayPoint;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

import org.w3c.dom.Document;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

/** Converts KML 2.x and namespace-less KML documents to GPX 1.1 using JPX. */
public final class KmlToGpx {
    private static final String CREATOR = "GPXLab KML to GPX";
    private static final String ELEMENT_PLACEMARK = "Placemark";
    private static final String ELEMENT_FOLDER = "Folder";
    private static final String ELEMENT_DOCUMENT = "Document";
    private static final String ELEMENT_DESCRIPTION = "description";
    private static final Pattern DATA_WHITESPACE = Pattern.compile("\\s+");
    private static final List<String> IMAGE_EXTENSIONS = List.of(
            ".avif", ".gif", ".heic", ".jpeg", ".jpg", ".png", ".tif", ".tiff", ".webp");

    /** Progress callback for clients which want to report the number of processed placemarks. */
    private static final BiConsumer<Double, String> NO_PROGRESS = (progress, message) -> { };

    /** Prevents construction of the stateless converter. */
    private KmlToGpx() { }

    /**
     * Converts a KML file to a GPX object using default conversion policies.
     *
     * @param input KML file path
     * @return converted GPX data
     * @throws IOException if the file cannot be read or contains malformed or unsafe XML
     */
    public static GPX convert(Path input) throws IOException {
        return convert(input, KmlConversionOptions.defaults(), NO_PROGRESS);
    }

    /**
     * Converts a KML file to a GPX object.
     *
     * @param input KML file path
     * @param options conversion policies
     * @return converted GPX data
     * @throws IOException if the file cannot be read or contains malformed or unsafe XML
     */
    public static GPX convert(Path input, KmlConversionOptions options) throws IOException {
        return convert(input, options, NO_PROGRESS);
    }

    /**
     * Converts a KML file and reports progress after each Placemark is processed.
     *
     * @param input KML file path
     * @param options conversion policies
     * @param progress progress callback receiving a fraction in {@code [0,1]} and a message
     * @return converted GPX data
     * @throws IOException if the file cannot be read or contains malformed or unsafe XML
     */
    public static GPX convert(Path input, KmlConversionOptions options, BiConsumer<Double, String> progress)
            throws IOException {
        return convertWithFrontmatter(input, options, progress).gpx();
    }

    /**
     * Converts a KML file to GPX and creates Hugo waypoint frontmatter from valid Point geometries.
     *
     * @param input KML file path
     * @param options conversion policies
     * @param progress progress callback receiving a fraction in {@code [0,1]} and a message
     * @return GPX data and serialized frontmatter
     * @throws IOException if the file cannot be read or contains malformed or unsafe XML
     */
    public static ConversionResult convertWithFrontmatter(Path input, KmlConversionOptions options,
                                                            BiConsumer<Double, String> progress) throws IOException {
        Objects.requireNonNull(input, "input");
        try (InputStream stream = Files.newInputStream(input)) {
            return convertWithFrontmatter(stream, options, progress);
        }
    }

    /**
     * Converts KML XML read from an input stream without closing the caller-owned stream.
     *
     * @param input KML XML stream
     * @return converted GPX data
     * @throws IOException if the XML is malformed or unsafe
     */
    public static GPX convert(InputStream input) throws IOException {
        return convert(input, KmlConversionOptions.defaults(), NO_PROGRESS);
    }

    /**
     * Converts KML XML read from an input stream without closing the caller-owned stream.
     *
     * @param input KML XML stream
     * @param options conversion policies
     * @return converted GPX data
     * @throws IOException if the XML is malformed or unsafe
     */
    public static GPX convert(InputStream input, KmlConversionOptions options) throws IOException {
        return convert(input, options, NO_PROGRESS);
    }

    /**
     * Converts KML XML read from an input stream and reports progress after each Placemark.
     *
     * @param input KML XML stream
     * @param options conversion policies
     * @param progress progress callback receiving a fraction in {@code [0,1]} and a message
     * @return converted GPX data
     * @throws IOException if the XML is malformed or unsafe
     */
    public static GPX convert(InputStream input, KmlConversionOptions options,
                              BiConsumer<Double, String> progress) throws IOException {
        return convertWithFrontmatter(input, options, progress).gpx();
    }

    /**
     * Converts KML XML read from an input stream and produces corresponding Hugo waypoint frontmatter.
     * The caller-owned stream remains open.
     *
     * @param input KML XML stream
     * @param options conversion policies
     * @param progress progress callback receiving a fraction in {@code [0,1]} and a message
     * @return GPX data and serialized frontmatter
     * @throws IOException if the XML is malformed or unsafe
     */
    public static ConversionResult convertWithFrontmatter(InputStream input, KmlConversionOptions options,
                                                           BiConsumer<Double, String> progress) throws IOException {
        Objects.requireNonNull(input, "input");
        return convertDocument(parse(new InputSource(input)), options, progress);
    }

    /**
     * Converts a string containing KML XML using default conversion policies.
     *
     * @param input KML XML text
     * @return converted GPX data
     * @throws IOException if the XML is malformed or unsafe
     */
    public static GPX convert(String input) throws IOException {
        return convert(input, KmlConversionOptions.defaults(), NO_PROGRESS);
    }

    /**
     * Converts a string containing KML XML.
     *
     * @param input KML XML text
     * @param options conversion policies
     * @return converted GPX data
     * @throws IOException if the XML is malformed or unsafe
     */
    public static GPX convert(String input, KmlConversionOptions options) throws IOException {
        return convert(input, options, NO_PROGRESS);
    }

    /**
     * Converts a string containing KML XML and reports progress after each Placemark.
     *
     * @param input KML XML text
     * @param options conversion policies
     * @param progress progress callback receiving a fraction in {@code [0,1]} and a message
     * @return converted GPX data
     * @throws IOException if the XML is malformed or unsafe
     */
    public static GPX convert(String input, KmlConversionOptions options,
                              BiConsumer<Double, String> progress) throws IOException {
        return convertWithFrontmatter(input, options, progress).gpx();
    }

    /**
     * Converts KML XML text to GPX and Hugo waypoint frontmatter using default conversion policies.
     *
     * @param input KML XML text
     * @return GPX data and serialized frontmatter
     * @throws IOException if the XML is malformed or unsafe
     */
    public static ConversionResult convertWithFrontmatter(String input) throws IOException {
        return convertWithFrontmatter(input, KmlConversionOptions.defaults(), NO_PROGRESS);
    }

    /**
     * Converts KML XML text to GPX and Hugo waypoint frontmatter.
     *
     * @param input KML XML text
     * @param options conversion policies
     * @return GPX data and serialized frontmatter
     * @throws IOException if the XML is malformed or unsafe
     */
    public static ConversionResult convertWithFrontmatter(String input, KmlConversionOptions options)
            throws IOException {
        return convertWithFrontmatter(input, options, NO_PROGRESS);
    }

    /**
     * Converts KML XML text to GPX and Hugo waypoint frontmatter with progress reporting.
     *
     * @param input KML XML text
     * @param options conversion policies
     * @param progress progress callback receiving a fraction in {@code [0,1]} and a message
     * @return GPX data and serialized frontmatter
     * @throws IOException if the XML is malformed or unsafe
     */
    public static ConversionResult convertWithFrontmatter(String input, KmlConversionOptions options,
                                                           BiConsumer<Double, String> progress) throws IOException {
        Objects.requireNonNull(input, "input");
        return convertDocument(parse(new InputSource(new StringReader(input))), options, progress);
    }

    /**
     * Converts a KML file and serializes the GPX document to the requested path.
     *
     * @param input KML input path
     * @param output GPX output path
     * @throws IOException if reading the KML or writing the GPX fails
     */
    public static void write(Path input, Path output) throws IOException {
        write(input, output, KmlConversionOptions.defaults());
    }

    /**
     * Converts a KML file and serializes the GPX document to the requested path.
     *
     * @param input KML input path
     * @param output GPX output path
     * @param options conversion policies
     * @throws IOException if reading the KML or writing the GPX fails
     */
    public static void write(Path input, Path output, KmlConversionOptions options) throws IOException {
        Objects.requireNonNull(output, "output");
        write(convert(input, options), output);
    }

    /**
     * Converts KML from an input stream and writes GPX to the caller-owned output stream.
     *
     * @param input KML XML stream, which remains open
     * @param output GPX stream, which remains open
     * @throws IOException if parsing or serialization fails
     */
    public static void write(InputStream input, OutputStream output) throws IOException {
        write(input, output, KmlConversionOptions.defaults());
    }

    /**
     * Converts KML from an input stream and writes GPX to the caller-owned output stream.
     *
     * @param input KML XML stream, which remains open
     * @param output GPX stream, which remains open
     * @param options conversion policies
     * @throws IOException if parsing or serialization fails
     */
    public static void write(InputStream input, OutputStream output, KmlConversionOptions options)
            throws IOException {
        Objects.requireNonNull(output, "output");
        write(convert(input, options), output);
    }

    /**
     * Serializes a GPX value using JPX's standards-compliant 1.1 writer.
     *
     * @param gpx GPX data to write
     * @param output destination path
     * @throws IOException if serialization or file writing fails
     */
    public static void write(GPX gpx, Path output) throws IOException {
        Objects.requireNonNull(gpx, "gpx");
        Objects.requireNonNull(output, "output");
        GPX.Writer.DEFAULT.write(gpx, output);
    }

    /**
     * Serializes a GPX value using JPX's standards-compliant 1.1 writer.
     *
     * @param gpx GPX data to write
     * @param output caller-owned output stream, which remains open
     * @throws IOException if serialization fails
     */
    public static void write(GPX gpx, OutputStream output) throws IOException {
        Objects.requireNonNull(gpx, "gpx");
        Objects.requireNonNull(output, "output");
        GPX.Writer.DEFAULT.write(gpx, output);
    }

    /**
     * Parses KML with a namespace-aware, external-entity-disabled DOM builder.
     *
     * @param source source of KML XML
     * @return parsed KML document
     * @throws IOException if secure parser creation or XML parsing fails
     */
    private static Document parse(InputSource source) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new XmlParseErrorHandler());
            return builder.parse(source);
        } catch (ParserConfigurationException | SAXException | IllegalArgumentException exception) {
            throw new IOException("Could not securely parse the KML document", exception);
        }
    }

    /**
     * Builds GPX content from a parsed KML document and updates progress at each Placemark.
     *
     * @param document parsed KML DOM
     * @param options conversion policies
     * @param progress callback receiving a fraction and activity message
     * @return converted GPX data
     */
    private static ConversionResult convertDocument(Document document, KmlConversionOptions options,
                                                    BiConsumer<Double, String> progress) {
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(progress, "progress");
        org.w3c.dom.Element root = document.getDocumentElement();
        Map<String, String> styleUrls = collectStyles(root);
        List<Placemark> placemarks = new ArrayList<>();
        List<String> rootFolders = new ArrayList<>();
        if (localName(root).equals(ELEMENT_FOLDER)) {
            String name = firstText(root, "name");
            if (name != null) rootFolders.add(name);
        }
        collectPlacemarks(root, rootFolders, placemarks);
        progress.accept(0.05, "Parsed KML; found " + placemarks.size() + " placemark(s)");

        GPX.Builder gpx = GPX.builder().creator(CREATOR);
        List<Coordinate> emitted = new ArrayList<>();
        List<WaypointFrontmatter> frontmatterWaypoints = new ArrayList<>();
        org.w3c.dom.Element metadataSource = findMetadataContainer(root);
        if (metadataSource != null) gpx.metadata(buildMetadata(metadataSource));

        for (int i = 0; i < placemarks.size(); i++) {
            Placemark entry = placemarks.get(i);
            String label = firstText(entry.element(), "name");
            progress.accept(0.1 + (0.8 * i / Math.max(1, placemarks.size())),
                    "Converting placemark " + (i + 1) + "/" + placemarks.size() +
                            (label == null ? "" : ": " + label));
            processPlacemark(entry, styleUrls, options, gpx, emitted, frontmatterWaypoints);
            progress.accept(0.1 + (0.8 * (i + 1) / Math.max(1, placemarks.size())),
                    "Processed placemark " + (i + 1) + "/" + placemarks.size());
        }
        if (!emitted.isEmpty()) {
            Metadata.Builder metadata = gpx.metadata().map(Metadata::toBuilder).orElseGet(Metadata::builder);
            metadata.bounds(Bounds.of(emitted.stream().mapToDouble(Coordinate::latitude).min().orElseThrow(),
                    emitted.stream().mapToDouble(Coordinate::longitude).min().orElseThrow(),
                    emitted.stream().mapToDouble(Coordinate::latitude).max().orElseThrow(),
                    emitted.stream().mapToDouble(Coordinate::longitude).max().orElseThrow()));
            gpx.metadata(metadata.build());
        }
        int pointCount = gpx.wayPoints().size() +
                gpx.routes().stream().mapToInt(route -> route.getPoints().size()).sum() +
                gpx.tracks().stream().flatMap(track -> track.getSegments().stream())
                        .mapToInt(segment -> segment.getPoints().size()).sum();
        progress.accept(1.0, "Conversion complete: " + pointCount + " point(s), " +
                gpx.wayPoints().size() + " waypoint(s), " + gpx.routes().size() + " route(s), " +
                gpx.tracks().size() + " track(s)");
        return new ConversionResult(gpx.build(), waypointFrontmatter(frontmatterWaypoints));
    }

    /**
     * Finds the top-level Document, falling back to a root Folder for document metadata.
     *
     * @param root KML root element
     * @return metadata source or null when no suitable container exists
     */
    private static org.w3c.dom.Element findMetadataContainer(org.w3c.dom.Element root) {
        if (localName(root).equals(ELEMENT_FOLDER) || localName(root).equals(ELEMENT_DOCUMENT)) return root;
        org.w3c.dom.Element document = findFirstDescendant(root, ELEMENT_DOCUMENT);
        return document == null ? findFirstDescendant(root, ELEMENT_FOLDER) : document;
    }

    /**
     * Builds GPX metadata from a KML Document or root Folder.
     *
     * @param source KML metadata container
     * @return metadata containing only standard GPX fields
     */
    private static Metadata buildMetadata(org.w3c.dom.Element source) {
        Metadata.Builder metadata = Metadata.builder();
        text(source, "name").ifPresent(metadata::name);
        String description = text(source, ELEMENT_DESCRIPTION).orElse(null);
        if (description != null) {
            HtmlDescription parsed = parseDescription(description);
            if (!parsed.text().isBlank()) metadata.desc(parsed.text());
            parsed.links().forEach(metadata::addLink);
        }
        org.w3c.dom.Element author = firstChild(source, "author");
        if (author != null && isAtom(author)) {
            String name = firstText(author, "name");
            String emailText = firstText(author, "email");
            Email email = parseEmail(emailText);
            if (name != null || email != null) {
                metadata.author(email == null ? Person.of(name) : Person.of(name, email));
            }
        }
        for (org.w3c.dom.Element atomLink : childElements(source)) {
            if (localName(atomLink).equals("link") && isAtom(atomLink)) addLink(metadata, atomLink);
        }
        parseTime(source).ifPresent(metadata::time);
        return metadata.build();
    }

    /**
     * Recursively collects Placemark nodes together with the names of their containing folders.
     *
     * @param parent node whose direct children are traversed
     * @param folders current folder path
     * @param results destination collection
     */
    private static void collectPlacemarks(org.w3c.dom.Element parent, List<String> folders, List<Placemark> results) {
        for (org.w3c.dom.Element child : childElements(parent)) {
            if (localName(child).equals(ELEMENT_PLACEMARK)) {
                results.add(new Placemark(child, folders));
            } else {
                List<String> childFolders = folders;
                if (localName(child).equals(ELEMENT_FOLDER)) {
                    String name = firstText(child, "name");
                    if (name != null && !name.isBlank()) {
                        childFolders = new ArrayList<>(folders);
                        childFolders.add(name.strip());
                    }
                }
                collectPlacemarks(child, childFolders, results);
            }
        }
    }

    /**
     * Converts all direct geometries of one Placemark and groups track segments into one GPX track.
     *
     * @param placemark KML placemark and its folder path
     * @param styles style index
     * @param options conversion policies
     * @param gpx destination GPX builder
     * @param emitted list used to calculate document bounds
     */
    private static void processPlacemark(Placemark placemark, Map<String, String> styles,
                                         KmlConversionOptions options, GPX.Builder gpx,
                                         List<Coordinate> emitted, List<WaypointFrontmatter> frontmatterWaypoints) {
        org.w3c.dom.Element source = placemark.element();
        PlacemarkData data = placemarkData(source, placemark.folders(), styles, options);
        List<TrackSegment> trackSegments = new ArrayList<>();
        List<List<WayPoint>> routePoints = new ArrayList<>();
        List<WayPoint> points = new ArrayList<>();
        for (org.w3c.dom.Element geometry : geometryChildren(source)) {
            collectGeometry(geometry, data, options, points, routePoints, trackSegments, emitted,
                    frontmatterWaypoints);
        }
        points.forEach(gpx::addWayPoint);
        for (List<WayPoint> route : routePoints) {
            if (!route.isEmpty()) gpx.addRoute(buildRoute(data, route));
        }
        if (!trackSegments.isEmpty()) gpx.addTrack(buildTrack(data, trackSegments));
    }

    /**
     * Converts one geometry and recursively visits nested MultiGeometry collections.
     *
     * @param geometry KML geometry element
     * @param data inherited Placemark fields
     * @param options conversion policies
     * @param points output waypoints
     * @param routes output route point lists
     * @param tracks output track segments
     * @param emitted coordinates contributing to metadata bounds
     * @param frontmatterWaypoints output Hugo waypoint entries
     */
    private static void collectGeometry(org.w3c.dom.Element geometry, PlacemarkData data, KmlConversionOptions options,
                                        List<WayPoint> points, List<List<WayPoint>> routes,
                                        List<TrackSegment> tracks, List<Coordinate> emitted,
                                        List<WaypointFrontmatter> frontmatterWaypoints) {
        switch (localName(geometry)) {
            case "MultiGeometry" -> {
                for (org.w3c.dom.Element child : childElements(geometry)) {
                    if (isGeometry(child)) collectGeometry(child, data, options, points, routes, tracks, emitted,
                            frontmatterWaypoints);
                }
            }
            case "Point" -> {
                Coordinate coordinate = firstCoordinate(geometry);
                if (coordinate != null) {
                    WayPoint.Builder waypoint = point(coordinate, data.time()).toBuilder();
                    if (data.name() != null) waypoint.name(data.name());
                    if (data.description() != null) waypoint.desc(data.description());
                    if (data.comment() != null) waypoint.cmt(data.comment());
                    if (data.type() != null) waypoint.type(data.type());
                    if (data.symbol() != null) waypoint.sym(data.symbol());
                    data.links().forEach(waypoint::addLink);
                    points.add(waypoint.build());
                    emitted.add(coordinate);
                    frontmatterWaypoints.add(new WaypointFrontmatter(coordinate, data.name(),
                            combineNote(data.description(), data.comment()), data.images()));
                }
            }
            case "LineString" -> {
                List<Coordinate> coordinates = coordinateList(geometry);
                List<WayPoint> waypoints = waypoints(coordinates);
                emitted.addAll(coordinates);
                if (classifyLine(data.lineTypeHint(), data.folders(), options) ==
                        KmlConversionOptions.LineStringPolicy.ROUTE) {
                    routes.add(waypoints);
                } else if (!waypoints.isEmpty()) {
                    tracks.add(TrackSegment.of(waypoints));
                }
            }
            case "Track" -> {
                TrackSegment segment = gxTrack(geometry);
                if (!segment.getPoints().isEmpty()) {
                    tracks.add(segment);
                    segment.getPoints().forEach(point -> emitted.add(coordinate(point)));
                }
            }
            case "MultiTrack" -> {
                for (org.w3c.dom.Element track : descendantsDirect(geometry, "Track")) {
                    collectGeometry(track, data, options, points, routes, tracks, emitted, frontmatterWaypoints);
                }
            }
            case "Polygon" -> collectPolygon(geometry, data, options, routes, tracks, emitted);
            default -> { }
        }
    }

    /**
     * Converts polygon rings according to the selected policy, closing each valid ring when needed.
     *
     * @param polygon KML polygon
     * @param data inherited Placemark fields
     * @param options conversion policies
     * @param routes output routes
     * @param tracks output tracks
     * @param emitted coordinates contributing to metadata bounds
     */
    private static void collectPolygon(org.w3c.dom.Element polygon, PlacemarkData data, KmlConversionOptions options,
                                       List<List<WayPoint>> routes, List<TrackSegment> tracks,
                                       List<Coordinate> emitted) {
        if (options.polygonPolicy() == KmlConversionOptions.PolygonPolicy.SKIP) return;
        List<org.w3c.dom.Element> rings = new ArrayList<>();
        org.w3c.dom.Element outer = firstDescendant(polygon, "outerBoundaryIs");
        if (outer != null) {
            org.w3c.dom.Element ring = firstDescendant(outer, "LinearRing");
            if (ring != null) rings.add(ring);
        }
        if (options.includeInnerPolygonRings()) {
            for (org.w3c.dom.Element boundary : descendantsDirect(polygon, "innerBoundaryIs")) {
                org.w3c.dom.Element ring = firstDescendant(boundary, "LinearRing");
                if (ring != null) rings.add(ring);
            }
        }
        for (org.w3c.dom.Element ring : rings) {
            List<Coordinate> coordinates = coordinateList(ring);
            if (coordinates.size() < 3) continue;
            if (!samePosition(coordinates.getFirst(), coordinates.getLast())) coordinates.add(coordinates.getFirst());
            List<WayPoint> points = waypoints(coordinates);
            emitted.addAll(coordinates);
            if (options.polygonPolicy() == KmlConversionOptions.PolygonPolicy.AS_CLOSED_ROUTE) {
                routes.add(points);
            } else {
                tracks.add(TrackSegment.of(points));
            }
        }
    }

    /**
     * Pairs gx:Track timestamps and coordinates by original index, retaining alignment across invalid points.
     *
     * @param track KML gx:Track element
     * @return track segment containing all valid coordinate tuples
     */
    private static TrackSegment gxTrack(org.w3c.dom.Element track) {
        List<String> times = new ArrayList<>();
        List<String> coordinateTokens = new ArrayList<>();
        for (org.w3c.dom.Element child : childElements(track)) {
            if (localName(child).equals("when")) times.add(child.getTextContent().strip());
            else if (localName(child).equals("coord")) coordinateTokens.add(child.getTextContent().strip());
        }
        List<WayPoint> points = new ArrayList<>();
        for (int i = 0; i < coordinateTokens.size(); i++) {
            Coordinate coordinate = parseCoordinateTuple(coordinateTokens.get(i), false);
            if (coordinate == null) continue;
            Instant time = i < times.size() ? parseInstant(times.get(i)).orElse(null) : null;
            points.add(point(coordinate, time));
        }
        return TrackSegment.of(points);
    }

    /**
     * Builds a GPX route using fields mapped from the parent Placemark.
     *
     * @param data inherited Placemark fields
     * @param points route points
     * @return constructed GPX route
     */
    private static Route buildRoute(PlacemarkData data, List<WayPoint> points) {
        Route.Builder route = Route.builder().points(points);
        applyCommonFields(route, data);
        return route.build();
    }

    /**
     * Builds one GPX track from the collected geometry segments and Placemark fields.
     *
     * @param data inherited Placemark fields
     * @param segments track segments
     * @return constructed GPX track
     */
    private static Track buildTrack(PlacemarkData data, List<TrackSegment> segments) {
        Track.Builder track = Track.builder().segments(segments);
        applyCommonFields(track, data);
        return track.build();
    }

    /**
     * Applies fields shared by GPX route and track builders.
     *
     * @param builder route or track builder
     * @param data source Placemark fields
     */
    private static void applyCommonFields(Route.Builder builder, PlacemarkData data) {
        if (data.name() != null) builder.name(data.name());
        if (data.description() != null) builder.desc(data.description());
        if (data.comment() != null) builder.cmt(data.comment());
        if (data.type() != null) builder.type(data.type());
        data.links().forEach(builder::addLink);
    }

    /**
     * Applies fields shared by GPX route and track builders.
     *
     * @param builder track builder
     * @param data source Placemark fields
     */
    private static void applyCommonFields(Track.Builder builder, PlacemarkData data) {
        if (data.name() != null) builder.name(data.name());
        if (data.description() != null) builder.desc(data.description());
        if (data.comment() != null) builder.cmt(data.comment());
        if (data.type() != null) builder.type(data.type());
        data.links().forEach(builder::addLink);
    }

    /**
     * Builds a standard GPX waypoint from one validated coordinate.
     *
     * @param coordinate latitude, longitude and optional elevation
     * @param time optional timestamp
     * @return waypoint with no extension data
     */
    private static WayPoint point(Coordinate coordinate, Instant time) {
        WayPoint.Builder point = WayPoint.builder().lat(coordinate.latitude()).lon(coordinate.longitude());
        if (coordinate.elevation() != null) point.ele(coordinate.elevation());
        if (time != null) point.time(time);
        return point.build();
    }

    /**
     * Builds waypoint values for a coordinate list.
     *
     * @param coordinates validated coordinates
     * @return waypoints with their elevations retained
     */
    private static List<WayPoint> waypoints(List<Coordinate> coordinates) {
        return coordinates.stream().map(coordinate -> point(coordinate, null)).toList();
    }

    /**
     * Creates metadata fields and links shared by all geometries in a Placemark.
     *
     * @param source Placemark element
     * @param folders containing folder names
     * @param styles indexed KML style mapping
     * @param options conversion policies
     * @return parsed Placemark values
     */
    private static PlacemarkData placemarkData(org.w3c.dom.Element source, List<String> folders, Map<String, String> styles,
                                               KmlConversionOptions options) {
        String name = text(source, "name").orElse(null);
        HtmlDescription description = parseDescription(text(source, ELEMENT_DESCRIPTION).orElse(""));
        List<Link> links = new ArrayList<>(description.links());
        for (org.w3c.dom.Element link : descendants(source, "link")) {
            if (isAtom(link)) addLink(links, link, null);
        }
        String snippet = firstText(source, "Snippet");
        if (snippet == null) snippet = firstText(source, "snippet");
        if (snippet != null && snippet.strip().equals(description.text())) snippet = null;
        Map<String, String> extra = structuredValues(source, options.includeExtendedData());
        String fixedComment = text(source, "address").orElse(null);
        if (fixedComment != null) extra.putIfAbsent("Address", fixedComment);
        String phone = text(source, "phoneNumber").orElse(null);
        if (phone != null) extra.putIfAbsent("Phone", phone);
        String endTime = text(firstDescendant(source, "TimeSpan"), "end").orElse(null);
        if (endTime != null) extra.putIfAbsent("TimeSpan end", endTime);
        String structured = structuredLines(extra);
        String comment = snippet == null ? structured : cleanText(snippet);
        if (snippet != null && structured != null) {
            description = description.text().isBlank()
                    ? new HtmlDescription(structured, description.links(), description.images())
                    : new HtmlDescription(description.text() + "\n" + structured, description.links(),
                            description.images());
        }
        String type = folders.isEmpty() ? null : String.join(" / ", folders);
        String styleUrl = text(source, "styleUrl").orElse(null);
        String symbol = styleUrl == null ? null : styles.get(normalizeStyleReference(styleUrl));
        return new PlacemarkData(name, description.text().isBlank() ? null : description.text(), comment,
                type, symbol, parseTime(source).orElse(null), List.copyOf(links), description.images(),
                List.copyOf(folders),
                lineTypeHint(source));
    }

    /**
     * Extracts ExtendedData and other non-standard textual fields into an insertion-ordered map.
     *
     * @param source Placemark element
     * @param includeExtendedData whether Data and SimpleData should be copied
     * @return clean key/value lines, excluding values already mapped to dedicated GPX fields
     */
    private static Map<String, String> structuredValues(org.w3c.dom.Element source, boolean includeExtendedData) {
        Map<String, String> values = new LinkedHashMap<>();
        if (!includeExtendedData) return values;
        org.w3c.dom.Element extended = firstDescendant(source, "ExtendedData");
        if (extended == null) return values;
        for (org.w3c.dom.Element data : descendants(extended, "Data")) {
            String key = data.getAttribute("name").strip();
            String value = text(data, "value").orElse(null);
            addStructured(values, key, value);
        }
        for (org.w3c.dom.Element data : descendants(extended, "SimpleData")) {
            addStructured(values, data.getAttribute("name").strip(), cleanText(data.getTextContent()));
        }
        return values;
    }

    /**
     * Adds a structured field unless empty, duplicated, or already represented by a GPX element.
     *
     * @param values destination values
     * @param key KML field name
     * @param value KML field value
     */
    private static void addStructured(Map<String, String> values, String key, String value) {
        if (key == null || key.isBlank() || value == null || value.isBlank()) return;
        String normalized = key.strip().toLowerCase(Locale.ROOT);
        if (List.of("name", "description", "desc", "snippet", "styleurl", "type", "gpxtype").contains(normalized)) return;
        values.putIfAbsent(key.strip(), value.strip());
    }

    /**
     * Formats structured KML values as readable GPX comment or description lines.
     *
     * @param values structured fields
     * @return formatted lines, or null when there is no content
     */
    private static String structuredLines(Map<String, String> values) {
        List<String> lines = new ArrayList<>();
        values.forEach((key, value) -> lines.add(key + ": " + value));
        return lines.isEmpty() ? null : String.join("\n", lines);
    }

    /**
     * Combines the readable description and snippet/structured comment for a frontmatter note.
     *
     * @param description plain text derived from the KML description
     * @param comment KML snippet or structured comment
     * @return combined note, or null when both values are empty
     */
    private static String combineNote(String description, String comment) {
        if (description == null || description.isBlank()) return comment;
        if (comment == null || comment.isBlank()) return description;
        return description.equals(comment) ? description : description + "\n" + comment;
    }

    /**
     * Serializes converted Point placemarks as a valid YAML sequence for Hugo frontmatter.
     *
     * @param waypoints converted KML Point placemarks
     * @return YAML mapping containing the waypoints sequence
     */
    private static String waypointFrontmatter(List<WaypointFrontmatter> waypoints) {
        if (waypoints.isEmpty()) return "waypoints: []\n";
        StringBuilder yaml = new StringBuilder("waypoints:\n");
        for (WaypointFrontmatter waypoint : waypoints) {
            yaml.append("  - type: ").append(yamlQuote(waypoint.images().isEmpty() ? "poi" : "image")).append('\n');
            if (waypoint.name() != null && !waypoint.name().isBlank()) {
                yaml.append("    name: ").append(yamlQuote(waypoint.name())).append('\n');
            }
            yaml.append("    lat: ").append(Double.toString(waypoint.coordinate().latitude())).append('\n');
            yaml.append("    lon: ").append(Double.toString(waypoint.coordinate().longitude())).append('\n');
            if (waypoint.images().size() == 1) {
                yaml.append("    image: ").append(yamlQuote(waypoint.images().getFirst())).append('\n');
            } else if (!waypoint.images().isEmpty()) {
                yaml.append("    images:\n");
                for (String image : waypoint.images()) {
                    yaml.append("      - ").append(yamlQuote(image)).append('\n');
                }
            }
            if (waypoint.note() != null && !waypoint.note().isBlank()) {
                yaml.append("    note: ").append(yamlQuote(waypoint.note())).append('\n');
            }
        }
        return yaml.toString();
    }

    /**
     * Encodes a YAML double-quoted string, escaping quotes, backslashes, and control characters.
     *
     * @param value plain string value
     * @return safely quoted YAML scalar
     */
    private static String yamlQuote(String value) {
        StringBuilder quoted = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            switch (character) {
                case '"' -> quoted.append("\\\"");
                case '\\' -> quoted.append("\\\\");
                case '\0' -> quoted.append("\\0");
                case '\b' -> quoted.append("\\b");
                case '\t' -> quoted.append("\\t");
                case '\n' -> quoted.append("\\n");
                case '\u000B' -> quoted.append("\\v");
                case '\f' -> quoted.append("\\f");
                case '\r' -> quoted.append("\\r");
                case '\u001B' -> quoted.append("\\e");
                default -> {
                    if (character < 0x20 || character == 0x7f) {
                        quoted.append("\\u");
                        appendHex4(quoted, character);
                    } else {
                        quoted.append(character);
                    }
                }
            }
        }
        return quoted.append('"').toString();
    }

    /**
     * Appends a four-digit uppercase hexadecimal scalar value.
     *
     * @param output YAML output buffer
     * @param value character value to encode
     */
    private static void appendHex4(StringBuilder output, char value) {
        final char[] hexadecimal = "0123456789ABCDEF".toCharArray();
        output.append(hexadecimal[(value >>> 12) & 0xF]);
        output.append(hexadecimal[(value >>> 8) & 0xF]);
        output.append(hexadecimal[(value >>> 4) & 0xF]);
        output.append(hexadecimal[value & 0xF]);
    }

    /**
     * Classifies a LineString using its ExtendedData hint, folder hierarchy, then configured default.
     *
     * @param hint explicit ExtendedData classification
     * @param folders containing folder path
     * @param options conversion policies
     * @return route or track representation
     */
    private static KmlConversionOptions.LineStringPolicy classifyLine(KmlConversionOptions.LineStringPolicy hint,
                                                                       List<String> folders,
                                                                       KmlConversionOptions options) {
        if (hint != null) return hint;
        for (int i = folders.size() - 1; i >= 0; i--) {
            String folder = folders.get(i).strip().toLowerCase(Locale.ROOT);
            if (folder.equals("route") || folder.equals("routes")) return KmlConversionOptions.LineStringPolicy.ROUTE;
            if (folder.equals("track") || folder.equals("tracks")) return KmlConversionOptions.LineStringPolicy.TRACK;
        }
        return options.defaultLineStringPolicy();
    }

    /**
     * Finds an explicit line classification in the Placemark's ExtendedData.
     *
     * @param source source Placemark
     * @return route or track hint, or null when no recognized hint exists
     */
    private static KmlConversionOptions.LineStringPolicy lineTypeHint(org.w3c.dom.Element source) {
        org.w3c.dom.Element extended = firstDescendant(source, "ExtendedData");
        if (extended == null) return null;
        for (org.w3c.dom.Element data : descendants(extended, "Data")) {
            if (isTypeKey(data.getAttribute("name"))) {
                KmlConversionOptions.LineStringPolicy hint = parseLinePolicy(text(data, "value").orElse(null));
                if (hint != null) return hint;
            }
        }
        for (org.w3c.dom.Element data : descendants(extended, "SimpleData")) {
            if (isTypeKey(data.getAttribute("name"))) {
                KmlConversionOptions.LineStringPolicy hint = parseLinePolicy(data.getTextContent());
                if (hint != null) return hint;
            }
        }
        return null;
    }

    /**
     * Indicates whether a KML data key specifies a GPX geometry type.
     *
     * @param key KML data name
     * @return true for type or gpxType, ignoring case
     */
    private static boolean isTypeKey(String key) {
        return key != null && (key.equalsIgnoreCase("type") || key.equalsIgnoreCase("gpxType"));
    }

    /**
     * Parses the route/track value of an explicit KML type hint.
     *
     * @param value hinted geometry type
     * @return selected policy, or null when the hint is unrecognized
     */
    private static KmlConversionOptions.LineStringPolicy parseLinePolicy(String value) {
        if (value == null) return null;
        if (value.strip().equalsIgnoreCase("route")) return KmlConversionOptions.LineStringPolicy.ROUTE;
        if (value.strip().equalsIgnoreCase("track")) return KmlConversionOptions.LineStringPolicy.TRACK;
        return null;
    }

    /**
     * Parses KML description HTML into plain text and GPX links.
     *
     * @param html KML description content
     * @return readable text and safely parsed links
     */
    private static HtmlDescription parseDescription(String html) {
        org.jsoup.nodes.Document document = Jsoup.parseBodyFragment(html == null ? "" : html);
        List<Link> links = new ArrayList<>();
        List<String> images = new ArrayList<>();
        for (Element image : document.select("img[src]")) {
            addImageReference(images, elementReference(image, "src"), true);
        }
        for (Element anchor : document.select("a[href]")) {
            String href = elementReference(anchor, "href");
            addLink(links, href, cleanText(anchor.text()));
            addImageReference(images, href, false);
        }
        StringBuilder text = new StringBuilder();
        appendReadable(document.body(), text);
        return new HtmlDescription(cleanDescriptionText(text.toString()), List.copyOf(links), List.copyOf(images));
    }

    /**
     * Resolves a Jsoup URL attribute when absolute and otherwise returns its original relative reference.
     *
     * @param element element containing a URL attribute
     * @param attribute URL attribute name
     * @return stripped reference, or an empty string when absent
     */
    private static String elementReference(Element element, String attribute) {
        String absolute = element.absUrl(attribute).strip();
        return absolute.isEmpty() ? element.attr(attribute).strip() : absolute;
    }

    /**
     * Adds one safe image reference, optionally requiring an image filename extension.
     *
     * @param images ordered image reference collection
     * @param reference candidate URL or relative path
     * @param imageElement whether the reference came from an {@code img} element
     */
    private static void addImageReference(List<String> images, String reference, boolean imageElement) {
        if (reference == null || reference.isBlank()) return;
        String cleanReference = reference.strip();
        int colon = cleanReference.indexOf(':');
        int slash = cleanReference.indexOf('/');
        if (colon >= 0 && (slash < 0 || colon < slash)) {
            String scheme = cleanReference.substring(0, colon).toLowerCase(Locale.ROOT);
            if (colon != 1 && !List.of("http", "https", "file", "content").contains(scheme)) return;
        }
        if (!imageElement && !isImageLink(cleanReference)) return;
        if (!images.contains(cleanReference)) images.add(cleanReference);
    }

    /**
     * Determines whether an anchor target has a recognized image extension before any query or fragment.
     *
     * @param reference candidate href
     * @return true when the URL path appears to name an image file
     */
    private static boolean isImageLink(String reference) {
        String lower = reference.toLowerCase(Locale.ROOT);
        int suffix = lower.length();
        int query = lower.indexOf('?');
        int fragment = lower.indexOf('#');
        if (query >= 0) suffix = Math.min(suffix, query);
        if (fragment >= 0) suffix = Math.min(suffix, fragment);
        String path = lower.substring(0, suffix);
        return IMAGE_EXTENSIONS.stream().anyMatch(path::endsWith);
    }

    /**
     * Recursively appends visible Jsoup text while retaining line breaks between readable HTML blocks.
     *
     * @param node current DOM node
     * @param output output buffer
     */
    private static void appendReadable(Node node, StringBuilder output) {
        if (node instanceof TextNode text) {
            output.append(text.getWholeText());
            return;
        }
        if (node instanceof Element element) {
            String tag = element.normalName();
            if (tag.equals("script") || tag.equals("style") || tag.equals("noscript")) return;
            boolean block = List.of("p", "li", "tr", "div", "h1", "h2", "h3", "h4", "h5", "h6", "br").contains(tag);
            if (tag.equals("br")) {
                appendLineBreak(output);
                return;
            }
            if (block && output.length() > 0) appendLineBreak(output);
            for (Node child : node.childNodes()) appendReadable(child, output);
            if (tag.equals("td") || tag.equals("th")) output.append(' ');
            if (block) appendLineBreak(output);
            return;
        }
        for (Node child : node.childNodes()) appendReadable(child, output);
    }

    /**
     * Appends exactly one line break unless a line break is already at the end of the buffer.
     *
     * @param output text destination
     */
    private static void appendLineBreak(StringBuilder output) {
        int length = output.length();
        while (length > 0 && Character.isWhitespace(output.charAt(length - 1)) && output.charAt(length - 1) != '\n') {
            output.deleteCharAt(--length);
        }
        if (output.length() > 0 && output.charAt(output.length() - 1) != '\n') output.append('\n');
    }

    /**
     * Collapses horizontal whitespace while preserving intentional line breaks.
     *
     * @param value source text
     * @return trimmed, plain text
     */
    private static String cleanText(String value) {
        if (value == null) return null;
        return DATA_WHITESPACE.matcher(value.replace('\r', ' ').replace('\n', ' ')).replaceAll(" ").strip();
    }

    /**
     * Normalizes visible HTML text line by line so block and break boundaries survive sanitization.
     *
     * @param value text collected from Jsoup nodes
     * @return plain text with readable line breaks
     */
    private static String cleanDescriptionText(String value) {
        if (value == null) return "";
        return value.lines().map(line -> DATA_WHITESPACE.matcher(line).replaceAll(" ").strip())
                .filter(line -> !line.isEmpty()).collect(java.util.stream.Collectors.joining("\n"));
    }

    /**
     * Indexes named Styles and StyleMaps, resolving StyleMap normal pairs to their referenced IconStyle.
     *
     * @param root KML document root
     * @return map from normalized style references to icon symbols
     */
    private static Map<String, String> collectStyles(org.w3c.dom.Element root) {
        Map<String, String> direct = new LinkedHashMap<>();
        Map<String, String> maps = new LinkedHashMap<>();
        for (org.w3c.dom.Element style : descendants(root, "Style")) {
            String id = style.getAttribute("id");
            String icon = iconName(style);
            if (!id.isBlank() && icon != null) direct.put("#" + id, icon);
        }
        for (org.w3c.dom.Element styleMap : descendants(root, "StyleMap")) {
            String id = styleMap.getAttribute("id");
            if (id.isBlank()) continue;
            org.w3c.dom.Element selected = null;
            for (org.w3c.dom.Element pair : descendantsDirect(styleMap, "Pair")) {
                if ("normal".equalsIgnoreCase(text(pair, "key").orElse(""))) {
                    selected = pair;
                    break;
                }
            }
            if (selected == null) selected = firstDescendant(styleMap, "Pair");
            if (selected != null) {
                String url = text(selected, "styleUrl").orElse(null);
                if (url != null) maps.put("#" + id, normalizeStyleReference(url));
            }
        }
        Map<String, String> result = new LinkedHashMap<>(direct);
        maps.forEach((key, value) -> {
            String icon = direct.get(value);
            if (icon != null) result.put(key, icon);
        });
        return result;
    }

    /**
     * Extracts the KML IconStyle href and converts it to a GPX symbol name.
     *
     * @param style KML Style element
     * @return clean icon filename without extension, or null when absent
     */
    private static String iconName(org.w3c.dom.Element style) {
        org.w3c.dom.Element iconStyle = firstDescendant(style, "IconStyle");
        org.w3c.dom.Element icon = iconStyle == null ? null : firstDescendant(iconStyle, "Icon");
        String href = icon == null ? null : text(icon, "href").orElse(null);
        if (href == null) return null;
        String path = href.strip().split("[?#]", 2)[0];
        int slash = path.lastIndexOf('/');
        String name = path.substring(slash + 1);
        int extension = name.lastIndexOf('.');
        if (extension > 0) name = name.substring(0, extension);
        return name.isBlank() ? null : name;
    }

    /**
     * Normalizes style references to their fragment or their path-free identifier.
     *
     * @param reference KML style URL
     * @return normalized style index key
     */
    private static String normalizeStyleReference(String reference) {
        String value = reference.strip();
        int fragment = value.lastIndexOf('#');
        return fragment >= 0 ? "#" + value.substring(fragment + 1) : value;
    }

    /**
     * Extracts all coordinate tuples directly owned by a geometry's coordinates element.
     *
     * @param geometry Point, LineString or LinearRing
     * @return valid coordinates in source order
     */
    private static List<Coordinate> coordinateList(org.w3c.dom.Element geometry) {
        org.w3c.dom.Element coordinates = firstChild(geometry, "coordinates");
        if (coordinates == null) return new ArrayList<>();
        List<Coordinate> result = new ArrayList<>();
        for (String token : DATA_WHITESPACE.split(coordinates.getTextContent().strip())) {
            if (!token.isBlank()) {
                Coordinate coordinate = parseCoordinateTuple(token, true);
                if (coordinate != null) result.add(coordinate);
            }
        }
        return result;
    }

    /**
     * Parses one KML coordinate tuple and rejects invalid bounds or non-finite numeric values.
     *
     * @param tuple raw tuple text
     * @param commaSeparated true for KML coordinates syntax, false for gx:coord syntax
     * @return parsed coordinate or null when malformed
     */
    private static Coordinate parseCoordinateTuple(String tuple, boolean commaSeparated) {
        try {
            String[] fields = commaSeparated ? tuple.split(",", -1) : DATA_WHITESPACE.split(tuple.strip());
            if (fields.length < 2 || fields.length > 3) throw new NumberFormatException("wrong tuple size");
            double longitude = Double.parseDouble(fields[0].strip());
            double latitude = Double.parseDouble(fields[1].strip());
            Double elevation = fields.length == 3 && !fields[2].isBlank()
                    ? Double.parseDouble(fields[2].strip()) : null;
            if (!Double.isFinite(latitude) || !Double.isFinite(longitude) ||
                    (elevation != null && !Double.isFinite(elevation)) || latitude < -90 || latitude > 90 ||
                    longitude < -180 || longitude > 180) {
                throw new NumberFormatException("coordinate outside accepted bounds");
            }
            return new Coordinate(latitude, longitude, elevation);
        } catch (NumberFormatException exception) {
            Log.append(Log.WARN_EVENTS, "Skipping malformed KML coordinate tuple '" + tuple + "': " + exception.getMessage());
            return null;
        }
    }

    /**
     * Finds the first valid KML coordinate tuple in a Point element.
     *
     * @param point KML Point element
     * @return first valid coordinate, or null when no valid tuple exists
     */
    private static Coordinate firstCoordinate(org.w3c.dom.Element point) {
        List<Coordinate> coordinates = coordinateList(point);
        if (!coordinates.isEmpty()) return coordinates.getFirst();
        org.w3c.dom.Element coord = firstChild(point, "coord");
        return coord == null ? null : parseCoordinateTuple(coord.getTextContent().strip(), false);
    }

    /**
     * Parses KML TimeStamp or TimeSpan start time into an instant.
     *
     * @param source element containing a timestamp or time span
     * @return parsed time or empty when no valid time is found
     */
    private static java.util.Optional<Instant> parseTime(org.w3c.dom.Element source) {
        if (source == null) return java.util.Optional.empty();
        org.w3c.dom.Element stamp = firstDescendant(source, "TimeStamp");
        String value = text(stamp, "when").orElse(null);
        if (value == null) {
            org.w3c.dom.Element span = firstDescendant(source, "TimeSpan");
            value = text(span, "begin").orElse(null);
        }
        return parseInstant(value);
    }

    /**
     * Parses ISO-8601 time values used by KML.
     *
     * @param value time text
     * @return parsed instant or empty when absent or malformed
     */
    private static java.util.Optional<Instant> parseInstant(String value) {
        if (value == null || value.isBlank()) return java.util.Optional.empty();
        try {
            return java.util.Optional.of(Instant.parse(value.strip()));
        } catch (DateTimeParseException ignored) {
            try {
                return java.util.Optional.of(OffsetDateTime.parse(value.strip()).toInstant());
            } catch (DateTimeParseException exception) {
                Log.append(Log.WARN_EVENTS, "Ignoring malformed KML date/time '" + value + "'");
                return java.util.Optional.empty();
            }
        }
    }

    /**
     * Converts an Atom email string to the structured JPX email type.
     *
     * @param value Atom email text
     * @return parsed email, or null when absent or invalid
     */
    private static Email parseEmail(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Email.of(value.strip());
        } catch (IllegalArgumentException exception) {
            Log.append(Log.WARN_EVENTS, "Ignoring malformed Atom email address");
            return null;
        }
    }

    /**
     * Adds an Atom link's href and optional text to a target link list.
     *
     * @param links destination links
     * @param element Atom link element
     * @param fallbackText fallback link text when no anchor text is present
     */
    private static void addLink(List<Link> links, org.w3c.dom.Element element, String fallbackText) {
        String href = element.getAttribute("href").strip();
        String text = element.getAttribute("title").strip();
        if (text.isBlank()) text = fallbackText;
        addLink(links, href, text);
    }

    /**
     * Adds a valid GPX link from an href and optional display text.
     *
     * @param links destination links
     * @param href URL reference
     * @param text optional display text
     */
    private static void addLink(List<Link> links, String href, String text) {
        if (href == null || href.isBlank()) return;
        try {
            links.add(Link.of(href.strip(), text == null || text.isBlank() ? null : text.strip(), null));
        } catch (IllegalArgumentException exception) {
            Log.append(Log.WARN_EVENTS, "Ignoring malformed KML link '" + href + "'");
        }
    }

    /**
     * Adds an Atom link to GPX metadata, preserving the Atom title as link text.
     *
     * @param metadata target metadata builder
     * @param link Atom link
     */
    private static void addLink(Metadata.Builder metadata, org.w3c.dom.Element link) {
        List<Link> links = new ArrayList<>();
        addLink(links, link, null);
        links.forEach(metadata::addLink);
    }

    /**
     * Returns an optional direct child's text content after trimming.
     *
     * @param parent parent element, possibly null
     * @param name child's local name
     * @return text when a nonempty direct child exists
     */
    private static java.util.Optional<String> text(org.w3c.dom.Element parent, String name) {
        org.w3c.dom.Element child = firstChild(parent, name);
        if (child == null) return java.util.Optional.empty();
        String value = cleanText(child.getTextContent());
        return value == null || value.isBlank() ? java.util.Optional.empty() : java.util.Optional.of(value);
    }

    /**
     * Finds the first direct child element with the requested local name.
     *
     * @param parent parent element, possibly null
     * @param name expected local name
     * @return matching direct child or null
     */
    private static org.w3c.dom.Element firstChild(org.w3c.dom.Element parent, String name) {
        if (parent == null) return null;
        for (org.w3c.dom.Element child : childElements(parent)) if (localName(child).equals(name)) return child;
        return null;
    }

    /**
     * Returns the first descendant element matching a local name.
     *
     * @param parent search root, possibly null
     * @param name expected local name
     * @return first matching descendant or null
     */
    private static org.w3c.dom.Element firstDescendant(org.w3c.dom.Element parent, String name) {
        if (parent == null) return null;
        for (org.w3c.dom.Element child : childElements(parent)) {
            if (localName(child).equals(name)) return child;
            org.w3c.dom.Element result = firstDescendant(child, name);
            if (result != null) return result;
        }
        return null;
    }

    /**
     * Finds the first descendant element, including the root if it matches.
     *
     * @param root search root
     * @param name expected local name
     * @return matching element or null
     */
    private static org.w3c.dom.Element findFirstDescendant(org.w3c.dom.Element root, String name) {
        return localName(root).equals(name) ? root : firstDescendant(root, name);
    }

    /**
     * Collects descendant elements with a specified local name, excluding the parent itself.
     *
     * @param parent search root
     * @param name expected local name
     * @return descendants in document order
     */
    private static List<org.w3c.dom.Element> descendants(org.w3c.dom.Element parent, String name) {
        List<org.w3c.dom.Element> result = new ArrayList<>();
        if (parent != null) collectDescendants(parent, name, result);
        return result;
    }

    /**
     * Recursively collects matching child descendants.
     *
     * @param parent search node
     * @param name expected local name
     * @param result destination collection
     */
    private static void collectDescendants(org.w3c.dom.Element parent, String name,
                                           List<org.w3c.dom.Element> result) {
        for (org.w3c.dom.Element child : childElements(parent)) {
            if (localName(child).equals(name)) result.add(child);
            collectDescendants(child, name, result);
        }
    }

    /**
     * Collects descendant children under a matching direct child, useful for MultiTrack and polygon boundaries.
     *
     * @param parent parent element
     * @param name expected direct-child name
     * @return matching direct children
     */
    private static List<org.w3c.dom.Element> descendantsDirect(org.w3c.dom.Element parent, String name) {
        List<org.w3c.dom.Element> result = new ArrayList<>();
        for (org.w3c.dom.Element child : childElements(parent)) if (localName(child).equals(name)) result.add(child);
        return result;
    }

    /**
     * Returns all direct element children in document order.
     *
     * @param parent parent element
     * @return child elements
     */
    private static List<org.w3c.dom.Element> childElements(org.w3c.dom.Element parent) {
        List<org.w3c.dom.Element> result = new ArrayList<>();
        for (org.w3c.dom.Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof org.w3c.dom.Element element) result.add(element);
        }
        return result;
    }

    /**
     * Returns the element's local name, falling back to stripping a prefix for namespace-less parsing.
     *
     * @param element DOM element
     * @return local element name
     */
    private static String localName(org.w3c.dom.Element element) {
        String localName = element.getLocalName();
        if (localName != null) return localName;
        String tagName = element.getTagName();
        int colon = tagName.indexOf(':');
        return colon < 0 ? tagName : tagName.substring(colon + 1);
    }

    /**
     * Indicates whether an element is from the Atom namespace.
     *
     * @param element DOM element
     * @return true when it uses the standard Atom namespace
     */
    private static boolean isAtom(org.w3c.dom.Element element) {
        return "http://www.w3.org/2005/Atom".equals(element.getNamespaceURI());
    }

    /**
     * Determines whether an element is one of the KML geometry forms handled by the converter.
     *
     * @param element candidate KML child
     * @return true for supported geometry
     */
    private static boolean isGeometry(org.w3c.dom.Element element) {
        return List.of("Point", "LineString", "Track", "MultiTrack", "MultiGeometry", "Polygon")
                .contains(localName(element));
    }

    /**
     * Finds geometry children recursively through Placemark wrapper fields without traversing nested placemarks.
     *
     * @param placemark source Placemark
     * @return all direct geometry roots in their document order
     */
    private static List<org.w3c.dom.Element> geometryChildren(org.w3c.dom.Element placemark) {
        List<org.w3c.dom.Element> result = new ArrayList<>();
        for (org.w3c.dom.Element child : childElements(placemark)) {
            if (isGeometry(child)) result.add(child);
        }
        return result;
    }

    /**
     * Returns a readable direct text element for labeling progress.
     *
     * @param parent parent element
     * @param name child local name
     * @return first nonempty child text or null
     */
    private static String firstText(org.w3c.dom.Element parent, String name) {
        return text(parent, name).orElse(null);
    }

    /**
     * Creates a coordinate record from a GPX waypoint for bounds tracking.
     *
     * @param point GPX point
     * @return coordinate values
     */
    private static Coordinate coordinate(WayPoint point) {
        return new Coordinate(point.getLatitude().doubleValue(), point.getLongitude().doubleValue(),
                point.getElevation().map(value -> value.doubleValue()).orElse(null));
    }

    /**
     * Tests whether two coordinates occupy the same horizontal position.
     *
     * @param first first coordinate
     * @param second second coordinate
     * @return true when latitude and longitude match exactly
     */
    private static boolean samePosition(Coordinate first, Coordinate second) {
        return Double.compare(first.latitude(), second.latitude()) == 0 &&
                Double.compare(first.longitude(), second.longitude()) == 0;
    }

    /** SAX error handler that prevents parser diagnostics from being printed to the process console. */
    private static final class XmlParseErrorHandler extends DefaultHandler {
        /** Creates the quiet handler used for this conversion. */
        private XmlParseErrorHandler() { }

        /** Re-throws a recoverable XML parse error so conversion can report it through its error path. */
        @Override
        public void error(SAXParseException exception) throws SAXException {
            throw exception;
        }

        /** Re-throws a fatal XML parse error so unsafe or malformed input is never accepted. */
        @Override
        public void fatalError(SAXParseException exception) throws SAXException {
            throw exception;
        }
    }

    /** KML Placemark element and immutable folder ancestry. */
    private record Placemark(org.w3c.dom.Element element, List<String> folders) {
        /** Copies folder ancestry to preserve the traversal's path snapshot. */
        private Placemark {
            folders = List.copyOf(folders);
        }
    }

    /** Parsed values inherited by all geometries from one Placemark. */
    private record PlacemarkData(String name, String description, String comment, String type, String symbol,
                                 Instant time, List<Link> links, List<String> images, List<String> folders,
                                 KmlConversionOptions.LineStringPolicy lineTypeHint) { }

    /** Validated KML coordinate with optional elevation. */
    private record Coordinate(double latitude, double longitude, Double elevation) { }

    /** Plain description text, extracted hyperlinks, and referenced images. */
    private record HtmlDescription(String text, List<Link> links, List<String> images) { }

    /** Validated Point placemark fields destined for Hugo frontmatter. */
    private record WaypointFrontmatter(Coordinate coordinate, String name, String note, List<String> images) {
        /** Retains image order while preventing later mutation by description parsing. */
        private WaypointFrontmatter {
            images = List.copyOf(images);
        }
    }

    /** Converted GPX output and YAML frontmatter representation for the same KML input. */
    public record ConversionResult(GPX gpx, String frontmatter) {
        /** Ensures both conversion products are present. */
        public ConversionResult {
            Objects.requireNonNull(gpx, "gpx");
            Objects.requireNonNull(frontmatter, "frontmatter");
        }
    }
}