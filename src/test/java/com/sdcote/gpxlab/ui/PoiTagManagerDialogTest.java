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

/** JavaFX interaction tests for the system-wide POI tag manager. */
class PoiTagManagerDialogTest {
    /** Starts the JavaFX toolkit for all dialog interaction tests. */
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

    /** Closes the repository pool after each isolated dialog test. */
    @AfterEach
    void closeDatabase() {
        PointOfInterest.shutdown();
    }

    /** Verifies prefix and wildcard searches, add enablement, creation, and dialog dismissal. */
    @Test
    void searchesAddsUniqueTagsAndDismisses(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        PointOfInterest.createTag("BoatRamp");
        PointOfInterest.createTag("BoatTrail");
        PointOfInterest.createTag("Bistro");
        PointOfInterest.createTag("b[oa]tag");
        PointOfInterest.createTag("Park Entrance");

        FutureTask<Void> task = new FutureTask<>(() -> {
            PoiTagManagerDialog dialog = new PoiTagManagerDialog(null);
            dialog.show();
            DialogPane pane = dialog.getDialogPane();
            TextField search = find(pane.getContent(), "tag-search", TextField.class);
            ListView<String> tags = list(pane.getContent(), "tag-list");
            Button add = find(pane.getContent(), "tag-add", Button.class);

            assertEquals(5, tags.getItems().size());
            search.setText("b");
            assertTrue(tags.getItems().stream().allMatch(name -> name.toLowerCase().startsWith("b")));
            search.setText("bo");
            assertEquals(Set.of("BoatRamp", "BoatTrail"), Set.copyOf(tags.getItems()));
            search.setText("b*tr?mp");
            assertEquals(List.of("BoatRamp"), tags.getItems());
            search.setText("b[oa]");
            assertEquals(List.of("b[oa]tag"), tags.getItems());
            search.setText("park e");
            assertEquals(List.of("Park Entrance"), tags.getItems());

            search.setText("New Catalog Tag");
            assertTrue(tags.getItems().isEmpty());
            assertFalse(add.isDisabled());
            add.fire();
            assertTrue(PointOfInterest.findTags().contains("New Catalog Tag"));
            assertEquals(List.of("New Catalog Tag"), tags.getItems());
            search.setText("new catalog tag");
            assertFalse(tags.getItems().isEmpty());
            assertTrue(add.isDisabled());

            search.setText("illegal*tag");
            assertTrue(add.isDisabled());
            assertTrue(find(pane.getContent(), "tag-status", Label.class).getText().contains("cannot be saved"));
            assertFalse(PointOfInterest.findTags().contains("illegal*tag"));

            Button dismiss = (Button) pane.lookupButton(pane.getButtonTypes().stream()
                    .filter(type -> type.getText().equals("Dismiss")).findFirst().orElseThrow());
            dismiss.fire();
            assertFalse(dialog.isShowing());
            return null;
        });
        Platform.runLater(task);
        task.get(30, TimeUnit.SECONDS);
    }

    /** Verifies multi-selection, Escape clearing, counted delete confirmation, and repository cleanup. */
    @Test
    void clearsSelectionAndConfirmsBulkDeletion(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        PointOfInterest.createTag("Delete one");
        PointOfInterest.createTag("Delete two");
        PointOfInterest.createTag("Keep this");

        FutureTask<Void> task = new FutureTask<>(() -> {
            PoiTagManagerDialog dialog = new PoiTagManagerDialog(null);
            dialog.show();
            DialogPane pane = dialog.getDialogPane();
            ListView<String> tags = list(pane.getContent(), "tag-list");
            TextField search = find(pane.getContent(), "tag-search", TextField.class);
            assertEquals(javafx.scene.control.SelectionMode.MULTIPLE,
                    tags.getSelectionModel().getSelectionMode());

            tags.getSelectionModel().select(tags.getItems().indexOf("Delete one"));
            tags.getSelectionModel().select(tags.getItems().indexOf("Delete two"));
            assertEquals(Set.of("Delete one", "Delete two"), Set.copyOf(tags.getSelectionModel().getSelectedItems()));
            search.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE,
                    false, false, false, false));
            assertTrue(tags.getSelectionModel().getSelectedItems().isEmpty());

            tags.getSelectionModel().select(tags.getItems().indexOf("Delete one"));
            tags.getSelectionModel().select(tags.getItems().indexOf("Delete two"));
            AtomicReference<String> confirmationText = new AtomicReference<>();
            answerConfirmation(ButtonType.YES, confirmationText);
            tags.getContextMenu().getItems().stream().filter(item -> item.getText().equals("Delete Selected"))
                    .findFirst().orElseThrow().fire();

            assertEquals("Delete (2) tags?", confirmationText.get());
            assertEquals(List.of("Keep this"), PointOfInterest.findTags());
            assertEquals(List.of("Keep this"), tags.getItems());

            Button dismiss = (Button) pane.lookupButton(pane.getButtonTypes().stream()
                    .filter(type -> type.getText().equals("Dismiss")).findFirst().orElseThrow());
            dismiss.fire();
            assertFalse(dialog.isShowing());
            return null;
        });
        Platform.runLater(task);
        task.get(30, TimeUnit.SECONDS);
    }

    /** Verifies single-selection rename, cancellation, invalid-name feedback, and merge into an existing tag. */
    @Test
    void renamesAndMergesSelectedTag(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        PointOfInterest.createTag("Bkpng");
        PointOfInterest.createTag("backpacking");
        long sourceId = PointOfInterest.insert(io.jenetics.jpx.WayPoint.builder().lat(1).lon(2)
                .name("Source point").build()).id();
        long destinationId = PointOfInterest.insert(io.jenetics.jpx.WayPoint.builder().lat(3).lon(4)
                .name("Destination point").build()).id();
        PointOfInterest.addTag(sourceId, "Bkpng");
        PointOfInterest.addTag(destinationId, "backpacking");

        FutureTask<Void> task = new FutureTask<>(() -> {
            PoiTagManagerDialog dialog = new PoiTagManagerDialog(null);
            dialog.show();
            DialogPane pane = dialog.getDialogPane();
            ListView<String> tags = list(pane.getContent(), "tag-list");
            Label status = find(pane.getContent(), "tag-status", Label.class);
            var rename = tags.getContextMenu().getItems().stream()
                    .filter(item -> item.getText().equals("Rename")).findFirst().orElseThrow();

            tags.getSelectionModel().select(tags.getItems().indexOf("Bkpng"));
            tags.getSelectionModel().select(tags.getItems().indexOf("backpacking"));
            assertTrue(rename.isDisable());
            tags.getSelectionModel().clearSelection();
            tags.getSelectionModel().select(tags.getItems().indexOf("Bkpng"));
            assertFalse(rename.isDisable());

            answerRename(null, ButtonType.CANCEL);
            rename.fire();
            assertEquals(List.of("Bkpng", "backpacking"), PointOfInterest.findTags());

            answerRename("illegal*tag", ButtonType.OK);
            rename.fire();
            assertTrue(status.getText().contains("cannot contain"));
            assertEquals(List.of("Bkpng", "backpacking"), PointOfInterest.findTags());

            answerRename("Backpacking", ButtonType.OK);
            rename.fire();
            assertEquals(List.of("backpacking"), PointOfInterest.findTags());
            assertEquals(List.of("backpacking"), PointOfInterest.tagsFor(sourceId));
            assertEquals(List.of("backpacking"), PointOfInterest.tagsFor(destinationId));
            assertEquals(List.of("backpacking"), tags.getItems());
            assertEquals("Tag renamed.", status.getText());

            Button dismiss = (Button) pane.lookupButton(pane.getButtonTypes().stream()
                    .filter(type -> type.getText().equals("Dismiss")).findFirst().orElseThrow());
            dismiss.fire();
            assertFalse(dialog.isShowing());
            return null;
        });
        Platform.runLater(task);
        task.get(30, TimeUnit.SECONDS);
    }

    /** Schedules an answer to a confirmation alert in the JavaFX nested event loop. */
    private static void answerConfirmation(ButtonType answer, AtomicReference<String> contentText) {
        Platform.runLater(() -> Window.getWindows().stream().filter(Window::isShowing)
                .map(Window::getScene).filter(java.util.Objects::nonNull).map(scene -> scene.getRoot())
                .filter(root -> root instanceof DialogPane).map(root -> (DialogPane) root)
                .filter(pane -> pane.getButtonTypes().contains(answer)).findFirst()
                .ifPresent(pane -> {
                    if (contentText != null) {
                        contentText.set(nodes(pane, Label.class).stream().map(Label::getText)
                                .filter(text -> text != null && text.startsWith("Delete ("))
                                .findFirst().orElse(null));
                    }
                    ((Button) pane.lookupButton(answer)).fire();
                }));
    }

    /** Schedules an answer to a tag rename prompt in the JavaFX nested event loop. */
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

    /** Finds a control by its stable ID in a scene graph. */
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

    /** Finds a control by ID in a subtree, returning null when the subtree does not contain it. */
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

    /** Finds the manager's string-valued list control by its stable ID. */
    @SuppressWarnings("unchecked")
    private static ListView<String> list(Node node, String id) {
        return (ListView<String>) find(node, id, ListView.class);
    }

    /** Collects all nodes of the requested type below a scene-graph root. */
    private static <T extends Node> List<T> nodes(Node node, Class<T> type) {
        List<T> found = new ArrayList<>();
        if (type.isInstance(node)) found.add(type.cast(node));
        if (node instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(child -> found.addAll(nodes(child, type)));
        }
        return found;
    }
}