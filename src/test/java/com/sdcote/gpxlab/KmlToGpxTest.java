package com.sdcote.gpxlab;

import coyote.commons.cfg.Config;
import io.jenetics.jpx.GPX;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.*;

/** Tests secure KML parsing, standards-compliant mapping, and safe file publication. */
class KmlToGpxTest {
    private static final String KML_NS = "http://www.opengis.net/kml/2.2";

    /** Checks mixed GPX output, metadata fields, folder paths, bounds and extension-free round-trip. */
    @Test
    void convertsMetadataWaypointsRoutesAndTracksWithoutExtensions() throws Exception {
        String kml = """
                <kml xmlns="http://www.opengis.net/kml/2.2" xmlns:atom="http://www.w3.org/2005/Atom">
                  <Document>
                    <name>Weekend map</name>
                    <description><![CDATA[<p>Overview</p><p>Visit <a href="https://example.test/map">the map</a></p>]]></description>
                    <atom:author><atom:name>Jordan</atom:name><atom:email>jordan@example.test</atom:email></atom:author>
                    <atom:link href="https://example.test/source" title="Source"/>
                    <TimeStamp><when>2024-01-02T03:04:05Z</when></TimeStamp>
                    <Style id="marker"><IconStyle><Icon><href>https://example.test/icons/camp.png</href></Icon></IconStyle></Style>
                    <Folder><name>Trails</name><Folder><name>Day 1</name>
                      <Placemark>
                        <name>Camp</name><description><![CDATA[<p>Start<br>here</p><a href="https://example.test/camp">Camp page</a>]]></description>
                        <Snippet>Near the entrance</Snippet><address>North gate</address><phoneNumber>555-0100</phoneNumber>
                        <styleUrl>#marker</styleUrl><TimeStamp><when>2024-01-03T00:00:00Z</when></TimeStamp>
                        <Point><coordinates>-122.1,47.2,15</coordinates></Point>
                      </Placemark>
                    </Folder></Folder>
                    <Folder><name>Routes</name><Placemark><name>Loop</name>
                      <LineString><coordinates>-122,47,10 -121.9,47.1,20</coordinates></LineString>
                    </Placemark></Folder>
                    <Folder><name>Tracks</name><Placemark><name>Walk</name>
                      <LineString><coordinates>-123,46 -122.8,46.2</coordinates></LineString>
                    </Placemark></Folder>
                  </Document>
                </kml>
                """;

        GPX gpx = KmlToGpx.convert(kml);

        assertEquals(1.1, Double.parseDouble(gpx.getVersion()));
        assertEquals(1, gpx.getWayPoints().size());
        assertEquals(1, gpx.getRoutes().size());
        assertEquals(1, gpx.getTracks().size());
        assertEquals("Weekend map", gpx.getMetadata().orElseThrow().getName().orElseThrow());
        assertEquals("Overview\nVisit the map", gpx.getMetadata().orElseThrow().getDescription().orElseThrow());
        assertEquals(Instant.parse("2024-01-02T03:04:05Z"), gpx.getMetadata().orElseThrow().getTime().orElseThrow());
        assertEquals("Jordan", gpx.getMetadata().orElseThrow().getAuthor().orElseThrow().getName().orElseThrow());
        assertEquals("jordan@example.test", gpx.getMetadata().orElseThrow().getAuthor().orElseThrow()
                .getEmail().orElseThrow().getAddress());
        assertEquals(2, gpx.getMetadata().orElseThrow().getLinks().size());
        assertEquals(46.0, gpx.getMetadata().orElseThrow().getBounds().orElseThrow()
                .getMinLatitude().doubleValue(), 0.000001);

        var waypoint = gpx.getWayPoints().getFirst();
        assertEquals("Camp", waypoint.getName().orElseThrow());
        assertEquals("Trails / Day 1", waypoint.getType().orElseThrow());
        assertEquals("camp", waypoint.getSymbol().orElseThrow());
        assertEquals(15.0, waypoint.getElevation().orElseThrow().doubleValue());
        assertEquals(Instant.parse("2024-01-03T00:00:00Z"), waypoint.getTime().orElseThrow());
        assertTrue(waypoint.getComment().orElseThrow().contains("Near the entrance"));
        assertTrue(waypoint.getDescription().orElseThrow().contains("Address: North gate"));
        assertTrue(waypoint.getDescription().orElseThrow().contains("Phone: 555-0100"));
        assertEquals("Routes", gpx.getRoutes().getFirst().getType().orElseThrow());
        assertEquals("Tracks", gpx.getTracks().getFirst().getType().orElseThrow());
        assertEquals(2, gpx.getTracks().getFirst().getSegments().getFirst().getPoints().size());

        String serialized = GPX.Writer.DEFAULT.toString(gpx);
        assertFalse(serialized.toLowerCase().contains("<extensions"), serialized);
        GPX restored = GPX.Reader.DEFAULT.read(new ByteArrayInputStream(serialized.getBytes(StandardCharsets.UTF_8)));
        assertEquals(gpx.getWayPoints().size(), restored.getWayPoints().size());
        assertEquals(gpx.getRoutes().size(), restored.getRoutes().size());
        assertEquals(gpx.getTracks().size(), restored.getTracks().size());
        assertTrue(restored.getExtensions().isEmpty());
    }

    /** Checks MultiTrack timestamps/elevations and homogeneous plus mixed MultiGeometry grouping. */
    @Test
    void convertsGxTracksAndMultiGeometry() throws Exception {
        String kml = """
                <kml xmlns="http://www.opengis.net/kml/2.2" xmlns:gx="http://www.google.com/kml/ext/2.2">
                  <Document>
                    <Placemark><name>GPS session</name><gx:MultiTrack>
                      <gx:Track><when>2024-04-01T10:00:00Z</when><when>2024-04-01T10:01:00Z</when>
                        <gx:coord>-122 47 100</gx:coord><gx:coord>-121.9 47.1 110</gx:coord>
                      </gx:Track>
                      <gx:Track><when>2024-04-01T10:02:00Z</when><gx:coord>-121.8 47.2 120</gx:coord></gx:Track>
                    </gx:MultiTrack></Placemark>
                    <Placemark><name>Mixed</name><MultiGeometry>
                      <LineString><coordinates>-120,45 -119,46</coordinates></LineString>
                      <LineString><coordinates>-118,47 -117,48</coordinates></LineString>
                      <Point><coordinates>-116,49</coordinates></Point>
                    </MultiGeometry></Placemark>
                  </Document>
                </kml>
                """;

        GPX gpx = KmlToGpx.convert(kml);

        assertEquals(1, gpx.getWayPoints().size());
        assertEquals(2, gpx.getTracks().size());
        var session = gpx.getTracks().getFirst();
        assertEquals(2, session.getSegments().size());
        var firstPoint = session.getSegments().getFirst().getPoints().getFirst();
        assertEquals(100.0, firstPoint.getElevation().orElseThrow().doubleValue());
        assertEquals(Instant.parse("2024-04-01T10:00:00Z"), firstPoint.getTime().orElseThrow());
        assertEquals(2, gpx.getTracks().get(1).getSegments().size());
    }

    /** Checks route/track selection precedence and configuration of the default LineString policy. */
    @Test
    void classifiesLineStringsByHintFolderAndDefault() throws Exception {
        String kml = """
                <kml xmlns="http://www.opengis.net/kml/2.2"><Document>
                  <Folder><name>Routes</name><Placemark><LineString><coordinates>1,1 2,2</coordinates></LineString></Placemark></Folder>
                  <Folder><name>Routes</name><Placemark><ExtendedData><Data name="gpxType"><value>track</value></Data></ExtendedData>
                    <LineString><coordinates>3,3 4,4</coordinates></LineString></Placemark></Folder>
                  <Placemark><ExtendedData><SchemaData><SimpleData name="type">route</SimpleData></SchemaData></ExtendedData>
                    <LineString><coordinates>5,5 6,6</coordinates></LineString></Placemark>
                  <Placemark><LineString><coordinates>7,7 8,8</coordinates></LineString></Placemark>
                </Document></kml>
                """;

        GPX defaults = KmlToGpx.convert(kml);
        assertEquals(2, defaults.getRoutes().size());
        assertEquals(2, defaults.getTracks().size());

        KmlConversionOptions routeDefault = new KmlConversionOptions(KmlConversionOptions.LineStringPolicy.ROUTE,
                KmlConversionOptions.PolygonPolicy.SKIP, true, false);
        GPX routes = KmlToGpx.convert(kml, routeDefault);
        assertEquals(3, routes.getRoutes().size());
        assertEquals(1, routes.getTracks().size());
    }

    /** Checks description sanitization, extracted hyperlinks, Snippet placement, style maps and ExtendedData. */
    @Test
    void preservesHtmlStructuredFieldsAndStyleMap() throws Exception {
        String kml = """
                <kml xmlns="http://www.opengis.net/kml/2.2" xmlns:atom="http://www.w3.org/2005/Atom">
                  <Document>
                    <Style id="blue"><IconStyle><Icon><href>https://example.test/symbols/blue-pin.svg</href></Icon></IconStyle></Style>
                    <StyleMap id="map"><Pair><key>highlight</key><styleUrl>#blue</styleUrl></Pair>
                      <Pair><key>normal</key><styleUrl>#blue</styleUrl></Pair></StyleMap>
                    <Placemark><name>Details</name><styleUrl>#map</styleUrl>
                      <description><![CDATA[<p>First line</p><ul><li>Second<br>line</li></ul><table><tr><td>Third</td><td>row</td></tr></table><a href="https://example.test/details">Details link</a>]]></description>
                      <Snippet>Short summary</Snippet><TimeSpan><begin>2024-01-01T00:00:00Z</begin><end>2024-01-02T00:00:00Z</end></TimeSpan>
                      <ExtendedData><Data name="Difficulty"><value>Easy</value></Data>
                        <SchemaData><SimpleData name="Trail code">A-7</SimpleData></SchemaData></ExtendedData>
                      <atom:link href="https://example.test/kml" title="KML source"/>
                      <Point><coordinates>10,20</coordinates></Point>
                    </Placemark>
                  </Document>
                </kml>
                """;

        GPX gpx = KmlToGpx.convert(kml);
        var point = gpx.getWayPoints().getFirst();
        assertEquals("blue-pin", point.getSymbol().orElseThrow());
        assertTrue(point.getDescription().orElseThrow().contains("First line\nSecond\nline\nThird row"),
                point.getDescription().orElseThrow());
        assertTrue(point.getDescription().orElseThrow().contains("Difficulty: Easy"));
        assertTrue(point.getDescription().orElseThrow().contains("Trail code: A-7"));
        assertEquals("Short summary", point.getComment().orElseThrow());
        assertEquals(2, point.getLinks().size());
        assertEquals("Details link", point.getLinks().getFirst().getText().orElseThrow());
        assertEquals(Instant.parse("2024-01-01T00:00:00Z"), point.getTime().orElseThrow());

        GPX withoutExtended = KmlToGpx.convert(kml,
                new KmlConversionOptions(KmlConversionOptions.LineStringPolicy.TRACK,
                        KmlConversionOptions.PolygonPolicy.SKIP, false, false));
        assertFalse(withoutExtended.getWayPoints().getFirst().getDescription().orElseThrow().contains("Difficulty"));
    }

    /** Checks polygon closing, inner-ring selection, route policy and skip policy. */
    @Test
    void appliesPolygonPolicies() throws Exception {
        String kml = """
                <kml xmlns="http://www.opengis.net/kml/2.2"><Document><Placemark><Polygon>
                  <outerBoundaryIs><LinearRing><coordinates>0,0 2,0 2,2 0,2</coordinates></LinearRing></outerBoundaryIs>
                  <innerBoundaryIs><LinearRing><coordinates>0.5,0.5 1,0.5 1,1 0.5,1</coordinates></LinearRing></innerBoundaryIs>
                </Polygon></Placemark></Document></kml>
                """;

        GPX tracks = KmlToGpx.convert(kml);
        assertEquals(1, tracks.getTracks().size());
        assertEquals(2, tracks.getTracks().getFirst().getSegments().size());
        assertEquals(5, tracks.getTracks().getFirst().getSegments().getFirst().getPoints().size());
        KmlConversionOptions routeOptions = new KmlConversionOptions(KmlConversionOptions.LineStringPolicy.TRACK,
                KmlConversionOptions.PolygonPolicy.AS_CLOSED_ROUTE, true, false);
        GPX routes = KmlToGpx.convert(kml, routeOptions);
        assertEquals(1, routes.getRoutes().size());
        assertEquals(5, routes.getRoutes().getFirst().getPoints().size());
        KmlConversionOptions skipOptions = new KmlConversionOptions(KmlConversionOptions.LineStringPolicy.TRACK,
                KmlConversionOptions.PolygonPolicy.SKIP, true, true);
        GPX skipped = KmlToGpx.convert(kml, skipOptions);
        assertTrue(skipped.getTracks().isEmpty());
        assertTrue(skipped.getRoutes().isEmpty());
    }

    /** Checks namespace variation, missing elevations, invalid tuple handling and empty placemarks. */
    @Test
    void acceptsKmlNamespaceVariantsAndSkipsInvalidCoordinates() throws Exception {
        for (String namespace : new String[]{KML_NS, "http://earth.google.com/kml/2.1", ""}) {
            String xmlns = namespace.isEmpty() ? "" : " xmlns=\"" + namespace + "\"";
            String kml = "<kml" + xmlns + "><Document><Placemark><Point><coordinates>10,20 200,91 nope 30,40</coordinates></Point></Placemark>" +
                    "<Placemark><Point><coordinates>-120,-80</coordinates></Point></Placemark>" +
                    "<Placemark><name>Empty</name></Placemark></Document></kml>";
            GPX gpx = KmlToGpx.convert(kml);
            assertEquals(2, gpx.getWayPoints().size());
            assertTrue(gpx.getWayPoints().getFirst().getElevation().isEmpty());
            assertTrue(gpx.getWayPoints().getLast().getElevation().isEmpty());
        }
    }

    /** Verifies that DOCTYPE and external-entity payloads are rejected by the hardened parser. */
    @Test
    void rejectsXxePayloads() {
        String payload = """
                <!DOCTYPE kml [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
                <kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>&xxe;</name></Document></kml>
                """;
        assertThrows(java.io.IOException.class, () -> KmlToGpx.convert(payload));
    }

    /** Checks conversion path overloads and atomic destination preservation on failure or cancellation. */
    @Test
    void writesSafelyAndReportsProgress(@TempDir Path directory) throws Exception {
        Path input = directory.resolve("map.kml");
        Path output = directory.resolve("map.gpx");
        Files.writeString(input, "<kml><Document><Placemark><Point><coordinates>1,2</coordinates></Point></Placemark></Document></kml>");
        ArrayList<String> messages = new ArrayList<>();
        KmlToGpx.write(input, output, KmlConversionOptions.defaults());
        assertEquals(1, GPX.Reader.DEFAULT.read(output).getWayPoints().size());
        assertThrows(FileAlreadyExistsException.class, () -> KmlToGpxTask.execute(input, output, false,
                KmlConversionOptions.defaults(), (progress, message) -> messages.add(message)));
        assertThrows(CancellationException.class, () -> KmlToGpxTask.execute(input, output, true,
                KmlConversionOptions.defaults(), (progress, message) -> {
                    messages.add(message);
                    if (message.startsWith("Writing")) throw new CancellationException();
                }));
        assertEquals(1, GPX.Reader.DEFAULT.read(output).getWayPoints().size());
        assertTrue(messages.stream().anyMatch(message -> message.contains("placemark")));
        try (var files = Files.list(directory)) {
            assertEquals(2, files.count());
        }
        ByteArrayOutputStream serialized = new ByteArrayOutputStream();
        try (InputStream stream = Files.newInputStream(input)) {
            KmlToGpx.write(stream, serialized);
        }
        assertFalse(serialized.toString(StandardCharsets.UTF_8).contains("<extensions"));
    }

    /** Checks remembered settings and output-name suggestion behavior. */
    @Test
    void savesConfirmedPathsAndSuggestsGpxOutput(@TempDir Path directory) {
        Config config = new Config();
        config.set("unrelated", "keep");
        assertEquals(new KmlToGpxTask.Settings(null, null), KmlToGpxTask.loadSettings(null));
        assertEquals(new KmlToGpxTask.Settings(null, null), KmlToGpxTask.loadSettings(config));
        Path input = directory.resolve("trip.KML");
        Path output = directory.resolve("trip.gpx");
        assertEquals(output, KmlToGpxTask.suggestedOutput(input));
        assertEquals(directory.resolve("trip.gpx"), KmlToGpxTask.suggestedOutput(directory.resolve("trip")));
        KmlToGpxTask.saveSettings(config, new KmlToGpxTask.Settings(input, output));
        assertEquals(input, KmlToGpxTask.loadSettings(config).input());
        assertEquals(output, KmlToGpxTask.loadSettings(config).output());
        assertEquals("keep", config.getString("unrelated"));
        KmlToGpxTask.saveSettings(config, new KmlToGpxTask.Settings(null, null));
        assertNull(KmlToGpxTask.loadSettings(config).input());
        assertNull(KmlToGpxTask.loadSettings(config).output());
    }

    /** Checks Hugo waypoint YAML generation, image collection, notes, escaping, and invalid-point skipping. */
    @Test
    void createsWaypointFrontmatterFromPlacemarkPoints() throws Exception {
        String kml = """
                <kml><Document>
                  <Placemark>
                    <name>Photo &quot;Café&quot;</name>
                    <description><![CDATA[Location: ridge<br><img src="first photo.jpg"><br>
                      <a href="photos/second.png">second photo</a><br>Best at dusk.]]></description>
                    <MultiGeometry>
                      <Point><coordinates>-83.82863,39.79506,301</coordinates></Point>
                      <Point><coordinates>-84.0,39.5</coordinates></Point>
                    </MultiGeometry>
                  </Placemark>
                  <Placemark><name>Portrait</name><description><![CDATA[<img src="portrait.jpg">]]></description>
                    <Point><coordinates>-83.7,39.6</coordinates></Point></Placemark>
                  <Placemark><name>Camp</name><description>Quiet campsite</description>
                    <Point><coordinates>-83.6,39.7</coordinates></Point></Placemark>
                  <Placemark><name>Broken</name><Point><coordinates>181,91</coordinates></Point></Placemark>
                  <Placemark><name>Line only</name><LineString><coordinates>1,2 3,4</coordinates></LineString></Placemark>
                </Document></kml>
                """;

        KmlToGpx.ConversionResult result = KmlToGpx.convertWithFrontmatter(kml);

        assertEquals(4, result.gpx().getWayPoints().size());
        assertTrue(result.frontmatter().startsWith("waypoints:\n  - type: \"image\""), result.frontmatter());
        assertTrue(result.frontmatter().contains("name: \"Photo \\\"Café\\\"\""), result.frontmatter());
        assertTrue(result.frontmatter().contains("lat: 39.79506\n    lon: -83.82863"), result.frontmatter());
        assertTrue(result.frontmatter().contains("- \"first photo.jpg\"\n      - \"photos/second.png\""), result.frontmatter());
        assertTrue(result.frontmatter().contains("note: \"Location: ridge\\nsecond photo\\nBest at dusk.\""),
                result.frontmatter());
        assertTrue(result.frontmatter().contains("type: \"poi\""), result.frontmatter());
        assertTrue(result.frontmatter().contains("lat: 39.5\n    lon: -84.0"), result.frontmatter());
        assertTrue(result.frontmatter().contains("name: \"Portrait\"\n    lat: 39.6\n    lon: -83.7\n" +
                "    image: \"portrait.jpg\""), result.frontmatter());
        assertTrue(result.frontmatter().contains("name: \"Camp\"\n    lat: 39.7\n    lon: -83.6\n" +
                "    note: \"Quiet campsite\""), result.frontmatter());
        assertFalse(result.frontmatter().contains("Broken"), result.frontmatter());
        assertFalse(result.frontmatter().contains("Line only"), result.frontmatter());
    }

    /** Checks that YAML is explicit and parseable as an empty sequence when no valid Point exists. */
    @Test
    void emitsEmptyWaypointSequenceWithoutValidPoints() throws Exception {
        String kml = "<kml><Document><Placemark><Point><coordinates>181,91</coordinates></Point></Placemark>" +
                "<Placemark><LineString><coordinates>1,2 3,4</coordinates></LineString></Placemark></Document></kml>";

        assertEquals("waypoints: []\n", KmlToGpx.convertWithFrontmatter(kml).frontmatter());
    }

    /** Checks YAML output path generation and persisted toggle state alongside the existing paths. */
    @Test
    void persistsFrontmatterPreferenceAndSuggestsYamlOutput(@TempDir Path directory) {
        Config config = new Config();
        Path input = directory.resolve("trip.kml");
        Path output = directory.resolve("trip.gpx");
        assertEquals(directory.resolve("trip.yml"), KmlToGpxTask.suggestedFrontmatterOutput(output));
        KmlToGpxTask.saveSettings(config, new KmlToGpxTask.Settings(input, output, true));

        assertEquals(new KmlToGpxTask.Settings(input, output, true), KmlToGpxTask.loadSettings(config));
    }

    /** Checks that task execution stages and publishes GPX plus optional YAML, independently guarding overwrite. */
    @Test
    void executesWithOptionalFrontmatterAndProtectsYamlDestination(@TempDir Path directory) throws Exception {
        Path input = directory.resolve("trip.kml");
        Path output = directory.resolve("trip.gpx");
        Path frontmatter = directory.resolve("trip.yml");
        Files.writeString(input, "<kml><Document><Placemark><name>Camp</name>" +
                "<Point><coordinates>-81.1,39.4</coordinates></Point></Placemark></Document></kml>");
        Files.writeString(frontmatter, "keep existing YAML");

        assertThrows(FileAlreadyExistsException.class, () -> KmlToGpxTask.execute(input, output, true,
                false, false, KmlConversionOptions.defaults(), (progress, message) -> { }));
        assertFalse(Files.exists(output));
        assertEquals("keep existing YAML", Files.readString(frontmatter));

        KmlToGpxTask.ExecutionResult result = KmlToGpxTask.execute(input, output, true,
                false, true, KmlConversionOptions.defaults(), (progress, message) -> { });
        assertEquals(output, result.gpxOutput());
        assertEquals(frontmatter, result.frontmatterOutput());
        assertEquals(1, GPX.Reader.DEFAULT.read(output).getWayPoints().size());
        assertTrue(Files.readString(frontmatter).contains("name: \"Camp\""));
    }

    /** Checks independent overwrite approvals, cancellation cleanup, successful replacement, and source alias safety. */
    @Test
    void stagesAndPublishesBothOutputsSafely(@TempDir Path directory) throws Exception {
        Path input = directory.resolve("trip.kml");
        Path output = directory.resolve("trip.gpx");
        Path frontmatter = directory.resolve("trip.yml");
        Files.writeString(input, "<kml><Document><Placemark><name>Camp</name>" +
                "<Point><coordinates>-81.1,39.4</coordinates></Point></Placemark></Document></kml>");
        Files.writeString(output, "keep existing GPX");
        Files.writeString(frontmatter, "keep existing YAML");

        assertThrows(FileAlreadyExistsException.class, () -> KmlToGpxTask.execute(input, output, true,
                false, true, KmlConversionOptions.defaults(), (progress, message) -> { }));
        assertThrows(FileAlreadyExistsException.class, () -> KmlToGpxTask.execute(input, output, true,
                true, false, KmlConversionOptions.defaults(), (progress, message) -> { }));
        assertEquals("keep existing GPX", Files.readString(output));
        assertEquals("keep existing YAML", Files.readString(frontmatter));

        assertThrows(CancellationException.class, () -> KmlToGpxTask.execute(input, output, true,
                true, true, KmlConversionOptions.defaults(), (progress, message) -> {
                    if (message.startsWith("Writing")) throw new CancellationException();
                }));
        assertEquals("keep existing GPX", Files.readString(output));
        assertEquals("keep existing YAML", Files.readString(frontmatter));

        KmlToGpxTask.execute(input, output, true, true, true, KmlConversionOptions.defaults(),
                (progress, message) -> { });
        assertEquals(1, GPX.Reader.DEFAULT.read(output).getWayPoints().size());
        assertTrue(Files.readString(frontmatter).contains("name: \"Camp\""));

        Path aliasedInput = directory.resolve("alias.yml");
        Path aliasGpx = directory.resolve("alias.gpx");
        Files.writeString(aliasedInput, "<kml><Document/></kml>");
        assertThrows(IOException.class, () -> KmlToGpxTask.execute(aliasedInput, aliasGpx, true,
                false, false, KmlConversionOptions.defaults(), (progress, message) -> { }));
        assertEquals("<kml><Document/></kml>", Files.readString(aliasedInput));
        assertFalse(Files.exists(aliasGpx));
        try (var files = Files.list(directory)) {
            assertEquals(4, files.count());
        }
    }
}