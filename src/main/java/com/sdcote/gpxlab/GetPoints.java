package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.ui.GetPointsParametersDialog;
import com.sdcote.gpxlab.ui.GetPointsParametersDialog.Parameters;
import com.sdcote.gpxlab.ui.GetPointsResultsDialog;
import coyote.commons.log.Log;
import javafx.application.Platform;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.BiConsumer;

/** Launcher task for searching and exporting repository points. */
public final class GetPoints {
    /** Prevents construction of this task utility. */
    private GetPoints() { }

    /** Displays the Get Points criteria dialog and starts the configured search. */
    public static void display() {
        GetPointsSettings saved = GetPointsSettings.load(GPXLab.CONFIG);
        var dialog = new GetPointsParametersDialog(null, saved.name(), saved.description(), saved.comment(), saved.region(), saved.symbol(), saved.tags(),
                saved.collections(), saved.bounds());
        dialog.showAndWait().ifPresent(parameters -> {
            GetPointsSettings.save(GPXLab.CONFIG, parameters);
            GPXLab.saveConfig();
            startSearch(parameters, null, null);
        });
    }

    /** Starts a symbol-only Get Points search without changing saved search criteria.
     *
     * @param symbol exact stored symbol value to match
     * @param owner optional owner window for the status and results windows
     * @throws IllegalArgumentException if the symbol is null
     */
    public static void displayForSymbol(String symbol, Window owner) {
        if (symbol == null) throw new IllegalArgumentException("Symbol must not be null");
        startSearch(null, symbol, owner);
    }

    /** Creates the status window and runs a search on a daemon worker thread.
     *
     * @param parameters full search criteria, or null for a symbol-only search
     * @param symbol exact symbol filter for a symbol-only search, or null
     * @param owner optional owner window for the task windows
     */
    private static void startSearch(Parameters parameters, String symbol, Window owner) {
        Stage ownerStage = owner instanceof Stage stage ? stage : null;
        StatusDialog status = new StatusDialog(ownerStage, "Get Points Status");
        status.update(0, "Preparing point search");
        status.show();
        Thread worker = new Thread(() -> run(parameters, symbol, status, owner), "gpx-get-points");
        worker.setDaemon(true);
        worker.start();
    }

    /** Runs the repository search and dispatches its outcome back to the JavaFX thread.
     *
     * @param parameters full search criteria, or null for a symbol-only search
     * @param symbol exact symbol filter for a symbol-only search, or null
     * @param status progress window updated by the search
     * @param owner optional owner window for results and error dialogs
     */
    private static void run(Parameters parameters, String symbol, StatusDialog status, Window owner) {
        try {
            BiConsumer<Double, String> progress = (value, message) -> {
                if (status.isCanceled()) throw new CancellationException();
                status.update(value, message);
            };
            List<Entry> results = parameters == null
                    ? PointSearch.search(null, symbol, List.of(), List.of(), null, progress)
                    : PointSearch.search(parameters.region(), parameters.symbol(), parameters.tags(),
                    parameters.collections(), parameters.bounds(), parameters.name(), parameters.description(),
                    parameters.comment(), progress);
            Platform.runLater(() -> {
                if (owner != null && !owner.isShowing()) {
                    status.complete();
                    status.hide();
                    return;
                }
                try {
                    status.complete();
                    status.hide();
                    String suggestedName = parameters == null ? "points-" + symbol : filename(parameters);
                    new GetPointsResultsDialog(owner, results, suggestedName, new Exporter()).show();
                } catch (Exception exception) {
                    showFailure(status, exception, owner);
                }
            });
        } catch (CancellationException canceled) {
            Platform.runLater(() -> { status.complete(); status.hide(); });
        } catch (Exception exception) {
            Platform.runLater(() -> showFailure(status, exception, owner));
        }
    }

    /** Displays a task error unless its owning window has already closed.
     *
     * @param status status window to complete and hide after dismissal
     * @param exception failure raised while searching or opening results
     * @param owner optional owner window for the error dialog
     */
    private static void showFailure(StatusDialog status, Exception exception, Window owner) {
        if (owner != null && !owner.isShowing()) {
            status.complete();
            status.hide();
            return;
        }
        Log.error("Get Points failed", exception);
        status.fail("Searching points failed");
        ErrorDialog error = ErrorDialog.show(status, "Get Points Error", ErrorDialog.determineRootCause(exception), exception);
        error.setOnHidden(event -> status.hide());
    }

    /** Builds a suggested filename from all nonempty search criteria.
     *
     * @param parameters criteria used for the search
     * @return the suggested filename without an extension
     */
    private static String filename(Parameters parameters) {
        List<String> parts = new ArrayList<>();
        parts.add("points");
        if (parameters.name() != null) parts.add(parameters.name());
        if (parameters.description() != null) parts.add(parameters.description());
        if (parameters.comment() != null) parts.add(parameters.comment());
        if (parameters.region() != null) parts.add(parameters.region());
        if (parameters.symbol() != null) parts.add(parameters.symbol());
        parts.addAll(parameters.tags());
        parts.addAll(parameters.collections());
        if (parameters.bounds() != null) {
            var box = parameters.bounds();
            parts.add(box.south() + "_" + box.west() + "_" + box.north() + "_" + box.east());
        }
        return String.join("-", parts);
    }

    private static final class Exporter implements GetPointsResultsDialog.Exporter {
        /** Formats matching points with the selected export format.
         *
         * @param format output format
         * @param points points to serialize
         * @return serialized point data
         * @throws Exception if the points cannot be serialized
         */
        @Override
        public String format(GetPointsResultsDialog.Format format, List<Entry> points) throws Exception {
            return PointExport.serialize(points, PointExport.Format.valueOf(format.name()));
        }

        /** Writes matching points to the selected output path.
         *
         * @param format output format
         * @param points points to serialize
         * @param path destination file
         * @throws Exception if the points cannot be serialized or written
         */
        @Override
        public void save(GetPointsResultsDialog.Format format, List<Entry> points, Path path) throws Exception {
            Files.writeString(path, format(format, points), StandardCharsets.UTF_8);
        }
    }
}