package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.KmlToGpxTask;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Objects;

/** Dialog for selecting KML input and GPX output paths; construct and show on the JavaFX thread. */
public final class KmlToGpxParametersDialog extends Dialog<KmlToGpxParametersDialog.Parameters> {
    private static final String LABEL_STYLE = "-fx-text-fill: #ffffff;";
    private static final String BUTTON_STYLE = "-fx-background-color: #3c3f41; -fx-text-fill: #ffffff;";

    /**
     * Validated file choices and explicit authorization to overwrite an existing destination.
     *
     * @param input chosen KML input path
     * @param output chosen GPX output path
     * @param overwriteApproved whether an existing output was explicitly approved for replacement
     */
    public record Parameters(Path input, Path output, boolean overwriteApproved) {
        /** Validates non-null input and output values. */
        public Parameters {
            Objects.requireNonNull(input, "input");
            Objects.requireNonNull(output, "output");
        }
    }

    /**
     * Creates a dialog with optional previously executed paths.
     *
     * @param owner owner window, or null for an unowned dialog
     * @param initialInput previous KML input path, or null
     * @param initialOutput previous GPX output path, or null to derive it from the input
     */
    public KmlToGpxParametersDialog(Window owner, Path initialInput, Path initialOutput) {
        if (owner != null) initOwner(owner);
        setTitle("KML to GPX");
        getDialogPane().setStyle("-fx-background-color: #2b2b2b;");
        ButtonType execute = new ButtonType("Execute", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(execute, ButtonType.CANCEL);

        Label inputLabel = new Label("Input KML file:");
        inputLabel.setStyle(LABEL_STYLE);
        TextField inputField = new TextField();
        inputField.setPromptText("KML file path");
        if (initialInput != null) inputField.setText(initialInput.toString());
        TextField outputField = new TextField();
        outputField.setPromptText("Output GPX file path");
        if (initialOutput != null) outputField.setText(initialOutput.toString());
        else if (initialInput != null) outputField.setText(KmlToGpxTask.suggestedOutput(initialInput).toString());

        Button browse = new Button("Browse");
        browse.setStyle(BUTTON_STYLE);
        browse.setOnAction(event -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Select KML File");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("KML Files", "*.kml", "*.KML"));
            File selected = chooser.showOpenDialog(getDialogPane().getScene().getWindow());
            if (selected != null) inputField.setText(selected.toPath().toAbsolutePath().normalize().toString());
        });
        inputField.textProperty().addListener((observable, previous, current) -> {
            if (current == null || current.isBlank()) return;
            try {
                outputField.setText(KmlToGpxTask.suggestedOutput(Path.of(current.strip())).toString());
            } catch (IllegalArgumentException ignored) {
                // Invalid input is reported when Execute is pressed.
            }
        });

        HBox inputBox = new HBox(10, inputField, browse);
        inputBox.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(inputField, Priority.ALWAYS);
        Label outputLabel = new Label("Output GPX file:");
        outputLabel.setStyle(LABEL_STYLE);
        Label validation = new Label();
        validation.setStyle("-fx-text-fill: #ff8080;");
        validation.setWrapText(true);
        VBox content = new VBox(10, inputLabel, inputBox, outputLabel, outputField, validation);
        content.setPadding(new Insets(20));
        content.setPrefWidth(500);
        getDialogPane().setContent(content);

        boolean[] overwriteApproved = {false};
        getDialogPane().lookupButton(execute).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            overwriteApproved[0] = false;
            try {
                Path input = Path.of(inputField.getText().strip()).toAbsolutePath().normalize();
                Path output = Path.of(outputField.getText().strip()).toAbsolutePath().normalize();
                if (inputField.getText().isBlank() || !Files.isRegularFile(input) || !Files.isReadable(input)) {
                    validation.setText("Choose a readable KML file.");
                    event.consume();
                } else if (outputField.getText().isBlank()) {
                    validation.setText("Enter an output file path.");
                    event.consume();
                } else {
                    Path parent = output.getParent();
                    if (parent == null || !Files.isDirectory(parent) || !Files.isWritable(parent) ||
                            (Files.exists(output) && (!Files.isRegularFile(output) || !Files.isWritable(output)))) {
                        validation.setText("Choose a writable output file in an existing directory.");
                        event.consume();
                    } else if (input.equals(output) || (Files.exists(output) && Files.isSameFile(input, output))) {
                        validation.setText("Choose an output file different from the source file.");
                        event.consume();
                    } else if (Files.exists(output)) {
                        ButtonType overwrite = new ButtonType("Overwrite", ButtonBar.ButtonData.OK_DONE);
                        Alert confirmation = new Alert(Alert.AlertType.CONFIRMATION,
                                "The output file already exists. Overwrite it?", overwrite, ButtonType.CANCEL);
                        confirmation.initOwner(getDialogPane().getScene().getWindow());
                        confirmation.setTitle("Confirm overwrite");
                        confirmation.setHeaderText(null);
                        overwriteApproved[0] = confirmation.showAndWait().orElse(ButtonType.CANCEL) == overwrite;
                        if (!overwriteApproved[0]) event.consume();
                    }
                }
            } catch (InvalidPathException exception) {
                validation.setText("Enter valid input and output file paths.");
                event.consume();
            } catch (IOException exception) {
                validation.setText("Could not check the output file: " + exception.getMessage());
                event.consume();
            }
        });
        setResultConverter(button -> button == execute
                ? new Parameters(Path.of(inputField.getText().strip()).toAbsolutePath().normalize(),
                        Path.of(outputField.getText().strip()).toAbsolutePath().normalize(), overwriteApproved[0])
                : null);
    }
}