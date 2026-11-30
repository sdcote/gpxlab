package com.sdcote.gpxlab.poi;

import coyote.commons.log.Log;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** An Overpass API source for OSM nodes, ways and relations with selected POI tags.
 * Ways and relations are represented by their Overpass bounding-box centers.
 */
public final class OverpassPoiSource implements PoiSource {
    public static final URI DEFAULT_ENDPOINT = URI.create("https://overpass-api.de/api/interpreter");
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);
    public static final Set<String> DEFAULT_TAGS = Set.of("amenity", "tourism", "historic", "natural", "leisure", "shop");
    private static final List<URI> PUBLIC_ENDPOINTS = List.of(DEFAULT_ENDPOINT,
            URI.create("https://overpass.private.coffee/api/interpreter"),
            URI.create("https://maps.mail.ru/osm/tools/overpass/api/interpreter"));
    private static final double TILE_DEGREES = 0.25;
    private static final int ATTEMPTS = 3;

    private final List<URI> endpoints;
    private final Duration timeout;
    private final Duration retryDelay;
    private final Duration throttleDelay;
    private final List<String> tags;
    private final HttpClient client;
    private volatile boolean closed;

    /** Creates a source using the public endpoint and common POI tag keys. */
    public OverpassPoiSource() {
        this(PUBLIC_ENDPOINTS, DEFAULT_TIMEOUT, DEFAULT_TAGS, Duration.ofSeconds(5), Duration.ofSeconds(1));
    }

    /** Creates a source with an endpoint, request timeout and ORed OSM tag keys.
     *
     * @param endpoint HTTP or HTTPS Overpass interpreter URI
     * @param timeout positive connection and request timeout
     * @param tagKeys nonempty set of OSM tag keys; keys are restricted to letters, digits, colon, underscore and hyphen
     * @throws IllegalArgumentException if the configuration is invalid
     * @throws NullPointerException if a parameter is null
     */
    public OverpassPoiSource(URI endpoint, Duration timeout, Set<String> tagKeys) {
        this(List.of(Objects.requireNonNull(endpoint, "endpoint")), timeout, tagKeys, Duration.ofSeconds(5), Duration.ofSeconds(1));
    }

    /** Creates a source with explicit endpoints and pacing, primarily for controlled deployments and tests.
     * @param endpoints ordered interpreter endpoints
     * @param timeout connection and request timeout
     * @param tagKeys POI tag keys
     * @param retryDelay initial backoff duration
     * @param throttleDelay delay between tiles
     * @throws IllegalArgumentException if the configuration is invalid
     * @throws NullPointerException if a parameter or endpoint is null
     */
    OverpassPoiSource(List<URI> endpoints, Duration timeout, Set<String> tagKeys, Duration retryDelay, Duration throttleDelay) {
        this.endpoints = List.copyOf(endpoints);
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.retryDelay = Objects.requireNonNull(retryDelay, "retryDelay");
        this.throttleDelay = Objects.requireNonNull(throttleDelay, "throttleDelay");
        Objects.requireNonNull(tagKeys, "tagKeys");
        if (this.endpoints.isEmpty() || this.endpoints.stream().anyMatch(endpoint ->
                (!"http".equalsIgnoreCase(endpoint.getScheme()) && !"https".equalsIgnoreCase(endpoint.getScheme()))
                || endpoint.getHost() == null || endpoint.getFragment() != null)
                || timeout.isZero() || timeout.isNegative() || retryDelay.isNegative() || throttleDelay.isNegative()
                || tagKeys.isEmpty() || tagKeys.stream().anyMatch(key -> key == null || !key.matches("[A-Za-z0-9_:-]+"))) {
            throw new IllegalArgumentException("Invalid Overpass configuration");
        }
        this.tags = tagKeys.stream().sorted().toList();
        this.client = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    /** Queries bounded tiles using form-encoded POST requests and combines their XML results.
     * Duplicate elements on tile boundaries are returned only once. Transient errors are
     * retried with backoff and, when configured, subsequent endpoints are tried.
     *
     * @param bounds geographic area, not null
     * @return immutable POIs containing OSM IDs, types, coordinates and tags
     * @throws IOException on transport, server, or response errors
     * @throws InterruptedException if interrupted while sending a request or waiting
     * @throws IllegalStateException if this source is closed
     */
    @Override
    public List<Poi> query(BoundingBox bounds) throws IOException, InterruptedException {
        if (closed) throw new IllegalStateException("Source is closed");
        Objects.requireNonNull(bounds, "bounds");
        Map<String, Poi> points = new LinkedHashMap<>();
        boolean first = true;
        double south = bounds.south();
        do {
            double north = Math.min(bounds.north(), south + TILE_DEGREES);
            double west = bounds.west();
            do {
                double east = Math.min(bounds.east(), west + TILE_DEGREES);
                if (!first) Thread.sleep(throttleDelay);
                first = false;
                for (Poi poi : queryTile(new BoundingBox(south, west, north, east))) {
                    points.putIfAbsent(poi.type() + ":" + poi.id(), poi);
                }
                if (east == bounds.east()) break;
                west = east;
            } while (true);
            if (north == bounds.north()) break;
            south = north;
        } while (true);
        return List.copyOf(points.values());
    }

    /** Queries one tile, retrying transient failures and then trying the next mirror.
     * @param bounds tile bounds
     * @return points in the tile
     * @throws IOException if all attempts fail or the response is invalid
     * @throws InterruptedException if interrupted during a request or delay
     */
    private List<Poi> queryTile(BoundingBox bounds) throws IOException, InterruptedException {
        String box = bounds.south() + "," + bounds.west() + "," + bounds.north() + "," + bounds.east();
        StringBuilder query = new StringBuilder("[out:xml][timeout:25];(");
        for (String tag : tags) query.append("nwr[\"").append(tag).append("\"](").append(box).append(");");
        query.append(");out center;");
        String requestBody = "data=" + URLEncoder.encode(query.toString(), StandardCharsets.UTF_8);
        IOException failure = null;
        for (URI endpoint : endpoints) {
            for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
                HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(timeout)
                .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                .header("User-Agent", "GPXLab/0.1 (POI source)")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .build();
                Log.debug("Overpass POST " + endpoint + " tile " + box + " attempt " + attempt);
                if (Log.isLogging(Log.TRACE)) Log.trace("Overpass request " + endpoint + " body: " + requestBody);
                try {
                    HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
                    int status = response.statusCode();
                    Log.debug("Overpass response " + endpoint + " HTTP " + status + " bytes " + response.body().length);
                    if (Log.isLogging(Log.TRACE)) Log.trace("Overpass response " + endpoint + " HTTP " + status
                            + " body: " + new String(response.body(), StandardCharsets.UTF_8));
                    if (status == 200) return parse(new ByteArrayInputStream(response.body()));
                    failure = new IOException("Overpass HTTP status " + status + " from " + endpoint);
                    if (status != 429 && status != 502 && status != 504 && status != 408) throw failure;
                } catch (IOException ex) {
                    if (ex == failure) throw ex;
                    failure = ex;
                    Log.debug("Overpass request or response failed: " + endpoint, ex);
                }
                if (attempt < ATTEMPTS) Thread.sleep(retryDelay.multipliedBy(attempt));
            }
        }
        throw failure;
    }

    /** Parses a complete Overpass XML result, rejecting incomplete or malformed results.
     *
     * @param body response stream
     * @return immutable parsed points
     * @throws IOException if the response is invalid or reports an error
     */
    private static List<Poi> parse(InputStream body) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            Element root = factory.newDocumentBuilder().parse(body).getDocumentElement();
            if (!"osm".equals(root.getTagName())) throw new IOException("Invalid Overpass response root");
            List<Poi> result = new ArrayList<>();
            for (Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (!(node instanceof Element element)) continue;
                String type = element.getTagName();
                if ("remark".equals(type)) throw new IOException("Overpass error: " + element.getTextContent().trim());
                if (!Set.of("node", "way", "relation").contains(type)) continue;
                Element position = element;
                Map<String, String> attributes = new LinkedHashMap<>();
                for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
                    if (child instanceof Element value) {
                        if ("center".equals(value.getTagName())) position = value;
                        if ("tag".equals(value.getTagName())) attributes.put(value.getAttribute("k"), value.getAttribute("v"));
                    }
                }
                result.add(new Poi(type, Long.parseLong(element.getAttribute("id")),
                        Double.parseDouble(position.getAttribute("lat")), Double.parseDouble(position.getAttribute("lon")), attributes));
            }
            return List.copyOf(result);
        } catch (ParserConfigurationException | SAXException | IllegalArgumentException e) {
            throw new IOException("Invalid Overpass XML response", e);
        }
    }

    /** Closes the HTTP client; repeated calls have no effect. */
    @Override
    public void close() {
        if (!closed) {
            closed = true;
            client.close();
        }
    }
}