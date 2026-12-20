package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.ErrorDialog;
import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import coyote.commons.log.Log;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.SelectionMode;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.List;
import java.util.function.Function;

/** Displays one anonymous point and lets the user delete it, skip it, or cancel the scan. */
public final class AnonymousPointsReviewDialog extends Dialog<AnonymousPointsReviewDialog.Decision> {
    /** User action for the currently displayed anonymous point. */
    public enum Decision { DELETE, NEXT }

    /**
     * Creates the review dialog for a single anonymous point.
     *
     * @param owner optional owner window
     * @param entry anonymous point under review
     * @throws NullPointerException if entry is null
     */
    public AnonymousPointsReviewDialog(Window owner, Entry entry) {
        if (owner != null) initOwner(owner);
        java.util.Objects.requireNonNull(entry, "entry");
        setTitle("Anonymous Points Review");
        setResizable(true);
        getDialogPane().setStyle("-fx-background-color: #2b2b2b;");
        ButtonType cancel = ButtonType.CANCEL;
        ButtonType next = new ButtonType("Next", ButtonBar.ButtonData.OTHER);
        ButtonType delete = new ButtonType("Delete", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(cancel, next, delete);

        TableView<Entry> table = new TableView<>(FXCollections.observableArrayList(List.of(entry)));
        table.setId("anonymous-review-table");
        table.setEditable(false);
        table.getSelectionModel().setSelectionMode(SelectionMode.SINGLE);
        table.setPlaceholder(new Label("No anonymous points found"));
        table.setRowFactory(view -> {
            TableRow<Entry> row = new TableRow<>();
            MenuItem map = new MenuItem("View");
            map.setOnAction(event -> {
                try {
                    PoiMapView.show(PoiMapView.toPoi(row.getItem()), getDialogPane().getScene().getWindow(), 14);
                } catch (Exception exception) {
                    Log.error("Could not view anonymous point on map", exception);
                    ErrorDialog.show((Stage) getDialogPane().getScene().getWindow(), "Anonymous Points Error",
                            "Could not view point on map", ErrorDialog.determineRootCause(exception), exception);
                }
            });
            MenuItem tags = new MenuItem("Tags");
            tags.setOnAction(event -> {
                try {
                    new TagManagementDialog(getDialogPane().getScene().getWindow(), row.getItem()).showAndWait();
                } catch (Exception exception) {
                    Log.error("Could not manage anonymous point tags", exception);
                    ErrorDialog.show((Stage) getDialogPane().getScene().getWindow(), "Anonymous Points Error",
                            "Could not manage point tags", ErrorDialog.determineRootCause(exception), exception);
                }
            });
            ContextMenu menu = new ContextMenu(map, tags);
            row.contextMenuProperty().bind(javafx.beans.binding.Bindings.when(row.emptyProperty())
                    .then((ContextMenu) null).otherwise(menu));
            return row;
        });
        table.getColumns().add(column("ID", value -> Long.toString(value.id())));
        table.getColumns().add(column("Name", value -> value.waypoint().getName().orElse("")));
        table.getColumns().add(column("Latitude", value -> value.waypoint().getLatitude().toString()));
        table.getColumns().add(column("Longitude", value -> value.waypoint().getLongitude().toString()));
        table.getColumns().add(column("Elevation", value -> value.waypoint().getElevation().map(Object::toString).orElse("")));
        table.getColumns().add(column("Symbol", value -> value.waypoint().getSymbol().orElse("")));
        table.getColumns().add(column("Region", value -> value.region() == null ? "" : value.region()));
        table.getColumns().add(column("Comment", value -> value.waypoint().getComment().orElse("")));
        table.getColumns().add(column("Description", value -> value.waypoint().getDescription().orElse("")));
        table.getColumns().add(column("Source", value -> value.waypoint().getSource().orElse("")));

        Label status = new Label("1 anonymous point found");
        status.setStyle("-fx-text-fill: #ffffff;");
        VBox content = new VBox(10, table, status);
        content.setPadding(new Insets(20));
        content.setPrefSize(1000, 600);
        VBox.setVgrow(table, Priority.ALWAYS);
        getDialogPane().setContent(content);
        setResultConverter(button -> button == delete ? Decision.DELETE : button == next ? Decision.NEXT : null);
    }

    /**
     * Creates a non-editable string column for a point field.
     *
     * @param title visible column title
     * @param value function producing the cell text
     * @return configured table column
     */
    private static TableColumn<Entry, String> column(String title, Function<Entry, String> value) {
        TableColumn<Entry, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        column.setEditable(false);
        return column;
    }
}