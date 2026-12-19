package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.GpxEditorTask;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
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
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/** Dialog for selecting a readable GPX input file; construct and show on the JavaFX thread. */
public final class GpxEditorParametersDialog extends Dialog<GpxEditorTask.Parameters> {
    private static final String LABEL_STYLE = "-fx-text-fill: #ffffff;";
    private static final String BUTTON_STYLE = "-fx-background-color: #3c3f41; -fx-text-fill: #ffffff;";

    /** Creates the GPX Editor file-selection dialog. */
    public GpxEditorParametersDialog(Window owner, Path initialInput) {
        if (owner != null) initOwner(owner);
        setTitle("GPX Editor");
        getDialogPane().setStyle("-fx-background-color: #2b2b2b;");
        ButtonType execute = new ButtonType("Execute", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(execute, ButtonType.CANCEL);

        Label inputLabel = new Label("GPX file:");
        inputLabel.setStyle(LABEL_STYLE);
        TextField inputField = new TextField();
        inputField.setPromptText("Select a GPX file");
        if (initialInput != null) inputField.setText(initialInput.toString());
        Label validation = new Label();
        validation.setStyle("-fx-text-fill: #ff8080;");
        validation.setWrapText(true);

        Button browse = new Button("Browse");
        browse.setStyle(BUTTON_STYLE);
        browse.setOnAction(event -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Open GPX File");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("GPX Files", "*.gpx", "*.GPX"));
            if (initialInput != null && initialInput.getParent() != null && Files.isDirectory(initialInput.getParent())) {
                chooser.setInitialDirectory(initialInput.getParent().toFile());
            }
            File selected = chooser.showOpenDialog(getDialogPane().getScene().getWindow());
            if (selected != null) inputField.setText(selected.toPath().toAbsolutePath().normalize().toString());
        });

        HBox inputRow = new HBox(10, inputField, browse);
        inputRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(inputField, Priority.ALWAYS);
        VBox content = new VBox(10, inputLabel, inputRow, validation);
        content.setPadding(new Insets(20));
        content.setPrefWidth(500);
        getDialogPane().setContent(content);

        getDialogPane().lookupButton(execute).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                Path input = Path.of(inputField.getText().strip()).toAbsolutePath().normalize();
                if (inputField.getText().isBlank() || !Files.isRegularFile(input) || !Files.isReadable(input)) {
                    validation.setText("Choose a readable GPX file.");
                    event.consume();
                }
            } catch (InvalidPathException exception) {
                validation.setText("Enter a valid GPX file path.");
                event.consume();
            }
        });
        setResultConverter(button -> button == execute
                ? new GpxEditorTask.Parameters(Path.of(inputField.getText().strip()).toAbsolutePath().normalize())
                : null);
    }
}