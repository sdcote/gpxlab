package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.data.PointOfInterest;
import io.jenetics.jpx.WayPoint;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** JavaFX interaction tests for the read-only POI symbol manager. */
class PoiSymbolManagerDialogTest {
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

    /** Verifies distinct symbols, tag-style searches, and dialog dismissal.
     *
     * @param directory temporary database directory
     * @throws Exception if the JavaFX toolkit or dialog interaction fails
     */
    @Test
    void searchesDistinctSymbolsAndDismisses(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        PointOfInterest.insert(WayPoint.builder().lat(1).lon(2).sym("BoatRamp").build());
        PointOfInterest.insert(WayPoint.builder().lat(3).lon(4).sym("BoatTrail").build());
        PointOfInterest.insert(WayPoint.builder().lat(5).lon(6).sym("Bistro").build());
        PointOfInterest.insert(WayPoint.builder().lat(7).lon(8).sym("b[oa]tag").build());
        PointOfInterest.insert(WayPoint.builder().lat(9).lon(10).sym("Park Entrance").build());
        PointOfInterest.insert(WayPoint.builder().lat(11).lon(12).sym("BoatRamp").build());
        PointOfInterest.insert(WayPoint.builder().lat(13).lon(14).build());

        FutureTask<Void> task = new FutureTask<>(() -> {
            PoiSymbolManagerDialog dialog = new PoiSymbolManagerDialog(null);
            dialog.show();
            DialogPane pane = dialog.getDialogPane();
            TextField search = find(pane.getContent(), "symbol-search", TextField.class);
            ListView<String> symbols = list(pane.getContent(), "symbol-list");

            assertEquals(List.of("Bistro", "BoatRamp", "BoatTrail", "Park Entrance", "b[oa]tag"),
                    symbols.getItems());
            search.setText("b");
            assertEquals(List.of("Bistro", "BoatRamp", "BoatTrail", "b[oa]tag"), symbols.getItems());
            search.setText("bo");
            assertEquals(List.of("BoatRamp", "BoatTrail"), symbols.getItems());
            search.setText("TRAIL");
            assertEquals(List.of("BoatTrail"), symbols.getItems());
            search.setText("ENTRANCE");
            assertEquals(List.of("Park Entrance"), symbols.getItems());
            search.setText("b*trail*");
            assertEquals(List.of("BoatTrail"), symbols.getItems());
            search.setText("b?at*");
            assertEquals(List.of("BoatRamp", "BoatTrail"), symbols.getItems());
            search.setText("b[oa]");
            assertEquals(List.of("b[oa]tag"), symbols.getItems());
            search.setText("park e");
            assertEquals(List.of("Park Entrance"), symbols.getItems());
            search.setText("no match");
            assertTrue(symbols.getItems().isEmpty());

            Button dismiss = (Button) pane.lookupButton(pane.getButtonTypes().stream()
                    .filter(type -> type.getText().equals("Dismiss")).findFirst().orElseThrow());
            dismiss.fire();
            assertFalse(dialog.isShowing());
            return null;
        });
        Platform.runLater(task);
        task.get(30, TimeUnit.SECONDS);
    }

    /** Verifies refreshing symbols after POI edits retains the search and handles an empty repository.
     *
     * @param directory temporary database directory
     * @throws Exception if the JavaFX toolkit or dialog interaction fails
     */
    @Test
    void refreshesSymbolsAfterPoiEdits(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        var retired = PointOfInterest.insert(WayPoint.builder().lat(1).lon(2).sym("Old Symbol").build());
        var keepOne = PointOfInterest.insert(WayPoint.builder().lat(3).lon(4).sym("Keep One").build());

        FutureTask<Void> task = new FutureTask<>(() -> {
            PoiSymbolManagerDialog dialog = new PoiSymbolManagerDialog(null);
            dialog.show();
            DialogPane pane = dialog.getDialogPane();
            TextField search = find(pane.getContent(), "symbol-search", TextField.class);
            ListView<String> symbols = list(pane.getContent(), "symbol-list");
            Button clear = find(pane.getContent(), "symbol-clear", Button.class);
            Button refresh = (Button) pane.lookupButton(pane.getButtonTypes().stream()
                    .filter(type -> type.getText().equals("Refresh")).findFirst().orElseThrow());
            Button dismiss = (Button) pane.lookupButton(pane.getButtonTypes().stream()
                    .filter(type -> type.getText().equals("Dismiss")).findFirst().orElseThrow());
            Label status = find(pane.getContent(), "symbol-status", Label.class);

            assertEquals(search.getParent(), clear.getParent());
            assertEquals(refresh.getParent(), dismiss.getParent());
            pane.applyCss();
            pane.layout();
            assertTrue(refresh.getLayoutX() < dismiss.getLayoutX());
            assertEquals(List.of("Keep One", "Old Symbol"), symbols.getItems());
            search.setText("no match");
            assertTrue(symbols.getItems().isEmpty());
            clear.fire();
            assertEquals("", search.getText());
            assertEquals(List.of("Keep One", "Old Symbol"), symbols.getItems());
            search.setText("keep");
            assertEquals(List.of("Keep One"), symbols.getItems());
            symbols.getSelectionModel().select("Keep One");

            PointOfInterest.updateSymbol(retired.id(), "New Symbol");
            var keepTwo = PointOfInterest.insert(WayPoint.builder().lat(5).lon(6).sym("Keep Two").build());
            var duplicate = PointOfInterest.insert(WayPoint.builder().lat(7).lon(8).sym("Keep One").build());
            refresh.fire();
            assertEquals("keep", search.getText());
            assertEquals(List.of("Keep One", "Keep Two"), symbols.getItems());
            assertTrue(symbols.getSelectionModel().getSelectedItems().isEmpty());
            assertEquals("Symbols refreshed.", status.getText());
            assertTrue(dialog.isShowing());

            search.clear();
            refresh.fire();
            List<String> refreshed = List.of("Keep One", "Keep Two", "New Symbol");
            assertEquals(refreshed, symbols.getItems());
            refresh.fire();
            assertEquals(refreshed, symbols.getItems());

            PointOfInterest.delete(retired.id());
            PointOfInterest.delete(keepOne.id());
            PointOfInterest.delete(keepTwo.id());
            PointOfInterest.delete(duplicate.id());
            refresh.fire();
            assertTrue(symbols.getItems().isEmpty());

            dialog.close();
            return null;
        });
        Platform.runLater(task);
        task.get(30, TimeUnit.SECONDS);
    }

    /** Verifies row-specific Move, destination selection, cancellation, and filtered-list refresh.
     *
     * @param directory temporary database directory
     * @throws Exception if the JavaFX workflow does not complete
     */
    @Test
    void movesClickedSymbolAndRefreshesTheFilteredList(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        String sourceSymbol = "Old Source";
        var first = PointOfInterest.insert(WayPoint.builder().lat(1).lon(2).sym(sourceSymbol).build());
        var second = PointOfInterest.insert(WayPoint.builder().lat(3).lon(4).sym(sourceSymbol).build());
        PointOfInterest.insert(WayPoint.builder().lat(5).lon(6).sym("Oldish").build());
        PointOfInterest.insert(WayPoint.builder().lat(7).lon(8).sym("Target").build());
        PointOfInterest.insert(WayPoint.builder().lat(9).lon(10).sym("Main Destination").build());
        PointOfInterest.insert(WayPoint.builder().lat(11).lon(12).sym("  Spaced Name  ").build());
        PointOfInterest.insert(WayPoint.builder().lat(13).lon(14).sym("Wild [A]* Symbol").build());
        var firstBefore = PointOfInterest.find(first.id()).orElseThrow();
        AtomicReference<PoiSymbolManagerDialog> managerReference = new AtomicReference<>();
        FutureTask<MenuItem> openTask = new FutureTask<>(() -> {
            PoiSymbolManagerDialog dialog = new PoiSymbolManagerDialog(null);
            dialog.show();
            DialogPane pane = dialog.getDialogPane();
            TextField search = find(pane.getContent(), "symbol-search", TextField.class);
            ListView<String> symbols = list(pane.getContent(), "symbol-list");
            search.setText("Old");
            pane.applyCss();
            pane.layout();
            symbols.applyCss();
            symbols.layout();
            assertEquals(List.of("Old Source", "Oldish"), symbols.getItems());

            ListCell<String> clickedCell = symbols.lookupAll(".list-cell").stream()
                    .filter(ListCell.class::isInstance).map(node -> (ListCell<String>) node)
                    .filter(cell -> !cell.isEmpty() && sourceSymbol.equals(cell.getItem()))
                    .findFirst().orElseThrow();
            symbols.getSelectionModel().select("Oldish");
            MenuItem move = clickedCell.getContextMenu().getItems().stream()
                    .filter(item -> "Move".equals(item.getText())).findFirst().orElseThrow();
            managerReference.set(dialog);
            return move;
        });
        Platform.runLater(openTask);
        MenuItem move = openTask.get(30, TimeUnit.SECONDS);
        PoiSymbolManagerDialog manager = managerReference.get();
        Stage chooser = null;
        try {
            Platform.runLater(move::fire);
            chooser = awaitWindow("Move POIs to Symbol");
            Stage cancelChooser = chooser;
            FutureTask<Void> cancelTask = new FutureTask<>(() -> {
                DialogPane pane = (DialogPane) cancelChooser.getScene().getRoot();
                TextField search = find(pane.getContent(), "symbol-move-search", TextField.class);
                ListView<String> destinations = list(pane.getContent(), "symbol-move-destination-list");
                Button moveButton = find(pane, "symbol-move-confirm", Button.class);
                Button cancelButton = find(pane, "symbol-move-cancel", Button.class);
                try {
                    List<String> allDestinations = List.of("  Spaced Name  ", "Main Destination", "Old Source",
                            "Oldish", "Target", "Wild [A]* Symbol");
                    assertEquals(allDestinations, destinations.getItems());
                    assertTrue(moveButton.isDisabled());
                    assertFalse(cancelButton.isDisabled());

                    search.setText("dEsTiN");
                    assertEquals(List.of("Main Destination"), destinations.getItems());
                    search.setText(" spaced ");
                    assertEquals(List.of("  Spaced Name  "), destinations.getItems());
                    search.setText("[a]*");
                    assertEquals(List.of("Wild [A]* Symbol"), destinations.getItems());
                    search.setText("no match");
                    assertTrue(destinations.getItems().isEmpty());
                    assertTrue(moveButton.isDisabled());
                    search.clear();
                    assertEquals(allDestinations, destinations.getItems());

                    destinations.getSelectionModel().select("Main Destination");
                    assertFalse(moveButton.isDisabled());
                    search.setText("dest");
                    assertEquals(List.of("Main Destination"), destinations.getItems());
                    assertEquals("Main Destination", destinations.getSelectionModel().getSelectedItem());
                    assertFalse(moveButton.isDisabled());
                    search.setText("old");
                    assertEquals(List.of("Old Source", "Oldish"), destinations.getItems());
                    assertNull(destinations.getSelectionModel().getSelectedItem());
                    assertTrue(moveButton.isDisabled());
                } finally {
                    cancelButton.fire();
                }
                return null;
            });
            Platform.runLater(cancelTask);
            cancelTask.get(10, TimeUnit.SECONDS);
            chooser = null;
            assertEquals(sourceSymbol, PointOfInterest.find(first.id()).orElseThrow().waypoint()
                    .getSymbol().orElseThrow());
            assertEquals(firstBefore.modifiedAt(), PointOfInterest.find(first.id()).orElseThrow().modifiedAt());

            Platform.runLater(move::fire);
            chooser = awaitWindow("Move POIs to Symbol");
            Stage confirmChooser = chooser;
            FutureTask<Void> confirmTask = new FutureTask<>(() -> {
                DialogPane pane = (DialogPane) confirmChooser.getScene().getRoot();
                TextField search = find(pane.getContent(), "symbol-move-search", TextField.class);
                ListView<String> destinations = list(pane.getContent(), "symbol-move-destination-list");
                Button moveButton = find(pane, "symbol-move-confirm", Button.class);
                Button cancelButton = find(pane, "symbol-move-cancel", Button.class);
                try {
                    search.setText("tArGeT");
                    assertEquals(List.of("Target"), destinations.getItems());
                    assertTrue(moveButton.isDisabled());
                    destinations.getSelectionModel().select("Target");
                    assertFalse(moveButton.isDisabled());
                    assertFalse(cancelButton.isDisabled());
                    moveButton.fire();
                } finally {
                    if (confirmChooser.isShowing()) cancelButton.fire();
                }
                return null;
            });
            Platform.runLater(confirmTask);
            confirmTask.get(10, TimeUnit.SECONDS);
            chooser = null;

            FutureTask<Void> verifyRefreshTask = new FutureTask<>(() -> {
                DialogPane pane = manager.getDialogPane();
                TextField search = find(pane.getContent(), "symbol-search", TextField.class);
                ListView<String> symbols = list(pane.getContent(), "symbol-list");
                Label status = find(pane.getContent(), "symbol-status", Label.class);
                assertEquals("Old", search.getText());
                assertEquals(List.of("Oldish"), symbols.getItems());
                assertTrue(symbols.getSelectionModel().getSelectedItems().isEmpty());
                assertEquals("Moved 2 POIs.", status.getText());
                return null;
            });
            Platform.runLater(verifyRefreshTask);
            verifyRefreshTask.get(10, TimeUnit.SECONDS);
            assertEquals("Target", PointOfInterest.find(first.id()).orElseThrow().waypoint()
                    .getSymbol().orElseThrow());
            assertEquals("Target", PointOfInterest.find(second.id()).orElseThrow().waypoint()
                    .getSymbol().orElseThrow());
            assertEquals(List.of("  Spaced Name  ", "Main Destination", "Oldish", "Target",
                    "Wild [A]* Symbol"), PointOfInterest.findSymbols());
        } finally {
            Stage chooserToClose = chooser;
            PoiSymbolManagerDialog managerToClose = managerReference.get();
            FutureTask<Void> closeTask = new FutureTask<>(() -> {
                if (chooserToClose != null && chooserToClose.isShowing()) chooserToClose.hide();
                if (managerToClose != null) managerToClose.close();
                return null;
            });
            Platform.runLater(closeTask);
            closeTask.get(10, TimeUnit.SECONDS);
        }
    }

    /** Verifies a clicked symbol opens exact Get Points results with the existing Edit row action.
     *
     * @param directory temporary database directory
     * @throws Exception if the JavaFX workflow does not complete
     */
    @Test
    void opensEditableGetPointsResultsForTheClickedSymbol(@TempDir Path directory) throws Exception {
        PointOfInterest.setDatabasePath(directory.resolve("points"));
        String clickedSymbol = "  [A]*  ";
        var firstMatch = PointOfInterest.insert(WayPoint.builder().lat(1).lon(2).sym(clickedSymbol).build());
        var secondMatch = PointOfInterest.insert(WayPoint.builder().lat(3).lon(4).sym(clickedSymbol).build());
        PointOfInterest.insert(WayPoint.builder().lat(5).lon(6).sym("[A]*").build());
        PointOfInterest.insert(WayPoint.builder().lat(7).lon(8).sym("Other").build());

        FutureTask<PoiSymbolManagerDialog> openTask = new FutureTask<>(() -> {
            PoiSymbolManagerDialog dialog = new PoiSymbolManagerDialog(null);
            dialog.show();
            DialogPane pane = dialog.getDialogPane();
            pane.applyCss();
            pane.layout();
            ListView<String> symbols = list(pane.getContent(), "symbol-list");
            symbols.applyCss();
            symbols.layout();

            List<ListCell<String>> cells = symbols.lookupAll(".list-cell").stream()
                    .filter(ListCell.class::isInstance).map(node -> (ListCell<String>) node).toList();
            ListCell<String> clickedCell = cells.stream()
                    .filter(cell -> !cell.isEmpty() && clickedSymbol.equals(cell.getItem()))
                    .findFirst().orElseThrow();
            assertTrue(cells.stream().anyMatch(ListCell::isEmpty));
            assertNull(cells.stream().filter(ListCell::isEmpty).findFirst().orElseThrow().getContextMenu());
            assertNotNull(clickedCell.getContextMenu());

            symbols.getSelectionModel().select("Other");
            MenuItem getPoints = clickedCell.getContextMenu().getItems().getFirst();
            assertEquals("Get Points", getPoints.getText());
            getPoints.fire();
            return dialog;
        });
        Platform.runLater(openTask);
        PoiSymbolManagerDialog manager = openTask.get(30, TimeUnit.SECONDS);
        Stage resultsWindow = null;
        try {
            resultsWindow = awaitWindow("Get Points Results");
            Stage finalResultsWindow = resultsWindow;
            FutureTask<Void> verifyTask = new FutureTask<>(() -> {
                TableView<?> table = find(finalResultsWindow.getScene().getRoot(),
                        "get-points-results-table", TableView.class);
                assertEquals(List.of(firstMatch.id(), secondMatch.id()), table.getItems().stream()
                        .map(item -> ((PointOfInterest.Entry) item).id()).toList());
                table.applyCss();
                table.layout();
                boolean editActionAvailable = table.lookupAll(".table-row-cell").stream()
                        .filter(javafx.scene.control.TableRow.class::isInstance)
                        .map(javafx.scene.control.TableRow.class::cast)
                        .filter(row -> !row.isEmpty())
                        .map(javafx.scene.control.TableRow::getContextMenu)
                        .filter(menu -> menu != null)
                        .flatMap(menu -> menu.getItems().stream())
                        .anyMatch(item -> "Edit".equals(item.getText()));
                assertTrue(editActionAvailable);
                return null;
            });
            Platform.runLater(verifyTask);
            verifyTask.get(10, TimeUnit.SECONDS);
        } finally {
            Stage windowToClose = resultsWindow;
            FutureTask<Void> closeTask = new FutureTask<>(() -> {
                if (windowToClose != null) windowToClose.hide();
                manager.close();
                return null;
            });
            Platform.runLater(closeTask);
            closeTask.get(10, TimeUnit.SECONDS);
        }
    }

    /** Waits for a visible JavaFX stage with the requested title without blocking the application thread.
     *
     * @param title expected stage title
     * @return the visible stage with that title
     * @throws Exception if the JavaFX application thread cannot be queried
     * @throws AssertionError if no matching stage appears before the timeout
     */
    private static Stage awaitWindow(String title) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            FutureTask<Stage> task = new FutureTask<>(() -> Window.getWindows().stream()
                    .filter(Window::isShowing)
                    .filter(Stage.class::isInstance)
                    .map(Stage.class::cast)
                    .filter(window -> title.equals(window.getTitle()))
                    .findFirst().orElse(null));
            Platform.runLater(task);
            Stage window = task.get(2, TimeUnit.SECONDS);
            if (window != null) return window;
            Thread.sleep(50);
        }
        throw new AssertionError("No visible window titled " + title);
    }

    /** Finds a control by its stable ID in a scene graph.
     *
     * @param node root of the scene-graph search
     * @param id stable node ID to locate
     * @param type expected control type
     * @param <T> control type
     * @return the matching control
     * @throws IllegalArgumentException if no node has the requested ID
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

    /** Finds a control by ID in a subtree, returning null when it is absent.
     *
     * @param node root of the scene-graph search
     * @param id stable node ID to locate
     * @param type expected control type
     * @param <T> control type
     * @return the matching control or null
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

    /** Finds the manager's string-valued list control by its stable ID.
     *
     * @param node root of the scene-graph search
     * @param id stable node ID to locate
     * @return the matching list control
     */
    @SuppressWarnings("unchecked")
    private static ListView<String> list(Node node, String id) {
        return (ListView<String>) find(node, id, ListView.class);
    }
}