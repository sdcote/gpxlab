package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import java.util.List;

/** Service-provider boundary implemented by the duplicate scanning and merging backend. */
public interface DedupPointsBackend {
    @FunctionalInterface
    interface Progress {
        void update(double progress, String message);
    }

    record ScanResult(long totalPoints, List<List<Entry>> groups) {
        public ScanResult {
            groups = groups.stream().map(List::copyOf).toList();
        }
    }

    ScanResult scan(Progress progress) throws Exception;

    /** Atomically merge and delete exactly the supplied duplicates, retaining the original. */
    void merge(Entry original, List<Entry> duplicates, Progress progress) throws Exception;
}