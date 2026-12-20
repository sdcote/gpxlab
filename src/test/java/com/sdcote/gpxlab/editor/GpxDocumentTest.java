package com.sdcote.gpxlab.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import io.jenetics.jpx.WayPoint;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GpxDocumentTest {
    private static final String GPX = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx xmlns="http://www.topografix.com/GPX/1/1"
                 xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                 xmlns:vendor="urn:vendor" version="1.1" creator="test"
                 xsi:schemaLocation="http://www.topografix.com/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd">
              <metadata>
                <name>Sample</name>
                <author><name>Author</name></author>
                <link href="https://example.test"><text>Home</text></link>
                <copyright author="Author" year="2025" license="CC-BY"/>
              </metadata>
              <wpt lat="40.0" lon="-78.0">
                <name>Start</name><desc>old description</desc><cmt>old comment</cmt>
                <vendor:preserve>waypoint extension</vendor:preserve>
              </wpt>
              <rte><name>Route</name><rtept lat="40.0" lon="-78.0"/><rtept lat="40.001" lon="-78.0"/></rte>
              <trk><name>Track</name><trkseg>
                <trkpt lat="40.0" lon="-78.0"><time>2025-01-01T00:00:00Z</time></trkpt>
                <trkpt lat="40.001" lon="-78.0"><ele>100</ele><time>2025-01-01T00:00:10Z</time>
                  <vendor:preserve>track extension</vendor:preserve></trkpt>
              </trkseg><extensions><vendor:track>keep</vendor:track></extensions></trk>
            </gpx>
            """;

    /** Reads a temporary GPX document for a focused model test. */
    private GpxDocument readSample(Path directory) throws IOException {
        Path path = directory.resolve("sample.gpx");
        Files.writeString(path, GPX);
        return GpxDocument.read(path);
    }

    /** Verifies loaded rows and all unedited extension elements survive serialization. */
    @Test
    void readsGpxAndPreservesUnknownExtensionsAfterEdits(@TempDir Path directory) throws Exception {
        GpxDocument document = readSample(directory);

        assertFalse(document.hasChanges());
        assertEquals(1, document.waypoints().size());
        assertEquals("Start", document.waypoints().getFirst().name());
        assertEquals("Route", document.routes().getFirst().name());
        assertEquals(1, document.tracks().getFirst().segmentCount());

        document.setWaypointText(0, "Trailhead", "updated description", "updated comment");
        String xml = document.toXml();

        assertTrue(document.hasChanges());
        assertTrue(xml.contains("waypoint extension"));
        assertTrue(xml.contains("track extension"));
        assertTrue(xml.contains("<vendor:track>keep</vendor:track>"));
        assertTrue(xml.contains("updated description"));
    }

    /** Verifies modification status follows the current values rather than whether setters were called. */
    @Test
    void reportsUnmodifiedAfterRestoringLoadedOrSavedValues(@TempDir Path directory) throws Exception {
        GpxDocument document = readSample(directory);
        document.setWaypointText(0, "Changed", "old description", "old comment");
        assertTrue(document.hasChanges());
        document.setWaypointText(0, "Start", "old description", "old comment");
        assertFalse(document.hasChanges());

        document.setMapPointPosition("W0", 40.5, -78.5);
        assertTrue(document.hasChanges());
        assertTrue(document.undoLastMapPointMove());
        assertFalse(document.hasChanges());

        document.setWaypointText(0, "Saved name", "old description", "old comment");
        document.save(directory.resolve("saved.gpx"));
        assertFalse(document.hasChanges());
        document.setWaypointText(0, "Start", "old description", "old comment");
        assertTrue(document.hasChanges());
        document.setWaypointText(0, "Saved name", "old description", "old comment");
        assertFalse(document.hasChanges());
    }

    /** Verifies simplification changes only the requested track segment and retains surrounding XML. */
    @Test
    void simplifiesOnlySelectedTrackSegment(@TempDir Path directory) throws Exception {
        Path path = directory.resolve("segments.gpx");
        Files.writeString(path, """
                <gpx xmlns="http://www.topografix.com/GPX/1/1" version="1.1" creator="test">
                  <wpt lat="2" lon="2"><name>Keep</name></wpt>
                  <trk><name>First</name>
                    <trkseg><trkpt lat="0" lon="0"/><trkpt lat="0" lon="0.0001"/><trkpt lat="0" lon="0.0002"/></trkseg>
                    <trkseg><trkpt lat="1" lon="1"/><trkpt lat="1.001" lon="1.001"/></trkseg>
                  </trk>
                </gpx>
                """);
        GpxDocument document = GpxDocument.read(path);

        document.simplifyTrackSegment(0, 0, new com.sdcote.gpxlab.GpxSimplifier.SimplificationConfig(0, 100, 0));

        assertEquals(2, document.trackPoints(0, 0).size());
        assertEquals(2, document.trackPoints(0, 1).size());
        assertEquals("Keep", document.waypoints().getFirst().name());
        assertTrue(document.hasChanges());
    }

    /** Verifies repeated POI results are deduplicated by name and coordinates. */
    @Test
    void addsPoiWaypointsIdempotently(@TempDir Path directory) throws Exception {
        GpxDocument document = readSample(directory);
        WayPoint duplicate = WayPoint.builder().lat(40).lon(-78).name("Start").build();
        WayPoint poi = WayPoint.builder().lat(41).lon(-77).name("Lookout").desc("Viewpoint").build();

        assertEquals(1, document.addPoiWaypoints(List.of(duplicate, poi, poi)));
        assertEquals(2, document.waypoints().size());
        assertEquals(0, document.addPoiWaypoints(List.of(duplicate, poi)));
        assertEquals("Viewpoint", document.waypoints().getLast().description());
    }

    /** Verifies standard point fields, metadata, and movement validation. */
    @Test
    void editsWaypointCoordinatesAndMetadataWithoutDroppingOtherFields(@TempDir Path directory) throws Exception {
        GpxDocument document = readSample(directory);
        Map<String, String> fields = new LinkedHashMap<>(document.waypointFields(0));
        fields.put("lat", "41.25");
        fields.put("lon", "-77.75");
        fields.put("ele", "321.5");
        fields.put("name", "Lookout");
        document.setWaypointFields(0, fields);
        document.setMetadataValue("Description", "A saved route guide");
        document.setMetadataValue("Copyright year", "2026");

        GpxDocument.WaypointRow waypoint = document.waypoints().getFirst();
        assertEquals(41.25, waypoint.latitude());
        assertEquals(-77.75, waypoint.longitude());
        assertEquals("321.5", waypoint.elevation());
        assertEquals("A saved route guide", document.metadataValue("Description"));
        assertEquals("2026", document.metadataValue("Copyright year"));
        assertTrue(document.toXml().contains("waypoint extension"));
        assertThrows(IllegalArgumentException.class, () -> document.setWaypointPosition(0, 90.01, 0));
        assertThrows(IllegalArgumentException.class, () -> document.setWaypointPosition(0, 0, Double.NaN));
    }

    /** Verifies route and track insertion points remain in document order. */
    @Test
    void insertsRoutesTracksSegmentsAndPointsInSelectedOrder(@TempDir Path directory) throws Exception {
        GpxDocument document = readSample(directory);
        int route = document.addRoute();
        int track = document.addTrack(0);
        int segment = document.addSegment(track, -1);
        int point = document.addTrackPoint(track, segment, -1, 39.5, -79.5);
        document.setTrackPointFields(track, segment, point, Map.of(
                "lat", "39.6", "lon", "-79.6", "name", "Inserted"));

        assertEquals(1, route);
        assertEquals(1, track);
        assertEquals(0, segment);
        assertEquals(1, document.tracks().get(track).segmentCount());
        assertEquals("Inserted", document.trackPointFields(track, segment, point).get("name"));

        String xml = document.toXml();
        assertTrue(xml.indexOf("<rte>") < xml.indexOf("<trk>"));
        assertTrue(xml.contains("lat=\"39.6\""));
        assertTrue(xml.contains("<name>Inserted</name>"));
        assertTrue(xml.contains("track extension"));
    }

    /** Verifies calculated track distance, duration, speed, and bearing are populated when available. */
    @Test
    void calculatesTrackPointMetrics(@TempDir Path directory) throws Exception {
        GpxDocument document = readSample(directory);
        var points = document.trackPoints(0, 0);

        assertEquals(2, points.size());
        assertTrue(points.get(1).segmentDistanceMeters() > 100);
        assertEquals("PT10S", points.get(1).duration());
        assertTrue(points.get(1).speed().endsWith("m/s"));
        assertEquals("0°", points.get(1).bearing());
    }

    /** Verifies track map labels include the track name, one-based indices, and elevation metadata. */
    @Test
    void createsTrackMapLabelsWithSegmentPointIndicesAndElevation(@TempDir Path directory) throws Exception {
        GpxDocument document = readSample(directory);
        document.setTrackText(0, "Grandma Gatewood Trail", "", "");

        var points = document.trackMapLines().getFirst();

        assertEquals("Grandma Gatewood Trail (1:1)", points.getFirst().label());
        assertEquals("Grandma Gatewood Trail (1:2)", points.get(1).label());
        assertEquals("100", points.get(1).elevation());
    }

    /** Verifies route map labels use the route name and one-based point number, with a fallback route name. */
    @Test
    void createsRouteMapLabelsWithRouteNameAndPointNumber(@TempDir Path directory) throws Exception {
        StringBuilder xml = new StringBuilder("<gpx xmlns='http://www.topografix.com/GPX/1/1' version='1.1' creator='test'>")
                .append("<rte><name>Grandma Gatewood Trail</name>");
        for (int i = 0; i < 14; i++) xml.append("<rtept lat='40' lon='-78'/>");
        xml.append("</rte><rte><rtept lat='41' lon='-79'/></rte></gpx>");
        Path path = directory.resolve("route-labels.gpx");
        Files.writeString(path, xml);

        List<List<GpxDocument.MapPoint>> lines = GpxDocument.read(path).routeMapLines();

        assertEquals("Grandma Gatewood Trail (1)", lines.getFirst().getFirst().label());
        assertEquals("Grandma Gatewood Trail (14)", lines.getFirst().get(13).label());
        assertEquals("Route 2 (1)", lines.get(1).getFirst().label());
    }

    /** Verifies POI search geometry includes every route, track, and segment from the live document. */
    @Test
    void providesCurrentGeometryFromEveryRouteAndTrack(@TempDir Path directory) throws Exception {
        Path path = directory.resolve("route-track-geometry.gpx");
        Files.writeString(path, "<gpx xmlns='http://www.topografix.com/GPX/1/1' version='1.1' creator='test'>"
                + "<rte><rtept lat='10' lon='20'/></rte><rte><rtept lat='11' lon='21'/></rte>"
                + "<trk><trkseg><trkpt lat='30' lon='40'/></trkseg>"
                + "<trkseg><trkpt lat='31' lon='41'/></trkseg></trk>"
                + "<trk><trkseg><trkpt lat='32' lon='42'/></trkseg></trk></gpx>");
        GpxDocument document = GpxDocument.read(path);

        document.addTrackPoint(0, 1, -1, 31.5, 41.5);

        assertEquals(List.of(10.0, 11.0, 30.0, 31.5, 31.0, 32.0),
                document.routeAndTrackPointWaypoints().stream()
                        .map(point -> point.getLatitude().doubleValue()).toList());
        assertTrue(document.routeAndTrackPointWaypoints().stream()
                .anyMatch(point -> point.getLongitude().doubleValue() == 41.5));
    }

    /** Verifies map-drag coordinates update track geometry and survive an XML save and reload. */
    @Test
    void movesTrackMapPointsAndPersistsUpdatedCoordinates(@TempDir Path directory) throws Exception {
        GpxDocument document = readSample(directory);
        document.setMapPointPosition("T0-0-1", 41.25, -77.75);

        GpxDocument.MapPoint moved = document.trackMapLines().getFirst().get(1);
        assertEquals(41.25, moved.latitude());
        assertEquals(-77.75, moved.longitude());

        Path output = directory.resolve("moved-track.gpx");
        document.save(output);
        GpxDocument reloaded = GpxDocument.read(output);
        GpxDocument.MapPoint saved = reloaded.trackMapLines().getFirst().get(1);
        assertEquals(41.25, saved.latitude());
        assertEquals(-77.75, saved.longitude());
    }

    /** Verifies map-coordinate moves can be undone in reverse order for waypoints and track points. */
    @Test
    void undoesMapPointMovesInReverseOrder(@TempDir Path directory) throws Exception {
        GpxDocument document = readSample(directory);
        document.setMapPointPosition("W0", 40.5, -78.5);
        document.setMapPointPosition("T0-0-1", 41.5, -77.5);

        assertTrue(document.undoLastMapPointMove());
        assertEquals(40.001, document.trackPoints(0, 0).get(1).latitude());
        assertEquals(-78.0, document.trackPoints(0, 0).get(1).longitude());
        assertTrue(document.undoLastMapPointMove());
        assertEquals(40.0, document.waypoints().getFirst().latitude());
        assertEquals(-78.0, document.waypoints().getFirst().longitude());
        assertFalse(document.undoLastMapPointMove());
    }

    /** Verifies the configured map-move history is bounded and ignores no-op or invalid moves. */
    @Test
    void boundsMapMoveHistoryAndIgnoresNoOpMoves(@TempDir Path directory) throws Exception {
        GpxDocument document = readSample(directory);
        document.setMapMoveHistoryLimit(1);
        document.setMapPointPosition("W0", 40.5, -78.5);
        document.setMapPointPosition("W0", 40.75, -78.75);
        document.setMapPointPosition("W0", 40.75, -78.75);
        assertThrows(IllegalArgumentException.class,
                () -> document.setMapPointPosition("W0", 100, -78.75));

        assertTrue(document.undoLastMapPointMove());
        assertEquals(40.5, document.waypoints().getFirst().latitude());
        assertFalse(document.undoLastMapPointMove());

        document.setMapMoveHistoryLimit(0);
        document.setMapPointPosition("W0", 40.9, -78.9);
        assertFalse(document.undoLastMapPointMove());
        assertEquals(40.9, document.waypoints().getFirst().latitude());
    }

    /** Verifies undo uses point identity across reindexing and skips deleted or independently edited points. */
    @Test
    void keepsMapMoveUndoSafeAcrossStructuralAndCoordinateEdits(@TempDir Path directory) throws Exception {
        GpxDocument document = readSample(directory);
        document.addWaypoint(42.0, -76.0);
        document.setMapPointPosition("W1", 42.5, -76.5);
        document.deleteWaypoint(0);

        assertTrue(document.undoLastMapPointMove());
        assertEquals(42.0, document.waypoints().getFirst().latitude());
        assertEquals(-76.0, document.waypoints().getFirst().longitude());
        assertEquals(1, document.waypoints().size());

        document.setMapPointPosition("W0", 42.25, -76.25);
        document.setWaypointPosition(0, 43.0, -75.0);
        assertFalse(document.undoLastMapPointMove());
        assertEquals(43.0, document.waypoints().getFirst().latitude());
    }

    /** Verifies a removed DOM point is skipped rather than applying undo to its replacement index. */
    @Test
    void skipsUndoForRemovedMapPoint(@TempDir Path directory) throws Exception {
        GpxDocument document = readSample(directory);
        document.setMapPointPosition("W0", 40.5, -78.5);
        document.deleteWaypoint(0);
        document.addWaypoint(42.0, -76.0);

        assertFalse(document.undoLastMapPointMove());
        assertEquals(42.0, document.waypoints().getFirst().latitude());
        assertEquals(-76.0, document.waypoints().getFirst().longitude());
    }

    /** Verifies save publishes formatted XML and clears the document's modified state. */
    @Test
    void savesDocumentAtomicallyAndClearsModifiedState(@TempDir Path directory) throws Exception {
        GpxDocument document = readSample(directory);
        document.addWaypoint(40.2, -78.2);
        Path output = directory.resolve("saved.gpx");

        document.save(output);

        assertFalse(document.hasChanges());
        assertTrue(Files.readString(output).contains("<wpt"));
        assertEquals(2, GpxDocument.read(output).waypoints().size());
    }

    /** Rejects external-entity declarations before they can be resolved by the XML parser. */
    @Test
    void rejectsDoctypeAndExternalEntityInput(@TempDir Path directory) throws Exception {
        Path path = directory.resolve("unsafe.gpx");
        Files.writeString(path, "<!DOCTYPE gpx [<!ENTITY x SYSTEM 'file:///etc/passwd'>]>" +
                "<gpx xmlns='http://www.topografix.com/GPX/1/1'>&x;</gpx>");

        assertThrows(IOException.class, () -> GpxDocument.read(path));
    }

    /** Rejects a well-formed XML document whose root is not GPX. */
    @Test
    void rejectsWrongDocumentRoot(@TempDir Path directory) throws Exception {
        Path path = directory.resolve("not-gpx.xml");
        Files.writeString(path, "<other/>");

        assertThrows(IOException.class, () -> GpxDocument.read(path));
    }

    /** Edits the legacy GPX 1.0 metadata fields in their root-level schema locations. */
    @Test
    void editsLegacyGpx10MetadataWithoutIntroducingMetadataElement(@TempDir Path directory) throws Exception {
        Path path = directory.resolve("legacy.gpx");
        Files.writeString(path, "<gpx xmlns='http://www.topografix.com/GPX/1/0' version='1.0' creator='test'>" +
                "<wpt lat='40' lon='-78'/></gpx>");
        GpxDocument document = GpxDocument.read(path);

        document.setMetadataValue("Name", "Legacy route");
        document.setMetadataValue("Author", "Rider");
        document.setMetadataValue("Link href", "https://example.test");
        document.setMetadataValue("Link text", "Homepage");

        String xml = document.toXml();
        assertEquals("Legacy route", document.metadataValue("Name"));
        assertEquals("Rider", document.metadataValue("Author"));
        assertEquals("https://example.test", document.metadataValue("Link href"));
        assertEquals("Homepage", document.metadataValue("Link text"));
        assertTrue(xml.contains("<name>Legacy route</name>"));
        assertTrue(xml.contains("<author>Rider</author>"));
        assertFalse(xml.contains("<metadata>"));
    }

}