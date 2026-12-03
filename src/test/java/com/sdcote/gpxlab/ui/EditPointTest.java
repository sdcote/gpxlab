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
                TextArea comment = nodes(pane.getContent(), TextArea.class).getFirst();
                comment.setText("first\nsecond");
                nodes(pane.getContent(), CheckBox.class).stream().filter(c -> c.getText().equals("category"))
                        .findFirst().orElseThrow().setSelected(true);
                TextField newTag = nodes(pane.getContent(), TextField.class).stream()
                        .filter(t -> "New tag name".equals(t.getPromptText())).findFirst().orElseThrow();
                newTag.setText("tag");
                nodes(pane.getContent(), Button.class).stream().filter(b -> b.getText().equals("Add Tag"))
                        .findFirst().orElseThrow().fire();
                button(pane, "Save").fire();
                assertTrue(dialog.isShowing());
                assertEquals("first\nsecond", PointOfInterest.find(entry.id()).orElseThrow().waypoint().getComment().orElseThrow());
                assertEquals(Set.of("tag"), Set.copyOf(PointOfInterest.tagsFor(entry.id())));
                assertEquals("category", PointOfInterest.collectionsFor(entry.id()).getFirst().name());
                PointOfInterest.createCollection("new category", null);
                PointOfInterest.update(entry.id(), WayPoint.builder().lat(3).lon(4).cmt("external").build(),
                        null, Set.of("external tag"), Set.of("new category"));
                button(pane, "Revert").fire();
                assertTrue(dialog.isShowing());
                assertEquals("external", comment.getText());
                assertTrue(nodes(pane.getContent(), CheckBox.class).stream()
                        .anyMatch(c -> c.getText().equals("new category") && c.isSelected()));
                assertTrue(nodes(pane.getContent(), CheckBox.class).stream()
                        .anyMatch(c -> c.getText().equals("external tag") && c.isSelected()));
                comment.setText("dirty");
                answerConfirmation(ButtonType.NO);
                button(pane, "Dismiss").fire();
                assertTrue(dialog.isShowing());
                answerConfirmation(ButtonType.YES);
                button(pane, "Cancel").fire();
                assertFalse(dialog.isShowing());

                EditPoint second = new EditPoint(null, entry.id());
                second.show();
                DialogPane secondPane = second.getDialogPane();
                TextArea secondComment = nodes(secondPane.getContent(), TextArea.class).getFirst();
                secondComment.setText("preserve me");
                PointOfInterest.delete(entry.id());
                answerConfirmation(ButtonType.YES);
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
                        .filter(p -> p.getButtonTypes().stream().anyMatch(type -> type.getText().equals("Dismiss")))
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