package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.data.PointOfInterest;
import coyote.commons.Glob;
import coyote.commons.log.Log;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** A system-wide editor for the category catalog stored by the POI repository. */
public final class PoiCategoryManagerDialog extends Dialog<Void> {
    private static final String WILDCARD_MESSAGE =
            "Wildcard characters * and ? are for searching only and cannot be saved in a category.";
    private final TextField searchBox = new TextField();
    private final ListView<String> categoryList = new ListView<>();
    private final Button addButton = new Button("Add");
    private final Label status = new Label();
    private final ContextMenu categoryMenu = new ContextMenu();
    private final MenuItem renameMenuItem = new MenuItem("Rename");

    /**
     * Creates a category manager dialog and loads the repository catalog.
     *
     * @param owner optional owner window
     * @throws PointOfInterest.RepositoryException if the catalog cannot be loaded
     */
    public PoiCategoryManagerDialog(Window owner) {
        if (owner != null) initOwner(owner);
        setTitle("Manage POI Categories");
        setResizable(true);

        searchBox.setId("category-search");
        searchBox.setPromptText("Search categories");
        searchBox.setAccessibleText("Search categories");
        searchBox.textProperty().addListener((observable, oldValue, newValue) -> searchChanged());

        addButton.setId("category-add");
        addButton.setOnAction(event -> addCategory());
        HBox searchRow = new HBox(8, searchBox, addButton);
        HBox.setHgrow(searchBox, Priority.ALWAYS);

        categoryList.setId("category-list");
        categoryList.setAccessibleText("POI categories");
        categoryList.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
        categoryList.setPrefHeight(320);
        categoryList.setMinWidth(360);
        categoryList.setContextMenu(categoryMenu);
        categoryList.addEventFilter(MouseEvent.MOUSE_PRESSED, this::handleMousePressed);
        categoryList.addEventFilter(ContextMenuEvent.CONTEXT_MENU_REQUESTED, this::showCategoryMenu);
        categoryList.getSelectionModel().getSelectedItems().addListener(
                (javafx.collections.ListChangeListener<String>) change -> updateRenameAvailability());

        renameMenuItem.setId("category-rename");
        renameMenuItem.setDisable(true);
        renameMenuItem.setOnAction(event -> renameCategory());
        MenuItem delete = new MenuItem("Delete Selected");
        delete.setOnAction(event -> confirmDelete());
        categoryMenu.getItems().addAll(renameMenuItem, delete);

        status.setId("category-status");
        status.setWrapText(true);
        VBox content = new VBox(10, searchRow, categoryList, status);
        content.setPadding(new Insets(16));
        content.setPrefWidth(440);
        getDialogPane().setContent(content);
        getDialogPane().addEventFilter(KeyEvent.KEY_PRESSED, this::handleKeyPressed);
        getDialogPane().getButtonTypes().add(new ButtonType("Dismiss", ButtonBar.ButtonData.CANCEL_CLOSE));
        refreshCategoryList();
    }

    /**
     * Displays the category manager and waits for the user to dismiss it.
     *
     * @param owner optional owner window
     */
    public static void show(Window owner) {
        new PoiCategoryManagerDialog(owner).showAndWait();
    }

    /** Refreshes matching catalog names and clears selections that may no longer be visible. */
    private void refreshCategoryList() {
        String query = searchBox.getText();
        List<String> matches = PointOfInterest.findCategories().stream()
                .map(PointOfInterest.CollectionInfo::name)
                .filter(name -> matchesSearch(name, query))
                .toList();
        categoryList.getItems().setAll(matches);
        categoryList.getSelectionModel().clearSelection();
        updateAddButton();
    }

    /** Applies the current search immediately and explains wildcard-only search characters. */
    private void searchChanged() {
        refreshCategoryList();
        if (containsWildcard(searchBox.getText())) {
            status.setText(WILDCARD_MESSAGE);
        } else {
            status.setText("");
        }
    }

    /** Keeps Add enabled only when the query is a valid, currently unmatched category name. */
    private void updateAddButton() {
        String value = searchBox.getText();
        addButton.setDisable(value.isBlank() || containsWildcard(value) || !categoryList.getItems().isEmpty());
    }

    /** Creates the current query as a new category when repository validation succeeds. */
    private void addCategory() {
        String name = searchBox.getText();
        if (containsWildcard(name)) {
            status.setText(WILDCARD_MESSAGE);
            return;
        }
        if (name.isBlank() || !categoryList.getItems().isEmpty()) return;
        try {
            if (PointOfInterest.createCategory(name)) {
                status.setText("Category added.");
            } else {
                status.setText("A category with that name already exists.");
            }
            refreshCategoryList();
        } catch (RuntimeException exception) {
            Log.error("Could not add POI category", exception);
            status.setText(exception.getMessage());
        }
    }

    /** Confirms deletion of the selected names and delegates repository changes to the POI repository. */
    private void confirmDelete() {
        List<String> selected = List.copyOf(categoryList.getSelectionModel().getSelectedItems());
        if (selected.isEmpty()) return;

        Alert confirmation = new Alert(Alert.AlertType.CONFIRMATION, "", ButtonType.YES, ButtonType.NO);
        confirmation.setTitle("Delete POI Categories");
        confirmation.setHeaderText(null);
        confirmation.setContentText("Delete (" + selected.size() + ") categories?");
        if (getDialogPane().getScene() != null) {
            Window owner = getDialogPane().getScene().getWindow();
            if (owner != null) confirmation.initOwner(owner);
        }
        Optional<ButtonType> answer = confirmation.showAndWait();
        if (answer.orElse(ButtonType.NO) != ButtonType.YES) return;

        try {
            int deleted = PointOfInterest.deleteCategories(selected);
            status.setText("Deleted " + deleted + (deleted == 1 ? " category." : " categories."));
            refreshCategoryList();
        } catch (RuntimeException exception) {
            Log.error("Could not delete POI categories", exception);
            status.setText(exception.getMessage());
        }
    }

    /** Opens the rename prompt for the single selected category and commits the change through the repository. */
    private void renameCategory() {
        List<String> selected = List.copyOf(categoryList.getSelectionModel().getSelectedItems());
        if (selected.size() != 1) return;
        String currentName = selected.getFirst();

        TextInputDialog input = new TextInputDialog(currentName);
        input.setTitle("Rename POI Category");
        input.setHeaderText("Enter a new name for the selected category.");
        input.setContentText("New category name:");
        if (getDialogPane().getScene() != null) {
            Window owner = getDialogPane().getScene().getWindow();
            if (owner != null) input.initOwner(owner);
        }
        Optional<String> replacement = input.showAndWait();
        if (replacement.isEmpty()) return;

        String newName = replacement.get();
        if (currentName.equals(newName)) {
            status.setText("Category name is unchanged.");
            return;
        }
        try {
            if (PointOfInterest.renameCategory(currentName, newName)) {
                searchBox.setText(newName);
                refreshCategoryList();
                status.setText("Category renamed.");
            } else {
                status.setText("The selected category no longer exists.");
            }
        } catch (RuntimeException exception) {
            Log.error("Could not rename POI category", exception);
            status.setText(exception.getMessage());
        }
    }

    /** Enables renaming only when exactly one category is selected. */
    private void updateRenameAvailability() {
        renameMenuItem.setDisable(categoryList.getSelectionModel().getSelectedItems().size() != 1);
    }

    /**
     * Clears all category selection when Escape is pressed while the dialog is active.
     *
     * @param event key event delivered to the dialog pane
     */
    private void handleKeyPressed(KeyEvent event) {
        if (event.getCode() == KeyCode.ESCAPE) {
            categoryList.getSelectionModel().clearSelection();
            event.consume();
        }
    }

    /**
     * Selects a right-clicked category as the sole target unless it is already part of a multi-selection.
     *
     * @param event mouse press delivered by a category list cell
     */
    private void handleMousePressed(MouseEvent event) {
        if (event.getButton() != MouseButton.SECONDARY || !(event.getTarget() instanceof Node target)) return;
        while (target != null && !(target instanceof ListCell<?>)) target = target.getParent();
        if (!(target instanceof ListCell<?> cell) || cell.isEmpty()) return;
        String name = (String) cell.getItem();
        if (!categoryList.getSelectionModel().getSelectedItems().contains(name)) {
            categoryList.getSelectionModel().clearSelection();
            categoryList.getSelectionModel().select(cell.getIndex());
        }
    }

    /**
     * Suppresses the popup menu when no category is selected and updates the rename command state.
     *
     * @param event context-menu request generated by the category list
     */
    private void showCategoryMenu(ContextMenuEvent event) {
        updateRenameAvailability();
        if (categoryList.getSelectionModel().getSelectedItems().isEmpty()) event.consume();
    }

    /**
     * Matches a category against a case-insensitive prefix glob, preserving literal bracket syntax in names.
     *
     * @param category catalog name
     * @param query current search text
     * @return whether the category starts with the query's glob pattern
     */
    private static boolean matchesSearch(String category, String query) {
        if (query.isEmpty()) return true;
        String normalizedCategory = category.toLowerCase(Locale.ROOT);
        String normalizedQuery = query.toLowerCase(Locale.ROOT);
        if (normalizedQuery.chars().anyMatch(Character::isWhitespace)) {
            return wildcardPattern(normalizedQuery).matcher(normalizedCategory).matches();
        }
        return new Glob(escapeGlobLiterals(normalizedQuery) + '*').isFileMatched(normalizedCategory);
    }

    /**
     * Escapes Commons Glob's character-class and escape syntax while retaining the supported wildcards.
     *
     * @param query normalized glob query
     * @return query with Glob-only metacharacters escaped
     */
    private static String escapeGlobLiterals(String query) {
        StringBuilder pattern = new StringBuilder();
        for (int index = 0; index < query.length(); index++) {
            char character = query.charAt(index);
            if (character == '[' || character == ']' || character == '\\') pattern.append('\\');
            pattern.append(character);
        }
        return pattern.toString();
    }

    /**
     * Builds a case-normalized regex fallback for Commons Glob queries containing whitespace.
     *
     * @param query normalized glob query
     * @return a regex matching the prefix query and any remaining category suffix
     */
    private static Pattern wildcardPattern(String query) {
        StringBuilder regex = new StringBuilder("^");
        for (int index = 0; index < query.length(); index++) {
            char character = query.charAt(index);
            if (character == '*') regex.append(".*");
            else if (character == '?') regex.append('.');
            else regex.append(Pattern.quote(String.valueOf(character)));
        }
        return Pattern.compile(regex.append(".*$").toString(), Pattern.DOTALL);
    }

    /**
     * Reports whether search text contains either category wildcard operator.
     *
     * @param value text to inspect
     * @return whether the text contains {@code *} or {@code ?}
     */
    private static boolean containsWildcard(String value) {
        return value.indexOf('*') >= 0 || value.indexOf('?') >= 0;
    }
}