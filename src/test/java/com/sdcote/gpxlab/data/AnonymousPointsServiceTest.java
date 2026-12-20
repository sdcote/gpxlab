package com.sdcote.gpxlab.data;

import com.sdcote.gpxlab.data.PointOfInterest.ChangeEvent;
import com.sdcote.gpxlab.data.PointOfInterest.ChangeType;
import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import io.jenetics.jpx.WayPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests anonymous-point detection, filters, progress, and safe repository cleanup. */
class AnonymousPointsServiceTest {
    @TempDir Path directory;

    /** Configures a fresh embedded repository for each test. */
    @BeforeEach
    void setup() {
        PointOfInterest.setDatabasePath(directory.resolve("points"), false);
    }

    /** Closes the isolated repository after each test. */
    @AfterEach
    void teardown() {
        PointOfInterest.shutdown();
    }

    /** Verifies null, empty, and whitespace names are anonymous, while nonblank names are not. */
    @Test
    void identifiesAnonymousNames() {
        assertTrue(AnonymousPointsService.isAnonymous(insert(null, null, null)));
        assertTrue(AnonymousPointsService.isAnonymous(insert("", null, null)));
        assertTrue(AnonymousPointsService.isAnonymous(insert(" \t", null, null)));
        assertFalse(AnonymousPointsService.isAnonymous(insert("Place", null, null)));
    }

    /** Verifies optional details exclusion treats whitespace-only fields as absent. */
    @Test
    void scansWithOptionalDescriptionAndCommentExclusion() {
        Entry noName = insert(null, null, null);
        Entry emptyName = insert("", null, null);
        Entry whitespaceName = insert(" \t", null, null);
        Entry description = insert(null, "description", null);
        Entry comment = insert(null, null, "comment");
        Entry whitespaceDetails = insert("  ", " \t", "  ");
        insert("Named", "description", "comment");

        List<Entry> all = AnonymousPointsService.scan(false, (value, message) -> { });
        List<Entry> excluded = AnonymousPointsService.scan(true, (value, message) -> { });
        assertEquals(6, all.size());
        assertEquals(List.of(noName.id(), emptyName.id(), whitespaceName.id(), description.id(), comment.id(),
                        whitespaceDetails.id()),
                all.stream().map(Entry::id).toList());
        assertEquals(List.of(noName.id(), emptyName.id(), whitespaceName.id(), whitespaceDetails.id()),
                excluded.stream().map(Entry::id).toList());
    }

    /** Verifies scan progress is monotonic and cancellation interrupts repository reading/filtering. */
    @Test
    void scanReportsProgressAndSupportsCancellation() {
        for (int index = 0; index < 5; index++) insert(null, null, null);
        List<Double> values = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        List<Entry> candidates = AnonymousPointsService.scan(false, (value, message) -> {
            values.add(value);
            messages.add(message);
        });
        assertEquals(5, candidates.size());
        assertTrue(messages.stream().filter("Reading repository points"::equals).count() > 1);
        assertTrue(values.stream().anyMatch(value -> value > 0 && value < 1));
        assertEquals(1.0, values.getLast());
        for (int index = 1; index < values.size(); index++) assertTrue(values.get(index) >= values.get(index - 1));

        int[] reads = {0};
        assertThrows(CancellationException.class, () -> AnonymousPointsService.scan(false, (value, message) -> {
            if (message.equals("Reading repository points") && ++reads[0] == 3) throw new CancellationException();
        }));
        int[] filtered = {0};
        assertThrows(CancellationException.class, () -> AnonymousPointsService.scan(false, (value, message) -> {
            if (message.equals("Filtering anonymous points") && ++filtered[0] == 3) throw new CancellationException();
        }));
    }

    /** Verifies conditional deletion preserves edited candidates and notifies/removes unchanged memberships. */
    @Test
    void deletesOnlyUnchangedCandidateAndCascadesMemberships() {
        Entry inserted = insert(null, null, null);
        Entry changed = insert(" ", null, null);
        PointOfInterest.createCollection("Hikes", null);
        PointOfInterest.addToCollection(inserted.id(), "Hikes");
        PointOfInterest.addTag(inserted.id(), "favorite");
        Entry candidate = PointOfInterest.find(inserted.id()).orElseThrow();
        List<ChangeEvent> events = new ArrayList<>();
        Consumer<ChangeEvent> observer = events::add;
        PointOfInterest.update(changed.id(), WayPoint.builder().lat(1).lon(2).name("Named").build());
        assertFalse(AnonymousPointsService.deleteIfUnchanged(changed));
        assertTrue(PointOfInterest.find(changed.id()).isPresent());

        PointOfInterest.addObserver(observer);
        try {
            assertTrue(AnonymousPointsService.deleteIfUnchanged(candidate));
            assertTrue(PointOfInterest.find(candidate.id()).isEmpty());
            assertTrue(PointOfInterest.collectionsFor(candidate.id()).isEmpty());
            assertTrue(PointOfInterest.tagsFor(candidate.id()).isEmpty());
            assertEquals(List.of(ChangeType.DELETE), events.stream().map(ChangeEvent::type).toList());
        } finally {
            PointOfInterest.removeObserver(observer);
        }
    }

    /**
     * Inserts an optional-field waypoint into the test repository.
     *
     * @param name optional name
     * @param description optional description
     * @param comment optional comment
     * @return persisted entry
     */
    private static Entry insert(String name, String description, String comment) {
        WayPoint.Builder builder = WayPoint.builder().lat(1).lon(2);
        if (name != null) builder.name(name);
        if (description != null) builder.desc(description);
        if (comment != null) builder.cmt(comment);
        return PointOfInterest.insert(builder.build());
    }
}