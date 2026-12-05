package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.data.PointOfInterest;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** JavaFX interaction tests for the system-wide POI category manager. */
class PoiCategoryManagerDialogTest {
    /**
     * Starts the JavaFX toolkit for all category dialog interaction tests.
     *
     * @throws Exception if the JavaFX toolkit does not start within the timeout
     */
    @BeforeAll
    static void startJavaFx() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        try {
            Platform.startup(() -> {
                Platform.setImplicitExit(false);
                started.countDown();
            });
            assertTrue(started.await(10, TimeUnit.SECONDS), "JavaFX toolkit did not start");
        } catch (IllegalStateException alreadyStarted) {
            Platform.setImplicitExit(false);
        }
    }

    /** Closes the repository pool after each isolated category dialog test. */
    @AfterEach
    void closeDatabase() {
        PointOfInterest.shutdown();
    }

    /**
     * Verifies prefix and wildcard searches, add enablement, category creation, and dialog dismissal.
     *
     * @param directory isolated database directory
     * @throws Exception if the JavaFX task fails or times out
     */
    @Test
    void searchesAddsUniqueCategoriesAndDismisses(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        PointOfInterest.createCategory("BoatRamp");
        PointOfInterest.createCategory("BoatTrail");
        PointOfInterest.createCategory("Bistro");
        PointOfInterest.createCategory("b[oa]tag");
        PointOfInterest.createCategory("Park Entrance");

        FutureTask<Void> task = new FutureTask<>(() -> {
            PoiCategoryManagerDialog dialog = new PoiCategoryManagerDialog(null);
            dialog.show();
            DialogPane pane = dialog.getDialogPane();
            TextField search = find(pane.getContent(), "category-search", TextField.class);
            ListView<String> categories = list(pane.getContent(), "category-list");
            Button add = find(pane.getContent(), "category-add", Button.class);

            assertEquals(5, categories.getItems().size());
            search.setText("b");
            assertTrue(categories.getItems().stream().allMatch(name -> name.toLowerCase().startsWith("b")));
            search.setText("bo");
            assertEquals(Set.of("BoatRamp", "BoatTrail"), Set.copyOf(categories.getItems()));
            search.setText("b*tr?mp");
            assertEquals(List.of("BoatRamp"), categories.getItems());
            search.setText("b[oa]");
            assertEquals(List.of("b[oa]tag"), categories.getItems());
            search.setText("park e");
            assertEquals(List.of("Park Entrance"), categories.getItems());

            search.setText("New Catalog Category");
            assertTrue(categories.getItems().isEmpty());
            assertFalse(add.isDisabled());
            add.fire();
            assertTrue(PointOfInterest.findCategories().stream()
                    .anyMatch(category -> category.name().equals("New Catalog Category")));
            assertEquals(List.of("New Catalog Category"), categories.getItems());
            search.setText("new catalog category");
            assertFalse(categories.getItems().isEmpty());
            assertTrue(add.isDisabled());

            search.setText("illegal*category");
            assertTrue(add.isDisabled());
            assertTrue(find(pane.getContent(), "category-status", Label.class).getText().contains("cannot be saved"));
            assertFalse(PointOfInterest.findCategories().stream()
                    .anyMatch(category -> category.name().equals("illegal*category")));

            Button dismiss = (Button) pane.lookupButton(pane.getButtonTypes().stream()
                    .filter(type -> type.getText().equals("Dismiss")).findFirst().orElseThrow());
            dismiss.fire();
            assertFalse(dialog.isShowing());
            return null;
        });
        Platform.runLater(task);
        task.get(30, TimeUnit.SECONDS);
    }

    /**
     * Verifies multi-selection, Escape clearing, counted delete confirmation, and repository cleanup.
     *
     * @param directory isolated database directory
     * @throws Exception if the JavaFX task fails or times out
     */
    @Test
    void clearsSelectionAndConfirmsBulkDeletion(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        PointOfInterest.createCategory("Delete one");
        PointOfInterest.createCategory("Delete two");
        PointOfInterest.createCategory("Keep this");
        long pointId = PointOfInterest.insert(io.jenetics.jpx.WayPoint.builder().lat(1).lon(2)
                .name("Category deletion point").build()).id();
        PointOfInterest.addToCollection(pointId, "Delete one");
        PointOfInterest.addToCollection(pointId, "Delete two");

        FutureTask<Void> task = new FutureTask<>(() -> {
            PoiCategoryManagerDialog dialog = new PoiCategoryManagerDialog(null);
            dialog.show();
            DialogPane pane = dialog.getDialogPane();
            ListView<String> categories = list(pane.getContent(), "category-list");
            TextField search = find(pane.getContent(), "category-search", TextField.class);
            assertEquals(javafx.scene.control.SelectionMode.MULTIPLE,
                    categories.getSelectionModel().getSelectionMode());

            categories.getSelectionModel().select(categories.getItems().indexOf("Delete one"));
            categories.getSelectionModel().select(categories.getItems().indexOf("Delete two"));
            assertEquals(Set.of("Delete one", "Delete two"),
                    Set.copyOf(categories.getSelectionModel().getSelectedItems()));
            search.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE,
                    false, false, false, false));
            assertTrue(categories.getSelectionModel().getSelectedItems().isEmpty());

            categories.getSelectionModel().select(categories.getItems().indexOf("Delete one"));
            categories.getSelectionModel().select(categories.getItems().indexOf("Delete two"));
            AtomicReference<String> confirmationText = new AtomicReference<>();
            answerConfirmation(ButtonType.YES, confirmationText);
            categories.getContextMenu().getItems().stream()
                    .filter(item -> item.getText().equals("Delete Selected")).findFirst().orElseThrow().fire();

            assertEquals("Delete (2) categories?", confirmationText.get());
            assertEquals(List.of("Keep this"), PointOfInterest.findCategories().stream()
                    .map(PointOfInterest.CollectionInfo::name).toList());
            assertEquals(List.of("Keep this"), categories.getItems());
            assertTrue(PointOfInterest.collectionsFor(pointId).isEmpty());

            Button dismiss = (Button) pane.lookupButton(pane.getButtonTypes().stream()
                    .filter(type -> type.getText().equals("Dismiss")).findFirst().orElseThrow());
            dismiss.fire();
            assertFalse(dialog.isShowing());
            return null;
        });
        Platform.runLater(task);
        task.get(30, TimeUnit.SECONDS);
    }

    /**
     * Verifies single-selection rename, cancellation, invalid-name feedback, and merge into an existing category.
     *
     * @param directory isolated database directory
     * @throws Exception if the JavaFX task fails or times out
     */
    @Test
    void renamesAndMergesSelectedCategory(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        PointOfInterest.createCategory("Bkpng");
        PointOfInterest.createCategory("backpacking");
        long sourceId = PointOfInterest.insert(io.jenetics.jpx.WayPoint.builder().lat(1).lon(2)
                .name("Source point").build()).id();
        long destinationId = PointOfInterest.insert(io.jenetics.jpx.WayPoint.builder().lat(3).lon(4)
                .name("Destination point").build()).id();
        PointOfInterest.addToCollection(sourceId, "Bkpng");
        PointOfInterest.addToCollection(destinationId, "backpacking");

        FutureTask<Void> task = new FutureTask<>(() -> {
            PoiCategoryManagerDialog dialog = new PoiCategoryManagerDialog(null);
            dialog.show();
            DialogPane pane = dialog.getDialogPane();
            ListView<String> categories = list(pane.getContent(), "category-list");
            Label status = find(pane.getContent(), "category-status", Label.class);
            var rename = categories.getContextMenu().getItems().stream()
                    .filter(item -> item.getText().equals("Rename")).findFirst().orElseThrow();

            categories.getSelectionModel().select(categories.getItems().indexOf("Bkpng"));
            categories.getSelectionModel().select(categories.getItems().indexOf("backpacking"));
            assertTrue(rename.isDisable());
            categories.getSelectionModel().clearSelection();
            categories.getSelectionModel().select(categories.getItems().indexOf("Bkpng"));
            assertFalse(rename.isDisable());

            answerRename(null, ButtonType.CANCEL);
            rename.fire();
            assertEquals(List.of("Bkpng", "backpacking"), PointOfInterest.findCategories().stream()
                    .map(PointOfInterest.CollectionInfo::name).toList());

            answerRename("illegal*category", ButtonType.OK);
            rename.fire();
            assertTrue(status.getText().contains("cannot contain"));
            assertEquals(2, PointOfInterest.findCategories().size());

            answerRename("Backpacking", ButtonType.OK);
            rename.fire();
            assertEquals(List.of("backpacking"), PointOfInterest.findCategories().stream()
                    .map(PointOfInterest.CollectionInfo::name).toList());
            assertEquals(List.of("backpacking"), PointOfInterest.collectionsFor(sourceId).stream()
                    .map(PointOfInterest.CollectionInfo::name).toList());
            assertEquals(List.of("backpacking"), PointOfInterest.collectionsFor(destinationId).stream()
                    .map(PointOfInterest.CollectionInfo::name).toList());
            assertEquals(List.of("backpacking"), categories.getItems());
            assertEquals("Category renamed.", status.getText());

            Button dismiss = (Button) pane.lookupButton(pane.getButtonTypes().stream()
                    .filter(type -> type.getText().equals("Dismiss")).findFirst().orElseThrow());
            dismiss.fire();
            assertFalse(dialog.isShowing());
            return null;
        });
        Platform.runLater(task);
        task.get(30, TimeUnit.SECONDS);
    }

    /**
     * Schedules an answer to a category deletion confirmation alert.
     *
     * @param answer confirmation button to activate
     * @param contentText receives the displayed deletion count
     */
    private static void answerConfirmation(ButtonType answer, AtomicReference<String> contentText) {
        Platform.runLater(() -> Window.getWindows().stream().filter(Window::isShowing)
                .map(Window::getScene).filter(java.util.Objects::nonNull).map(scene -> scene.getRoot())
                .filter(root -> root instanceof DialogPane).map(root -> (DialogPane) root)
                .filter(pane -> pane.getButtonTypes().contains(answer)).findFirst()
                .ifPresent(pane -> {
                    contentText.set(nodes(pane, Label.class).stream().map(Label::getText)
                            .filter(text -> text != null && text.startsWith("Delete ("))
                            .findFirst().orElse(null));
                    ((Button) pane.lookupButton(answer)).fire();
                }));
    }

    /**
     * Schedules an answer to a category rename prompt.
     *
     * @param replacement replacement name to enter, ignored for cancellation
     * @param answer prompt button to activate
     */
    private static void answerRename(String replacement, ButtonType answer) {
        Platform.runLater(() -> Window.getWindows().stream().filter(Window::isShowing)
                .map(Window::getScene).filter(java.util.Objects::nonNull).map(scene -> scene.getRoot())
                .filter(root -> root instanceof DialogPane).map(root -> (DialogPane) root)
                .filter(pane -> pane.getButtonTypes().contains(ButtonType.OK)
                        && pane.getButtonTypes().contains(ButtonType.CANCEL))
                .findFirst().ifPresent(pane -> {
                    if (answer == ButtonType.OK) nodes(pane, TextField.class).getFirst().setText(replacement);
                    ((Button) pane.lookupButton(answer)).fire();
                }));
    }

    /**
     * Finds a control by its stable ID in a scene graph.
     *
     * @param node scene-graph subtree to search
     * @param id stable control ID
     * @param type expected control type
     * @param <T> control type
     * @return matching control
     * @throws IllegalArgumentException if no matching control exists
     */
    private static <T extends Node> T find(Node node, String id, Class<T> type) {
        if (id.equals(node.getId())) return type.cast(node);
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                T found = findIfPresent(child, id, type);
                if (found != null) return found;
            }
        }
        throw new IllegalArgumentException("No node with ID " + id);
    }

    /**
     * Finds a control by ID in a subtree, returning null when the subtree does not contain it.
     *
     * @param node scene-graph subtree to search
     * @param id stable control ID
     * @param type expected control type
     * @param <T> control type
     * @return matching control or {@code null}
     */
    private static <T extends Node> T findIfPresent(Node node, String id, Class<T> type) {
        if (id.equals(node.getId())) return type.cast(node);
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                T found = findIfPresent(child, id, type);
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * Finds the manager's string-valued category list by its stable ID.
     *
     * @param node scene-graph subtree to search
     * @param id stable list ID
     * @return category list control
     */
    @SuppressWarnings("unchecked")
    private static ListView<String> list(Node node, String id) {
        return (ListView<String>) find(node, id, ListView.class);
    }

    /**
     * Collects all nodes of the requested type below a scene-graph root.
     *
     * @param node scene-graph subtree to traverse
     * @param type node type to collect
     * @param <T> requested node type
     * @return all matching nodes in traversal order
     */
    private static <T extends Node> List<T> nodes(Node node, Class<T> type) {
        List<T> found = new ArrayList<>();
        if (type.isInstance(node)) found.add(type.cast(node));
        if (node instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(child -> found.addAll(nodes(child, type)));
        }
        return found;
    }
}