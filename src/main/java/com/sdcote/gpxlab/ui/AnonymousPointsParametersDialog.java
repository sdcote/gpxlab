package com.sdcote.gpxlab.ui;

import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/** Operating mode and candidate filtering options for Anonymous Points. */
public final class AnonymousPointsParametersDialog extends Dialog<AnonymousPointsParametersDialog.Parameters> {
    private static final String LABEL_STYLE = "-fx-text-fill: #ffffff;";

    /** Available processing modes. */
    public enum Mode { REPORT_ONLY, INTERACTIVE, AUTOMATIC }

    /** Parameters selected for one processing run. */
    public record Parameters(Mode mode, boolean excludeDescriptive) {
        /**
         * Validates the mode supplied by the dialog.
         *
         * @throws NullPointerException if mode is null
         */
        public Parameters {
            java.util.Objects.requireNonNull(mode, "mode");
        }
    }

    /**
     * Creates the mode and filtering dialog with the supplied initial settings.
     *
     * @param owner optional owner window
     * @param selected initial values, defaulting to report-only and including every anonymous point
     */
    public AnonymousPointsParametersDialog(Window owner, Parameters selected) {
        if (owner != null) initOwner(owner);
        setTitle("Anonymous Points");
        getDialogPane().setStyle("-fx-background-color: #2b2b2b;");
        ButtonType execute = new ButtonType("Execute", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(execute, ButtonType.CANCEL);

        Label modeLabel = new Label("Mode:");
        modeLabel.setStyle(LABEL_STYLE);
        ToggleGroup group = new ToggleGroup();
        VBox content = new VBox(8, modeLabel);
        String[] names = {"Report Only", "Interactive", "Automatic (permanently delete)"};
        Mode initialMode = selected == null ? Mode.REPORT_ONLY : selected.mode();
        for (Mode mode : Mode.values()) {
            RadioButton button = new RadioButton(names[mode.ordinal()]);
            button.setId("anonymous-mode-" + mode.name().toLowerCase(java.util.Locale.ROOT));
            button.setStyle(LABEL_STYLE);
            button.setToggleGroup(group);
            button.setUserData(mode);
            button.setSelected(mode == initialMode);
            content.getChildren().add(button);
        }

        CheckBox excludeDescriptive = new CheckBox("Exclude unnamed points with a description or comment");
        excludeDescriptive.setId("anonymous-exclude-descriptive");
        excludeDescriptive.setStyle(LABEL_STYLE);
        excludeDescriptive.setSelected(selected != null && selected.excludeDescriptive());
        Label warning = new Label("Automatic mode permanently deletes matching records.");
        warning.setStyle("-fx-text-fill: #bbbbbb;");
        content.getChildren().addAll(excludeDescriptive, warning);
        content.setPadding(new Insets(20));
        getDialogPane().setContent(content);
        setResultConverter(button -> button == execute
                ? new Parameters((Mode) group.getSelectedToggle().getUserData(), excludeDescriptive.isSelected())
                : null);
    }
}