package com.sdcote.gpxlab.data;

import com.sdcote.gpxlab.data.PointOfInterest.ChangeEvent;
import com.sdcote.gpxlab.data.PointOfInterest.ChangeType;
import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.data.PointOfInterest.CollectionInfo;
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
import java.sql.Statement;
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
        PointOfInterest.setDatabasePath(temporaryDirectory.resolve("poi-inventory"), false);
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
        PointOfInterest.setDatabasePath(temporaryDirectory.resolve("poi-inventory"));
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
     * Adds the region column to an existing repository while preserving previously stored waypoints.
     *
     * @throws Exception if the simulated older schema cannot be prepared
     */
    @Test
    void upgradesDatabaseMissingRegionColumn() throws Exception {
        Entry existing = PointOfInterest.insert(waypoint(43.1, -79.9, "Existing"), "Old region");
        PointOfInterest.shutdown();
        String databasePath = temporaryDirectory.resolve("poi-inventory").toAbsolutePath().normalize().toString();
        try (Connection connection = DriverManager.getConnection("jdbc:h2:file:" + databasePath, "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE poi DROP COLUMN \"region\"");
        }

        Entry migrated = PointOfInterest.find(existing.id()).orElseThrow();
        Entry inserted = PointOfInterest.insert(waypoint(44.2, -78.8, "New"), "New region");

        assertNull(migrated.region());
        assertEquals("Existing", migrated.waypoint().getName().orElseThrow());
        assertEquals("New region", inserted.region());
        assertEquals(2, PointOfInterest.count());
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

    /** Verifies retained waypoint fields round-trip and removed GPX fields are not persisted. */
    @Test
    void roundTripsSupportedFieldsAndDropsUnsupportedGpxFields() {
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
        assertEquals(waypoint.getName(), restored.getName());
        assertEquals(waypoint.getComment(), restored.getComment());
        assertEquals(waypoint.getDescription(), restored.getDescription());
        assertEquals(waypoint.getSource(), restored.getSource());
        assertEquals(waypoint.getSymbol(), restored.getSymbol());
        assertTrue(restored.getTime().isEmpty());
        assertTrue(restored.getMagneticVariation().isEmpty());
        assertTrue(restored.getGeoidHeight().isEmpty());
        assertTrue(restored.getLinks().isEmpty());
        assertTrue(restored.getType().isEmpty());
        assertTrue(restored.getFix().isEmpty());
        assertTrue(restored.getSat().isEmpty());
        assertTrue(restored.getHdop().isEmpty());
        assertTrue(restored.getVdop().isEmpty());
        assertTrue(restored.getPdop().isEmpty());
        assertTrue(restored.getAgeOfGPSData().isEmpty());
        assertTrue(restored.getDGPSID().isEmpty());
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
        String databaseUrl = "jdbc:h2:file:" + temporaryDirectory.resolve("poi-inventory").toAbsolutePath();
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

    /** Verifies symbol discovery removes missing and duplicate values, preserves case, and reflects updates. */
    @Test
    void listsDistinctSymbolsInSortedOrderAndTracksUpdates() {
        assertTrue(PointOfInterest.findSymbols().isEmpty());
        Entry first = PointOfInterest.insert(WayPoint.builder().lat(11).lon(12).sym("Hiking").build());
        PointOfInterest.insert(WayPoint.builder().lat(13).lon(14).sym("Campground").build());
        PointOfInterest.insert(WayPoint.builder().lat(15).lon(16).sym("Hiking").build());
        PointOfInterest.insert(waypoint(17, 18, "No symbol"));
        PointOfInterest.insert(WayPoint.builder().lat(19).lon(20).sym("hiking").build());

        assertEquals(List.of("Campground", "Hiking", "hiking"), PointOfInterest.findSymbols());
        assertThrows(UnsupportedOperationException.class, () -> PointOfInterest.findSymbols().clear());

        PointOfInterest.updateSymbol(first.id(), "Water Source");
        assertEquals(List.of("Campground", "Hiking", "Water Source", "hiking"), PointOfInterest.findSymbols());
        PointOfInterest.updateSymbol(first.id(), null);
        assertEquals(List.of("Campground", "Hiking", "hiking"), PointOfInterest.findSymbols());
    }

    /** Verifies exact bulk symbol moves preserve POI data and notify observers after commit. */
    @Test
    void movesExactSymbolAcrossPointsAndNotifiesAfterCommit() throws Exception {
        String sourceSymbol = "  [A]*?  ";
        String destinationSymbol = "Destination";
        Entry first = PointOfInterest.insert(WayPoint.builder().lat(11).lon(12).ele(14).name("First")
                .cmt("First comment").desc("First description").src("Survey").sym(sourceSymbol).build(), "North");
        Entry second = PointOfInterest.insert(WayPoint.builder().lat(13).lon(14).name("Second")
                .sym(sourceSymbol).build(), "South");
        Entry caseVariant = PointOfInterest.insert(WayPoint.builder().lat(15).lon(16).sym("  [a]*?  ").build());
        Entry whitespaceVariant = PointOfInterest.insert(WayPoint.builder().lat(17).lon(18).sym("[A]*?").build());
        Entry destination = PointOfInterest.insert(WayPoint.builder().lat(19).lon(20).sym(destinationSymbol).build());
        PointOfInterest.addTag(first.id(), "kept tag");
        PointOfInterest.createCollection("Kept category", null);
        PointOfInterest.addToCollection(first.id(), "Kept category");
        Entry firstBefore = PointOfInterest.find(first.id()).orElseThrow();
        Entry secondBefore = PointOfInterest.find(second.id()).orElseThrow();
        Instant destinationModifiedAt = PointOfInterest.find(destination.id()).orElseThrow().modifiedAt();
        List<ChangeEvent> events = new ArrayList<>();
        List<String> observedSymbols = new ArrayList<>();
        Consumer<ChangeEvent> observer = event -> {
            events.add(event);
            observedSymbols.add(PointOfInterest.find(event.entry().id()).orElseThrow()
                    .waypoint().getSymbol().orElseThrow());
        };
        PointOfInterest.addObserver(observer);
        try {
            Thread.sleep(10);
            assertEquals(2, PointOfInterest.moveSymbol(sourceSymbol, destinationSymbol));
        } finally {
            PointOfInterest.removeObserver(observer);
        }

        Entry firstAfter = PointOfInterest.find(first.id()).orElseThrow();
        Entry secondAfter = PointOfInterest.find(second.id()).orElseThrow();
        assertEquals(firstBefore.waypoint().toBuilder().sym(destinationSymbol).build(), firstAfter.waypoint());
        assertEquals(secondBefore.waypoint().toBuilder().sym(destinationSymbol).build(), secondAfter.waypoint());
        assertEquals(firstBefore.createdAt(), firstAfter.createdAt());
        assertEquals(secondBefore.createdAt(), secondAfter.createdAt());
        assertEquals(firstBefore.region(), firstAfter.region());
        assertEquals(secondBefore.region(), secondAfter.region());
        assertTrue(firstAfter.modifiedAt().isAfter(firstBefore.modifiedAt()));
        assertTrue(secondAfter.modifiedAt().isAfter(secondBefore.modifiedAt()));
        assertEquals(List.of("kept tag"), PointOfInterest.tagsFor(first.id()));
        assertEquals(List.of("Kept category"), PointOfInterest.collectionsFor(first.id()).stream()
                .map(CollectionInfo::name).toList());
        assertEquals("  [a]*?  ", PointOfInterest.find(caseVariant.id()).orElseThrow().waypoint()
                .getSymbol().orElseThrow());
        assertEquals("[A]*?", PointOfInterest.find(whitespaceVariant.id()).orElseThrow().waypoint()
                .getSymbol().orElseThrow());
        assertEquals(destinationModifiedAt, PointOfInterest.find(destination.id()).orElseThrow().modifiedAt());
        assertEquals(List.of(first.id(), second.id()), events.stream().map(event -> event.entry().id()).toList());
        assertTrue(events.stream().allMatch(event -> event.type() == ChangeType.UPDATE
                && destinationSymbol.equals(event.entry().waypoint().getSymbol().orElseThrow())));
        assertEquals(List.of("  [a]*?  ", destinationSymbol, "[A]*?"), PointOfInterest.findSymbols());
        assertEquals(List.of(destinationSymbol, destinationSymbol), observedSymbols);
    }

    /** Verifies missing destinations are rejected and moving a symbol to itself emits no changes. */
    @Test
    void rejectsMissingSymbolDestinationAndTreatsSameSymbolAsNoOp() {
        String symbol = "Current";
        Entry point = PointOfInterest.insert(WayPoint.builder().lat(21).lon(22).sym(symbol).build());
        Instant modifiedAt = PointOfInterest.find(point.id()).orElseThrow().modifiedAt();
        List<ChangeEvent> events = new ArrayList<>();
        Consumer<ChangeEvent> observer = events::add;
        PointOfInterest.addObserver(observer);
        try {
            assertEquals(0, PointOfInterest.moveSymbol(symbol, symbol));
            assertThrows(IllegalArgumentException.class, () -> PointOfInterest.moveSymbol(symbol, "Missing"));
            assertThrows(NullPointerException.class, () -> PointOfInterest.moveSymbol(null, symbol));
            assertThrows(NullPointerException.class, () -> PointOfInterest.moveSymbol(symbol, null));
        } finally {
            PointOfInterest.removeObserver(observer);
        }

        Entry unchanged = PointOfInterest.find(point.id()).orElseThrow();
        assertEquals(symbol, unchanged.waypoint().getSymbol().orElseThrow());
        assertEquals(modifiedAt, unchanged.modifiedAt());
        assertTrue(events.isEmpty());
    }

    /**
     * Verifies POI metadata and relationship tables are present in the initialized schema.
     *
     * @throws Exception if database metadata cannot be read
     */
    @Test
    void createsPoiAndRelationshipTablesWithMetadataColumns() throws Exception {
        assertEquals(0, PointOfInterest.count());
        Set<String> expected = Set.of("ID", "LATITUDE", "LONGITUDE", "ELEVATION", "NAME", "COMMENT",
                "DESCRIPTION", "SOURCE", "SYMBOL", "REGION", "CREATED_AT", "MODIFIED_AT");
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
        assertTrue(tables.containsAll(Set.of("POI", "POI_REPOSITORY_COLLECTIONS", "POI_REPOSITORY_TAGS",
                "POI_REPOSITORY_COLLECTION_MEMBERSHIP", "POI_REPOSITORY_TAG_MEMBERSHIP")));
    }

    /**
     * Renames the prior waypoint columns and drops obsolete ones without changing POI or relationship data.
     *
     * @throws Exception if the simulated prior schema cannot be prepared or inspected
     */
    @Test
    void migratesWaypointColumnsAndPreservesExistingData() throws Exception {
        WayPoint waypoint = WayPoint.builder().lat(42.4).lon(-71.2).ele(18.5).name("Migration waypoint")
                .cmt("Old comment").desc("Old description").src("Old source").sym("Old symbol").build();
        Entry inserted = PointOfInterest.insert(waypoint, "Saved region");
        PointOfInterest.createCollection("Migration collection", "Keep this collection");
        PointOfInterest.addToCollection(inserted.id(), "Migration collection");
        PointOfInterest.addTag(inserted.id(), "migration-tag");
        Entry beforeMigration = PointOfInterest.find(inserted.id()).orElseThrow();
        PointOfInterest.shutdown();

        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE poi RENAME COLUMN \"comment\" TO \"cmt\"");
            statement.execute("ALTER TABLE poi RENAME COLUMN \"description\" TO \"desc\"");
            statement.execute("ALTER TABLE poi RENAME COLUMN \"source\" TO \"src\"");
            statement.execute("ALTER TABLE poi RENAME COLUMN \"symbol\" TO \"sym\"");
            statement.execute("ALTER TABLE poi ADD COLUMN \"time\" TIMESTAMP WITH TIME ZONE");
            statement.execute("ALTER TABLE poi ADD COLUMN \"magvar\" DOUBLE PRECISION");
            statement.execute("ALTER TABLE poi ADD COLUMN \"geoidheight\" DOUBLE PRECISION");
            statement.execute("ALTER TABLE poi ADD COLUMN \"link\" CLOB");
            statement.execute("ALTER TABLE poi ADD COLUMN \"type\" CLOB");
            statement.execute("ALTER TABLE poi ADD COLUMN \"fix\" VARCHAR(16)");
            statement.execute("ALTER TABLE poi ADD COLUMN \"sat\" INTEGER");
            statement.execute("ALTER TABLE poi ADD COLUMN \"hdop\" DOUBLE PRECISION");
            statement.execute("ALTER TABLE poi ADD COLUMN \"vdop\" DOUBLE PRECISION");
            statement.execute("ALTER TABLE poi ADD COLUMN \"pdop\" DOUBLE PRECISION");
            statement.execute("ALTER TABLE poi ADD COLUMN \"ageofdgpsdata\" DECIMAL(30, 9)");
            statement.execute("ALTER TABLE poi ADD COLUMN \"dgpsid\" INTEGER");
            try (var update = connection.prepareStatement("UPDATE poi SET \"cmt\" = ?, \"desc\" = ?, "
                    + "\"src\" = ?, \"sym\" = ?, \"time\" = CURRENT_TIMESTAMP, \"magvar\" = 1.5, "
                    + "\"geoidheight\" = 2.5, \"link\" = 'obsolete', \"type\" = 'obsolete', "
                    + "\"fix\" = '3d', \"sat\" = 4, \"hdop\" = 0.1, \"vdop\" = 0.2, "
                    + "\"pdop\" = 0.3, \"ageofdgpsdata\" = 1.25, \"dgpsid\" = 12 WHERE \"id\" = ?")) {
                update.setString(1, "Comment with café and 猫");
                update.setString(2, "");
                update.setNull(3, java.sql.Types.CLOB);
                update.setString(4, "Symbol 🏕");
                update.setLong(5, inserted.id());
                assertEquals(1, update.executeUpdate());
            }
        }

        Entry migrated = PointOfInterest.find(inserted.id()).orElseThrow();
        assertEquals(inserted.id(), migrated.id());
        assertEquals("Comment with café and 猫", migrated.waypoint().getComment().orElseThrow());
        assertEquals("", migrated.waypoint().getDescription().orElseThrow());
        assertTrue(migrated.waypoint().getSource().isEmpty());
        assertEquals("Symbol 🏕", migrated.waypoint().getSymbol().orElseThrow());
        assertEquals(beforeMigration.createdAt(), migrated.createdAt());
        assertEquals(beforeMigration.modifiedAt(), migrated.modifiedAt());
        assertEquals("Saved region", migrated.region());
        assertEquals(List.of("Migration collection"), PointOfInterest.collectionsFor(inserted.id()).stream()
                .map(CollectionInfo::name).toList());
        assertEquals(List.of("migration-tag"), PointOfInterest.tagsFor(inserted.id()));

        Set<String> columns = new HashSet<>();
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             ResultSet columnRows = connection.getMetaData().getColumns(null, "PUBLIC", "POI", "%")) {
            while (columnRows.next()) columns.add(columnRows.getString("COLUMN_NAME").toUpperCase());
        }
        assertEquals(Set.of("ID", "LATITUDE", "LONGITUDE", "ELEVATION", "NAME", "COMMENT", "DESCRIPTION",
                "SOURCE", "SYMBOL", "REGION", "CREATED_AT", "MODIFIED_AT"), columns);

        PointOfInterest.shutdown();
        Entry reopened = PointOfInterest.find(inserted.id()).orElseThrow();
        assertEquals("Comment with café and 猫", reopened.waypoint().getComment().orElseThrow());
        assertEquals(List.of("migration-tag"), PointOfInterest.tagsFor(inserted.id()));
    }

    /** Verifies initialization safely resumes after some renames and column drops have committed. */
    @Test
    void resumesPartiallyAppliedColumnMigration() throws Exception {
        Entry inserted = PointOfInterest.insert(WayPoint.builder().lat(10).lon(20).name("Partial")
                .cmt("Keep comment").desc("Keep description").src("Keep source").sym("Keep symbol").build());
        PointOfInterest.shutdown();
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE poi RENAME COLUMN \"comment\" TO \"cmt\"");
            statement.execute("ALTER TABLE poi RENAME COLUMN \"source\" TO \"src\"");
            statement.execute("ALTER TABLE poi ADD COLUMN \"time\" TIMESTAMP WITH TIME ZONE");
            statement.execute("ALTER TABLE poi DROP COLUMN \"time\"");
        }

        Entry resumed = PointOfInterest.find(inserted.id()).orElseThrow();
        assertEquals("Keep comment", resumed.waypoint().getComment().orElseThrow());
        assertEquals("Keep description", resumed.waypoint().getDescription().orElseThrow());
        assertEquals("Keep source", resumed.waypoint().getSource().orElseThrow());
        assertEquals("Keep symbol", resumed.waypoint().getSymbol().orElseThrow());
    }

    /** Verifies conflicting old and new names are rejected before migration DDL changes the table. */
    @Test
    void rejectsConflictingColumnNamesWithoutChangingSchema() throws Exception {
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE poi (\"id\" BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY, "
                    + "\"latitude\" DOUBLE PRECISION NOT NULL, \"longitude\" DOUBLE PRECISION NOT NULL, "
                    + "\"cmt\" CLOB, \"comment\" CLOB, \"time\" TIMESTAMP WITH TIME ZONE)");
            statement.execute("INSERT INTO poi (\"latitude\", \"longitude\", \"cmt\", \"comment\") "
                    + "VALUES (1, 2, 'old', 'new')");
        }

        assertThrows(RepositoryException.class, PointOfInterest::findAll);

        Set<String> columns = new HashSet<>();
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             ResultSet columnRows = connection.getMetaData().getColumns(null, "PUBLIC", "POI", "%")) {
            while (columnRows.next()) columns.add(columnRows.getString("COLUMN_NAME").toUpperCase());
        }
        assertTrue(columns.containsAll(Set.of("CMT", "COMMENT", "TIME")));
        assertFalse(columns.contains("REGION"));
    }

    /** Verifies metadata, all-of filtering, relationship lifecycle and modification timestamps. */
    @Test
    void managesCollectionsTagsSymbolsAndTimestamps() throws Exception {
        WayPoint waypoint = WayPoint.builder().lat(41.2).lon(-82.4).name("Fishing access")
                .desc("Quiet bank access").src("Personal survey").sym("Fishing Area").build();
        Entry personal = PointOfInterest.insert(waypoint);
        Entry other = PointOfInterest.insert(waypoint(42, -81, "Other access"));
        assertEquals("Personal survey", personal.waypoint().getSource().orElseThrow());
        assertEquals("Fishing Area", personal.waypoint().getSymbol().orElseThrow());
        assertNotNull(personal.createdAt());
        assertEquals(personal.createdAt(), personal.modifiedAt());

        CollectionInfo fishing = PointOfInterest.createCollection("Fishing", "My personal fishing spots");
        assertEquals("My personal fishing spots", fishing.description());
        assertEquals(fishing, PointOfInterest.findCollections().getFirst());
        assertTrue(PointOfInterest.updateCollection("Fishing", "Fishing", "Curated Ohio spots").isPresent());
        List<ChangeEvent> relationshipChanges = new ArrayList<>();
        Consumer<ChangeEvent> observer = relationshipChanges::add;
        PointOfInterest.addObserver(observer);
        try {
            PointOfInterest.addToCollection(personal.id(), "Fishing");
            PointOfInterest.addToCollection(personal.id(), "Fishing");
            PointOfInterest.addToCollection(other.id(), "Fishing");
            PointOfInterest.addTag(personal.id(), "Personal");
            PointOfInterest.addTag(personal.id(), "Personal");
            PointOfInterest.addTag(personal.id(), "Ohio");
            PointOfInterest.addTag(personal.id(), "Fly");
            PointOfInterest.addTag(other.id(), "Ohio");

            assertEquals(List.of("Fishing"), PointOfInterest.collectionsFor(personal.id()).stream()
                    .map(CollectionInfo::name).toList());
            assertEquals(List.of("Fly", "Ohio", "Personal"), PointOfInterest.tagsFor(personal.id()));
            assertEquals(List.of(personal.id()), PointOfInterest.findByTagsAndCollections(
                    List.of("Personal", "Ohio", "Fly"), List.of("Fishing")).stream().map(Entry::id).toList());
            assertEquals(List.of(personal.id(), other.id()), PointOfInterest.findByTags(List.of("Ohio"))
                    .stream().map(Entry::id).toList());
            assertEquals(2, PointOfInterest.findByCollections(List.of("Fishing")).size());
            assertEquals(2, PointOfInterest.findByTagsAndCollections(List.of(), List.of()).size());
            assertTrue(PointOfInterest.findByTags(List.of("Personal", "missing")).isEmpty());
            assertTrue(PointOfInterest.findByTags(List.of("personal")).isEmpty());
            assertThrows(IllegalArgumentException.class, () -> PointOfInterest.findByTags(List.of(" ")));

            Thread.sleep(10);
            Entry symbolUpdated = PointOfInterest.updateSymbol(personal.id(), "Campground").orElseThrow();
            assertEquals("Campground", symbolUpdated.waypoint().getSymbol().orElseThrow());
            assertEquals(personal.createdAt(), symbolUpdated.createdAt());
            assertTrue(symbolUpdated.modifiedAt().isAfter(personal.modifiedAt()));
            assertTrue(PointOfInterest.removeTag(personal.id(), "Fly"));
            assertFalse(PointOfInterest.removeTag(personal.id(), "Fly"));
            assertTrue(PointOfInterest.deleteCollection("Fishing"));
            assertTrue(PointOfInterest.collectionsFor(personal.id()).isEmpty());
            assertFalse(PointOfInterest.deleteCollection("Fishing"));
        } finally {
            PointOfInterest.removeObserver(observer);
        }
        assertEquals(10, relationshipChanges.size());
        assertTrue(relationshipChanges.stream().allMatch(event -> event.type() == ChangeType.UPDATE));
    }

    /** Verifies standalone tag creation, case-insensitive uniqueness, and wildcard rejection on assignment. */
    @Test
    void managesStandaloneTagCatalogAndRejectsWildcards() throws Exception {
        Entry point = PointOfInterest.insert(waypoint(1, 2, "Tag catalog point"));

        assertTrue(PointOfInterest.createTag("BoatRamp"));
        assertFalse(PointOfInterest.createTag("boatramp"));
        assertEquals(List.of("BoatRamp"), PointOfInterest.findTags());
        assertTrue(PointOfInterest.tagsFor(point.id()).isEmpty());
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO poi_repository_tags (name) VALUES ('boatramp')");
        }
        assertFalse(PointOfInterest.createTag("BOATRAMP"));
        assertEquals(Set.of("BoatRamp", "boatramp"), Set.copyOf(PointOfInterest.findTags()));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.createTag("illegal*tag"));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.createTag("illegal?tag"));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.addTag(point.id(), "illegal*tag"));
        assertThrows(IllegalArgumentException.class,
                () -> PointOfInterest.replaceTags(point.id(), List.of("illegal?tag")));
        assertThrows(IllegalArgumentException.class,
                () -> PointOfInterest.changeTags(List.of(point.id()), List.of("illegal*tag"), List.of()));
        assertEquals(Set.of("BoatRamp", "boatramp"), Set.copyOf(PointOfInterest.findTags()));
        assertTrue(PointOfInterest.tagsFor(point.id()).isEmpty());

        assertEquals(1, PointOfInterest.deleteTags(List.of("BoatRamp", "missing")));
        assertEquals(List.of("boatramp"), PointOfInterest.findTags());
        assertEquals(1, PointOfInterest.deleteTags(List.of("boatramp")));
        assertTrue(PointOfInterest.findTags().isEmpty());
        assertEquals(0, PointOfInterest.deleteTags(List.of("BoatRamp")));
    }

    /** Verifies renaming merges case-insensitive catalog variants and consolidates POI memberships. */
    @Test
    void renamesTagByMergingCaseInsensitiveMatchesAndNotifiesAffectedPoints() throws Exception {
        Entry sourceOnly = PointOfInterest.insert(waypoint(1, 2, "Source only"));
        Entry overlap = PointOfInterest.insert(waypoint(3, 4, "Both tags"));
        Entry destinationOnly = PointOfInterest.insert(waypoint(5, 6, "Destination only"));
        PointOfInterest.createTag("Bkpng");
        PointOfInterest.createTag("backpacking");
        PointOfInterest.addTag(sourceOnly.id(), "Bkpng");
        PointOfInterest.addTag(overlap.id(), "Bkpng");
        PointOfInterest.addTag(overlap.id(), "backpacking");
        PointOfInterest.addTag(destinationOnly.id(), "backpacking");
        long legacyDuplicateId;
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             var statement = connection.prepareStatement(
                     "INSERT INTO poi_repository_tags (name) VALUES (?)", Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, "BACKPACKING");
            statement.executeUpdate();
            try (var result = statement.getGeneratedKeys()) {
                assertTrue(result.next());
                legacyDuplicateId = result.getLong(1);
            }
            try (var membership = connection.prepareStatement(
                    "INSERT INTO poi_repository_tag_membership (poi_id, tag_id) VALUES (?, ?)")) {
                membership.setLong(1, destinationOnly.id());
                membership.setLong(2, legacyDuplicateId);
                membership.executeUpdate();
            }
        }

        List<ChangeEvent> events = new ArrayList<>();
        List<List<String>> observedTags = new ArrayList<>();
        Consumer<ChangeEvent> observer = event -> {
            events.add(event);
            observedTags.add(PointOfInterest.tagsFor(event.entry().id()));
        };
        PointOfInterest.addObserver(observer);
        try {
            Instant sourceBefore = PointOfInterest.find(sourceOnly.id()).orElseThrow().modifiedAt();
            Instant overlapBefore = PointOfInterest.find(overlap.id()).orElseThrow().modifiedAt();
            Instant destinationBefore = PointOfInterest.find(destinationOnly.id()).orElseThrow().modifiedAt();
            Thread.sleep(10);

            assertTrue(PointOfInterest.renameTag("Bkpng", "Backpacking"));

            assertEquals(List.of("backpacking"), PointOfInterest.findTags());
            assertEquals(List.of("backpacking"), PointOfInterest.tagsFor(sourceOnly.id()));
            assertEquals(List.of("backpacking"), PointOfInterest.tagsFor(overlap.id()));
            assertEquals(List.of("backpacking"), PointOfInterest.tagsFor(destinationOnly.id()));
            assertEquals(List.of(sourceOnly.id(), overlap.id(), destinationOnly.id()),
                    events.stream().map(event -> event.entry().id()).toList());
            assertEquals(List.of(List.of("backpacking"), List.of("backpacking"), List.of("backpacking")), observedTags);
            assertTrue(PointOfInterest.find(sourceOnly.id()).orElseThrow().modifiedAt().isAfter(sourceBefore));
            assertTrue(PointOfInterest.find(overlap.id()).orElseThrow().modifiedAt().isAfter(overlapBefore));
            assertTrue(PointOfInterest.find(destinationOnly.id()).orElseThrow().modifiedAt().isAfter(destinationBefore));
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    /** Verifies case-only renames update the canonical spelling and invalid or missing names do not mutate data. */
    @Test
    void renamesTagCaseOnlyAndRejectsInvalidOrMissingNames() {
        Entry point = PointOfInterest.insert(waypoint(1, 2, "Case-only rename"));
        PointOfInterest.addTag(point.id(), "hiking");

        assertTrue(PointOfInterest.renameTag("hiking", "Hiking"));
        assertEquals(List.of("Hiking"), PointOfInterest.findTags());
        assertEquals(List.of("Hiking"), PointOfInterest.tagsFor(point.id()));
        assertTrue(PointOfInterest.renameTag("Hiking", "trail hiking"));
        assertEquals(List.of("trail hiking"), PointOfInterest.findTags());
        assertEquals(List.of("trail hiking"), PointOfInterest.tagsFor(point.id()));
        assertFalse(PointOfInterest.renameTag("missing", "new"));
        assertThrows(NullPointerException.class, () -> PointOfInterest.renameTag(null, "new"));
        assertThrows(NullPointerException.class, () -> PointOfInterest.renameTag("trail hiking", null));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.renameTag("trail hiking", " "));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.renameTag("trail hiking", "illegal*tag"));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.renameTag("trail hiking", "x".repeat(513)));
        assertEquals(List.of("trail hiking"), PointOfInterest.findTags());
    }

    /** Verifies renaming to the current spelling retains that row while removing legacy case variants. */
    @Test
    void sameNameRenameConsolidatesCaseVariantCatalogEntry() throws Exception {
        PointOfInterest.createTag("Tag");
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO poi_repository_tags (name) VALUES ('TAG')");
        }

        assertTrue(PointOfInterest.renameTag("Tag", "Tag"));

        assertEquals(List.of("Tag"), PointOfInterest.findTags());
    }

    /** Verifies a failed tag merge rolls back membership writes and does not notify observers. */
    @Test
    void tagRenameRollsBackOnMembershipFailure() throws Exception {
        Entry point = PointOfInterest.insert(waypoint(1, 2, "Rollback rename"));
        PointOfInterest.addTag(point.id(), "old");
        PointOfInterest.createTag("existing");
        long destinationTagId;
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             var statement = connection.prepareStatement(
                     "SELECT tag_id FROM poi_repository_tags WHERE name = ?")) {
            statement.setString(1, "existing");
            try (var result = statement.executeQuery()) {
                assertTrue(result.next());
                destinationTagId = result.getLong(1);
            }
        }
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE poi_repository_tag_membership ADD CONSTRAINT reject_rename_target "
                    + "CHECK (tag_id <> " + destinationTagId + ")");
        }
        List<ChangeEvent> events = new ArrayList<>();
        Consumer<ChangeEvent> observer = events::add;
        PointOfInterest.addObserver(observer);
        try {
            assertThrows(RepositoryException.class, () -> PointOfInterest.renameTag("old", "existing"));
            assertEquals(List.of("existing", "old"), PointOfInterest.findTags());
            assertEquals(List.of("old"), PointOfInterest.tagsFor(point.id()));
            assertTrue(events.isEmpty());
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    /**
     * Verifies category catalog uniqueness, wildcard rejection, and case-insensitive assignment canonicalization.
     *
     * @throws Exception if a legacy wildcard category cannot be prepared
     */
    @Test
    void managesCategoryCatalogAndCanonicalAssignments() throws Exception {
        Entry added = PointOfInterest.insert(waypoint(1, 2, "Category add"));
        Entry updated = PointOfInterest.insert(waypoint(3, 4, "Category update"));

        assertTrue(PointOfInterest.createCategory("BoatRamp"));
        assertFalse(PointOfInterest.createCategory("boatramp"));
        assertThrows(RepositoryException.class, () -> PointOfInterest.createCollection("BOATRAMP", null));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.createCategory("illegal*category"));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.createCollection("illegal?category", null));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.addToCollection(added.id(), "bad*name"));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.update(updated.id(),
                waypoint(3, 4, "Category update"), null, List.of(), List.of("bad?name")));

        PointOfInterest.addToCollection(added.id(), "boatramp");
        PointOfInterest.update(updated.id(), waypoint(3, 4, "Category update"), null, List.of(),
                List.of("BOATRAMP", "boatramp"));
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO poi_repository_collections (name) VALUES ('legacy*category')");
        }
        assertEquals(1, PointOfInterest.deleteCategories(List.of("legacy*category")));

        assertEquals(List.of("BoatRamp"), PointOfInterest.findCategories().stream()
                .map(CollectionInfo::name).toList());
        assertEquals(List.of("BoatRamp"), PointOfInterest.collectionsFor(added.id()).stream()
                .map(CollectionInfo::name).toList());
        assertEquals(List.of("BoatRamp"), PointOfInterest.collectionsFor(updated.id()).stream()
                .map(CollectionInfo::name).toList());
    }

    /** Verifies ordinary category renames and case-insensitive merges preserve names, descriptions and memberships. */
    @Test
    void renamesAndMergesCategoriesAndNotifiesAffectedPoints() throws Exception {
        Entry sourceOnly = PointOfInterest.insert(waypoint(1, 2, "Category source"));
        Entry overlap = PointOfInterest.insert(waypoint(3, 4, "Category overlap"));
        Entry destinationOnly = PointOfInterest.insert(waypoint(5, 6, "Category destination"));
        PointOfInterest.createCollection("Bkpng", "Source description");
        PointOfInterest.createCollection("backpacking", "Destination description");
        PointOfInterest.addToCollection(sourceOnly.id(), "Bkpng");
        PointOfInterest.addToCollection(overlap.id(), "Bkpng");
        PointOfInterest.addToCollection(overlap.id(), "backpacking");
        PointOfInterest.addToCollection(destinationOnly.id(), "backpacking");
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO poi_repository_collections (name, description) "
                    + "VALUES ('BACKPACKING', 'Legacy description')");
            statement.execute("INSERT INTO poi_repository_collection_membership (poi_id, collection_id) "
                    + "SELECT " + destinationOnly.id() + ", collection_id "
                    + "FROM poi_repository_collections WHERE name = 'BACKPACKING'");
        }

        List<ChangeEvent> events = new ArrayList<>();
        List<List<String>> observedCategories = new ArrayList<>();
        Consumer<ChangeEvent> observer = event -> {
            events.add(event);
            observedCategories.add(PointOfInterest.collectionsFor(event.entry().id()).stream()
                    .map(CollectionInfo::name).toList());
        };
        PointOfInterest.addObserver(observer);
        try {
            Instant sourceBefore = PointOfInterest.find(sourceOnly.id()).orElseThrow().modifiedAt();
            Instant overlapBefore = PointOfInterest.find(overlap.id()).orElseThrow().modifiedAt();
            Instant destinationBefore = PointOfInterest.find(destinationOnly.id()).orElseThrow().modifiedAt();
            Thread.sleep(10);

            assertTrue(PointOfInterest.renameCategory("Bkpng", "Backpacking"));

            assertEquals(List.of("backpacking"), PointOfInterest.findCategories().stream()
                    .map(CollectionInfo::name).toList());
            assertEquals("Destination description", PointOfInterest.findCategories().getFirst().description());
            assertEquals(List.of("backpacking"), PointOfInterest.collectionsFor(sourceOnly.id()).stream()
                    .map(CollectionInfo::name).toList());
            assertEquals(List.of("backpacking"), PointOfInterest.collectionsFor(overlap.id()).stream()
                    .map(CollectionInfo::name).toList());
            assertEquals(List.of("backpacking"), PointOfInterest.collectionsFor(destinationOnly.id()).stream()
                    .map(CollectionInfo::name).toList());
            assertEquals(List.of(sourceOnly.id(), overlap.id(), destinationOnly.id()),
                    events.stream().map(event -> event.entry().id()).toList());
            assertEquals(List.of(List.of("backpacking"), List.of("backpacking"), List.of("backpacking")),
                    observedCategories);
            assertTrue(PointOfInterest.find(sourceOnly.id()).orElseThrow().modifiedAt().isAfter(sourceBefore));
            assertTrue(PointOfInterest.find(overlap.id()).orElseThrow().modifiedAt().isAfter(overlapBefore));
            assertTrue(PointOfInterest.find(destinationOnly.id()).orElseThrow().modifiedAt().isAfter(destinationBefore));
        } finally {
            PointOfInterest.removeObserver(observer);
        }

        PointOfInterest.createCollection("trail", "Source trail description");
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO poi_repository_collections (name, description) "
                    + "VALUES ('TRAIL', 'Destination trail description')");
        }
        assertTrue(PointOfInterest.renameCategory("trail", "tRaIl"));
        PointOfInterest.CollectionInfo trail = PointOfInterest.findCategories().stream()
                .filter(category -> category.name().equals("TRAIL")).findFirst().orElseThrow();
        assertEquals("Destination trail description", trail.description());

        PointOfInterest.createCollection("day hiking", "Keep source description");
        assertTrue(PointOfInterest.renameCategory("day hiking", "Day Hiking"));
        assertEquals("Keep source description", PointOfInterest.findCategories().stream()
                .filter(category -> category.name().equals("Day Hiking")).findFirst().orElseThrow().description());
        assertFalse(PointOfInterest.renameCategory("missing", "new category"));
        assertThrows(NullPointerException.class, () -> PointOfInterest.renameCategory(null, "new category"));
        assertThrows(NullPointerException.class, () -> PointOfInterest.renameCategory("Day Hiking", null));
        assertThrows(IllegalArgumentException.class, () -> PointOfInterest.renameCategory("Day Hiking", " "));
        assertThrows(IllegalArgumentException.class,
                () -> PointOfInterest.renameCategory("Day Hiking", "illegal*category"));
        assertThrows(IllegalArgumentException.class,
                () -> PointOfInterest.renameCategory("Day Hiking", "x".repeat(513)));
    }

    /** Verifies a failed category merge rolls back membership writes and does not notify observers. */
    @Test
    void categoryRenameRollsBackOnMembershipFailure() throws Exception {
        Entry point = PointOfInterest.insert(waypoint(1, 2, "Category rollback"));
        PointOfInterest.createCategory("old");
        PointOfInterest.createCategory("existing");
        PointOfInterest.addToCollection(point.id(), "old");
        long destinationId;
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             var statement = connection.prepareStatement(
                     "SELECT collection_id FROM poi_repository_collections WHERE name = ?")) {
            statement.setString(1, "existing");
            try (var result = statement.executeQuery()) {
                assertTrue(result.next());
                destinationId = result.getLong(1);
            }
        }
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE poi_repository_collection_membership ADD CONSTRAINT "
                    + "reject_category_rename_target CHECK (collection_id <> " + destinationId + ")");
        }
        List<ChangeEvent> events = new ArrayList<>();
        Consumer<ChangeEvent> observer = events::add;
        PointOfInterest.addObserver(observer);
        try {
            assertThrows(RepositoryException.class, () -> PointOfInterest.renameCategory("old", "existing"));
            assertEquals(List.of("existing", "old"), PointOfInterest.findCategories().stream()
                    .map(CollectionInfo::name).toList());
            assertEquals(List.of("old"), PointOfInterest.collectionsFor(point.id()).stream()
                    .map(CollectionInfo::name).toList());
            assertTrue(events.isEmpty());
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    /** Verifies category deletion removes memberships and rolls back fully if a catalog reference blocks deletion. */
    @Test
    void deletesCategoriesAndRollsBackWhenAReferencePreventsRemoval() throws Exception {
        Entry first = PointOfInterest.insert(waypoint(1, 2, "Category first"));
        Entry second = PointOfInterest.insert(waypoint(3, 4, "Category second"));
        PointOfInterest.createCategory("unused");
        PointOfInterest.createCategory("shared");
        PointOfInterest.createCategory("keep");
        PointOfInterest.addToCollection(first.id(), "shared");
        PointOfInterest.addToCollection(first.id(), "keep");
        PointOfInterest.addToCollection(second.id(), "shared");
        List<ChangeEvent> events = new ArrayList<>();
        Consumer<ChangeEvent> observer = events::add;
        PointOfInterest.addObserver(observer);
        try {
            Instant firstBefore = PointOfInterest.find(first.id()).orElseThrow().modifiedAt();
            Instant secondBefore = PointOfInterest.find(second.id()).orElseThrow().modifiedAt();
            Thread.sleep(10);

            assertEquals(2, PointOfInterest.deleteCategories(List.of("shared", "unused", "shared")));

            assertEquals(List.of("keep"), PointOfInterest.collectionsFor(first.id()).stream()
                    .map(CollectionInfo::name).toList());
            assertTrue(PointOfInterest.collectionsFor(second.id()).isEmpty());
            assertTrue(PointOfInterest.find(first.id()).orElseThrow().modifiedAt().isAfter(firstBefore));
            assertTrue(PointOfInterest.find(second.id()).orElseThrow().modifiedAt().isAfter(secondBefore));
            assertEquals(List.of(first.id(), second.id()), events.stream().map(event -> event.entry().id()).toList());
            assertTrue(events.stream().allMatch(event -> event.type() == ChangeType.UPDATE));
            assertEquals(0, PointOfInterest.deleteCategories(List.of("shared", "unused")));

            PointOfInterest.createCategory("protected");
            PointOfInterest.addToCollection(first.id(), "protected");
            Entry beforeFailure = PointOfInterest.find(first.id()).orElseThrow();
            int eventCountBeforeFailure = events.size();
            try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
                 Statement statement = connection.createStatement()) {
                statement.execute("CREATE TABLE poi_repository_category_guard (collection_id BIGINT NOT NULL "
                        + "REFERENCES poi_repository_collections(collection_id))");
                statement.execute("INSERT INTO poi_repository_category_guard SELECT collection_id "
                        + "FROM poi_repository_collections WHERE name = 'protected'");
            }

            assertThrows(RepositoryException.class, () -> PointOfInterest.deleteCategories(List.of("protected")));

            assertEquals(List.of("keep", "protected"), PointOfInterest.collectionsFor(first.id()).stream()
                    .map(CollectionInfo::name).toList());
            assertEquals(beforeFailure, PointOfInterest.find(first.id()).orElseThrow());
            assertEquals(eventCountBeforeFailure, events.size());
            assertTrue(PointOfInterest.findCategories().stream().anyMatch(category -> category.name().equals("protected")));
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    /** Verifies assignment paths reuse the existing case-insensitive tag record instead of creating duplicates. */
    @Test
    void assignmentsReuseCaseInsensitiveTags() {
        Entry added = PointOfInterest.insert(waypoint(1, 2, "Case-insensitive add"));
        Entry replaced = PointOfInterest.insert(waypoint(3, 4, "Case-insensitive replace"));
        Entry changed = PointOfInterest.insert(waypoint(5, 6, "Case-insensitive batch"));
        Entry updated = PointOfInterest.insert(waypoint(7, 8, "Case-insensitive update"));
        PointOfInterest.addTag(added.id(), "Hiking");
        PointOfInterest.addTag(added.id(), "hiking");
        PointOfInterest.replaceTags(replaced.id(), List.of("hiking", "HIKING"));
        PointOfInterest.changeTags(List.of(changed.id()), List.of("hIkInG", "hiking"), List.of());
        PointOfInterest.update(updated.id(), waypoint(7, 8, "Case-insensitive update"), null,
                List.of("HIKING", "hiking"), List.of());

        assertEquals(List.of("Hiking"), PointOfInterest.findTags());
        assertEquals(List.of("Hiking"), PointOfInterest.tagsFor(added.id()));
        assertEquals(List.of("Hiking"), PointOfInterest.tagsFor(replaced.id()));
        assertEquals(List.of("Hiking"), PointOfInterest.tagsFor(changed.id()));
        assertEquals(List.of("Hiking"), PointOfInterest.tagsFor(updated.id()));
    }

    /** Verifies bulk tag deletion updates each affected POI once and notifies observers after commit. */
    @Test
    void deletesTagCatalogEntriesAndNotifiesAffectedPoints() throws Exception {
        Entry first = PointOfInterest.insert(waypoint(1, 2, "First"));
        Entry second = PointOfInterest.insert(waypoint(3, 4, "Second"));
        PointOfInterest.createTag("unused");
        PointOfInterest.addTag(first.id(), "shared");
        PointOfInterest.addTag(first.id(), "keep");
        PointOfInterest.addTag(second.id(), "shared");
        List<ChangeEvent> events = new ArrayList<>();
        List<List<String>> observedTags = new ArrayList<>();
        Consumer<ChangeEvent> observer = event -> {
            events.add(event);
            observedTags.add(PointOfInterest.tagsFor(event.entry().id()));
        };
        PointOfInterest.addObserver(observer);
        try {
            Instant firstBefore = PointOfInterest.find(first.id()).orElseThrow().modifiedAt();
            Instant secondBefore = PointOfInterest.find(second.id()).orElseThrow().modifiedAt();
            Thread.sleep(10);

            assertEquals(2, PointOfInterest.deleteTags(List.of("shared", "unused", "shared")));

            assertEquals(List.of("keep"), PointOfInterest.tagsFor(first.id()));
            assertTrue(PointOfInterest.tagsFor(second.id()).isEmpty());
            assertEquals(List.of("keep"), observedTags.getFirst());
            assertTrue(observedTags.getLast().isEmpty());
            assertTrue(PointOfInterest.find(first.id()).orElseThrow().modifiedAt().isAfter(firstBefore));
            assertTrue(PointOfInterest.find(second.id()).orElseThrow().modifiedAt().isAfter(secondBefore));
            assertEquals(List.of(first.id(), second.id()), events.stream().map(event -> event.entry().id()).toList());
            assertTrue(events.stream().allMatch(event -> event.type() == ChangeType.UPDATE));
            assertEquals(List.of("keep"), PointOfInterest.findTags());
            assertEquals(0, PointOfInterest.deleteTags(List.of("shared", "unused")));
            assertEquals(2, events.size());
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    /** Verifies a failed tag-record deletion rolls back memberships and emits no observer events. */
    @Test
    void tagDeletionRollsBackWhenAReferencePreventsCatalogRemoval() throws Exception {
        Entry point = PointOfInterest.insert(waypoint(1, 2, "Protected tag point"));
        PointOfInterest.addTag(point.id(), "protected");
        Entry before = PointOfInterest.find(point.id()).orElseThrow();
        List<ChangeEvent> events = new ArrayList<>();
        Consumer<ChangeEvent> observer = events::add;
        PointOfInterest.addObserver(observer);
        try {
            try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
                 Statement statement = connection.createStatement()) {
                statement.execute("CREATE TABLE poi_repository_tag_guard (tag_id BIGINT NOT NULL "
                        + "REFERENCES poi_repository_tags(tag_id))");
                statement.execute("INSERT INTO poi_repository_tag_guard SELECT tag_id "
                        + "FROM poi_repository_tags WHERE name = 'protected'");
            }

            assertThrows(RepositoryException.class, () -> PointOfInterest.deleteTags(List.of("protected")));

            assertEquals(List.of("protected"), PointOfInterest.findTags());
            assertEquals(List.of("protected"), PointOfInterest.tagsFor(point.id()));
            assertEquals(before, PointOfInterest.find(point.id()).orElseThrow());
            assertTrue(events.isEmpty());
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    /** Verifies complete updates and that observers see all committed assignments. */
    @Test
    void updatesWaypointRegionAndAssignmentsTogether() {
        Entry point = PointOfInterest.insert(waypoint(1, 2, "Old"), "Old region");
        Entry other = PointOfInterest.insert(waypoint(3, 4, "Other"));
        PointOfInterest.createCollection("old", null);
        CollectionInfo existing = PointOfInterest.createCollection("new", "Keep description");
        PointOfInterest.addToCollection(point.id(), "old");
        PointOfInterest.addToCollection(other.id(), "new");
        PointOfInterest.addTag(point.id(), "old tag");
        PointOfInterest.addTag(other.id(), "old tag");
        List<ChangeEvent> events = new ArrayList<>();
        List<List<String>> observed = new ArrayList<>();
        Consumer<ChangeEvent> observer = event -> {
            events.add(event);
            observed.add(PointOfInterest.tagsFor(event.entry().id()));
            observed.add(PointOfInterest.collectionsFor(event.entry().id()).stream().map(CollectionInfo::name).toList());
        };
        PointOfInterest.addObserver(observer);
        try {
            Entry updated = PointOfInterest.update(point.id(), waypoint(5, 6, "New"), "New region",
                    List.of("new tag", "new tag"), List.of("new", "created", "created")).orElseThrow();
            assertEquals("New", updated.waypoint().getName().orElseThrow());
            assertEquals(5, updated.waypoint().getLatitude().doubleValue());
            assertEquals("New region", updated.region());
            assertEquals(point.createdAt(), updated.createdAt());
            assertEquals(List.of(List.of("new tag"), List.of("created", "new")), observed);
            assertEquals(List.of(existing), PointOfInterest.collectionsFor(other.id()));
            assertTrue(PointOfInterest.findCollections().contains(existing));
            assertNull(PointOfInterest.collectionsFor(point.id()).getFirst().description());
            assertEquals(List.of("old tag"), PointOfInterest.tagsFor(other.id()));
            assertEquals(1, events.size());
            assertEquals(ChangeType.UPDATE, events.getFirst().type());
            assertEquals(updated, events.getFirst().entry());
            assertTrue(PointOfInterest.update(point.id(), waypoint(5, 6, "New"), null, List.of(), List.of()).isPresent());
            assertNull(PointOfInterest.find(point.id()).orElseThrow().region());
            assertTrue(PointOfInterest.tagsFor(point.id()).isEmpty());
            assertTrue(PointOfInterest.collectionsFor(point.id()).isEmpty());
            assertEquals(List.of("created", "new", "old"), PointOfInterest.findCollections().stream()
                    .map(CollectionInfo::name).toList());
            assertEquals(2, events.size());
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    /** Invalid inputs and late database failures leave all data unchanged and emit no events. */
    @Test
    void completeUpdateValidatesAndRollsBack() throws Exception {
        Entry point = PointOfInterest.insert(waypoint(1, 2, "Old"), "Old region");
        PointOfInterest.createCollection("old", null);
        PointOfInterest.createCollection("new", null);
        PointOfInterest.addToCollection(point.id(), "old");
        PointOfInterest.addTag(point.id(), "old tag");
        Entry before = PointOfInterest.find(point.id()).orElseThrow();
        WayPoint replacement = waypoint(5, 6, "New");
        List<ChangeEvent> events = new ArrayList<>();
        Consumer<ChangeEvent> observer = events::add;
        PointOfInterest.addObserver(observer);
        try {
            assertTrue(PointOfInterest.update(999999, replacement, null, List.of("unused"), List.of("missing")).isEmpty());
            assertEquals(List.of("new", "old"), PointOfInterest.findCollections().stream().map(CollectionInfo::name).toList());
            assertThrows(IllegalArgumentException.class, () -> PointOfInterest.update(0, replacement, null, List.of(), List.of()));
            assertThrows(NullPointerException.class, () -> PointOfInterest.update(point.id(), null, null, List.of(), List.of()));
            assertThrows(NullPointerException.class, () -> PointOfInterest.update(point.id(), replacement, null, null, List.of()));
            assertThrows(NullPointerException.class, () -> PointOfInterest.update(point.id(), replacement, null, List.of(), null));
            assertThrows(NullPointerException.class, () -> PointOfInterest.update(point.id(), replacement, null,
                    java.util.Arrays.asList((String) null), List.of()));
            assertThrows(IllegalArgumentException.class, () -> PointOfInterest.update(point.id(), replacement, null,
                    List.of(" "), List.of()));
            assertThrows(IllegalArgumentException.class, () -> PointOfInterest.update(point.id(), replacement, null,
                    List.of(), List.of("x".repeat(513))));
            try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
                 Statement statement = connection.createStatement()) {
                statement.execute("ALTER TABLE poi_repository_collection_membership ADD CONSTRAINT reject_membership "
                        + "CHECK (collection_id <> (SELECT collection_id FROM poi_repository_collections WHERE name = 'new'))");
            }
            assertThrows(RepositoryException.class, () -> PointOfInterest.update(point.id(), replacement, "New region",
                    List.of("new tag"), List.of("created", "new")));
            assertEquals(before, PointOfInterest.find(point.id()).orElseThrow());
            assertEquals(List.of("old tag"), PointOfInterest.tagsFor(point.id()));
            assertEquals(List.of("old tag"), PointOfInterest.findTags());
            assertEquals(List.of("old"), PointOfInterest.collectionsFor(point.id()).stream().map(CollectionInfo::name).toList());
            assertEquals(List.of("new", "old"), PointOfInterest.findCollections().stream().map(CollectionInfo::name).toList());
            assertTrue(events.isEmpty());
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    /** Verifies complete tag replacement, no-op behavior, and post-commit notifications. */
    @Test
    void replacesTagsAtomicallyAndNotifiesOnlyOnChange() throws Exception {
        Entry point = PointOfInterest.insert(waypoint(1, 2, "Point"));
        Entry other = PointOfInterest.insert(waypoint(2, 3, "Other"));
        PointOfInterest.addTag(point.id(), "old");
        PointOfInterest.addTag(point.id(), "keep");
        PointOfInterest.addTag(other.id(), "old");
        List<ChangeEvent> events = new ArrayList<>();
        List<List<String>> observedTags = new ArrayList<>();
        Consumer<ChangeEvent> observer = event -> {
            events.add(event);
            observedTags.add(PointOfInterest.tagsFor(event.entry().id()));
        };
        PointOfInterest.addObserver(observer);
        try {
            Instant before = PointOfInterest.find(point.id()).orElseThrow().modifiedAt();
            Thread.sleep(10);
            PointOfInterest.replaceTags(point.id(), List.of("keep", "new", "new", "New"));
            assertEquals(List.of("keep", "new"), PointOfInterest.tagsFor(point.id()));
            assertEquals(List.of("old"), PointOfInterest.tagsFor(other.id()));
            assertEquals(List.of("keep", "new", "old"), PointOfInterest.findTags());
            assertEquals(1, events.size());
            assertEquals(ChangeType.UPDATE, events.getFirst().type());
            assertEquals(point.id(), events.getFirst().entry().id());
            assertEquals(List.of(List.of("keep", "new")), observedTags);
            assertTrue(events.getFirst().entry().modifiedAt().isAfter(before));

            Instant changed = events.getFirst().entry().modifiedAt();
            PointOfInterest.replaceTags(point.id(), List.of("new", "New", "keep"));
            assertEquals(changed, PointOfInterest.find(point.id()).orElseThrow().modifiedAt());
            assertEquals(1, events.size());
            PointOfInterest.replaceTags(point.id(), List.of());
            assertEquals(List.of(), PointOfInterest.tagsFor(point.id()));
            assertEquals(2, events.size());
            assertEquals(List.of(), observedTags.getLast());
            PointOfInterest.replaceTags(point.id(), List.of());
            assertEquals(2, events.size());
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    /** Verifies rejected inputs and database errors leave both tag records and memberships unchanged. */
    @Test
    void replacementRollsBackOnFailure() throws Exception {
        Entry point = PointOfInterest.insert(waypoint(1, 2, "Point"));
        PointOfInterest.addTag(point.id(), "old");
        List<ChangeEvent> events = new ArrayList<>();
        Consumer<ChangeEvent> observer = events::add;
        PointOfInterest.addObserver(observer);
        try {
            Instant before = PointOfInterest.find(point.id()).orElseThrow().modifiedAt();
            assertThrows(IllegalArgumentException.class, () -> PointOfInterest.replaceTags(0, List.of()));
            assertThrows(IllegalArgumentException.class, () -> PointOfInterest.replaceTags(999999, List.of("new")));
            assertThrows(NullPointerException.class, () -> PointOfInterest.replaceTags(point.id(), null));
            assertThrows(NullPointerException.class,
                    () -> PointOfInterest.replaceTags(point.id(), java.util.Arrays.asList("new", null)));
            assertThrows(IllegalArgumentException.class,
                    () -> PointOfInterest.replaceTags(point.id(), List.of("new", " ")));
            assertThrows(IllegalArgumentException.class,
                    () -> PointOfInterest.replaceTags(point.id(), List.of("x".repeat(513))));
            try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
                 Statement statement = connection.createStatement()) {
                statement.execute("ALTER TABLE poi_repository_tags ADD CONSTRAINT reject_blocked CHECK (name <> 'blocked')");
            }
            assertThrows(RepositoryException.class,
                    () -> PointOfInterest.replaceTags(point.id(), List.of("new", "blocked")));
            assertEquals(List.of("old"), PointOfInterest.tagsFor(point.id()));
            assertEquals(List.of("old"), PointOfInterest.findTags());
            assertEquals(before, PointOfInterest.find(point.id()).orElseThrow().modifiedAt());
            assertTrue(events.isEmpty());
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    /** Batch changes preserve individual tags and publish only committed changes. */
    @Test
    void changesTagsAcrossPointsWithoutReplacingIndividualTags() throws Exception {
        Entry first = PointOfInterest.insert(waypoint(1, 2, "First"));
        Entry second = PointOfInterest.insert(waypoint(2, 3, "Second"));
        Entry untouched = PointOfInterest.insert(waypoint(3, 4, "Untouched"));
        PointOfInterest.addTag(first.id(), "individual");
        PointOfInterest.addTag(first.id(), "remove");
        PointOfInterest.addTag(second.id(), "add");
        PointOfInterest.addTag(untouched.id(), "remove");
        Instant secondBefore = PointOfInterest.find(second.id()).orElseThrow().modifiedAt();
        Instant firstBefore = PointOfInterest.find(first.id()).orElseThrow().modifiedAt();
        List<ChangeEvent> events = new ArrayList<>();
        Consumer<ChangeEvent> observer = event -> {
            assertEquals(List.of("add", "individual"), PointOfInterest.tagsFor(first.id()));
            assertEquals(List.of("add"), PointOfInterest.tagsFor(second.id()));
            events.add(event);
        };
        PointOfInterest.addObserver(observer);
        try {
            Thread.sleep(10);
            PointOfInterest.changeTags(List.of(second.id(), first.id(), first.id()),
                    List.of("add", "add"), List.of("remove", "missing"));
            assertEquals(List.of("remove"), PointOfInterest.tagsFor(untouched.id()));
            assertEquals(List.of("add", "individual", "remove"), PointOfInterest.findTags());
            assertEquals(1, events.size());
            assertEquals(ChangeType.UPDATE, events.getFirst().type());
            assertEquals(first.id(), events.getFirst().entry().id());
            assertTrue(events.getFirst().entry().modifiedAt().isAfter(firstBefore));
            assertEquals(secondBefore, PointOfInterest.find(second.id()).orElseThrow().modifiedAt());
            PointOfInterest.changeTags(List.of(first.id(), second.id()), List.of("add"), List.of("remove"));
            assertEquals(1, events.size());
            PointOfInterest.changeTags(List.of(), List.of("never-created"), List.of());
            assertFalse(PointOfInterest.findTags().contains("never-created"));
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    /** Every changed POI is notified after all batch memberships have committed. */
    @Test
    void batchTagChangesNotifyEachChangedPointAfterCommit() {
        Entry first = PointOfInterest.insert(waypoint(1, 2, "First"));
        Entry second = PointOfInterest.insert(waypoint(2, 3, "Second"));
        List<ChangeEvent> events = new ArrayList<>();
        List<List<String>> observedSecondTags = new ArrayList<>();
        Consumer<ChangeEvent> observer = event -> {
            events.add(event);
            observedSecondTags.add(PointOfInterest.tagsFor(second.id()));
        };
        PointOfInterest.addObserver(observer);
        try {
            PointOfInterest.changeTags(List.of(second.id(), first.id()), List.of("shared"), List.of());
            assertEquals(List.of(first.id(), second.id()), events.stream().map(event -> event.entry().id()).toList());
            assertTrue(events.stream().allMatch(event -> event.type() == ChangeType.UPDATE));
            assertEquals(List.of(List.of("shared"), List.of("shared")), observedSecondTags);
            assertEquals(List.of("shared"), PointOfInterest.tagsFor(first.id()));
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    /** Invalid input and a failure on the second POI must not leave partial changes. */
    @Test
    void batchTagChangesValidateAndRollBack() throws Exception {
        Entry first = PointOfInterest.insert(waypoint(1, 2, "First"));
        Entry second = PointOfInterest.insert(waypoint(2, 3, "Second"));
        PointOfInterest.addTag(first.id(), "old");
        Instant before = PointOfInterest.find(first.id()).orElseThrow().modifiedAt();
        List<ChangeEvent> events = new ArrayList<>();
        Consumer<ChangeEvent> observer = events::add;
        PointOfInterest.addObserver(observer);
        try {
            assertThrows(NullPointerException.class, () -> PointOfInterest.changeTags(null, List.of(), List.of()));
            assertThrows(NullPointerException.class, () -> PointOfInterest.changeTags(
                    java.util.Arrays.asList(first.id(), null), List.of(), List.of()));
            assertThrows(IllegalArgumentException.class, () -> PointOfInterest.changeTags(List.of(0L), List.of(), List.of()));
            assertThrows(IllegalArgumentException.class, () -> PointOfInterest.changeTags(
                    List.of(first.id(), 999999L), List.of("new"), List.of("old")));
            assertThrows(NullPointerException.class, () -> PointOfInterest.changeTags(List.of(first.id()), null, List.of()));
            assertThrows(NullPointerException.class, () -> PointOfInterest.changeTags(
                    List.of(first.id()), List.of(), java.util.Arrays.asList((String) null)));
            assertThrows(IllegalArgumentException.class, () -> PointOfInterest.changeTags(
                    List.of(first.id()), List.of(" "), List.of()));
            assertThrows(IllegalArgumentException.class, () -> PointOfInterest.changeTags(
                    List.of(first.id()), List.of("x".repeat(513)), List.of()));
            assertThrows(IllegalArgumentException.class, () -> PointOfInterest.changeTags(
                    List.of(first.id()), List.of("same"), List.of("same")));
            try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
                 Statement statement = connection.createStatement()) {
                statement.execute("ALTER TABLE poi_repository_tag_membership ADD CONSTRAINT reject_second "
                        + "CHECK (poi_id <> " + second.id() + ")");
            }
            assertThrows(RepositoryException.class, () -> PointOfInterest.changeTags(
                    List.of(first.id(), second.id()), List.of("new"), List.of("old")));
            assertEquals(List.of("old"), PointOfInterest.tagsFor(first.id()));
            assertEquals(List.of(), PointOfInterest.tagsFor(second.id()));
            assertEquals(List.of("old"), PointOfInterest.findTags());
            assertEquals(before, PointOfInterest.find(first.id()).orElseThrow().modifiedAt());
            assertTrue(events.isEmpty());
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    /** Verifies upgrading the previous waypoint schema fills metadata and preserves supported fields. */
    @Test
    void addsMetadataTimestampsToExistingWaypointRows() throws Exception {
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE poi (\"id\" BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY, "
                    + "\"latitude\" DOUBLE PRECISION NOT NULL, \"longitude\" DOUBLE PRECISION NOT NULL, "
                    + "\"elevation\" DOUBLE PRECISION, \"time\" TIMESTAMP WITH TIME ZONE, "
                    + "\"magvar\" DOUBLE PRECISION, \"geoidheight\" DOUBLE PRECISION, \"name\" CLOB, "
                    + "\"cmt\" CLOB, \"desc\" CLOB, \"src\" CLOB, \"link\" CLOB, \"sym\" CLOB, "
                    + "\"type\" CLOB, \"fix\" VARCHAR(16), \"sat\" INTEGER, \"hdop\" DOUBLE PRECISION, "
                    + "\"vdop\" DOUBLE PRECISION, \"pdop\" DOUBLE PRECISION, "
                    + "\"ageofdgpsdata\" DECIMAL(30, 9), \"dgpsid\" INTEGER)");
        }
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             var statement = connection.prepareStatement("INSERT INTO poi (\"latitude\", \"longitude\", "
                     + "\"time\", \"name\", \"desc\", \"src\") VALUES (?, ?, ?, ?, ?, ?)")) {
            statement.setDouble(1, 41.5);
            statement.setDouble(2, -82.6);
            statement.setObject(3, java.time.OffsetDateTime.parse("2000-01-02T03:04:05Z"));
            statement.setString(4, "Existing row");
            statement.setString(5, "Preserved description");
            statement.setString(6, "Old survey");
            statement.executeUpdate();
        }

        Entry upgraded = PointOfInterest.findAll().getFirst();
        assertEquals("Existing row", upgraded.waypoint().getName().orElseThrow());
        assertEquals("Preserved description", upgraded.waypoint().getDescription().orElseThrow());
        assertEquals("Old survey", upgraded.waypoint().getSource().orElseThrow());
        assertTrue(upgraded.waypoint().getTime().isEmpty());
        assertTrue(upgraded.createdAt().isAfter(Instant.parse("2000-01-02T03:04:05Z")));
        assertFalse(upgraded.modifiedAt().isBefore(upgraded.createdAt()));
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
     * Migrates waypoint XML while preserving legacy tag and unrelated tables.
     *
     * @throws Exception if the legacy database cannot be prepared or read
     */
    @Test
    void migratesLegacyRecordsAndPreservesOtherTables() throws Exception {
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
        assertEquals("legacy comment", migrated.waypoint().getComment().orElseThrow());
        assertTrue(migrated.waypoint().getTime().isEmpty());
        assertTrue(migrated.waypoint().getAgeOfGPSData().isEmpty());
        assertEquals(1, PointOfInterest.count());
        try (Connection connection = DriverManager.getConnection(databaseUrl(), "sa", "");
             ResultSet tables = connection.getMetaData().getTables(null, "PUBLIC", "%", new String[]{"TABLE"})) {
            List<String> names = new ArrayList<>();
            while (tables.next()) names.add(tables.getString("TABLE_NAME"));
            assertTrue(names.containsAll(List.of("POI", "POI_REPOSITORY_COLLECTIONS", "POI_REPOSITORY_TAGS",
                    "POI_REPOSITORY_COLLECTION_MEMBERSHIP", "POI_REPOSITORY_TAG_MEMBERSHIP", "POI_TAG",
                    "UNRELATED_DATA")));
            assertFalse(names.contains("POI_LEGACY"));
            assertFalse(names.contains("POI_MIGRATION_STAGE"));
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
        return "jdbc:h2:file:" + temporaryDirectory.resolve("poi-inventory").toAbsolutePath();
    }
}