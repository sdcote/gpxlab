package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.ui.DedupPointsParametersDialog.Mode;
import com.sdcote.gpxlab.ui.DedupPointsReviewDialog.Decision;
import coyote.commons.cfg.Config;
import io.jenetics.jpx.WayPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.*;

class DedupPointsTest {
    private final Entry old = entry(1, 0);
    private final Entry middle = entry(2, 1);
    private final Entry newest = entry(3, 2);
    private final Backend backend = new Backend();

    @Test void reportAndAutomaticModes() throws Exception {
        assertEquals(new DedupPoints.Results(4, 2, 0, 2), run(Mode.REPORT_ONLY, group -> fail()));
        assertTrue(backend.merged.isEmpty());
        assertEquals(new DedupPoints.Results(4, 2, 2, 0), run(Mode.AUTOMATIC, group -> fail()));
        assertEquals(List.of(old, newest, middle), backend.merged);
    }

    @Test void interactiveSelectionRemovalSkipAndCancel() throws Exception {
        assertEquals(new DedupPoints.Results(4, 2, 1, 1),
                run(Mode.INTERACTIVE, group -> new Decision(newest, List.of(middle))));
        assertEquals(List.of(newest, middle), backend.merged);
        backend.merged.clear();
        assertEquals(new DedupPoints.Results(4, 2, 0, 2),
                run(Mode.INTERACTIVE, group -> new Decision(null, List.of())));
        assertThrows(CancellationException.class, () -> run(Mode.INTERACTIVE, group -> null));
        assertTrue(backend.merged.isEmpty());
    }

    @Test void settingsDefaultAndRoundTrip() {
        Config config = new Config();
        assertEquals(Mode.REPORT_ONLY, DedupPointsSettings.load(config));
        for (Mode mode : Mode.values()) {
            DedupPointsSettings.save(config, mode);
            assertEquals(mode, DedupPointsSettings.load(config));
        }
    }

    @Test void repositoryAdapterScansAndMerges(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        try {
            PointOfInterest.insert(old.waypoint());
            PointOfInterest.insert(old.waypoint());
            var result = DedupPoints.process(new DedupPoints.RepositoryBackend(), Mode.AUTOMATIC,
                    group -> fail(), (progress, message) -> { });
            assertEquals(new DedupPoints.Results(2, 1, 1, 0), result);
            assertEquals(1, PointOfInterest.count());
        } finally {
            PointOfInterest.shutdown();
        }
    }

    private DedupPoints.Results run(Mode mode, DedupPoints.Reviewer reviewer) throws Exception {
        return DedupPoints.process(backend, mode, reviewer, (progress, message) -> { });
    }

    private static Entry entry(long id, long seconds) {
        Instant time = Instant.EPOCH.plusSeconds(seconds);
        return new Entry(id, WayPoint.builder().lat(1).lon(2).name("same").build(), time, time, null);
    }

    private final class Backend implements DedupPointsBackend {
        final List<Entry> merged = new ArrayList<>();
        public ScanResult scan(Progress progress) { return new ScanResult(4, List.of(List.of(newest, old, middle))); }
        public void merge(Entry original, List<Entry> duplicates, Progress progress) {
            merged.add(original);
            merged.addAll(duplicates);
        }
    }
}