package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.data.PointOfInterest;
import io.jenetics.jpx.WayPoint;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.*;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class EditPointTest {
    /** Starts JavaFX for the dialog interaction test. */
    @BeforeAll
    static void startJavaFx() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        try {
            Platform.startup(() -> { Platform.setImplicitExit(false); started.countDown(); });
            assertTrue(started.await(10, TimeUnit.SECONDS));
        } catch (IllegalStateException alreadyStarted) {
            // Another UI test initialized the toolkit.
        }
    }

    /** Exercises save, reload, and dirty close confirmation with real repository data. */
    @Test
    void dialogSavesAndReloadsAndConfirmsClosing(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        try {
            var entry = PointOfInterest.insert(WayPoint.builder().lat(1).lon(2).name("original").build());
            PointOfInterest.createCollection("category", null);
            FutureTask<Void> task = new FutureTask<>(() -> {
                EditPoint dialog = new EditPoint(null, entry.id());
                dialog.show();
                DialogPane pane = dialog.getDialogPane();
                pane.applyCss();
                pane.layout();
                assertEquals(java.util.List.of("Cancel", "Revert", "Save", "Dismiss"), pane.getButtonTypes().stream()
                        .map(ButtonType::getText).toList());
                Button cancel = button(pane, "Cancel"), revert = button(pane, "Revert"), save = button(pane, "Save");
                Button dismiss = button(pane, "Dismiss");
                var contentBounds = pane.sceneToLocal(pane.getContent().localToScene(pane.getContent().getBoundsInLocal()));
                assertEquals(0, contentBounds.getMinX(), 0.01);
                assertEquals(0, contentBounds.getMinY(), 0.01);
                assertEquals(pane.getWidth(), contentBounds.getMaxX(), 0.01);
                var buttonBounds = pane.sceneToLocal(dismiss.localToScene(dismiss.getBoundsInLocal()));
                assertEquals(16, pane.getWidth() - buttonBounds.getMaxX(), 0.01);
                assertEquals(16, pane.getHeight() - buttonBounds.getMaxY(), 1.01);
                assertTrue(cancel.isDisabled());
                assertEquals("Edit Point", dialog.getTitle());
                assertTrue(cancel.localToScene(cancel.getBoundsInLocal()).getMinX()
                        < revert.localToScene(revert.getBoundsInLocal()).getMinX());
                assertTrue(revert.localToScene(revert.getBoundsInLocal()).getMinX()
                        < save.localToScene(save.getBoundsInLocal()).getMinX());
                assertTrue(save.localToScene(save.getBoundsInLocal()).getMinX()
                        < dismiss.localToScene(dismiss.getBoundsInLocal()).getMinX());
                assertTrue(cancel.localToScene(cancel.getBoundsInLocal()).getMinX()
                        > pane.getWidth() - dismiss.localToScene(dismiss.getBoundsInLocal()).getMaxX());
                var textAreas = nodes(pane.getContent(), TextArea.class);
                TextArea description = textAreas.getFirst(), comment = textAreas.getLast();
                var labels = nodes(pane.getContent(), Label.class);
                assertTrue(labels.stream().anyMatch(label -> label.getText().equals("Description") && label.getLabelFor() == description));
                assertTrue(labels.stream().anyMatch(label -> label.getText().equals("Comment") && label.getLabelFor() == comment));
                description.setText("description\nsecond line");
                comment.setText("first\nsecond");
                assertFalse(cancel.isDisabled());
                assertEquals("Edit Point*", dialog.getTitle());
                TextField category = (TextField) pane.lookup("#category-search");
                category.setText("categ");
                assertEquals(java.util.List.of("category"), list(pane, "category-suggestions").getItems());
                category.fireEvent(new javafx.event.ActionEvent());
                assertFalse(cancel.isDisabled());
                TextField newTag = (TextField) pane.lookup("#tag-search");
                newTag.setText("tag");
                newTag.fireEvent(new javafx.event.ActionEvent());
                button(pane, "Save").fire();
                assertTrue(dialog.isShowing());
                assertTrue(cancel.isDisabled());
                assertEquals("Edit Point", dialog.getTitle());
                assertEquals("first\nsecond", PointOfInterest.find(entry.id()).orElseThrow().waypoint().getComment().orElseThrow());
                assertEquals("description\nsecond line", PointOfInterest.find(entry.id()).orElseThrow().waypoint().getDescription().orElseThrow());
                assertEquals(Set.of("tag"), Set.copyOf(PointOfInterest.tagsFor(entry.id())));
                assertEquals("category", PointOfInterest.collectionsFor(entry.id()).getFirst().name());
                category.setText("brand new");
                category.fireEvent(new javafx.event.ActionEvent());
                button(pane, "Save").fire();
                assertTrue(PointOfInterest.findCollections().stream().anyMatch(c -> c.name().equals("brand new")));
                assertEquals(Set.of("category", "brand new"), PointOfInterest.collectionsFor(entry.id()).stream()
                        .map(c -> c.name()).collect(java.util.stream.Collectors.toSet()));
                deleteFirst(list(pane, "category-applied"));
                deleteFirst(list(pane, "tag-applied"));
                button(pane, "Save").fire();
                assertTrue(PointOfInterest.findCollections().stream().anyMatch(c -> c.name().equals("brand new")));
                assertTrue(PointOfInterest.findTags().contains("tag"));
                assertTrue(PointOfInterest.tagsFor(entry.id()).isEmpty());
                PointOfInterest.createCollection("new category", null);
                PointOfInterest.update(entry.id(), WayPoint.builder().lat(3).lon(4).cmt("external").build(),
                        null, Set.of("external tag"), Set.of("new category"));
                button(pane, "Revert").fire();
                assertTrue(dialog.isShowing());
                assertEquals("external", comment.getText());
                assertEquals(java.util.List.of("new category"), list(pane, "category-applied").getItems());
                assertEquals(java.util.List.of("external tag"), list(pane, "tag-applied").getItems());
                comment.setText("dirty");
                assertFalse(cancel.isDisabled());
                revert.fire();
                assertEquals("external", comment.getText());
                assertTrue(cancel.isDisabled());
                assertEquals("Edit Point", dialog.getTitle());
                comment.setText("dirty");
                answerConfirmation(ButtonType.NO);
                dismiss.fire();
                assertTrue(dialog.isShowing());
                button(pane, "Cancel").fire();
                assertFalse(dialog.isShowing());
                assertEquals("external", PointOfInterest.find(entry.id()).orElseThrow().waypoint().getComment().orElseThrow());

                EditPoint dismissed = new EditPoint(null, entry.id());
                dismissed.show();
                nodes(dismissed.getDialogPane().getContent(), TextArea.class).getFirst().setText("abandoned");
                answerConfirmation(ButtonType.YES);
                button(dismissed.getDialogPane(), "Dismiss").fire();
                assertFalse(dismissed.isShowing());
                assertEquals("external", PointOfInterest.find(entry.id()).orElseThrow().waypoint().getComment().orElseThrow());

                EditPoint second = new EditPoint(null, entry.id());
                second.show();
                DialogPane secondPane = second.getDialogPane();
                TextArea secondComment = nodes(secondPane.getContent(), TextArea.class).getLast();
                secondComment.setText("preserve me");
                PointOfInterest.delete(entry.id());
                button(secondPane, "Revert").fire();
                assertTrue(second.isShowing());
                assertEquals("preserve me", secondComment.getText());
                answerConfirmation(ButtonType.NO);
                javafx.event.Event.fireEvent(secondPane.getScene().getWindow(),
                        new javafx.stage.WindowEvent(secondPane.getScene().getWindow(), javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST));
                assertTrue(second.isShowing());
                answerConfirmation(ButtonType.YES);
                javafx.event.Event.fireEvent(secondPane.getScene().getWindow(),
                        new javafx.stage.WindowEvent(secondPane.getScene().getWindow(), javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST));
                assertFalse(second.isShowing());
                var modalEntry = PointOfInterest.insert(WayPoint.builder().lat(0).lon(0).build());
                Platform.runLater(() -> Window.getWindows().stream().filter(Window::isShowing)
                        .map(Window::getScene).filter(java.util.Objects::nonNull).map(scene -> scene.getRoot())
                        .filter(root -> root instanceof DialogPane).map(root -> (DialogPane) root)
                        .filter(p -> p.getButtonTypes().stream().anyMatch(type -> type.getText().equals("Revert")))
                        .findFirst().ifPresent(p -> button(p, "Dismiss").fire()));
                EditPoint.showAndWait(modalEntry.id(), null);
                return null;
            });
            Platform.runLater(task);
            task.get(30, TimeUnit.SECONDS);
        } finally {
            PointOfInterest.shutdown();
        }
    }

    /** Schedules an answer to the next confirmation shown in the nested event loop. */
    private static void answerConfirmation(ButtonType answer) {
        Platform.runLater(() -> Window.getWindows().stream().filter(Window::isShowing)
                .map(Window::getScene).filter(java.util.Objects::nonNull).map(scene -> scene.getRoot())
                .filter(root -> root instanceof DialogPane).map(root -> (DialogPane) root)
                .filter(pane -> pane.getButtonTypes().contains(answer)).findFirst()
                .ifPresent(pane -> ((Button) pane.lookupButton(answer)).fire()));
    }

    /** Locates a dialog button by its label. */
    private static Button button(DialogPane pane, String name) {
        return (Button) pane.lookupButton(pane.getButtonTypes().stream()
                .filter(type -> type.getText().equals(name)).findFirst().orElseThrow());
    }

    /** Finds a membership list by its stable identifier. */
    @SuppressWarnings("unchecked")
    private static ListView<String> list(DialogPane pane, String id) {
        return (ListView<String>) pane.lookup("#" + id);
    }

    /** Fires the context-menu delete action on the first applied membership. */
    private static void deleteFirst(ListView<String> list) {
        ListCell<String> cell = list.getCellFactory().call(list);
        cell.updateListView(list);
        cell.updateIndex(0);
        cell.getContextMenu().getItems().getFirst().fire();
    }

    /** Checks suggestion selection, layout growth, and that resizing alone is not an edit. */
    @Test
    void suggestionsAndResizeDoNotDirtyTheForm(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        try {
            var entry = PointOfInterest.insert(WayPoint.builder().lat(1).lon(2).build());
            var other = PointOfInterest.insert(WayPoint.builder().lat(3).lon(4).build());
            PointOfInterest.addTag(other.id(), "Existing tag");
            FutureTask<Void> task = new FutureTask<>(() -> {
                EditPoint dialog = new EditPoint(null, entry.id());
                dialog.show();
                DialogPane pane = dialog.getDialogPane();
                var content = (javafx.scene.layout.HBox) pane.getContent();
                var map = nodes(content, javafx.scene.web.WebView.class).getFirst();
                content.resize(900, 600); content.layout();
                double width = map.getWidth();
                content.resize(1200, 700); content.layout();
                assertTrue(map.getWidth() > width);
                assertTrue(button(pane, "Cancel").isDisabled());
                assertEquals("Edit Point", dialog.getTitle());
                button(pane, "Dismiss").fire();
                assertFalse(dialog.isShowing());

                EditPoint second = new EditPoint(null, entry.id());
                second.show();
                DialogPane secondPane = second.getDialogPane();
                TextField search = (TextField) secondPane.lookup("#tag-search");
                search.setText("exist");
                ListView<String> suggestions = list(secondPane, "tag-suggestions");
                assertEquals(java.util.List.of("Existing tag"), suggestions.getItems());
                ListCell<String> cell = suggestions.getCellFactory().call(suggestions);
                cell.updateListView(suggestions); cell.updateIndex(0);
                cell.fireEvent(new javafx.scene.input.MouseEvent(javafx.scene.input.MouseEvent.MOUSE_CLICKED,
                        0, 0, 0, 0, javafx.scene.input.MouseButton.PRIMARY, 2,
                        false, false, false, false, true, false, false, true, false, false, null));
                assertEquals(java.util.List.of("Existing tag"), list(secondPane, "tag-applied").getItems());
                assertFalse(button(secondPane, "Cancel").isDisabled());
                assertEquals("Edit Point*", second.getTitle());
                button(secondPane, "Save").fire();
                assertEquals(java.util.List.of("Existing tag"), PointOfInterest.tagsFor(entry.id()));
                button(secondPane, "Dismiss").fire();
                return null;
            });
            Platform.runLater(task);
            task.get(30, TimeUnit.SECONDS);
        } finally {
            PointOfInterest.shutdown();
        }
    }

    /** Verifies substring filtering, selection, custom values, and repository-backed revert. */
    @Test
    void symbolChoiceFiltersAndSavesCustomValues(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        try {
            var entry = PointOfInterest.insert(WayPoint.builder().lat(1).lon(2).sym("Original").build());
            PointOfInterest.insert(WayPoint.builder().lat(3).lon(4).sym("Blue Flag").build());
            PointOfInterest.insert(WayPoint.builder().lat(5).lon(6).sym("Red Flag").build());
            FutureTask<Void> task = new FutureTask<>(() -> {
                EditPoint dialog = new EditPoint(null, entry.id());
                dialog.show();
                DialogPane pane = dialog.getDialogPane();
                @SuppressWarnings("unchecked")
                ComboBox<String> choice = (ComboBox<String>) pane.lookup("#symbol-choice");
                assertTrue(choice.isEditable());
                assertEquals(java.util.List.of("Blue Flag", "Original", "Red Flag"), choice.getItems());
                choice.getEditor().setText("FLAG");
                assertEquals(java.util.List.of("Blue Flag", "Red Flag"), choice.getItems());
                choice.getSelectionModel().select("Blue Flag");
                button(pane, "Save").fire();
                assertEquals("Blue Flag", PointOfInterest.find(entry.id()).orElseThrow().waypoint().getSymbol().orElseThrow());
                choice.getEditor().setText("New Symbol");
                assertTrue(choice.getItems().isEmpty());
                button(pane, "Save").fire();
                assertEquals("New Symbol", PointOfInterest.find(entry.id()).orElseThrow().waypoint().getSymbol().orElseThrow());
                assertTrue(choice.getItems().contains("New Symbol"));
                PointOfInterest.updateSymbol(entry.id(), "External");
                button(pane, "Revert").fire();
                assertEquals("External", choice.getEditor().getText());
                assertTrue(choice.getItems().contains("External"));
                button(pane, "Dismiss").fire();
                assertFalse(dialog.isShowing());
                return null;
            });
            Platform.runLater(task);
            task.get(30, TimeUnit.SECONDS);
        } finally {
            PointOfInterest.shutdown();
        }
    }

    /** Collects controls of a given type in a scene graph. */
    private static <T extends Node> java.util.List<T> nodes(Node node, Class<T> type) {
        var result = new java.util.ArrayList<T>();
        if (type.isInstance(node)) result.add(type.cast(node));
        if (node instanceof Parent parent) parent.getChildrenUnmodifiable().forEach(child -> result.addAll(nodes(child, type)));
        return result;
    }
    @Test
    void stateRoundTripsEditableFieldsAndRelationships() {
        WayPoint point = WayPoint.builder().lat(39.5).lon(-81.2).ele(123).name("Name")
                .cmt("one\ntwo").desc("description\nline").src("source").sym("symbol").build();
        var state = EditPoint.State.from(new Entry(1, point, Instant.EPOCH, Instant.EPOCH, "region"),
                Set.of("tag"), Set.of("category"));
        assertEquals(point, state.waypoint());
        assertEquals("region", state.region());
        assertEquals(Set.of("tag"), state.tags());
        assertEquals(Set.of("category"), state.collections());
        assertNotEquals(state, EditPoint.State.from(new Entry(1, point, Instant.EPOCH, Instant.EPOCH, "other"),
                Set.of("tag"), Set.of("category")));
        assertNotEquals(state, EditPoint.State.from(new Entry(1, point, Instant.EPOCH, Instant.EPOCH, "region"),
                Set.of(), Set.of("category")));
    }

    @Test
    void validatesCoordinatesAndElevation() {
        assertEquals(-90, EditPoint.coordinate(" -90 ", 90));
        assertEquals(180, EditPoint.coordinate("180", 180));
        assertThrows(IllegalArgumentException.class, () -> EditPoint.coordinate("NaN", 90));
        assertThrows(IllegalArgumentException.class, () -> EditPoint.coordinate("91", 90));
        assertThrows(IllegalArgumentException.class, () -> EditPoint.coordinate("", 90));
        var invalid = new EditPoint.State("0", "0", "Infinity", "", "", "", "", "", "", Set.of(), Set.of());
        assertThrows(IllegalArgumentException.class, invalid::waypoint);
        var empty = new EditPoint.State("0", "0", "", "", "", "", "", "", "", Set.of(), Set.of());
        assertTrue(empty.waypoint().getElevation().isEmpty());
        assertTrue(empty.waypoint().getName().isEmpty());
    }
}