package com.sdcote.gpxlab.data;

import com.sdcote.gpxlab.DedupPointsService;
import io.jenetics.jpx.WayPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class DedupPointsServiceTest {
    @TempDir Path directory;

    @BeforeEach void setup() { PointOfInterest.setDatabasePath(directory.resolve("points")); }
    @AfterEach void teardown() { PointOfInterest.shutdown(); }

    @Test void scansExactKeysAndOrdersByAge() {
        var first = PointOfInterest.insert(point("Name"));
        var second = PointOfInterest.insert(point("Name"));
        PointOfInterest.insert(point("name"));
        PointOfInterest.insert(WayPoint.builder().lat(1).lon(3).name("Name").build());
        var unnamed1 = PointOfInterest.insert(point(null));
        var unnamed2 = PointOfInterest.insert(point(null));

        var groups = DedupPointsService.scan();
        assertEquals(2, groups.size());
        assertEquals(List.of(first.id(), second.id()), groups.get(0).stream().map(PointOfInterest.Entry::id).toList());
        assertEquals(List.of(unnamed1.id(), unnamed2.id()), groups.get(1).stream().map(PointOfInterest.Entry::id).toList());
    }

    @Test void scanReportsProgressAndSupportsCancellationDuringBothPhases() {
        for (int i = 0; i < 5; i++) PointOfInterest.insert(point("Name"));
        List<Double> values = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        var groups = DedupPointsService.scan((value, message) -> {
            values.add(value);
            messages.add(message);
        });
        assertEquals(DedupPointsService.scan(), groups);
        assertTrue(messages.stream().filter("Reading repository points"::equals).count() > 1);
        assertTrue(values.stream().anyMatch(value -> value > 0 && value < 0.9));
        assertEquals(1.0, values.get(values.size() - 1));
        for (int i = 1; i < values.size(); i++) assertTrue(values.get(i) >= values.get(i - 1));

        int[] reads = {0};
        assertThrows(CancellationException.class, () -> DedupPointsService.scan((value, message) -> {
            if (message.equals("Reading repository points") && ++reads[0] == 3) throw new CancellationException();
        }));
        assertEquals(3, reads[0]);
        int[] grouped = {0};
        assertThrows(CancellationException.class, () -> DedupPointsService.scan((value, message) -> {
            if (message.equals("Grouping repository points") && ++grouped[0] == 3) throw new CancellationException();
        }));
        assertEquals(3, grouped[0]);
        assertEquals(5, PointOfInterest.count());
    }

    @Test void emptyScanCompletesAndCanBeCancelled() {
        List<Double> values = new ArrayList<>();
        assertTrue(DedupPointsService.scan((value, message) -> values.add(value)).isEmpty());
        assertEquals(List.of(-1.0, 0.0, 1.0), values);
        assertThrows(CancellationException.class, () -> DedupPointsService.scan((value, message) -> {
            throw new CancellationException();
        }));
    }

    @Test void mergesFieldsAndRelationshipsFromOldestDonors() {
        var oldest = PointOfInterest.insert(WayPoint.builder().lat(1).lon(2).name("Name")
                .ele(10).cmt("old comment").desc("old description").build(), "old region");
        var next = PointOfInterest.insert(WayPoint.builder().lat(1).lon(2).name("Name")
                .ele(20).cmt("new comment").src("source").sym("symbol").build(), "new region");
        var survivor = PointOfInterest.insert(WayPoint.builder().lat(1).lon(2).name("Name")
                .desc("keep description").cmt(" ").build());
        PointOfInterest.createCollection("Shared", null);
        PointOfInterest.createCollection("Extra", null);
        PointOfInterest.addToCollection(survivor.id(), "Shared");
        PointOfInterest.addToCollection(oldest.id(), "Shared");
        PointOfInterest.addToCollection(next.id(), "Extra");
        PointOfInterest.addTag(survivor.id(), "shared");
        PointOfInterest.addTag(oldest.id(), "shared");
        PointOfInterest.addTag(next.id(), "extra");
        List<PointOfInterest.ChangeEvent> events = new ArrayList<>();
        Consumer<PointOfInterest.ChangeEvent> observer = events::add;
        PointOfInterest.addObserver(observer);
        try {
            var result = DedupPointsService.merge(survivor.id(), List.of(next.id(), oldest.id()));
            assertEquals(survivor.createdAt(), result.createdAt());
            assertEquals(10, result.waypoint().getElevation().orElseThrow().doubleValue());
            assertEquals("old comment", result.waypoint().getComment().orElseThrow());
            assertEquals("keep description", result.waypoint().getDescription().orElseThrow());
            assertEquals("source", result.waypoint().getSource().orElseThrow());
            assertEquals("symbol", result.waypoint().getSymbol().orElseThrow());
            assertEquals("old region", result.region());
            assertEquals(List.of("Extra", "Shared"), PointOfInterest.collectionsFor(survivor.id()).stream()
                    .map(PointOfInterest.CollectionInfo::name).toList());
            assertEquals(List.of("extra", "shared"), PointOfInterest.tagsFor(survivor.id()));
            assertEquals(1, PointOfInterest.count());
            assertTrue(PointOfInterest.find(oldest.id()).isEmpty());
            assertEquals(List.of(PointOfInterest.ChangeType.UPDATE, PointOfInterest.ChangeType.DELETE,
                    PointOfInterest.ChangeType.DELETE), events.stream().map(PointOfInterest.ChangeEvent::type).toList());
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    @Test void rejectsInvalidSelectionsAndRollsBackOnFailure() throws Exception {
        var survivor = PointOfInterest.insert(point("Name"));
        var donor = PointOfInterest.insert(WayPoint.builder().lat(1).lon(2).name("Name").cmt("blocked").build());
        var other = PointOfInterest.insert(point("Other"));
        PointOfInterest.addTag(donor.id(), "donor");
        assertThrows(IllegalArgumentException.class, () -> DedupPointsService.merge(survivor.id(), List.of(other.id())));
        assertThrows(IllegalArgumentException.class, () -> DedupPointsService.merge(survivor.id(), List.of(999L)));
        assertThrows(IllegalArgumentException.class, () -> DedupPointsService.merge(survivor.id(), List.of(survivor.id())));
        try (var connection = DriverManager.getConnection("jdbc:h2:file:" + directory.resolve("points").toAbsolutePath()
                + ";AUTO_SERVER=TRUE", "sa", ""); var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE poi ADD CONSTRAINT reject_comment CHECK (\"comment\" IS NULL OR CAST(\"comment\" AS VARCHAR) <> 'blocked') NOCHECK");
        }
        assertThrows(PointOfInterest.RepositoryException.class,
                () -> DedupPointsService.merge(survivor.id(), List.of(donor.id())));
        assertEquals(3, PointOfInterest.count());
        assertTrue(PointOfInterest.tagsFor(survivor.id()).isEmpty());
        assertEquals(List.of("donor"), PointOfInterest.tagsFor(donor.id()));
        assertTrue(PointOfInterest.find(survivor.id()).orElseThrow().waypoint().getComment().isEmpty());
    }

    private static WayPoint point(String name) {
        return WayPoint.builder().lat(1).lon(2).name(name).build();
    }
}