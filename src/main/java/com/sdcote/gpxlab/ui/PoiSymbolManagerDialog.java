package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.GetPoints;
import com.sdcote.gpxlab.data.PointOfInterest;
import coyote.commons.log.Log;
import javafx.beans.binding.Bindings;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** A searchable view of distinct POI symbols with actions to inspect or move their records. */
public final class PoiSymbolManagerDialog extends Dialog<Void> {
    private final TextField searchBox = new TextField();
    private final Button clearButton = new Button("Clear");
    private final ButtonType refreshButtonType = new ButtonType("Refresh", ButtonBar.ButtonData.OTHER);
    private final ListView<String> symbolList = new ListView<>();
    private final Label status = new Label();
    private List<String> symbols;

    /** A dialog pane that renders buttons in their declared order. */
    private static final class OrderedDialogPane extends DialogPane {
        /** Creates a button bar that preserves the declared order of the dialog buttons.
         *
         * @return the button bar configured with no platform-specific reordering
         */
        @Override
        protected Node createButtonBar() {
            ButtonBar buttonBar = (ButtonBar) super.createButtonBar();
            buttonBar.setButtonOrder(ButtonBar.BUTTON_ORDER_NONE);
            return buttonBar;
        }
    }

    /**
     * Creates a symbol manager dialog and loads the repository symbol snapshot.
     *
     * @param owner optional owner window
     * @throws PointOfInterest.RepositoryException if the POIs cannot be loaded
     */
    public PoiSymbolManagerDialog(Window owner) {
        if (owner != null) initOwner(owner);
        setDialogPane(new OrderedDialogPane());
        symbols = PointOfInterest.findSymbols();
        setTitle("Manage POI Symbols");
        setResizable(true);

        searchBox.setId("symbol-search");
        searchBox.setPromptText("Search symbols");
        searchBox.setAccessibleText("Search symbols");
        searchBox.textProperty().addListener((observable, oldValue, newValue) -> refreshSymbolList());

        clearButton.setId("symbol-clear");
        clearButton.setAccessibleText("Clear symbol search");
        clearButton.setOnAction(event -> searchBox.clear());
        HBox searchRow = new HBox(8, searchBox, clearButton);
        HBox.setHgrow(searchBox, Priority.ALWAYS);

        symbolList.setId("symbol-list");
        symbolList.setAccessibleText("POI symbols");
        symbolList.setPrefHeight(320);
        symbolList.setMinWidth(360);
        symbolList.setCellFactory(view -> createSymbolCell());

        status.setId("symbol-status");
        status.setWrapText(true);
        VBox content = new VBox(10, searchRow, symbolList, status);
        content.setPadding(new Insets(16));
        content.setPrefWidth(440);
        getDialogPane().setContent(content);
        getDialogPane().addEventFilter(KeyEvent.KEY_PRESSED, this::handleKeyPressed);
        getDialogPane().getButtonTypes().add(refreshButtonType);
        getDialogPane().getButtonTypes().add(new ButtonType("Dismiss", ButtonBar.ButtonData.CANCEL_CLOSE));
        Button refreshButton = (Button) getDialogPane().lookupButton(refreshButtonType);
        refreshButton.setId("symbol-refresh");
        refreshButton.addEventFilter(ActionEvent.ACTION, event -> {
            refreshSymbols();
            event.consume();
        });
        refreshSymbolList();
    }

    /**
     * Displays the symbol manager and waits for the user to dismiss it.
     *
     * @param owner optional owner window
     */
    public static void show(Window owner) {
        new PoiSymbolManagerDialog(owner).showAndWait();
    }

    /** Refreshes the visible symbols from the loaded snapshot using a case-insensitive substring query. */
    private void refreshSymbolList() {
        String query = searchBox.getText();
        String substringQuery = query.isEmpty() ? query : "*" + query;
        List<String> matches = symbols.stream()
                .filter(symbol -> PoiTagManagerDialog.matchesSearch(symbol, substringQuery))
                .toList();
        symbolList.getItems().setAll(matches);
        symbolList.getSelectionModel().clearSelection();
    }

    /** Reloads distinct symbols from the repository and reapplies the current search.
     *
     * @return whether the repository snapshot was refreshed successfully
     */
    private boolean refreshSymbols() {
        try {
            List<String> refreshedSymbols = PointOfInterest.findSymbols();
            symbols = refreshedSymbols;
            refreshSymbolList();
            status.setText("Symbols refreshed.");
            return true;
        } catch (RuntimeException exception) {
            Log.error("Could not refresh POI symbols", exception);
            String message = exception.getMessage();
            status.setText(message == null || message.isBlank()
                    ? "Could not refresh POI symbols." : message);
            return false;
        }
    }

    /** Opens the destination chooser and moves all matching POIs when the user confirms a selection.
     *
     * @param currentSymbol exact source value from the clicked list row
     */
    private void moveSymbol(String currentSymbol) {
        try {
            Optional<String> destination = showMoveDestinationDialog(currentSymbol);
            if (destination.isEmpty()) return;
            int moved = PointOfInterest.moveSymbol(currentSymbol, destination.get());
            if (refreshSymbols()) {
                status.setText("Moved " + moved + (moved == 1 ? " POI." : " POIs."));
            }
        } catch (RuntimeException exception) {
            Log.error("Could not move POI symbol " + currentSymbol, exception);
            String message = exception.getMessage();
            status.setText(message == null || message.isBlank()
                    ? "Could not move POI symbols." : message);
        }
    }

    /** Creates and displays a chooser containing the repository's current distinct symbol values.
     *
     * @param currentSymbol exact source value shown by the selected row
     * @return the selected destination, or empty when the user cancels
     */
    private Optional<String> showMoveDestinationDialog(String currentSymbol) {
        Dialog<String> destinationDialog = new Dialog<>();
        destinationDialog.setTitle("Move POIs to Symbol");
        destinationDialog.setHeaderText("Select a destination for \"" + currentSymbol + "\".");
        destinationDialog.setResizable(true);
        Window owner = getDialogPane().getScene() == null
                ? null : getDialogPane().getScene().getWindow();
        if (owner != null) destinationDialog.initOwner(owner);

        ListView<String> destinationList = new ListView<>();
        destinationList.setId("symbol-move-destination-list");
        destinationList.setAccessibleText("Destination symbols");
        List<String> destinationSymbols = PointOfInterest.findSymbols();
        destinationList.getItems().setAll(destinationSymbols);
        destinationList.setPrefHeight(300);
        destinationList.setMinWidth(360);
        TextField destinationSearch = new TextField();
        destinationSearch.setId("symbol-move-search");
        destinationSearch.setPromptText("Search symbols");
        destinationSearch.setAccessibleText("Search destination symbols");
        destinationSearch.textProperty().addListener((observable, oldValue, newValue) ->
                filterDestinationSymbols(destinationSearch, destinationList, destinationSymbols));
        VBox content = new VBox(10, new Label("Choose the symbol to assign to these POIs:"),
                destinationSearch, destinationList);
        content.setPadding(new Insets(16));
        content.setPrefWidth(420);
        destinationDialog.getDialogPane().setContent(content);
        destinationDialog.setOnShown(event -> destinationSearch.requestFocus());

        ButtonType cancelType = new ButtonType("Cancel", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType moveType = new ButtonType("Move", ButtonBar.ButtonData.OK_DONE);
        destinationDialog.getDialogPane().getButtonTypes().addAll(cancelType, moveType);
        Button cancelButton = (Button) destinationDialog.getDialogPane().lookupButton(cancelType);
        cancelButton.setId("symbol-move-cancel");
        Button moveButton = (Button) destinationDialog.getDialogPane().lookupButton(moveType);
        moveButton.setId("symbol-move-confirm");
        moveButton.disableProperty().bind(Bindings.isNull(destinationList.getSelectionModel().selectedItemProperty()));
        destinationDialog.setResultConverter(button -> button == moveType
                ? destinationList.getSelectionModel().getSelectedItem() : null);
        return destinationDialog.showAndWait();
    }

    /** Filters the destination snapshot by a case-insensitive substring and keeps only visible selections.
     *
     * @param searchField field containing the user's search query
     * @param destinationList list displaying matching destinations
     * @param destinationSymbols complete sorted destination snapshot
     */
    private void filterDestinationSymbols(TextField searchField, ListView<String> destinationList,
                                          List<String> destinationSymbols) {
        String selectedSymbol = destinationList.getSelectionModel().getSelectedItem();
        String query = searchField.getText().toLowerCase(Locale.ROOT);
        List<String> matches = destinationSymbols.stream()
                .filter(symbol -> symbol.toLowerCase(Locale.ROOT).contains(query))
                .toList();
        destinationList.getSelectionModel().clearSelection();
        destinationList.getItems().setAll(matches);
        if (selectedSymbol != null && matches.contains(selectedSymbol)) {
            destinationList.getSelectionModel().select(selectedSymbol);
        }
    }

    /** Creates a symbol row whose context menu acts on that row's exact symbol.
     *
     * @return a list cell with Get Points and Move actions for nonempty rows
     */
    private ListCell<String> createSymbolCell() {
        ListCell<String> cell = new ListCell<>() {
            /** Displays the symbol value in its list row.
             *
             * @param item symbol value for the row
             * @param empty whether the cell has no item
             */
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item);
            }
        };
        MenuItem getPoints = new MenuItem("Get Points");
        getPoints.setOnAction(event -> {
            String symbol = cell.getItem();
            if (symbol == null || cell.isEmpty()) return;
            Window owner = getDialogPane().getScene() == null
                    ? null : getDialogPane().getScene().getWindow();
            GetPoints.displayForSymbol(symbol, owner);
        });
        MenuItem move = new MenuItem("Move");
        move.setOnAction(event -> {
            String symbol = cell.getItem();
            if (symbol == null || cell.isEmpty()) return;
            moveSymbol(symbol);
        });
        ContextMenu menu = new ContextMenu(getPoints, move);
        cell.contextMenuProperty().bind(Bindings.when(cell.emptyProperty())
                .then((ContextMenu) null).otherwise(menu));
        return cell;
    }

    /** Clears symbol selection when Escape is pressed while the dialog is active. */
    private void handleKeyPressed(KeyEvent event) {
        if (event.getCode() == KeyCode.ESCAPE) {
            symbolList.getSelectionModel().clearSelection();
            event.consume();
        }
    }
}