package com.sdcote.gpxlab.ui;

import coyote.commons.javafx.DateTimePicker;
import com.sdcote.gpxlab.editor.GpxDocument;
import com.sdcote.gpxlab.AddPois;
import com.sdcote.gpxlab.GpxSimplifier;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.DatePicker;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.web.WebView;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GpxEditorDialogTest {
    /** Starts JavaFX for the GPX editor construction test. */
    @BeforeAll
    static void startJavaFx() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        try {
            Platform.startup(() -> {
                Platform.setImplicitExit(false);
                started.countDown();
            });
            if (!started.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("JavaFX toolkit did not start");
        } catch (IllegalStateException alreadyStarted) {
            onFxThread(() -> {
                Platform.setImplicitExit(false);
                return null;
            });
        }
    }

    /** Constructs the editor and verifies its five GPX data tabs are present in order. */
    @Test
    void createsExpectedEditorTabs(@TempDir Path directory) throws Exception {
        Path input = directory.resolve("editor.gpx");
        Files.writeString(input, "<gpx xmlns='http://www.topografix.com/GPX/1/1' version='1.1' creator='test'>" +
                "<metadata><name>Editor test</name><time>2025-01-02T10:20:30.000000000-05:00</time></metadata>" +
                "<wpt lat='40' lon='-78'><name>Start</name></wpt>" +
                "<trk><name>Trail</name><trkseg><trkpt lat='41' lon='-79'/></trkseg></trk></gpx>");
        GpxDocument document = GpxDocument.read(input);
        GpxEditorDialog editor = onFxThread(() -> new GpxEditorDialog(input, document));
        Field tabsField = GpxEditorDialog.class.getDeclaredField("tabs");
        Field stageField = GpxEditorDialog.class.getDeclaredField("stage");
        tabsField.setAccessible(true);
        stageField.setAccessible(true);
        TabPane tabs = (TabPane) tabsField.get(editor);
        Stage stage = (Stage) stageField.get(editor);
        try {
            assertEquals(List.of("Waypoints", "Routes", "Tracks", "Info", "Data"),
                    onFxThread(() -> tabs.getTabs().stream().map(tab -> tab.getText()).toList()));
            TableView<?> waypointTable = field(editor, "waypointTable", TableView.class);
            TableView<?> trackTable = field(editor, "trackTable", TableView.class);
            TableView<?> segmentTable = field(editor, "segmentTable", TableView.class);
            TableView<?> trackPointTable = field(editor, "trackPointTable", TableView.class);
            assertEquals(List.of("Zoom", "Add", "Delete", "Edit", "Center"),
                    menuLabels(waypointTable.getContextMenu()));
            assertEquals(List.of("Add", "Delete", "Zoom"), menuLabels(trackTable.getContextMenu()));
            assertEquals(List.of("Add Segment", "Delete Segment", "Zoom Segment"),
                    menuLabels(segmentTable.getContextMenu()));
            assertEquals(List.of("Add", "Delete", "Edit", "Center", "Zoom"),
                    menuLabels(trackPointTable.getContextMenu()));
            Button bounds = field(editor, "boundsButton", Button.class);
            assertEquals("Bounds", bounds.getText());
            assertEquals("Toggle Markers", field(editor, "markersButton", Button.class).getText());
            assertEquals("Simplify Track", field(editor, "simplifyTrackButton", Button.class).getText());
            assertEquals("Get Waypoints", field(editor, "getWaypointsButton", Button.class).getText());
            TextArea metadataValue = field(editor, "metadataValue", TextArea.class);
            assertEquals(8, metadataValue.getPrefRowCount());
            TableView<?> metadataTable = field(editor, "metadataTable", TableView.class);
            assertEquals(185, metadataTable.getColumns().getFirst().getPrefWidth());
            GpxDateTimePicker dateTimePicker = field(editor, "metadataDateTime", GpxDateTimePicker.class);
            assertTrue(dateTimePicker.getChildren().stream().anyMatch(DateTimePicker.class::isInstance));
            assertTrue(dateTimePicker.getDatePicker() instanceof DatePicker);
            TextField trackName = field(editor, "trackName", TextField.class);
            TextField trackDescription = field(editor, "trackDescription", TextField.class);
            TextField trackComment = field(editor, "trackComment", TextField.class);
            assertEquals("Name", trackName.getPromptText());
            assertEquals("Description", trackDescription.getPromptText());
            assertEquals("Comments", trackComment.getPromptText());

            onFxThread(() -> {
                tabs.getSelectionModel().select(3);
                assertTrue(bounds.isDisabled());
                int dateIndex = -1;
                for (int i = 0; i < metadataTable.getItems().size(); i++) {
                    if ("Date".equals(((GpxDocument.MetadataField) metadataTable.getItems().get(i)).name())) {
                        dateIndex = i;
                    }
                }
                metadataTable.getSelectionModel().select(dateIndex);
                assertTrue(dateTimePicker.isVisible());
                assertEquals("2025-01-02T10:20:30.000000000-05:00", dateTimePicker.getValue());
                DatePicker datePicker = dateTimePicker.getDatePicker();
                datePicker.setValue(LocalDate.of(2025, 1, 3));
                assertTrue(document.hasChanges());
                datePicker.setValue(LocalDate.of(2025, 1, 2));
                assertFalse(document.hasChanges());
                tabs.getSelectionModel().select(4);
                assertTrue(bounds.isDisabled());
                TextArea rawXml = field(editor, "rawXml", TextArea.class);
                assertFalse(rawXml.getText().matches("(?s).*\\R\\h*\\R.*"));
                tabs.getSelectionModel().select(0);
                assertFalse(bounds.isDisabled());
                List<String> buttonLabels = stage.getScene().getRoot().lookupAll(".button").stream()
                        .filter(Button.class::isInstance).map(Button.class::cast).map(Button::getText).toList();
                assertTrue(buttonLabels.contains("Dismiss"));
                assertFalse(buttonLabels.contains("Add Waypoint"));
                assertFalse(buttonLabels.contains("Delete Waypoint"));
                assertFalse(buttonLabels.contains("Add Track"));
                assertFalse(buttonLabels.contains("Add Segment"));
                assertFalse(buttonLabels.contains("Add Point"));
                return null;
            });
        } finally {
            onFxThread(() -> {
                Field allowClose = GpxEditorDialog.class.getDeclaredField("allowClose");
                allowClose.setAccessible(true);
                allowClose.setBoolean(editor, true);
                stage.close();
                return null;
            });
        }
    }

    /** Verifies the Open label in the GPX parameters dialog. */
    @Test
    void parametersDialogUsesOpenConfirmationLabel() throws Exception {
        GpxEditorParametersDialog dialog = onFxThread(() -> new GpxEditorParametersDialog(null, null));

        assertEquals(List.of("Open", "Cancel"), onFxThread(() -> dialog.getDialogPane().getButtonTypes().stream()
                .map(buttonType -> buttonType.getText()).toList()));
    }

    /** Verifies the editor variants of task dialogs omit file controls and expose all required settings. */
    @Test
    void taskParameterDialogsSupportInMemoryOperations() throws Exception {
        onFxThread(() -> {
            SimplifyParametersDialog simplify = new SimplifyParametersDialog(null,
                    GpxSimplifier.SimplificationConfig.defaults());
            AddPoisParametersDialog addPois = new AddPoisParametersDialog(null, AddPois.sourceNames(), null,
                    AddPois.DEFAULT_MARGIN_KILOMETERS, false, AddPois.DEFAULT_CACHE_POIS);
            assertFalse(simplify.getDialogPane().getContent().lookupAll(".text-field").isEmpty());
            assertFalse(addPois.getDialogPane().getContent().lookupAll(".text-field").isEmpty());
            assertTrue(new SimplifyParametersDialog.Parameters(null, null,
                    GpxSimplifier.SimplificationConfig.defaults(), false).path() == null);
            assertTrue(new AddPoisParametersDialog.Parameters(null, null, AddPois.sourceNames(), 1.5,
                    false, false, true).path() == null);
            return null;
        });
    }

    /** Verifies the shared date-time control preserves source values and emits GPX-formatted edits. */
    @Test
    void dateTimePickerRoundTripsGpxOffsets() throws Exception {
        GpxDateTimePicker picker = onFxThread(GpxDateTimePicker::new);

        onFxThread(() -> {
            picker.setValue("2025-01-02T10:20:30.250-05:00");
            assertEquals("2025-01-02T10:20:30.250-05:00", picker.getValue());
            picker.setValue("2025-01-02T10:20:30.000000000-05:00");
            assertEquals("2025-01-02T10:20:30.000000000-05:00", picker.getValue());
            assertTrue(picker.getChildren().stream().anyMatch(DateTimePicker.class::isInstance));
            assertNotNull(picker.getDateTimePicker().getDatePicker());
            picker.getDatePicker().setValue(LocalDate.of(2025, 1, 3));
            assertEquals("2025-01-03T10:20:30.000000000-05:00", picker.getValue());
            picker.getDatePicker().setValue(LocalDate.of(2025, 1, 2));
            assertEquals("2025-01-02T10:20:30.000000000-05:00", picker.getValue());
            picker.setValue("2025-01-02T10:20:30Z");
            picker.getMinuteSpinner().getValueFactory().setValue(21);
            picker.getSecondSpinner().getValueFactory().setValue(0);
            assertEquals("2025-01-02T10:21:00Z", picker.getValue());
            picker.setValue("2025-01-02T10:20:30");
            picker.getDatePicker().setValue(LocalDate.of(2025, 1, 3));
            assertEquals("2025-01-03T10:20:30", picker.getValue());
            picker.setValue("");
            assertEquals("", picker.getValue());
            picker.setValue("not-a-date-time");
            assertNull(picker.getValue());
            picker.getClearButton().fire();
            assertEquals("", picker.getValue());
            return null;
        });
    }

    /** Verifies local-time editing writes UTC and handles gaps and overlaps without losing the source instant. */
    @Test
    void localTimePickerWritesUtcAndHandlesDaylightSavingTransitions() throws Exception {
        ZoneId newYork = ZoneId.of("America/New_York");
        GpxDateTimePicker picker = onFxThread(() -> new GpxDateTimePicker(newYork));

        onFxThread(() -> {
            DateTimePicker control = picker.getDateTimePicker();
            HBox dateTimeRow = (HBox) control.getClearButton().getParent();
            HBox timeRow = (HBox) control.getHourSpinner().getParent();
            assertSame(dateTimeRow, control.getDatePicker().getParent());
            assertSame(dateTimeRow, timeRow.getParent());
            assertTrue(dateTimeRow.getChildren().indexOf(timeRow)
                    < dateTimeRow.getChildren().indexOf(control.getClearButton()));
            assertEquals(130, control.getDatePicker().getPrefWidth());

            picker.setValue("2025-01-02T15:20:30.250Z");
            assertEquals(LocalDate.of(2025, 1, 2), control.getDatePicker().getValue());
            assertEquals(10, control.getHourSpinner().getValue());
            assertEquals("2025-01-02T15:20:30.250Z", picker.getValue());
            control.getDatePicker().setValue(LocalDate.of(2025, 1, 3));
            assertEquals("2025-01-03T15:20:30.250Z", picker.getValue());

            picker.setValue("2025-01-02T01:20:30Z");
            assertEquals(LocalDate.of(2025, 1, 1), control.getDatePicker().getValue());
            assertEquals(20, control.getHourSpinner().getValue());
            control.getDatePicker().setValue(LocalDate.of(2025, 1, 2));
            assertEquals("2025-01-03T01:20:30Z", picker.getValue());

            picker.setValue("2025-01-02T01:20:30");
            assertEquals(LocalDate.of(2025, 1, 1), control.getDatePicker().getValue());
            assertEquals(20, control.getHourSpinner().getValue());
            control.getMinuteSpinner().getValueFactory().setValue(21);
            assertEquals("2025-01-02T01:21:30Z", picker.getValue());

            picker.setValue("2025-03-08T07:30:00Z");
            assertEquals(2, control.getHourSpinner().getValue());
            control.getDatePicker().setValue(LocalDate.of(2025, 3, 9));
            assertNull(picker.getValue());

            picker.setValue("2025-11-02T06:30:00Z");
            assertEquals("2025-11-02T06:30:00Z", picker.getValue());
            control.getMinuteSpinner().getValueFactory().setValue(31);
            assertEquals("2025-11-02T06:31:00Z", picker.getValue());

            picker.setValue("2025-01-02T15:20:30Z");
            control.getClearButton().fire();
            assertEquals("", picker.getValue());
            return null;
        });
    }

    /** Verifies the actual track-point dialog displays local time and saves an edited value as UTC. */
    @Test
    void trackPointDialogUsesLocalTimeAndStoresUtc(@TempDir Path directory) throws Exception {
        Path input = directory.resolve("track-point-time.gpx");
        Files.writeString(input, "<gpx xmlns='http://www.topografix.com/GPX/1/1' version='1.1' creator='test'>"
                + "<trk><trkseg><trkpt lat='41' lon='-79'><time>2025-01-02T15:20:30Z</time>"
                + "</trkpt></trkseg></trk></gpx>");
        GpxDocument document = GpxDocument.read(input);
        GpxEditorDialog editor = onFxThread(() -> new GpxEditorDialog(input, document));
        Stage owner = field(editor, "stage", Stage.class);
        for (String name : List.of("selectedTrack", "selectedSegment", "selectedTrackPoint")) {
            Field selection = GpxEditorDialog.class.getDeclaredField(name);
            selection.setAccessible(true);
            selection.setInt(editor, 0);
        }
        Method editTrackPoint = GpxEditorDialog.class.getDeclaredMethod("editTrackPoint");
        editTrackPoint.setAccessible(true);
        Instant sourceInstant = Instant.parse("2025-01-02T15:20:30Z");
        var localSource = sourceInstant.atZone(ZoneId.systemDefault());
        FutureTask<String> result = new FutureTask<>(() -> {
            editTrackPoint.invoke(editor);
            return document.trackPointFields(0, 0, 0).get("time");
        });
        try {
            Platform.runLater(() -> {
                Platform.runLater(() -> {
                    DialogPane pane = Window.getWindows().stream().filter(Window::isShowing)
                            .filter(window -> window != owner).map(Window::getScene).filter(java.util.Objects::nonNull)
                            .map(Scene::getRoot).filter(DialogPane.class::isInstance).map(DialogPane.class::cast)
                            .findFirst().orElseThrow();
                    DateTimePicker picker = pane.lookupAll(".date-time-picker").stream()
                            .filter(DateTimePicker.class::isInstance).map(DateTimePicker.class::cast)
                            .findFirst().orElseThrow();
                    assertEquals(localSource.toLocalDate(), picker.getDatePicker().getValue());
                    assertEquals(localSource.getHour(), picker.getHourSpinner().getValue());
                    assertEquals(localSource.getMinute(), picker.getMinuteSpinner().getValue());
                    picker.getMinuteSpinner().getValueFactory().setValue(localSource.getMinute() + 1);
                    Button apply = pane.lookupAll(".button").stream().filter(Button.class::isInstance)
                            .map(Button.class::cast).filter(button -> "Apply".equals(button.getText()))
                            .findFirst().orElseThrow();
                    apply.fire();
                });
                result.run();
            });
            assertEquals(localSource.plusMinutes(1).toInstant().toString(), result.get(10, TimeUnit.SECONDS));
        } finally {
            closeEditor(editor, owner);
        }
    }

    /** Verifies the point editor returns a changed timestamp in valid GPX date-time form. */
    @Test
    void pointEditorUsesDateTimePickerForGpxTimestamp(@TempDir Path directory) throws Exception {
        Path input = directory.resolve("point-time.gpx");
        Files.writeString(input, "<gpx xmlns='http://www.topografix.com/GPX/1/1' version='1.1' creator='test'>"
                + "<wpt lat='40' lon='-78'><time>2025-01-02T10:20:30.250-05:00</time></wpt></gpx>");
        GpxEditorDialog editor = onFxThread(() -> new GpxEditorDialog(input, GpxDocument.read(input)));
        Stage owner = field(editor, "stage", Stage.class);
        Method showPointEditor = GpxEditorDialog.class.getDeclaredMethod("showPointEditor", String.class, Map.class);
        showPointEditor.setAccessible(true);
        Map<String, String> initial = Map.of("lat", "40", "lon", "-78",
                "time", "2025-01-02T10:20:30.250-05:00");
        FutureTask<Map<String, String>> result = new FutureTask<>(() -> {
            Optional<?> values = (Optional<?>) showPointEditor.invoke(editor, "Edit Point", initial);
            @SuppressWarnings("unchecked")
            Map<String, String> edited = (Map<String, String>) values.orElseThrow();
            return edited;
        });
        try {
            Platform.runLater(() -> {
                Platform.runLater(() -> {
                    DialogPane pane = Window.getWindows().stream().filter(Window::isShowing)
                            .filter(window -> window != owner).map(Window::getScene).filter(java.util.Objects::nonNull)
                            .map(Scene::getRoot).filter(DialogPane.class::isInstance).map(DialogPane.class::cast)
                            .findFirst().orElseThrow();
                    DateTimePicker picker = pane.lookupAll(".date-time-picker").stream()
                            .filter(DateTimePicker.class::isInstance).map(DateTimePicker.class::cast)
                            .findFirst().orElseThrow();
                    picker.getDatePicker().setValue(LocalDate.of(2025, 1, 3));
                    picker.getHourSpinner().getValueFactory().setValue(12);
                    picker.getMinuteSpinner().getValueFactory().setValue(34);
                    picker.getSecondSpinner().getValueFactory().setValue(56);
                    Button apply = pane.lookupAll(".button").stream().filter(Button.class::isInstance)
                            .map(Button.class::cast).filter(button -> "Apply".equals(button.getText()))
                            .findFirst().orElseThrow();
                    apply.fire();
                });
                result.run();
            });
            assertEquals("2025-01-03T12:34:56-05:00", result.get(10, TimeUnit.SECONDS).get("time"));
        } finally {
            closeEditor(editor, owner);
        }
    }

    /** Verifies map selection selects and scrolls both waypoint and track-point rows into view. */
    @Test
    void mapSelectionRevealsMatchingWaypointAndTrackPointRows(@TempDir Path directory) throws Exception {
        Path input = directory.resolve("many-points.gpx");
        StringBuilder xml = new StringBuilder("<gpx xmlns='http://www.topografix.com/GPX/1/1' version='1.1' creator='test'>");
        for (int i = 0; i < 40; i++) xml.append("<wpt lat='40' lon='-78'><name>Waypoint ").append(i)
                .append("</name></wpt>");
        xml.append("<trk><name>Trail</name><trkseg>");
        for (int i = 0; i < 40; i++) xml.append("<trkpt lat='41' lon='-79'/>");
        xml.append("</trkseg></trk></gpx>");
        Files.writeString(input, xml);
        GpxDocument document = GpxDocument.read(input);
        GpxEditorDialog editor = onFxThread(() -> new GpxEditorDialog(input, document));
        Stage stage = field(editor, "stage", Stage.class);
        WebView mapView = field(editor, "mapView", WebView.class);
        TableView<?> waypointTable = field(editor, "waypointTable", TableView.class);
        TableView<?> trackPointTable = field(editor, "trackPointTable", TableView.class);
        GpxEditorDialog.MapBridge bridge = field(editor, "mapBridge", GpxEditorDialog.MapBridge.class);
        try {
            onFxThread(() -> {
                stage.show();
                return null;
            });
            assertTrue(waitForMap(editor, mapView), "Leaflet editor map did not finish loading");

            bridge.onMapPointSelected("W35", "Waypoint 35", 40, -78);
            onFxThread(() -> {
                waypointTable.applyCss();
                waypointTable.layout();
                assertEquals(35, waypointTable.getSelectionModel().getSelectedIndex());
                assertTrue(rowVisible(waypointTable, 35));
                return null;
            });
            bridge.onMapPointSelected("T0-0-35", "Trail", 41, -79);
            onFxThread(() -> {
                trackPointTable.applyCss();
                trackPointTable.layout();
                assertEquals(35, trackPointTable.getSelectionModel().getSelectedIndex());
                assertTrue(rowVisible(trackPointTable, 35));
                return null;
            });
        } finally {
            closeEditor(editor, stage);
        }
    }

    /** Verifies drag callbacks update the GPX model and Leaflet redraws and displays point details. */
    @Test
    void mapBridgePersistsDragsAndRendersPointPopupsAndBounds(@TempDir Path directory) throws Exception {
        Path input = directory.resolve("editor-map.gpx");
        Files.writeString(input, "<gpx xmlns='http://www.topografix.com/GPX/1/1' version='1.1' creator='test'>" +
                "<wpt lat='40' lon='-78'><name>Start</name></wpt>" +
                "<trk><name>Grandma Gatewood Trail</name><trkseg><trkpt lat='40' lon='-78'><ele>100</ele></trkpt>" +
                "<trkpt lat='40.001' lon='-78.001'/></trkseg></trk></gpx>");
        GpxDocument document = GpxDocument.read(input);
        GpxEditorDialog editor = onFxThread(() -> new GpxEditorDialog(input, document));
        Stage stage = field(editor, "stage", Stage.class);
        WebView mapView = field(editor, "mapView", WebView.class);
        TabPane tabs = field(editor, "tabs", TabPane.class);
        GpxEditorDialog.MapBridge bridge = field(editor, "mapBridge", GpxEditorDialog.MapBridge.class);
        try {
            onFxThread(() -> {
                stage.show();
                return null;
            });
            assertTrue(waitForMap(editor, mapView), "Leaflet editor map did not finish loading");

            bridge.onMapPointDragged("W0", 40.25, -78.25);
            onFxThread(() -> null);
            assertEquals(40.25, document.waypoints().getFirst().latitude());
            assertEquals(-78.25, document.waypoints().getFirst().longitude());

            onFxThread(() -> {
                TextField trackName = field(editor, "trackName", TextField.class);
                trackName.requestFocus();
                KeyEvent textUndo = shortcutKeyEvent();
                trackName.fireEvent(textUndo);
                return null;
            });
            assertEquals(40.25, document.waypoints().getFirst().latitude());

            onFxThread(() -> {
                mapView.requestFocus();
                KeyEvent undo = shortcutKeyEvent();
                stage.getScene().getRoot().fireEvent(undo);
                assertEquals(40.0, document.waypoints().getFirst().latitude());
                assertEquals(-78.0, document.waypoints().getFirst().longitude());
                assertFalse(document.hasChanges());
                return null;
            });
            bridge.onMapPointDragged("W0", 40.25, -78.25);
            onFxThread(() -> null);

            onFxThread(() -> {
                tabs.getSelectionModel().select(2);
                return null;
            });
            bridge.onMapPointDragged("T0-0-0", 41.25, -77.75);
            onFxThread(() -> null);
            assertEquals(41.25, document.trackPoints(0, 0).getFirst().latitude());
            assertEquals(-77.75, document.trackPoints(0, 0).getFirst().longitude());

            onFxThread(() -> {
                String renderedIds = mapView.getEngine().executeScript("Object.keys(pointById).sort().join(',')")
                        .toString();
                boolean mapReady = field(editor, "mapReady", Boolean.class);
                String mapStatus = field(editor, "mapStatus", Label.class).getText();
                assertTrue(renderedIds.contains("T0-0-0"), "Map features were not refreshed: " + renderedIds
                        + "; mapReady=" + mapReady + "; status=" + mapStatus);
                Object renderedLatitude = mapView.getEngine().executeScript("pointById['T0-0-0'].lat");
                String layers = mapView.getEngine().executeScript("featureLayer.getLayers().map(function(layer) {"
                        + "return layer.constructor.name; }).join(',')").toString();
                Object routeLatitude = mapView.getEngine().executeScript("featureLayer.getLayers()"
                        + ".filter(function(layer) { return layer instanceof L.Polyline; }).length"
                        + " ? featureLayer.getLayers().filter(function(layer) { return layer instanceof L.Polyline; })"
                        + "[0].getLatLngs()[0].lat : -1");
                assertEquals(41.25, ((Number) renderedLatitude).doubleValue());
                assertEquals(41.25, ((Number) routeLatitude).doubleValue(), "Track layers: " + layers);

                Button bounds = field(editor, "boundsButton", Button.class);
                bounds.fire();
                Object activeTrackBounds = mapView.getEngine().executeScript("map.getBounds().contains([41.25,-77.75])"
                        + " && map.getBounds().contains([40.001,-78.001])");
                assertEquals(Boolean.TRUE, activeTrackBounds);
                Button markers = field(editor, "markersButton", Button.class);
                markers.fire();
                assertEquals(Boolean.FALSE, mapView.getEngine().executeScript("trackDirectionsVisible"));
                assertTrue(mapView.getEngine().executeScript("markerById['T0-0-0'].options.icon.options.html")
                        .toString().contains("●"));
                markers.fire();
                assertEquals(Boolean.TRUE, mapView.getEngine().executeScript("trackDirectionsVisible"));

                String payload = "{\"points\":[{\"id\":\"T0-0-0\",\"type\":\"track\","
                        + "\"label\":\"Grandma Gatewood Trail (1:1) <img>\",\"lat\":41.25,"
                        + "\"lon\":-77.75,\"elevation\":\"100\",\"draggable\":true}],"
                        + "\"lines\":[[\"T0-0-0\"]]}";
                String encoded = Base64.getEncoder().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
                mapView.getEngine().executeScript("renderFeatures('" + encoded + "','T0-0-0',false)");
                mapView.getEngine().executeScript("markerById['T0-0-0'].fire('dblclick')");
                return null;
            });
            onFxThread(() -> {
                assertEquals("Grandma Gatewood Trail (1:1) <img>", mapView.getEngine()
                        .executeScript("document.querySelector('.leaflet-popup-content strong').textContent").toString());
                assertEquals("41.250000, -77.750000 · Elevation: 100 m", mapView.getEngine()
                        .executeScript("document.querySelector('.leaflet-popup-content span').textContent").toString());
                assertEquals(0, ((Number) mapView.getEngine().executeScript("document.querySelectorAll("
                        + "'.leaflet-popup-content img').length")).intValue());
                String ids = Base64.getEncoder().encodeToString("[\"T0-0-0\"]".getBytes(StandardCharsets.UTF_8));
                assertEquals(Boolean.TRUE, mapView.getEngine().executeScript("fitPoints('" + ids + "')"));

                String zeroElevationPayload = "{\"points\":[{\"id\":\"W0\",\"type\":\"waypoint\","
                        + "\"label\":\"No elevation\",\"lat\":40,\"lon\":-78,"
                        + "\"elevation\":\"0.000000\",\"draggable\":true}],\"lines\":[]}";
                String zeroElevation = Base64.getEncoder().encodeToString(
                        zeroElevationPayload.getBytes(StandardCharsets.UTF_8));
                mapView.getEngine().executeScript("renderFeatures('" + zeroElevation + "','W0',false)");
                mapView.getEngine().executeScript("markerById['W0'].fire('click')");
                assertEquals("40.000000, -78.000000", mapView.getEngine()
                        .executeScript("document.querySelector('.leaflet-popup-content span').textContent").toString());

                String missingElevationPayload = "{\"points\":[{\"id\":\"W1\",\"type\":\"waypoint\","
                        + "\"label\":\"Missing elevation\",\"lat\":40,\"lon\":-78,\"draggable\":true}],"
                        + "\"lines\":[]}";
                String missingElevation = Base64.getEncoder().encodeToString(
                        missingElevationPayload.getBytes(StandardCharsets.UTF_8));
                mapView.getEngine().executeScript("renderFeatures('" + missingElevation + "','W1',false)");
                mapView.getEngine().executeScript("markerById['W1'].fire('click')");
                assertEquals("40.000000, -78.000000", mapView.getEngine()
                        .executeScript("document.querySelector('.leaflet-popup-content span').textContent").toString());
                return null;
            });
        } finally {
            onFxThread(() -> {
                Field allowClose = GpxEditorDialog.class.getDeclaredField("allowClose");
                allowClose.setAccessible(true);
                allowClose.setBoolean(editor, true);
                stage.close();
                return null;
            });
        }
    }

    /** Verifies route-point double-clicks zoom to the row and display the route label and optional elevation. */
    @Test
    void routePointDoubleClickZoomsAndDisplaysRoutePopup(@TempDir Path directory) throws Exception {
        Path input = directory.resolve("route-map.gpx");
        Files.writeString(input, "<gpx xmlns='http://www.topografix.com/GPX/1/1' version='1.1' creator='test'>"
                + "<rte><name>Grandma Gatewood Trail</name>"
                + "<rtept lat='40' lon='-78'><ele>125.5</ele></rtept>"
                + "<rtept lat='40.1' lon='-78.1'><ele>0</ele></rtept>"
                + "<rtept lat='40.2' lon='-78.2'/></rte></gpx>");
        GpxDocument document = GpxDocument.read(input);
        GpxEditorDialog editor = onFxThread(() -> new GpxEditorDialog(input, document));
        Stage stage = field(editor, "stage", Stage.class);
        WebView mapView = field(editor, "mapView", WebView.class);
        TableView<?> routeTable = field(editor, "routeTable", TableView.class);
        TableView<?> routePointTable = field(editor, "routePointTable", TableView.class);
        try {
            onFxThread(() -> {
                stage.show();
                return null;
            });
            assertTrue(waitForMap(editor, mapView), "Leaflet editor map did not finish loading");

            onFxThread(() -> {
                routeTable.getSelectionModel().select(0);
                MouseEvent doubleClick = new MouseEvent(MouseEvent.MOUSE_CLICKED, 1, 1, 1, 1,
                        MouseButton.PRIMARY, 2, false, false, false, false,
                        true, false, false, false, false, true, null);
                for (int index = 0; index < 3; index++) {
                    routePointTable.getSelectionModel().select(index);
                    routePointTable.fireEvent(doubleClick);
                    assertEquals(18, ((Number) mapView.getEngine().executeScript("map.getZoom()")).intValue());
                    assertEquals("R0-" + index, mapView.getEngine().executeScript("selectedMarkerId").toString());
                    assertEquals("Grandma Gatewood Trail (" + (index + 1) + ")", mapView.getEngine()
                            .executeScript("document.querySelector('.leaflet-popup-content strong').textContent")
                            .toString());
                    String details = mapView.getEngine()
                            .executeScript("document.querySelector('.leaflet-popup-content span').textContent")
                            .toString();
                    String expectedCoordinates = String.format(java.util.Locale.ROOT, "%.6f, %.6f",
                            40.0 + index * 0.1, -78.0 - index * 0.1);
                    assertEquals(expectedCoordinates + (index == 0 ? " · Elevation: 125.5 m" : ""), details);
                }
                return null;
            });
        } finally {
            closeEditor(editor, stage);
        }
    }

    /** Verifies point popups open fixed Google Maps URLs for their current coordinates. */
    @Test
    void googleLinksOpenCurrentWaypointRouteAndTrackCoordinates(@TempDir Path directory) throws Exception {
        Path input = directory.resolve("google-links.gpx");
        Files.writeString(input, "<gpx xmlns='http://www.topografix.com/GPX/1/1' version='1.1' creator='test'>"
                + "<wpt lat='40' lon='-78'><name>Camp</name><ele>12.5</ele></wpt>"
                + "<rte><name>Route Name</name><rtept lat='41' lon='-79'><ele>0</ele></rtept></rte>"
                + "<trk><name>Trail</name><trkseg><trkpt lat='42' lon='-80'><ele>245</ele></trkpt>"
                + "</trkseg></trk></gpx>");
        List<URI> openedUrls = new CopyOnWriteArrayList<>();
        AtomicBoolean failBrowser = new AtomicBoolean();
        CountDownLatch opened = new CountDownLatch(4);
        GpxEditorDialog editor = onFxThread(() -> new GpxEditorDialog(input, GpxDocument.read(input), uri -> {
            if (failBrowser.get()) throw new IllegalStateException("browser unavailable");
            openedUrls.add(uri);
            opened.countDown();
        }));
        Stage stage = field(editor, "stage", Stage.class);
        WebView mapView = field(editor, "mapView", WebView.class);
        TabPane tabs = field(editor, "tabs", TabPane.class);
        try {
            onFxThread(() -> {
                stage.show();
                return null;
            });
            assertTrue(waitForMap(editor, mapView), "Leaflet editor map did not finish loading");

            String[][] points = {
                    {"W0", "Camp", "40.000000, -78.000000 · Elevation: 12.5 m", "40,-78"},
                    {"R0-0", "Route Name (1)", "41.000000, -79.000000", "41,-79"},
                    {"T0-0-0", "Trail (1:1)", "42.000000, -80.000000 · Elevation: 245 m", "42,-80"}
            };
            for (int index = 0; index < points.length; index++) {
                String[] point = points[index];
                int tabIndex = index;
                onFxThread(() -> {
                    tabs.getSelectionModel().select(tabIndex);
                    String markerId = point[0];
                    mapView.getEngine().executeScript("markerById['" + markerId + "'].fire('click')");
                    assertEquals(point[1], mapView.getEngine()
                            .executeScript("document.querySelector('.leaflet-popup-content strong').textContent")
                            .toString());
                    assertEquals(point[2], mapView.getEngine()
                            .executeScript("document.querySelector('.leaflet-popup-content span').textContent")
                            .toString());
                    assertEquals("Google", mapView.getEngine()
                            .executeScript("document.querySelector('.gpx-google-link').textContent").toString());
                    assertEquals("https://www.google.com/maps/search/?api=1&query=" + point[3], mapView.getEngine()
                            .executeScript("document.querySelector('.gpx-google-link').getAttribute('href')")
                            .toString());
                    assertEquals(Boolean.TRUE, mapView.getEngine().executeScript(
                            "(function(){var link=document.querySelector('.gpx-google-link');"
                                    + "return link.parentNode.lastChild===link && link.previousSibling.tagName==='BR'"
                                    + " && getComputedStyle(link).fontSize==='11px';})()"));
                    mapView.getEngine().executeScript("document.querySelector('.gpx-google-link').click()");
                    return null;
                });
            }
            String movedLatitude = "40.123456789";
            String movedLongitude = "-78.987654321";
            onFxThread(() -> {
                tabs.getSelectionModel().select(0);
                mapView.getEngine().executeScript("markerById['W0'].fire('click');pointById['W0'].lat=" + movedLatitude
                        + ";pointById['W0'].lon=" + movedLongitude
                        + ";markerById['W0'].setLatLng([pointById['W0'].lat,pointById['W0'].lon]);"
                        + "document.querySelector('.gpx-google-link').click()");
                assertEquals("https://www.google.com/maps/search/?api=1&query=" + movedLatitude + ","
                                + movedLongitude,
                        mapView.getEngine().executeScript("document.querySelector('.gpx-google-link').getAttribute('href')")
                                .toString());
                return null;
            });
            assertTrue(opened.await(10, TimeUnit.SECONDS), "Moved-point Google Maps callback did not complete");
            assertEquals(List.of(
                    URI.create("https://www.google.com/maps/search/?api=1&query=40.0,-78.0"),
                    URI.create("https://www.google.com/maps/search/?api=1&query=41.0,-79.0"),
                    URI.create("https://www.google.com/maps/search/?api=1&query=42.0,-80.0"),
                    URI.create("https://www.google.com/maps/search/?api=1&query=" + movedLatitude + "," + movedLongitude)),
                    openedUrls);

            onFxThread(() -> {
                mapView.getEngine().executeScript("window.editorBridge.onGoogleMapsRequested(NaN,0);"
                        + "window.editorBridge.onGoogleMapsRequested(91,0)");
                return null;
            });
            onFxThread(() -> {
                assertEquals("Could not open Google Maps: invalid coordinates.",
                        field(editor, "mapStatus", Label.class).getText());
                return null;
            });
            assertEquals(4, openedUrls.size(), "Invalid coordinates must not be sent to a browser");

            failBrowser.set(true);
            onFxThread(() -> {
                tabs.getSelectionModel().select(0);
                mapView.getEngine().executeScript("markerById['W0'].fire('click');"
                        + "document.querySelector('.gpx-google-link').click()");
                return null;
            });
            onFxThread(() -> {
                assertEquals("Could not open Google Maps: browser unavailable",
                        field(editor, "mapStatus", Label.class).getText());
                assertTrue(mapView.getEngine().getLocation().endsWith("gpx-editor-map.html"),
                        "Clicking the link must not navigate away from the editor map");
                return null;
            });
            assertEquals(4, openedUrls.size(), "Failed browser launch must not add another URL");
        } finally {
            closeEditor(editor, stage);
        }
    }

    /** Returns the labels in a table's contextual menu. */
    private static List<String> menuLabels(ContextMenu menu) {
        return menu.getItems().stream().map(MenuItem::getText).toList();
    }

    /** Reads a private editor field for JavaFX integration assertions. */
    private static <T> T field(Object target, String name, Class<T> type) throws Exception {
        Field field = GpxEditorDialog.class.getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(target));
    }

    /** Determines whether a virtualized table currently renders the requested row. */
    private static boolean rowVisible(TableView<?> table, int index) {
        return table.lookupAll(".table-row-cell").stream().filter(TableRow.class::isInstance)
                .map(TableRow.class::cast).anyMatch(row -> !row.isEmpty() && row.getIndex() == index);
    }

    /** Allows an editor window to close after a JavaFX test. */
    private static void closeEditor(GpxEditorDialog editor, Stage stage) throws Exception {
        onFxThread(() -> {
            Field allowClose = GpxEditorDialog.class.getDeclaredField("allowClose");
            allowClose.setAccessible(true);
            allowClose.setBoolean(editor, true);
            stage.close();
            return null;
        });
    }

    /** Creates the platform's Ctrl-Z or Cmd-Z key event. */
    private static KeyEvent shortcutKeyEvent() {
        boolean mac = System.getProperty("os.name", "").toLowerCase().contains("mac");
        return new KeyEvent(KeyEvent.KEY_PRESSED, "z", "z", KeyCode.Z,
                false, !mac, false, mac);
    }

    /** Waits for the local Leaflet page to initialize without blocking the JavaFX application thread. */
    private static boolean waitForMap(GpxEditorDialog editor, WebView mapView) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (onFxThread(() -> {
                try {
                    return field(editor, "mapReady", Boolean.class)
                            && Boolean.TRUE.equals(mapView.getEngine().executeScript("mapAvailable()"));
                } catch (RuntimeException pageNotLoaded) {
                    return false;
                }
            })) return true;
            Thread.sleep(50);
        }
        return false;
    }

    /** Runs a JavaFX operation on the application thread and waits for its result. */
    private static <T> T onFxThread(Callable<T> callable) throws Exception {
        if (Platform.isFxApplicationThread()) return callable.call();
        FutureTask<T> task = new FutureTask<>(callable);
        Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }
}