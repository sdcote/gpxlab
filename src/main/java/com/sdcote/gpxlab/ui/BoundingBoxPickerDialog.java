package com.sdcote.gpxlab.ui;

import com.sdcote.gpxlab.poi.BoundingBox;
import javafx.application.Platform;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.stage.Window;

/** Modal wrapper for {@link BoundingBoxPicker}; canceling or closing returns no selection. */
public final class BoundingBoxPickerDialog extends Dialog<BoundingBox> {
    private final BoundingBoxPicker picker;

    /** Creates a modal map picker, optionally initialized with a bounding box. */
    public BoundingBoxPickerDialog(Window owner, BoundingBox initialBounds) {
        if (!Platform.isFxApplicationThread()) {
            throw new IllegalStateException("Construct BoundingBoxPickerDialog on the JavaFX application thread");
        }
        if (owner != null) initOwner(owner);
        setTitle("Choose Bounding Box");
        getDialogPane().setStyle("-fx-background-color: #2b2b2b;");
        ButtonType apply = new ButtonType("Apply", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(apply, ButtonType.CANCEL);
        picker = new BoundingBoxPicker(initialBounds);
        getDialogPane().setContent(picker);
        getDialogPane().setPrefSize(860, 620);
        getDialogPane().setMinSize(520, 400);
        setResultConverter(button -> button == apply ? picker.getBoundingBox() : null);
        setOnShown(event -> picker.refreshMap());
        setOnHidden(event -> picker.dispose());
        getDialogPane().lookupButton(apply).disableProperty().bind(picker.boundingBoxProperty().isNull());
    }

    /** Returns the embedded picker for advanced dialog customization. */
    public BoundingBoxPicker picker() {
        return picker;
    }
}