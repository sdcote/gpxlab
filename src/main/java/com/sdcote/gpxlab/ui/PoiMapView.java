package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.poi.Poi;
import coyote.commons.log.Log;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.web.WebView;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** A shared, non-modal map window. Calls may originate on any thread after JavaFX starts. */
public final class PoiMapView {
    private static Stage stage;
    private static WebView web;
    private static boolean ready;
    private static boolean resizePending;
    private static ViewState current;

    private PoiMapView() { }

    public static void show(Poi poi) { show(poi, null, 14); }

    static Poi toPoi(Entry entry) {
        var waypoint = entry.waypoint();
        return new Poi("waypoint", entry.id(), waypoint.getLatitude().doubleValue(),
                waypoint.getLongitude().doubleValue(),
                waypoint.getName().map(name -> Map.of("name", name)).orElseGet(Map::of));
    }

    public static void show(Poi poi, Window owner, int zoom) {
        display(new ViewState(poi, null, zoom), owner);
    }

    /** Displays GeoJSON, or just the POI if the data is invalid or empty. */
    public static void showGeoJson(Poi poi, Window owner, int zoom, String geoJson) {
        String overlay = null;
        if (geoJson != null && !geoJson.isBlank()) {
            try { overlay = OverlayPreparation.prepareGeoJson(geoJson); }
            catch (RuntimeException ex) { Log.warn("Ignoring invalid map GeoJSON: " + ex.getMessage()); }
        }
        display(new ViewState(poi, overlay, zoom), owner);
    }

    /** Reads GPX track segments from a file; invalid or unreadable files show the POI alone. */
    public static void showGpx(Poi poi, Window owner, int zoom, Path path) {
        String overlay = null;
        if (path != null) {
            try { overlay = tracksToGeoJson(OverlayPreparation.readGpxTracks(path)); }
            catch (Exception ex) { Log.warn("Ignoring invalid map GPX: " + ex.getMessage()); }
        }
        display(new ViewState(poi, overlay, zoom), owner);
    }

    static String tracksToGeoJson(List<List<OverlayPreparation.Position>> tracks) {
        StringBuilder json = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        boolean first = true;
        for (List<OverlayPreparation.Position> segment : tracks) {
            if (segment.isEmpty()) continue;
            if (!first) json.append(',');
            first = false;
            boolean single = segment.size() == 1;
            json.append("{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"")
                    .append(single ? "Point" : "LineString").append("\",\"coordinates\":");
            if (!single) json.append('[');
            for (int i = 0; i < segment.size(); i++) {
                if (i > 0) json.append(',');
                var point = segment.get(i);
                json.append('[').append(point.longitude()).append(',').append(point.latitude()).append(']');
            }
            if (!single) json.append(']');
            json.append("}}");
        }
        return first ? null : json.append("]}").toString();
    }

    record ViewState(Poi poi, String overlay, int zoom) {
        ViewState {
            Objects.requireNonNull(poi, "poi");
            if (zoom < 0 || zoom > 19) throw new IllegalArgumentException("Zoom must be between 0 and 19");
        }
        String title() { return poi.tags().getOrDefault("name", "POI " + poi.id()); }
        String script() {
            return "showPoint(" + poi.latitude() + "," + poi.longitude() + ",'" + encode(title()) + "','"
                    + encode(overlay == null ? "" : overlay) + "'," + zoom + ")";
        }
    }

    private static String encode(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void display(ViewState state, Window owner) {
        Runnable task = () -> {
            current = state;
            if (stage == null) create(owner);
            stage.setTitle(state.title() + (state.overlay() == null ? "" : " — overlay"));
            stage.show();
            stage.toFront();
            scheduleRender(web);
        };
        if (Platform.isFxApplicationThread()) task.run(); else Platform.runLater(task);
    }

    private static void create(Window owner) {
        stage = new Stage();
        if (owner != null) stage.initOwner(owner);
        stage.setMinWidth(320);
        stage.setMinHeight(240);
        web = new WebView();
        web.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        stage.setScene(new Scene(new BorderPane(web), 520, 400));
        stage.getScene().addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ESCAPE) {
                stage.close();
                event.consume();
            }
        });
        stage.setOnHidden(event -> { stage = null; web = null; ready = false; resizePending = false; });
        WebView view = web;
        view.widthProperty().addListener((observable, oldSize, newSize) -> scheduleResize(view));
        view.heightProperty().addListener((observable, oldSize, newSize) -> scheduleResize(view));
        view.getEngine().getLoadWorker().stateProperty().addListener((observable, oldState, state) -> {
            if (view != web) return;
            if (state == Worker.State.SUCCEEDED) { ready = true; scheduleRender(view); }
            else if (state == Worker.State.FAILED) Log.warn("Could not load POI map page");
        });
        view.getEngine().load(Objects.requireNonNull(PoiMapView.class.getResource("poi-map.html")).toExternalForm());
    }

    private static void scheduleResize(WebView view) {
        if (resizePending) return;
        resizePending = true;
        Platform.runLater(() -> {
            if (view == web) resizePending = false;
            if (view != web || !ready || !stage.isShowing()) return;
            try { view.getEngine().executeScript("resizeMap()"); }
            catch (RuntimeException ex) { Log.warn("Could not resize POI map: " + ex.getMessage()); }
        });
    }

    private static void scheduleRender(WebView view) {
        Platform.runLater(() -> {
            if (view != web || !ready || !stage.isShowing()) return;
            render();
        });
    }

    private static void render() {
        try {
            Object rendered = web.getEngine().executeScript(current.script());
            stage.setTitle(current.title() + (Boolean.TRUE.equals(rendered) ? " — overlay" : ""));
        }
        catch (RuntimeException ex) { Log.warn("Could not update POI map: " + ex.getMessage()); }
    }
}