package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.poi.BoundingBox;
import coyote.commons.log.Log;
import javafx.application.Platform;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ChangeListener;
import javafx.concurrent.Worker;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ToolBar;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import javafx.scene.web.WebView;
import javafx.stage.Window;
import netscape.javascript.JSObject;

import java.util.Objects;

/** An embeddable Leaflet control for choosing one geographic bounding box. Use its JavaFX API on the FX thread. */
public final class BoundingBoxPicker extends BorderPane implements AutoCloseable {
    private static final String USER_AGENT = "GPXLab/0.1 (JavaFX bounding box picker)";
    private static final String LABEL_STYLE = "-fx-text-fill: #ffffff;";
    private static final String BUTTON_STYLE = "-fx-background-color: #3c3f41; -fx-text-fill: #ffffff;";

    private final WebView webView;
    private final ObjectProperty<BoundingBox> boundingBox;
    private final Label coordinates = new Label();
    private final Label status = new Label("Draw a rectangle using the map controls.");
    private final MapBridge bridge = new MapBridge();
    private boolean ready;
    private boolean disposed;
    private boolean resizePending;
    private final ChangeListener<BoundingBox> boundsListener = (observable, oldValue, newValue) -> {
        updateReadout(newValue);
        if (ready && !disposed) applyBounds(newValue, false);
    };
    private final ChangeListener<Worker.State> loadListener = (observable, oldState, state) -> onLoadState(state);
    private final ChangeListener<Number> resizeListener = (observable, oldValue, newValue) -> requestResize();
    private final ChangeListener<Scene> sceneListener = (observable, oldScene, newScene) -> observeScene(oldScene, newScene);
    private final ChangeListener<Window> windowListener = (observable, oldWindow, newWindow) -> observeWindow(oldWindow, newWindow);
    private final ChangeListener<Number> scaleListener = (observable, oldValue, newValue) -> requestResize();

    private Scene observedScene;
    private Window observedWindow;
    private final double initialLatitude;
    private final double initialLongitude;
    private final int initialZoom;

    /** Creates an empty picker centered at latitude/longitude zero. */
    public BoundingBoxPicker() {
        this(null, 0, 0, 2);
    }

    /** Creates a picker initialized with the supplied box, or empty when it is null. */
    public BoundingBoxPicker(BoundingBox initialBounds) {
        this(initialBounds, 0, 0, 2);
    }

    /** Creates an empty picker centered at the supplied position and zoom when no box is selected. */
    public BoundingBoxPicker(double centerLatitude, double centerLongitude, int zoom) {
        this(null, centerLatitude, centerLongitude, zoom);
    }

    private BoundingBoxPicker(BoundingBox initialBounds, double centerLatitude, double centerLongitude, int zoom) {
        requireFxThread();
        validateCenter(centerLatitude, centerLongitude, zoom);
        initialLatitude = centerLatitude;
        initialLongitude = centerLongitude;
        initialZoom = zoom;
        boundingBox = new SimpleObjectProperty<>(this, "boundingBox", initialBounds);
        coordinates.setStyle(LABEL_STYLE);
        coordinates.setWrapText(true);
        status.setStyle("-fx-text-fill: #b8b8b8;");
        status.setWrapText(true);

        Button clear = new Button("Clear box");
        clear.setStyle(BUTTON_STYLE);
        clear.setOnAction(event -> setBoundingBox(null));
        ToolBar toolbar = new ToolBar(clear);
        toolbar.setStyle("-fx-background-color: #2b2b2b; -fx-border-color: #3c3f41;");

        VBox footer = new VBox(4, coordinates, status);
        footer.setPadding(new Insets(8, 10, 8, 10));
        footer.setStyle("-fx-background-color: #2b2b2b; -fx-border-color: #3c3f41;");
        setTop(toolbar);
        setBottom(footer);
        setStyle("-fx-background-color: #2b2b2b;");

        webView = new WebView();
        webView.setMinSize(0, 0);
        webView.setPrefSize(800, 480);
        webView.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        webView.getEngine().setUserAgent(USER_AGENT);
        setCenter(webView);
        BorderPane.setAlignment(webView, Pos.CENTER);

        boundingBox.addListener(boundsListener);
        webView.widthProperty().addListener(resizeListener);
        webView.heightProperty().addListener(resizeListener);
        sceneProperty().addListener(sceneListener);
        webView.getEngine().getLoadWorker().stateProperty().addListener(loadListener);
        updateReadout(initialBounds);
        webView.getEngine().load(Objects.requireNonNull(
                BoundingBoxPicker.class.getResource("bounding-box-picker.html"), "Missing picker map page")
                .toExternalForm());
    }

    /** Returns the selected bounds. Must be called on the JavaFX application thread. */
    public BoundingBox getBoundingBox() {
        requireFxThread();
        return boundingBox.get();
    }

    /** Returns the observable selected bounds. Property access and mutation must be on the FX thread. */
    public ObjectProperty<BoundingBox> boundingBoxProperty() {
        requireFxThread();
        return boundingBox;
    }

    /** Sets or clears the selection; calls from other threads are marshalled to the JavaFX thread. */
    public void setBoundingBox(BoundingBox bounds) {
        if (Platform.isFxApplicationThread()) {
            if (!disposed) boundingBox.set(bounds);
        } else {
            Platform.runLater(() -> {
                if (!disposed) boundingBox.set(bounds);
            });
        }
    }

    /** Clears the active rectangle and emits a null selection. */
    public void clear() {
        setBoundingBox(null);
    }

    /** Requests a map layout refresh after showing or resizing the containing view. Must be called on the FX thread. */
    public void refreshMap() {
        requireFxThread();
        requestResize();
    }

    /** Releases WebView listeners and JavaScript references. This picker cannot be reused after disposal. */
    @Override
    public void close() {
        dispose();
    }

    /** Releases WebView listeners and JavaScript references. This picker cannot be reused after disposal. */
    public void dispose() {
        requireFxThread();
        if (disposed) return;
        disposed = true;
        ready = false;
        boundingBox.removeListener(boundsListener);
        webView.widthProperty().removeListener(resizeListener);
        webView.heightProperty().removeListener(resizeListener);
        sceneProperty().removeListener(sceneListener);
        webView.getEngine().getLoadWorker().stateProperty().removeListener(loadListener);
        observeScene(observedScene, null);
        if (observedWindow != null) observeWindow(observedWindow, null);
        try {
            Object window = webView.getEngine().executeScript("window");
            if (window instanceof JSObject jsWindow) jsWindow.setMember("boundingBoxBridge", null);
        } catch (RuntimeException ignored) {
            // The page may not have finished loading.
        }
        webView.getEngine().getLoadWorker().cancel();
        webView.getEngine().load("about:blank");
    }

    static BoundingBox fromMapBounds(double south, double west, double north, double east) {
        return new BoundingBox(south, west, north, east);
    }

    static String formatCoordinate(double coordinate) {
        return Double.toString(coordinate);
    }

    private static void validateCenter(double latitude, double longitude, int zoom) {
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180
                || zoom < 0 || zoom > 19) {
            throw new IllegalArgumentException("Center must be WGS84 and zoom must be between 0 and 19");
        }
    }

    private static void requireFxThread() {
        if (!Platform.isFxApplicationThread()) {
            throw new IllegalStateException("Use BoundingBoxPicker on the JavaFX application thread");
        }
    }

    private void updateReadout(BoundingBox bounds) {
        coordinates.setText(bounds == null ? "No bounding box selected"
                : "Min latitude: " + formatCoordinate(bounds.south())
                + "    Min longitude: " + formatCoordinate(bounds.west())
                + "    Max latitude: " + formatCoordinate(bounds.north())
                + "    Max longitude: " + formatCoordinate(bounds.east()));
        status.setText(bounds == null ? "Draw a rectangle using the map controls."
                : "Resize the rectangle with the edit control, or clear it to start again.");
    }

    private void onLoadState(Worker.State state) {
        if (disposed) return;
        if (state == Worker.State.SUCCEEDED) {
            try {
                JSObject window = (JSObject) webView.getEngine().executeScript("window");
                window.setMember("boundingBoxBridge", bridge);
                Object available = webView.getEngine().executeScript("mapAvailable()");
                if (!Boolean.TRUE.equals(available)) {
                    status.setText("The map could not be initialized. Check your internet connection.");
                    return;
                }
                ready = true;
                BoundingBox current = boundingBox.get();
                if (current == null) {
                    webView.getEngine().executeScript("setInitialView(" + formatCoordinate(initialLatitude) + ","
                            + formatCoordinate(initialLongitude) + "," + initialZoom + ")");
                } else {
                    applyBounds(current, true);
                }
                requestResize();
            } catch (RuntimeException ex) {
                status.setText("The map could not be initialized. Check your internet connection.");
                Log.warn("Could not initialize bounding box map: " + ex.getMessage());
            }
        } else if (state == Worker.State.FAILED) {
            status.setText("The map could not be loaded. Check your internet connection.");
            Log.warn("Could not load bounding box picker page");
        }
    }

    private void applyBounds(BoundingBox bounds, boolean fit) {
        if (!ready || disposed) return;
        String argument = bounds == null ? "null"
                : "{south:" + formatCoordinate(bounds.south()) + ",west:" + formatCoordinate(bounds.west())
                + ",north:" + formatCoordinate(bounds.north()) + ",east:" + formatCoordinate(bounds.east()) + "}";
        try {
            Object applied = webView.getEngine().executeScript("setBoundingBox(" + argument + "," + fit + ")");
            if (!Boolean.TRUE.equals(applied)) status.setText("The map could not display this bounding box.");
        } catch (RuntimeException ex) {
            Log.warn("Could not update bounding box map: " + ex.getMessage());
        }
    }

    private void requestResize() {
        if (disposed || !ready || resizePending) return;
        resizePending = true;
        Platform.runLater(() -> {
            resizePending = false;
            if (disposed || !ready) return;
            try {
                webView.getEngine().executeScript("resizeMap()");
            } catch (RuntimeException ex) {
                Log.warn("Could not resize bounding box map: " + ex.getMessage());
            }
        });
    }

    private void observeScene(Scene oldScene, Scene newScene) {
        if (oldScene != null) oldScene.windowProperty().removeListener(windowListener);
        observedScene = newScene;
        if (newScene != null) {
            newScene.windowProperty().addListener(windowListener);
            observeWindow(null, newScene.getWindow());
        } else if (observedWindow != null) {
            observeWindow(observedWindow, null);
        }
        requestResize();
    }

    private void observeWindow(Window oldWindow, Window newWindow) {
        Window previous = oldWindow == null ? observedWindow : oldWindow;
        if (previous != null) {
            previous.outputScaleXProperty().removeListener(scaleListener);
            previous.outputScaleYProperty().removeListener(scaleListener);
        }
        observedWindow = newWindow;
        if (newWindow != null) {
            newWindow.outputScaleXProperty().addListener(scaleListener);
            newWindow.outputScaleYProperty().addListener(scaleListener);
            requestResize();
        }
    }

    public final class MapBridge {
        public void onBoxChanged(double south, double west, double north, double east) {
            final BoundingBox selection;
            try {
                selection = fromMapBounds(south, west, north, east);
            } catch (IllegalArgumentException ex) {
                onFxThread(() -> {
                    if (!disposed) status.setText("The map returned invalid coordinates; the selection was ignored.");
                });
                return;
            }
            onFxThread(() -> {
                if (!disposed) boundingBox.set(selection);
            });
        }

        public void onBoxCleared() {
            onFxThread(() -> {
                if (!disposed) boundingBox.set(null);
            });
        }
    }

    private void onFxThread(Runnable action) {
        if (Platform.isFxApplicationThread()) action.run(); else Platform.runLater(action);
    }
}