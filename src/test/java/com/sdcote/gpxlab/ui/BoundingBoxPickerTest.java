package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.poi.BoundingBox;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.web.WebView;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class BoundingBoxPickerTest {
    @BeforeAll
    static void startJavaFx() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        try {
            Platform.startup(() -> {
                Platform.setImplicitExit(false);
                started.countDown();
            });
            assertTrue(started.await(10, TimeUnit.SECONDS), "JavaFX toolkit did not start");
        } catch (IllegalStateException alreadyStarted) {
            onFxThread(() -> {
                Platform.setImplicitExit(false);
                return null;
            });
        }
    }


    @Test
    void boundingBoxRejectsInvalidWgs84CoordinatesAndAcceptsDegenerateBoxes() {
        assertThrows(IllegalArgumentException.class, () -> new BoundingBox(Double.NaN, 0, 1, 2));
        assertThrows(IllegalArgumentException.class, () -> new BoundingBox(0, 0, Double.POSITIVE_INFINITY, 2));
        assertThrows(IllegalArgumentException.class, () -> new BoundingBox(-91, 0, 1, 2));
        assertThrows(IllegalArgumentException.class, () -> new BoundingBox(0, -181, 1, 2));
        assertThrows(IllegalArgumentException.class, () -> new BoundingBox(1, 0, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> new BoundingBox(0, 2, 1, -2));
        assertDoesNotThrow(() -> new BoundingBox(90, 180, 90, 180));
    }

    @Test
    void convertsAndFormatsMapCoordinatesWithoutSwappingOrRounding() {
        BoundingBox box = BoundingBoxPicker.fromMapBounds(-12.125, -179.75, 45.987654321, 180);
        assertEquals(-12.125, box.south());
        assertEquals(-179.75, box.west());
        assertEquals(45.987654321, box.north());
        assertEquals(180, box.east());
        assertEquals("45.987654321", BoundingBoxPicker.formatCoordinate(box.north()));
        assertEquals(box.north(), Double.parseDouble(BoundingBoxPicker.formatCoordinate(box.north())));
        assertThrows(IllegalArgumentException.class,
                () -> BoundingBoxPicker.fromMapBounds(2, 170, 3, -170));
    }

    @Test
    void parsesOptionalBoundsAndRejectsPartialOrInvalidCoordinates() {
        assertNull(GetPointsParametersDialog.parseBounds("", " ", "", ""));
        assertEquals(new BoundingBox(-10, -20, 30, 40),
                GetPointsParametersDialog.parseBounds("-10", "-20", "30", "40"));
        assertThrows(IllegalArgumentException.class,
                () -> GetPointsParametersDialog.parseBounds("-10", "", "30", "40"));
        assertThrows(IllegalArgumentException.class,
                () -> GetPointsParametersDialog.parseBounds(" ", "-20", "30", "40"));
        assertThrows(IllegalArgumentException.class,
                () -> GetPointsParametersDialog.parseBounds("10", "20", "0", "40"));
    }

    @Test
    void getPointsDialogWarnsForPartialBoundsDisablesExecuteAndClearsAllCoordinates() throws Exception {
        GetPointsParametersDialog dialog = onFxThread(() -> new GetPointsParametersDialog(
                null, "region", null, List.of(), List.of(), null));
        DialogPane pane = onFxThread(dialog::getDialogPane);
        TextField minLat = findById(pane.getContent(), "min-latitude", TextField.class);
        TextField minLon = findById(pane.getContent(), "min-longitude", TextField.class);
        TextField maxLat = findById(pane.getContent(), "max-latitude", TextField.class);
        TextField maxLon = findById(pane.getContent(), "max-longitude", TextField.class);
        Label warning = findById(pane.getContent(), "validation-message", Label.class);
        Button clear = findById(pane.getContent(), "clear-bounds", Button.class);
        Button execute = (Button) pane.lookupButton(pane.getButtonTypes().get(0));

        assertFalse(onFxThread(execute::isDisabled));
        onFxThread(() -> {
            minLat.setText(" ");
            return null;
        });
        assertFalse(onFxThread(execute::isDisabled), "Whitespace-only coordinates count as empty");

        onFxThread(() -> {
            minLat.setText("-1");
            return null;
        });
        assertTrue(onFxThread(execute::isDisabled));
        assertEquals("Enter all four bounding box coordinates, or leave all four blank.",
                onFxThread(warning::getText));

        onFxThread(() -> {
            minLon.setText("-2");
            maxLat.setText("3");
            maxLon.setText("4");
            return null;
        });
        assertFalse(onFxThread(execute::isDisabled));
        assertEquals("", onFxThread(warning::getText));

        onFxThread(() -> {
            maxLat.setText("91");
            return null;
        });
        assertTrue(onFxThread(execute::isDisabled));
        assertEquals("Enter valid, ordered bounding box coordinates.", onFxThread(warning::getText));
        onFxThread(() -> {
            maxLat.setText("3");
            return null;
        });
        assertFalse(onFxThread(execute::isDisabled));

        onFxThread(() -> {
            maxLon.clear();
            return null;
        });
        assertTrue(onFxThread(execute::isDisabled));

        onFxThread(() -> {
            clear.fire();
            return null;
        });
        assertEquals("", onFxThread(minLat::getText));
        assertEquals("", onFxThread(minLon::getText));
        assertEquals("", onFxThread(maxLat::getText));
        assertEquals("", onFxThread(maxLon::getText));
        assertFalse(onFxThread(execute::isDisabled), "Other valid criteria remain usable without a box");
    }

    @Test
    void getPointsMapActionPrefillsAppliesAndPreservesFieldsWhenCanceled() throws Exception {
        BoundingBox initial = new BoundingBox(-1, -2, 3, 4);
        BoundingBox selected = new BoundingBox(5, 6, 7, 8);
        GetPointsParametersDialog dialog = onFxThread(() -> new GetPointsParametersDialog(
                null, "region", null, List.of(), List.of(), initial));
        DialogPane pane = onFxThread(dialog::getDialogPane);
        TextField minLat = findById(pane.getContent(), "min-latitude", TextField.class);
        TextField minLon = findById(pane.getContent(), "min-longitude", TextField.class);
        TextField maxLat = findById(pane.getContent(), "max-latitude", TextField.class);
        TextField maxLon = findById(pane.getContent(), "max-longitude", TextField.class);

        interactWithPicker(dialog, initial, selected, true);
        assertEquals("5.0", onFxThread(minLat::getText));
        assertEquals("6.0", onFxThread(minLon::getText));
        assertEquals("7.0", onFxThread(maxLat::getText));
        assertEquals("8.0", onFxThread(maxLon::getText));

        interactWithPicker(dialog, selected, null, false);
        assertEquals("5.0", onFxThread(minLat::getText));
        assertEquals("6.0", onFxThread(minLon::getText));
        assertEquals("7.0", onFxThread(maxLat::getText));
        assertEquals("8.0", onFxThread(maxLon::getText));
    }

    @Test
    void dialogApplyAvailabilityTracksItsSelection() throws Exception {
        BoundingBoxPickerDialog dialog = onFxThread(() ->
                new BoundingBoxPickerDialog(null, new BoundingBox(-1, -2, 3, 4)));
        Button apply = onFxThread(() -> (Button) dialog.getDialogPane()
                .lookupButton(dialog.getDialogPane().getButtonTypes().get(0)));
        assertFalse(onFxThread(apply::isDisabled));
        onFxThread(() -> {
            dialog.picker().clear();
            return null;
        });
        assertTrue(onFxThread(apply::isDisabled));
        onFxThread(() -> {
            dialog.picker().dispose();
            return null;
        });
    }

    @Test
    void marshalsSelectionUpdatesAndIgnoresLateBridgeEventsAfterDisposal() throws Exception {
        BoundingBoxPicker picker = onFxThread(BoundingBoxPicker::new);
        BoundingBox first = new BoundingBox(-1, -2, 3, 4);
        BoundingBox second = new BoundingBox(5, 6, 7, 8);
        assertThrows(IllegalStateException.class, picker::getBoundingBox);

        picker.setBoundingBox(first);
        WebView webView = onFxThread(() -> (WebView) picker.getCenter());
        CountDownLatch pageLoaded = new CountDownLatch(1);
        onFxThread(() -> {
            var worker = webView.getEngine().getLoadWorker();
            if (worker.getState() == Worker.State.SUCCEEDED || worker.getState() == Worker.State.FAILED) {
                pageLoaded.countDown();
            } else {
                worker.stateProperty().addListener((observable, oldState, state) -> {
                    if (state == Worker.State.SUCCEEDED || state == Worker.State.FAILED) pageLoaded.countDown();
                });
            }
            return null;
        });
        assertTrue(pageLoaded.await(10, TimeUnit.SECONDS), "Picker map page did not finish loading");
        assertEquals(Worker.State.SUCCEEDED, onFxThread(() -> webView.getEngine().getLoadWorker().getState()));
        assertEquals(Boolean.TRUE, onFxThread(() -> webView.getEngine().executeScript("mapAvailable()")));
        assertEquals(Boolean.TRUE, onFxThread(() -> webView.getEngine().executeScript(
                "activeBox !== null && activeBox.getBounds().getSouth() === -1 && activeBox.getBounds().getEast() === 4")));

        BoundingBoxPicker.MapBridge bridge = onFxThread(() -> picker.new MapBridge());
        onFxThread(() -> {
            webView.getEngine().executeScript("window.boundingBoxBridge.onBoxChanged(5, 6, 7, 8)");
            return null;
        });
        onFxThread(() -> {
            assertEquals(second, picker.getBoundingBox());
            picker.dispose();
            return null;
        });

        bridge.onBoxChanged(-20, -30, 40, 50);
        picker.setBoundingBox(null);
        onFxThread(() -> {
            assertEquals(second, picker.getBoundingBox());
            return null;
        });
    }

    @Test
    void mapPageLoadsToolbarSpritesForNormalAndRetinaAndReportsRectangleEvents() throws Exception {
        String page;
        try (InputStream input = BoundingBoxPicker.class.getResourceAsStream("bounding-box-picker.html")) {
            assertNotNull(input);
            page = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        String drawCss;
        try (InputStream input = BoundingBoxPicker.class.getResourceAsStream("leaflet-draw/leaflet.draw.css")) {
            assertNotNull(input);
            drawCss = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(page.contains("leaflet/leaflet.js"));
        assertTrue(page.contains("leaflet-draw/leaflet.draw.js"));
        assertTrue(page.contains("L.Draw.Event.CREATED"));
        assertTrue(page.contains("L.Draw.Event.EDITED"));
        assertTrue(page.contains("L.Draw.Event.DELETED"));
        assertTrue(drawCss.contains("background-image:url('images/spritesheet.png')"));
        assertTrue(drawCss.contains("background-image:url('images/spritesheet-2x.png')"));
        assertFalse(drawCss.contains("spritesheet.svg"));
        assertNotNull(BoundingBoxPicker.class.getResource("leaflet/leaflet.js"));
        assertNotNull(BoundingBoxPicker.class.getResource("leaflet/leaflet.css"));
        assertNotNull(BoundingBoxPicker.class.getResource("leaflet/images/marker-icon.png"));
        assertNotNull(BoundingBoxPicker.class.getResource("leaflet/images/marker-shadow.png"));
        assertNotNull(BoundingBoxPicker.class.getResource("leaflet-draw/leaflet.draw.js"));
        assertNotNull(BoundingBoxPicker.class.getResource("leaflet-draw/images/spritesheet.png"));
        assertNotNull(BoundingBoxPicker.class.getResource("leaflet-draw/images/spritesheet-2x.png"));

        BoundingBoxPicker picker = onFxThread(() -> new BoundingBoxPicker(new BoundingBox(-1, -2, 3, 4)));
        try {
            WebView webView = onFxThread(() -> (WebView) picker.getCenter());
            awaitPageLoad(webView);
            assertEquals(Worker.State.SUCCEEDED,
                    onFxThread(() -> webView.getEngine().getLoadWorker().getState()));
            assertEquals(Boolean.TRUE, onFxThread(() -> webView.getEngine().executeScript("mapAvailable()")));

            String normalSprites = toolbarSprites(webView, false);
            assertToolbarSprite(normalSprites, "rectangle", "spritesheet.png", 300, "-62px -2px", "-60px -1px");
            assertToolbarSprite(normalSprites, "edit", "spritesheet.png", 300, "-152px -2px", "-150px -1px");
            assertToolbarSprite(normalSprites, "delete", "spritesheet.png", 300, "-182px -2px", "-180px -1px");

            String retinaSprites = toolbarSprites(webView, true);
            assertToolbarSprite(retinaSprites, "rectangle", "spritesheet-2x.png", 600,
                    "-62px -2px", "-60px -1px");
            assertToolbarSprite(retinaSprites, "edit", "spritesheet-2x.png", 600,
                    "-152px -2px", "-150px -1px");
            assertToolbarSprite(retinaSprites, "delete", "spritesheet-2x.png", 600,
                    "-182px -2px", "-180px -1px");

            onFxThread(() -> {
                webView.getEngine().executeScript("var testBox = L.rectangle([[-5, -6], [7, 8]]);"
                        + "map.fire(L.Draw.Event.CREATED, {layer: testBox, layerType: 'rectangle'});");
                assertEquals(new BoundingBox(-5, -6, 7, 8), picker.getBoundingBox());
                webView.getEngine().executeScript("activeBox.setBounds(L.latLngBounds([[-10, -20], [30, 40]]));"
                        + "map.fire(L.Draw.Event.EDITED, {layers: L.featureGroup([activeBox])});");
                assertEquals(new BoundingBox(-10, -20, 30, 40), picker.getBoundingBox());
                webView.getEngine().executeScript("var deletedBox = activeBox; boxLayers.removeLayer(deletedBox);"
                        + "map.fire(L.Draw.Event.DELETED, {layers: L.featureGroup([deletedBox])});");
                assertNull(picker.getBoundingBox());
                return null;
            });
        } finally {
            onFxThread(() -> {
                picker.dispose();
                return null;
            });
        }
    }

    private static void awaitPageLoad(WebView webView) throws Exception {
        CountDownLatch pageLoaded = new CountDownLatch(1);
        onFxThread(() -> {
            var worker = webView.getEngine().getLoadWorker();
            if (worker.getState() == Worker.State.SUCCEEDED || worker.getState() == Worker.State.FAILED) {
                pageLoaded.countDown();
            } else {
                worker.stateProperty().addListener((observable, oldState, state) -> {
                    if (state == Worker.State.SUCCEEDED || state == Worker.State.FAILED) pageLoaded.countDown();
                });
            }
            return null;
        });
        assertTrue(pageLoaded.await(10, TimeUnit.SECONDS), "Picker map page did not finish loading");
    }

    private static String toolbarSprites(WebView webView, boolean retina) throws Exception {
        String script = """
                (function(retina) {
                  var container = map.getContainer();
                  if (retina) container.classList.add('leaflet-retina');
                  else container.classList.remove('leaflet-retina');
                  var controls = [
                    ['rectangle', '.leaflet-draw-draw-rectangle'],
                    ['edit', '.leaflet-draw-edit-edit'],
                    ['delete', '.leaflet-draw-edit-remove']
                  ];
                  return controls.map(function(control) {
                    var button = document.querySelector(control[1]);
                    if (!button) return control[0] + '|missing';
                    var style = window.getComputedStyle(button);
                    var imageUrl = style.backgroundImage.slice(4, -1).replace(/^['\"]|['\"]$/g, '');
                    var image = new Image();
                    image.src = imageUrl;
                    return [control[0], image.src, image.complete, image.naturalWidth,
                      style.backgroundSize, style.backgroundPosition].join('|');
                  }).join('\\n');
                })(%s)
                """.formatted(retina);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        String report;
        do {
            report = onFxThread(() -> (String) webView.getEngine().executeScript(script));
            if (!report.contains("|false|0|")) return report;
            Thread.sleep(50);
        } while (System.nanoTime() < deadline);
        return report;
    }

    private static void assertToolbarSprite(String report, String control, String sprite, int width,
                                            String position, String touchPosition) {
        String line = List.of(report.split("\\n")).stream()
                .filter(value -> value.startsWith(control + "|"))
                .findFirst().orElse(null);
        assertNotNull(line, report);
        assertTrue(line.contains(sprite + "|true|" + width + "|300px 30px|"), line);
        assertTrue(line.endsWith("|" + position) || line.endsWith("|" + touchPosition), line);
    }

    private static <T> T onFxThread(Callable<T> callable) throws Exception {
        if (Platform.isFxApplicationThread()) return callable.call();
        FutureTask<T> task = new FutureTask<>(callable);
        Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }

    private static void interactWithPicker(GetPointsParametersDialog dialog, BoundingBox expected,
                                           BoundingBox selection, boolean apply) throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        onFxThread(() -> {
            Platform.runLater(() -> {
                DialogPane pickerPane = findPickerPane();
                try {
                    assertNotNull(pickerPane, "Map picker dialog was not shown");
                    BoundingBoxPicker picker = findNode(pickerPane.getContent(), BoundingBoxPicker.class);
                    assertNotNull(picker);
                    assertEquals(expected, picker.getBoundingBox(), "Picker should start with the field values");
                    if (apply) picker.setBoundingBox(selection);
                    int buttonIndex = apply ? 0 : 1;
                    ((Button) pickerPane.lookupButton(pickerPane.getButtonTypes().get(buttonIndex))).fire();
                } catch (Throwable throwable) {
                    failure.set(throwable);
                } finally {
                    if (pickerPane != null && pickerPane.getScene() != null
                            && pickerPane.getScene().getWindow().isShowing()) {
                        ((Button) pickerPane.lookupButton(pickerPane.getButtonTypes().get(1))).fire();
                    }
                }
            });
            Button mapButton = findById(dialog.getDialogPane().getContent(), "choose-bounds-on-map", Button.class);
            mapButton.fire();
            return null;
        });
        assertNull(failure.get(), "Map picker interaction failed: " + failure.get());
    }

    private static DialogPane findPickerPane() {
        for (Window window : Window.getWindows()) {
            if (window.isShowing() && window.getScene() != null) {
                DialogPane pane = findPickerPane(window.getScene().getRoot());
                if (pane != null) return pane;
            }
        }
        return null;
    }

    private static DialogPane findPickerPane(Node node) {
        if (node instanceof DialogPane pane && findNode(pane.getContent(), BoundingBoxPicker.class) != null) {
            return pane;
        }
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                DialogPane pane = findPickerPane(child);
                if (pane != null) return pane;
            }
        }
        return null;
    }

    private static <T extends Node> T findNode(Node node, Class<T> type) {
        if (node == null) return null;
        if (type.isInstance(node)) return type.cast(node);
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                T result = findNode(child, type);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static <T extends Node> T findById(Node node, String id, Class<T> type) {
        if (node == null) return null;
        if (id.equals(node.getId()) && type.isInstance(node)) return type.cast(node);
        if (node instanceof ScrollPane scrollPane) {
            T result = findById(scrollPane.getContent(), id, type);
            if (result != null) return result;
        }
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                T result = findById(child, id, type);
                if (result != null) return result;
            }
        }
        return null;
    }
}