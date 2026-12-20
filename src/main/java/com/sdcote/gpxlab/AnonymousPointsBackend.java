package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest.Entry;

import java.util.List;

/** Repository boundary for scanning and conditionally deleting anonymous POIs. */
interface AnonymousPointsBackend {
    /** Progress callback used while scanning and processing anonymous POIs. */
    @FunctionalInterface
    interface Progress {
        /**
         * Reports a fraction from zero to one, or {@code -1} when the amount of work is unknown.
         *
         * @param progress normalized progress
         * @param message short current operation description
         */
        void update(double progress, String message);
    }

    /** Snapshot of repository size and the points that matched the selected anonymous-point filter. */
    record ScanResult(long totalPoints, List<Entry> candidates) {
        /**
         * Copies candidates so processing is isolated from later list mutation.
         *
         * @throws NullPointerException if candidates is null
         */
        public ScanResult {
            candidates = List.copyOf(candidates);
        }
    }

    /**
     * Scans current repository points, reporting progress and honoring the description/comment exclusion.
     *
     * @param excludeDescriptive whether points with a nonblank description or comment are excluded
     * @param progress scan progress callback
     * @return repository size and immutable candidate snapshot
     * @throws Exception if the scan cannot complete
     */
    ScanResult scan(boolean excludeDescriptive, Progress progress) throws Exception;

    /**
     * Deletes a candidate only if its full repository state is unchanged since scanning.
     *
     * @param candidate scanned anonymous point
     * @return whether the point was deleted
     * @throws Exception if deletion fails
     */
    boolean deleteIfUnchanged(Entry candidate) throws Exception;
}