package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.poi.BoundingBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;

/** Read-only intersection of the requested point criteria. */
final class PointSearch {
    private PointSearch() { }

    static List<PointOfInterest.Entry> search(String region, String symbol, List<String> tags,
                                               List<String> collections, BoundingBox bounds,
                                               BiConsumer<Double, String> progress) {
        Objects.requireNonNull(progress, "progress");
        progress.accept(0.05, "Searching repository by tags and collections");
        List<PointOfInterest.Entry> candidates = PointOfInterest.findByTagsAndCollections(tags, collections);
        progress.accept(0.2, "Found " + candidates.size() + " candidates; applying remaining criteria");
        List<PointOfInterest.Entry> matches = new ArrayList<>();
        int updateInterval = Math.max(1, candidates.size() / 200);
        for (int i = 0; i < candidates.size(); i++) {
            PointOfInterest.Entry entry = candidates.get(i);
            var waypoint = entry.waypoint();
            double lat = waypoint.getLatitude().doubleValue();
            double lon = waypoint.getLongitude().doubleValue();
            if ((region == null || region.equals(entry.region()))
                    && (symbol == null || symbol.equals(waypoint.getSymbol().orElse(null)))
                    && (bounds == null || (lat >= bounds.south() && lat <= bounds.north()
                    && lon >= bounds.west() && lon <= bounds.east()))) {
                matches.add(entry);
            }
            if ((i + 1) % updateInterval == 0 || i + 1 == candidates.size()) {
                progress.accept(0.2 + 0.75 * (i + 1) / candidates.size(),
                        "Checked point " + (i + 1) + " of " + candidates.size() + "; " + matches.size() + " matched");
            }
        }
        progress.accept(1.0, "Search complete: " + matches.size() + " points found");
        return List.copyOf(matches);
    }
}