package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.poi.Poi;
import io.jenetics.jpx.WayPoint;
import javafx.concurrent.Worker;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.web.WebView;
import javafx.stage.Window;

import java.util.*;

/** A reusable editor for one existing repository waypoint. Construct on the JavaFX application thread. */
public final class EditPoint extends Dialog<Void> {
    private final long id;
    private final TextField latitude = new TextField(), longitude = new TextField(), elevation = new TextField();
    private final TextField name = new TextField(), source = new TextField(), symbol = new TextField(), region = new TextField();
    private final TextArea comment = new TextArea(), description = new TextArea();
    private final Map<String, CheckBox> tags = new LinkedHashMap<>(), collections = new LinkedHashMap<>();
    private final VBox tagList = new VBox(4), collectionList = new VBox(4);
    private final WebView map = new WebView();
    private final Label status = new Label();
    private State saved;

    /** Opens the editor modally for an existing point on the JavaFX application thread.
     * @param id repository identifier
     * @param owner optional owner window
     */
    public static void showAndWait(long id, Window owner) {
        new EditPoint(owner, id).showAndWait();
    }

    /**
     * Loads an existing point and its relationships into an independent editor.
     * @param owner optional owner window
     * @param id repository identifier
     * @throws IllegalArgumentException if the point does not exist
     */
    public EditPoint(Window owner, long id) {
        this.id = id;
        if (owner != null) initOwner(owner);
        setTitle("Edit Point");
        setResizable(true);
        reload();

        GridPane fields = new GridPane();
        fields.setHgap(10); fields.setVgap(8);
        int row = 0;
        for (var pair : List.of(new Field("Name", name), new Field("Latitude", latitude),
                new Field("Longitude", longitude), new Field("Elevation (m)", elevation),
                new Field("Source", source), new Field("Symbol", symbol), new Field("Region", region),
                new Field("Comment", comment), new Field("Description", description))) {
            Label label = new Label(pair.label()); label.setLabelFor(pair.control());
            fields.add(label, 0, row); fields.add(pair.control(), 1, row++);
            GridPane.setHgrow(pair.control(), Priority.ALWAYS);
        }
        comment.setPrefRowCount(3); description.setPrefRowCount(3);
        TextField newTag = new TextField(); newTag.setPromptText("New tag name");
        Button addTag = new Button("Add Tag");
        addTag.setOnAction(event -> {
            String value = newTag.getText().strip();
            if (value.isEmpty() || value.length() > 512) { status.setText("Tag names must be 1 to 512 characters."); return; }
            addChoice(tags, tagList, value); tags.get(value).setSelected(true); newTag.clear();
        });
        VBox form = new VBox(10, fields, new Label("Tags"), tagList, new HBox(8, newTag, addTag),
                new Label("Categories (collections)"), collectionList, status);
        form.setPadding(new Insets(16));
        ScrollPane scroll = new ScrollPane(form); scroll.setFitToWidth(true); scroll.setPrefViewportWidth(430);
        map.setPrefSize(420, 400);
        map.getEngine().getLoadWorker().stateProperty().addListener((o, old, state) -> {
            if (state == Worker.State.SUCCEEDED) renderMap();
        });
        latitude.textProperty().addListener((o, old, value) -> renderMap());
        longitude.textProperty().addListener((o, old, value) -> renderMap());
        name.textProperty().addListener((o, old, value) -> renderMap());
        map.widthProperty().addListener((o, old, value) -> resizeMap());
        map.heightProperty().addListener((o, old, value) -> resizeMap());
        map.getEngine().load(Objects.requireNonNull(EditPoint.class.getResource("poi-map.html")).toExternalForm());
        getDialogPane().setContent(new HBox(10, scroll, map));
        ButtonType save = new ButtonType("Save", ButtonBar.ButtonData.APPLY);
        ButtonType revert = new ButtonType("Revert", ButtonBar.ButtonData.OTHER);
        ButtonType dismiss = new ButtonType("Dismiss", ButtonBar.ButtonData.OTHER);
        getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, dismiss, revert, save);
        getDialogPane().lookupButton(save).addEventFilter(ActionEvent.ACTION, event -> { save(); event.consume(); });
        getDialogPane().lookupButton(revert).addEventFilter(ActionEvent.ACTION, event -> {
            if (confirmDiscard()) {
                try { reload(); }
                catch (RuntimeException exception) { status.setText("Could not reload: " + exception.getMessage()); }
            }
            event.consume();
        });
        setOnCloseRequest(event -> { if (!confirmDiscard()) event.consume(); });
        getDialogPane().getScene().getWindow().addEventFilter(javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST, event -> {
            event.consume();
            close();
        });
    }

    /** Reloads the point and both choice catalogs before replacing any staged edits. */
    private void reload() {
        Entry entry = PointOfInterest.find(id).orElseThrow(() -> new IllegalArgumentException("Point not found: " + id));
        List<String> tagNames = PointOfInterest.findTags();
        List<String> collectionNames = PointOfInterest.findCollections().stream().map(item -> item.name()).toList();
        Set<String> assignedTags = new LinkedHashSet<>(PointOfInterest.tagsFor(id));
        Set<String> assignedCollections = new LinkedHashSet<>();
        PointOfInterest.collectionsFor(id).forEach(item -> assignedCollections.add(item.name()));
        State loaded = State.from(entry, assignedTags, assignedCollections);
        tags.clear(); tagList.getChildren().clear();
        collections.clear(); collectionList.getChildren().clear();
        tagNames.forEach(tag -> addChoice(tags, tagList, tag));
        collectionNames.forEach(item -> addChoice(collections, collectionList, item));
        assignedTags.forEach(tag -> addChoice(tags, tagList, tag));
        assignedCollections.forEach(item -> addChoice(collections, collectionList, item));
        saved = loaded;
        restore();
    }

    /** Adds a choice once, preserving its exact repository name. */
    private static void addChoice(Map<String, CheckBox> choices, VBox list, String value) {
        if (!choices.containsKey(value)) {
            CheckBox box = new CheckBox(value); choices.put(value, box); list.getChildren().add(box);
        }
    }

    /** Returns the currently selected relationship names. */
    private static Set<String> selected(Map<String, CheckBox> choices) {
        Set<String> result = new LinkedHashSet<>();
        choices.forEach((value, box) -> { if (box.isSelected()) result.add(value); });
        return result;
    }

    /** Captures the complete editable state without requiring valid numeric input. */
    private State current() {
        return new State(latitude.getText(), longitude.getText(), elevation.getText(), name.getText(),
                comment.getText(), description.getText(), source.getText(), symbol.getText(), region.getText(),
                selected(tags), selected(collections));
    }

    /** Restores the last successfully saved state. */
    private void restore() {
        latitude.setText(saved.latitude()); longitude.setText(saved.longitude()); elevation.setText(saved.elevation());
        name.setText(saved.name()); comment.setText(saved.comment()); description.setText(saved.description());
        source.setText(saved.source()); symbol.setText(saved.symbol()); region.setText(saved.region());
        tags.forEach((value, box) -> box.setSelected(saved.tags().contains(value)));
        collections.forEach((value, box) -> box.setSelected(saved.collections().contains(value)));
        status.setText("");
    }

    /** Requests confirmation only when the form differs from its saved state. */
    private boolean confirmDiscard() {
        if (saved.equals(current())) return true;
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, "Discard unsaved changes?", ButtonType.YES, ButtonType.NO);
        alert.initOwner(getDialogPane().getScene().getWindow());
        alert.setTitle("Discard Changes"); alert.setHeaderText(null);
        return alert.showAndWait().orElse(ButtonType.NO) == ButtonType.YES;
    }

    /** Validates and atomically saves all fields and assignments, keeping the dialog open. */
    private void save() {
        try {
            State state = current();
            WayPoint waypoint = state.waypoint();
            Entry updated = PointOfInterest.update(id, waypoint, emptyToNull(state.region()), state.tags(), state.collections())
                    .orElseThrow(() -> new IllegalStateException("The point no longer exists."));
            saved = State.from(updated, state.tags(), state.collections());
            restore(); status.setText("Changes saved.");
        } catch (RuntimeException exception) {
            status.setText("Could not save: " + exception.getMessage());
        }
    }

    /** Updates this dialog's map when coordinates are valid and the map is ready. */
    private void renderMap() {
        if (map.getEngine().getLoadWorker().getState() != Worker.State.SUCCEEDED) return;
        try {
            double lat = coordinate(latitude.getText(), 90), lon = coordinate(longitude.getText(), 180);
            Poi poi = new Poi("waypoint", id, lat, lon, name.getText().isEmpty() ? Map.of() : Map.of("name", name.getText()));
            map.getEngine().executeScript(new PoiMapView.ViewState(poi, null, 14).script());
        } catch (RuntimeException ignored) {
            // Incomplete coordinates cannot be rendered while the user is typing.
        }
    }

    /** Keeps the embedded Leaflet map aligned with its viewport. */
    private void resizeMap() {
        if (map.getEngine().getLoadWorker().getState() == Worker.State.SUCCEEDED) {
            try { map.getEngine().executeScript("resizeMap()"); } catch (RuntimeException ignored) { }
        }
    }

    /** Parses a finite coordinate in the supplied symmetric range. */
    static double coordinate(String text, double limit) {
        double value = Double.parseDouble(text.strip());
        if (!Double.isFinite(value) || Math.abs(value) > limit) throw new IllegalArgumentException("Invalid coordinate: " + text);
        return value;
    }

    /** Converts an empty optional field to the repository's null representation. */
    private static String emptyToNull(String text) { return text.isEmpty() ? null : text; }

    /** A label and its corresponding form control. */
    private record Field(String label, Control control) { }

    /** Immutable form snapshot used for dirty comparison and validation. */
    record State(String latitude, String longitude, String elevation, String name, String comment,
                 String description, String source, String symbol, String region, Set<String> tags, Set<String> collections) {
        /** Captures a repository entry and its current assignments. */
        static State from(Entry entry, Set<String> tags, Set<String> collections) {
            WayPoint p = entry.waypoint();
            return new State(Double.toString(p.getLatitude().doubleValue()), Double.toString(p.getLongitude().doubleValue()),
                    p.getElevation().map(e -> Double.toString(e.doubleValue())).orElse(""), p.getName().orElse(""),
                    p.getComment().orElse(""), p.getDescription().orElse(""), p.getSource().orElse(""),
                    p.getSymbol().orElse(""), Objects.toString(entry.region(), ""), Set.copyOf(tags), Set.copyOf(collections));
        }

        /** Builds a validated waypoint from the editable persisted fields. */
        WayPoint waypoint() {
            WayPoint.Builder builder = WayPoint.builder().lat(coordinate(latitude, 90)).lon(coordinate(longitude, 180));
            if (!elevation.isBlank()) {
                double value = Double.parseDouble(elevation.strip());
                if (!Double.isFinite(value)) throw new IllegalArgumentException("Invalid elevation");
                builder.ele(value);
            }
            builder.name(emptyToNull(name)).cmt(emptyToNull(comment)).desc(emptyToNull(description))
                    .src(emptyToNull(source)).sym(emptyToNull(symbol));
            return builder.build();
        }
    }
}