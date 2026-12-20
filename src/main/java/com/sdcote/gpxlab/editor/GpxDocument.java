package com.sdcote.gpxlab.editor;

import com.sdcote.gpxlab.GpxSimplifier;
import io.jenetics.jpx.Length;
import io.jenetics.jpx.TrackSegment;
import io.jenetics.jpx.WayPoint;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** A mutable, namespace-aware GPX document that preserves XML not explicitly edited by the user. */
public final class GpxDocument {
    private static final String GPX_10_NAMESPACE = "http://www.topografix.com/GPX/1/0";
    private static final String GPX_11_NAMESPACE = "http://www.topografix.com/GPX/1/1";
    private static final String GPX_ROOT = "gpx";
    private static final String WAYPOINT = "wpt";
    private static final String ROUTE = "rte";
    private static final String ROUTE_POINT = "rtept";
    private static final String TRACK = "trk";
    private static final String SEGMENT = "trkseg";
    private static final String TRACK_POINT = "trkpt";
    private static final String METADATA = "metadata";
    private static final String EXTENSIONS = "extensions";
    private static final String LATITUDE = "lat";
    private static final String LONGITUDE = "lon";
    private static final String XSI_NAMESPACE = "http://www.w3.org/2001/XMLSchema-instance";
    private static final double EARTH_RADIUS_METERS = 6_371_000;
    /** Default number of map coordinate moves retained for undo. */
    public static final int DEFAULT_MAP_MOVE_HISTORY_LIMIT = 99;
    private static final List<String> POINT_CHILD_ORDER = List.of("ele", "time", "magvar", "geoidheight", "name",
            "cmt", "desc", "src", "link", "sym", "type", "fix", "sat", "hdop", "vdop", "pdop",
            "ageofdgpsdata", "dgpsid", EXTENSIONS);
    private static final List<String> METADATA_CHILD_ORDER = List.of("name", "desc", "author", "copyright", "link",
            "time", "keywords", "bounds", EXTENSIONS);
    private static final Map<String, String> METADATA_PATHS = metadataPaths();

    private final Document document;
    private final Element root;
    private final Deque<MapMove> mapMoveHistory = new ArrayDeque<>();
    private int mapMoveHistoryLimit = DEFAULT_MAP_MOVE_HISTORY_LIMIT;
    private String savedState;
    private boolean changed;

    /** Creates a document around a parsed GPX DOM. */
    private GpxDocument(Document document) {
        this.document = Objects.requireNonNull(document, "document");
        root = document.getDocumentElement();
        savedState = stateSnapshot();
    }

    /** Reads and validates a GPX file using a parser with external entity access disabled. */
    public static GpxDocument read(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        try (var input = Files.newInputStream(path)) {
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
            Document parsed = factory.newDocumentBuilder().parse(input);
            Element documentRoot = parsed.getDocumentElement();
            String namespace = documentRoot.getNamespaceURI();
            if (!GPX_ROOT.equals(localName(documentRoot)) ||
                    (namespace != null && !namespace.isEmpty() && !GPX_10_NAMESPACE.equals(namespace)
                            && !GPX_11_NAMESPACE.equals(namespace))) {
                throw new IOException("The selected file does not have a supported GPX document root.");
            }
            return new GpxDocument(parsed);
        } catch (IOException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IOException("Could not read GPX file " + path + ": " + exception.getMessage(), exception);
        }
    }

    /** Returns the current GPX document as formatted XML. */
    public String toXml() throws IOException {
        try {
            TransformerFactory factory = TransformerFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            var transformer = factory.newTransformer();
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            transformer.setOutputProperty(OutputKeys.INDENT, "yes");
            transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
            StringWriter output = new StringWriter();
            transformer.transform(new DOMSource(document), new StreamResult(output));
            return output.toString();
        } catch (Exception exception) {
            throw new IOException("Could not format the current GPX document: " + exception.getMessage(), exception);
        }
    }

    /** Writes the current document to a sibling temporary file and publishes it only after serialization succeeds. */
    public void save(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        Path destination = path.toAbsolutePath().normalize();
        Path parent = destination.getParent();
        if (parent == null || !Files.isDirectory(parent)) {
            throw new IOException("The destination directory does not exist: " + parent);
        }
        Path temporary = Files.createTempFile(parent, ".gpxlab-editor-", ".tmp");
        try {
            Files.writeString(temporary, toXml(), java.nio.charset.StandardCharsets.UTF_8);
            try {
                Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
            }
            changed = false;
            savedState = stateSnapshot();
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** Returns whether the in-memory document has changed since it was read or last saved. */
    public boolean hasChanges() {
        return !savedState.equals(stateSnapshot());
    }

    /** Returns the current GPX metadata fields in the order shown by the editor. */
    public List<MetadataField> metadata() {
        List<MetadataField> fields = new ArrayList<>();
        for (String field : METADATA_PATHS.keySet()) {
            if (isGpx10() && field.startsWith("Copyright ")) continue;
            fields.add(new MetadataField(field, metadataValue(field)));
        }
        return List.copyOf(fields);
    }

    /** Returns one metadata value or an empty string when it is absent. */
    public String metadataValue(String field) {
        Objects.requireNonNull(field, "field");
        Element element = metadataElement(field, false);
        if ("Schema".equals(field)) {
            String value = root.getAttributeNS(XSI_NAMESPACE, "schemaLocation");
            if (!value.isBlank()) return value;
            return isGpx10() ? GPX_10_NAMESPACE + " http://www.topografix.com/GPX/1/0/gpx.xsd"
                    : GPX_11_NAMESPACE + " http://www.topografix.com/GPX/1/1/gpx.xsd";
        }
        if (element == null) return "";
        if ("Link href".equals(field) && isGpx10()) return element.getTextContent();
        if ("Link href".equals(field) || field.startsWith("Copyright ")) {
            String attribute = "Link href".equals(field) ? "href" : field.substring("Copyright ".length()).toLowerCase(Locale.ROOT);
            return element.getAttribute(attribute);
        }
        return element.getTextContent();
    }

    /** Updates one metadata field, creating its GPX elements when required. */
    public void setMetadataValue(String field, String value) {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(value, "value");
        if (!METADATA_PATHS.containsKey(field)) throw new IllegalArgumentException("Unknown metadata field: " + field);
        if ("Schema".equals(field)) {
            if (!root.hasAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xsi")) {
                root.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:xsi", XSI_NAMESPACE);
            }
            setAttribute(root, XSI_NAMESPACE, "xsi:schemaLocation", "schemaLocation", value);
            return;
        }
        Element element = metadataElement(field, !value.isEmpty());
        if (element == null) return;
        if ("Link href".equals(field) && isGpx10()) {
            setText(element, value);
        } else if ("Link href".equals(field) || field.startsWith("Copyright ")) {
            String attribute = "Link href".equals(field) ? "href" : field.substring("Copyright ".length()).toLowerCase(Locale.ROOT);
            setAttribute(element, null, attribute, attribute, value);
        } else {
            setText(element, value);
        }
    }

    /** Returns a snapshot of all top-level waypoints. */
    public List<WaypointRow> waypoints() {
        List<WaypointRow> rows = new ArrayList<>();
        List<Element> elements = children(root, WAYPOINT);
        for (int i = 0; i < elements.size(); i++) {
            Element element = elements.get(i);
            rows.add(new WaypointRow(i, childText(element, "name"), childText(element, "desc"),
                    childText(element, "cmt"), latitude(element), longitude(element), childText(element, "ele"),
                    childText(element, "time")));
        }
        return List.copyOf(rows);
    }

    /** Changes a waypoint's editable text fields without replacing its other GPX content. */
    public void setWaypointText(int index, String name, String description, String comment) {
        Element waypoint = indexedChild(root, WAYPOINT, index);
        setPointChild(waypoint, "name", name);
        setPointChild(waypoint, "desc", description);
        setPointChild(waypoint, "cmt", comment);
    }

    /** Changes a waypoint's geographic position after validating latitude and longitude ranges. */
    public void setWaypointPosition(int index, double latitude, double longitude) {
        setPosition(indexedChild(root, WAYPOINT, index), latitude, longitude);
    }

    /** Returns the selected waypoint's coordinates and standard GPX child values for its editor. */
    public Map<String, String> waypointFields(int index) {
        return pointFields(indexedChild(root, WAYPOINT, index));
    }

    /** Updates editable attributes and standard child elements of a waypoint. */
    public void setWaypointFields(int index, Map<String, String> fields) {
        Objects.requireNonNull(fields, "fields");
        Element waypoint = indexedChild(root, WAYPOINT, index);
        setPointFields(waypoint, fields);
    }

    /** Appends a waypoint with the supplied valid coordinates and returns its new index. */
    public int addWaypoint(double latitude, double longitude) {
        validatePosition(latitude, longitude);
        Element waypoint = createElement(WAYPOINT);
        setPosition(waypoint, latitude, longitude);
        insertByRank(root, waypoint, 1);
        changed = true;
        return children(root, WAYPOINT).size() - 1;
    }

    /** Removes the indexed top-level waypoint. */
    public void deleteWaypoint(int index) {
        root.removeChild(indexedChild(root, WAYPOINT, index));
        changed = true;
    }

    /** Returns the route summaries in document order. */
    public List<RouteRow> routes() {
        List<RouteRow> rows = new ArrayList<>();
        List<Element> elements = children(root, ROUTE);
        for (int i = 0; i < elements.size(); i++) {
            Element route = elements.get(i);
            List<Element> points = children(route, ROUTE_POINT);
            rows.add(new RouteRow(i, childText(route, "name"), childText(route, "desc"), childText(route, "cmt"),
                    points.size(), length(points)));
        }
        return List.copyOf(rows);
    }

    /** Returns the points in a route; route points are informational and cannot be changed in the editor. */
    public List<RoutePointRow> routePoints(int routeIndex) {
        Element route = indexedChild(root, ROUTE, routeIndex);
        List<RoutePointRow> rows = new ArrayList<>();
        List<Element> points = children(route, ROUTE_POINT);
        for (int i = 0; i < points.size(); i++) {
            Element point = points.get(i);
            rows.add(new RoutePointRow(i, latitude(point), longitude(point), childText(point, "ele"),
                    childText(point, "time"), childText(point, "name")));
        }
        return List.copyOf(rows);
    }

    /** Adds a route at the end of the route list and returns its index. */
    public int addRoute() {
        Element route = createElement(ROUTE);
        insertByRank(root, route, 2);
        changed = true;
        return children(root, ROUTE).size() - 1;
    }

    /** Removes the indexed route. */
    public void deleteRoute(int index) {
        root.removeChild(indexedChild(root, ROUTE, index));
        changed = true;
    }

    /** Returns the track summaries in document order. */
    public List<TrackRow> tracks() {
        List<TrackRow> rows = new ArrayList<>();
        List<Element> elements = children(root, TRACK);
        for (int i = 0; i < elements.size(); i++) {
            Element track = elements.get(i);
            List<Element> segments = children(track, SEGMENT);
            int pointCount = 0;
            double distance = 0;
            for (Element segment : segments) {
                List<Element> points = children(segment, TRACK_POINT);
                pointCount += points.size();
                distance += length(points);
            }
            rows.add(new TrackRow(i, childText(track, "name"), childText(track, "desc"), childText(track, "cmt"),
                    segments.size(), pointCount, distance));
        }
        return List.copyOf(rows);
    }

    /** Changes a track's editable name, description, and comment. */
    public void setTrackText(int index, String name, String description, String comment) {
        Element track = indexedChild(root, TRACK, index);
        setPointChild(track, "name", name);
        setPointChild(track, "desc", description);
        setPointChild(track, "cmt", comment);
    }

    /** Inserts an empty track after the selected index, or at the end when the index is negative. */
    public int addTrack(int afterIndex) {
        List<Element> tracks = children(root, TRACK);
        Element track = createElement(TRACK);
        if (afterIndex >= tracks.size()) throw new IndexOutOfBoundsException("Track index " + afterIndex);
        if (afterIndex >= 0) root.insertBefore(track, nextSibling(tracks.get(afterIndex)));
        else insertByRank(root, track, 3);
        changed = true;
        return children(root, TRACK).indexOf(track);
    }

    /** Removes the indexed track. */
    public void deleteTrack(int index) {
        root.removeChild(indexedChild(root, TRACK, index));
        changed = true;
    }

    /** Returns segment summaries for a track. */
    public List<SegmentRow> segments(int trackIndex) {
        Element track = indexedChild(root, TRACK, trackIndex);
        List<SegmentRow> rows = new ArrayList<>();
        List<Element> segments = children(track, SEGMENT);
        for (int i = 0; i < segments.size(); i++) {
            List<Element> points = children(segments.get(i), TRACK_POINT);
            rows.add(new SegmentRow(trackIndex, i, points.size(), length(points)));
        }
        return List.copyOf(rows);
    }

    /** Inserts an empty segment after the selected segment, or at the end when the index is negative. */
    public int addSegment(int trackIndex, int afterSegmentIndex) {
        Element track = indexedChild(root, TRACK, trackIndex);
        List<Element> segments = children(track, SEGMENT);
        if (afterSegmentIndex >= segments.size()) throw new IndexOutOfBoundsException("Segment index " + afterSegmentIndex);
        Element segment = createElement(SEGMENT);
        if (afterSegmentIndex >= 0) track.insertBefore(segment, nextSibling(segments.get(afterSegmentIndex)));
        else track.insertBefore(segment, firstChild(track, EXTENSIONS));
        changed = true;
        return children(track, SEGMENT).indexOf(segment);
    }

    /** Removes the indexed segment from the selected track. */
    public void deleteSegment(int trackIndex, int segmentIndex) {
        Element track = indexedChild(root, TRACK, trackIndex);
        track.removeChild(indexedChild(track, SEGMENT, segmentIndex));
        changed = true;
    }

    /** Returns track-point data and derived metrics for the selected segment. */
    public List<TrackPointRow> trackPoints(int trackIndex, int segmentIndex) {
        Element segment = segment(trackIndex, segmentIndex);
        List<Element> points = children(segment, TRACK_POINT);
        List<TrackPointRow> rows = new ArrayList<>();
        double cumulativeDistance = 0;
        Element previous = null;
        for (int i = 0; i < points.size(); i++) {
            Element point = points.get(i);
            double distance = previous == null ? 0 : distanceMeters(latitude(previous), longitude(previous),
                    latitude(point), longitude(point));
            cumulativeDistance += distance;
            rows.add(new TrackPointRow(trackIndex, segmentIndex, i, latitude(point), longitude(point),
                    childText(point, "ele"), childText(point, "time"), cumulativeDistance, distance,
                    elapsed(previous, point), speed(previous, point, distance), bearing(previous, point),
                    childText(point, "name")));
            previous = point;
        }
        return List.copyOf(rows);
    }

    /** Returns all track-point geometry from the current in-memory document for POI searches. */
    public List<WayPoint> trackPointWaypoints() {
        List<WayPoint> points = new ArrayList<>();
        for (Element track : children(root, TRACK)) {
            for (Element segment : children(track, SEGMENT)) {
                for (Element point : children(segment, TRACK_POINT)) points.add(toWayPoint(point));
            }
        }
        return List.copyOf(points);
    }

    /** Returns all route and track point geometry from the current in-memory document for POI searches.
     *
     * @return route and track points in document feature order
     */
    public List<WayPoint> routeAndTrackPointWaypoints() {
        List<WayPoint> points = new ArrayList<>();
        for (Element route : children(root, ROUTE)) {
            for (Element point : children(route, ROUTE_POINT)) points.add(toWayPoint(point));
        }
        for (Element track : children(root, TRACK)) {
            for (Element segment : children(track, SEGMENT)) {
                for (Element point : children(segment, TRACK_POINT)) points.add(toWayPoint(point));
            }
        }
        return List.copyOf(points);
    }

    /** Simplifies one selected track segment with the shared GPX simplifier and retains the rest of the DOM.
     *
     * @param trackIndex zero-based track index
     * @param segmentIndex zero-based segment index in that track
     * @param config simplification settings in meters
     */
    public void simplifyTrackSegment(int trackIndex, int segmentIndex, GpxSimplifier.SimplificationConfig config) {
        Objects.requireNonNull(config, "config");
        Element selected = segment(trackIndex, segmentIndex);
        List<Element> originals = children(selected, TRACK_POINT);
        if (originals.size() <= 2) return;
        TrackSegment source = TrackSegment.of(originals.stream().map(GpxDocument::toWayPoint).toList());
        TrackSegment simplified = GpxSimplifier.simplifySegment(source, config);
        Node insertionPoint = originals.isEmpty() ? firstChild(selected, EXTENSIONS)
                : originals.getLast().getNextSibling();
        originals.forEach(selected::removeChild);
        for (WayPoint point : simplified.getPoints()) {
            Element element = createElement(TRACK_POINT);
            setPosition(element, point.getLatitude().doubleValue(), point.getLongitude().doubleValue());
            point.getElevation().ifPresent(elevation -> setPointChild(element, "ele",
                    Double.toString(elevation.doubleValue())));
            if (insertionPoint == null) selected.appendChild(element);
            else selected.insertBefore(element, insertionPoint);
        }
    }

    /** Adds retrieved POIs not already present by exact name and geographic coordinates.
     *
     * @param points POI waypoints to add
     * @return the number of newly added waypoints
     */
    public int addPoiWaypoints(List<WayPoint> points) {
        Objects.requireNonNull(points, "points");
        java.util.Set<WaypointIdentity> existing = new java.util.HashSet<>();
        for (Element waypoint : children(root, WAYPOINT)) existing.add(waypointIdentity(waypoint));
        int added = 0;
        for (WayPoint point : points) {
            Objects.requireNonNull(point, "point");
            WaypointIdentity identity = new WaypointIdentity(point.getName().orElse(""),
                    point.getLatitude().doubleValue(), point.getLongitude().doubleValue());
            if (!existing.add(identity)) continue;
            int index = addWaypoint(identity.latitude(), identity.longitude());
            Element element = indexedChild(root, WAYPOINT, index);
            point.getName().ifPresent(name -> setPointChild(element, "name", name));
            point.getDescription().ifPresent(description -> setPointChild(element, "desc", description));
            added++;
        }
        return added;
    }

    /** Inserts a track point after the selected point, or at the end when the index is negative. */
    public int addTrackPoint(int trackIndex, int segmentIndex, int afterPointIndex, double latitude, double longitude) {
        validatePosition(latitude, longitude);
        Element segment = segment(trackIndex, segmentIndex);
        List<Element> points = children(segment, TRACK_POINT);
        if (afterPointIndex >= points.size()) throw new IndexOutOfBoundsException("Point index " + afterPointIndex);
        Element point = createElement(TRACK_POINT);
        setPosition(point, latitude, longitude);
        if (afterPointIndex >= 0) segment.insertBefore(point, nextSibling(points.get(afterPointIndex)));
        else insertByRank(segment, point, 0);
        changed = true;
        return children(segment, TRACK_POINT).indexOf(point);
    }

    /** Removes the indexed track point. */
    public void deleteTrackPoint(int trackIndex, int segmentIndex, int pointIndex) {
        Element selectedSegment = segment(trackIndex, segmentIndex);
        selectedSegment.removeChild(indexedChild(selectedSegment, TRACK_POINT, pointIndex));
        changed = true;
    }

    /** Returns the selected point's attributes and GPX child values for the point editor. */
    public Map<String, String> trackPointFields(int trackIndex, int segmentIndex, int pointIndex) {
        Element point = indexedChild(segment(trackIndex, segmentIndex), TRACK_POINT, pointIndex);
        return pointFields(point);
    }

    /** Returns the selected point's attributes and GPX child values for the point editor. */
    private static Map<String, String> pointFields(Element point) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put(LATITUDE, point.getAttribute(LATITUDE));
        fields.put(LONGITUDE, point.getAttribute(LONGITUDE));
        for (String name : POINT_CHILD_ORDER) {
            if (EXTENSIONS.equals(name)) continue;
            Element child = firstChild(point, name);
            fields.put(name, child == null ? "" : "link".equals(name) ? child.getAttribute("href")
                    : child.getTextContent());
        }
        return Collections.unmodifiableMap(fields);
    }

    /** Updates editable attributes and standard child elements of a track point. */
    public void setTrackPointFields(int trackIndex, int segmentIndex, int pointIndex, Map<String, String> fields) {
        Objects.requireNonNull(fields, "fields");
        Element point = indexedChild(segment(trackIndex, segmentIndex), TRACK_POINT, pointIndex);
        setPointFields(point, fields);
    }

    /** Updates coordinates and the supported standard child values of a GPX point element. */
    private void setPointFields(Element point, Map<String, String> fields) {
        double latitude = parseCoordinate(fields.get(LATITUDE), -90, 90, LATITUDE);
        double longitude = parseCoordinate(fields.get(LONGITUDE), -180, 180, LONGITUDE);
        validatePosition(latitude, longitude);
        setPosition(point, latitude, longitude);
        for (String name : POINT_CHILD_ORDER) {
            if (EXTENSIONS.equals(name) || !fields.containsKey(name)) continue;
            if ("link".equals(name)) setPointLink(point, fields.get(name));
            else setPointChild(point, name, fields.get(name));
        }
    }

    /** Updates only the href attribute of a GPX link, retaining its text, type, and extension content. */
    private void setPointLink(Element point, String href) {
        Objects.requireNonNull(href, "href");
        Element link = firstChild(point, "link");
        if (link == null && !href.isEmpty()) {
            link = createElement("link");
            insertChildByOrder(point, link, orderRank(childOrder(point), "link"));
        }
        if (link == null) return;
        if (href.isEmpty()) {
            if (link.hasAttribute("href")) {
                link.removeAttribute("href");
                changed = true;
            }
        } else setAttribute(link, null, "href", "href", href);
    }

    /** Returns top-level waypoint features for the map. */
    public List<MapPoint> waypointMapPoints() {
        List<MapPoint> points = new ArrayList<>();
        List<Element> waypoints = children(root, WAYPOINT);
        for (int i = 0; i < waypoints.size(); i++) {
            Element point = waypoints.get(i);
            points.add(new MapPoint("W" + i, "waypoint", pointLabel(point, "Waypoint " + (i + 1)),
                    latitude(point), longitude(point), childText(point, "ele"), true));
        }
        return List.copyOf(points);
    }

    /** Returns route point sequences for map rendering with route names and one-based point numbers.
     *
     * @return route point lines in document order
     */
    public List<List<MapPoint>> routeMapLines() {
        List<List<MapPoint>> lines = new ArrayList<>();
        List<Element> routes = children(root, ROUTE);
        for (int routeIndex = 0; routeIndex < routes.size(); routeIndex++) {
            Element route = routes.get(routeIndex);
            String routeName = childText(route, "name");
            if (routeName.isBlank()) routeName = "Route " + (routeIndex + 1);
            List<Element> points = children(route, ROUTE_POINT);
            List<MapPoint> line = new ArrayList<>();
            for (int pointIndex = 0; pointIndex < points.size(); pointIndex++) {
                Element point = points.get(pointIndex);
                line.add(new MapPoint("R" + routeIndex + "-" + pointIndex, "route",
                        routeName + " (" + (pointIndex + 1) + ")",
                        latitude(point), longitude(point), childText(point, "ele"), false));
            }
            lines.add(List.copyOf(line));
        }
        return List.copyOf(lines);
    }

    /** Returns track-point sequences for map rendering, preserving track and segment boundaries. */
    public List<List<MapPoint>> trackMapLines() {
        List<List<MapPoint>> lines = new ArrayList<>();
        List<Element> tracks = children(root, TRACK);
        for (int trackIndex = 0; trackIndex < tracks.size(); trackIndex++) {
            String trackName = childText(tracks.get(trackIndex), "name");
            if (trackName.isBlank()) trackName = "Track " + (trackIndex + 1);
            List<Element> segments = children(tracks.get(trackIndex), SEGMENT);
            for (int segmentIndex = 0; segmentIndex < segments.size(); segmentIndex++) {
                List<Element> points = children(segments.get(segmentIndex), TRACK_POINT);
                List<MapPoint> line = new ArrayList<>();
                for (int pointIndex = 0; pointIndex < points.size(); pointIndex++) {
                    Element point = points.get(pointIndex);
                    line.add(new MapPoint("T" + trackIndex + "-" + segmentIndex + "-" + pointIndex, "track",
                            trackName + " (" + (segmentIndex + 1) + ":" + (pointIndex + 1) + ")",
                            latitude(point), longitude(point), childText(point, "ele"), true));
                }
                lines.add(List.copyOf(line));
            }
        }
        return List.copyOf(lines);
    }

    /** Updates an editable map point and records its previous coordinates for bounded undo. */
    public void setMapPointPosition(String id, double latitude, double longitude) {
        Objects.requireNonNull(id, "id");
        validatePosition(latitude, longitude);
        Element point = mapPointElement(id);
        double previousLatitude = latitude(point);
        double previousLongitude = longitude(point);
        if (previousLatitude == latitude && previousLongitude == longitude) return;
        String oldLatitude = point.getAttribute(LATITUDE);
        String oldLongitude = point.getAttribute(LONGITUDE);
        setPosition(point, latitude, longitude);
        if (mapMoveHistoryLimit > 0) {
            mapMoveHistory.addLast(new MapMove(point, oldLatitude, oldLongitude,
                    point.getAttribute(LATITUDE), point.getAttribute(LONGITUDE)));
            while (mapMoveHistory.size() > mapMoveHistoryLimit) mapMoveHistory.removeFirst();
        }
    }

    /** Sets the maximum number of map coordinate moves retained for undo.
     *
     * @param limit nonnegative maximum history size; zero disables history and clears existing entries
     * @throws IllegalArgumentException if the limit is negative
     */
    public void setMapMoveHistoryLimit(int limit) {
        if (limit < 0) throw new IllegalArgumentException("Map move history limit cannot be negative.");
        mapMoveHistoryLimit = limit;
        while (mapMoveHistory.size() > limit) mapMoveHistory.removeFirst();
    }

    /** Restores the newest eligible map move, skipping removed or externally changed points.
     *
     * @return true when a map move was undone, or false when no eligible move remains
     */
    public boolean undoLastMapPointMove() {
        while (!mapMoveHistory.isEmpty()) {
            MapMove move = mapMoveHistory.removeLast();
            Element point = move.point();
            if (!isAttachedToDocument(point)
                    || !move.newLatitude().equals(point.getAttribute(LATITUDE))
                    || !move.newLongitude().equals(point.getAttribute(LONGITUDE))) continue;
            point.setAttribute(LATITUDE, move.oldLatitude());
            point.setAttribute(LONGITUDE, move.oldLongitude());
            changed = true;
            return true;
        }
        return false;
    }

    /** Resolves an editable waypoint or track point from its current map identifier. */
    private Element mapPointElement(String id) {
        try {
            if (id.startsWith("W")) {
                return indexedChild(root, WAYPOINT, Integer.parseInt(id.substring(1)));
            } else if (id.startsWith("T")) {
                String[] parts = id.substring(1).split("-");
                if (parts.length != 3) throw new IllegalArgumentException("Invalid track point id: " + id);
                return indexedChild(segment(Integer.parseInt(parts[0]), Integer.parseInt(parts[1])),
                        TRACK_POINT, Integer.parseInt(parts[2]));
            } else {
                throw new IllegalArgumentException("Only waypoint and track points can be moved: " + id);
            }
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Invalid map point id: " + id, exception);
        }
    }

    /** Determines whether a map point remains beneath this document's root after structural edits. */
    private boolean isAttachedToDocument(Element point) {
        Node current = point;
        while (current != null && current != root) current = current.getParentNode();
        return current == root;
    }

    /** Converts a DOM point to the immutable geometry accepted by the shared GPX algorithms. */
    private static WayPoint toWayPoint(Element point) {
        WayPoint.Builder builder = WayPoint.builder().lat(latitude(point)).lon(longitude(point));
        String elevation = childText(point, "ele");
        if (!elevation.isBlank()) {
            try {
                double value = Double.parseDouble(elevation);
                if (!Double.isFinite(value)) throw new NumberFormatException("Elevation is not finite");
                builder.ele(Length.of(value, Length.Unit.METER));
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException("Track point elevation must be a finite number.", exception);
            }
        }
        return builder.build();
    }

    /** Builds a stable key for a waypoint's name and geographic coordinates. */
    private static WaypointIdentity waypointIdentity(Element waypoint) {
        return new WaypointIdentity(childText(waypoint, "name"), latitude(waypoint), longitude(waypoint));
    }

    /** Returns a deterministic representation of current XML content, ignoring formatting-only whitespace. */
    private String stateSnapshot() {
        StringBuilder state = new StringBuilder();
        appendState(root, state);
        return state.toString();
    }

    /** Appends one DOM node and its meaningful attributes and children to a state snapshot. */
    private static void appendState(Node node, StringBuilder state) {
        state.append(node.getNodeType()).append('{');
        appendStateToken(node.getNamespaceURI(), state);
        appendStateToken(node.getNodeName(), state);
        if (node.getNodeType() == Node.ELEMENT_NODE) {
            var attributes = node.getAttributes();
            List<Node> orderedAttributes = new ArrayList<>();
            for (int i = 0; i < attributes.getLength(); i++) orderedAttributes.add(attributes.item(i));
            orderedAttributes.sort(java.util.Comparator.comparing(Node::getNodeName));
            state.append(orderedAttributes.size()).append(':');
            for (Node attribute : orderedAttributes) {
                appendStateToken(attribute.getNamespaceURI(), state);
                appendStateToken(attribute.getNodeName(), state);
                appendStateToken(attribute.getNodeValue(), state);
            }
        }
        List<Node> children = new ArrayList<>();
        boolean hasElementChildren = false;
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getNodeType() == Node.ELEMENT_NODE) hasElementChildren = true;
        }
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (hasElementChildren && (child.getNodeType() == Node.TEXT_NODE
                    || child.getNodeType() == Node.CDATA_SECTION_NODE) && child.getNodeValue().isBlank()) continue;
            children.add(child);
        }
        state.append(children.size()).append(':');
        if (children.isEmpty()) appendStateToken(node.getNodeValue(), state);
        else children.forEach(child -> appendState(child, state));
        state.append('}');
    }

    /** Appends a length-prefixed token so adjacent XML values cannot collide in snapshots. */
    private static void appendStateToken(String value, StringBuilder state) {
        String actual = value == null ? "" : value;
        state.append(actual.length()).append(':').append(actual);
    }

    /** Identifies an editable metadata row and its displayed value. */
    public record MetadataField(String name, String value) { }

    /** Displays a top-level waypoint and its coordinates in the table. */
    public record WaypointRow(int index, String name, String description, String comment, double latitude,
                              double longitude, String elevation, String time) { }

    /** Displays a route summary and its total route-point distance. */
    public record RouteRow(int index, String name, String description, String comment, int pointCount,
                           double distanceMeters) { }

    /** Displays one read-only route point. */
    public record RoutePointRow(int index, double latitude, double longitude, String elevation, String time,
                                String name) { }

    /** Displays one track summary. */
    public record TrackRow(int index, String name, String description, String comment, int segmentCount,
                           int pointCount, double distanceMeters) { }

    /** Displays one track segment summary. */
    public record SegmentRow(int trackIndex, int index, int pointCount, double distanceMeters) { }

    /** Displays one track point and distance, timing, speed, and bearing calculations. */
    public record TrackPointRow(int trackIndex, int segmentIndex, int index, double latitude, double longitude,
                                String elevation, String time, double cumulativeDistanceMeters,
                                double segmentDistanceMeters, String duration, String speed, String bearing,
                                String name) { }

    /** Describes one selectable or draggable map marker and the details displayed in its popup.
     * @param id stable identifier used to connect the map marker to its GPX point
     * @param type feature type used to style the marker
     * @param label bold popup title and marker tooltip
     * @param latitude current latitude in decimal degrees
     * @param longitude current longitude in decimal degrees
     * @param elevation optional elevation text in meters, or an empty string
     * @param draggable whether the marker can update the underlying GPX coordinates
     */
    public record MapPoint(String id, String type, String label, double latitude, double longitude,
                           String elevation, boolean draggable) { }

    /** Identifies a waypoint for duplicate-safe POI insertion. */
    private record WaypointIdentity(String name, double latitude, double longitude) { }

    /** Captures the exact coordinates before and after one map drag for guarded undo. */
    private record MapMove(Element point, String oldLatitude, String oldLongitude,
                           String newLatitude, String newLongitude) { }

    /** Returns namespace-qualified elements created with the document root's prefix and namespace. */
    private Element createElement(String localName) {
        String namespace = root.getNamespaceURI();
        String prefix = root.getPrefix();
        String qualifiedName = prefix == null || prefix.isBlank() ? localName : prefix + ":" + localName;
        return document.createElementNS(namespace, qualifiedName);
    }

    /** Finds the GPX metadata element specified by a field label, optionally creating its ancestor chain. */
    private Element metadataElement(String field, boolean create) {
        String path = metadataPath(field);
        if (path == null) throw new IllegalArgumentException("Unknown metadata field: " + field);
        String[] parts = path.split("/");
        Element current = root;
        Element metadata = firstChild(root, METADATA);
        if (metadata != null) current = metadata;
        else if (GPX_11_NAMESPACE.equals(root.getNamespaceURI())) {
            if (create) {
                Element newMetadata = createElement(METADATA);
                insertByRank(root, newMetadata, 0);
                current = newMetadata;
            } else return null;
        }
        for (String part : parts) {
            if ("metadata".equals(part)) continue;
            Element next = firstChild(current, part);
            if (next == null && create) {
                next = createElement(part);
                insertChildByOrder(current, next, orderRank(childOrder(current), part));
            }
            if (next == null) return null;
            current = next;
        }
        return current;
    }

    /** Returns the correct metadata path for the GPX version represented by this document. */
    private String metadataPath(String field) {
        if (!isGpx10()) return METADATA_PATHS.get(field);
        return switch (field) {
            case "Name" -> "name";
            case "Description" -> "desc";
            case "Author" -> "author";
            case "Date" -> "time";
            case "Link text" -> "urlname";
            case "Link href" -> "url";
            case "Copyright author", "Copyright license", "Copyright year" -> "copyright";
            default -> METADATA_PATHS.get(field);
        };
    }

    /** Identifies documents using the legacy GPX 1.0 namespace. */
    private boolean isGpx10() {
        return GPX_10_NAMESPACE.equals(root.getNamespaceURI());
    }

    /** Creates the metadata labels and their relative GPX element paths. */
    private static Map<String, String> metadataPaths() {
        Map<String, String> paths = new LinkedHashMap<>();
        paths.put("Name", "metadata/name");
        paths.put("Description", "metadata/desc");
        paths.put("Author", "metadata/author/name");
        paths.put("Date", "metadata/time");
        paths.put("Link text", "metadata/link/text");
        paths.put("Link href", "metadata/link");
        paths.put("Copyright author", "metadata/copyright");
        paths.put("Copyright license", "metadata/copyright");
        paths.put("Copyright year", "metadata/copyright");
        paths.put("Schema", "schemaLocation");
        return Collections.unmodifiableMap(paths);
    }

    /** Returns ordered child elements with the requested local name. */
    private static List<Element> children(Element parent, String localName) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node instanceof Element element && localName.equals(localName(element))) result.add(element);
        }
        return result;
    }

    /** Returns the first direct child element with the requested local name. */
    private static Element firstChild(Element parent, String localName) {
        List<Element> matches = children(parent, localName);
        return matches.isEmpty() ? null : matches.get(0);
    }

    /** Returns the first element child of a parent, or null when it has none. */
    private static Element firstElementChild(Element parent) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element) return element;
        }
        return null;
    }

    /** Finds the indexed direct child element, validating the requested index. */
    private static Element indexedChild(Element parent, String localName, int index) {
        List<Element> elements = children(parent, localName);
        if (index < 0 || index >= elements.size()) throw new IndexOutOfBoundsException(localName + " index " + index);
        return elements.get(index);
    }

    /** Returns the next sibling node, retaining whitespace and extension placement when inserting after a row. */
    private static Node nextSibling(Element element) {
        return element.getNextSibling();
    }

    /** Inserts an element before the first sibling with a larger GPX schema rank. */
    private static void insertByRank(Element parent, Element child, int rank) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element && elementRank(localName(element)) > rank) {
                parent.insertBefore(child, node);
                return;
            }
        }
        parent.appendChild(child);
    }

    /** Inserts a GPX child according to the ordered list supplied by its parent schema. */
    private static void insertChildByOrder(Element parent, Element child, int rank) {
        List<String> order = childOrder(parent);
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element && orderRank(order, localName(element)) > rank) {
                parent.insertBefore(child, node);
                return;
            }
        }
        parent.appendChild(child);
    }

    /** Assigns GPX schema order numbers to root-level objects. */
    private static int elementRank(String name) {
        return switch (name) {
            case METADATA -> 0;
            case WAYPOINT -> 1;
            case ROUTE -> 2;
            case TRACK -> 3;
            case EXTENSIONS -> 4;
            default -> 5;
        };
    }

    /** Returns the GPX child order for the selected parent element. */
    private static List<String> childOrder(Element parent) {
        return switch (localName(parent)) {
            case METADATA -> METADATA_CHILD_ORDER;
            case "author" -> List.of("name", "email", "link");
            case "link" -> List.of("text", "type");
            case ROUTE -> List.of("name", "cmt", "desc", "src", "link", "number", "type", ROUTE_POINT,
                    EXTENSIONS);
            case TRACK -> List.of("name", "cmt", "desc", "src", "link", "number", "type", SEGMENT, EXTENSIONS);
            case SEGMENT -> List.of(TRACK_POINT, EXTENSIONS);
            case WAYPOINT, ROUTE_POINT, TRACK_POINT -> POINT_CHILD_ORDER;
            default -> METADATA_CHILD_ORDER;
        };
    }

    /** Resolves a GPX schema order number, placing unknown extension elements at the end. */
    private static int orderRank(List<String> order, String elementName) {
        int index = order.indexOf(elementName);
        return index < 0 ? order.size() : index;
    }

    /** Returns a child value or an empty string when the child is absent. */
    private static String childText(Element parent, String localName) {
        Element child = firstChild(parent, localName);
        return child == null ? "" : child.getTextContent();
    }

    /** Sets or removes a standard GPX child while retaining its location relative to other GPX children. */
    private void setPointChild(Element parent, String name, String value) {
        Objects.requireNonNull(value, "value");
        Element child = firstChild(parent, name);
        if (value.isEmpty()) {
            if (child != null) {
                parent.removeChild(child);
                changed = true;
            }
            return;
        }
        if (child == null) {
            child = createElement(name);
            insertChildByOrder(parent, child, orderRank(childOrder(parent), name));
            child.setTextContent(value);
            changed = true;
        } else setText(child, value);
    }


    /** Updates element text only when the text value differs. */
    private void setText(Element element, String value) {
        if (value.equals(element.getTextContent())) return;
        element.setTextContent(value);
        changed = true;
    }

    /** Updates a namespaced or unqualified attribute only when its value differs. */
    private void setAttribute(Element element, String namespace, String qualifiedName, String localName,
                               String value) {
        String current = namespace == null ? element.getAttribute(localName) : element.getAttributeNS(namespace, localName);
        if (value.equals(current)) return;
        if (namespace == null) element.setAttribute(qualifiedName, value);
        else element.setAttributeNS(namespace, qualifiedName, value);
        changed = true;
    }

    /** Returns a route or track segment by its zero-based indices. */
    private Element segment(int trackIndex, int segmentIndex) {
        return indexedChild(indexedChild(root, TRACK, trackIndex), SEGMENT, segmentIndex);
    }

    /** Returns a route or track point's latitude, longitude, and optional name in a map feature. */
    private static String pointLabel(Element point, String fallback) {
        String name = childText(point, "name");
        return name.isBlank() ? fallback : name;
    }

    /** Reads a required coordinate attribute as a finite in-range value. */
    private static double latitude(Element element) {
        return parseCoordinate(element.getAttribute(LATITUDE), -90, 90, LATITUDE);
    }

    /** Reads a required coordinate attribute as a finite in-range value. */
    private static double longitude(Element element) {
        return parseCoordinate(element.getAttribute(LONGITUDE), -180, 180, LONGITUDE);
    }

    /** Validates and writes both geographic coordinate attributes. */
    private void setPosition(Element element, double latitude, double longitude) {
        validatePosition(latitude, longitude);
        if (!element.hasAttribute(LATITUDE) || latitude(element) != latitude) {
            setAttribute(element, null, LATITUDE, LATITUDE, Double.toString(latitude));
        }
        if (!element.hasAttribute(LONGITUDE) || longitude(element) != longitude) {
            setAttribute(element, null, LONGITUDE, LONGITUDE, Double.toString(longitude));
        }
    }

    /** Rejects non-finite or out-of-range geographic coordinates. */
    private static void validatePosition(double latitude, double longitude) {
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90) {
            throw new IllegalArgumentException("Latitude must be between -90 and 90 degrees.");
        }
        if (!Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("Longitude must be between -180 and 180 degrees.");
        }
    }

    /** Parses a coordinate string and validates the requested inclusive range. */
    private static double parseCoordinate(String value, double minimum, double maximum, String label) {
        try {
            double coordinate = Double.parseDouble(Objects.requireNonNull(value, label));
            if (!Double.isFinite(coordinate) || coordinate < minimum || coordinate > maximum) {
                throw new IllegalArgumentException(label + " must be between " + minimum + " and " + maximum + ".");
            }
            return coordinate;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(label + " must be a valid number.", exception);
        }
    }

    /** Computes the total great-circle distance for one ordered route or segment. */
    private static double length(List<Element> points) {
        double length = 0;
        for (int i = 1; i < points.size(); i++) {
            length += distanceMeters(latitude(points.get(i - 1)), longitude(points.get(i - 1)),
                    latitude(points.get(i)), longitude(points.get(i)));
        }
        return length;
    }

    /** Computes the great-circle distance between two coordinate pairs in meters. */
    private static double distanceMeters(double latitude1, double longitude1, double latitude2, double longitude2) {
        double phi1 = Math.toRadians(latitude1);
        double phi2 = Math.toRadians(latitude2);
        double deltaPhi = Math.toRadians(latitude2 - latitude1);
        double deltaLambda = Math.toRadians(longitude2 - longitude1);
        double a = Math.sin(deltaPhi / 2) * Math.sin(deltaPhi / 2) +
                Math.cos(phi1) * Math.cos(phi2) * Math.sin(deltaLambda / 2) * Math.sin(deltaLambda / 2);
        return EARTH_RADIUS_METERS * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    /** Calculates a point-to-point bearing in compass degrees, or an empty value for the first point. */
    private static String bearing(Element previous, Element current) {
        if (previous == null) return "";
        double lat1 = Math.toRadians(latitude(previous));
        double lat2 = Math.toRadians(latitude(current));
        double delta = Math.toRadians(longitude(current) - longitude(previous));
        double angle = Math.toDegrees(Math.atan2(Math.sin(delta) * Math.cos(lat2),
                Math.cos(lat1) * Math.sin(lat2) - Math.sin(lat1) * Math.cos(lat2) * Math.cos(delta)));
        return String.format(Locale.ROOT, "%.0f°", (angle + 360) % 360);
    }

    /** Computes the elapsed ISO-8601 duration between adjacent track points when both timestamps parse. */
    private static String elapsed(Element previous, Element current) {
        if (previous == null) return "";
        Instant start = parseInstant(childText(previous, "time"));
        Instant end = parseInstant(childText(current, "time"));
        if (start == null || end == null || end.isBefore(start)) return "";
        return Duration.between(start, end).toString();
    }

    /** Calculates speed in meters per second when adjacent track-point timestamps are valid. */
    private static String speed(Element previous, Element current, double distance) {
        if (previous == null) return "";
        Instant start = parseInstant(childText(previous, "time"));
        Instant end = parseInstant(childText(current, "time"));
        if (start == null || end == null || !end.isAfter(start)) return "";
        double seconds = Duration.between(start, end).toNanos() / 1_000_000_000d;
        return String.format(Locale.ROOT, "%.2f m/s", distance / seconds);
    }

    /** Parses an ISO instant or offset date-time, returning null for empty or malformed values. */
    private static Instant parseInstant(String value) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException exception) {
            try {
                return OffsetDateTime.parse(value).toInstant();
            } catch (DateTimeParseException ignored) {
                return null;
            }
        }
    }

    /** Returns a node's local XML name without a namespace prefix. */
    private static String localName(Element element) {
        String name = element.getLocalName();
        if (name != null) return name;
        String tagName = element.getTagName();
        int separator = tagName.indexOf(':');
        return separator < 0 ? tagName : tagName.substring(separator + 1);
    }
}