package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.ui.LoadPointsParametersDialog.Parameters;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.SAXException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Integration tests for GPX waypoint imports into the POI repository. */
class LoadPointsTest {
    @TempDir
    Path temporaryDirectory;

    /** Configures a fresh isolated database before each import test. */
    @BeforeEach
    void configureDatabase() {
        PointOfInterest.setDatabasePath(temporaryDirectory.resolve("poi-inventory"));
    }

    /** Closes the repository pool after each import test. */
    @AfterEach
    void closeDatabase() {
        PointOfInterest.shutdown();
    }

    /**
     * Imports top-level waypoints with their supported fields, HTML text, memberships, and extension categories.
     *
     * @throws Exception if the fixture cannot be written or imported
     */
    @Test
    void importsWaypointsAndAppliesFieldsTagsCollectionsAndCategories() throws Exception {
        Path input = writeGpx("import.gpx", """
                <?xml version="1.0" encoding="UTF-8"?>
                <gpx xmlns="http://www.topografix.com/GPX/1/1"
                     xmlns:gpxx="http://www.garmin.com/xmlschemas/GpxExtensions/v3">
                  <wpt lat="45.5" lon="-73.6">
                    <ele>123.4</ele>
                    <name>Alpha</name>
                    <cmt>Line one&#10;Line two &amp; &reg;&nbsp;</cmt>
                    <desc>Walk &lt;b&gt;trail&lt;/b&gt;&nbsp;&amp;reg; &amp;amp; &#10;end</desc>
                    <sym>http://maps.google.com/mapfiles/kml/shapes/cycling.png</sym>
                    <extensions>
                      <gpxx:WaypointExtension><gpxx:Categories><gpxx:Category>Garmin</gpxx:Category>
                      </gpxx:Categories></gpxx:WaypointExtension>
                    </extensions>
                  </wpt>
                  <wpt lat="46.0" lon="-74.0">
                    <name>Beta</name>
                    <sym>https://example.test/symbols/parking.jpg?size=2</sym>
                    <extensions xmlns="">
                      <WaypointExtension><Categories><Category>Legacy</Category></Categories></WaypointExtension>
                    </extensions>
                  </wpt>
                  <trk><trkseg><trkpt lat="1" lon="2"/></trkseg></trk>
                  <rte><rtept lat="3" lon="4"/></rte>
                </gpx>
                """);
        List<String> messages = new ArrayList<>();
        Parameters parameters = new Parameters(input, "Ontario", null, List.of("bulk", "reviewed"),
                List.of("Seasonal"));

        LoadPoints.Result result = LoadPoints.execute(parameters, (progress, message) -> messages.add(message));

        assertEquals(new LoadPoints.Result(2, 2), result);
        List<Entry> entries = PointOfInterest.findAll();
        assertEquals(2, entries.size());
        Entry first = entries.getFirst();
        Entry second = entries.getLast();
        assertNotEquals(first.id(), second.id());
        assertEquals("Ontario", first.region());
        assertEquals("Ontario", second.region());
        assertEquals(123.4, first.waypoint().getElevation().orElseThrow().doubleValue());
        assertEquals("Alpha", first.waypoint().getName().orElseThrow());
        assertEquals("Line one\nLine two & ® ", first.waypoint().getComment().orElseThrow());
        assertEquals("Walk trail ® & \nend", first.waypoint().getDescription().orElseThrow());
        assertEquals("cycling", first.waypoint().getSymbol().orElseThrow());
        assertTrue(second.waypoint().getElevation().isEmpty());
        assertEquals("parking", second.waypoint().getSymbol().orElseThrow());
        for (Entry entry : entries) {
            assertEquals(List.of("bulk", "reviewed"), PointOfInterest.tagsFor(entry.id()));
            assertTrue(PointOfInterest.collectionsFor(entry.id()).stream()
                    .anyMatch(collection -> collection.name().equals("Seasonal")));
        }
        assertTrue(PointOfInterest.collectionsFor(first.id()).stream()
                .anyMatch(collection -> collection.name().equals("Garmin")));
        assertTrue(PointOfInterest.collectionsFor(second.id()).stream()
                .anyMatch(collection -> collection.name().equals("Legacy")));
        assertEquals(List.of("Garmin", "Legacy", "Seasonal"), PointOfInterest.findCollections().stream()
                .map(collection -> collection.name()).toList());
        assertTrue(messages.size() > 10);
        assertTrue(messages.getLast().contains("2 records read; 2 points saved"));
    }

    /**
     * Confirms that the parameter symbol overrides every source symbol and that repeated runs insert duplicates.
     *
     * @throws Exception if the fixture cannot be written or imported
     */
    @Test
    void symbolOverrideWinsAndRepeatedRunsCreateNewRecords() throws Exception {
        Path input = writeGpx("duplicate.gpx", """
                <gpx><wpt lat="1" lon="2"><sym>https://example.test/icons/source.png</sym></wpt></gpx>
                """);
        Parameters parameters = new Parameters(input, null, "Custom", List.of(), List.of());

        LoadPoints.Result firstRun = LoadPoints.execute(parameters, (progress, message) -> { });
        LoadPoints.Result secondRun = LoadPoints.execute(parameters, (progress, message) -> { });

        assertEquals(new LoadPoints.Result(1, 1), firstRun);
        assertEquals(new LoadPoints.Result(1, 1), secondRun);
        assertEquals(2, PointOfInterest.count());
        assertEquals(List.of("Custom", "Custom"), PointOfInterest.findAll().stream()
                .map(entry -> entry.waypoint().getSymbol().orElseThrow()).toList());
        assertNotEquals(PointOfInterest.findAll().getFirst().id(), PointOfInterest.findAll().getLast().id());
    }

    /**
     * Rejects malformed or DTD-bearing XML rather than reading external entities or saving partial records.
     *
     * @throws Exception if the fixture cannot be written
     */
    @Test
    void rejectsMalformedAndUnsafeXml() throws Exception {
        Path secret = temporaryDirectory.resolve("secret.txt");
        Files.writeString(secret, "must not be read");
        Path input = writeGpx("unsafe.gpx", """
                <!DOCTYPE gpx [<!ENTITY xxe SYSTEM "%s">]>
                <gpx><wpt lat="1" lon="2"><name>&xxe;</name></wpt></gpx>
                """.formatted(secret.toUri()));

        assertThrows(SAXException.class, () -> LoadPoints.execute(new Parameters(input, null, null, List.of(),
                List.of()), (progress, message) -> { }));
        assertEquals(0, PointOfInterest.count());

        Path malformed = writeGpx("malformed.gpx", "<gpx><wpt lat=\"1\" lon=\"2\"></gpx>");
        assertThrows(SAXException.class, () -> LoadPoints.execute(new Parameters(malformed, null, null, List.of(),
                List.of()), (progress, message) -> { }));
        assertEquals(0, PointOfInterest.count());
    }

    /**
     * Writes one GPX fixture into the per-test temporary directory.
     *
     * @param filename fixture filename
     * @param content GPX document content
     * @return fixture path
     * @throws Exception if the file cannot be written
     */
    private Path writeGpx(String filename, String content) throws Exception {
        Path file = temporaryDirectory.resolve(filename);
        Files.writeString(file, content);
        return file;
    }
}