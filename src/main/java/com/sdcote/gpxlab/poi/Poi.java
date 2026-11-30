package com.sdcote.gpxlab.poi;

import java.util.Map;
import java.util.Objects;

/** An immutable source-specific point of interest.
 *
 * @param type source element type
 * @param id source element identifier
 * @param latitude latitude in degrees
 * @param longitude longitude in degrees
 * @param tags source attributes, including the name when available
 */
public record Poi(String type, long id, double latitude, double longitude, Map<String, String> tags) {
    /** Validates the point and copies its attributes.
     *
     * @throws IllegalArgumentException if the coordinates are invalid
     * @throws NullPointerException if type or tags is null
     */
    public Poi {
        Objects.requireNonNull(type, "type");
        tags = Map.copyOf(tags);
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("Invalid POI coordinates");
        }
    }
}