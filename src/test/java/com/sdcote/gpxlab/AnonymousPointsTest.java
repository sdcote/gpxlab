package com.sdcote.gpxlab;

import com.sdcote.gpxlab.AnonymousPointsBackend.Progress;
import com.sdcote.gpxlab.AnonymousPointsBackend.ScanResult;
import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.ui.AnonymousPointsParametersDialog.Mode;
import com.sdcote.gpxlab.ui.AnonymousPointsParametersDialog.Parameters;
import com.sdcote.gpxlab.ui.AnonymousPointsReviewDialog.Decision;
import coyote.commons.cfg.Config;
import coyote.commons.dataframe.DataFrame;
import io.jenetics.jpx.WayPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/** Tests Anonymous Points processing modes, settings, and repository integration. */
class AnonymousPointsTest {
    private final Entry first = entry(1, null);
    private final Entry second = entry(2, "\t");
    private final Backend backend = new Backend();

    /** Verifies report-only, automatic deletion, and stale candidate accounting. */
    @Test
    void reportAndAutomaticModes() throws Exception {
        assertEquals(new AnonymousPoints.Results(5, 2, 0, 2), run(Mode.REPORT_ONLY, candidate -> fail()));
        assertTrue(backend.deleted.isEmpty());

        assertEquals(new AnonymousPoints.Results(5, 2, 1, 1), run(Mode.AUTOMATIC, candidate -> fail()));
        assertEquals(List.of(first, second), backend.deleted);
    }

    /** Verifies interactive deletion, skipping, and cancellation behavior. */
    @Test
    void interactiveDeleteSkipAndCancel() throws Exception {
        assertEquals(new AnonymousPoints.Results(5, 2, 1, 1), run(Mode.INTERACTIVE,
                candidate -> candidate.id() == first.id() ? Decision.DELETE : Decision.NEXT));
        backend.deleted.clear();
        assertThrows(CancellationException.class,
                () -> run(Mode.INTERACTIVE, candidate -> candidate.id() == first.id() ? null : Decision.NEXT));
        assertTrue(backend.deleted.isEmpty());
    }

    /** Verifies settings defaults, round trips, and preservation of unrelated section values. */
    @Test
    void settingsDefaultRoundTripAndPreserveUnrelatedValues() {
        Config config = new Config();
        assertEquals(new AnonymousPointsSettings.Settings(Mode.REPORT_ONLY, false),
                AnonymousPointsSettings.load(config));
        Config section = new Config();
        section.put("unrelated", "keep");
        config.put("AnonymousPoints", section);
        for (Mode mode : Mode.values()) {
            for (boolean exclude : List.of(false, true)) {
                AnonymousPointsSettings.Settings settings = new AnonymousPointsSettings.Settings(mode, exclude);
                AnonymousPointsSettings.save(config, settings);
                assertEquals(settings, AnonymousPointsSettings.load(config));
                Config saved = new Config((DataFrame) config.get("AnonymousPoints"));
                assertEquals("keep", saved.getString("unrelated"));
            }
        }
    }

    /** Verifies invalid saved settings fall back to safe non-destructive defaults. */
    @Test
    void settingsRejectInvalidValues() {
        Config config = new Config();
        Config section = new Config();
        section.put("mode", "unknown");
        section.put("excludeDescriptive", "sometimes");
        config.put("AnonymousPoints", section);
        assertEquals(new AnonymousPointsSettings.Settings(Mode.REPORT_ONLY, false),
                AnonymousPointsSettings.load(config));
    }

    /** Verifies repository-backed scanning and automatic deletion against an isolated database. */
    @Test
    void repositoryBackendScansAndDeletes(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        try {
            PointOfInterest.insert(WayPoint.builder().lat(1).lon(2).build());
            PointOfInterest.insert(WayPoint.builder().lat(3).lon(4).name("Named").build());
            AnonymousPoints.Results results = AnonymousPoints.process(new AnonymousPoints.RepositoryBackend(),
                    new Parameters(Mode.AUTOMATIC, false), candidate -> fail(), (value, message) -> { });
            assertEquals(new AnonymousPoints.Results(2, 1, 1, 0), results);
            assertEquals(1, PointOfInterest.count());
        } finally {
            PointOfInterest.shutdown();
        }
    }

    /**
     * Executes task processing through the deterministic fake backend.
     *
     * @param mode selected processing mode
     * @param reviewer interactive reviewer
     * @return processing statistics
     * @throws Exception if task processing fails
     */
    private AnonymousPoints.Results run(Mode mode, AnonymousPoints.Reviewer reviewer) throws Exception {
        return AnonymousPoints.process(backend, new Parameters(mode, true), reviewer, (value, message) -> { });
    }

    /**
     * Creates a minimal point record for task-level tests.
     *
     * @param id generated identifier
     * @param name optional point name
     * @return immutable point entry
     */
    private static Entry entry(long id, String name) {
        WayPoint.Builder builder = WayPoint.builder().lat(1).lon(id);
        if (name != null) builder.name(name);
        Instant now = Instant.EPOCH.plusSeconds(id);
        return new Entry(id, builder.build(), now, now, null);
    }

    /** Fake scanning and deletion boundary for deterministic processing tests. */
    private final class Backend implements AnonymousPointsBackend {
        private final List<Entry> deleted = new ArrayList<>();

        /**
         * Returns the configured candidate snapshot.
         *
         * @param excludeDescriptive exclusion flag passed by the task
         * @param progress progress callback
         * @return the configured repository snapshot
         */
        @Override
        public ScanResult scan(boolean excludeDescriptive, Progress progress) {
            progress.update(1, "scan complete");
            assertTrue(excludeDescriptive);
            return new ScanResult(5, List.of(first, second));
        }

        /**
         * Records a deletion attempt and treats the second candidate as changed since scanning.
         *
         * @param candidate candidate snapshot
         * @return whether the candidate was deleted
         */
        @Override
        public boolean deleteIfUnchanged(Entry candidate) {
            deleted.add(candidate);
            return candidate.id() == first.id();
        }
    }
}