package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.data.DedupPointsService;
import com.sdcote.gpxlab.ui.DedupPointsParametersDialog;
import com.sdcote.gpxlab.ui.DedupPointsParametersDialog.Mode;
import com.sdcote.gpxlab.ui.DedupPointsReviewDialog;
import com.sdcote.gpxlab.ui.DedupPointsReviewDialog.Decision;
import coyote.commons.log.Log;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/** Launcher task for reviewing and merging duplicate repository points. */
public final class DedupPoints {
    private DedupPoints() { }

    record Results(long total, long discovered, long fixed, long skipped) { }

    @FunctionalInterface
    interface Reviewer {
        Decision review(List<Entry> group) throws Exception;
    }

    public static void display() {
        new DedupPointsParametersDialog(null, DedupPointsSettings.load(GPXLab.CONFIG)).showAndWait().ifPresent(mode -> {
            DedupPointsSettings.save(GPXLab.CONFIG, mode);
            GPXLab.saveConfig();
            StatusDialog status = new StatusDialog("Dedup Points Status");
            status.update(0, "Preparing duplicate scan");
            status.show();
            Thread worker = new Thread(() -> run(mode, status), "gpx-dedup-points");
            worker.setDaemon(true);
            worker.start();
        });
    }

    private static void run(Mode mode, StatusDialog status) {
        try {
            DedupPointsBackend backend = new RepositoryBackend();
            long[] lastUpdate = {0};
            String[] lastMessage = {null};
            DedupPointsBackend.Progress progress = (value, message) -> {
                if (status.isCanceled()) throw new CancellationException();
                long now = System.nanoTime();
                if (!java.util.Objects.equals(message, lastMessage[0]) || now - lastUpdate[0] >= 50_000_000L || value == 1) {
                    status.update(value, message);
                    lastUpdate[0] = now;
                    lastMessage[0] = message;
                }
            };
            Results results = process(backend, mode, group -> review(group, status), progress);
            if (status.isCanceled()) throw new CancellationException();
            Platform.runLater(() -> {
                status.complete();
                status.hide();
                Alert summary = new Alert(Alert.AlertType.INFORMATION);
                summary.setTitle("Dedup Points Processing Results");
                summary.setHeaderText("Deduplication complete");
                summary.setContentText("Total points of interest records: " + results.total()
                        + "\nTotal duplicates discovered: " + results.discovered()
                        + "\nTotal duplicates fixed: " + results.fixed()
                        + "\nTotal duplicates skipped: " + results.skipped());
                ((javafx.scene.control.Button) summary.getDialogPane().lookupButton(ButtonType.OK)).setText("Dismiss");
                summary.show();
            });
        } catch (CancellationException ex) {
            Platform.runLater(() -> { status.complete(); status.hide(); });
        } catch (Exception ex) {
            Platform.runLater(() -> {
                Log.error("Dedup Points failed", ex);
                status.fail("Deduplicating points failed");
                ErrorDialog error = ErrorDialog.show(status, "Dedup Points Error", ErrorDialog.determineRootCause(ex), ex);
                error.setOnHidden(event -> status.hide());
            });
        }
    }

    static final class RepositoryBackend implements DedupPointsBackend {
        @Override
        public ScanResult scan(Progress progress) {
            progress.update(0, "Counting repository points");
            long total = PointOfInterest.count();
            progress.update(0, "Scanning repository for duplicate points");
            var groups = DedupPointsService.scan(progress::update);
            progress.update(1, "Duplicate scan complete");
            return new ScanResult(total, groups);
        }

        @Override
        public void merge(Entry original, List<Entry> duplicates, Progress progress) {
            progress.update(0, "Merging " + duplicates.size() + " duplicate points");
            DedupPointsService.merge(original.id(), duplicates.stream().map(Entry::id).toList());
        }
    }

    static Results process(DedupPointsBackend backend, Mode mode, Reviewer reviewer,
                           DedupPointsBackend.Progress progress) throws Exception {
        progress.update(0, "Scanning repository for duplicate points");
        var scan = backend.scan((value, message) -> progress.update(value < 0 ? -1 : value * 0.5, message));
        long discovered = 0;
        long fixed = 0;
        int index = 0;
        for (List<Entry> group : scan.groups()) {
            if (group.size() < 2) throw new IllegalStateException("Backend returned a duplicate group with fewer than two points");
            discovered += group.size() - 1;
            double base = 0.5 + 0.5 * index / scan.groups().size();
            progress.update(base, "Processing duplicate group " + (index + 1) + " of " + scan.groups().size());
            if (mode != Mode.REPORT_ONLY) {
                Decision decision;
                if (mode == Mode.AUTOMATIC) {
                    Entry original = group.stream().min(Comparator.comparing(Entry::createdAt).thenComparingLong(Entry::id)).orElseThrow();
                    decision = new Decision(original, group.stream().filter(e -> e.id() != original.id()).toList());
                } else {
                    decision = reviewer.review(group);
                    if (decision == null) throw new CancellationException();
                }
                if (decision.original() != null && !decision.duplicates().isEmpty()) {
                    backend.merge(decision.original(), decision.duplicates(), (value, message) -> progress.update(base, message));
                    fixed += decision.duplicates().size();
                }
            }
            index++;
        }
        progress.update(1, "Duplicate processing complete");
        return new Results(scan.totalPoints(), discovered, fixed, discovered - fixed);
    }

    private static Decision review(List<Entry> group, StatusDialog status) throws Exception {
        FutureTask<Decision> task = new FutureTask<>(() -> {
            if (status.isCanceled()) throw new CancellationException();
            status.hide();
            try {
                return new DedupPointsReviewDialog(null, group).showAndWait().orElse(null);
            } finally {
                status.show();
            }
        });
        Platform.runLater(task);
        try {
            return task.get();
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof Exception cause) throw cause;
            throw new IllegalStateException(ex.getCause());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new CancellationException();
        }
    }
}