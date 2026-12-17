package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import io.jenetics.jpx.WayPoint;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** JavaFX interaction tests for staged POI tag assignments. */
class TagManagementDialogTest {
    private static final String APPLIED_LIST_ID = "applied-tag-list";
    private static final String UNAPPLIED_LIST_ID = "unapplied-tag-list";
    private static final String MIXED_LIST_ID = "mixed-tag-list";
    private static final String SEARCH_ID = "tag-search";
    private static final String NEW_TAG_ID = "new-tag-name";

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

    /** Closes the isolated repository pool after each dialog test. */
    @AfterEach
    void closeDatabase() {
        PointOfInterest.shutdown();
    }

    /** Verifies strict initial list membership and that filtering never hides applied tags. */
    @Test
    void displaysAppliedAndUnappliedTagsSeparatelyAndFiltersOnlyUnapplied(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        Entry entry = PointOfInterest.insert(WayPoint.builder().lat(1).lon(2).name("Fishing access").build());
        PointOfInterest.createTag("Camping");
        PointOfInterest.createTag("Boat launch");
        PointOfInterest.createTag("Fishing");
        PointOfInterest.addTag(entry.id(), "Camping");

        onFxThread(() -> {
            TagManagementDialog dialog = new TagManagementDialog(null, entry);
            dialog.show();
            DialogPane pane = dialog.getDialogPane();

            assertEquals(List.of("Camping"), names(pane, APPLIED_LIST_ID));
            assertEquals(List.of("Boat launch", "Fishing"), names(pane, UNAPPLIED_LIST_ID));
            assertTrue(checkbox(pane, APPLIED_LIST_ID, "Camping").isSelected());
            assertFalse(checkbox(pane, UNAPPLIED_LIST_ID, "Fishing").isSelected());

            TextField search = (TextField) pane.lookup("#" + SEARCH_ID);
            search.setText("boat");
            assertEquals(List.of("Camping"), names(pane, APPLIED_LIST_ID));
            assertEquals(List.of("Boat launch"), names(pane, UNAPPLIED_LIST_ID));
            search.setText("no match");
            assertEquals(List.of("Camping"), names(pane, APPLIED_LIST_ID));
            assertTrue(checkbox(pane, APPLIED_LIST_ID, "Camping").isVisible());
            assertTrue(names(pane, UNAPPLIED_LIST_ID).isEmpty());

            button(pane, ButtonType.CANCEL).fire();
            return null;
        });
    }

    /** Verifies that checkbox clicks move tags immediately but persist only when Apply is pressed. */
    @Test
    void movesTagsBetweenListsAndApplyThenCancelKeepsOnlyAppliedChanges(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        Entry entry = PointOfInterest.insert(WayPoint.builder().lat(3).lon(4).name("Point").build());
        PointOfInterest.createTag("Previously applied");
        PointOfInterest.createTag("New selection");
        PointOfInterest.addTag(entry.id(), "Previously applied");

        onFxThread(() -> {
            TagManagementDialog dialog = new TagManagementDialog(null, entry);
            dialog.show();
            DialogPane pane = dialog.getDialogPane();

            checkbox(pane, UNAPPLIED_LIST_ID, "New selection").fire();
            assertEquals(List.of("New selection", "Previously applied"), names(pane, APPLIED_LIST_ID));
            assertTrue(checkbox(pane, APPLIED_LIST_ID, "New selection").isSelected());
            assertEquals(List.of("Previously applied"), PointOfInterest.tagsFor(entry.id()));

            checkbox(pane, APPLIED_LIST_ID, "Previously applied").fire();
            assertEquals(List.of("Previously applied"), names(pane, UNAPPLIED_LIST_ID));
            assertFalse(checkbox(pane, UNAPPLIED_LIST_ID, "Previously applied").isSelected());
            assertEquals(List.of("Previously applied"), PointOfInterest.tagsFor(entry.id()));

            button(pane, "Apply").fire();
            assertEquals(List.of("New selection"), PointOfInterest.tagsFor(entry.id()));

            checkbox(pane, APPLIED_LIST_ID, "New selection").fire();
            assertTrue(checkbox(pane, UNAPPLIED_LIST_ID, "New selection").isVisible());
            assertEquals(List.of("New selection"), PointOfInterest.tagsFor(entry.id()));
            button(pane, ButtonType.CANCEL).fire();
            assertFalse(dialog.isShowing());
            assertEquals(List.of("New selection"), PointOfInterest.tagsFor(entry.id()));
            return null;
        });
    }

    /** Verifies search behavior during moves and deferred creation of a new applied tag. */
    @Test
    void movedTagsRespectFilterAndNewTagsAreCreatedOnApply(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        Entry entry = PointOfInterest.insert(WayPoint.builder().lat(5).lon(6).name("Point").build());
        PointOfInterest.createTag("Needle tag");

        onFxThread(() -> {
            TagManagementDialog dialog = new TagManagementDialog(null, entry);
            dialog.show();
            DialogPane pane = dialog.getDialogPane();
            TextField search = (TextField) pane.lookup("#" + SEARCH_ID);
            search.setText("needle");

            checkbox(pane, UNAPPLIED_LIST_ID, "Needle tag").fire();
            search.setText("no match");
            assertEquals(List.of("Needle tag"), names(pane, APPLIED_LIST_ID));
            checkbox(pane, APPLIED_LIST_ID, "Needle tag").fire();
            assertTrue(names(pane, UNAPPLIED_LIST_ID).isEmpty());
            search.clear();
            assertEquals(List.of("Needle tag"), names(pane, UNAPPLIED_LIST_ID));

            TextField newTag = (TextField) pane.lookup("#" + NEW_TAG_ID);
            newTag.setText("Fresh tag");
            button(pane, "Add Tag").fire();
            assertEquals(List.of("Fresh tag"), names(pane, APPLIED_LIST_ID));
            assertTrue(checkbox(pane, APPLIED_LIST_ID, "Fresh tag").isSelected());
            assertFalse(PointOfInterest.findTags().contains("Fresh tag"));

            button(pane, "Apply").fire();
            assertTrue(PointOfInterest.findTags().contains("Fresh tag"));
            assertEquals(List.of("Fresh tag"), PointOfInterest.tagsFor(entry.id()));
            button(pane, ButtonType.CANCEL).fire();
            return null;
        });
    }

    /** Verifies that Done persists staged assignments and closes the dialog. */
    @Test
    void doneSavesStagedAssignmentsAndCloses(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        Entry entry = PointOfInterest.insert(WayPoint.builder().lat(7).lon(8).name("Point").build());
        PointOfInterest.createTag("Done tag");

        onFxThread(() -> {
            TagManagementDialog dialog = new TagManagementDialog(null, entry);
            dialog.show();
            DialogPane pane = dialog.getDialogPane();
            checkbox(pane, UNAPPLIED_LIST_ID, "Done tag").fire();
            button(pane, "Done").fire();

            assertFalse(dialog.isShowing());
            assertEquals(List.of("Done tag"), PointOfInterest.tagsFor(entry.id()));
            return null;
        });
    }

    /** Verifies that partially applied tags remain mixed until changed, then apply uniformly. */
    @Test
    void keepsMixedMembershipSeparateUntilUserChangesIt(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        Entry first = PointOfInterest.insert(WayPoint.builder().lat(9).lon(10).name("First").build());
        Entry second = PointOfInterest.insert(WayPoint.builder().lat(11).lon(12).name("Second").build());
        PointOfInterest.createTag("Shared");
        PointOfInterest.createTag("Mixed");
        PointOfInterest.createTag("Unassigned");
        PointOfInterest.addTag(first.id(), "Shared");
        PointOfInterest.addTag(second.id(), "Shared");
        PointOfInterest.addTag(first.id(), "Mixed");

        onFxThread(() -> {
            TagManagementDialog dialog = new TagManagementDialog(null, List.of(first, second));
            dialog.show();
            DialogPane pane = dialog.getDialogPane();

            assertEquals(List.of("Shared"), names(pane, APPLIED_LIST_ID));
            assertEquals(List.of("Unassigned"), names(pane, UNAPPLIED_LIST_ID));
            assertEquals(List.of("Mixed"), names(pane, MIXED_LIST_ID));
            assertTrue(checkbox(pane, MIXED_LIST_ID, "Mixed").isIndeterminate());

            checkbox(pane, UNAPPLIED_LIST_ID, "Unassigned").fire();
            button(pane, "Apply").fire();
            assertEquals(List.of("Mixed", "Shared", "Unassigned"), PointOfInterest.tagsFor(first.id()));
            assertEquals(List.of("Shared", "Unassigned"), PointOfInterest.tagsFor(second.id()));

            checkbox(pane, MIXED_LIST_ID, "Mixed").fire();
            assertTrue(names(pane, APPLIED_LIST_ID).contains("Mixed"));
            assertTrue(checkbox(pane, APPLIED_LIST_ID, "Mixed").isSelected());
            button(pane, "Done").fire();
            assertEquals(List.of("Mixed", "Shared", "Unassigned"), PointOfInterest.tagsFor(second.id()));
            return null;
        });
    }

    /** Runs a dialog action on the JavaFX application thread and returns its result. */
    private static <T> T onFxThread(Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(30, TimeUnit.SECONDS);
    }

    /** Returns the checkbox labels currently parented by the requested tag list. */
    private static List<String> names(DialogPane pane, String listId) {
        Node list = pane.lookup("#" + listId);
        assertInstanceOf(VBox.class, list);
        return ((VBox) list).getChildren().stream().map(CheckBox.class::cast).map(CheckBox::getText).toList();
    }

    /** Finds the named checkbox in one of the dialog's tag lists. */
    private static CheckBox checkbox(DialogPane pane, String listId, String name) {
        Node list = pane.lookup("#" + listId);
        assertInstanceOf(VBox.class, list);
        return ((VBox) list).getChildren().stream().map(CheckBox.class::cast)
                .filter(box -> box.getText().equals(name)).findFirst().orElseThrow();
    }

    /** Finds the dialog button with the given text. */
    private static Button button(DialogPane pane, String text) {
        ButtonType dialogButton = pane.getButtonTypes().stream()
                .filter(type -> type.getText().equals(text)).findFirst().orElse(null);
        if (dialogButton != null) return (Button) pane.lookupButton(dialogButton);
        return nodes(pane.getContent(), Button.class).stream()
                .filter(button -> button.getText().equals(text)).findFirst().orElseThrow();
    }

    /** Finds the dialog button associated with the given standard button type. */
    private static Button button(DialogPane pane, ButtonType type) {
        return (Button) pane.lookupButton(type);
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