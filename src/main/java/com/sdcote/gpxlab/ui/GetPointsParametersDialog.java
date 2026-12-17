package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.poi.BoundingBox;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/** Search criteria dialog. Construct and show on the JavaFX application thread. */
public final class GetPointsParametersDialog extends Dialog<GetPointsParametersDialog.Parameters> {
    /** Immutable, normalized search criteria. At least one criterion is required. */
    public record Parameters(String name, String description, String comment, String region, String symbol, List<String> tags, List<String> collections,
                             BoundingBox bounds) {
        public Parameters {
            name = optional(name);
            description = optional(description);
            comment = optional(comment);
            region = optional(region);
            symbol = optional(symbol);
            tags = normalize(tags);
            collections = normalize(collections);
            if (name == null && description == null && comment == null && region == null && symbol == null && tags.isEmpty() && collections.isEmpty() && bounds == null) {
                throw new IllegalArgumentException("Enter at least one search criterion");
            }
        }

        /** Creates criteria without text search filters, for existing callers. */
        public Parameters(String region, String symbol, List<String> tags, List<String> collections, BoundingBox bounds) {
            this(null, null, null, region, symbol, tags, collections, bounds);
        }
    }

    /** Creates a dialog with empty criteria. */
    public GetPointsParametersDialog(Window owner) {
        this(owner, null, null, List.of(), List.of(), null);
    }

    /** Creates a dialog initialized with previously executed criteria. */
    public GetPointsParametersDialog(Window owner, String region, String symbol, List<String> tags,
                                     List<String> collections, BoundingBox bounds) {
        this(owner, null, null, null, region, symbol, tags, collections, bounds);
    }

    /** Creates a dialog initialized with all previously executed criteria. */
    public GetPointsParametersDialog(Window owner, String name, String description, String comment,
                                     String region, String symbol, List<String> tags,
                                     List<String> collections, BoundingBox bounds) {
        if (owner != null) initOwner(owner);
        setTitle("Get Points");
        getDialogPane().setStyle("-fx-background-color: #2b2b2b;");
        ButtonType execute = new ButtonType("Execute", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(execute, ButtonType.CANCEL);

        TextField nameField = new TextField(name == null ? "" : name);
        TextField descriptionField = new TextField(description == null ? "" : description);
        TextField commentField = new TextField(comment == null ? "" : comment);
        TextField regionField = new TextField(region == null ? "" : region);
        TextField symbolField = new TextField(symbol == null ? "" : symbol);
        TextArea tagsArea = area(tags);
        TextArea collectionsArea = area(collections);
        TextField minLat = coordinate(bounds == null ? null : bounds.south());
        TextField minLon = coordinate(bounds == null ? null : bounds.west());
        TextField maxLat = coordinate(bounds == null ? null : bounds.north());
        TextField maxLon = coordinate(bounds == null ? null : bounds.east());
        minLat.setId("min-latitude");
        minLon.setId("min-longitude");
        maxLat.setId("max-latitude");
        maxLon.setId("max-longitude");
        GridPane box = new GridPane();
        box.setHgap(8);
        box.setVgap(8);
        box.addRow(0, label("Min latitude:"), minLat, label("Min longitude:"), minLon);
        box.addRow(1, label("Max latitude:"), maxLat, label("Max longitude:"), maxLon);
        Button mapButton = new Button("Choose on map...");
        mapButton.setId("choose-bounds-on-map");
        mapButton.setStyle("-fx-background-color: #3c3f41; -fx-text-fill: #ffffff;");
        Button clearBounds = new Button("Clear box");
        clearBounds.setId("clear-bounds");
        clearBounds.setStyle("-fx-background-color: #3c3f41; -fx-text-fill: #ffffff;");
        HBox boundsActions = new HBox(8, mapButton, clearBounds);
        Label validation = new Label();
        validation.setId("validation-message");
        validation.setStyle("-fx-text-fill: #ff8080;");
        validation.setWrapText(true);
        VBox content = new VBox(8, label("Name (optional):"), nameField,
                label("Description (optional):"), descriptionField, label("Comments (optional):"), commentField,
                label("Region (optional):"), regionField, label("Symbol (optional):"),
                symbolField, label("Tags (optional, one per line):"), tagsArea,
                label("Collections (optional, one per line):"), collectionsArea,
                label("Bounding box (optional):"), box, boundsActions, validation);
        content.setPadding(new Insets(20));
        content.setPrefWidth(560);
        content.setStyle("-fx-background-color: #2b2b2b;");
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setPrefViewportHeight(650);
        scroll.setStyle("-fx-background: #2b2b2b; -fx-background-color: #2b2b2b;");
        getDialogPane().setContent(scroll);

        Runnable validate = () -> {
            try {
                parameters(nameField, descriptionField, commentField, regionField, symbolField, tagsArea, collectionsArea, minLat, minLon, maxLat, maxLon);
                validation.setText("");
                getDialogPane().lookupButton(execute).setDisable(false);
            } catch (IllegalArgumentException ex) {
                validation.setText(ex.getMessage());
                getDialogPane().lookupButton(execute).setDisable(true);
            }
        };
        for (var field : List.of(nameField, descriptionField, commentField, regionField, symbolField, tagsArea, collectionsArea, minLat, minLon, maxLat, maxLon)) {
            field.textProperty().addListener((observable, oldValue, newValue) -> validate.run());
        }
        mapButton.setOnAction(event -> {
            BoundingBox initial;
            try {
                initial = parseBounds(minLat.getText(), minLon.getText(), maxLat.getText(), maxLon.getText());
            } catch (IllegalArgumentException ex) {
                initial = null;
            }
            Window ownerWindow = getDialogPane().getScene() == null
                    ? null : getDialogPane().getScene().getWindow();
            new BoundingBoxPickerDialog(ownerWindow, initial).showAndWait().ifPresent(selected -> {
                minLat.setText(Double.toString(selected.south()));
                minLon.setText(Double.toString(selected.west()));
                maxLat.setText(Double.toString(selected.north()));
                maxLon.setText(Double.toString(selected.east()));
            });
        });
        clearBounds.setOnAction(event -> {
            minLat.clear();
            minLon.clear();
            maxLat.clear();
            maxLon.clear();
        });
        validate.run();
        setResultConverter(button -> button == execute
                ? parameters(nameField, descriptionField, commentField, regionField, symbolField, tagsArea, collectionsArea, minLat, minLon, maxLat, maxLon)
                : null);
    }

    private static Parameters parameters(TextField name, TextField description, TextField comment,
                                         TextField region, TextField symbol, TextArea tags, TextArea collections,
                                         TextField minLat, TextField minLon, TextField maxLat, TextField maxLon) {
        BoundingBox bounds = parseBounds(minLat.getText(), minLon.getText(), maxLat.getText(), maxLon.getText());
        return new Parameters(name.getText(), description.getText(), comment.getText(), region.getText(), symbol.getText(), Arrays.asList(tags.getText().split("\\R")),
                Arrays.asList(collections.getText().split("\\R")), bounds);
    }

    static BoundingBox parseBounds(String minLat, String minLon, String maxLat, String maxLon) {
        List<String> coordinates = List.of(minLat.trim(), minLon.trim(), maxLat.trim(), maxLon.trim());
        if (coordinates.stream().noneMatch(value -> !value.isEmpty())) return null;
        if (coordinates.stream().anyMatch(String::isEmpty)) {
            throw new IllegalArgumentException("Enter all four bounding box coordinates, or leave all four blank.");
        }
        try {
            return new BoundingBox(Double.parseDouble(coordinates.get(0)), Double.parseDouble(coordinates.get(1)),
                    Double.parseDouble(coordinates.get(2)), Double.parseDouble(coordinates.get(3)));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Enter valid, ordered bounding box coordinates.");
        }
    }

    private static Label label(String text) {
        Label label = new Label(text);
        label.setStyle("-fx-text-fill: #ffffff;");
        return label;
    }

    private static TextArea area(List<String> names) {
        TextArea area = new TextArea(String.join(System.lineSeparator(), Objects.requireNonNull(names)));
        area.setPromptText("Enter one name per line");
        area.setPrefRowCount(3);
        area.setWrapText(true);
        return area;
    }

    private static TextField coordinate(Double value) {
        return new TextField(value == null ? "" : value.toString());
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static List<String> normalize(List<String> names) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String name : Objects.requireNonNull(names)) {
            String value = optional(name);
            if (value != null) unique.add(value);
        }
        return List.copyOf(unique);
    }
}