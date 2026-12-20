package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.data.PointOfInterest.RepositoryException;
import com.sdcote.gpxlab.editor.GpxDocument;
import com.sdcote.gpxlab.poi.BoundingBox;
import com.sdcote.gpxlab.poi.Poi;
import com.sdcote.gpxlab.poi.PoiSource;
import io.jenetics.jpx.GPX;
import io.jenetics.jpx.WayPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class AddPoisTest {
    private static final String TRACK = """
            <gpx version="1.1" creator="test" xmlns="http://www.topografix.com/GPX/1/1">
              <wpt lat="10" lon="20"><name>Existing</name></wpt>
              <trk><trkseg><trkpt lat="10" lon="20"/><trkpt lat="10.1" lon="20.1"/></trkseg></trk>
            </gpx>
            """;

    /** Verifies anonymous points are excluded by default and included when requested.
     * @throws Exception if GPX processing fails
     */
    @Test
    void filtersAnonymousPointsFromEverySource(@TempDir Path dir) throws Exception {
        Path input = dir.resolve("in.gpx"), output = dir.resolve("out.gpx");
        Files.writeString(input, TRACK);
        java.util.function.Supplier<PoiSource> first = () -> new PoiSource() {
            public List<Poi> query(BoundingBox box) { return List.of(
                    new Poi("node", 1, 10, 20, Map.of("name", "Named")),
                    new Poi("node", 2, 10, 20, Map.of())); }
            public void close() { }
        };
        java.util.function.Supplier<PoiSource> second = () -> new PoiSource() {
            public List<Poi> query(BoundingBox box) { return List.of(
                    new Poi("node", 3, 10, 20, Map.of("name", "")),
                    new Poi("node", 4, 10, 20, Map.of("name", "  "))); }
            public void close() { }
        };
        AddPois.execute(input, output, false, 1.5, List.of(first, second), (p, s) -> {});
        assertEquals(2, GPX.read(output).getWayPoints().size());
        AddPois.execute(input, output, true, 1.5, true, List.of(first, second), (p, s) -> {});
        assertEquals(5, GPX.read(output).getWayPoints().size());
    }

    /**
     * Verifies track input remains unchanged while a source enriches the output.
     *
     * @throws Exception if GPX files cannot be processed
     */
    @Test
    void enrichesAndClosesSource(@TempDir Path dir) throws Exception {
        Path input = dir.resolve("in.gpx"), output = dir.resolve("out.gpx");
        Files.writeString(input, TRACK);
        AtomicBoolean closed = new AtomicBoolean();
        AtomicReference<BoundingBox> bounds = new AtomicReference<>();
        PoiSource source = new PoiSource() {
            public List<Poi> query(BoundingBox box) {
                bounds.set(box);
                return List.of(new Poi("node", 1, 10.05, 20.05, Map.of("name", "Cafe")));
            }
            public void close() { closed.set(true); }
        };
        AddPois.execute(input, output, false, 1.5, List.of(() -> source), (p, s) -> {});
        assertTrue(closed.get());
        assertEquals(TRACK, Files.readString(input));
        assertEquals(2, GPX.read(output).getWayPoints().size());
        assertEquals("Cafe", GPX.read(output).getWayPoints().get(1).getName().orElseThrow());
        assertTrue(bounds.get().south() < 10 && bounds.get().north() > 10.1);
        assertTrue(bounds.get().west() < 20 && bounds.get().east() > 20.1);
    }

    /** Verifies POIs can be queried from in-memory track geometry without importing or exporting files. */
    @Test
    void retrievesWaypointsFromCurrentTrackGeometry(@TempDir Path dir) throws Exception {
        AtomicBoolean closed = new AtomicBoolean();
        AtomicReference<BoundingBox> bounds = new AtomicReference<>();
        PoiSource source = new PoiSource() {
            @Override
            public List<Poi> query(BoundingBox searchBounds) {
                bounds.set(searchBounds);
                return List.of(new Poi("node", 1, 10.05, 20.05, Map.of("name", "Cafe")),
                        new Poi("node", 2, 10.06, 20.06, Map.of()));
            }

            @Override
            public void close() {
                closed.set(true);
            }
        };
        List<WayPoint> trackPoints = GPX.read(writeTrack(dir)).tracks().flatMap(track -> track.segments())
                .flatMap(segment -> segment.points()).toList();

        List<WayPoint> result = AddPois.queryWaypoints(trackPoints, 1.5, false, false,
                List.of(() -> source), (progress, message) -> { });

        assertTrue(closed.get());
        assertEquals(List.of("Cafe"), result.stream().map(point -> point.getName().orElse("")).toList());
        assertTrue(bounds.get().south() < 10 && bounds.get().north() > 10.1);
        assertTrue(bounds.get().west() < 20 && bounds.get().east() > 20.1);
    }

    /** Verifies an empty route-and-track search reports that neither geometry type is present. */
    @Test
    void reportsEmptyRouteAndTrackGeometry() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> AddPois.queryWaypoints(List.of(), 1.5, false, false,
                        List.of(() -> new PoiSource() {
                            @Override
                            public List<Poi> query(BoundingBox searchBounds) {
                                return List.of();
                            }

                            @Override
                            public void close() { }
                        }), (progress, message) -> { }));

        assertEquals("The GPX file contains no route or track points", exception.getMessage());
    }

    /** Verifies in-memory route and track geometry defines one POI search area and merge remains idempotent. */
    @Test
    void retrievesAndMergesPoisUsingAllCurrentRouteAndTrackGeometry(@TempDir Path directory) throws Exception {
        Path path = directory.resolve("route-and-track.gpx");
        Files.writeString(path, "<gpx xmlns='http://www.topografix.com/GPX/1/1' version='1.1' creator='test'>"
                + "<rte><rtept lat='10' lon='20'/></rte><rte><rtept lat='11' lon='21'/></rte>"
                + "<trk><trkseg><trkpt lat='40' lon='50'/></trkseg></trk>"
                + "<trk><trkseg><trkpt lat='41' lon='51'/></trkseg></trk></gpx>");
        GpxDocument document = GpxDocument.read(path);
        AtomicReference<BoundingBox> bounds = new AtomicReference<>();
        PoiSource source = new PoiSource() {
            @Override
            public List<Poi> query(BoundingBox searchBounds) {
                bounds.set(searchBounds);
                return List.of(new Poi("node", 1, 10.05, 20.05, Map.of("name", "Cafe")));
            }

            @Override
            public void close() { }
        };

        List<WayPoint> points = AddPois.queryWaypoints(document.routeAndTrackPointWaypoints(), 1.5,
                false, false, List.of(() -> source), (progress, message) -> { });

        assertTrue(bounds.get().south() < 10 && bounds.get().north() > 41);
        assertTrue(bounds.get().west() < 20 && bounds.get().east() > 51);
        assertEquals(1, document.addPoiWaypoints(points));
        assertEquals(0, document.addPoiWaypoints(points));
        assertEquals(List.of("Cafe"), document.waypoints().stream().map(GpxDocument.WaypointRow::name).toList());
    }

    /**
     * Verifies source failures preserve the old destination and close the source.
     *
     * @throws Exception if test files cannot be created or read
     */
    @Test
    void failurePreservesDestinationAndClosesSource(@TempDir Path dir) throws Exception {
        Path input = dir.resolve("in.gpx"), output = dir.resolve("out.gpx");
        Files.writeString(input, TRACK);
        Files.writeString(output, "original");
        AtomicBoolean closed = new AtomicBoolean();
        PoiSource source = new PoiSource() {
            public List<Poi> query(BoundingBox box) throws IOException { throw new IOException("failed"); }
            public void close() { closed.set(true); }
        };
        assertThrows(IOException.class, () -> AddPois.execute(input, output, true, 1.5,
                List.of(() -> source), (p, s) -> {}));
        assertTrue(closed.get());
        assertEquals("original", Files.readString(output));
        assertThrows(IllegalArgumentException.class, () -> AddPois.execute(input, input, true, 1.5,
                List.of(() -> source), (p, s) -> {}));
        assertEquals(TRACK, Files.readString(input));
    }

    /** Writes the fixture used by an in-memory GPX geometry test. */
    private static Path writeTrack(Path directory) throws IOException {
        Path input = directory.resolve("in-memory.gpx");
        Files.writeString(input, TRACK);
        return input;
    }

    /**
     * Verifies missing track data and invalid options are rejected before publishing output.
     *
     * @throws Exception if test GPX input cannot be written
     */
    @Test
    void rejectsMissingTracksAndInvalidParameters(@TempDir Path dir) throws Exception {
        Path input = dir.resolve("in.gpx"), output = dir.resolve("out.gpx");
        GPX.write(GPX.builder().build(), input);
        assertThrows(IllegalArgumentException.class, () -> AddPois.execute(input, output, false, 1.5,
                List.of(() -> null), (p, s) -> {}));
        assertThrows(IllegalArgumentException.class, () -> AddPois.execute(input, output, false, Double.NaN,
                List.of(() -> null), (p, s) -> {}));
        assertFalse(Files.exists(output));
    }

    /** Caches every result, including unnamed POIs, and upserts records sharing coordinates.
     * @throws Exception if GPX processing fails
     */
    @Test
    void cachesAllSourceResultsAndUpsertsDuplicates(@TempDir Path dir) throws Exception {
        PointOfInterest.setDatabasePath(dir.resolve("poi-inventory"));
        try {
            Path input = dir.resolve("in.gpx"), output = dir.resolve("out.gpx");
            Files.writeString(input, TRACK);
            PointOfInterest.upsert(new Poi("node", 20, 10, 20, Map.of("name", "Old")));
            Supplier<PoiSource> first = () -> new PoiSource() {
                public List<Poi> query(BoundingBox box) { return List.of(
                        new Poi("node", 20, 10, 20, Map.of("name", "First source")),
                        new Poi("way", 21, 10.01, 20, Map.of())); }
                public void close() { }
            };
            Supplier<PoiSource> second = () -> new PoiSource() {
                public List<Poi> query(BoundingBox box) { return List.of(
                        new Poi("node", 20, 10, 20, Map.of("name", "Second source")),
                        new Poi("relation", 22, 10.02, 20, Map.of("name", "Visible"))); }
                public void close() { }
            };

            AddPois.execute(input, output, false, 1.5, false, true,
                    List.of(first, second), (progress, message) -> { });

            assertEquals(3, PointOfInterest.count());
            assertEquals("Second source", PointOfInterest.find(10, 20).getFirst()
                    .waypoint().getName().orElseThrow());
            assertTrue(PointOfInterest.find(10.01, 20).getFirst().waypoint().getName().isEmpty());
            assertEquals("Visible", PointOfInterest.find(10.02, 20).getFirst()
                    .waypoint().getName().orElseThrow());
            List<WayPoint> waypoints = GPX.read(output).getWayPoints();
            assertEquals(4, waypoints.size());
            assertTrue(waypoints.stream().noneMatch(point -> point.getName().isEmpty()));
        } finally {
            PointOfInterest.shutdown();
        }
    }

    /** Verifies the explicit disabled option leaves the repository unchanged.
     * @throws Exception if GPX processing fails
     */
    @Test
    void disabledCachingDoesNotWriteToRepository(@TempDir Path dir) throws Exception {
        PointOfInterest.setDatabasePath(dir.resolve("poi-inventory"));
        try {
            Path input = dir.resolve("in.gpx"), output = dir.resolve("out.gpx");
            Files.writeString(input, TRACK);
            PoiSource source = new PoiSource() {
                public List<Poi> query(BoundingBox box) {
                    return List.of(new Poi("node", 30, 10, 20, Map.of("name", "Uncached")));
                }
                public void close() { }
            };

            AddPois.execute(input, output, false, 1.5, false, false,
                    List.of(() -> source), (progress, message) -> { });

            assertEquals(0, PointOfInterest.count());
        } finally {
            PointOfInterest.shutdown();
        }
    }

    /** Verifies repository failures abort publication and still close the active source.
     * @throws Exception if test files cannot be created
     */
    @Test
    void repositoryFailurePreservesDestinationAndClosesSource(@TempDir Path dir) throws Exception {
        Path blockedParent = dir.resolve("not-a-directory");
        Files.writeString(blockedParent, "block database directory creation");
        PointOfInterest.setDatabasePath(blockedParent.resolve("poi-inventory"));
        Path input = dir.resolve("in.gpx"), output = dir.resolve("out.gpx");
        Files.writeString(input, TRACK);
        Files.writeString(output, "original");
        AtomicBoolean closed = new AtomicBoolean();
        PoiSource source = new PoiSource() {
            public List<Poi> query(BoundingBox box) {
                return List.of(new Poi("node", 40, 10, 20, Map.of("name", "Cannot cache")));
            }
            public void close() { closed.set(true); }
        };

        try {
            assertThrows(RepositoryException.class, () -> AddPois.execute(input, output, true, 1.5,
                    false, true, List.of(() -> source), (progress, message) -> { }));
            assertTrue(closed.get());
            assertEquals("original", Files.readString(output));
        } finally {
            PointOfInterest.shutdown();
        }
    }
}