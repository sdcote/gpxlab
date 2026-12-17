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

/** A system-wide editor for the tag catalog stored by the POI repository. */
public final class PoiTagManagerDialog extends Dialog<Void> {
    private static final String WILDCARD_MESSAGE =
            "Wildcard characters * and ? are for searching only and cannot be saved in a tag.";
    private final TextField searchBox = new TextField();
    private final ListView<String> tagList = new ListView<>();
    private final Button addButton = new Button("Add");
    private final Label status = new Label();
    private final ContextMenu tagMenu = new ContextMenu();
    private final MenuItem renameMenuItem = new MenuItem("Rename");

    /**
     * Creates a tag manager dialog and loads the repository catalog.
     *
     * @param owner optional owner window
     * @throws PointOfInterest.RepositoryException if the catalog cannot be loaded
     */
    public PoiTagManagerDialog(Window owner) {
        if (owner != null) initOwner(owner);
        setTitle("Manage POI Tags");
        setResizable(true);

        searchBox.setId("tag-search");
        searchBox.setPromptText("Search tags");
        searchBox.setAccessibleText("Search tags");
        searchBox.textProperty().addListener((observable, oldValue, newValue) -> searchChanged());

        addButton.setId("tag-add");
        addButton.setOnAction(event -> addTag());
        HBox searchRow = new HBox(8, searchBox, addButton);
        HBox.setHgrow(searchBox, Priority.ALWAYS);

        tagList.setId("tag-list");
        tagList.setAccessibleText("POI tags");
        tagList.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
        tagList.setPrefHeight(320);
        tagList.setMinWidth(360);
        tagList.setContextMenu(tagMenu);
        tagList.addEventFilter(MouseEvent.MOUSE_PRESSED, this::handleMousePressed);
        tagList.addEventFilter(ContextMenuEvent.CONTEXT_MENU_REQUESTED, this::showTagMenu);
        tagList.getSelectionModel().getSelectedItems().addListener(
                (javafx.collections.ListChangeListener<String>) change -> updateRenameAvailability());

        renameMenuItem.setId("tag-rename");
        renameMenuItem.setDisable(true);
        renameMenuItem.setOnAction(event -> renameTag());
        MenuItem delete = new MenuItem("Delete Selected");
        delete.setOnAction(event -> confirmDelete());
        tagMenu.getItems().addAll(renameMenuItem, delete);

        status.setId("tag-status");
        status.setWrapText(true);
        VBox content = new VBox(10, searchRow, tagList, status);
        content.setPadding(new Insets(16));
        content.setPrefWidth(440);
        getDialogPane().setContent(content);
        getDialogPane().addEventFilter(KeyEvent.KEY_PRESSED, this::handleKeyPressed);
        getDialogPane().getButtonTypes().add(new ButtonType("Dismiss", ButtonBar.ButtonData.CANCEL_CLOSE));
        refreshTagList();
    }

    /**
     * Displays the tag manager and waits for the user to dismiss it.
     *
     * @param owner optional owner window
     */
    public static void show(Window owner) {
        new PoiTagManagerDialog(owner).showAndWait();
    }

    /** Refreshes matching catalog names and clears selections that may no longer be visible. */
    private void refreshTagList() {
        String query = searchBox.getText();
        List<String> matches = PointOfInterest.findTags().stream()
                .filter(name -> matchesSearch(name, query))
                .toList();
        tagList.getItems().setAll(matches);
        tagList.getSelectionModel().clearSelection();
        updateAddButton();
    }

    /** Applies the current search immediately and explains wildcard-only search characters. */
    private void searchChanged() {
        refreshTagList();
        if (containsWildcard(searchBox.getText())) {
            status.setText(WILDCARD_MESSAGE);
        } else {
            status.setText("");
        }
    }

    /** Keeps Add enabled only when the query is a valid, currently unmatched tag name. */
    private void updateAddButton() {
        String value = searchBox.getText();
        addButton.setDisable(value.isBlank() || containsWildcard(value) || !tagList.getItems().isEmpty());
    }

    /** Creates the current query as a new independent tag when repository validation succeeds. */
    private void addTag() {
        String name = searchBox.getText();
        if (containsWildcard(name)) {
            status.setText(WILDCARD_MESSAGE);
            return;
        }
        if (name.isBlank() || !tagList.getItems().isEmpty()) return;
        try {
            if (PointOfInterest.createTag(name)) {
                status.setText("Tag added.");
            } else {
                status.setText("A tag with that name already exists.");
            }
            refreshTagList();
        } catch (RuntimeException exception) {
            Log.error("Could not add POI tag", exception);
            status.setText(exception.getMessage());
        }
    }

    /** Confirms deletion of the selected names and delegates all repository changes to the POI repository. */
    private void confirmDelete() {
        List<String> selected = List.copyOf(tagList.getSelectionModel().getSelectedItems());
        if (selected.isEmpty()) return;

        Alert confirmation = new Alert(Alert.AlertType.CONFIRMATION, "", ButtonType.YES, ButtonType.NO);
        confirmation.setTitle("Delete POI Tags");
        confirmation.setHeaderText(null);
        confirmation.setContentText("Delete (" + selected.size() + ") tags?");
        if (getDialogPane().getScene() != null) {
            Window owner = getDialogPane().getScene().getWindow();
            if (owner != null) confirmation.initOwner(owner);
        }
        Optional<ButtonType> answer = confirmation.showAndWait();
        if (answer.orElse(ButtonType.NO) != ButtonType.YES) return;

        try {
            int deleted = PointOfInterest.deleteTags(selected);
            status.setText("Deleted " + deleted + (deleted == 1 ? " tag." : " tags."));
            refreshTagList();
        } catch (RuntimeException exception) {
            Log.error("Could not delete POI tags", exception);
            status.setText(exception.getMessage());
        }
    }

    /** Opens the rename prompt for the single selected tag and commits the change through the repository. */
    private void renameTag() {
        List<String> selected = List.copyOf(tagList.getSelectionModel().getSelectedItems());
        if (selected.size() != 1) return;
        String currentName = selected.getFirst();

        TextInputDialog input = new TextInputDialog(currentName);
        input.setTitle("Rename POI Tag");
        input.setHeaderText("Enter a new name for the selected tag.");
        input.setContentText("New tag name:");
        if (getDialogPane().getScene() != null) {
            Window owner = getDialogPane().getScene().getWindow();
            if (owner != null) input.initOwner(owner);
        }
        Optional<String> replacement = input.showAndWait();
        if (replacement.isEmpty()) return;

        String newName = replacement.get();
        if (currentName.equals(newName)) {
            status.setText("Tag name is unchanged.");
            return;
        }
        try {
            if (PointOfInterest.renameTag(currentName, newName)) {
                searchBox.setText(newName);
                refreshTagList();
                status.setText("Tag renamed.");
            } else {
                status.setText("The selected tag no longer exists.");
            }
        } catch (RuntimeException exception) {
            Log.error("Could not rename POI tag", exception);
            status.setText(exception.getMessage());
        }
    }

    /** Enables renaming only when exactly one tag is selected. */
    private void updateRenameAvailability() {
        renameMenuItem.setDisable(tagList.getSelectionModel().getSelectedItems().size() != 1);
    }

    /**
     * Clears all tag selection when Escape is pressed while the dialog is active.
     *
     * @param event key event received by the list
     */
    private void handleKeyPressed(KeyEvent event) {
        if (event.getCode() == KeyCode.ESCAPE) {
            tagList.getSelectionModel().clearSelection();
            event.consume();
        }
    }

    /**
     * Selects a right-clicked tag as the sole target unless it is already part of a multi-selection.
     *
     * @param event mouse event received by the list
     */
    private void handleMousePressed(MouseEvent event) {
        if (event.getButton() != MouseButton.SECONDARY || !(event.getTarget() instanceof Node target)) return;
        while (target != null && !(target instanceof ListCell<?>)) target = target.getParent();
        if (!(target instanceof ListCell<?> cell) || cell.isEmpty()) return;
        String name = (String) cell.getItem();
        if (!tagList.getSelectionModel().getSelectedItems().contains(name)) {
            tagList.getSelectionModel().clearSelection();
            tagList.getSelectionModel().select(cell.getIndex());
        }
    }

    /**
     * Suppresses the popup menu when no tag is selected.
     *
     * @param event context-menu request received by the list
     */
    private void showTagMenu(ContextMenuEvent event) {
        updateRenameAvailability();
        if (tagList.getSelectionModel().getSelectedItems().isEmpty()) event.consume();
    }

    /**
     * Matches a catalog value against a case-insensitive prefix glob, preserving literal bracket syntax.
     *
     * @param value catalog value
     * @param query current search text
     * @return whether the value starts with the query's glob pattern
     */
    static boolean matchesSearch(String value, String query) {
        if (query.isEmpty()) return true;
        String normalizedValue = value.toLowerCase(Locale.ROOT);
        String normalizedQuery = query.toLowerCase(Locale.ROOT);
        if (normalizedQuery.chars().anyMatch(Character::isWhitespace)) {
            return wildcardPattern(normalizedQuery).matcher(normalizedValue).matches();
        }
        return new Glob(escapeGlobLiterals(normalizedQuery) + '*').isFileMatched(normalizedValue);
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
     * @return a regex matching the prefix query and any remaining tag suffix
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
     * Reports whether search text contains either tag wildcard operator.
     *
     * @param value text to inspect
     * @return whether the text contains {@code *} or {@code ?}
     */
    private static boolean containsWildcard(String value) {
        return value.indexOf('*') >= 0 || value.indexOf('?') >= 0;
    }
}