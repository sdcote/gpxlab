package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.editor.GpxDocument;
import javafx.application.Platform;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GpxEditorDialogTest {
    /** Starts JavaFX for the GPX editor construction test. */
    @BeforeAll
    static void startJavaFx() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        try {
            Platform.startup(() -> {
                Platform.setImplicitExit(false);
                started.countDown();
            });
            if (!started.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("JavaFX toolkit did not start");
        } catch (IllegalStateException alreadyStarted) {
            onFxThread(() -> {
                Platform.setImplicitExit(false);
                return null;
            });
        }
    }

    /** Constructs the editor and verifies its five GPX data tabs are present in order. */
    @Test
    void createsExpectedEditorTabs(@TempDir Path directory) throws Exception {
        Path input = directory.resolve("editor.gpx");
        Files.writeString(input, "<gpx xmlns='http://www.topografix.com/GPX/1/1' version='1.1' creator='test'>" +
                "<wpt lat='40' lon='-78'><name>Start</name></wpt></gpx>");
        GpxDocument document = GpxDocument.read(input);
        GpxEditorDialog editor = onFxThread(() -> new GpxEditorDialog(input, document));
        Field tabsField = GpxEditorDialog.class.getDeclaredField("tabs");
        Field stageField = GpxEditorDialog.class.getDeclaredField("stage");
        tabsField.setAccessible(true);
        stageField.setAccessible(true);
        TabPane tabs = (TabPane) tabsField.get(editor);
        Stage stage = (Stage) stageField.get(editor);
        try {
            assertEquals(List.of("Waypoints", "Routes", "Tracks", "Info", "Data"),
                    onFxThread(() -> tabs.getTabs().stream().map(tab -> tab.getText()).toList()));
        } finally {
            onFxThread(() -> {
                stage.close();
                return null;
            });
        }
    }

    /** Runs a JavaFX operation on the application thread and waits for its result. */
    private static <T> T onFxThread(Callable<T> callable) throws Exception {
        if (Platform.isFxApplicationThread()) return callable.call();
        FutureTask<T> task = new FutureTask<>(callable);
        Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }
}