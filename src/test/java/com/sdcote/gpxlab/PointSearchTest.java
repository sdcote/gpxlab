package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.poi.BoundingBox;
import io.jenetics.jpx.WayPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PointSearchTest {
    @TempDir Path directory;

    @AfterEach void close() { PointOfInterest.shutdown(); }

    @Test void combinesAllFiltersAndIncludesBoxEdges() {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        var match = PointOfInterest.insert(WayPoint.builder().lat(10).lon(20).sym("water").build(), "Ohio");
        var wrongRegion = PointOfInterest.insert(WayPoint.builder().lat(10).lon(20).sym("water").build(), "Maine");
        var outside = PointOfInterest.insert(WayPoint.builder().lat(11).lon(21).sym("water").build(), "Ohio");
        PointOfInterest.createCollection("trails", null);
        for (var entry : List.of(match, wrongRegion, outside)) {
            PointOfInterest.addTag(entry.id(), "spring");
            PointOfInterest.addToCollection(entry.id(), "trails");
        }
        var result = PointSearch.search("Ohio", "water", List.of("spring"), List.of("trails"),
                new BoundingBox(9, 19, 10, 20), (value, message) -> { });
        assertEquals(List.of(match.id()), result.stream().map(PointOfInterest.Entry::id).toList());
        assertEquals(0, PointSearch.search(null, null, List.of("missing"), List.of(), null,
                (value, message) -> { }).size());
    }
}