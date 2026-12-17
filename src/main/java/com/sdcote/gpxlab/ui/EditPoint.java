package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.poi.Poi;
import io.jenetics.jpx.WayPoint;
import javafx.application.Platform;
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
    private final TextField name = new TextField(), source = new TextField(), region = new TextField();
    private final ComboBox<String> symbol = new ComboBox<>();
    private final List<String> symbols = new ArrayList<>();
    private boolean updatingSymbols;
    private final TextArea comment = new TextArea(), description = new TextArea();
    private final MembershipEditor tags = new MembershipEditor("tag"), collections = new MembershipEditor("category");
    private final WebView map = new WebView();
    private final Label status = new Label();
    private State saved;
    private boolean abandoning;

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
        setDialogPane(new DialogPane() {
            /** Positions the dialog actions at the lower right with the form's margin.
             * @return the container holding the configured button bar
             */
            @Override
            protected javafx.scene.Node createButtonBar() {
                ButtonBar bar = (ButtonBar) super.createButtonBar();
                bar.setButtonOrder("CUAH");
                HBox box = new HBox(bar);
                box.setAlignment(javafx.geometry.Pos.CENTER_RIGHT);
                box.setPadding(new Insets(0, 16, 16, 0));
                return box;
            }
        });
        setTitle("Edit Point");
        setResizable(true);
        symbol.setId("symbol-choice");
        symbol.setEditable(true);
        symbol.setMaxWidth(Double.MAX_VALUE);
        symbol.getEditor().textProperty().addListener((o, old, value) -> filterSymbols(value));
        reload();

        GridPane fields = new GridPane();
        fields.setHgap(10); fields.setVgap(8);
        int row = 0;
        for (var pair : List.of(new Field("Name", name), new Field("Latitude", latitude),
                new Field("Longitude", longitude), new Field("Elevation (m)", elevation),
                new Field("Source", source), new Field("Symbol", symbol), new Field("Region", region),
                new Field("Description", description), new Field("Comment", comment))) {
            Label label = new Label(pair.label()); label.setLabelFor(pair.control());
            label.setMinWidth(Region.USE_PREF_SIZE);
            fields.add(label, 0, row); fields.add(pair.control(), 1, row++);
            GridPane.setHgrow(pair.control(), Priority.ALWAYS);
        }
        comment.setPrefRowCount(3); description.setPrefRowCount(3);
        VBox form = new VBox(10, fields, new Label("Tags"), tags, new Label("Categories"), collections, status);
        form.setPadding(new Insets(16));
        ScrollPane scroll = new ScrollPane(form); scroll.setFitToWidth(true); scroll.setPrefViewportWidth(430);
        scroll.setMinWidth(320); scroll.setMaxWidth(480);
        map.setMinSize(200, 200); map.setPrefSize(420, 400); map.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        map.getEngine().getLoadWorker().stateProperty().addListener((o, old, state) -> {
            if (state == Worker.State.SUCCEEDED) renderMap();
        });
        latitude.textProperty().addListener((o, old, value) -> renderMap());
        longitude.textProperty().addListener((o, old, value) -> renderMap());
        name.textProperty().addListener((o, old, value) -> renderMap());
        map.widthProperty().addListener((o, old, value) -> resizeMap());
        map.heightProperty().addListener((o, old, value) -> resizeMap());
        map.getEngine().load(Objects.requireNonNull(EditPoint.class.getResource("poi-map.html")).toExternalForm());
        HBox content = new HBox(10, scroll, map);
        HBox.setHgrow(map, Priority.ALWAYS);
        getDialogPane().setContent(content);
        ButtonType save = new ButtonType("Save", ButtonBar.ButtonData.APPLY);
        ButtonType revert = new ButtonType("Revert", ButtonBar.ButtonData.OTHER);
        ButtonType dismiss = new ButtonType("Dismiss", ButtonBar.ButtonData.OTHER);
        getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, revert, save, dismiss);
        ButtonBar.setButtonData(getDialogPane().lookupButton(dismiss), ButtonBar.ButtonData.HELP);
        getDialogPane().lookupButton(ButtonType.CANCEL).addEventFilter(ActionEvent.ACTION, event -> {
            event.consume();
            abandoning = true;
            try { close(); } finally { abandoning = false; }
        });
        getDialogPane().lookupButton(save).addEventFilter(ActionEvent.ACTION, event -> { save(); event.consume(); });
        getDialogPane().lookupButton(revert).addEventFilter(ActionEvent.ACTION, event -> {
            try { reload(); }
            catch (RuntimeException exception) { status.setText("Could not reload: " + exception.getMessage()); }
            event.consume();
        });
        setOnCloseRequest(event -> { if (!abandoning && !confirmDiscard()) event.consume(); });
        for (TextInputControl field : List.of(name, latitude, longitude, elevation, source, symbol.getEditor(), region, comment, description)) {
            field.textProperty().addListener((o, old, value) -> updateDirtyState());
        }
        tags.applied.getItems().addListener((javafx.collections.ListChangeListener<String>) change -> updateDirtyState());
        collections.applied.getItems().addListener((javafx.collections.ListChangeListener<String>) change -> updateDirtyState());
        updateDirtyState();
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
        List<String> symbolNames = PointOfInterest.findSymbols();
        Set<String> assignedTags = new LinkedHashSet<>(PointOfInterest.tagsFor(id));
        Set<String> assignedCollections = new LinkedHashSet<>();
        PointOfInterest.collectionsFor(id).forEach(item -> assignedCollections.add(item.name()));
        State loaded = State.from(entry, assignedTags, assignedCollections);
        tags.load(tagNames, assignedTags);
        collections.load(collectionNames, assignedCollections);
        symbols.clear(); symbols.addAll(symbolNames);
        saved = loaded;
        restore();
    }


    /** Captures the complete editable state without requiring valid numeric input. */
    private State current() {
        return new State(latitude.getText(), longitude.getText(), elevation.getText(), name.getText(),
                comment.getText(), description.getText(), source.getText(), symbol.getEditor().getText(), region.getText(),
                tags.selected(), collections.selected());
    }

    /** Restores the last successfully saved state. */
    private void restore() {
        latitude.setText(saved.latitude()); longitude.setText(saved.longitude()); elevation.setText(saved.elevation());
        name.setText(saved.name()); comment.setText(saved.comment()); description.setText(saved.description());
        source.setText(saved.source()); region.setText(saved.region());
        updatingSymbols = true;
        try {
            symbol.getItems().setAll(symbols);
            symbol.setValue(saved.symbol());
            symbol.getEditor().setText(saved.symbol());
        } finally { updatingSymbols = false; }
        tags.setSelected(saved.tags());
        collections.setSelected(saved.collections());
        status.setText("");
        updateDirtyState();
    }

    /** Reflects changes against the last loaded or saved state in the title and Cancel button. */
    private void updateDirtyState() {
        if (saved == null || getDialogPane().lookupButton(ButtonType.CANCEL) == null) return;
        boolean dirty = !saved.equals(current());
        setTitle(dirty ? "Edit Point*" : "Edit Point");
        getDialogPane().lookupButton(ButtonType.CANCEL).setDisable(!dirty);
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
            if (!state.symbol().isEmpty() && !symbols.contains(state.symbol())) {
                symbols.add(state.symbol());
                symbols.sort(Comparator.naturalOrder());
            }
            tags.catalog.addAll(state.tags().stream().filter(item -> !tags.catalog.contains(item)).toList());
            collections.catalog.addAll(state.collections().stream().filter(item -> !collections.catalog.contains(item)).toList());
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
        Platform.runLater(() -> {
            if (map.getEngine().getLoadWorker().getState() == Worker.State.SUCCEEDED) {
                try { map.getEngine().executeScript("resizeMap()"); } catch (RuntimeException ignored) { }
            }
        });
    }

    /** Parses a finite coordinate in the supplied symmetric range. */
    static double coordinate(String text, double limit) {
        double value = Double.parseDouble(text.strip());
        if (!Double.isFinite(value) || Math.abs(value) > limit) throw new IllegalArgumentException("Invalid coordinate: " + text);
        return value;
    }

    /** Converts an empty optional field to the repository's null representation. */
    private static String emptyToNull(String text) { return text.isEmpty() ? null : text; }

    /** Filters repository symbols as the editable choice text changes, preserving uncommitted input.
     * @param text current editor text
     */
    private void filterSymbols(String text) {
        if (updatingSymbols) return;
        updatingSymbols = true;
        try {
            int caret = symbol.getEditor().getCaretPosition();
            String query = text == null ? "" : text.toLowerCase(Locale.ROOT);
            symbol.getItems().setAll(symbols.stream()
                    .filter(item -> item.toLowerCase(Locale.ROOT).contains(query)).toList());
            symbol.getEditor().setText(text);
            symbol.getEditor().positionCaret(caret);
            if (symbol.getEditor().isFocused() && !symbol.getItems().isEmpty()) symbol.show();
        } finally { updatingSymbols = false; }
    }

    /** Compact staged membership editor with searchable repository suggestions. */
    private final class MembershipEditor extends VBox {
        private final TextField search = new TextField();
        private final ListView<String> applied = new ListView<>();
        private final ListView<String> suggestions = new ListView<>();
        private final List<String> catalog = new ArrayList<>();
        private final String kind;

        /** Creates a membership editor for the named relationship kind.
         * @param kind singular name used in prompts and validation messages
         */
        private MembershipEditor(String kind) {
            super(4);
            this.kind = kind;
            search.setPromptText("Search or add " + kind);
            search.setId(kind + "-search");
            applied.setId(kind + "-applied");
            suggestions.setId(kind + "-suggestions");
            applied.setPrefHeight(76); applied.setMinHeight(76); applied.setMaxHeight(76);
            suggestions.setPrefHeight(76); suggestions.setMinHeight(76); suggestions.setMaxHeight(76);
            suggestions.setVisible(false); suggestions.setManaged(false);
            search.textProperty().addListener((o, old, value) -> updateSuggestions());
            search.setOnAction(event -> {
                String value = search.getText().strip();
                if (!suggestions.getItems().isEmpty()) {
                    value = suggestions.getItems().stream().filter(item -> item.equalsIgnoreCase(valueFromSearch()))
                            .findFirst().orElse(suggestions.getItems().getFirst());
                }
                add(value);
            });
            suggestions.setCellFactory(view -> {
                ListCell<String> cell = new ListCell<>() {
                    @Override protected void updateItem(String item, boolean empty) {
                        super.updateItem(item, empty);
                        setText(empty ? null : item);
                    }
                };
                cell.setOnMouseClicked(event -> {
                    if (!cell.isEmpty() && event.getButton() == javafx.scene.input.MouseButton.PRIMARY && event.getClickCount() == 2)
                        add(cell.getItem());
                });
                return cell;
            });
            applied.setCellFactory(view -> {
                ListCell<String> cell = new ListCell<>() {
                    @Override protected void updateItem(String item, boolean empty) {
                        super.updateItem(item, empty);
                        setText(empty ? null : item);
                        setContextMenu(empty ? null : getProperties().get("menu") instanceof ContextMenu menu ? menu : null);
                    }
                };
                MenuItem delete = new MenuItem("Remove");
                delete.setOnAction(event -> applied.getItems().remove(cell.getItem()));
                cell.getProperties().put("menu", new ContextMenu(delete));
                return cell;
            });
            getChildren().addAll(search, suggestions, applied);
        }

        /** Returns the trimmed search text for matching. @return entered name */
        private String valueFromSearch() { return search.getText().strip(); }

        /** Refreshes matching unassigned names without changing the staged membership. */
        private void updateSuggestions() {
            String query = valueFromSearch().toLowerCase(Locale.ROOT);
            suggestions.getItems().setAll(query.isEmpty() ? List.of() : catalog.stream()
                    .filter(item -> item.toLowerCase(Locale.ROOT).contains(query) && !applied.getItems().contains(item)).toList());
            boolean visible = !suggestions.getItems().isEmpty();
            suggestions.setVisible(visible); suggestions.setManaged(visible);
        }

        /** Stages a valid name for assignment. @param value name to assign */
        private void add(String value) {
            if (value.isEmpty() || value.length() > 512) {
                status.setText(kind + " names must be 1 to 512 characters.");
                return;
            }
            if (!applied.getItems().contains(value)) applied.getItems().add(value);
            search.clear();
            status.setText("");
        }

        /** Replaces the catalog and staged assignments after a successful reload.
         * @param names available names
         * @param selected assigned names
         */
        private void load(Collection<String> names, Set<String> selected) {
            catalog.clear(); catalog.addAll(names);
            setSelected(selected);
            search.clear();
        }

        /** Replaces staged assignments. @param names assigned names */
        private void setSelected(Set<String> names) { applied.getItems().setAll(names.stream().sorted().toList()); }

        /** Returns staged assignments. @return independent set of names */
        private Set<String> selected() { return Set.copyOf(applied.getItems()); }
    }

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