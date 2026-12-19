package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.editor.GpxDocument;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.concurrent.Worker;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.web.WebView;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import netscape.javascript.JSObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/** A split map and data editor for one mutable GPX document. Construct and show on the JavaFX thread. */
public final class GpxEditorDialog {
    private static final String DARK_STYLE = "-fx-background-color: #2b2b2b; -fx-text-fill: #ffffff;";
    private static final String BUTTON_STYLE = "-fx-background-color: #3c3f41; -fx-text-fill: #ffffff;";
    private static final String INPUT_STYLE = "-fx-control-inner-background: #202020; -fx-text-fill: #ffffff;";
    private static final String MAP_USER_AGENT = "GPXLab/0.1 (GPX Editor)";
    private static final List<String> POINT_FIELDS = List.of("lat", "lon", "ele", "time", "magvar", "geoidheight",
            "name", "cmt", "desc", "src", "link", "sym", "type", "fix", "sat", "hdop", "vdop", "pdop",
            "ageofdgpsdata", "dgpsid");
    private static final Map<String, String> POINT_LABELS = pointLabels();

    private final Path input;
    private final GpxDocument document;
    private final Stage stage = new Stage();
    private final WebView mapView = new WebView();
    private final Label mapStatus = new Label("Loading map tiles…");
    private final Label changeStatus = new Label();
    private final TableView<GpxDocument.WaypointRow> waypointTable = new TableView<>();
    private final TableView<GpxDocument.RouteRow> routeTable = new TableView<>();
    private final TableView<GpxDocument.RoutePointRow> routePointTable = new TableView<>();
    private final TableView<GpxDocument.TrackRow> trackTable = new TableView<>();
    private final TableView<GpxDocument.SegmentRow> segmentTable = new TableView<>();
    private final TableView<GpxDocument.TrackPointRow> trackPointTable = new TableView<>();
    private final TableView<GpxDocument.MetadataField> metadataTable = new TableView<>();
    private final TextArea waypointDescription = new TextArea();
    private final TextArea waypointComment = new TextArea();
    private final TextField routeName = new TextField();
    private final TextField routeDescription = new TextField();
    private final TextField routeComment = new TextField();
    private final TextField trackName = new TextField();
    private final TextField trackDescription = new TextField();
    private final TextField trackComment = new TextField();
    private final TextField metadataValue = new TextField();
    private final TextArea rawXml = new TextArea();
    private final TabPane tabs = new TabPane();
    private final MapBridge mapBridge = new MapBridge();
    private int selectedWaypoint = -1;
    private int selectedRoute = -1;
    private int selectedRoutePoint = -1;
    private int selectedTrack = -1;
    private int selectedSegment = -1;
    private int selectedTrackPoint = -1;
    private String selectedMetadata = "";
    private boolean updatingControls;
    private boolean mapReady;
    private boolean resizePending;
    private boolean allowClose;

    /** Creates the editor around the requested input path and parsed document. */
    public GpxEditorDialog(Path input, GpxDocument document) {
        this.input = Objects.requireNonNull(input, "input").toAbsolutePath().normalize();
        this.document = Objects.requireNonNull(document, "document");
        requireFxThread();
        buildWindow();
        installSelectionListeners();
        refreshAll();
        selectInitialFeature();
        installMap();
    }

    /** Shows the editor as an application-modal desktop window. */
    public void show() {
        stage.showAndWait();
    }

    /** Builds the split map/data window and its footer actions. */
    private void buildWindow() {
        stage.setTitle(title());
        stage.initModality(Modality.APPLICATION_MODAL);
        stage.setMinWidth(1050);
        stage.setMinHeight(680);
        mapView.setMinSize(220, 0);
        mapView.setStyle("-fx-background-color: #17202a;");
        mapStatus.setStyle("-fx-text-fill: #b8b8b8; -fx-padding: 5px;");
        BorderPane mapPanel = new BorderPane(mapView);
        mapPanel.setBottom(mapStatus);
        mapPanel.setStyle(DARK_STYLE);

        tabs.getTabs().setAll(createWaypointsTab(), createRoutesTab(), createTracksTab(), createInfoTab(),
                createRawTab());
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.setStyle(DARK_STYLE);
        SplitPane content = new SplitPane(mapPanel, tabs);
        content.setOrientation(Orientation.HORIZONTAL);
        content.setDividerPositions(0.34);
        content.setStyle(DARK_STYLE);

        Button save = button("Save", event -> save());
        Button cancel = button("Cancel", event -> cancel());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        changeStatus.setStyle("-fx-text-fill: #b8b8b8;");
        HBox footer = new HBox(10, changeStatus, spacer, save, cancel);
        footer.setAlignment(Pos.CENTER_RIGHT);
        footer.setPadding(new Insets(8, 12, 8, 12));
        footer.setStyle(DARK_STYLE);
        BorderPane root = new BorderPane(content);
        root.setBottom(footer);
        root.setStyle(DARK_STYLE);
        stage.setScene(new Scene(root, 1450, 900));
        stage.setOnCloseRequest(event -> {
            if (!allowClose && !confirmDiscard()) event.consume();
            else allowClose = true;
        });
    }

    /** Creates the waypoint table, editable descriptions, and waypoint actions. */
    private Tab createWaypointsTab() {
        configureTable(waypointTable,
                column("Name", row -> row.name()), column("Description", row -> row.description()),
                column("Comment", row -> row.comment()), column("Latitude", row -> coordinate(row.latitude())),
                column("Longitude", row -> coordinate(row.longitude())), column("Elevation", row -> row.elevation()),
                column("Time", row -> row.time()));
        waypointDescription.setPromptText("Description");
        waypointComment.setPromptText("Comments");
        waypointDescription.setStyle(INPUT_STYLE);
        waypointComment.setStyle(INPUT_STYLE);
        waypointDescription.setPrefRowCount(4);
        waypointComment.setPrefRowCount(4);
        Button add = button("Add Waypoint", event -> addWaypoint());
        Button delete = button("Delete Waypoint", event -> deleteWaypoint());
        Button edit = button("Edit Waypoint…", event -> editWaypoint());
        Button center = button("Center", event -> centerSelectedWaypoint());
        HBox actions = actionRow(add, delete, edit, center);
        VBox details = new VBox(6, new Label("Description"), waypointDescription, new Label("Comments"),
                waypointComment, actions);
        details.setPadding(new Insets(8));
        VBox content = new VBox(6, waypointTable, details);
        VBox.setVgrow(waypointTable, Priority.ALWAYS);
        content.setPadding(new Insets(8));
        return tab("Waypoints", content);
    }

    /** Creates the read-only route summary and route-point tables. */
    private Tab createRoutesTab() {
        configureTable(routeTable, column("Route", row -> Integer.toString(row.index() + 1)),
                column("Name", GpxDocument.RouteRow::name), column("Description", GpxDocument.RouteRow::description),
                column("Comment", GpxDocument.RouteRow::comment),
                column("Points", row -> Integer.toString(row.pointCount())),
                column("Distance", row -> distance(row.distanceMeters())));
        configureTable(routePointTable, column("Point", row -> Integer.toString(row.index() + 1)),
                column("Latitude", row -> coordinate(row.latitude())), column("Longitude", row -> coordinate(row.longitude())),
                column("Elevation", GpxDocument.RoutePointRow::elevation), column("Time", GpxDocument.RoutePointRow::time),
                column("Name", GpxDocument.RoutePointRow::name));
        Button add = button("Add Route", event -> addRoute());
        Button delete = button("Delete Route", event -> deleteRoute());
        routeName.setPromptText("Route name");
        routeDescription.setPromptText("Description");
        routeComment.setPromptText("Comment");
        styleInput(routeName, routeDescription, routeComment);
        routeName.setEditable(false);
        routeDescription.setEditable(false);
        routeComment.setEditable(false);
        VBox top = new VBox(6, routeTable, routeName, routeDescription, routeComment, actionRow(add, delete));
        VBox.setVgrow(routeTable, Priority.ALWAYS);
        Label readOnly = new Label("Route points are read-only.");
        readOnly.setStyle("-fx-text-fill: #b8b8b8;");
        VBox content = new VBox(8, top, readOnly, routePointTable);
        VBox.setVgrow(top, Priority.ALWAYS);
        VBox.setVgrow(routePointTable, Priority.ALWAYS);
        content.setPadding(new Insets(8));
        return tab("Routes", content);
    }

    /** Creates the track, segment, and editable track-point tables and controls. */
    private Tab createTracksTab() {
        configureTable(trackTable, column("Track", row -> Integer.toString(row.index() + 1)),
                column("Name", GpxDocument.TrackRow::name), column("Description", GpxDocument.TrackRow::description),
                column("Comment", GpxDocument.TrackRow::comment),
                column("Segments", row -> Integer.toString(row.segmentCount())),
                column("Points", row -> Integer.toString(row.pointCount())),
                column("Distance", row -> distance(row.distanceMeters())));
        configureTable(segmentTable, column("Segment", row -> Integer.toString(row.index() + 1)),
                column("Track", row -> Integer.toString(row.trackIndex() + 1)),
                column("Points", row -> Integer.toString(row.pointCount())),
                column("Length", row -> distance(row.distanceMeters())));
        configureTable(trackPointTable, column("Point", row -> Integer.toString(row.index() + 1)),
                column("Latitude", row -> coordinate(row.latitude())), column("Longitude", row -> coordinate(row.longitude())),
                column("Elevation", GpxDocument.TrackPointRow::elevation),
                column("Length", row -> distance(row.segmentDistanceMeters())),
                column("Cumulative", row -> distance(row.cumulativeDistanceMeters())),
                column("Time", GpxDocument.TrackPointRow::time), column("Duration", GpxDocument.TrackPointRow::duration),
                column("Speed", GpxDocument.TrackPointRow::speed), column("Bearing", GpxDocument.TrackPointRow::bearing),
                column("Name", GpxDocument.TrackPointRow::name));
        trackName.setPromptText("Track name");
        trackDescription.setPromptText("Description");
        trackComment.setPromptText("Comment");
        styleInput(trackName, trackDescription, trackComment);
        Button addTrack = button("Add Track", event -> addTrack());
        Button deleteTrack = button("Delete Track", event -> deleteTrack());
        Button addSegment = button("Add Segment", event -> addSegment());
        Button deleteSegment = button("Delete Segment", event -> deleteSegment());
        Button zoomSegment = button("Zoom Segment", event -> zoomSelectedSegment());
        Button addPoint = button("Add Point", event -> addTrackPoint());
        Button deletePoint = button("Delete Point", event -> deleteTrackPoint());
        Button editPoint = button("Edit Point…", event -> editTrackPoint());
        Button centerPoint = button("Center", event -> centerSelectedTrackPoint());
        Button zoomPoint = button("Zoom", event -> zoomSelectedTrackPoint());

        VBox trackProperties = new VBox(5, trackName, trackDescription, trackComment,
                actionRow(addTrack, deleteTrack));
        VBox trackPanel = new VBox(5, trackTable, trackProperties);
        VBox.setVgrow(trackTable, Priority.ALWAYS);
        HBox segmentActions = actionRow(addSegment, deleteSegment, zoomSegment);
        VBox segmentPanel = new VBox(5, new Label("Track Segments"), segmentTable, segmentActions);
        VBox.setVgrow(segmentTable, Priority.ALWAYS);
        HBox pointActions = actionRow(addPoint, deletePoint, editPoint, centerPoint, zoomPoint);
        VBox pointPanel = new VBox(5, new Label("Track Points"), trackPointTable, pointActions);
        VBox.setVgrow(trackPointTable, Priority.ALWAYS);
        VBox content = new VBox(8, trackPanel, segmentPanel, pointPanel);
        VBox.setVgrow(trackPanel, Priority.ALWAYS);
        VBox.setVgrow(segmentPanel, Priority.ALWAYS);
        VBox.setVgrow(pointPanel, Priority.ALWAYS);
        content.setPadding(new Insets(8));
        return tab("Tracks", content);
    }

    /** Creates the editable GPX metadata table and selected-value editor. */
    private Tab createInfoTab() {
        configureTable(metadataTable, column("Name", GpxDocument.MetadataField::name),
                column("Value", GpxDocument.MetadataField::value));
        metadataValue.setPromptText("Select a metadata field to edit its value");
        metadataValue.setStyle(INPUT_STYLE);
        VBox content = new VBox(8, metadataTable, metadataValue);
        VBox.setVgrow(metadataTable, Priority.ALWAYS);
        content.setPadding(new Insets(8));
        return tab("Info", content);
    }

    /** Creates the read-only raw XML view. */
    private Tab createRawTab() {
        rawXml.setEditable(false);
        rawXml.setWrapText(false);
        rawXml.setStyle(INPUT_STYLE);
        VBox content = new VBox(rawXml);
        VBox.setVgrow(rawXml, Priority.ALWAYS);
        content.setPadding(new Insets(8));
        return tab("Data", content);
    }

    /** Installs table, text-field, tab, and resize listeners for two-way editor synchronization. */
    private void installSelectionListeners() {
        waypointTable.getSelectionModel().selectedItemProperty().addListener((observable, oldValue, row) -> {
            if (updatingControls) return;
            selectedWaypoint = row == null ? -1 : row.index();
            setWaypointEditors(row);
            updateMap(false);
        });
        routeTable.getSelectionModel().selectedItemProperty().addListener((observable, oldValue, row) -> {
            if (updatingControls) return;
            selectedRoute = row == null ? -1 : row.index();
            setRouteEditors(row);
            refreshRoutePoints(-1);
            updateMap(false);
        });
        routePointTable.getSelectionModel().selectedItemProperty().addListener((observable, oldValue, row) -> {
            if (updatingControls) return;
            selectedRoutePoint = row == null ? -1 : row.index();
            updateMap(false);
        });
        trackTable.getSelectionModel().selectedItemProperty().addListener((observable, oldValue, row) -> {
            if (updatingControls) return;
            selectedTrack = row == null ? -1 : row.index();
            setTrackEditors(row);
            selectedSegment = -1;
            selectedTrackPoint = -1;
            refreshSegments(-1);
            updateMap(false);
        });
        segmentTable.getSelectionModel().selectedItemProperty().addListener((observable, oldValue, row) -> {
            if (updatingControls) return;
            selectedSegment = row == null ? -1 : row.index();
            selectedTrackPoint = -1;
            refreshTrackPoints(-1);
            updateMap(false);
        });
        trackPointTable.getSelectionModel().selectedItemProperty().addListener((observable, oldValue, row) -> {
            if (updatingControls) return;
            selectedTrackPoint = row == null ? -1 : row.index();
            updateMap(false);
        });
        metadataTable.getSelectionModel().selectedItemProperty().addListener((observable, oldValue, row) -> {
            if (updatingControls) return;
            selectedMetadata = row == null ? "" : row.name();
            updatingControls = true;
            metadataValue.setText(row == null ? "" : row.value());
            metadataValue.setDisable(row == null);
            updatingControls = false;
        });
        waypointDescription.textProperty().addListener((observable, oldValue, value) -> updateWaypointText());
        waypointComment.textProperty().addListener((observable, oldValue, value) -> updateWaypointText());
        trackName.textProperty().addListener((observable, oldValue, value) -> updateTrackText());
        trackDescription.textProperty().addListener((observable, oldValue, value) -> updateTrackText());
        trackComment.textProperty().addListener((observable, oldValue, value) -> updateTrackText());
        metadataValue.textProperty().addListener((observable, oldValue, value) -> updateMetadataValue(value));
        tabs.getSelectionModel().selectedItemProperty().addListener((observable, oldTab, newTab) -> {
            if (newTab != null && "Data".equals(newTab.getText())) refreshRawXml();
            updateMap(false);
        });
        mapView.widthProperty().addListener((observable, oldValue, newValue) -> requestMapResize());
        mapView.heightProperty().addListener((observable, oldValue, newValue) -> requestMapResize());
    }

    /** Connects the Java bridge to the locally bundled Leaflet map page. */
    private void installMap() {
        mapView.getEngine().setUserAgent(MAP_USER_AGENT);
        mapView.getEngine().getLoadWorker().stateProperty().addListener((observable, oldState, state) -> {
            if (state == Worker.State.SUCCEEDED) {
                JSObject window = (JSObject) mapView.getEngine().executeScript("window");
                window.setMember("editorBridge", mapBridge);
                mapReady = Boolean.TRUE.equals(mapView.getEngine().executeScript("mapAvailable()"));
                mapStatus.setText(mapReady ? "OpenStreetMap tiles · drag track points to move them" :
                        "Map unavailable. Check your internet connection.");
                updateMap(true);
            } else if (state == Worker.State.FAILED) {
                mapStatus.setText("Map page could not be loaded.");
            }
        });
        mapView.getEngine().load(Objects.requireNonNull(
                GpxEditorDialog.class.getResource("gpx-editor-map.html"), "Missing GPX Editor map page")
                .toExternalForm());
    }

    /** Loads all model rows into their tables while preserving the previous selections. */
    private void refreshAll() {
        refreshWaypoints(selectedWaypoint);
        refreshRoutes(selectedRoute);
        refreshTracks(selectedTrack);
        refreshMetadata(selectedMetadata);
        refreshRawXml();
        updateChangeState();
    }

    /** Selects a useful route or track when the input contains no standalone waypoints. */
    private void selectInitialFeature() {
        if (!document.waypoints().isEmpty()) return;
        if (!document.routes().isEmpty()) {
            tabs.getSelectionModel().select(1);
            routeTable.getSelectionModel().select(0);
            if (!document.routePoints(0).isEmpty()) routePointTable.getSelectionModel().select(0);
        } else if (!document.tracks().isEmpty()) {
            tabs.getSelectionModel().select(2);
            trackTable.getSelectionModel().select(0);
            if (!document.segments(0).isEmpty()) {
                segmentTable.getSelectionModel().select(0);
                if (!document.trackPoints(0, 0).isEmpty()) trackPointTable.getSelectionModel().select(0);
            }
        }
    }

    /** Reloads waypoint rows and restores one selected waypoint. */
    private void refreshWaypoints(int selected) {
        List<GpxDocument.WaypointRow> rows = document.waypoints();
        selectRows(waypointTable, rows, selected);
        selectedWaypoint = selected >= 0 && selected < rows.size() ? selected : -1;
        setWaypointEditors(selectedWaypoint < 0 ? null : rows.get(selectedWaypoint));
    }

    /** Reloads route rows and the selected route's read-only point table. */
    private void refreshRoutes(int selected) {
        List<GpxDocument.RouteRow> rows = document.routes();
        selectRows(routeTable, rows, selected);
        selectedRoute = selected >= 0 && selected < rows.size() ? selected : -1;
        setRouteEditors(selectedRoute < 0 ? null : rows.get(selectedRoute));
        refreshRoutePoints(selectedRoutePoint);
    }

    /** Reloads route points for the selected route and restores one selected point. */
    private void refreshRoutePoints(int selected) {
        List<GpxDocument.RoutePointRow> rows = selectedRoute < 0 ? List.of() : document.routePoints(selectedRoute);
        selectRows(routePointTable, rows, selected);
        selectedRoutePoint = selected >= 0 && selected < rows.size() ? selected : -1;
    }

    /** Reloads track summaries, selected track details, segments, and points. */
    private void refreshTracks(int selected) {
        List<GpxDocument.TrackRow> rows = document.tracks();
        selectRows(trackTable, rows, selected);
        selectedTrack = selected >= 0 && selected < rows.size() ? selected : -1;
        setTrackEditors(selectedTrack < 0 ? null : rows.get(selectedTrack));
        refreshSegments(selectedSegment);
    }

    /** Reloads segments for the selected track and restores one selected segment. */
    private void refreshSegments(int selected) {
        List<GpxDocument.SegmentRow> rows = selectedTrack < 0 ? List.of() : document.segments(selectedTrack);
        selectRows(segmentTable, rows, selected);
        selectedSegment = selected >= 0 && selected < rows.size() ? selected : -1;
        refreshTrackPoints(selectedTrackPoint);
    }

    /** Reloads track points for the selected segment and restores one selected point. */
    private void refreshTrackPoints(int selected) {
        List<GpxDocument.TrackPointRow> rows = selectedTrack < 0 || selectedSegment < 0 ? List.of()
                : document.trackPoints(selectedTrack, selectedSegment);
        selectRows(trackPointTable, rows, selected);
        selectedTrackPoint = selected >= 0 && selected < rows.size() ? selected : -1;
    }

    /** Reloads metadata values and restores the selected metadata field. */
    private void refreshMetadata(String selected) {
        List<GpxDocument.MetadataField> rows = document.metadata();
        int index = -1;
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).name().equals(selected)) index = i;
        selectRows(metadataTable, rows, index);
        selectedMetadata = index < 0 ? "" : rows.get(index).name();
        if (index >= 0) {
            metadataValue.setText(rows.get(index).value());
            metadataValue.setDisable(false);
        } else {
            metadataValue.clear();
            metadataValue.setDisable(true);
        }
    }

    /** Replaces a table's items and changes its selection without running intermediate listeners. */
    private <T> void selectRows(TableView<T> table, List<T> rows, int selected) {
        updatingControls = true;
        table.setItems(FXCollections.observableArrayList(rows));
        if (selected >= 0 && selected < rows.size()) table.getSelectionModel().select(selected);
        else table.getSelectionModel().clearSelection();
        updatingControls = false;
    }

    /** Loads the selected waypoint description and comment into their editors. */
    private void setWaypointEditors(GpxDocument.WaypointRow row) {
        updatingControls = true;
        waypointDescription.setText(row == null ? "" : row.description());
        waypointComment.setText(row == null ? "" : row.comment());
        waypointDescription.setDisable(row == null);
        waypointComment.setDisable(row == null);
        updatingControls = false;
    }

    /** Loads the selected route's read-only summary values into the route detail fields. */
    private void setRouteEditors(GpxDocument.RouteRow row) {
        routeName.setText(row == null ? "" : row.name());
        routeDescription.setText(row == null ? "" : row.description());
        routeComment.setText(row == null ? "" : row.comment());
    }

    /** Loads the selected track text values into their editors. */
    private void setTrackEditors(GpxDocument.TrackRow row) {
        updatingControls = true;
        trackName.setText(row == null ? "" : row.name());
        trackDescription.setText(row == null ? "" : row.description());
        trackComment.setText(row == null ? "" : row.comment());
        trackName.setDisable(row == null);
        trackDescription.setDisable(row == null);
        trackComment.setDisable(row == null);
        updatingControls = false;
    }

    /** Writes the selected waypoint description and comment after a user edit. */
    private void updateWaypointText() {
        if (updatingControls || selectedWaypoint < 0) return;
        GpxDocument.WaypointRow row = waypointTable.getSelectionModel().getSelectedItem();
        if (row == null) return;
        document.setWaypointText(selectedWaypoint, row.name(), waypointDescription.getText(), waypointComment.getText());
        updatingControls = true;
        waypointTable.getItems().set(selectedWaypoint, document.waypoints().get(selectedWaypoint));
        updatingControls = false;
        updateChangeState();
    }

    /** Writes selected track fields after a user edit. */
    private void updateTrackText() {
        if (updatingControls || selectedTrack < 0) return;
        document.setTrackText(selectedTrack, trackName.getText(), trackDescription.getText(), trackComment.getText());
        updatingControls = true;
        trackTable.getItems().set(selectedTrack, document.tracks().get(selectedTrack));
        updatingControls = false;
        updateChangeState();
    }

    /** Writes the selected metadata value after a user edit. */
    private void updateMetadataValue(String value) {
        if (updatingControls || selectedMetadata.isEmpty()) return;
        document.setMetadataValue(selectedMetadata, value);
        List<GpxDocument.MetadataField> fields = document.metadata();
        for (int i = 0; i < fields.size(); i++) {
            if (selectedMetadata.equals(fields.get(i).name())) {
                updatingControls = true;
                metadataTable.getItems().set(i, fields.get(i));
                updatingControls = false;
                break;
            }
        }
        updateChangeState();
    }

    /** Adds a waypoint at the selected waypoint position, or at the first point's position when none is selected. */
    private void addWaypoint() {
        double latitude = 0;
        double longitude = 0;
        List<GpxDocument.WaypointRow> rows = document.waypoints();
        if (selectedWaypoint >= 0 && selectedWaypoint < rows.size()) {
            latitude = rows.get(selectedWaypoint).latitude();
            longitude = rows.get(selectedWaypoint).longitude();
        } else if (!rows.isEmpty()) {
            latitude = rows.get(0).latitude();
            longitude = rows.get(0).longitude();
        }
        int index = document.addWaypoint(latitude, longitude);
        document.setWaypointText(index, "New Waypoint", "", "");
        refreshWaypoints(index);
        updateAfterEdit();
    }

    /** Removes the currently selected waypoint after asking before destructive deletion. */
    private void deleteWaypoint() {
        if (selectedWaypoint < 0 || !confirmDelete("Delete the selected waypoint?")) return;
        document.deleteWaypoint(selectedWaypoint);
        refreshWaypoints(-1);
        updateAfterEdit();
    }

    /** Opens the full standard-field editor for the selected waypoint. */
    private void editWaypoint() {
        if (selectedWaypoint < 0) return;
        int index = selectedWaypoint;
        showPointEditor("Edit Waypoint", document.waypointFields(index)).ifPresent(fields -> {
            try {
                document.setWaypointFields(index, fields);
                refreshWaypoints(index);
                updateAfterEdit();
            } catch (IllegalArgumentException exception) {
                showError("Invalid waypoint", exception.getMessage());
            }
        });
    }

    /** Centers the map on the selected waypoint without changing the map's zoom level. */
    private void centerSelectedWaypoint() {
        if (selectedWaypoint >= 0) centerMap("W" + selectedWaypoint, 15, false);
        else fitMap(waypointMapPoints());
    }

    /** Adds an empty route at the end of the route list. */
    private void addRoute() {
        selectedRoute = document.addRoute();
        selectedRoutePoint = -1;
        refreshRoutes(selectedRoute);
        updateAfterEdit();
    }

    /** Deletes the selected route after asking before destructive deletion. */
    private void deleteRoute() {
        if (selectedRoute < 0 || !confirmDelete("Delete the selected route and all of its points?")) return;
        document.deleteRoute(selectedRoute);
        selectedRoute = -1;
        selectedRoutePoint = -1;
        refreshRoutes(-1);
        updateAfterEdit();
    }

    /** Inserts a new track immediately after the selected track, or at the end when none is selected. */
    private void addTrack() {
        selectedTrack = document.addTrack(selectedTrack);
        selectedSegment = -1;
        selectedTrackPoint = -1;
        refreshTracks(selectedTrack);
        updateAfterEdit();
    }

    /** Deletes the selected track after asking before destructive deletion. */
    private void deleteTrack() {
        if (selectedTrack < 0 || !confirmDelete("Delete the selected track, its segments, and all track points?")) return;
        document.deleteTrack(selectedTrack);
        selectedTrack = -1;
        selectedSegment = -1;
        selectedTrackPoint = -1;
        refreshTracks(-1);
        updateAfterEdit();
    }

    /** Adds a segment after the selected segment or at the end of the current track. */
    private void addSegment() {
        if (selectedTrack < 0) return;
        selectedSegment = document.addSegment(selectedTrack, selectedSegment);
        selectedTrackPoint = -1;
        refreshSegments(selectedSegment);
        updateAfterEdit();
    }

    /** Deletes the selected segment after asking before destructive deletion. */
    private void deleteSegment() {
        if (selectedTrack < 0 || selectedSegment < 0 ||
                !confirmDelete("Delete the selected segment and all of its points?")) return;
        document.deleteSegment(selectedTrack, selectedSegment);
        selectedSegment = -1;
        selectedTrackPoint = -1;
        refreshSegments(-1);
        updateAfterEdit();
    }

    /** Zooms the map to include every point in the selected segment. */
    private void zoomSelectedSegment() {
        if (selectedTrack >= 0 && selectedSegment >= 0) {
            List<GpxDocument.MapPoint> points = document.trackMapLines().stream()
                    .filter(line -> !line.isEmpty() && line.getFirst().id().startsWith("T" + selectedTrack + "-" + selectedSegment + "-"))
                    .flatMap(List::stream).toList();
            fitMap(points);
        }
    }

    /** Adds a track point after the selected point or at the end of the current segment. */
    private void addTrackPoint() {
        if (selectedTrack < 0 || selectedSegment < 0) return;
        List<GpxDocument.TrackPointRow> rows = document.trackPoints(selectedTrack, selectedSegment);
        double latitude = 0;
        double longitude = 0;
        if (selectedTrackPoint >= 0 && selectedTrackPoint < rows.size()) {
            latitude = rows.get(selectedTrackPoint).latitude();
            longitude = rows.get(selectedTrackPoint).longitude();
        } else if (!rows.isEmpty()) {
            GpxDocument.TrackPointRow last = rows.getLast();
            latitude = last.latitude();
            longitude = last.longitude();
        }
        selectedTrackPoint = document.addTrackPoint(selectedTrack, selectedSegment, selectedTrackPoint, latitude, longitude);
        refreshTrackPoints(selectedTrackPoint);
        updateAfterEdit();
    }

    /** Removes the selected track point after asking before destructive deletion. */
    private void deleteTrackPoint() {
        if (selectedTrack < 0 || selectedSegment < 0 || selectedTrackPoint < 0 ||
                !confirmDelete("Delete the selected track point?")) return;
        document.deleteTrackPoint(selectedTrack, selectedSegment, selectedTrackPoint);
        selectedTrackPoint = -1;
        refreshTrackPoints(-1);
        updateAfterEdit();
    }

    /** Opens the full standard-field editor for the selected track point. */
    private void editTrackPoint() {
        if (selectedTrack < 0 || selectedSegment < 0 || selectedTrackPoint < 0) return;
        int track = selectedTrack;
        int segment = selectedSegment;
        int point = selectedTrackPoint;
        showPointEditor("Edit Track Point", document.trackPointFields(track, segment, point)).ifPresent(fields -> {
            try {
                document.setTrackPointFields(track, segment, point, fields);
                refreshTrackPoints(point);
                updateAfterEdit();
            } catch (IllegalArgumentException exception) {
                showError("Invalid track point", exception.getMessage());
            }
        });
    }

    /** Centers the map on the selected track point without changing the map's zoom level. */
    private void centerSelectedTrackPoint() {
        if (selectedTrack >= 0 && selectedSegment >= 0 && selectedTrackPoint >= 0) {
            centerMap("T" + selectedTrack + "-" + selectedSegment + "-" + selectedTrackPoint, 16, false);
        }
    }

    /** Zooms the map in on the selected track point. */
    private void zoomSelectedTrackPoint() {
        if (selectedTrack >= 0 && selectedSegment >= 0 && selectedTrackPoint >= 0) {
            centerMap("T" + selectedTrack + "-" + selectedSegment + "-" + selectedTrackPoint, 18, true);
        }
    }

    /** Creates a modal dialog containing all standard GPX point attributes and child values. */
    private java.util.Optional<Map<String, String>> showPointEditor(String title, Map<String, String> initial) {
        Dialog<Map<String, String>> dialog = new Dialog<>();
        dialog.initOwner(stage);
        dialog.setTitle(title);
        dialog.getDialogPane().setStyle(DARK_STYLE);
        ButtonType apply = new ButtonType("Apply", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(apply, ButtonType.CANCEL);
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(7);
        grid.setPadding(new Insets(12));
        Map<String, TextField> fields = new LinkedHashMap<>();
        for (int i = 0; i < POINT_FIELDS.size(); i++) {
            String name = POINT_FIELDS.get(i);
            Label label = new Label(POINT_LABELS.get(name));
            label.setStyle("-fx-text-fill: #ffffff;");
            TextField field = new TextField(initial.getOrDefault(name, ""));
            field.setStyle(INPUT_STYLE);
            fields.put(name, field);
            grid.add(label, 0, i);
            grid.add(field, 1, i);
        }
        dialog.getDialogPane().setContent(grid);
        dialog.getDialogPane().lookupButton(apply).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                validateCoordinates(fields.get("lat").getText(), fields.get("lon").getText());
            } catch (IllegalArgumentException exception) {
                showError("Invalid coordinates", exception.getMessage());
                event.consume();
            }
        });
        dialog.setResultConverter(button -> {
            if (button != apply) return null;
            Map<String, String> values = new LinkedHashMap<>();
            fields.forEach((name, field) -> values.put(name, field.getText()));
            return values;
        });
        return dialog.showAndWait();
    }

    /** Validates latitude and longitude text before an edit dialog can close. */
    private static void validateCoordinates(String latitudeText, String longitudeText) {
        try {
            double latitude = Double.parseDouble(latitudeText);
            double longitude = Double.parseDouble(longitudeText);
            if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90) {
                throw new IllegalArgumentException("Latitude must be between -90 and 90 degrees.");
            }
            if (!Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
                throw new IllegalArgumentException("Longitude must be between -180 and 180 degrees.");
            }
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Latitude and longitude must be valid numbers.", exception);
        }
    }

    /** Saves the current document to the selected destination, defaulting to the input file. */
    private void save() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save GPX File");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("GPX Files", "*.gpx", "*.GPX"));
        chooser.setInitialFileName(input.getFileName() == null ? "untitled.gpx" : input.getFileName().toString());
        if (input.getParent() != null && java.nio.file.Files.isDirectory(input.getParent())) {
            chooser.setInitialDirectory(input.getParent().toFile());
        }
        File selected = chooser.showSaveDialog(stage);
        if (selected == null) return;
        Path destination = selected.toPath();
        if (!confirmOverwrite(destination)) return;
        try {
            document.save(destination);
            stage.close();
        } catch (IOException exception) {
            showError("Could not save GPX file", exception.getMessage());
        }
    }

    /** Requests explicit approval before replacing an existing save destination. */
    private boolean confirmOverwrite(Path destination) {
        if (!java.nio.file.Files.exists(destination)) return true;
        ButtonType overwrite = new ButtonType("Overwrite", ButtonBar.ButtonData.OK_DONE);
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, "Replace the existing file?", overwrite,
                ButtonType.CANCEL);
        alert.initOwner(stage);
        alert.setTitle("Confirm overwrite");
        alert.setHeaderText(destination.getFileName() == null ? destination.toString() : destination.getFileName().toString());
        return alert.showAndWait().orElse(ButtonType.CANCEL) == overwrite;
    }

    /** Cancels editing, prompting before closing when the in-memory GPX document has changes. */
    private void cancel() {
        if (confirmDiscard()) {
            allowClose = true;
            stage.close();
        }
    }

    /** Confirms whether unsaved document changes may be discarded. */
    private boolean confirmDiscard() {
        if (!document.hasChanges()) return true;
        ButtonType discard = new ButtonType("Discard Changes", ButtonBar.ButtonData.OTHER);
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, "Discard all unsaved GPX changes?", discard,
                ButtonType.CANCEL);
        alert.initOwner(stage);
        alert.setTitle("Unsaved GPX Changes");
        alert.setHeaderText("The GPX document has unsaved changes.");
        return alert.showAndWait().orElse(ButtonType.CANCEL) == discard;
    }

    /** Requests explicit confirmation before deleting one selected GPX object. */
    private boolean confirmDelete(String message) {
        ButtonType delete = new ButtonType("Delete", ButtonBar.ButtonData.OTHER);
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, message, delete, ButtonType.CANCEL);
        alert.initOwner(stage);
        alert.setTitle("Confirm Delete");
        return alert.showAndWait().orElse(ButtonType.CANCEL) == delete;
    }

    /** Shows a modal error alert without changing the editor document. */
    private void showError(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.initOwner(stage);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message == null ? "The requested operation could not be completed." : message);
        alert.showAndWait();
    }

    /** Refreshes tables, raw XML, change status, and map features after a model operation. */
    private void updateAfterEdit() {
        refreshAll();
        updateMap(false);
    }

    /** Updates the window title and change indicator from the current document state. */
    private void updateChangeState() {
        changeStatus.setText(document.hasChanges() ? "Modified" : "No unsaved changes");
        stage.setTitle(title());
        if (tabs.getSelectionModel().getSelectedItem() != null &&
                "Data".equals(tabs.getSelectionModel().getSelectedItem().getText())) refreshRawXml();
    }

    /** Rebuilds the read-only raw XML display from the current GPX model. */
    private void refreshRawXml() {
        try {
            rawXml.setText(document.toXml());
        } catch (IOException exception) {
            rawXml.setText("Could not serialize the current GPX document: " + exception.getMessage());
        }
    }

    /** Updates Leaflet with the feature set selected by the current data tab. */
    private void updateMap(boolean fit) {
        if (!mapReady) return;
        List<List<GpxDocument.MapPoint>> lines = activeMapLines();
        List<GpxDocument.MapPoint> points = activeMapPoints(lines);
        String selected = selectedMapPointId();
        String encoded = Base64.getEncoder().encodeToString(mapJson(points, lines).getBytes(StandardCharsets.UTF_8));
        try {
            mapView.getEngine().executeScript("renderFeatures('" + encoded + "','" + selected + "'," + fit + ")");
        } catch (RuntimeException exception) {
            mapStatus.setText("Could not update map features: " + exception.getMessage());
        }
    }

    /** Chooses map lines from the active tab and shows all tracks on non-feature tabs. */
    private List<List<GpxDocument.MapPoint>> activeMapLines() {
        String tab = tabs.getSelectionModel().getSelectedItem() == null ? "Waypoints"
                : tabs.getSelectionModel().getSelectedItem().getText();
        return switch (tab) {
            case "Routes" -> document.routeMapLines();
            case "Tracks" -> document.trackMapLines();
            case "Info", "Data" -> document.trackMapLines();
            default -> List.of();
        };
    }

    /** Flattens the active map lines and includes standalone waypoint markers when appropriate. */
    private List<GpxDocument.MapPoint> activeMapPoints(List<List<GpxDocument.MapPoint>> lines) {
        List<GpxDocument.MapPoint> points = new ArrayList<>();
        String tab = tabs.getSelectionModel().getSelectedItem() == null ? "Waypoints"
                : tabs.getSelectionModel().getSelectedItem().getText();
        if ("Waypoints".equals(tab) || "Info".equals(tab) || "Data".equals(tab)) {
            points.addAll(document.waypointMapPoints());
        }
        for (List<GpxDocument.MapPoint> line : lines) points.addAll(line);
        return List.copyOf(points);
    }

    /** Creates the compact map payload without allowing GPX text to become executable script content. */
    private String mapJson(List<GpxDocument.MapPoint> points, List<List<GpxDocument.MapPoint>> lines) {
        StringBuilder json = new StringBuilder("{\"points\":[");
        for (int i = 0; i < points.size(); i++) {
            if (i > 0) json.append(',');
            GpxDocument.MapPoint point = points.get(i);
            json.append("{\"id\":\"").append(jsonEscape(point.id())).append("\",\"type\":\"")
                    .append(jsonEscape(point.type())).append("\",\"label\":\"")
                    .append(jsonEscape(point.label())).append("\",\"lat\":").append(point.latitude())
                    .append(",\"lon\":").append(point.longitude()).append(",\"draggable\":")
                    .append(point.draggable()).append('}');
        }
        json.append("],\"lines\":[");
        for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
            if (lineIndex > 0) json.append(',');
            json.append('[');
            List<GpxDocument.MapPoint> line = lines.get(lineIndex);
            for (int pointIndex = 0; pointIndex < line.size(); pointIndex++) {
                if (pointIndex > 0) json.append(',');
                json.append('"').append(jsonEscape(line.get(pointIndex).id())).append('"');
            }
            json.append(']');
        }
        return json.append("]}").toString();
    }

    /** Escapes untrusted text for a JSON string stored inside the map payload. */
    private static String jsonEscape(String value) {
        StringBuilder escaped = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            switch (character) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\b' -> escaped.append("\\b");
                case '\f' -> escaped.append("\\f");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (character < 0x20) escaped.append(String.format(Locale.ROOT, "\\u%04x", (int) character));
                    else escaped.append(character);
                }
            }
        }
        return escaped.toString();
    }

    /** Returns the stable map marker id for the currently selected row. */
    private String selectedMapPointId() {
        String tab = tabs.getSelectionModel().getSelectedItem() == null ? "Waypoints"
                : tabs.getSelectionModel().getSelectedItem().getText();
        return switch (tab) {
            case "Waypoints" -> selectedWaypoint < 0 ? "" : "W" + selectedWaypoint;
            case "Routes" -> selectedRoute < 0 || selectedRoutePoint < 0 ? ""
                    : "R" + selectedRoute + "-" + selectedRoutePoint;
            case "Tracks" -> selectedTrack < 0 || selectedSegment < 0 || selectedTrackPoint < 0 ? ""
                    : "T" + selectedTrack + "-" + selectedSegment + "-" + selectedTrackPoint;
            default -> "";
        };
    }

    /** Centers the map on a marker and optionally changes its zoom. */
    private void centerMap(String id, int zoom, boolean setZoom) {
        if (mapReady) mapView.getEngine().executeScript("centerPoint('" + id + "'," + zoom + "," + setZoom + ")");
    }

    /** Fits map bounds around the supplied feature points. */
    private void fitMap(List<GpxDocument.MapPoint> points) {
        if (!mapReady) return;
        String ids = points.stream().map(GpxDocument.MapPoint::id).map(id -> "\"" + id + "\"")
                .collect(java.util.stream.Collectors.joining(",", "[", "]"));
        String encoded = Base64.getEncoder().encodeToString(ids.getBytes(StandardCharsets.UTF_8));
        mapView.getEngine().executeScript("fitPoints('" + encoded + "')");
    }

    /** Returns the map points for the waypoint tab. */
    private List<GpxDocument.MapPoint> waypointMapPoints() {
        return document.waypointMapPoints();
    }

    /** Schedules a single Leaflet resize after the map panel's dimensions change. */
    private void requestMapResize() {
        if (resizePending || !mapReady) return;
        resizePending = true;
        Platform.runLater(() -> {
            resizePending = false;
            if (mapReady) mapView.getEngine().executeScript("resizeMap()");
        });
    }

    /** Handles a map marker click by selecting its corresponding row in the relevant table. */
    private void selectMapPoint(String id) {
        if (id.startsWith("W")) {
            int index = parseIdIndex(id.substring(1));
            tabs.getSelectionModel().select(0);
            waypointTable.getSelectionModel().select(index);
        } else if (id.startsWith("R")) {
            int[] indices = parseIdParts(id.substring(1), 2);
            tabs.getSelectionModel().select(1);
            routeTable.getSelectionModel().select(indices[0]);
            routePointTable.getSelectionModel().select(indices[1]);
        } else if (id.startsWith("T")) {
            int[] indices = parseIdParts(id.substring(1), 3);
            tabs.getSelectionModel().select(2);
            trackTable.getSelectionModel().select(indices[0]);
            segmentTable.getSelectionModel().select(indices[1]);
            trackPointTable.getSelectionModel().select(indices[2]);
        }
    }

    /** Parses a single non-negative decimal index from a map marker identifier. */
    private static int parseIdIndex(String value) {
        return Integer.parseInt(value);
    }

    /** Parses a fixed number of hyphen-separated indices from a map marker identifier. */
    private static int[] parseIdParts(String value, int expectedCount) {
        String[] parts = value.split("-");
        if (parts.length != expectedCount) throw new IllegalArgumentException("Invalid map marker id: " + value);
        int[] indices = new int[expectedCount];
        for (int i = 0; i < expectedCount; i++) indices[i] = parseIdIndex(parts[i]);
        return indices;
    }

    /** Opens the matching point editor when a user double-clicks a map marker. */
    private void editMapPoint(String id) {
        if (id.startsWith("W")) {
            int index = parseIdIndex(id.substring(1));
            tabs.getSelectionModel().select(0);
            waypointTable.getSelectionModel().select(index);
            editWaypoint();
        } else if (id.startsWith("T")) {
            int[] indices = parseIdParts(id.substring(1), 3);
            tabs.getSelectionModel().select(2);
            trackTable.getSelectionModel().select(indices[0]);
            segmentTable.getSelectionModel().select(indices[1]);
            trackPointTable.getSelectionModel().select(indices[2]);
            editTrackPoint();
        }
    }

    /** Updates the appropriate GPX point after a map marker drag. */
    private void moveMapPoint(String id, double latitude, double longitude) {
        try {
            document.setMapPointPosition(id, latitude, longitude);
            if (id.startsWith("W")) {
                selectedWaypoint = parseIdIndex(id.substring(1));
                refreshWaypoints(selectedWaypoint);
            } else {
                int[] indices = parseIdParts(id.substring(1), 3);
                selectedTrack = indices[0];
                selectedSegment = indices[1];
                selectedTrackPoint = indices[2];
                refreshTracks(selectedTrack);
                refreshSegments(selectedSegment);
                refreshTrackPoints(selectedTrackPoint);
            }
            updateAfterEdit();
        } catch (RuntimeException exception) {
            showError("Could not move point", exception.getMessage());
            updateMap(false);
        }
    }

    /** Updates the location text displayed in the map footer after a point selection. */
    private void updateMapStatus(String label, double latitude, double longitude) {
        mapStatus.setText(label + " · " + coordinate(latitude) + ", " + coordinate(longitude));
    }

    /** Creates a styled table column whose values are rendered as strings. */
    private static <T> TableColumn<T, String> column(String title, Function<T, String> value) {
        TableColumn<T, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        column.setPrefWidth(110);
        return column;
    }

    /** Configures a table with common dark styling, columns, and unconstrained widths. */
    @SafeVarargs
    private static <T> void configureTable(TableView<T> table, TableColumn<T, String>... columns) {
        table.getColumns().setAll(columns);
        table.setColumnResizePolicy(TableView.UNCONSTRAINED_RESIZE_POLICY);
        table.setStyle("-fx-control-inner-background: #292929; -fx-text-fill: #ffffff; " +
                "-fx-background-color: #292929; -fx-table-cell-border-color: #3c3f41;");
        table.setPlaceholder(new Label("No data"));
        table.setPrefHeight(220);
    }

    /** Creates a tab with a non-closable title and padded content. */
    private static Tab tab(String title, javafx.scene.Node content) {
        Tab tab = new Tab(title, content);
        tab.setClosable(false);
        return tab;
    }

    /** Creates a consistently styled action button. */
    private static Button button(String text, javafx.event.EventHandler<javafx.event.ActionEvent> action) {
        Button button = new Button(text);
        button.setStyle(BUTTON_STYLE);
        button.setOnAction(action);
        return button;
    }

    /** Arranges related buttons in a left-aligned action row. */
    private static HBox actionRow(Button... buttons) {
        HBox row = new HBox(8, buttons);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    /** Applies the shared dark text-field style to the supplied controls. */
    private static void styleInput(TextField... fields) {
        for (TextField field : fields) field.setStyle(INPUT_STYLE);
    }

    /** Formats a coordinate with a stable six-decimal representation. */
    private static String coordinate(double value) {
        return String.format(Locale.ROOT, "%.6f", value);
    }

    /** Formats a distance in meters or kilometers for table display. */
    private static String distance(double meters) {
        if (meters >= 1000) return String.format(Locale.ROOT, "%.2f km", meters / 1000);
        return String.format(Locale.ROOT, "%.1f m", meters);
    }

    /** Returns a window title with a modified marker while document changes are unsaved. */
    private String title() {
        String fileName = input.getFileName() == null ? "GPX Editor" : input.getFileName().toString();
        return fileName + (document.hasChanges() ? " * — GPX Editor" : " — GPX Editor");
    }

    /** Creates labels for the standard GPX point fields displayed by the editor. */
    private static Map<String, String> pointLabels() {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("lat", "Latitude");
        labels.put("lon", "Longitude");
        labels.put("ele", "Elevation");
        labels.put("time", "Time");
        labels.put("magvar", "Magnetic variation");
        labels.put("geoidheight", "Geoid height");
        labels.put("name", "Name");
        labels.put("cmt", "Comment");
        labels.put("desc", "Description");
        labels.put("src", "Source");
        labels.put("link", "Link (href)");
        labels.put("sym", "Symbol");
        labels.put("type", "Type");
        labels.put("fix", "Fix");
        labels.put("sat", "Satellites");
        labels.put("hdop", "HDOP");
        labels.put("vdop", "VDOP");
        labels.put("pdop", "PDOP");
        labels.put("ageofdgpsdata", "Age of DGPS data");
        labels.put("dgpsid", "DGPS ID");
        return Map.copyOf(labels);
    }

    /** Rejects construction away from the JavaFX application thread. */
    private static void requireFxThread() {
        if (!Platform.isFxApplicationThread()) throw new IllegalStateException("Use the GPX editor on the JavaFX thread.");
    }

    /** Installs the JavaScript callbacks used by the Leaflet map page. */
    private final class MapBridge {
        /** Selects a corresponding table row and updates the map footer. */
        public void onMapPointSelected(String id, String label, double latitude, double longitude) {
            Platform.runLater(() -> {
                try {
                    selectMapPoint(id);
                    updateMapStatus(label, latitude, longitude);
                } catch (RuntimeException exception) {
                    mapStatus.setText("Map selection could not be applied: " + exception.getMessage());
                }
            });
        }

        /** Applies new coordinates reported after a draggable map marker is released. */
        public void onMapPointDragged(String id, double latitude, double longitude) {
            Platform.runLater(() -> moveMapPoint(id, latitude, longitude));
        }

        /** Opens the point editor when a map marker is double-clicked. */
        public void onMapPointEditRequested(String id) {
            Platform.runLater(() -> editMapPoint(id));
        }

        /** Displays the selected feature's name and coordinates in the map footer. */
        public void onMapPointStatus(String label, double latitude, double longitude) {
            Platform.runLater(() -> updateMapStatus(label, latitude, longitude));
        }

        /** Reports an unavailable OpenStreetMap tile to the editor footer. */
        public void onMapTileError() {
            Platform.runLater(() -> mapStatus.setText("OpenStreetMap tiles are unavailable; check your network connection."));
        }
    }
}