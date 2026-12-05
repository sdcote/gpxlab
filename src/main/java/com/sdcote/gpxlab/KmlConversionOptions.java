package com.sdcote.gpxlab;

import java.util.Objects;

/** Immutable policies controlling how KML geometries and structured fields are represented in GPX. */
public record KmlConversionOptions(LineStringPolicy defaultLineStringPolicy, PolygonPolicy polygonPolicy,
                                   boolean includeExtendedData, boolean includeInnerPolygonRings) {

    /** Policy for LineStrings without an explicit type hint or folder-name classification. */
    public enum LineStringPolicy {
        /** Represent an otherwise unclassified LineString as a GPX route. */
        ROUTE,
        /** Represent an otherwise unclassified LineString as a GPX track. */
        TRACK
    }

    /** Policy for representing KML polygon rings. */
    public enum PolygonPolicy {
        /** Convert rings into closed GPX tracks. */
        AS_CLOSED_TRACK,
        /** Convert rings into closed GPX routes. */
        AS_CLOSED_ROUTE,
        /** Omit polygons. */
        SKIP
    }

    /**
     * Validates all selected policies.
     *
     * @param defaultLineStringPolicy fallback type for otherwise unclassified LineStrings
     * @param polygonPolicy polygon handling policy
     * @param includeExtendedData whether KML ExtendedData values are included in comments
     * @param includeInnerPolygonRings whether inner polygon rings are emitted as additional geometry
     */
    public KmlConversionOptions {
        Objects.requireNonNull(defaultLineStringPolicy, "defaultLineStringPolicy");
        Objects.requireNonNull(polygonPolicy, "polygonPolicy");
    }

    /**
     * Returns the default faithful conversion policies: tracks for unclassified lines, closed tracks for
     * polygons, ExtendedData enabled, and all polygon rings included.
     *
     * @return default conversion options
     */
    public static KmlConversionOptions defaults() {
        return new KmlConversionOptions(LineStringPolicy.TRACK, PolygonPolicy.AS_CLOSED_TRACK, true, true);
    }
}