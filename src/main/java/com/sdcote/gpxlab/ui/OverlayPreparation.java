package com.sdcote.gpxlab.ui;

import org.h2.util.json.JSONArray;
import org.h2.util.json.JSONNull;
import org.h2.util.json.JSONNumber;
import org.h2.util.json.JSONObject;
import org.h2.util.json.JSONString;
import org.h2.util.json.JSONStringSource;
import org.h2.util.json.JSONValidationTargetWithUniqueKeys;
import org.h2.util.json.JSONValue;
import org.h2.util.json.JSONValueTarget;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Prepares untrusted overlay data without depending on a map implementation. */
public final class OverlayPreparation {
    private OverlayPreparation() { }

    /** A WGS84 position; GeoJSON uses longitude before latitude. */
    public record Position(double longitude, double latitude) {
        public Position {
            if (!Double.isFinite(longitude) || !Double.isFinite(latitude)
                    || longitude < -180 || longitude > 180 || latitude < -90 || latitude > 90) {
                throw new IllegalArgumentException("Invalid WGS84 coordinate");
            }
        }
    }

    /** Reads GPX tracks as immutable segments, preserving track and segment order. */
    public static List<List<Position>> readGpxTracks(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        try (InputStream input = Files.newInputStream(path)) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            Element root = factory.newDocumentBuilder().parse(input).getDocumentElement();
            String ns = root.getNamespaceURI();
            if (!"gpx".equals(root.getLocalName()) || (ns != null && !ns.isEmpty()
                    && !ns.equals("http://www.topografix.com/GPX/1/1")
                    && !ns.equals("http://www.topografix.com/GPX/1/0"))) {
                throw new IllegalArgumentException("Not a GPX document");
            }
            List<List<Position>> segments = new ArrayList<>();
            for (Element track : children(root, "trk", ns)) {
                for (Element segment : children(track, "trkseg", ns)) {
                    List<Position> points = new ArrayList<>();
                    for (Element point : children(segment, "trkpt", ns)) {
                        if (!point.hasAttribute("lat") || !point.hasAttribute("lon")) {
                            throw new IllegalArgumentException("Track point is missing coordinates");
                        }
                        points.add(new Position(Double.parseDouble(point.getAttribute("lon")),
                                Double.parseDouble(point.getAttribute("lat"))));
                    }
                    segments.add(List.copyOf(points));
                }
            }
            return List.copyOf(segments);
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException("Could not securely parse GPX", e);
        }
    }

    private static List<Element> children(Element parent, String name, String namespace) {
        List<Element> result = new ArrayList<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element && name.equals(element.getLocalName())
                    && Objects.equals(namespace, element.getNamespaceURI())) result.add(element);
        }
        return result;
    }

    /** Validates GeoJSON and returns normalized JSON safe to embed in an HTML script element. */
    public static String prepareGeoJson(String json) {
        Objects.requireNonNull(json, "json");
        JSONValue value;
        try {
            JSONStringSource.parse(json, new JSONValidationTargetWithUniqueKeys());
            value = JSONStringSource.parse(json, new JSONValueTarget());
        } catch (IllegalStateException e) {
            throw new IllegalArgumentException("Invalid JSON", e);
        }
        validateObject(object(value), true);
        return value.toString().replace("<", "\\u003c").replace(">", "\\u003e")
                .replace("&", "\\u0026").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
    }

    private static void validateObject(JSONObject object, boolean topLevel) {
        JSONValue typeValue = object.getFirst("type");
        if (!(typeValue instanceof JSONString type)) throw invalid();
        switch (type.getString()) {
            case "FeatureCollection" -> {
                if (!topLevel) throw invalid();
                for (JSONValue feature : array(object.getFirst("features")).getArray()) {
                    JSONObject item = object(feature);
                    if (!(item.getFirst("type") instanceof JSONString s) || !s.getString().equals("Feature")) throw invalid();
                    validateObject(item, false);
                }
            }
            case "Feature" -> {
                JSONValue geometry = object.getFirst("geometry");
                if (geometry == null) throw invalid();
                if (!(geometry instanceof JSONNull)) validateGeometry(object(geometry));
                JSONValue properties = object.getFirst("properties");
                if (!(properties instanceof JSONObject) && !(properties instanceof JSONNull)) throw invalid();
            }
            default -> validateGeometry(object);
        }
    }

    private static void validateGeometry(JSONObject geometry) {
        if (!(geometry.getFirst("type") instanceof JSONString type)) throw invalid();
        switch (type.getString()) {
            case "GeometryCollection" -> {
                for (JSONValue child : array(geometry.getFirst("geometries")).getArray()) validateGeometry(object(child));
            }
            case "Point" -> position(geometry.getFirst("coordinates"));
            case "MultiPoint" -> positions(geometry.getFirst("coordinates"), 0, false);
            case "LineString" -> positions(geometry.getFirst("coordinates"), 2, false);
            case "MultiLineString" -> nested(geometry.getFirst("coordinates"), 1);
            case "Polygon" -> nested(geometry.getFirst("coordinates"), 2);
            case "MultiPolygon" -> nested(geometry.getFirst("coordinates"), 3);
            default -> throw invalid();
        }
    }

    private static void nested(JSONValue value, int depth) {
        for (JSONValue child : array(value).getArray()) {
            if (depth == 1) positions(child, 2, false);
            else if (depth == 2) positions(child, 4, true);
            else nested(child, depth - 1);
        }
    }

    private static void positions(JSONValue value, int minimum, boolean ring) {
        JSONArray points = array(value);
        if (points.length() < minimum) throw invalid();
        for (JSONValue point : points.getArray()) position(point);
        if (ring) {
            JSONArray first = array(points.getElement(0));
            JSONArray last = array(points.getElement(points.length() - 1));
            if (first.length() != last.length()) throw invalid();
            for (int i = 0; i < first.length(); i++) {
                if (((JSONNumber) first.getElement(i)).getBigDecimal()
                        .compareTo(((JSONNumber) last.getElement(i)).getBigDecimal()) != 0) throw invalid();
            }
        }
    }

    private static void position(JSONValue value) {
        JSONArray coordinates = array(value);
        if (coordinates.length() < 2) throw invalid();
        for (JSONValue coordinate : coordinates.getArray()) {
            if (!(coordinate instanceof JSONNumber number) || !Double.isFinite(number.getBigDecimal().doubleValue())) throw invalid();
        }
        new Position(((JSONNumber) coordinates.getElement(0)).getBigDecimal().doubleValue(),
                ((JSONNumber) coordinates.getElement(1)).getBigDecimal().doubleValue());
    }

    private static JSONObject object(JSONValue value) {
        if (value instanceof JSONObject object) return object;
        throw invalid();
    }

    private static JSONArray array(JSONValue value) {
        if (value instanceof JSONArray array) return array;
        throw invalid();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid GeoJSON");
    }
}