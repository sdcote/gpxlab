package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.ErrorDialog;
import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import coyote.commons.log.Log;
import javafx.animation.PauseTransition;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.Dialog;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** Results and actions for a completed Get Points search. */
public final class GetPointsResultsDialog extends Dialog<Void> {
    /** Formats understood by the results actions. */
    public enum Format {
        GPX("GPX", "gpx"), GEOJSON("geoJSON", "geojson"), CSV("CSV", "csv"), YAML("YAML", "yml");

        private final String label;
        private final String extension;

        Format(String label, String extension) {
            this.label = label;
            this.extension = extension;
        }
    }

    /** Adapter implemented by the export utility integration. */
    public interface Exporter {
        /** Formats the supplied points for the clipboard. */
        String format(Format format, List<Entry> points) throws Exception;

        /** Writes the supplied points to the chosen file. */
        void save(Format format, List<Entry> points, Path path) throws Exception;
    }

    private final TableView<Entry> table = new TableView<>();
    private final Label status = new Label();
    private final PauseTransition copyStatusTimer = new PauseTransition(Duration.seconds(3));
    private final Exporter exporter;
    private final String fileBaseName;

    /**
     * Creates the results dialog on the JavaFX application thread.
     *
     * @param owner owner window, or null
     * @param results completed search results
     * @param suggestedName search-derived file name without an extension, or null
     * @param exporter adapter to the export utility
     */
    public GetPointsResultsDialog(Window owner, List<Entry> results, String suggestedName, Exporter exporter) {
        this.exporter = Objects.requireNonNull(exporter, "exporter");
        this.fileBaseName = safeFileName(suggestedName);
        if (owner != null) initOwner(owner);
        setTitle("Get Points Results");
        setResizable(true);
        getDialogPane().setStyle("-fx-background-color: #2b2b2b;");
        getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        ((Button) getDialogPane().lookupButton(ButtonType.CLOSE)).setText("Dismiss");

        table.setId("get-points-results-table");
        table.setItems(FXCollections.observableArrayList(List.copyOf(results)));
        table.setEditable(false);
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        table.setPlaceholder(new Label("No points found"));
        table.setRowFactory(view -> {
            TableRow<Entry> row = new TableRow<>();
            MenuItem selectAll = new MenuItem("Select All");
            selectAll.setOnAction(event -> table.getSelectionModel().selectAll());
            MenuItem selectNone = new MenuItem("Select None");
            selectNone.setOnAction(event -> table.getSelectionModel().clearSelection());
            MenuItem map = new MenuItem("View");
            map.setOnAction(event -> {
                try {
                    PoiMapView.show(PoiMapView.toPoi(row.getItem()), getDialogPane().getScene().getWindow(), 14);
                } catch (Exception exception) {
                    showError("Could not view point on map", exception);
                }
            });
            MenuItem edit = new MenuItem("Edit");
            edit.setOnAction(event -> {
                Entry point = row.getItem();
                if (point == null) return;
                try {
                    EditPoint.showAndWait(point.id(), getDialogPane().getScene().getWindow());
                    var refreshed = PointOfInterest.find(point.id());
                    int index = table.getItems().indexOf(point);
                    if (index >= 0) {
                        if (refreshed.isPresent()) table.getItems().set(index, refreshed.get());
                        else table.getItems().remove(index);
                        updateCount();
                    }
                } catch (Exception exception) {
                    showError("Could not edit point", exception);
                }
            });
            row.setOnMouseClicked(event -> {
                if (!row.isEmpty() && event.getButton() == javafx.scene.input.MouseButton.PRIMARY
                        && event.getClickCount() == 2) map.fire();
            });
            MenuItem tags = new MenuItem("Tags");
            tags.setOnAction(event -> {
                try {
                    List<Entry> selected = table.getSelectionModel().getSelectedItems();
                    List<Entry> points = selected.contains(row.getItem()) ? List.copyOf(selected) : List.of(row.getItem());
                    new TagManagementDialog(getDialogPane().getScene().getWindow(), points).showAndWait();
                } catch (Exception exception) {
                    showError("Could not manage point tags", exception);
                }
            });
            ContextMenu menu = new ContextMenu(map, edit, tags, selectAll, selectNone);
            row.contextMenuProperty().bind(javafx.beans.binding.Bindings.when(row.emptyProperty())
                    .then((ContextMenu) null).otherwise(menu));
            return row;
        });
        table.getColumns().add(column("ID", entry -> Long.toString(entry.id())));
        table.getColumns().add(column("Name", entry -> entry.waypoint().getName().orElse("")));
        table.getColumns().add(column("Latitude", entry -> entry.waypoint().getLatitude().toString()));
        table.getColumns().add(column("Longitude", entry -> entry.waypoint().getLongitude().toString()));
        table.getColumns().add(column("Elevation", entry -> entry.waypoint().getElevation().map(Object::toString).orElse("")));
        table.getColumns().add(column("Symbol", entry -> entry.waypoint().getSymbol().orElse("")));
        table.getColumns().add(column("Region", entry -> entry.region() == null ? "" : entry.region()));
        table.getColumns().add(column("Description", entry -> entry.waypoint().getDescription().orElse("")));
        table.getColumns().add(column("Comment", entry -> entry.waypoint().getComment().orElse("")
                .replaceFirst("\\R[\\s\\S]*", "...")));
        table.getColumns().add(column("Source", entry -> entry.waypoint().getSource().orElse("")));

        GridPane actions = new GridPane();
        actions.setHgap(8);
        actions.setVgap(8);
        Format[] formats = Format.values();
        for (int i = 0; i < formats.length; i++) {
            Format format = formats[i];
            Button copy = actionButton("Copy to " + format.label);
            copy.setOnAction(event -> copy(format));
            Button save = actionButton("Save to " + format.label);
            save.setOnAction(event -> save(format));
            actions.add(copy, i, 0);
            actions.add(save, i, 1);
        }

        status.setStyle("-fx-text-fill: #ffffff;");
        copyStatusTimer.setOnFinished(event -> updateCount());
        table.getSelectionModel().getSelectedItems().addListener((ListChangeListener<Entry>) change -> {
            if (copyStatusTimer.getStatus() != javafx.animation.Animation.Status.RUNNING) updateCount();
        });
        updateCount();
        setOnHidden(event -> copyStatusTimer.stop());
        VBox content = new VBox(10, table, actions, status);
        content.setPadding(new Insets(20));
        content.setPrefSize(1000, 600);
        VBox.setVgrow(table, Priority.ALWAYS);
        getDialogPane().setContent(content);
    }

    private static TableColumn<Entry, String> column(String title, Function<Entry, String> value) {
        TableColumn<Entry, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        column.setEditable(false);
        return column;
    }

    private static Button actionButton(String text) {
        Button button = new Button(text);
        button.setStyle("-fx-background-color: #3c3f41; -fx-text-fill: #ffffff;");
        button.setMaxWidth(Double.MAX_VALUE);
        button.setAlignment(Pos.CENTER);
        return button;
    }

    private List<Entry> pointsToExport() {
        List<Entry> selected = table.getSelectionModel().getSelectedItems();
        return List.copyOf(selected.isEmpty() ? table.getItems() : selected);
    }

    private void updateCount() {
        int selected = table.getSelectionModel().getSelectedItems().size();
        status.setText(table.getItems().size() + " records" + (selected == 0 ? "" : ", " + selected + " selected"));
    }

    private void copy(Format format) {
        try {
            List<Entry> points = pointsToExport();
            ClipboardContent content = new ClipboardContent();
            content.putString(Objects.requireNonNull(exporter.format(format, points), "exported text"));
            if (!Clipboard.getSystemClipboard().setContent(content)) {
                throw new IllegalStateException("Could not write to the clipboard");
            }
            status.setText(points.size() + " " + format.label + " records copied to the clipboard");
            copyStatusTimer.playFromStart();
        } catch (Exception exception) {
            showError("Could not copy points", exception);
        }
    }

    private void save(Format format) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save Points to " + format.label);
        chooser.setInitialFileName(fileBaseName + "." + format.extension);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(format.label + " files", "*." + format.extension));
        File file = chooser.showSaveDialog(getDialogPane().getScene().getWindow());
        if (file == null) return;
        try {
            exporter.save(format, pointsToExport(), file.toPath());
        } catch (Exception exception) {
            showError("Could not save points", exception);
        }
    }

    private void showError(String message, Exception exception) {
        Log.error(message, exception);
        ErrorDialog.show((Stage) getDialogPane().getScene().getWindow(), "Get Points Error",
                message, ErrorDialog.determineRootCause(exception), exception);
    }

    private static String safeFileName(String name) {
        if (name == null || name.isBlank()) return "points";
        String safe = name.trim().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        return safe.equals(".") || safe.equals("..") ? "points" : safe;
    }
}