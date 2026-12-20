package coyote.commons.javafx;

import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.layout.HBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** JavaFX behavior tests for the reusable date-time picker. */
class DateTimePickerTest {
    private static final ZoneId UTC = ZoneOffset.UTC;
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final ZoneId TOKYO = ZoneId.of("Asia/Tokyo");

    /** Starts the JavaFX toolkit once for all UI tests. */
    @BeforeAll
    static void startJavaFx() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        try {
            Platform.startup(() -> {
                Platform.setImplicitExit(false);
                started.countDown();
            });
            assertTrue(started.await(10, TimeUnit.SECONDS), "JavaFX toolkit did not start");
        } catch (IllegalStateException alreadyStarted) {
            onFxThread(() -> {
                Platform.setImplicitExit(false);
                return null;
            });
        }
    }

    /** Verifies omitted settings expose selectors with system-zone and 24-hour defaults. */
    @Test
    void promptsForOptionalSettingsAndUsesSystemDefaults() throws Exception {
        DateTimePicker picker = onFxThread(DateTimePicker::new);

        assertEquals(ZoneId.systemDefault(), onFxThread(picker::getTimeZone));
        assertEquals(DateTimePicker.HourFormat.TWENTY_FOUR_HOUR, onFxThread(picker::getHourFormat));
        assertTrue(onFxThread(() -> picker.getTimeZoneSelector().isVisible()));
        assertTrue(onFxThread(() -> picker.getTwelveHourButton().isVisible()));
        assertTrue(onFxThread(() -> picker.getTwentyFourHourButton().isVisible()));
        assertFalse(onFxThread(() -> picker.getAmButton().getParent().isVisible()));
    }

    /** Verifies fixed settings hide their selectors while fixed 12-hour mode retains AM/PM. */
    @Test
    void hidesFixedSelectorsAndKeepsPeriodButtonsForTwelveHourMode() throws Exception {
        DateTimePicker picker = onFxThread(() -> new DateTimePicker(
                UTC, DateTimePicker.HourFormat.TWELVE_HOUR, Date.from(Instant.parse("2024-01-01T12:05:06Z"))));

        assertFalse(onFxThread(() -> picker.getTimeZoneSelector().getParent().isVisible()));
        assertFalse(onFxThread(() -> picker.getTwelveHourButton().isVisible()));
        assertFalse(onFxThread(() -> picker.getTwentyFourHourButton().isVisible()));
        assertTrue(onFxThread(() -> picker.getAmButton().getParent().isVisible()));
        assertEquals(12, onFxThread(() -> picker.getHourSpinner().getValue()));
        assertTrue(onFxThread(() -> picker.getPmButton().isSelected()));
    }

    /** Verifies switching formats preserves noon and midnight and toggles AM/PM visibility. */
    @Test
    void switchesBetweenTwelveAndTwentyFourHourTimeWithoutChangingTheInstant() throws Exception {
        Date midnight = Date.from(Instant.parse("2024-01-01T00:45:33Z"));
        DateTimePicker picker = onFxThread(() -> new DateTimePicker(UTC, null, midnight));

        onFxThread(() -> {
            picker.getTwelveHourButton().setSelected(true);
            return null;
        });
        assertEquals(12, onFxThread(() -> picker.getHourSpinner().getValue()));
        assertTrue(onFxThread(() -> picker.getAmButton().isSelected()));
        assertEquals(midnight, onFxThread(picker::getValue));
        assertTrue(onFxThread(() -> picker.getAmButton().getParent().isVisible()));

        onFxThread(() -> {
            picker.getPmButton().setSelected(true);
            return null;
        });
        assertEquals(Date.from(Instant.parse("2024-01-01T12:45:33Z")), onFxThread(picker::getValue));

        onFxThread(() -> {
            picker.getTwentyFourHourButton().setSelected(true);
            return null;
        });
        assertEquals(12, onFxThread(() -> picker.getHourSpinner().getValue()));
        assertFalse(onFxThread(() -> picker.getAmButton().getParent().isVisible()));

        onFxThread(() -> {
            picker.getHourSpinner().getValueFactory().setValue(0);
            picker.getTwelveHourButton().setSelected(true);
            return null;
        });
        assertEquals(12, onFxThread(() -> picker.getHourSpinner().getValue()));
        assertTrue(onFxThread(() -> picker.getAmButton().isSelected()));
        assertEquals(midnight, onFxThread(picker::getValue));
    }

    /** Verifies hour, minute, and second values are interpreted in the selected time zone. */
    @Test
    void createsDateUsingSelectedZoneAndAllTimeFields() throws Exception {
        DateTimePicker picker = onFxThread(() -> new DateTimePicker(
                TOKYO, DateTimePicker.HourFormat.TWENTY_FOUR_HOUR, Date.from(Instant.EPOCH)));

        onFxThread(() -> {
            picker.getDatePicker().setValue(LocalDate.of(2024, 1, 1));
            picker.getHourSpinner().getValueFactory().setValue(10);
            picker.getMinuteSpinner().getValueFactory().setValue(11);
            picker.getSecondSpinner().getValueFactory().setValue(12);
            return null;
        });

        assertEquals(Date.from(Instant.parse("2024-01-01T01:11:12Z")), onFxThread(picker::getValue));
    }

    /** Verifies a local time within a daylight-saving gap has no date value. */
    @Test
    void rejectsNonexistentDaylightSavingTime() throws Exception {
        DateTimePicker picker = onFxThread(() -> new DateTimePicker(
                NEW_YORK, DateTimePicker.HourFormat.TWENTY_FOUR_HOUR, Date.from(Instant.EPOCH)));

        onFxThread(() -> {
            picker.getDatePicker().setValue(LocalDate.of(2024, 3, 10));
            picker.getHourSpinner().getValueFactory().setValue(2);
            picker.getMinuteSpinner().getValueFactory().setValue(30);
            return null;
        });
        assertNull(onFxThread(picker::getValue));

        onFxThread(() -> {
            picker.getHourSpinner().getValueFactory().setValue(3);
            return null;
        });
        assertEquals(Date.from(Instant.parse("2024-03-10T07:30:00Z")), onFxThread(picker::getValue));
    }

    /** Verifies an overlapped local time chooses the earlier valid offset. */
    @Test
    void choosesEarlierOffsetDuringDaylightSavingOverlap() throws Exception {
        DateTimePicker picker = onFxThread(() -> new DateTimePicker(
                NEW_YORK, DateTimePicker.HourFormat.TWENTY_FOUR_HOUR, Date.from(Instant.EPOCH)));

        onFxThread(() -> {
            picker.getDatePicker().setValue(LocalDate.of(2024, 11, 3));
            picker.getHourSpinner().getValueFactory().setValue(1);
            picker.getMinuteSpinner().getValueFactory().setValue(30);
            picker.getSecondSpinner().getValueFactory().setValue(0);
            return null;
        });

        assertEquals(Date.from(Instant.parse("2024-11-03T05:30:00Z")), onFxThread(picker::getValue));
    }

    /** Verifies clearing a date or time zone invalidates the value and selecting it restores validity. */
    @Test
    void invalidatesSelectionWhenDateOrZoneIsMissing() throws Exception {
        DateTimePicker picker = onFxThread(() -> new DateTimePicker(UTC,
                DateTimePicker.HourFormat.TWENTY_FOUR_HOUR, Date.from(Instant.parse("2024-01-01T00:00:00Z"))));

        onFxThread(() -> {
            picker.getDatePicker().setValue(null);
            return null;
        });
        assertNull(onFxThread(picker::getValue));

        onFxThread(() -> {
            picker.getDatePicker().setValue(LocalDate.of(2024, 1, 1));
            picker.getTimeZoneSelector().setValue(null);
            return null;
        });
        assertNull(onFxThread(picker::getValue));

        onFxThread(() -> {
            picker.getTimeZoneSelector().setValue(UTC);
            return null;
        });
        assertNotNull(onFxThread(picker::getValue));
    }

    /** Verifies style classes and standard JavaFX child controls are exposed for customization. */
    @Test
    void exposesStandardControlsAndStyleClasses() throws Exception {
        DateTimePicker picker = onFxThread(DateTimePicker::new);

        assertTrue(onFxThread(() -> picker.getStyleClass().contains("date-time-picker")));
        assertTrue(onFxThread(() -> picker.getDatePicker().getStyleClass().contains("date-time-picker-date")));
        assertTrue(onFxThread(() -> picker.getDatePicker().getStyleClass().contains("date-picker")));
        assertTrue(onFxThread(() -> picker.getHourSpinner().getStyleClass().contains("date-time-picker-time")));
        assertSame(picker.getTimeZoneSelector(), onFxThread(picker::getTimeZoneSelector));
    }

    /** Verifies dialog confirmation returns the selected date and cancellation returns null. */
    @Test
    void dialogConfirmsValidSelectionAndCancelsWithoutAResult() throws Exception {
        Date selected = Date.from(Instant.parse("2024-01-02T03:04:05Z"));
        DateTimePickerDialog dialog = onFxThread(() -> new DateTimePickerDialog(null, UTC,
                DateTimePicker.HourFormat.TWENTY_FOUR_HOUR, selected));

        Button applyButton = onFxThread(() -> (Button) dialog.getDialogPane().lookupButton(dialog.getConfirmButtonType()));
        assertFalse(onFxThread(applyButton::isDisabled));
        assertEquals(selected, onFxThread(() -> dialog.getResultConverter().call(dialog.getConfirmButtonType())));
        assertNull(onFxThread(() -> dialog.getResultConverter().call(ButtonType.CANCEL)));

        onFxThread(() -> {
            dialog.getPicker().setValue(null);
            return null;
        });
        assertTrue(onFxThread(applyButton::isDisabled));
    }

    /** Verifies invalid text in the editable date field cannot silently submit the previous date. */
    @Test
    void invalidDateTextDisablesDialogConfirmation() throws Exception {
        onFxThread(() -> {
            DateTimePickerDialog dialog = new DateTimePickerDialog(null, UTC,
                    DateTimePicker.HourFormat.TWENTY_FOUR_HOUR, Date.from(Instant.EPOCH));
            dialog.getDialogPane().applyCss();
            dialog.getPicker().getDatePicker().getEditor().setText("not a date");
            assertNull(dialog.getPicker().getValue());
            assertTrue(dialog.getDialogPane().lookupButton(dialog.getConfirmButtonType()).isDisabled());
            return null;
        });
    }

    /** Verifies valid uncommitted text, cleared text, and programmatic restoration. */
    @Test
    void parsesEditedDateAndRestoresSelectionWhenSetProgrammatically() throws Exception {
        onFxThread(() -> {
            DateTimePicker picker = new DateTimePicker(UTC, null, Date.from(Instant.EPOCH));
            String editedDate = picker.getDatePicker().getConverter().toString(LocalDate.of(2024, 2, 29));
            picker.getDatePicker().getEditor().setText(editedDate);
            assertEquals(Date.from(Instant.parse("2024-02-29T00:00:00Z")), picker.getValue());

            picker.getDatePicker().getEditor().clear();
            assertNull(picker.getValue());
            picker.setValue(Date.from(Instant.parse("1970-01-01T00:00:00.999Z")));
            assertEquals(Date.from(Instant.EPOCH), picker.getValue());
            assertEquals(picker.getDatePicker().getConverter().toString(LocalDate.of(1970, 1, 1)),
                    picker.getDatePicker().getEditor().getText());
            return null;
        });
    }

    /** Verifies a time-zone selection changes the instant without changing the displayed local time. */
    @Test
    void changingTimeZoneReinterpretsTheDisplayedLocalTime() throws Exception {
        onFxThread(() -> {
            DateTimePicker picker = new DateTimePicker(null, null, Date.from(Instant.EPOCH));
            picker.getTimeZoneSelector().setValue(UTC);
            picker.setValue(Date.from(Instant.parse("2024-01-01T10:11:12Z")));
            picker.getTimeZoneSelector().setValue(TOKYO);
            assertEquals(Date.from(Instant.parse("2024-01-01T01:11:12Z")), picker.getValue());
            assertEquals(10, picker.getHourSpinner().getValue());
            return null;
        });
    }

    /** Verifies the visible modal dialog accepts and cancels through its actual buttons. */
    @Test
    void actualDialogButtonsAcceptAndCancel() throws Exception {
        onFxThread(() -> {
            Date selected = Date.from(Instant.parse("2024-01-02T03:04:05Z"));
            DateTimePickerDialog accept = new DateTimePickerDialog(null, UTC,
                    DateTimePicker.HourFormat.TWENTY_FOUR_HOUR, selected);
            Platform.runLater(() -> ((Button) accept.getDialogPane().lookupButton(accept.getConfirmButtonType())).fire());
            assertEquals(Optional.of(selected), accept.showAndWait());

            DateTimePickerDialog cancel = new DateTimePickerDialog(null);
            Platform.runLater(() -> ((Button) cancel.getDialogPane().lookupButton(ButtonType.CANCEL)).fire());
            assertTrue(cancel.showAndWait().isEmpty());
            return null;
        });
    }

    /** Verifies AM/PM controls are adjacent to the format controls and removed from layout in 24-hour mode. */
    @Test
    void positionsPeriodButtonsAfterFormatAndRemovesThemFromLayout() throws Exception {
        onFxThread(() -> {
            DateTimePicker picker = new DateTimePicker(UTC, null, Date.from(Instant.EPOCH));
            HBox formatRow = (HBox) picker.getTwelveHourButton().getParent();
            HBox periodRow = (HBox) picker.getAmButton().getParent();
            assertSame(formatRow, periodRow.getParent());
            assertTrue(formatRow.getChildren().indexOf(periodRow)
                    > formatRow.getChildren().indexOf(picker.getTwentyFourHourButton()));
            assertFalse(periodRow.isVisible());
            assertFalse(periodRow.isManaged());
            picker.getTwelveHourButton().fire();
            assertTrue(periodRow.isVisible());
            assertTrue(periodRow.isManaged());
            picker.getTwentyFourHourButton().fire();
            assertFalse(periodRow.isVisible());
            assertFalse(periodRow.isManaged());
            return null;
        });
    }

    /** Verifies incomplete selections and dates beyond the range of Date are rejected safely. */
    @Test
    void rejectsMissingPeriodAndUnrepresentableDate() throws Exception {
        onFxThread(() -> {
            DateTimePicker picker = new DateTimePicker(UTC, DateTimePicker.HourFormat.TWELVE_HOUR,
                    Date.from(Instant.EPOCH));
            picker.getAmButton().getToggleGroup().selectToggle(null);
            assertNull(picker.getValue());
            picker.getPmButton().setSelected(true);
            assertNotNull(picker.getValue());
            picker.getDatePicker().setValue(LocalDate.MAX);
            assertNull(picker.getValue());
            return null;
        });
    }

    /** Verifies the returned Date is independent and setting a date requires a selected time zone. */
    @Test
    void protectsReturnedDateAndRequiresZoneForSetValue() throws Exception {
        onFxThread(() -> {
            DateTimePicker picker = new DateTimePicker(UTC, null, Date.from(Instant.EPOCH));
            Date result = picker.getValue();
            result.setTime(5_000);
            assertEquals(Date.from(Instant.EPOCH), picker.getValue());
            picker.getTimeZoneSelector().setValue(null);
            assertThrows(IllegalStateException.class, () -> picker.setValue(Date.from(Instant.EPOCH)));
            assertNull(picker.getValue());
            return null;
        });
    }

    /** Runs an action on the JavaFX application thread and waits for its result. */
    private static <T> T onFxThread(Callable<T> callable) throws Exception {
        if (Platform.isFxApplicationThread()) {
            return callable.call();
        }
        FutureTask<T> task = new FutureTask<>(callable);
        Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }
}