package com.sdcote.gpxlab.poi;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class OverpassPoiSourceTest {
    private HttpServer server;
    private URI endpoint;
    private final AtomicReference<String> request = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String response = "<osm/>";

    /** Starts a local Overpass stand-in for each test.
     * @throws IOException if the server cannot start
     */
    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api", exchange -> {
            request.set(exchange.getRequestMethod() + " " + URLDecoder.decode(
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), StandardCharsets.UTF_8));
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api");
    }

    /** Stops the local server. */
    @AfterEach
    void stop() { server.stop(0); }

    /** Checks query construction, parsing, immutability and lifecycle.
     * @throws Exception if the query fails
     */
    @Test
    void queriesAndParsesElements() throws Exception {
        response = "<osm><node id='1' lat='10' lon='20'><tag k='name' v='Cafe'/></node>"
                + "<way id='2'><center lat='11' lon='21'/><tag k='tourism' v='viewpoint'/></way>"
                + "<relation id='3'><center lat='12' lon='22'/></relation></osm>";
        PoiSource source = new OverpassPoiSource(List.of(endpoint), Duration.ofSeconds(5), Set.of("tourism", "amenity"), Duration.ZERO, Duration.ZERO);
        List<Poi> points = source.query(new BoundingBox(9, 19, 9.25, 19.25));
        assertEquals("POST data=[out:xml][timeout:25];(nwr[\"amenity\"](9.0,19.0,9.25,19.25);nwr[\"tourism\"](9.0,19.0,9.25,19.25););out center;", request.get());
        assertEquals(List.of(new Poi("node", 1, 10, 20, Map.of("name", "Cafe")),
                new Poi("way", 2, 11, 21, Map.of("tourism", "viewpoint")),
                new Poi("relation", 3, 12, 22, Map.of())), points);
        assertThrows(UnsupportedOperationException.class, () -> points.clear());
        assertThrows(UnsupportedOperationException.class, () -> points.getFirst().tags().clear());
        source.close();
        source.close();
        assertThrows(IllegalStateException.class, () -> source.query(new BoundingBox(0, 0, 1, 1)));
    }

    /** Checks that HTTP, Overpass, malformed XML and unsafe XML failures are reported.
     * @throws Exception if setup fails
     */
    @Test
    void rejectsErrorsAndInvalidResponses() throws Exception {
        try (PoiSource source = new OverpassPoiSource(List.of(endpoint), Duration.ofSeconds(5), Set.of("amenity"), Duration.ZERO, Duration.ZERO)) {
            BoundingBox box = new BoundingBox(0, 0, 0.1, 0.1);
            assertEquals(List.of(), source.query(box));
            status = 429;
            assertTrue(assertThrows(IOException.class, () -> source.query(box)).getMessage().contains("429"));
            status = 200;
            for (String invalid : List.of("<osm><remark>timeout</remark></osm>", "<html/>",
                    "<osm><node id='1'/></osm>", "<osm>", "<!DOCTYPE osm [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><osm>&x;</osm>")) {
                response = invalid;
                assertThrows(IOException.class, () -> source.query(box), invalid);
            }
            assertThrows(NullPointerException.class, () -> source.query(null));
        }
    }

    /** Checks validation of geographic bounds, POIs and configuration. */
    @Test
    void validatesInputs() {
        for (double[] box : List.of(new double[]{-91, 0, 0, 1}, new double[]{0, 0, 91, 1},
                new double[]{0, -181, 1, 0}, new double[]{0, 0, 1, 181},
                new double[]{2, 0, 1, 1}, new double[]{0, 170, 1, -170}, new double[]{Double.NaN, 0, 1, 1})) {
            assertThrows(IllegalArgumentException.class, () -> new BoundingBox(box[0], box[1], box[2], box[3]));
        }
        assertThrows(IllegalArgumentException.class, () -> new Poi("node", 1, 91, 0, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new Poi("node", 1, 0, Double.NaN, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new OverpassPoiSource(endpoint, Duration.ZERO, Set.of("amenity")));
        assertThrows(IllegalArgumentException.class, () -> new OverpassPoiSource(URI.create("file:///tmp/x"), Duration.ofSeconds(1), Set.of("amenity")));
        assertThrows(IllegalArgumentException.class, () -> new OverpassPoiSource(endpoint, Duration.ofSeconds(1), Set.of()));
        assertThrows(IllegalArgumentException.class, () -> new OverpassPoiSource(endpoint, Duration.ofSeconds(1), Set.of("x\"](0);")));
        try (var ignored = new OverpassPoiSource()) { assertNotNull(ignored); }
    }
}