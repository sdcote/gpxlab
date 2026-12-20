package com.sdcote.gpxlab.data;

import com.sdcote.gpxlab.data.PointOfInterest.Entry;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Finds anonymous POIs in the repository and conditionally deletes their unchanged scan snapshots. */
public final class AnonymousPointsService {
    private AnonymousPointsService() { }

    /** Progress callback for a repository scan. */
    @FunctionalInterface
    public interface ScanProgress {
        /**
         * Reports progress, using {@code -1} when the number of rows is not known in advance.
         *
         * @param progress normalized progress
         * @param message current scan operation
         */
        void update(double progress, String message);
    }

    /**
     * Determines whether the waypoint name is absent, empty, or entirely whitespace.
     *
     * @param entry POI to inspect
     * @return whether the POI has no meaningful name
     * @throws NullPointerException if entry is null
     */
    public static boolean isAnonymous(Entry entry) {
        Objects.requireNonNull(entry, "entry");
        String name = entry.waypoint().getName().orElse(null);
        return name == null || name.isBlank();
    }

    /**
     * Finds anonymous POIs, optionally excluding those with a nonblank description or comment.
     * Progress callbacks can throw a runtime exception to abort the scan.
     *
     * @param excludeDescriptive whether a nonblank description or comment excludes a point
     * @param progress scan progress callback
     * @return immutable candidates ordered by repository ID
     * @throws NullPointerException if progress is null
     */
    public static List<Entry> scan(boolean excludeDescriptive, ScanProgress progress) {
        Objects.requireNonNull(progress, "progress");
        progress.update(-1, "Reading repository points");
        List<Entry> all = PointOfInterest.findAll(() -> progress.update(-1, "Reading repository points"));
        List<Entry> candidates = new ArrayList<>();
        progress.update(0, "Filtering anonymous points");
        int processed = 0;
        for (Entry entry : all) {
            if (isAnonymous(entry) && (!excludeDescriptive || !hasDescriptionOrComment(entry))) {
                candidates.add(entry);
            }
            progress.update(0.9 * ++processed / all.size(), "Filtering anonymous points");
        }
        progress.update(1, "Anonymous point scan complete");
        return List.copyOf(candidates);
    }

    /**
     * Deletes a scan candidate only if its stored fields and timestamps remain unchanged.
     *
     * @param candidate entry captured during the scan
     * @return whether the candidate was deleted
     * @throws NullPointerException if candidate is null
     */
    public static boolean deleteIfUnchanged(Entry candidate) {
        return PointOfInterest.deleteIfUnchanged(Objects.requireNonNull(candidate, "candidate"));
    }

    /**
     * Determines whether a point contains a meaningful description or comment.
     *
     * @param entry POI to inspect
     * @return whether either optional field contains non-whitespace text
     */
    private static boolean hasDescriptionOrComment(Entry entry) {
        return entry.waypoint().getDescription().filter(value -> !value.isBlank()).isPresent()
                || entry.waypoint().getComment().filter(value -> !value.isBlank()).isPresent();
    }
}