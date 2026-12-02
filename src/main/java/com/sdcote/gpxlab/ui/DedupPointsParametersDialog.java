package com.sdcote.gpxlab.ui;

import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/** Operating mode selection for Dedup Points. */
public final class DedupPointsParametersDialog extends Dialog<DedupPointsParametersDialog.Mode> {
    public enum Mode { REPORT_ONLY, INTERACTIVE, AUTOMATIC }

    public DedupPointsParametersDialog(Window owner, Mode selected) {
        if (owner != null) initOwner(owner);
        setTitle("Dedup Points");
        getDialogPane().setStyle("-fx-background-color: #2b2b2b;");
        ButtonType execute = new ButtonType("Execute", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(execute, ButtonType.CANCEL);
        Label label = new Label("Mode:");
        label.setStyle("-fx-text-fill: #ffffff;");
        ToggleGroup group = new ToggleGroup();
        VBox content = new VBox(8, label);
        String[] names = {"Report Only", "Interactive", "Automatic"};
        for (Mode mode : Mode.values()) {
            RadioButton button = new RadioButton(names[mode.ordinal()]);
            button.setStyle("-fx-text-fill: #ffffff;");
            button.setToggleGroup(group);
            button.setUserData(mode);
            button.setSelected(mode == (selected == null ? Mode.REPORT_ONLY : selected));
            content.getChildren().add(button);
        }
        content.setPadding(new Insets(20));
        getDialogPane().setContent(content);
        setResultConverter(button -> button == execute ? (Mode) group.getSelectedToggle().getUserData() : null);
    }
}