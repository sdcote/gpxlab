package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.ErrorDialog;
import coyote.commons.log.Log;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import javafx.stage.Stage;

import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/** Review one duplicate group before merging or skipping it. */
public final class DedupPointsReviewDialog extends Dialog<DedupPointsReviewDialog.Decision> {
    public record Decision(Entry original, List<Entry> duplicates) { }

    public DedupPointsReviewDialog(Window owner, List<Entry> entries) {
        if (owner != null) initOwner(owner);
        setTitle("Dedup Points Results");
        setResizable(true);
        getDialogPane().setStyle("-fx-background-color: #2b2b2b;");
        ButtonType next = new ButtonType("Next", ButtonBar.ButtonData.OTHER);
        ButtonType merge = new ButtonType("Merge", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, next, merge);
        TableView<Entry> table = new TableView<>(FXCollections.observableArrayList(entries));
        table.setEditable(false);
        table.getSelectionModel().setSelectionMode(SelectionMode.SINGLE);
        table.setPlaceholder(new Label("No points found"));
        table.setRowFactory(view -> {
            TableRow<Entry> row = new TableRow<>();
            MenuItem remove = new MenuItem("Remove from duplicate set");
            remove.setOnAction(event -> table.getItems().remove(row.getItem()));
            MenuItem map = new MenuItem("View");
            map.setOnAction(event -> {
                try {
                    PoiMapView.show(PoiMapView.toPoi(row.getItem()), getDialogPane().getScene().getWindow(), 14);
                } catch (Exception exception) {
                    Log.error("Could not view point on map", exception);
                    ErrorDialog.show((Stage) getDialogPane().getScene().getWindow(), "Dedup Points Error",
                            "Could not view point on map", ErrorDialog.determineRootCause(exception), exception);
                }
            });
            MenuItem tags = new MenuItem("Tags");
            tags.setOnAction(event -> {
                try {
                    new TagManagementDialog(getDialogPane().getScene().getWindow(), row.getItem()).showAndWait();
                } catch (Exception exception) {
                    Log.error("Could not manage point tags", exception);
                    ErrorDialog.show((Stage) getDialogPane().getScene().getWindow(), "Dedup Points Error",
                            "Could not manage point tags", ErrorDialog.determineRootCause(exception), exception);
                }
            });
            ContextMenu menu = new ContextMenu(map, tags, remove);
            row.contextMenuProperty().bind(javafx.beans.binding.Bindings.when(row.emptyProperty())
                    .then((ContextMenu) null).otherwise(menu));
            return row;
        });
        table.getColumns().add(column("ID", e -> Long.toString(e.id())));
        table.getColumns().add(column("Name", e -> e.waypoint().getName().orElse("")));
        table.getColumns().add(column("Latitude", e -> e.waypoint().getLatitude().toString()));
        table.getColumns().add(column("Longitude", e -> e.waypoint().getLongitude().toString()));
        table.getColumns().add(column("Elevation", e -> e.waypoint().getElevation().map(Object::toString).orElse("")));
        table.getColumns().add(column("Symbol", e -> e.waypoint().getSymbol().orElse("")));
        table.getColumns().add(column("Region", e -> e.region() == null ? "" : e.region()));
        table.getColumns().add(column("Comment", e -> e.waypoint().getComment().orElse("")));
        table.getColumns().add(column("Description", e -> e.waypoint().getDescription().orElse("")));
        table.getColumns().add(column("Source", e -> e.waypoint().getSource().orElse("")));
        Label status = new Label();
        status.setStyle("-fx-text-fill: #ffffff;");
        Runnable update = () -> {
            int selected = table.getSelectionModel().getSelectedItems().size();
            status.setText(table.getItems().size() + " records" + (selected == 0 ? "" : ", " + selected + " selected"));
            getDialogPane().lookupButton(merge).setDisable(table.getSelectionModel().getSelectedItem() == null
                    || table.getItems().size() < 2);
        };
        table.getItems().addListener((javafx.collections.ListChangeListener<Entry>) change -> update.run());
        table.getSelectionModel().selectedItemProperty().addListener((obs, old, value) -> update.run());
        entries.stream().min(Comparator.comparing(Entry::createdAt).thenComparingLong(Entry::id))
                .ifPresent(table.getSelectionModel()::select);
        update.run();
        VBox content = new VBox(10, table, status);
        content.setPadding(new Insets(20));
        content.setPrefSize(1000, 600);
        VBox.setVgrow(table, Priority.ALWAYS);
        getDialogPane().setContent(content);
        setResultConverter(button -> {
            if (button == next) return new Decision(null, List.of());
            if (button != merge) return null;
            Entry original = table.getSelectionModel().getSelectedItem();
            return new Decision(original, table.getItems().stream().filter(e -> e.id() != original.id()).toList());
        });
    }

    private static TableColumn<Entry, String> column(String title, Function<Entry, String> value) {
        TableColumn<Entry, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        column.setEditable(false);
        return column;
    }
}