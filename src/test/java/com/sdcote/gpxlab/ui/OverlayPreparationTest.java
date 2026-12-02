package com.sdcote.gpxlab.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OverlayPreparationTest {
    @TempDir Path temp;

    @Test
    void preservesTrackSegmentsAndIgnoresOtherElements() throws Exception {
        Path file = temp.resolve("track.gpx");
        Files.writeString(file, "<gpx xmlns=\"http://www.topografix.com/GPX/1/1\">"
                + "<wpt lat=\"3\" lon=\"4\"/><trk><trkseg><trkpt lat=\"1\" lon=\"2\"/>"
                + "<trkpt lat=\"-90\" lon=\"-180\"/></trkseg><trkseg/></trk></gpx>");
        var result = OverlayPreparation.readGpxTracks(file);
        assertEquals(List.of(List.of(new OverlayPreparation.Position(2, 1),
                new OverlayPreparation.Position(-180, -90)), List.of()), result);
        assertThrows(UnsupportedOperationException.class, () -> result.getFirst().clear());
    }

    @Test
    void rejectsExternalEntitiesAndInvalidCoordinates() throws Exception {
        Path file = temp.resolve("bad.gpx");
        Files.writeString(file, "<!DOCTYPE gpx [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><gpx>&x;</gpx>");
        assertThrows(IOException.class, () -> OverlayPreparation.readGpxTracks(file));
        Files.writeString(file, "<gpx><trk><trkseg><trkpt lat='91' lon='0'/></trkseg></trk></gpx>");
        assertThrows(IllegalArgumentException.class, () -> OverlayPreparation.readGpxTracks(file));
    }

    @Test
    void validatesAndEscapesGeoJsonForScript() {
        String input = "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[2,1]},"
                + "\"properties\":{\"name\":\"</script>&\u2028\"}}";
        String output = OverlayPreparation.prepareGeoJson(input);
        assertFalse(output.contains("</script>"));
        assertTrue(output.contains("\\u003c/script\\u003e\\u0026\\u2028"));
        assertEquals(output, OverlayPreparation.prepareGeoJson(output));
        assertDoesNotThrow(() -> OverlayPreparation.prepareGeoJson("{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0.0,0.0]]]}"));
    }

    @Test
    void rejectsMalformedOrInvalidGeoJson() {
        for (String input : List.of("{}", "{\"type\":\"Point\",\"type\":\"Point\",\"coordinates\":[0,0]}",
                "{\"type\":\"Point\",\"coordinates\":[181,0]}",
                "{\"type\":\"LineString\",\"coordinates\":[[0,0]]}",
                "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1]]]}",
                "{\"type\":\"Feature\",\"geometry\":null}",
                "{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Point\",\"coordinates\":[0,0]}]}",
                "{\"type\":\"Point\",\"coordinates\":[0,0]} trailing")) {
            assertThrows(IllegalArgumentException.class, () -> OverlayPreparation.prepareGeoJson(input), input);
        }
    }
}