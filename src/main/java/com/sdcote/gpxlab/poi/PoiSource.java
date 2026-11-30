package com.sdcote.gpxlab.poi;

import java.io.IOException;
import java.util.List;

/** A configured, closeable provider of points of interest. */
public interface PoiSource extends AutoCloseable {
    /** Finds points in the supplied geographic area.
     *
     * @param bounds the area to search, not null
     * @return an immutable list of points
     * @throws IOException if the source cannot complete the query
     * @throws InterruptedException if the calling thread is interrupted
     * @throws IllegalStateException if the source has been closed
     */
    List<Poi> query(BoundingBox bounds) throws IOException, InterruptedException;

    /** Releases source resources. Subsequent queries are invalid. */
    @Override
    void close();
}