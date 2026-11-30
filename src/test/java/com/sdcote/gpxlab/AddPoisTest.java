package com.sdcote.gpxlab;

import com.sdcote.gpxlab.poi.BoundingBox;
import com.sdcote.gpxlab.poi.Poi;
import com.sdcote.gpxlab.poi.PoiSource;
import io.jenetics.jpx.GPX;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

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
}