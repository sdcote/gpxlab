package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.poi.BoundingBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.BiConsumer;

/** Read-only intersection of the requested point criteria. */
final class PointSearch {
    private PointSearch() { }

    /**
     * Searches using the original criteria without text filters.
     *
     * @param region exact region, or null to include all regions
     * @param symbol exact symbol, or null to include all symbols
     * @param tags required tags
     * @param collections required collections
     * @param bounds inclusive geographic bounds, or null
     * @param progress search progress and status callback
     * @return matching entries in repository order
     */
    static List<PointOfInterest.Entry> search(String region, String symbol, List<String> tags,
                                               List<String> collections, BoundingBox bounds,
                                               BiConsumer<Double, String> progress) {
        return search(region, symbol, tags, collections, bounds, null, null, null, progress);
    }

    /**
     * Searches for the intersection of repository and optional literal text criteria.
     * Text matching is case-insensitive using the root locale; null or blank filters are ignored.
     * Nonblank filters retain their whitespace and require a corresponding waypoint field.
     *
     * @param region exact region, or null to include all regions
     * @param symbol exact symbol, or null to include all symbols
     * @param tags required tags
     * @param collections required collections
     * @param bounds inclusive geographic bounds, or null
     * @param name literal name substring, or null or blank
     * @param description literal description substring, or null or blank
     * @param comment literal comment substring, or null or blank
     * @param progress search progress and status callback
     * @return matching entries in repository order
     */
    static List<PointOfInterest.Entry> search(String region, String symbol, List<String> tags,
                                               List<String> collections, BoundingBox bounds,
                                               String name, String description, String comment,
                                               BiConsumer<Double, String> progress) {
        Objects.requireNonNull(progress, "progress");
        String nameFilter = name == null || name.isBlank() ? null : name.toLowerCase(Locale.ROOT);
        String descriptionFilter = description == null || description.isBlank() ? null : description.toLowerCase(Locale.ROOT);
        String commentFilter = comment == null || comment.isBlank() ? null : comment.toLowerCase(Locale.ROOT);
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
                    && (nameFilter == null || waypoint.getName().map(value -> value.toLowerCase(Locale.ROOT).contains(nameFilter)).orElse(false))
                    && (descriptionFilter == null || waypoint.getDescription().map(value -> value.toLowerCase(Locale.ROOT).contains(descriptionFilter)).orElse(false))
                    && (commentFilter == null || waypoint.getComment().map(value -> value.toLowerCase(Locale.ROOT).contains(commentFilter)).orElse(false))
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