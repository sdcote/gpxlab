package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import javafx.application.Platform;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TableView;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies Anonymous Points parameters and review dialogs on the JavaFX thread. */
class AnonymousPointsDialogTest {
    /** Starts JavaFX once for dialog construction tests. */
    @BeforeAll
    static void startJavaFx() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        try {
            Platform.startup(() -> {
                Platform.setImplicitExit(false);
                started.countDown();
            });
            assertTrue(started.await(10, TimeUnit.SECONDS));
        } catch (IllegalStateException alreadyStarted) {
            onFxThread(() -> {
                Platform.setImplicitExit(false);
                return null;
            });
        }
    }

    /** Verifies default mode, remembered exclusion, and destructive automatic label. */
    @Test
    void parametersDialogDefaultsAndRestoresSelection() throws Exception {
        AnonymousPointsParametersDialog defaults = onFxThread(() -> new AnonymousPointsParametersDialog(null, null));
        DialogPane defaultPane = onFxThread(defaults::getDialogPane);
        RadioButton report = (RadioButton) defaultPane.getContent().lookup("#anonymous-mode-report_only");
        CheckBox exclude = (CheckBox) defaultPane.getContent().lookup("#anonymous-exclude-descriptive");
        assertNotNull(report);
        assertNotNull(exclude);
        assertTrue(onFxThread(report::isSelected));
        assertFalse(onFxThread(exclude::isSelected));
        assertTrue(onFxThread(() -> defaults.getDialogPane().getButtonTypes().stream()
                .anyMatch(button -> button.getText().equals("Execute"))));

        AnonymousPointsParametersDialog.Parameters selected =
                new AnonymousPointsParametersDialog.Parameters(
                        AnonymousPointsParametersDialog.Mode.AUTOMATIC, true);
        AnonymousPointsParametersDialog restored = onFxThread(() -> new AnonymousPointsParametersDialog(null, selected));
        DialogPane restoredPane = onFxThread(restored::getDialogPane);
        RadioButton automatic = (RadioButton) restoredPane.getContent().lookup("#anonymous-mode-automatic");
        CheckBox restoredExclude = (CheckBox) restoredPane.getContent().lookup("#anonymous-exclude-descriptive");
        assertTrue(onFxThread(automatic::isSelected));
        assertTrue(onFxThread(restoredExclude::isSelected));
        assertEquals("Automatic (permanently delete)", onFxThread(automatic::getText));
    }

    /** Verifies review dialog point details and Delete, Next, and Cancel actions. */
    @Test
    void reviewDialogShowsOnePointAndExpectedActions() throws Exception {
        Instant now = Instant.EPOCH;
        Entry entry = new Entry(1, io.jenetics.jpx.WayPoint.builder().lat(1).lon(2).build(), now, now, null);
        AnonymousPointsReviewDialog dialog = onFxThread(() -> new AnonymousPointsReviewDialog(null, entry));
        DialogPane pane = onFxThread(dialog::getDialogPane);
        TableView<?> table = (TableView<?>) pane.getContent().lookup("#anonymous-review-table");
        assertNotNull(table);
        assertEquals(1, onFxThread(() -> table.getItems().size()));
        assertEquals(3, onFxThread(() -> pane.getButtonTypes().size()));
        assertEquals(List.of("Cancel", "Next", "Delete"),
                onFxThread(() -> pane.getButtonTypes().stream().map(ButtonType::getText).toList()));
    }

    /** Runs a JavaFX operation synchronously from a test thread. */
    private static <T> T onFxThread(java.util.concurrent.Callable<T> operation) throws Exception {
        if (Platform.isFxApplicationThread()) return operation.call();
        FutureTask<T> task = new FutureTask<>(operation);
        Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }
}