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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class OverpassResilienceTest {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    private static final BoundingBox SMALL_BOX = new BoundingBox(0, 0, 0.1, 0.1);
    private static final String EMPTY_RESPONSE = "<osm/>";
    private static final Pattern BOX = Pattern.compile("nwr\\[\"amenity\"\\]\\(([^)]+)\\)");

    private HttpServer server;
    private URI primary;
    private URI fallback;
    private final AtomicInteger primaryCalls = new AtomicInteger();
    private final AtomicInteger fallbackCalls = new AtomicInteger();
    private final List<String> queries = java.util.Collections.synchronizedList(new ArrayList<>());
    private volatile int primaryStatus = 200;
    private volatile int fallbackStatus = 200;
    private volatile String response = EMPTY_RESPONSE;
    private volatile CountDownLatch firstResponse = new CountDownLatch(1);

    /** Starts a local server with independent primary and fallback endpoints.
     * @throws IOException if the server cannot be started
     */
    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/primary", exchange -> {
            primaryCalls.incrementAndGet();
            queries.add(URLDecoder.decode(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), StandardCharsets.UTF_8));
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(primaryStatus, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
            firstResponse.countDown();
        });
        server.createContext("/fallback", exchange -> {
            fallbackCalls.incrementAndGet();
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(fallbackStatus, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        primary = URI.create(base + "/primary");
        fallback = URI.create(base + "/fallback");
    }

    /** Stops the local server after each test. */
    @AfterEach
    void stop() { server.stop(0); }

    /** Verifies tile dimensions, coverage, query directives and identity-based deduplication.
     * @throws Exception if a request fails
     */
    @Test
    void tilesAndDeduplicatesByTypeAndId() throws Exception {
        response = "<osm><node id='7' lat='0.1' lon='0.1'><tag k='name' v='Node'/></node>"
                + "<way id='7'><center lat='0.1' lon='0.1'/></way></osm>";
        try (var source = new OverpassPoiSource(List.of(primary), REQUEST_TIMEOUT, Set.of("amenity"), Duration.ZERO, Duration.ZERO)) {
            List<Poi> points = source.query(new BoundingBox(0, 0, 0.5, 0.5));
            assertEquals(Set.of(new Poi("node", 7, 0.1, 0.1, Map.of("name", "Node")),
                    new Poi("way", 7, 0.1, 0.1, Map.of())), Set.copyOf(points));
            assertEquals(2, points.size());
            assertTrue(queries.size() >= 4);
            List<double[]> tiles = new ArrayList<>();
            for (String query : queries) {
                assertTrue(query.contains("[timeout:25]"), query);
                assertTrue(query.contains("out center;"), query);
                Matcher matcher = BOX.matcher(query);
                assertTrue(matcher.find(), query);
                String[] coordinates = matcher.group(1).split(",");
                assertEquals(4, coordinates.length);
                double[] tile = new double[4];
                for (int i = 0; i < 4; i++) tile[i] = Double.parseDouble(coordinates[i]);
                assertTrue(tile[0] >= 0 && tile[1] >= 0 && tile[2] <= 0.5 && tile[3] <= 0.5);
                assertTrue(tile[2] > tile[0] && tile[2] - tile[0] <= 0.250000001);
                assertTrue(tile[3] > tile[1] && tile[3] - tile[1] <= 0.250000001);
                for (double[] other : tiles) {
                    assertTrue(tile[2] <= other[0] || other[2] <= tile[0]
                            || tile[3] <= other[1] || other[3] <= tile[1], "Tiles overlap");
                }
                tiles.add(tile);
            }
            assertEquals(0.25, tiles.stream().mapToDouble(t -> (t[2] - t[0]) * (t[3] - t[1])).sum(), 1e-9);
        }
    }

    /** Verifies retryable statuses exhaust the primary endpoint before fallback succeeds.
     * @throws Exception if a request fails
     */
    @Test
    void retriesTransientStatusesAndFallsBack() throws Exception {
        for (int status : List.of(502, 504, 429)) {
            primaryCalls.set(0);
            fallbackCalls.set(0);
            primaryStatus = status;
            try (var source = new OverpassPoiSource(List.of(primary, fallback), REQUEST_TIMEOUT, Set.of("amenity"), Duration.ZERO, Duration.ZERO)) {
                assertEquals(List.of(), source.query(SMALL_BOX));
                assertEquals(3, primaryCalls.get(), "status " + status);
                assertEquals(1, fallbackCalls.get(), "status " + status);
            }
        }
    }

    /** Verifies that all attempts are exhausted and an error is surfaced.
     * @throws Exception if setup fails
     */
    @Test
    void failsAfterRetriesOnAllEndpoints() throws Exception {
        primaryStatus = 502;
        fallbackStatus = 504;
        try (var source = new OverpassPoiSource(List.of(primary, fallback), REQUEST_TIMEOUT, Set.of("amenity"), Duration.ZERO, Duration.ZERO)) {
            assertThrows(IOException.class, () -> source.query(SMALL_BOX));
            assertEquals(3, primaryCalls.get());
            assertEquals(3, fallbackCalls.get());
        }
    }

    /** Verifies interruption stops a retry backoff instead of issuing another request.
     * @throws Exception if the worker cannot be coordinated
     */
    @Test
    void interruptedBackoffStopsRetrying() throws Exception {
        primaryStatus = 502;
        AtomicReference<Throwable> failure = new AtomicReference<>();
        try (var source = new OverpassPoiSource(List.of(primary), REQUEST_TIMEOUT, Set.of("amenity"), Duration.ofSeconds(30), Duration.ZERO)) {
            Thread worker = new Thread(() -> {
                try { source.query(SMALL_BOX); }
                catch (Throwable e) { failure.set(e); }
            });
            worker.start();
            try {
                assertTrue(firstResponse.await(5, TimeUnit.SECONDS));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (worker.getState() != Thread.State.TIMED_WAITING && System.nanoTime() < deadline) {
                    Thread.sleep(10);
                }
                assertEquals(Thread.State.TIMED_WAITING, worker.getState(), "worker did not enter backoff");
                worker.interrupt();
                worker.join(5000);
                assertFalse(worker.isAlive());
                assertInstanceOf(InterruptedException.class, failure.get());
                assertEquals(1, primaryCalls.get());
            } finally {
                worker.interrupt();
                worker.join(5000);
            }
        }
    }
}