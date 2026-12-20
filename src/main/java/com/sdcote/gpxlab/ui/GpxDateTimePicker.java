package com.sdcote.gpxlab.ui;

import coyote.commons.javafx.DateTimePicker;
import javafx.geometry.Pos;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Spinner;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** A GPX date-time picker that preserves source values and fractional precision. */
final class GpxDateTimePicker extends HBox {
    private static final String INPUT_STYLE = "-fx-control-inner-background: #202020; -fx-text-fill: #ffffff;";
    private static final DateTimeFormatter GPX_TIME_FORMAT = new DateTimeFormatterBuilder()
            .appendPattern("HH:mm:ss")
            .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
            .toFormatter(Locale.ROOT);

    private final DateTimePicker picker;
    private final ZoneId localTimeZone;
    private Runnable valueChanged = () -> { };
    private String offset = "Z";
    private String originalValue = "";
    private String originalTimeText = "";
    private LocalDateTime originalDateTime;
    private LocalDateTime localOriginalDateTime;
    private ZoneOffset localOriginalOffset;
    private boolean updating;
    private boolean changedByUser;

    /** Creates the GPX date-time editor and applies the editor's dark input style. */
    GpxDateTimePicker() {
        this(null);
    }

    /** Creates the GPX date-time editor, optionally displaying values in a local time zone.
     *
     * @param localTimeZone local display zone, or null to retain the source timestamp's offset
     */
    GpxDateTimePicker(ZoneId localTimeZone) {
        super(6);
        this.localTimeZone = localTimeZone;
        ZoneId pickerZone = localTimeZone == null ? ZoneOffset.UTC : localTimeZone;
        picker = new DateTimePicker(pickerZone, DateTimePicker.HourFormat.TWENTY_FOUR_HOUR,
                Date.from(Instant.EPOCH));
        setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(picker, Priority.ALWAYS);
        getChildren().add(picker);
        picker.getDatePicker().setStyle(INPUT_STYLE);
        if (localTimeZone != null) picker.getDatePicker().setPrefWidth(130);
        picker.getHourSpinner().setStyle(INPUT_STYLE);
        picker.getMinuteSpinner().setStyle(INPUT_STYLE);
        picker.getSecondSpinner().setStyle(INPUT_STYLE);
        picker.valueProperty().addListener((observable, oldValue, newValue) -> publishValue());
        picker.getClearButton().addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            if (updating) return;
            changedByUser = true;
            if (getValue() != null) valueChanged.run();
        });
    }

    /** Sets the displayed controls from an ISO-8601 GPX timestamp or blank value.
     *
     * @param value timestamp text, or blank
     */
    void setValue(String value) {
        originalValue = value == null ? "" : value;
        originalDateTime = parseDateTime(originalValue);
        localOriginalDateTime = null;
        localOriginalOffset = null;
        changedByUser = false;
        updating = true;
        try {
            if (value == null || value.isBlank()) {
                offset = "Z";
                originalDateTime = null;
                originalTimeText = "";
                picker.setValue(null);
                return;
            }
            try {
                OffsetDateTime dateTime = OffsetDateTime.parse(value);
                String sourceTime = value.substring(value.indexOf('T') + 1);
                originalTimeText = timeText(sourceTime);
                offset = sourceTime.substring(originalTimeText.length());
                showSourceDateTime(dateTime.toInstant(), dateTime.toLocalDateTime(), dateTime.getOffset());
                return;
            } catch (DateTimeParseException ignored) { }
            try {
                LocalDateTime dateTime = LocalDateTime.parse(value);
                offset = "";
                originalTimeText = value.substring(value.indexOf('T') + 1);
                showSourceDateTime(dateTime.toInstant(ZoneOffset.UTC), dateTime, ZoneOffset.UTC);
                return;
            } catch (DateTimeParseException ignored) { }
            setPartialValue(value);
        } finally {
            updating = false;
        }
    }

    /** Returns the current GPX timestamp, an empty string, or null for malformed or incomplete input.
     *
     * @return valid GPX date-time text, blank when cleared, or null for invalid input
     */
    String getValue() {
        boolean noDateText = picker.getDatePicker().getEditor().getText().isBlank();
        if (noDateText) {
            if (changedByUser || originalValue.isBlank()) return "";
            return null;
        }
        if (originalDateTime == null && !originalValue.isBlank() && !changedByUser) return null;
        Date selected = picker.getValue();
        if (selected == null) return null;
        ZoneId zone = picker.getTimeZone();
        if (zone == null) return null;
        if (localTimeZone != null) return localTimeValue(selected);
        LocalDateTime dateTime = selected.toInstant().atZone(zone).toLocalDateTime();
        if (originalDateTime != null && dateTime.toLocalDate().equals(originalDateTime.toLocalDate())
                && dateTime.toLocalTime().truncatedTo(ChronoUnit.SECONDS)
                .equals(originalDateTime.toLocalTime().truncatedTo(ChronoUnit.SECONDS))) {
            return originalValue;
        }
        String time = originalDateTime != null && dateTime.toLocalTime().truncatedTo(ChronoUnit.SECONDS)
                .equals(originalDateTime.toLocalTime().truncatedTo(ChronoUnit.SECONDS))
                ? originalTimeText : GPX_TIME_FORMAT.format(dateTime.toLocalTime());
        return dateTime.toLocalDate() + "T" + time + offset;
    }

    /** Returns the embedded Commons date-time component.
     *
     * @return the reusable date-time picker
     */
    DateTimePicker getDateTimePicker() {
        return picker;
    }

    /** Returns the embedded calendar picker.
     *
     * @return the JavaFX date picker
     */
    DatePicker getDatePicker() {
        return picker.getDatePicker();
    }

    /** Returns the embedded hour control.
     *
     * @return hour spinner
     */
    Spinner<Integer> getHourSpinner() {
        return picker.getHourSpinner();
    }

    /** Returns the embedded minute control.
     *
     * @return minute spinner
     */
    Spinner<Integer> getMinuteSpinner() {
        return picker.getMinuteSpinner();
    }

    /** Returns the embedded second control.
     *
     * @return second spinner
     */
    Spinner<Integer> getSecondSpinner() {
        return picker.getSecondSpinner();
    }

    /** Returns the embedded clear action.
     *
     * @return clear button
     */
    javafx.scene.control.Button getClearButton() {
        return picker.getClearButton();
    }

    /** Registers the callback invoked whenever the controls contain a complete new timestamp.
     *
     * @param listener callback, or null to clear the callback
     */
    void setOnValueChanged(Runnable listener) {
        valueChanged = listener == null ? () -> { } : listener;
    }

    /** Parses the original GPX date-time when valid, retaining no assumptions about its offset.
     *
     * @param value source date-time text
     * @return parsed local date-time, or null when it is malformed
     */
    private static LocalDateTime parseDateTime(String value) {
        try {
            return OffsetDateTime.parse(value).toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            try {
                return LocalDateTime.parse(value);
            } catch (DateTimeParseException ignoredAgain) {
                return null;
            }
        }
    }

    /** Sets the visible controls for a date-time in its associated offset.
     *
     * @param dateTime local date-time to display
     * @param zone offset or zone associated with the source value
     */
    private void showDateTime(LocalDateTime dateTime, ZoneId zone) {
        picker.setTimeZone(zone);
        picker.setValue(Date.from(dateTime.atZone(zone).toInstant()));
    }

    /** Displays a parsed timestamp in the configured local zone or preserves its source zone.
     *
     * @param instant absolute instant represented by the source value
     * @param sourceDateTime source local date-time
     * @param sourceZone source zone or offset
     */
    private void showSourceDateTime(Instant instant, LocalDateTime sourceDateTime, ZoneId sourceZone) {
        if (localTimeZone == null) {
            showDateTime(sourceDateTime, sourceZone);
            return;
        }
        var localDateTime = instant.atZone(localTimeZone);
        localOriginalDateTime = localDateTime.toLocalDateTime();
        localOriginalOffset = localDateTime.getOffset();
        showDateTime(localOriginalDateTime, localTimeZone);
    }

    /** Formats a local-time edit as UTC while retaining the original value when unchanged.
     *
     * @param selected selected instant from the date-time picker
     * @return valid GPX UTC timestamp, or null when the local time is invalid
     */
    private String localTimeValue(Date selected) {
        Instant instant = selected.toInstant();
        LocalDateTime localDateTime = instant.atZone(localTimeZone).toLocalDateTime();
        if (localOriginalDateTime != null && sameWholeSecond(localDateTime, localOriginalDateTime)) {
            return originalValue;
        }
        List<ZoneOffset> validOffsets = localTimeZone.getRules().getValidOffsets(localDateTime);
        if (validOffsets.isEmpty()) return null;
        ZoneOffset outputOffset = localOriginalOffset != null && validOffsets.contains(localOriginalOffset)
                ? localOriginalOffset : validOffsets.getFirst();
        instant = localDateTime.toInstant(outputOffset);
        LocalDateTime utcDateTime = instant.atOffset(ZoneOffset.UTC).toLocalDateTime();
        String time = GPX_TIME_FORMAT.format(utcDateTime.toLocalTime());
        if (localOriginalDateTime != null
                && localDateTime.toLocalTime().truncatedTo(ChronoUnit.SECONDS)
                .equals(localOriginalDateTime.toLocalTime().truncatedTo(ChronoUnit.SECONDS))) {
            time += fractionSuffix(originalTimeText);
        }
        return utcDateTime.toLocalDate() + "T" + time + "Z";
    }

    /** Compares local values at the precision supported by the editor controls.
     *
     * @param first first local date-time
     * @param second second local date-time
     * @return whether the values match through whole seconds
     */
    private static boolean sameWholeSecond(LocalDateTime first, LocalDateTime second) {
        return first.truncatedTo(ChronoUnit.SECONDS).equals(second.truncatedTo(ChronoUnit.SECONDS));
    }

    /** Returns the original fractional second suffix, when present.
     *
     * @param time original timestamp time component
     * @return fractional second text, or an empty string
     */
    private static String fractionSuffix(String time) {
        int decimal = time.indexOf('.');
        return decimal < 0 ? "" : time.substring(decimal);
    }

    /** Parses any date or time components of a malformed source value for editing.
     *
     * @param value malformed source date-time text
     */
    private void setPartialValue(String value) {
        String[] parts = value.split("T", 2);
        LocalDate date = null;
        LocalTime time = null;
        try {
            date = LocalDate.parse(parts[0]);
        } catch (DateTimeParseException ignored) { }
        if (parts.length > 1) {
            try {
                OffsetTime offsetTime = OffsetTime.parse(parts[1]);
                time = offsetTime.toLocalTime();
                originalTimeText = timeText(parts[1]);
                offset = parts[1].substring(originalTimeText.length());
                picker.setTimeZone(localTimeZone == null ? offsetTime.getOffset() : localTimeZone);
            } catch (DateTimeParseException ignored) {
                try {
                    time = LocalTime.parse(parts[1]);
                    offset = "";
                    originalTimeText = parts[1];
                    picker.setTimeZone(localTimeZone == null ? ZoneOffset.UTC : localTimeZone);
                } catch (DateTimeParseException ignoredAgain) {
                    offset = "";
                    originalTimeText = "";
                    picker.setTimeZone(localTimeZone == null ? ZoneOffset.UTC : localTimeZone);
                }
            }
        } else {
            offset = "";
            originalTimeText = "";
            picker.setTimeZone(localTimeZone == null ? ZoneOffset.UTC : localTimeZone);
        }
        picker.setValue(null);
        if (date != null) picker.getDatePicker().setValue(date);
        if (time != null) {
            picker.getHourSpinner().getValueFactory().setValue(time.getHour());
            picker.getMinuteSpinner().getValueFactory().setValue(time.getMinute());
            picker.getSecondSpinner().getValueFactory().setValue(time.getSecond());
        }
    }

    /** Extracts the ISO time section while retaining its exact fractional precision.
     *
     * @param offsetTime ISO time text with an optional UTC offset
     * @return time portion without its UTC offset
     */
    private static String timeText(String offsetTime) {
        if (offsetTime.endsWith("Z")) return offsetTime.substring(0, offsetTime.length() - 1);
        int positiveOffset = offsetTime.lastIndexOf('+');
        int negativeOffset = offsetTime.lastIndexOf('-');
        int offsetStart = Math.max(positiveOffset, negativeOffset);
        return offsetStart <= 0 ? offsetTime : offsetTime.substring(0, offsetStart);
    }

    /** Marks a user change and publishes it only when the date-time is complete and valid. */
    private void publishValue() {
        if (updating) return;
        changedByUser = true;
        if (getValue() != null) valueChanged.run();
    }
}