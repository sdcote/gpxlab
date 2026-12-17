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

    @Test void textFiltersAreLiteralCaseInsensitiveAndCombinedWithExistingCriteria() {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        var match = PointOfInterest.insert(WayPoint.builder().lat(10).lon(20).sym("water")
                .name("North 100%_Spring").desc("Quiet FOREST path").cmt("Bring \\Water").build(), "Ohio");
        var wrongText = PointOfInterest.insert(WayPoint.builder().lat(10).lon(20).sym("water")
                .name("North 100xxSpring").desc("Quiet forest path").cmt("Bring \\water").build(), "Ohio");
        var wrongRegion = PointOfInterest.insert(match.waypoint(), "Maine");
        var missingText = PointOfInterest.insert(WayPoint.builder().lat(10).lon(20).sym("water").build(), "Ohio");
        PointOfInterest.createCollection("trails", null);
        for (var entry : List.of(match, wrongText, wrongRegion, missingText)) {
            PointOfInterest.addTag(entry.id(), "spring");
            PointOfInterest.addToCollection(entry.id(), "trails");
        }
        assertEquals(List.of(match.id()), PointSearch.search("Ohio", "water", List.of("spring"),
                List.of("trails"), new BoundingBox(9, 19, 10, 20), "100%_", "forest", "\\WATER",
                (value, message) -> { }).stream().map(PointOfInterest.Entry::id).toList());
        assertEquals(List.of(), PointSearch.search("Ohio", null, List.of(), List.of(), null,
                "spring", "absent", null, (value, message) -> { }));
        assertEquals(4, PointSearch.search(null, null, List.of(), List.of(), null,
                " ", "", null, (value, message) -> { }).size());
        assertEquals(3, PointSearch.search(null, null, List.of(), List.of(), null,
                null, "FOREST", null, (value, message) -> { }).size());
        assertEquals(3, PointSearch.search(null, null, List.of(), List.of(), null,
                null, null, "water", (value, message) -> { }).size());
    }

    /** Verifies symbol filters compare exact stored values, including whitespace and glob characters. */
    @Test void symbolFilterMatchesExactWhitespaceAndCaseSensitiveValue() {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        var exact = PointOfInterest.insert(WayPoint.builder().lat(10).lon(20).sym("  [A]*  ").build());
        var trimmed = PointOfInterest.insert(WayPoint.builder().lat(11).lon(21).sym("[A]*").build());
        var differentCase = PointOfInterest.insert(WayPoint.builder().lat(12).lon(22).sym("  [a]*  ").build());

        assertEquals(List.of(exact.id()), PointSearch.search(null, "  [A]*  ", List.of(), List.of(), null,
                (value, message) -> { }).stream().map(PointOfInterest.Entry::id).toList());
        assertEquals(List.of(trimmed.id()), PointSearch.search(null, "[A]*", List.of(), List.of(), null,
                (value, message) -> { }).stream().map(PointOfInterest.Entry::id).toList());
        assertEquals(List.of(differentCase.id()), PointSearch.search(null, "  [a]*  ", List.of(), List.of(), null,
                (value, message) -> { }).stream().map(PointOfInterest.Entry::id).toList());
    }
}