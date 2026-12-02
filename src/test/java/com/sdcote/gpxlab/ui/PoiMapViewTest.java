package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.poi.Poi;
import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import io.jenetics.jpx.WayPoint;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PoiMapViewTest {
    @Test
    void convertsRepositoryEntriesForTheMap() {
        var named = WayPoint.builder().lat(39.5).lon(-81.2).name("Trail").build();
        var poi = PoiMapView.toPoi(new Entry(42, named, Instant.EPOCH, Instant.EPOCH, null));
        assertEquals(42, poi.id());
        assertEquals(39.5, poi.latitude());
        assertEquals(-81.2, poi.longitude());
        assertEquals("Trail", poi.tags().get("name"));
        var unnamed = WayPoint.builder().lat(0).lon(0).build();
        assertEquals("POI 43", new PoiMapView.ViewState(
                PoiMapView.toPoi(new Entry(43, unnamed, Instant.EPOCH, Instant.EPOCH, null)), null, 14).title());
    }
    @Test
    void stateSafelyEncodesNamesAndReplacesOverlays() {
        String name = "Trail ' \"\n</script> 雪";
        Poi poi = new Poi("node", 1, 39.5, -81.2, Map.of("name", name));
        String overlay = "{\"type\":\"Point\",\"coordinates\":[-81.2,39.5]}";
        var first = new PoiMapView.ViewState(poi, overlay, 14);
        var next = new PoiMapView.ViewState(poi, null, 10);
        String encoded = Base64.getEncoder().encodeToString(name.getBytes(StandardCharsets.UTF_8));
        assertTrue(first.script().contains("'" + encoded + "'"));
        assertFalse(first.script().contains(name));
        assertTrue(next.script().contains(",'',10)"));
        assertTrue(next.script().startsWith("showPoint(39.5,-81.2,"));
        assertThrows(IllegalArgumentException.class, () -> new PoiMapView.ViewState(poi, null, 20));
    }

    @Test
    void convertsTrackSegmentsInLongitudeLatitudeOrder() {
        var a = new OverlayPreparation.Position(-81, 39);
        var b = new OverlayPreparation.Position(-82, 40);
        String geo = PoiMapView.tracksToGeoJson(List.of(List.of(a, b), List.of(a), List.of()));
        assertTrue(geo.contains("[[-81.0,39.0],[-82.0,40.0]]"));
        assertTrue(geo.contains("\"type\":\"Point\",\"coordinates\":[-81.0,39.0]"));
        assertNotNull(OverlayPreparation.prepareGeoJson(geo));
        assertNull(PoiMapView.tracksToGeoJson(List.of(List.of())));
    }
}