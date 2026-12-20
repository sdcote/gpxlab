package coyote.commons.javafx;

import javafx.application.Platform;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.stage.Window;

import java.time.ZoneId;
import java.util.Date;

/**
 * Modal dialog wrapper for {@link DateTimePicker}; canceling or closing returns no selection.
 * Construct and show the dialog on the JavaFX application thread. Callers may customize the
 * picker through {@link #getPicker()} and style the dialog through {@link #getDialogPane()}.
 */
public final class DateTimePickerDialog extends Dialog<Date> {
    private static final String TITLE = "Choose Date and Time";
    private static final String CONFIRM_LABEL = "Apply";

    private final DateTimePicker picker;
    private final ButtonType confirmButton = new ButtonType(CONFIRM_LABEL, ButtonBar.ButtonData.OK_DONE);

    /**
     * Creates a dialog with selectors for both the time zone and hour format.
     *
     * @param owner optional owner window
     * @throws IllegalStateException if called off the JavaFX application thread
     */
    public DateTimePickerDialog(Window owner) {
        this(owner, null, null, null);
    }

    /**
     * Creates a dialog with optional fixed settings and an initial value.
     *
     * @param owner optional owner window
     * @param timeZone fixed time zone, or null to display a time-zone selector
     * @param hourFormat fixed hour format, or null to display an hour-format selector
     * @param initialValue initial date-time, or null to use the current time
     * @throws IllegalStateException if called off the JavaFX application thread
     */
    public DateTimePickerDialog(Window owner, ZoneId timeZone, DateTimePicker.HourFormat hourFormat,
                                Date initialValue) {
        if (!Platform.isFxApplicationThread()) {
            throw new IllegalStateException("Construct DateTimePickerDialog on the JavaFX application thread");
        }
        if (owner != null) {
            initOwner(owner);
        }
        setTitle(TITLE);
        getDialogPane().getButtonTypes().addAll(confirmButton, ButtonType.CANCEL);
        picker = new DateTimePicker(timeZone, hourFormat, initialValue);
        getDialogPane().setContent(picker);
        getDialogPane().lookupButton(confirmButton).disableProperty().bind(picker.valueProperty().isNull());
        setResultConverter(button -> button == confirmButton ? picker.getValue() : null);
    }

    /**
     * Returns the embedded picker for customization and value access.
     *
     * @return the dialog's date-time picker
     */
    public DateTimePicker getPicker() {
        return picker;
    }

    /**
     * Returns the confirmation button type.
     *
     * @return the button type used to accept the selection
     */
    public ButtonType getConfirmButtonType() {
        return confirmButton;
    }
}