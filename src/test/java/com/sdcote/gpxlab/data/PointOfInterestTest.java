package com.sdcote.gpxlab.data;

import com.sdcote.gpxlab.data.PointOfInterest.ChangeEvent;
import com.sdcote.gpxlab.data.PointOfInterest.ChangeType;
import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.data.PointOfInterest.RepositoryException;
import com.sdcote.gpxlab.poi.BoundingBox;
import com.sdcote.gpxlab.poi.Poi;
import io.jenetics.jpx.GPX;
import io.jenetics.jpx.Link;
import io.jenetics.jpx.WayPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** Integration tests for the file-backed H2 POI repository. */
class PointOfInterestTest {
    @TempDir
    Path temporaryDirectory;

    /**
     * Configures a fresh database file for each test.
     */
    @BeforeEach
    void configureDatabase() {
        PointOfInterest.setDatabasePath(temporaryDirectory.resolve("poi-inventory"));
    }

    /**
     * Closes the connection pool so the temporary database can be removed after the test.
     */
    @AfterEach
    void closeDatabase() {
        PointOfInterest.shutdown();
    }

    /** Verifies generated IDs, duplicate-coordinate lookup, and coordinate-based acquisition upserts. */
    @Test
    void insertsGeneratedIdsAndUpsertsByCoordinates() {
        Entry first = PointOfInterest.insert(waypoint(43.1, -79.9, "Café 猫"));
        Entry duplicateCoordinates = PointOfInterest.insert(waypoint(43.1, -79.9, "Second record"));

        assertTrue(first.id() > 0);
        assertNotEquals(first.id(), duplicateCoordinates.id());
        assertEquals(2, PointOfInterest.find(43.1, -79.9).size());
        assertEquals(first.id(), PointOfInterest.find(first.id()).orElseThrow().id());
        WayPoint sparse = PointOfInterest.find(duplicateCoordinates.id()).orElseThrow().waypoint();
        assertTrue(sparse.getElevation().isEmpty());
        assertTrue(sparse.getTime().isEmpty());
        assertTrue(sparse.getLinks().isEmpty());
        assertTrue(sparse.getAgeOfGPSData().isEmpty());

        Entry replacement = PointOfInterest.upsert(new Poi("node", 42, 43.1, -79.9,
                Map.of("name", "Updated café", "description", "Source description")));

        assertEquals(first.id(), replacement.id());
        assertEquals(2, PointOfInterest.count());
        String storedName = PointOfInterest.find(first.id()).orElseThrow().waypoint().getName().orElseThrow();
        assertEquals("Updated café", storedName);
        assertEquals("Source description", replacement.waypoint().getDescription().orElseThrow());
        assertEquals(2, PointOfInterest.findAll().size());
        assertThrows(UnsupportedOperationException.class, () -> PointOfInterest.findAll().clear());
    }

    /**
     * Verifies inclusive bounding-box results, list ordering, count and delete behavior.
     */
    @Test
    void searchesListsCountsAndDeletes() {
        Entry southwest = PointOfInterest.insert(waypoint(1, 2, "southwest"));
        Entry northeast = PointOfInterest.insert(waypoint(3, 4, "northeast"));
        PointOfInterest.insert(waypoint(3.1, 4, "outside"));

        List<Entry> inside = PointOfInterest.findWithin(3, 2, 1, 4);
        assertEquals(List.of(southwest.id(), northeast.id()), inside.stream().map(Entry::id).toList());
        assertEquals(3, PointOfInterest.findAll().size());
        assertEquals(3, PointOfInterest.count());
        assertTrue(PointOfInterest.delete(northeast.id()));
        assertFalse(PointOfInterest.delete(northeast.id()));
        assertEquals(2, PointOfInterest.count());
        assertTrue(PointOfInterest.find(northeast.id()).isEmpty());
        assertEquals(1, PointOfInterest.find(1, 2).size());
        assertTrue(PointOfInterest.findWithin(new BoundingBox(-2, -2, -1, -1)).isEmpty());
    }

    /** Verifies lossless round-trip of all fields represented by the single-table schema. */
    @Test
    void roundTripsEveryWaypointField() {
        WayPoint waypoint = WayPoint.builder()
                .lat(45.5).lon(-73.6).ele(123.4).time(Instant.parse("2024-05-06T07:08:09.123Z"))
                .magvar(12.5).geoidheight(10.2).name("Observatory").cmt("comment").desc("description")
                .src("survey").addLink(Link.of("https://example.test/poi", "primary", "text/html"))
                .addLink(Link.of("https://example.test/map", "", "application/json"))
                .sym("Flag").type("landmark")
                .fix("3d").sat(6).hdop(0.7).vdop(0.8).pdop(0.9).ageofdgpsdata(Duration.ofMillis(1250))
                .dgpsid(123).build();

        Entry inserted = PointOfInterest.insert(waypoint);
        WayPoint restored = PointOfInterest.find(inserted.id()).orElseThrow().waypoint();

        assertEquals(waypoint.getLatitude(), restored.getLatitude());
        assertEquals(waypoint.getLongitude(), restored.getLongitude());
        assertEquals(waypoint.getElevation(), restored.getElevation());
        assertEquals(waypoint.getTime(), restored.getTime());
        assertEquals(waypoint.getMagneticVariation(), restored.getMagneticVariation());
        assertEquals(waypoint.getGeoidHeight(), restored.getGeoidHeight());
        assertEquals(waypoint.getName(), restored.getName());
        assertEquals(waypoint.getComment(), restored.getComment());
        assertEquals(waypoint.getDescription(), restored.getDescription());
        assertEquals(waypoint.getSource(), restored.getSource());
        assertEquals(waypoint.getLinks(), restored.getLinks());
        assertEquals(waypoint.getSymbol(), restored.getSymbol());
        assertEquals(waypoint.getType(), restored.getType());
        assertEquals(waypoint.getFix(), restored.getFix());
        assertEquals(waypoint.getSat(), restored.getSat());
        assertEquals(waypoint.getHdop(), restored.getHdop());
        assertEquals(waypoint.getVdop(), restored.getVdop());
        assertEquals(waypoint.getPdop(), restored.getPdop());
        assertEquals(waypoint.getAgeOfGPSData(), restored.getAgeOfGPSData());
        assertEquals(waypoint.getDGPSID(), restored.getDGPSID());
        assertTrue(restored.getExtensions().isEmpty());
    }

    /**
     * Verifies persistence after pool shutdown and isolates observer failures from committed changes.
     */
    @Test
    void reopensDatabaseAndNotifiesObserversAfterCommit() {
        List<ChangeEvent> events = new ArrayList<>();
        Consumer<ChangeEvent> observer = events::add;
        AtomicInteger failingObserverCalls = new AtomicInteger();
        Consumer<ChangeEvent> failingObserver = event -> {
            failingObserverCalls.incrementAndGet();
            throw new IllegalStateException("observer failure");
        };
        PointOfInterest.addObserver(observer);
        PointOfInterest.addObserver(observer);
        PointOfInterest.addObserver(failingObserver);
        Entry inserted = PointOfInterest.insert(waypoint(10, 20, "Persistent"));

        PointOfInterest.insert(waypoint(10, 20, "Duplicate coordinates"));
        PointOfInterest.shutdown();
        assertEquals("Persistent", PointOfInterest.find(inserted.id()).orElseThrow().waypoint()
                .getName().orElseThrow());
        assertTrue(PointOfInterest.update(inserted.id(), waypoint(10, 20, "Updated")).isPresent());
        assertTrue(PointOfInterest.delete(inserted.id()));
        PointOfInterest.removeObserver(failingObserver);
        PointOfInterest.removeObserver(observer);
        PointOfInterest.insert(waypoint(10, 20, "After observer removal"));

        assertEquals(List.of(ChangeType.UPSERT, ChangeType.UPSERT, ChangeType.UPDATE, ChangeType.DELETE),
                events.stream().map(ChangeEvent::type).toList());
        assertEquals(inserted.id(), events.get(3).entry().id());
        assertEquals(4, failingObserverCalls.get());
    }

    /**
     * Confirms a failed field update rolls back and preserves the previously committed waypoint.
     *
     * @throws Exception if the database constraint cannot be installed
     */
    @Test
    void rollsBackWaypointUpdateWhenAConstraintFails() throws Exception {
        Entry original = PointOfInterest.insert(waypoint(10, 20, "Kept"));
        String databaseUrl = "jdbc:h2:file:" + temporaryDirectory.resolve("poi-inventory").toAbsolutePath()
                + ";AUTO_SERVER=TRUE";
        try (var connection = DriverManager.getConnection(databaseUrl, "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE poi ADD CONSTRAINT reject_blocked_name "
                    + "CHECK (CAST(\"name\" AS VARCHAR) <> 'blocked')");
        }

        assertThrows(RepositoryException.class, () -> PointOfInterest.update(original.id(),
                waypoint(11, 21, "blocked")));

        WayPoint restored = PointOfInterest.find(original.id()).orElseThrow().waypoint();
        assertEquals(10, restored.getLatitude().doubleValue());
        assertEquals("Kept", restored.getName().orElseThrow());
        assertEquals(1, PointOfInterest.count());
    }

    /**
     * Checks argument validation and confirms missing records remain distinct from storage errors.
     */
    @Test
    void validatesArgumentsAndMissingRecords() {
        assertThrows(NullPointerException.class, () -> PointOfInterest.setDatabasePath(null));
        assertThrows(NullPointerException.class, () -> PointOfInterest.upsert(null));
        assertThrows(NullPointerException.class, () -> PointOfInterest.insert(null));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.find(-1));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.find(Double.NaN, 0));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.update(0, waypoint(0, 0, "bad ID")));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.delete(0));
        assertThrows(NullPointerException.class, () -> PointOfInterest.findWithin(null));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.findWithin(0, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.upsert(
                new Poi("node", 2, 1, 1, Map.of()), WayPoint.builder().lat(2).lon(2).build()));
        assertThrows(NullPointerException.class, () -> PointOfInterest.addObserver(null));
        assertThrows(NullPointerException.class, () -> PointOfInterest.removeObserver(null));
        assertTrue(PointOfInterest.find(999).isEmpty());
        assertFalse(PointOfInterest.delete(999));
        assertEquals(0, PointOfInterest.count());
    }

    /**
     * Verifies the final database contains only the requested GPX columns in its single POI table.
     *
     * @throws Exception if database metadata cannot be read
     */
    @Test
    void createsExactlyOneTableWithTheGpxWaypointColumns() throws Exception {
        assertEquals(0, PointOfInterest.count());
        Set<String> expected = Set.of("ID", "LATITUDE", "LONGITUDE", "ELEVATION", "TIME", "MAGVAR",
                "GEOIDHEIGHT", "NAME", "CMT", "DESC", "SRC", "LINK", "SYM", "TYPE", "FIX", "SAT",
                "HDOP", "VDOP", "PDOP", "AGEOFDGPSDATA", "DGPSID");
        Set<String> columns = new HashSet<>();
        Set<String> tables = new HashSet<>();
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             ResultSet columnRows = connection.getMetaData().getColumns(null, "PUBLIC", "POI", "%")) {
            while (columnRows.next()) columns.add(columnRows.getString("COLUMN_NAME").toUpperCase());
            try (ResultSet tableRows = connection.getMetaData().getTables(null, "PUBLIC", "%",
                    new String[]{"TABLE"})) {
                while (tableRows.next()) tables.add(tableRows.getString("TABLE_NAME"));
            }
        }

        assertEquals(expected, columns);
        assertEquals(Set.of("POI"), tables);
    }

    /** Verifies a northwest/southeast box can cross the antimeridian and includes both boundaries. */
    @Test
    void searchesAcrossTheAntimeridian() {
        Entry eastern = PointOfInterest.insert(waypoint(10, 170, "east"));
        Entry western = PointOfInterest.insert(waypoint(0, -170, "west"));
        PointOfInterest.insert(waypoint(5, 0, "outside"));

        assertEquals(List.of(eastern.id(), western.id()), PointOfInterest.findWithin(10, 170, 0, -170)
                .stream().map(Entry::id).toList());
    }

    /**
     * Migrates waypoint XML into the GPX columns and removes the old tag and unrelated tables.
     *
     * @throws Exception if the legacy database cannot be prepared or read
     */
    @Test
    void migratesLegacyRecordsAndDropsOtherTables() throws Exception {
        WayPoint legacyWaypoint = WayPoint.builder().lat(12.5).lon(-45.25).ele(78.9)
                .time(Instant.parse("2025-01-02T03:04:05Z")).name("Migrated waypoint")
                .cmt("legacy comment").ageofdgpsdata(Duration.ofSeconds(1)).build();
        String legacyXml = GPX.Writer.of(GPX.Writer.Indent.NONE, 17)
                .toString(GPX.builder().addWayPoint(legacyWaypoint).build())
                .replace("<ageofdgpsdata>1</ageofdgpsdata>", "<ageofdgpsdata>1.25</ageofdgpsdata>");
        assertTrue(legacyXml.contains("<ageofdgpsdata>1.25</ageofdgpsdata>"));

        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE poi (element_type VARCHAR(16) NOT NULL, osm_id BIGINT NOT NULL, "
                    + "latitude DOUBLE PRECISION NOT NULL, longitude DOUBLE PRECISION NOT NULL, "
                    + "waypoint_xml CLOB NOT NULL, PRIMARY KEY (element_type, osm_id))");
            statement.execute("CREATE INDEX idx_poi_coordinates ON poi(latitude, longitude)");
            statement.execute("CREATE TABLE poi_tag (tag_id BIGINT PRIMARY KEY, tag_key CLOB, tag_value CLOB)");
            statement.execute("CREATE TABLE unrelated_data (id INTEGER PRIMARY KEY)");
        }
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             var insert = connection.prepareStatement("INSERT INTO poi VALUES (?, ?, ?, ?, ?)")) {
            insert.setString(1, "node");
            insert.setLong(2, 19);
            insert.setDouble(3, legacyWaypoint.getLatitude().doubleValue());
            insert.setDouble(4, legacyWaypoint.getLongitude().doubleValue());
            insert.setString(5, legacyXml);
            insert.executeUpdate();
        }

        Entry migrated = PointOfInterest.findAll().getFirst();
        assertTrue(migrated.id() > 0);
        assertEquals("Migrated waypoint", migrated.waypoint().getName().orElseThrow());
        assertEquals(Duration.ofMillis(1250), migrated.waypoint().getAgeOfGPSData().orElseThrow());
        assertEquals(1, PointOfInterest.count());
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             ResultSet tables = connection.getMetaData().getTables(null, "PUBLIC", "%", new String[]{"TABLE"})) {
            List<String> names = new ArrayList<>();
            while (tables.next()) names.add(tables.getString("TABLE_NAME"));
            assertEquals(List.of("POI"), names);
        }
    }

    /**
     * Verifies failed legacy parsing leaves the original data available for a corrected retry.
     *
     * @throws Exception if the database cannot be repaired for the retry
     */
    @Test
    void retriesLegacyMigrationAfterMalformedWaypointXml() throws Exception {
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE poi (element_type VARCHAR(16) NOT NULL, osm_id BIGINT NOT NULL, "
                    + "latitude DOUBLE PRECISION NOT NULL, longitude DOUBLE PRECISION NOT NULL, "
                    + "waypoint_xml CLOB NOT NULL, PRIMARY KEY (element_type, osm_id))");
            statement.execute("INSERT INTO poi VALUES ('node', 20, 1, 2, 'not GPX XML')");
        }

        assertThrows(RepositoryException.class, PointOfInterest::count);

        String repairedXml = GPX.Writer.of(GPX.Writer.Indent.NONE, 17)
                .toString(GPX.builder().addWayPoint(waypoint(1, 2, "Retryable")).build());
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             var update = connection.prepareStatement("UPDATE poi_legacy SET waypoint_xml = ? WHERE osm_id = 20")) {
            update.setString(1, repairedXml);
            assertEquals(1, update.executeUpdate());
        }

        assertEquals("Retryable", PointOfInterest.findAll().getFirst().waypoint().getName().orElseThrow());
        assertEquals(1, PointOfInterest.count());
    }

    /**
     * Creates a waypoint using the supplied coordinates and name.
     *
     * @param latitude waypoint latitude
     * @param longitude waypoint longitude
     * @param name waypoint name
     * @return constructed GPX waypoint
     */
    private static WayPoint waypoint(double latitude, double longitude, String name) {
        return WayPoint.builder().lat(latitude).lon(longitude).name(name).build();
    }

    /**
     * Returns the file-backed H2 URL used by direct schema and migration assertions.
     *
     * @return database URL matching the configured test path
     */
    private String databaseUrl() {
        return "jdbc:h2:file:" + temporaryDirectory.resolve("poi-inventory").toAbsolutePath() + ";AUTO_SERVER=TRUE";
    }
}