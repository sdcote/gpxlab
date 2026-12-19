package com.sdcote.gpxlab.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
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