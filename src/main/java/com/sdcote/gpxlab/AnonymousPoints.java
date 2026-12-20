package com.sdcote.gpxlab;

import com.sdcote.gpxlab.AnonymousPointsBackend.Progress;
import com.sdcote.gpxlab.AnonymousPointsBackend.ScanResult;
import com.sdcote.gpxlab.data.AnonymousPointsService;
import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.ui.AnonymousPointsParametersDialog;
import com.sdcote.gpxlab.ui.AnonymousPointsParametersDialog.Mode;
import com.sdcote.gpxlab.ui.AnonymousPointsParametersDialog.Parameters;
import com.sdcote.gpxlab.ui.AnonymousPointsReviewDialog;
import com.sdcote.gpxlab.ui.AnonymousPointsReviewDialog.Decision;
import coyote.commons.log.Log;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/** Launcher task for locating and removing anonymous repository points of interest. */
public final class AnonymousPoints {
    private AnonymousPoints() { }

    /** Processing totals shown when an Anonymous Points run completes. */
    record Results(long total, long discovered, long deleted, long skipped) { }

    /** Callback that asks the user what to do with one candidate. */
    @FunctionalInterface
    interface Reviewer {
        /**
         * Displays the candidate and returns the selected action.
         *
         * @param candidate anonymous point under review
         * @return selected action, or null when the user cancels
         * @throws Exception if the dialog cannot be displayed
         */
        Decision review(Entry candidate) throws Exception;
    }

    /**
     * Opens the parameter dialog and starts processing when the user executes it.
     */
    public static void display() {
        AnonymousPointsSettings.Settings initial = AnonymousPointsSettings.load(GPXLab.CONFIG);
        Parameters selected = new Parameters(initial.mode(), initial.excludeDescriptive());
        new AnonymousPointsParametersDialog(null, selected).showAndWait().ifPresent(parameters -> {
            AnonymousPointsSettings.save(GPXLab.CONFIG,
                    new AnonymousPointsSettings.Settings(parameters.mode(), parameters.excludeDescriptive()));
            GPXLab.saveConfig();
            StatusDialog status = new StatusDialog("Anonymous Points Status");
            status.update(0, "Preparing anonymous point scan");
            status.show();
            Thread worker = new Thread(() -> run(parameters, status), "gpx-anonymous-points");
            worker.setDaemon(true);
            worker.start();
        });
    }

    /**
     * Runs the selected task on the worker thread and presents its summary or error on the JavaFX thread.
     *
     * @param parameters selected processing settings
     * @param status visible progress dialog
     */
    private static void run(Parameters parameters, StatusDialog status) {
        try {
            AnonymousPointsBackend backend = new RepositoryBackend();
            long[] lastUpdate = {0};
            String[] lastMessage = {null};
            Progress progress = (value, message) -> {
                if (status.isCanceled()) throw new CancellationException();
                long now = System.nanoTime();
                if (!Objects.equals(message, lastMessage[0]) || now - lastUpdate[0] >= 50_000_000L || value == 1) {
                    status.update(value, message);
                    lastUpdate[0] = now;
                    lastMessage[0] = message;
                }
            };
            Results results = process(backend, parameters, candidate -> review(candidate, status), progress);
            if (status.isCanceled()) throw new CancellationException();
            Platform.runLater(() -> {
                status.complete();
                status.hide();
                Alert summary = new Alert(Alert.AlertType.INFORMATION);
                summary.setTitle("Anonymous Points Processing Results");
                summary.setHeaderText("Anonymous point processing complete");
                summary.setContentText("Total points of interest records: " + results.total()
                        + "\nAnonymous points discovered: " + results.discovered()
                        + "\nAnonymous points deleted: " + results.deleted()
                        + "\nAnonymous points skipped: " + results.skipped());
                ((javafx.scene.control.Button) summary.getDialogPane().lookupButton(ButtonType.OK)).setText("Dismiss");
                summary.show();
            });
        } catch (CancellationException exception) {
            Platform.runLater(() -> { status.complete(); status.hide(); });
        } catch (Exception exception) {
            Platform.runLater(() -> {
                Log.error("Anonymous Points failed", exception);
                status.fail("Processing anonymous points failed");
                ErrorDialog error = ErrorDialog.show(status, "Anonymous Points Error",
                        ErrorDialog.determineRootCause(exception), exception);
                error.setOnHidden(event -> status.hide());
            });
        }
    }

    /** Repository-backed scanner and conditional deletion adapter. */
    static final class RepositoryBackend implements AnonymousPointsBackend {
        /**
         * Scans all repository records and filters anonymous points.
         *
         * @param excludeDescriptive whether to exclude points with descriptions or comments
         * @param progress scan progress callback
         * @return repository size and matching candidates
         */
        @Override
        public ScanResult scan(boolean excludeDescriptive, Progress progress) {
            Objects.requireNonNull(progress, "progress");
            progress.update(0, "Counting repository points");
            long total = PointOfInterest.count();
            List<Entry> candidates = AnonymousPointsService.scan(excludeDescriptive,
                    (value, message) -> progress.update(value < 0 ? -1 : value * 0.9, message));
            progress.update(1, "Anonymous point scan complete");
            return new ScanResult(total, candidates);
        }

        /**
         * Deletes a candidate only if its repository state has not changed since scanning.
         *
         * @param candidate anonymous point snapshot
         * @return whether the record was deleted
         */
        @Override
        public boolean deleteIfUnchanged(Entry candidate) {
            return AnonymousPointsService.deleteIfUnchanged(candidate);
        }
    }

    /**
     * Executes report-only, interactive, or automatic processing using a backend and reviewer.
     *
     * @param backend scanning and deletion implementation
     * @param parameters selected operation settings
     * @param reviewer interactive decision callback
     * @param progress operation progress callback
     * @return total, discovered, deleted, and skipped record counts
     * @throws Exception if scanning, review, or deletion fails
     * @throws CancellationException if the reviewer cancels the run
     */
    static Results process(AnonymousPointsBackend backend, Parameters parameters, Reviewer reviewer, Progress progress)
            throws Exception {
        Objects.requireNonNull(backend, "backend");
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(reviewer, "reviewer");
        Objects.requireNonNull(progress, "progress");
        progress.update(0, "Scanning repository for anonymous points");
        ScanResult scan = backend.scan(parameters.excludeDescriptive(),
                (value, message) -> progress.update(value < 0 ? -1 : value * 0.6, message));
        long deleted = 0;
        List<Entry> candidates = scan.candidates();
        for (int index = 0; index < candidates.size(); index++) {
            Entry candidate = candidates.get(index);
            double base = 0.6 + 0.4 * index / Math.max(1, candidates.size());
            progress.update(base, "Processing anonymous point " + (index + 1) + " of " + candidates.size());
            if (parameters.mode() == Mode.REPORT_ONLY) continue;
            Decision decision;
            if (parameters.mode() == Mode.AUTOMATIC) {
                decision = Decision.DELETE;
            } else {
                decision = reviewer.review(candidate);
                if (decision == null) throw new CancellationException();
            }
            if (decision == Decision.DELETE && backend.deleteIfUnchanged(candidate)) deleted++;
        }
        progress.update(1, "Anonymous point processing complete");
        return new Results(scan.totalPoints(), candidates.size(), deleted, candidates.size() - deleted);
    }

    /**
     * Shows the single-point review dialog on the JavaFX application thread.
     *
     * @param candidate anonymous point being reviewed
     * @param status status dialog temporarily hidden while the modal dialog is open
     * @return user decision, or null when canceled
     * @throws Exception if the dialog operation fails
     */
    private static Decision review(Entry candidate, StatusDialog status) throws Exception {
        FutureTask<Decision> task = new FutureTask<>(() -> {
            if (status.isCanceled()) throw new CancellationException();
            status.hide();
            try {
                return new AnonymousPointsReviewDialog(null, candidate).showAndWait().orElse(null);
            } finally {
                status.show();
            }
        });
        Platform.runLater(task);
        try {
            return task.get();
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof Exception cause) throw cause;
            throw new IllegalStateException(exception.getCause());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new CancellationException();
        }
    }
}