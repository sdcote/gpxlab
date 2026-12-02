package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import io.jenetics.jpx.GPX;
import io.jenetics.jpx.WayPoint;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/** Serializes repository results in their supplied order for copying or saving. */
public final class PointExport {
    private PointExport() { }

    /** Supported export formats. */
    public enum Format { GPX, GEOJSON, CSV, YAML }

    /** Returns a complete document for the supplied entries. */
    public static String serialize(List<Entry> entries, Format format) throws IOException {
        entries = List.copyOf(entries);
        return switch (Objects.requireNonNull(format, "format")) {
            case GPX -> gpx(entries);
            case GEOJSON -> geojson(entries);
            case CSV -> csv(entries);
            case YAML -> yaml(entries);
        };
    }

    private static String gpx(List<Entry> entries) throws IOException {
        GPX.Builder builder = GPX.builder();
        entries.forEach(entry -> builder.addWayPoint(entry.waypoint()));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        GPX.Writer.DEFAULT.write(builder.build(), output);
        return output.toString(StandardCharsets.UTF_8);
    }

    private static String geojson(List<Entry> entries) {
        StringBuilder out = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            WayPoint p = entry.waypoint();
            if (i > 0) out.append(',');
            out.append("{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[")
                    .append(p.getLongitude().doubleValue()).append(',').append(p.getLatitude().doubleValue());
            p.getElevation().ifPresent(e -> out.append(',').append(e.doubleValue()));
            out.append("]},\"properties\":{\"id\":").append(entry.id())
                    .append(",\"name\":").append(quoted(p.getName().orElse(null)))
                    .append(",\"comment\":").append(quoted(p.getComment().orElse(null)))
                    .append(",\"description\":").append(quoted(p.getDescription().orElse(null)))
                    .append(",\"source\":").append(quoted(p.getSource().orElse(null)))
                    .append(",\"symbol\":").append(quoted(p.getSymbol().orElse(null)))
                    .append(",\"region\":").append(quoted(entry.region())).append("}}");
        }
        return out.append("]}").toString();
    }

    private static String csv(List<Entry> entries) {
        StringBuilder out = new StringBuilder("id,latitude,longitude,elevation,name,comment,description,source,symbol,region\r\n");
        for (Entry entry : entries) {
            WayPoint p = entry.waypoint();
            out.append(entry.id()).append(',').append(p.getLatitude().doubleValue()).append(',')
                    .append(p.getLongitude().doubleValue()).append(',')
                    .append(p.getElevation().map(e -> Double.toString(e.doubleValue())).orElse(""));
            for (String value : new String[]{p.getName().orElse(null), p.getComment().orElse(null),
                    p.getDescription().orElse(null), p.getSource().orElse(null), p.getSymbol().orElse(null),
                    entry.region()}) {
                out.append(',').append(csvField(value));
            }
            out.append("\r\n");
        }
        return out.toString();
    }

    private static String csvField(String value) {
        if (value == null) return "";
        if (value.indexOf(',') >= 0 || value.indexOf('"') >= 0 || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            return '"' + value.replace("\"", "\"\"") + '"';
        }
        return value;
    }

    private static String yaml(List<Entry> entries) {
        if (entries.isEmpty()) return "waypoints: []\n";
        StringBuilder out = new StringBuilder("waypoints:\n");
        for (Entry entry : entries) {
            WayPoint p = entry.waypoint();
            out.append("  - type: ").append(quoted(p.getSymbol().orElse(null)))
                    .append("\n    name: ").append(quoted(p.getName().orElse(null)))
                    .append("\n    lat: ").append(p.getLatitude().doubleValue())
                    .append("\n    lon: ").append(p.getLongitude().doubleValue())
                    .append("\n    note: ").append(quoted(p.getComment().orElse(null))).append('\n');
        }
        return out.toString();
    }

    // JSON string literals are also valid YAML double-quoted scalars.
    private static String quoted(String value) {
        if (value == null) return "null";
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20 || c == 0x7f || c == 0x85 || c == 0x2028 || c == 0x2029) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else out.append(c);
                }
            }
        }
        return out.append('"').toString();
    }
}