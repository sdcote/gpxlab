package com.sdcote.gpxlab;

import com.sdcote.gpxlab.poi.BoundingBox;
import com.sdcote.gpxlab.ui.GetPointsParametersDialog.Parameters;
import coyote.commons.cfg.Config;
import coyote.commons.dataframe.DataFrame;
import coyote.commons.log.Log;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/** Persistence for the Get Points dialog; saving to disk remains the caller's responsibility. */
public record GetPointsSettings(String name, String description, String comment, String region, String symbol, List<String> tags, List<String> collections,
                                BoundingBox bounds) {
    private static final String SECTION = "GetPoints";
    private static final String PREFIX = "gpxlab:utf8:";
    private static final List<String> KEYS = List.of("name", "description", "comment", "region", "symbol", "tags", "collections",
            "minLat", "minLon", "maxLat", "maxLon");

    public GetPointsSettings {
        tags = List.copyOf(tags);
        collections = List.copyOf(collections);
    }

    /** Creates settings without text filters, for existing callers. */
    public GetPointsSettings(String region, String symbol, List<String> tags, List<String> collections, BoundingBox bounds) {
        this(null, null, null, region, symbol, tags, collections, bounds);
    }

    /** Loads remembered criteria, or empty defaults if no configuration is present. */
    public static GetPointsSettings load(Config config) {
        if (config == null || !(config.get(SECTION) instanceof DataFrame frame)) {
            return new GetPointsSettings(null, null, List.of(), List.of(), null);
        }
        Config section = new Config(frame);
        BoundingBox bounds = null;
        try {
            String minLat = section.getString("minLat");
            String minLon = section.getString("minLon");
            String maxLat = section.getString("maxLat");
            String maxLon = section.getString("maxLon");
            if (minLat != null && minLon != null && maxLat != null && maxLon != null) {
                bounds = new BoundingBox(Double.parseDouble(minLat), Double.parseDouble(minLon),
                        Double.parseDouble(maxLat), Double.parseDouble(maxLon));
            }
        } catch (IllegalArgumentException ex) {
            Log.append(Log.WARN_EVENTS, "Ignoring invalid saved Get Points bounding box");
        }
        return new GetPointsSettings(optional(decode(section.getString("name"))),
                optional(decode(section.getString("description"))), optional(decode(section.getString("comment"))),
                optional(decode(section.getString("region"))),
                optional(decode(section.getString("symbol"))), readNames(section.get("tags")),
                readNames(section.get("collections")), bounds);
    }

    /** Stores confirmed criteria in the supplied configuration, preserving unrelated values. */
    public static void save(Config config, Parameters parameters) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(parameters, "parameters");
        Config section = config.get(SECTION) instanceof DataFrame frame ? new Config(frame) : new Config();
        KEYS.forEach(section::removeAll);
        if (parameters.name() != null) section.put("name", encode(parameters.name()));
        if (parameters.description() != null) section.put("description", encode(parameters.description()));
        if (parameters.comment() != null) section.put("comment", encode(parameters.comment()));
        if (parameters.region() != null) section.put("region", encode(parameters.region()));
        if (parameters.symbol() != null) section.put("symbol", encode(parameters.symbol()));
        writeNames(section, "tags", parameters.tags());
        writeNames(section, "collections", parameters.collections());
        BoundingBox box = parameters.bounds();
        if (box != null) {
            section.put("minLat", Double.toString(box.south()));
            section.put("minLon", Double.toString(box.west()));
            section.put("maxLat", Double.toString(box.north()));
            section.put("maxLon", Double.toString(box.east()));
        }
        config.removeAll(SECTION);
        config.put(SECTION, section);
    }

    private static void writeNames(Config section, String key, List<String> names) {
        if (names.isEmpty()) return;
        Config values = new Config();
        values.setArrayBias(true);
        names.stream().map(GetPointsSettings::encode).forEach(values::add);
        section.put(key, values);
    }

    private static List<String> readNames(Object value) {
        List<String> names = new ArrayList<>();
        if (value instanceof DataFrame frame) {
            for (int i = 0; i < frame.getFieldCount(); i++) add(names, frame.getField(i).getObjectValue());
        } else if (value instanceof Object[] values) {
            for (Object item : values) add(names, item);
        } else if (value != null) {
            for (String line : value.toString().split("\\R")) add(names, line);
        }
        return List.copyOf(new LinkedHashSet<>(names));
    }

    private static void add(List<String> names, Object value) {
        if (value != null) {
            String name = optional(decode(value.toString()));
            if (name != null) names.add(name);
        }
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String encode(String value) {
        if (value.startsWith(PREFIX) || value.chars().anyMatch(character -> character > 0x7f)) {
            return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
        }
        return value;
    }

    private static String decode(String value) {
        if (value == null || !value.startsWith(PREFIX)) return value;
        try {
            return new String(Base64.getUrlDecoder().decode(value.substring(PREFIX.length())), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            Log.append(Log.WARN_EVENTS, "Ignoring malformed encoded Get Points setting");
            return value;
        }
    }
}