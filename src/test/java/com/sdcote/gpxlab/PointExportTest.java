package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import io.jenetics.jpx.GPX;
import io.jenetics.jpx.WayPoint;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static com.sdcote.gpxlab.PointExport.Format.CSV;
import static com.sdcote.gpxlab.PointExport.Format.GEOJSON;
import static com.sdcote.gpxlab.PointExport.Format.YAML;
import static org.junit.jupiter.api.Assertions.*;

class PointExportTest {
    private static Entry entry(long id, WayPoint point, String region) {
        return new Entry(id, point, Instant.EPOCH, Instant.EPOCH, region);
    }

    @Test
    void gpxRoundTripsWaypointsInOrder() throws Exception {
        WayPoint first = WayPoint.builder().lat(39.5).lon(-81.2).ele(123).name("A & B")
                .cmt("comment").desc("description").src("source").sym("water").build();
        WayPoint second = WayPoint.builder().lat(-10).lon(20).build();
        String text = PointExport.serialize(List.of(entry(1, first, "Ohio"), entry(2, second, null)), PointExport.Format.GPX);
        GPX parsed = GPX.Reader.DEFAULT.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        assertEquals(List.of(first, second), parsed.getWayPoints());
    }

    @Test
    void geojsonAndYamlEscapeTextAndMapCoordinates() throws Exception {
        WayPoint point = WayPoint.builder().lat(39.5).lon(-81.2).ele(123).name("A \"quote\"\n雪")
                .cmt("line\t\\end").sym("water").build();
        List<Entry> entries = List.of(entry(7, point, "OH"));
        assertEquals("{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\","
                + "\"geometry\":{\"type\":\"Point\",\"coordinates\":[-81.2,39.5,123.0]},"
                + "\"properties\":{\"id\":7,\"name\":\"A \\\"quote\\\"\\n雪\","
                + "\"comment\":\"line\\t\\\\end\",\"description\":null,\"source\":null,"
                + "\"symbol\":\"water\",\"region\":\"OH\"}}]}", PointExport.serialize(entries, GEOJSON));
        assertEquals("waypoints:\n  - type: \"water\"\n    name: \"A \\\"quote\\\"\\n雪\"\n"
                + "    lat: 39.5\n    lon: -81.2\n    note: \"line\\t\\\\end\"\n", PointExport.serialize(entries, YAML));
    }

    @Test
    void csvQuotesSpecialFieldsAndIncludesHeaders() throws Exception {
        WayPoint point = WayPoint.builder().lat(1).lon(2).name("a,\"b\"").cmt("one\r\ntwo").build();
        assertEquals("id,latitude,longitude,elevation,name,comment,description,source,symbol,region\r\n"
                + "5,1.0,2.0,,\"a,\"\"b\"\"\",\"one\r\ntwo\",,,,\r\n",
                PointExport.serialize(List.of(entry(5, point, null)), CSV));
    }

    @Test
    void emptyAndMissingValuesAreRepresented() throws Exception {
        assertEquals("waypoints: []\n", PointExport.serialize(List.of(), YAML));
        assertEquals("{\"type\":\"FeatureCollection\",\"features\":[]}", PointExport.serialize(List.of(), GEOJSON));
        assertEquals(1, PointExport.serialize(List.of(), CSV).lines().count());
        assertTrue(GPX.Reader.DEFAULT.read(new ByteArrayInputStream(PointExport.serialize(List.of(), PointExport.Format.GPX)
                .getBytes(StandardCharsets.UTF_8))).getWayPoints().isEmpty());
        String yaml = PointExport.serialize(List.of(entry(1, WayPoint.builder().lat(0).lon(0).build(), null)), YAML);
        assertTrue(yaml.contains("type: null"));
        assertTrue(yaml.contains("note: null"));
        assertThrows(NullPointerException.class, () -> PointExport.serialize(null, CSV));
        assertThrows(NullPointerException.class, () -> PointExport.serialize(List.of(), null));
    }
}