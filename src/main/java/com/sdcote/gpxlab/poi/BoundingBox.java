package com.sdcote.gpxlab.poi;

/** A geographic bounding box in degrees, not crossing the antimeridian.
 *
 * @param south southern latitude
 * @param west western longitude
 * @param north northern latitude
 * @param east eastern longitude
 */
public record BoundingBox(double south, double west, double north, double east) {
    /** Validates the coordinates and their ordering.
     *
     * @throws IllegalArgumentException if the coordinates are invalid or cross the antimeridian
     */
    public BoundingBox {
        if (!Double.isFinite(south) || !Double.isFinite(west) || !Double.isFinite(north)
                || !Double.isFinite(east) || south < -90 || north > 90 || west < -180
                || east > 180 || south > north || west > east) {
            throw new IllegalArgumentException("Invalid bounding box");
        }
    }
}