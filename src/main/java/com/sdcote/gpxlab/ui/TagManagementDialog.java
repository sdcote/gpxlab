package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.data.PointOfInterest;
import com.sdcote.gpxlab.data.PointOfInterest.Entry;
import coyote.commons.log.Log;
import javafx.geometry.Insets;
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
import javafx.stage.Window;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Stages tag changes for one POI until Apply or Done is pressed. */
public final class TagManagementDialog extends Dialog<Void> {
    private final long poiId;
    private final Map<String, CheckBox> tags = new LinkedHashMap<>();
    private final VBox tagList = new VBox(6);
    private final Label status = new Label();
    private final TextField search = new TextField();

    /** Creates a dialog on the JavaFX application thread for an existing repository entry. */
    public TagManagementDialog(Window owner, Entry entry) {
        Objects.requireNonNull(entry, "entry");
        setDialogPane(new javafx.scene.control.DialogPane() {
            @Override
            protected javafx.scene.Node createButtonBar() {
                ButtonBar bar = (ButtonBar) super.createButtonBar();
                bar.setButtonOrder("+CAO");
                return bar;
            }
        });
        poiId = entry.id();
        if (owner != null) initOwner(owner);
        setTitle("Manage Tags");
        setResizable(true);

        List<String> assigned = PointOfInterest.tagsFor(poiId);
        List<String> all = PointOfInterest.findTags();
        for (String name : all) addTag(name, assigned.contains(name));
        for (String name : assigned) if (!tags.containsKey(name)) addTag(name, true);

        Label heading = new Label(entry.waypoint().getName().orElse("POI " + poiId));
        heading.setStyle("-fx-font-size: 18px; -fx-font-weight: bold;");
        Label point = new Label("#" + poiId + "  ·  " + entry.waypoint().getLatitude() + ", "
                + entry.waypoint().getLongitude());
        Label instructions = new Label("Select tags to assign to this point.");
        search.setPromptText("Filter tags");
        search.setAccessibleText("Filter tags");
        search.textProperty().addListener((observable, oldValue, newValue) -> filterTags());
        ScrollPane scroll = new ScrollPane(tagList);
        scroll.setFitToWidth(true);
        scroll.setPrefViewportHeight(260);
        scroll.setAccessibleText("Available tags");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        TextField name = new TextField();
        name.setPromptText("New tag name");
        name.setAccessibleText("New tag name");
        Label nameLabel = new Label("New tag:");
        nameLabel.setLabelFor(name);
        Button create = new Button("Add Tag");
        create.setOnAction(event -> {
            String value = name.getText().strip();
            if (value.isEmpty() || value.length() > 512) {
                status.setText("Enter a tag name of 1 to 512 characters.");
                return;
            }
            CheckBox existing = tags.get(value);
            if (existing == null) addTag(value, true);
            else existing.setSelected(true);
            name.clear();
            search.clear();
            status.setText("Tag staged. Select Apply or Done to save.");
        });
        name.setOnAction(event -> create.fire());
        HBox newTag = new HBox(8, nameLabel, name, create);
        HBox.setHgrow(name, Priority.ALWAYS);
        status.setWrapText(true);
        VBox content = new VBox(10, heading, point, instructions, search, scroll, newTag, status);
        content.setPadding(new Insets(16));
        content.setPrefWidth(420);
        getDialogPane().setContent(content);

        ButtonType apply = new ButtonType("Apply", ButtonBar.ButtonData.APPLY);
        ButtonType done = new ButtonType("Done", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, apply, done);
        getDialogPane().lookupButton(apply).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            save();
            event.consume();
        });
        getDialogPane().lookupButton(done).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            if (!save()) event.consume();
        });
    }

    private void addTag(String name, boolean selected) {
        CheckBox checkBox = new CheckBox(name);
        checkBox.setSelected(selected);
        tags.put(name, checkBox);
        tagList.getChildren().add(checkBox);
        boolean visible = name.toLowerCase(java.util.Locale.ROOT)
                .contains(search.getText().strip().toLowerCase(java.util.Locale.ROOT));
        checkBox.setVisible(visible);
        checkBox.setManaged(visible);
    }

    private void filterTags() {
        String query = search.getText().strip().toLowerCase(java.util.Locale.ROOT);
        tags.forEach((name, box) -> {
            boolean visible = name.toLowerCase(java.util.Locale.ROOT).contains(query);
            box.setVisible(visible);
            box.setManaged(visible);
        });
    }

    private boolean save() {
        List<String> selected = new ArrayList<>();
        tags.forEach((name, checkBox) -> {
            if (checkBox.isSelected()) selected.add(name);
        });
        try {
            PointOfInterest.replaceTags(poiId, selected);
            status.setText("Changes applied.");
            return true;
        } catch (RuntimeException exception) {
            Log.error("Could not save point tags", exception);
            Alert alert = new Alert(Alert.AlertType.ERROR);
            alert.initOwner(getDialogPane().getScene().getWindow());
            alert.setTitle("Unable to Save Tags");
            alert.setHeaderText("Tag changes were not saved.");
            alert.setContentText(exception.getMessage());
            alert.showAndWait();
            return false;
        }
    }
}