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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Stages tag changes for one or more POIs until Apply or Done is pressed. */
public final class TagManagementDialog extends Dialog<Void> {
    private final List<Long> poiIds;
    private final Map<String, CheckBox> tags = new LinkedHashMap<>();
    private final Set<String> changed = new LinkedHashSet<>();
    private final VBox tagList = new VBox(6);
    private final Label status = new Label();
    private final TextField search = new TextField();

    /** Creates a dialog on the JavaFX application thread for an existing repository entry. */
    public TagManagementDialog(Window owner, Entry entry) {
        this(owner, List.of(Objects.requireNonNull(entry, "entry")));
    }

    /** Creates a dialog for a non-empty selection of repository entries. */
    public TagManagementDialog(Window owner, List<Entry> entries) {
        List<Entry> points = List.copyOf(entries);
        if (points.isEmpty()) throw new IllegalArgumentException("At least one point is required");
        poiIds = points.stream().map(Entry::id).distinct().toList();
        setDialogPane(new javafx.scene.control.DialogPane() {
            @Override
            protected javafx.scene.Node createButtonBar() {
                ButtonBar bar = (ButtonBar) super.createButtonBar();
                bar.setButtonOrder("+CAO");
                return bar;
            }
        });
        if (owner != null) initOwner(owner);
        setTitle("Manage Tags");
        setResizable(true);

        Map<String, Integer> assigned = new LinkedHashMap<>();
        for (long id : poiIds) {
            for (String tag : PointOfInterest.tagsFor(id)) assigned.merge(tag, 1, Integer::sum);
        }
        List<String> all = PointOfInterest.findTags();
        for (String name : all) addTag(name, assigned.getOrDefault(name, 0));
        assigned.forEach((name, count) -> { if (!tags.containsKey(name)) addTag(name, count); });

        Entry entry = points.getFirst();
        Label heading = new Label(poiIds.size() == 1 ? entry.waypoint().getName().orElse("POI " + entry.id())
                : poiIds.size() + " points selected");
        heading.setStyle("-fx-font-size: 18px; -fx-font-weight: bold;");
        Label point = new Label(poiIds.size() == 1 ? "#" + entry.id() + "  ·  " + entry.waypoint().getLatitude() + ", "
                + entry.waypoint().getLongitude() : "");
        point.setManaged(poiIds.size() == 1);
        point.setVisible(poiIds.size() == 1);
        Label instructions = new Label(poiIds.size() == 1 ? "Select tags to assign to this point."
                : "Mixed tags are shown with a dash. Select or clear a tag to change all selected points.");
        instructions.setWrapText(true);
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
            if (existing == null) addTag(value, 0);
            CheckBox box = tags.get(value);
            box.setIndeterminate(false);
            box.setSelected(true);
            changed.add(value);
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

    private void addTag(String name, int count) {
        CheckBox checkBox = new CheckBox(name);
        checkBox.setSelected(count == poiIds.size());
        checkBox.setIndeterminate(count > 0 && count < poiIds.size());
        checkBox.setOnAction(event -> changed.add(name));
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
        List<String> removed = new ArrayList<>();
        tags.forEach((name, checkBox) -> {
            if (changed.contains(name)) {
                if (checkBox.isSelected()) selected.add(name);
                else removed.add(name);
            }
        });
        try {
            PointOfInterest.changeTags(poiIds, selected, removed);
            changed.clear();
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