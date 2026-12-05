package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.ui.LoadPointsParametersDialog.Parameters;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;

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

    /** Verifies that category names from settings and GPX extensions reuse existing names case-insensitively. */
    @Test
    void importsCategoriesUsingExistingCaseInsensitiveName() throws Exception {
        PointOfInterest.createCollection("Trail", "Keep this description");
        Path input = writeGpx("category-case.gpx", """
                <gpx><wpt lat="1" lon="2"><extensions><WaypointExtension><Categories>
                <Category>trail</Category></Categories></WaypointExtension></extensions></wpt></gpx>
                """);

        LoadPoints.Result result = LoadPoints.execute(new Parameters(input, null, null, List.of(), List.of("TRAIL")),
                (progress, message) -> { });

        Entry entry = PointOfInterest.findAll().getFirst();
        assertEquals(new LoadPoints.Result(1, 1), result);
        assertEquals(List.of("Trail"), PointOfInterest.findCategories().stream()
                .map(PointOfInterest.CollectionInfo::name).toList());
        assertEquals("Keep this description", PointOfInterest.findCategories().getFirst().description());
        assertEquals(List.of("Trail"), PointOfInterest.collectionsFor(entry.id()).stream()
                .map(PointOfInterest.CollectionInfo::name).toList());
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
        assertTrue(PointOfInterest.findAll().stream().allMatch(entry -> PointOfInterest.tagsFor(entry.id()).isEmpty()));
        assertNotEquals(PointOfInterest.findAll().getFirst().id(), PointOfInterest.findAll().getLast().id());
    }

    /**
     * Imports sorted direct GPX files, derives per-file tags and regions, and ignores nested or non-GPX files.
     *
     * @throws Exception if the fixtures cannot be written or imported
     */
    @Test
    void batchImportsDirectFilesWithFilenameTagsAndRegions() throws Exception {
        Path directory = Files.createDirectory(temporaryDirectory.resolve("batch"));
        Path nested = Files.createDirectory(directory.resolve("nested"));
        Files.writeString(directory.resolve("B Maine Henry's (1) the GPX Areas - HIKING.gpx"), """
                <gpx><wpt lat="3" lon="3"><name>Third</name></wpt></gpx>
                """);
        Files.writeString(directory.resolve("A New York - Scenic Trail Trail, 1.2.3! Weird!.GPX"), """
                <gpx>
                  <wpt lat="1" lon="1"><name>First</name>
                    <extensions><WaypointExtension><Address><State>Oregon</State></Address></WaypointExtension></extensions>
                  </wpt>
                  <wpt lat="2" lon="2"><name>Second</name></wpt>
                </gpx>
                """);
        Files.writeString(directory.resolve("ignored.txt"), "not a GPX file");
        Files.writeString(nested.resolve("nested.gpx"), "<gpx><wpt lat=\"4\" lon=\"4\"/></gpx>");
        List<String> messages = new ArrayList<>();

        LoadPoints.Result result = LoadPoints.execute(new Parameters(directory, "Default", null,
                List.of("manual"), List.of()), (progress, message) -> messages.add(message));

        assertEquals(new LoadPoints.Result(3, 3), result);
        List<Entry> entries = PointOfInterest.findAll();
        assertEquals(List.of("First", "Second", "Third"), entries.stream()
                .map(entry -> entry.waypoint().getName().orElseThrow()).toList());
        assertEquals(List.of("Oregon", "New York", "Maine"), entries.stream().map(Entry::region).toList());
        assertTrue(PointOfInterest.tagsFor(entries.get(0).id()).containsAll(List.of("Scenic", "Trail", "manual")));
        assertEquals(3, PointOfInterest.tagsFor(entries.get(0).id()).size());
        assertTrue(PointOfInterest.tagsFor(entries.get(1).id()).containsAll(List.of("Scenic", "Trail", "manual")));
        assertTrue(PointOfInterest.tagsFor(entries.get(2).id()).containsAll(List.of("Henrys", "Hiking", "manual")));
        assertFalse(PointOfInterest.findTags().contains("Maine"));
        assertFalse(PointOfInterest.findTags().contains("GPX"));
        assertFalse(PointOfInterest.findTags().contains("1"));
        assertFalse(PointOfInterest.findTags().contains("1.2.3"));
        assertFalse(PointOfInterest.findTags().contains("Trail,"));
        assertFalse(PointOfInterest.findTags().contains("Weird!"));
        assertTrue(messages.stream().anyMatch(message -> message.contains("Completed batch: 2 GPX files")));
        assertFalse(messages.stream().anyMatch(message -> message.contains("nested.gpx")));
    }

    /**
     * Reuses existing global tag spelling and recognizes full state names and uppercase-only abbreviations.
     *
     * @throws Exception if the fixtures cannot be written or imported
     */
    @Test
    void batchReusesExistingTagsAndRecognizesStateNamesAndAbbreviations() throws Exception {
        Path seed = writeGpx("seed.gpx", "<gpx><wpt lat=\"1\" lon=\"1\"/></gpx>");
        LoadPoints.execute(new Parameters(seed, null, null, List.of("Trail"), List.of()), (progress, message) -> { });
        Path directory = Files.createDirectory(temporaryDirectory.resolve("state-batch"));
        Files.writeString(directory.resolve("a mAiNe walk.gpx"), "<gpx><wpt lat=\"2\" lon=\"2\"/></gpx>");
        Files.writeString(directory.resolve("b ME camp.gpx"), "<gpx><wpt lat=\"3\" lon=\"3\"/></gpx>");
        Files.writeString(directory.resolve("c me trail.gpx"), "<gpx><wpt lat=\"4\" lon=\"4\"/></gpx>");

        LoadPoints.execute(new Parameters(directory, "Fallback", null, List.of("trail"), List.of()),
                (progress, message) -> { });

        List<Entry> entries = PointOfInterest.findAll();
        assertEquals("Maine", entries.get(1).region());
        assertEquals("Maine", entries.get(2).region());
        assertEquals("Fallback", entries.get(3).region());
        assertTrue(PointOfInterest.tagsFor(entries.get(1).id()).contains("Walk"));
        assertTrue(PointOfInterest.tagsFor(entries.get(2).id()).contains("Camp"));
        assertTrue(PointOfInterest.tagsFor(entries.get(3).id()).containsAll(List.of("Me", "Trail")));
        assertEquals(1, PointOfInterest.findTags().stream().filter(tag -> tag.equalsIgnoreCase("trail")).count());
        assertEquals("Trail", PointOfInterest.tagsFor(entries.get(3).id()).stream()
                .filter(tag -> tag.equalsIgnoreCase("trail")).findFirst().orElseThrow());
    }

    /**
     * Completes an empty batch with zero counts and no recursive directory scan.
     *
     * @throws Exception if the directory cannot be created
     */
    @Test
    void emptyBatchCompletesWithZeroCounts() throws Exception {
        Path directory = Files.createDirectory(temporaryDirectory.resolve("empty-batch"));
        List<String> messages = new ArrayList<>();

        LoadPoints.Result result = LoadPoints.execute(new Parameters(directory, null, null, List.of(), List.of()),
                (progress, message) -> messages.add(message));

        assertEquals(new LoadPoints.Result(0, 0), result);
        assertEquals(0, PointOfInterest.count());
        assertTrue(messages.getLast().contains("0 GPX files; 0 records read; 0 points saved"));
    }

    /**
     * Includes a malformed batch file in the displayed error summary and leaves later files untouched.
     *
     * @throws Exception if the fixtures cannot be written
     */
    @Test
    void batchFailureNamesMalformedFileAndRetainsCause() throws Exception {
        Path directory = Files.createDirectory(temporaryDirectory.resolve("malformed-batch"));
        Files.writeString(directory.resolve("a-good.gpx"), "<gpx><wpt lat=\"1\" lon=\"2\"/></gpx>");
        Files.writeString(directory.resolve("b-malformed.gpx"), "<gpx><wpt lat=\"1\" lon=\"2\"></gpx>");
        Files.writeString(directory.resolve("c-later.gpx"), "<gpx><wpt lat=\"3\" lon=\"4\"/></gpx>");
        List<String> messages = new ArrayList<>();

        IOException error = assertThrows(IOException.class, () -> LoadPoints.execute(
                new Parameters(directory, null, null, List.of(), List.of()),
                (progress, message) -> messages.add(message)));

        assertTrue(error.getMessage().contains("b-malformed.gpx"));
        assertInstanceOf(SAXException.class, error.getCause());
        assertTrue(LoadPoints.errorDescription(error).contains("b-malformed.gpx"));
        assertEquals(1, PointOfInterest.count());
        assertFalse(messages.stream().anyMatch(message -> message.contains("c-later.gpx")));
    }

    /**
     * Includes the filename when waypoint data fails after the file has parsed successfully.
     *
     * @throws Exception if the fixtures cannot be written
     */
    @Test
    void batchFailureNamesFileWithInvalidWaypointData() throws Exception {
        Path directory = Files.createDirectory(temporaryDirectory.resolve("invalid-point-batch"));
        Path invalid = directory.resolve("bad-coordinate.gpx");
        Files.writeString(invalid, "<gpx><wpt lat=\"north\" lon=\"2\"/></gpx>");

        IOException error = assertThrows(IOException.class, () -> LoadPoints.execute(
                new Parameters(directory, null, null, List.of(), List.of()), (progress, message) -> { }));

        assertTrue(error.getMessage().contains("bad-coordinate.gpx"));
        assertInstanceOf(NumberFormatException.class, error.getCause());
        assertTrue(LoadPoints.errorDescription(error).contains("bad-coordinate.gpx"));
        assertEquals(0, PointOfInterest.count());
    }

    /**
     * Includes file position and the waypoint whose coordinate prevented construction.
     *
     * @throws Exception if the fixture cannot be written
     */
    @Test
    void processingFailureDescribesCurrentWaypointAndSourcePosition() throws Exception {
        Path input = writeGpx("invalid-coordinate.gpx", """
                <gpx>
                  <wpt lat="north" lon="-71.25">
                    <name>Harbor Point</name>
                    <cmt>Rocky &amp; steep</cmt>
                    <desc>Use the eastern trail</desc>
                  </wpt>
                </gpx>
                """);

        NumberFormatException error = assertThrows(NumberFormatException.class, () -> LoadPoints.execute(
                new Parameters(input, null, null, List.of(), List.of()), (progress, message) -> { }));

        String description = LoadPoints.errorDescription(error);
        assertTrue(description.contains(error.getMessage()));
        assertTrue(description.contains("invalid-coordinate.gpx"));
        assertTrue(description.contains("line 2, column"));
        assertTrue(description.contains("Harbor Point"));
        assertTrue(description.contains("Rocky & steep"));
        assertTrue(description.contains("Use the eastern trail"));
        assertTrue(description.contains("Latitude: north"));
        assertTrue(description.contains("Longitude: -71.25"));
        assertTrue(description.contains("Waypoint start tag ends at line 2, column"));
    }

    /**
     * Includes the current waypoint and source position when an invalid elevation prevents waypoint creation.
     *
     * @throws Exception if the fixture cannot be written
     */
    @Test
    void invalidElevationDescribesCurrentWaypointAndSourcePosition() throws Exception {
        Path input = writeGpx("invalid-elevation.gpx", "<gpx>\n  <wpt lat=\"44.5\" lon=\"-70.5\"><ele>high</ele><name>Ridge</name></wpt>\n</gpx>");

        NumberFormatException error = assertThrows(NumberFormatException.class, () -> LoadPoints.execute(
                new Parameters(input, null, null, List.of(), List.of()), (progress, message) -> { }));

        String description = LoadPoints.errorDescription(error);
        assertTrue(description.contains(error.getMessage()));
        assertTrue(description.contains("invalid-elevation.gpx"));
        assertTrue(description.contains("line 2, column"));
        assertTrue(description.contains("Ridge"));
        assertTrue(description.contains("Latitude: 44.5"));
        assertTrue(description.contains("Longitude: -70.5"));
    }

    /**
     * Includes partial waypoint data for malformed XML, maps through normalized entities and Unicode, and
     * does not attribute a previously closed waypoint to an error outside a waypoint.
     *
     * @throws Exception if the fixture cannot be written
     */
    @Test
    void malformedXmlDescribesOnlyTheWaypointCurrentlyBeingParsed() throws Exception {
        String source = """
                <gpx>
                  <wpt lat="45.0" lon="-71.0">
                    <name>Old point</name>
                  </wpt>
                  <wpt lat="46.0" lon="-72.0">
                    <name>Québec &reg; path</name><cmt>café &reg; trail</cmt><desc>Route &amp; lookout</desc><broken></wpt>
                </gpx>
                """;
        Path input = writeGpx("malformed-current-point.gpx", source);

        SAXException error = assertThrows(SAXException.class, () -> LoadPoints.execute(
                new Parameters(input, null, null, List.of(), List.of()), (progress, message) -> { }));

        String description = LoadPoints.errorDescription(error);
        assertTrue(description.contains(error.getMessage()));
        assertTrue(description.contains("malformed-current-point.gpx"));
        int errorIndex = source.indexOf("</wpt>", source.indexOf("<broken>")) + 2;
        int lineStart = source.lastIndexOf('\n', errorIndex) + 1;
        int expectedColumn = errorIndex - lineStart + 1;
        assertTrue(description.contains("line 6, column " + expectedColumn), description);
        int expectedOffset = source.substring(0, errorIndex)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        assertTrue(description.contains("byte offset " + expectedOffset), description);
        assertTrue(description.contains("Québec ® path"));
        assertTrue(description.contains("café ® trail"));
        assertTrue(description.contains("Route & lookout"));
        assertTrue(description.contains("Latitude: 46.0"));
        assertTrue(description.contains("Longitude: -72.0"));
        assertFalse(description.contains("Old point"));
        assertEquals(0, PointOfInterest.count());
    }

    /**
     * Keeps the malformed batch file name and point diagnostics together in the user-facing summary.
     *
     * @throws Exception if the fixture cannot be written
     */
    @Test
    void batchFailureSummaryIncludesFileAndPointDiagnostics() throws Exception {
        Path directory = Files.createDirectory(temporaryDirectory.resolve("point-diagnostic-batch"));
        Path input = directory.resolve("bad-point.gpx");
        Files.writeString(input, "<gpx>\n<wpt lat=\"north\" lon=\"2\"><name>Batch Point</name></wpt>\n</gpx>");

        IOException error = assertThrows(IOException.class, () -> LoadPoints.execute(
                new Parameters(directory, null, null, List.of(), List.of()), (progress, message) -> { }));

        String description = LoadPoints.errorDescription(error);
        assertTrue(description.contains("bad-point.gpx"));
        assertTrue(description.contains("Batch Point"));
        assertTrue(description.contains("Latitude: north"));
        assertTrue(description.contains("line 2, column"), description);
    }

    /**
     * Does not report a previous waypoint as current when parsing fails between waypoints.
     *
     * @throws Exception if the fixture cannot be written
     */
    @Test
    void malformedXmlOutsideWaypointOmitsPointContext() throws Exception {
        Path input = writeGpx("malformed-outside-point.gpx", "<gpx>\n<wpt lat=\"1\" lon=\"2\"><name>Finished</name></wpt>\n<invalid></gpx>");

        SAXException error = assertThrows(SAXException.class, () -> LoadPoints.execute(
                new Parameters(input, null, null, List.of(), List.of()), (progress, message) -> { }));

        String description = LoadPoints.errorDescription(error);
        assertTrue(description.contains("malformed-outside-point.gpx"));
        assertTrue(description.contains("line 3, column"), description);
        assertFalse(description.contains("Current point:"));
        assertFalse(description.contains("Finished"));
    }

    /**
     * Includes the filename if a GPX file disappears after batch enumeration.
     *
     * @throws Exception if the fixture cannot be written
     */
    @Test
    void batchFailureNamesFileThatBecomesUnavailable() throws Exception {
        Path directory = Files.createDirectory(temporaryDirectory.resolve("unavailable-batch"));
        Path unavailable = directory.resolve("vanished.gpx");
        Files.writeString(unavailable, "<gpx><wpt lat=\"1\" lon=\"2\"/></gpx>");

        IOException error = assertThrows(IOException.class, () -> LoadPoints.execute(
                new Parameters(directory, null, null, List.of(), List.of()), (progress, message) -> {
                    if (message.startsWith("Starting file")) {
                        try {
                            Files.delete(unavailable);
                        } catch (IOException exception) {
                            throw new AssertionError(exception);
                        }
                    }
                }));

        assertTrue(error.getMessage().contains("vanished.gpx"));
        assertInstanceOf(IOException.class, error.getCause());
        assertTrue(LoadPoints.errorDescription(error).contains("vanished.gpx"));
        assertEquals(0, PointOfInterest.count());
    }

    /**
     * Propagates cancellation unchanged rather than presenting it as a file-processing error.
     *
     * @throws Exception if the fixture cannot be written
     */
    @Test
    void batchCancellationIsNotWrappedWithFileContext() throws Exception {
        Path directory = Files.createDirectory(temporaryDirectory.resolve("cancelled-batch"));
        Files.writeString(directory.resolve("first.gpx"), "<gpx><wpt lat=\"1\" lon=\"2\"/></gpx>");
        CancellationException cancellation = new CancellationException("stop import");

        CancellationException thrown = assertThrows(CancellationException.class, () -> LoadPoints.execute(
                new Parameters(directory, null, null, List.of(), List.of()),
                (progress, message) -> { throw cancellation; }));

        assertSame(cancellation, thrown);
        assertEquals(0, PointOfInterest.count());
    }

    /**
     * Uses extension states ahead of the configured fallback and ignores blank or unrelated nested states.
     *
     * @throws Exception if the fixture cannot be written or imported
     */
    @Test
    void extensionStatesOverrideFallbackAcrossNamespacesAndCandidates() throws Exception {
        Path input = writeGpx("regions.gpx", """
                <gpx xmlns:gpxx="http://www.garmin.com/xmlschemas/GpxExtensions/v3">
                  <wpt lat="1" lon="1">
                    <extensions><gpxx:WaypointExtension><gpxx:Address><gpxx:State> Québec </gpxx:State>
                    </gpxx:Address></gpxx:WaypointExtension></extensions>
                  </wpt>
                  <wpt lat="2" lon="2">
                    <extensions><WaypointExtension><Address><State>Nunavut</State></Address></WaypointExtension></extensions>
                  </wpt>
                  <wpt lat="3" lon="3">
                    <extensions>
                      <gpxx:WaypointExtension><gpxx:Address><gpxx:State>  </gpxx:State></gpxx:Address>
                      </gpxx:WaypointExtension>
                    </extensions>
                    <extensions><WaypointExtension><Address><State>Alaska</State></Address></WaypointExtension></extensions>
                    <Unrelated><WaypointExtension><Address><State>Ignored</State></Address></WaypointExtension></Unrelated>
                  </wpt>
                  <wpt lat="4" lon="4">
                    <extensions><WaypointExtension><Address><Other><State>Ignored</State></Other></Address>
                    </WaypointExtension></extensions>
                  </wpt>
                  <wpt lat="5" lon="5"/>
                </gpx>
                """);

        LoadPoints.execute(new Parameters(input, "Ontario", null, List.of(), List.of()),
                (progress, message) -> { });

        assertEquals(List.of("Québec", "Nunavut", "Alaska", "Ontario", "Ontario"),
                PointOfInterest.findAll().stream().map(Entry::region).toList());
    }

    /**
     * Leaves the region unset when neither an extension state nor a configured fallback is supplied.
     *
     * @throws Exception if the fixture cannot be written or imported
     */
    @Test
    void extensionStateIsUsedWithoutConfiguredFallback() throws Exception {
        Path input = writeGpx("region-without-fallback.gpx", """
                <gpx xmlns:gpxx="http://www.garmin.com/xmlschemas/GpxExtensions/v3">
                  <wpt lat="1" lon="1"><extensions><gpxx:WaypointExtension><gpxx:Address>
                    <gpxx:State>Oregon</gpxx:State>
                  </gpxx:Address></gpxx:WaypointExtension></extensions></wpt>
                  <wpt lat="2" lon="2"/>
                </gpx>
                """);

        LoadPoints.execute(new Parameters(input, null, null, List.of(), List.of()),
                (progress, message) -> { });

        List<Entry> entries = PointOfInterest.findAll();
        assertEquals("Oregon", entries.getFirst().region());
        assertNull(entries.getLast().region());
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