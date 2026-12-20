package com.sdcote.gpxlab.ui;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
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
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Dialog for selecting an input GPX file, POI sources, and output settings. Use on the JavaFX thread. */
public final class AddPoisParametersDialog extends Dialog<AddPoisParametersDialog.Parameters> {
    private static final String LABEL_STYLE = "-fx-text-fill: #ffffff;";
    private static final String BUTTON_STYLE = "-fx-background-color: #3c3f41; -fx-text-fill: #ffffff;";
    private static final double DEFAULT_MARGIN = 1.5;
    private static final boolean DEFAULT_CACHE_POIS = true;

    /**
     * The selected paths, source names, margin, and overwrite authorization.
     *
     * @param path input GPX file
     * @param outputPath destination file
     * @param sourceNames selected source names in their supplied order
     * @param margin nonnegative finite margin
     * @param overwriteApproved whether overwriting the destination was explicitly approved
     * @param addAnonymous whether unnamed POIs should be included
     * @param cachePois whether retrieved POIs should be saved in the repository
     */
    public record Parameters(Path path, Path outputPath, List<String> sourceNames, double margin,
                             boolean overwriteApproved, boolean addAnonymous, boolean cachePois) {
        /** Creates an immutable result with the default enabled POI caching behavior. */
        public Parameters(Path path, Path outputPath, List<String> sourceNames, double margin,
                          boolean overwriteApproved, boolean addAnonymous) {
            this(path, outputPath, sourceNames, margin, overwriteApproved, addAnonymous, DEFAULT_CACHE_POIS);
        }

        /** Creates an immutable result with valid required values. */
        public Parameters {
            if ((path == null) != (outputPath == null)) {
                throw new IllegalArgumentException("Input and output paths must either both be present or both be absent");
            }
            sourceNames = List.copyOf(sourceNames);
            if (sourceNames.isEmpty() || !Double.isFinite(margin) || margin < 0) {
                throw new IllegalArgumentException("Select sources and provide a nonnegative finite margin");
            }
        }
    }

    /**
     * Creates a dialog with all sources selected and a margin of 1.5. Cancel or closing
     * the dialog returns an empty result from {@link #showAndWait()}.
     *
     * @param owner owner window, or null for an unowned dialog
     * @param sourceNames available source names in display and result order
     */
    public AddPoisParametersDialog(Window owner, List<String> sourceNames) {
        this(owner, sourceNames, null, null, null, DEFAULT_MARGIN, false, DEFAULT_CACHE_POIS);
    }

    /** Creates a dialog initialized with previously executed values.
     * @param owner owner window, or null
     * @param sourceNames available source names
     * @param initialInput saved input path, or null
     * @param initialOutput saved output path, or null
     * @param selectedSources saved selections, or null to select all
     * @param initialMargin saved search margin in kilometers
     * @param initialAddAnonymous saved anonymous POI preference
     */
    public AddPoisParametersDialog(Window owner, List<String> sourceNames, Path initialInput, Path initialOutput,
                                   List<String> selectedSources, double initialMargin, boolean initialAddAnonymous) {
        this(owner, sourceNames, initialInput, initialOutput, selectedSources, initialMargin, initialAddAnonymous,
                DEFAULT_CACHE_POIS);
    }

    /** Creates a dialog initialized with previously executed values.
     * @param owner owner window, or null
     * @param sourceNames available source names
     * @param initialInput saved input path, or null
     * @param initialOutput saved output path, or null
     * @param selectedSources saved selections, or null to select all
     * @param initialMargin saved search margin in kilometers
     * @param initialAddAnonymous saved anonymous POI preference
     * @param initialCachePois saved repository caching preference
     */
    public AddPoisParametersDialog(Window owner, List<String> sourceNames, Path initialInput, Path initialOutput,
                                   List<String> selectedSources, double initialMargin, boolean initialAddAnonymous,
                                   boolean initialCachePois) {
        this(owner, sourceNames, initialInput, initialOutput, selectedSources, initialMargin, initialAddAnonymous,
                initialCachePois, false);
    }

    /** Creates a parameter dialog for enriching the GPX document currently open in the editor.
     *
     * @param owner owner window, or null
     * @param sourceNames available source names
     * @param selectedSources saved selections, or null to select all
     * @param initialMargin saved search margin in kilometers
     * @param initialAddAnonymous saved anonymous POI preference
     * @param initialCachePois saved repository caching preference
     */
    public AddPoisParametersDialog(Window owner, List<String> sourceNames, List<String> selectedSources,
                                   double initialMargin, boolean initialAddAnonymous, boolean initialCachePois) {
        this(owner, sourceNames, null, null, selectedSources, initialMargin, initialAddAnonymous, initialCachePois,
                true);
    }

    /** Creates a dialog initialized with paths and preferences, optionally without file controls. */
    private AddPoisParametersDialog(Window owner, List<String> sourceNames, Path initialInput, Path initialOutput,
                                    List<String> selectedSources, double initialMargin, boolean initialAddAnonymous,
                                    boolean initialCachePois, boolean editorMode) {
        List<String> names = List.copyOf(sourceNames);
        if (owner != null) initOwner(owner);
        setTitle("Add POIs");
        getDialogPane().setStyle("-fx-background-color: #2b2b2b;");
        ButtonType execute = new ButtonType("Execute", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(execute, ButtonType.CANCEL);

        Label fileLabel = new Label("Select a GPX file:");
        fileLabel.setStyle(LABEL_STYLE);
        TextField fileField = new TextField();
        fileField.setPromptText("GPX file path");
        if (initialInput != null) fileField.setText(initialInput.toString());
        TextField outputField = new TextField();
        outputField.setPromptText("Output file path");
        if (initialOutput != null) outputField.setText(initialOutput.toString());
        else if (initialInput != null && initialInput.getFileName() != null) outputField.setText(suggestedOutput(initialInput).toString());
        Button browse = new Button("Browse");
        browse.setStyle(BUTTON_STYLE);
        browse.setOnAction(event -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Select GPX File");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("GPX Files", "*.gpx", "*.GPX"));
            File selected = chooser.showOpenDialog(getDialogPane().getScene().getWindow());
            if (selected != null) {
                Path input = selected.toPath().toAbsolutePath();
                fileField.setText(input.toString());
                outputField.setText(suggestedOutput(input).toString());
            }
        });
        HBox fileBox = new HBox(10, fileField, browse);
        fileBox.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(fileField, Priority.ALWAYS);

        Label outputLabel = new Label("Output file:");
        outputLabel.setStyle(LABEL_STYLE);
        Label sourceLabel = new Label("POI sources:");
        sourceLabel.setStyle(LABEL_STYLE);
        VBox choices = new VBox(8);
        choices.setPadding(new Insets(8));
        choices.setStyle("-fx-background-color: #2b2b2b;");
        List<CheckBox> checkBoxes = new ArrayList<>();
        for (String name : names) {
            CheckBox checkBox = new CheckBox(name);
            checkBox.setStyle(LABEL_STYLE);
            checkBox.setSelected(selectedSources == null || selectedSources.contains(name));
            checkBoxes.add(checkBox);
            choices.getChildren().add(checkBox);
        }
        ScrollPane scroll = new ScrollPane(choices);
        scroll.setFitToWidth(true);
        scroll.setPrefViewportHeight(180);
        Label marginLabel = new Label("Search margin (kilometers):");
        marginLabel.setStyle(LABEL_STYLE);
        TextField marginField = new TextField(Double.toString(initialMargin));
        CheckBox anonymous = new CheckBox("Add Anonymous POIs");
        anonymous.setStyle(LABEL_STYLE);
        anonymous.setSelected(initialAddAnonymous);
        CheckBox cachePois = new CheckBox("Cache Retrieved POIs in Repository");
        cachePois.setStyle(LABEL_STYLE);
        cachePois.setSelected(initialCachePois);
        Label validation = new Label();
        validation.setStyle("-fx-text-fill: #ff8080;");
        validation.setWrapText(true);
        VBox content = editorMode ? new VBox(10, sourceLabel, scroll, marginLabel, marginField, anonymous,
                cachePois, validation) : new VBox(10, fileLabel, fileBox, outputLabel, outputField, sourceLabel,
                scroll, marginLabel, marginField, anonymous, cachePois, validation);
        content.setPadding(new Insets(20));
        content.setPrefWidth(500);
        getDialogPane().setContent(content);

        boolean[] overwriteApproved = {false};
        getDialogPane().lookupButton(execute).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            overwriteApproved[0] = false;
            try {
                if (editorMode) {
                    validateSelections(checkBoxes, marginField, validation, event);
                    return;
                }
                Path path = Path.of(fileField.getText().trim());
                if (fileField.getText().isBlank() || !Files.isRegularFile(path) || !Files.isReadable(path)) {
                    validation.setText("Choose a readable GPX file.");
                    event.consume();
                } else if (outputField.getText().isBlank()) {
                    validation.setText("Enter an output file path.");
                    event.consume();
                } else if (checkBoxes.stream().noneMatch(CheckBox::isSelected)) {
                    validation.setText("Select at least one POI source.");
                    event.consume();
                } else {
                    double margin = Double.parseDouble(marginField.getText().trim());
                    if (!Double.isFinite(margin) || margin < 0) throw new NumberFormatException();
                    Path output = Path.of(outputField.getText().trim()).toAbsolutePath().normalize();
                    Path parent = output.getParent();
                    if (parent == null || !Files.isDirectory(parent) || !Files.isWritable(parent) ||
                            (Files.exists(output) && (!Files.isRegularFile(output) || !Files.isWritable(output)))) {
                        validation.setText("Choose a writable output file in an existing directory.");
                        event.consume();
                    } else if (path.toAbsolutePath().normalize().equals(output) ||
                            (Files.exists(output) && Files.isSameFile(path, output))) {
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
            } catch (InvalidPathException ex) {
                validation.setText("Enter a valid file path.");
                event.consume();
            } catch (NumberFormatException ex) {
                validation.setText("Enter a nonnegative finite margin.");
                event.consume();
            } catch (java.io.IOException ex) {
                validation.setText("Could not check the output file: " + ex.getMessage());
                event.consume();
            }
        });
        setResultConverter(button -> {
            if (button != execute) return null;
            List<String> selected = new ArrayList<>();
            for (int i = 0; i < checkBoxes.size(); i++) {
                if (checkBoxes.get(i).isSelected()) selected.add(names.get(i));
            }
            return new Parameters(editorMode ? null : Path.of(fileField.getText().trim()),
                    editorMode ? null : Path.of(outputField.getText().trim()),
                    selected, Double.parseDouble(marginField.getText().trim()), overwriteApproved[0],
                    anonymous.isSelected(), cachePois.isSelected());
        });
    }

    /** Validates source selection and margin for the path-free editor operation. */
    private static void validateSelections(List<CheckBox> checkBoxes, TextField marginField, Label validation,
                                            javafx.event.ActionEvent event) {
        if (checkBoxes.stream().noneMatch(CheckBox::isSelected)) {
            validation.setText("Select at least one POI source.");
            event.consume();
            return;
        }
        try {
            double margin = Double.parseDouble(marginField.getText().trim());
            if (!Double.isFinite(margin) || margin < 0) throw new NumberFormatException();
        } catch (NumberFormatException exception) {
            validation.setText("Enter a nonnegative finite margin.");
            event.consume();
        }
    }

    /**
     * Derives the conventional POI sibling filename from an input path.
     *
     * @param input source file path
     * @return suggested output path
     */
    private static Path suggestedOutput(Path input) {
        String filename = input.getFileName().toString();
        int extension = filename.toLowerCase(Locale.ROOT).endsWith(".gpx") ? filename.length() - 4 : filename.length();
        return input.resolveSibling(filename.substring(0, extension) + "-POI.gpx");
    }
}