package com.sdcote.gpxlab.ui;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/** Dialog for selecting a GPX file and values to apply to every imported point. */
public final class LoadPointsParametersDialog extends Dialog<LoadPointsParametersDialog.Parameters> {
    private static final String LABEL_STYLE = "-fx-text-fill: #ffffff;";
    private static final String BUTTON_STYLE = "-fx-background-color: #3c3f41; -fx-text-fill: #ffffff;";
    private static final String VALIDATION_STYLE = "-fx-text-fill: #ff8080;";

    /**
     * The selected input file and optional metadata applied to imported points.
     *
     * @param path GPX file to import
     * @param region optional region assigned to every point
     * @param symbol optional symbol overriding waypoint symbols
     * @param tags tags assigned to every point
     * @param collections collection names assigned to every point
     */
    public record Parameters(Path path, String region, String symbol, List<String> tags, List<String> collections) {
        /**
         * Validates required data and creates immutable, trimmed optional values.
         *
         * @throws NullPointerException if the path or either list is null
         */
        public Parameters {
            Objects.requireNonNull(path, "path");
            region = optionalText(region);
            symbol = optionalText(symbol);
            tags = normalizeNames(tags);
            collections = normalizeNames(collections);
        }
    }

    /**
     * Creates a dialog initialized with the most recently executed values.
     *
     * @param owner owner window, or {@code null} for an unowned dialog
     * @param initialPath saved GPX path, or {@code null}
     * @param initialRegion saved region, or {@code null}
     * @param initialSymbol saved symbol, or {@code null}
     * @param initialTags saved tags, or an empty list
     * @param initialCollections saved collections, or an empty list
     */
    public LoadPointsParametersDialog(Window owner, Path initialPath, String initialRegion, String initialSymbol,
                                      List<String> initialTags, List<String> initialCollections) {
        if (owner != null) initOwner(owner);
        setTitle("Load Points");
        getDialogPane().setStyle("-fx-background-color: #2b2b2b;");
        ButtonType execute = new ButtonType("Execute", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(execute, ButtonType.CANCEL);

        Label fileLabel = label("GPX file:");
        TextField fileField = new TextField(initialPath == null ? "" : initialPath.toString());
        fileField.setPromptText("GPX file path");
        Button browse = new Button("Browse");
        browse.setStyle(BUTTON_STYLE);
        browse.setOnAction(event -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Select GPX File");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("GPX Files", "*.gpx", "*.GPX"));
            File selected = chooser.showOpenDialog(getDialogPane().getScene().getWindow());
            if (selected != null) fileField.setText(selected.toPath().toAbsolutePath().normalize().toString());
        });
        HBox fileBox = new HBox(10, fileField, browse);
        fileBox.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(fileField, Priority.ALWAYS);

        Label regionLabel = label("Region (optional):");
        TextField regionField = new TextField(initialRegion == null ? "" : initialRegion);
        regionField.setPromptText("e.g. State or province");
        Label symbolLabel = label("Symbol (optional):");
        TextField symbolField = new TextField(initialSymbol == null ? "" : initialSymbol);
        symbolField.setPromptText("Overrides waypoint symbols");
        Label tagsLabel = label("Tags (optional, one per line):");
        TextArea tagsArea = textArea(initialTags);
        Label collectionsLabel = label("Collections (optional, one per line):");
        TextArea collectionsArea = textArea(initialCollections);
        Label validation = new Label();
        validation.setStyle(VALIDATION_STYLE);
        validation.setWrapText(true);

        VBox content = new VBox(8, fileLabel, fileBox, regionLabel, regionField, symbolLabel, symbolField,
                tagsLabel, tagsArea, collectionsLabel, collectionsArea, validation);
        content.setPadding(new Insets(20));
        content.setPrefWidth(520);
        getDialogPane().setContent(content);

        getDialogPane().lookupButton(execute).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                Path path = Path.of(fileField.getText().trim());
                if (fileField.getText().isBlank() || !Files.isRegularFile(path) || !Files.isReadable(path)) {
                    validation.setText("Choose a readable GPX file.");
                    event.consume();
                }
            } catch (InvalidPathException exception) {
                validation.setText("Enter a valid file path.");
                event.consume();
            }
        });
        setResultConverter(button -> button == execute
                ? new Parameters(Path.of(fileField.getText().trim()).toAbsolutePath().normalize(),
                regionField.getText(), symbolField.getText(), parseNames(tagsArea.getText()),
                parseNames(collectionsArea.getText()))
                : null);
    }

    /**
     * Creates a consistently styled label.
     *
     * @param text label text
     * @return styled label
     */
    private static Label label(String text) {
        Label label = new Label(text);
        label.setStyle(LABEL_STYLE);
        return label;
    }

    /**
     * Creates a multi-line editor containing the saved names.
     *
     * @param names initial names
     * @return configured text area
     */
    private static TextArea textArea(List<String> names) {
        TextArea area = new TextArea(String.join(System.lineSeparator(), names));
        area.setPromptText("Enter one name per line");
        area.setPrefRowCount(3);
        area.setWrapText(true);
        return area;
    }

    /**
     * Splits newline-delimited names and removes empty entries.
     *
     * @param value text entered in a multi-line field
     * @return immutable names in entry order
     */
    private static List<String> parseNames(String value) {
        List<String> names = new ArrayList<>();
        for (String line : value.split("\\R")) {
            String name = line.trim();
            if (!name.isEmpty()) names.add(name);
        }
        return normalizeNames(names);
    }

    /**
     * Trims, removes blank names, and preserves the first occurrence of each name.
     *
     * @param names supplied names
     * @return immutable normalized names
     */
    private static List<String> normalizeNames(List<String> names) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String name : Objects.requireNonNull(names, "names")) {
            String normalized = optionalText(name);
            if (normalized != null) unique.add(normalized);
        }
        return List.copyOf(unique);
    }

    /**
     * Trims optional text and represents blank values as absent.
     *
     * @param value optional user-entered text
     * @return trimmed text, or {@code null} when blank
     */
    private static String optionalText(String value) {
        if (value == null || value.isBlank()) return null;
        return value.trim();
    }
}