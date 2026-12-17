package com.sdcote.gpxlab;

import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import com.sdcote.gpxlab.ui.GetPointsParametersDialog;
import com.sdcote.gpxlab.ui.GetPointsParametersDialog.Parameters;
import com.sdcote.gpxlab.ui.GetPointsResultsDialog;
import coyote.commons.log.Log;
import javafx.application.Platform;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;

/** Launcher task for searching and exporting repository points. */
public final class GetPoints {
    private GetPoints() { }

    public static void display() {
        GetPointsSettings saved = GetPointsSettings.load(GPXLab.CONFIG);
        var dialog = new GetPointsParametersDialog(null, saved.name(), saved.description(), saved.comment(), saved.region(), saved.symbol(), saved.tags(),
                saved.collections(), saved.bounds());
        dialog.showAndWait().ifPresent(parameters -> {
            GetPointsSettings.save(GPXLab.CONFIG, parameters);
            GPXLab.saveConfig();
            StatusDialog status = new StatusDialog("Get Points Status");
            status.update(0, "Preparing point search");
            status.show();
            Thread worker = new Thread(() -> run(parameters, status), "gpx-get-points");
            worker.setDaemon(true);
            worker.start();
        });
    }

    private static void run(Parameters parameters, StatusDialog status) {
        try {
            List<Entry> results = PointSearch.search(parameters.region(), parameters.symbol(), parameters.tags(),
                    parameters.collections(), parameters.bounds(), parameters.name(), parameters.description(),
                    parameters.comment(), (progress, message) -> {
                        if (status.isCanceled()) throw new CancellationException();
                        status.update(progress, message);
                    });
            Platform.runLater(() -> {
                try {
                    status.complete();
                    status.hide();
                    new GetPointsResultsDialog(null, results, filename(parameters), new Exporter()).show();
                } catch (Exception exception) {
                    showFailure(status, exception);
                }
            });
        } catch (CancellationException canceled) {
            Platform.runLater(() -> { status.complete(); status.hide(); });
        } catch (Exception exception) {
            Platform.runLater(() -> showFailure(status, exception));
        }
    }

    private static void showFailure(StatusDialog status, Exception exception) {
        Log.error("Get Points failed", exception);
        status.fail("Searching points failed");
        ErrorDialog error = ErrorDialog.show(status, "Get Points Error", ErrorDialog.determineRootCause(exception), exception);
        error.setOnHidden(event -> status.hide());
    }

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
        @Override
        public String format(GetPointsResultsDialog.Format format, List<Entry> points) throws Exception {
            return PointExport.serialize(points, PointExport.Format.valueOf(format.name()));
        }

        @Override
        public void save(GetPointsResultsDialog.Format format, List<Entry> points, Path path) throws Exception {
            Files.writeString(path, format(format, points), StandardCharsets.UTF_8);
        }
    }
}