package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Finds and merges points with identical coordinates and names. */
public final class DedupPointsService {
    private DedupPointsService() { }

    private record Key(double latitude, double longitude, String name) { }

    private static Key key(PointOfInterest.Entry entry) {
        var waypoint = entry.waypoint();
        double latitude = waypoint.getLatitude().doubleValue();
        double longitude = waypoint.getLongitude().doubleValue();
        return new Key(latitude == 0 ? 0 : latitude, longitude == 0 ? 0 : longitude,
                waypoint.getName().orElse(null));
    }

    public static boolean samePoint(PointOfInterest.Entry first, PointOfInterest.Entry second) {
        return key(first).equals(key(second));
    }

    /** Returns immutable duplicate groups, each ordered by creation time and then ID. */
    public static List<List<PointOfInterest.Entry>> scan() {
        return scan((progress, message) -> { });
    }

    /** Receives scan progress; throwing a runtime exception (such as CancellationException) aborts the scan. */
    @FunctionalInterface
    public interface ScanProgress {
        /** Progress is -1 while reading an unknown number of rows, otherwise between 0 and 1. */
        void update(double progress, String message);
    }

    /** Scans with callbacks during repository reading and grouping. */
    public static List<List<PointOfInterest.Entry>> scan(ScanProgress progress) {
        Objects.requireNonNull(progress, "progress");
        progress.update(-1, "Reading repository points");
        var entries = PointOfInterest.findAll(() -> progress.update(-1, "Reading repository points"));
        Map<Key, List<PointOfInterest.Entry>> groups = new LinkedHashMap<>();
        progress.update(0, "Grouping repository points");
        int processed = 0;
        for (var entry : entries) {
            groups.computeIfAbsent(key(entry), ignored -> new ArrayList<>()).add(entry);
            progress.update(0.9 * ++processed / entries.size(), "Grouping repository points");
        }
        Comparator<PointOfInterest.Entry> oldest = Comparator.comparing(PointOfInterest.Entry::createdAt)
                .thenComparingLong(PointOfInterest.Entry::id);
        List<List<PointOfInterest.Entry>> duplicates = new ArrayList<>();
        int grouped = 0;
        for (var group : groups.values()) {
            double orderingProgress = 0.9 + 0.1 * grouped / groups.size();
            if (group.size() > 1) {
                group.sort((first, second) -> {
                    progress.update(orderingProgress, "Ordering duplicate groups");
                    return oldest.compare(first, second);
                });
                duplicates.add(List.copyOf(group));
            }
            progress.update(0.9 + 0.1 * ++grouped / groups.size(), "Ordering duplicate groups");
        }
        progress.update(1, "Duplicate scan complete");
        return List.copyOf(duplicates);
    }

    /** Merges selected duplicates into the survivor in one transaction. */
    public static PointOfInterest.Entry merge(long survivorId, Collection<Long> duplicateIds) {
        return PointOfInterest.mergeDuplicates(survivorId, duplicateIds);
    }
}