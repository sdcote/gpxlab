package coyote.commons.javafx;

import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/** A JavaFX control for choosing a date and local time in a selected time zone. */
public class DateTimePicker extends VBox {
    /** Defines the hour display used by the time controls. */
    public enum HourFormat {
        /** Displays hours from 0 through 23. */
        TWENTY_FOUR_HOUR,
        /** Displays hours from 1 through 12 and requires an AM/PM selection. */
        TWELVE_HOUR
    }

    private final DatePicker datePicker = new DatePicker();
    private final Spinner<Integer> hourSpinner = new Spinner<>();
    private final Spinner<Integer> minuteSpinner = new Spinner<>();
    private final Spinner<Integer> secondSpinner = new Spinner<>();
    private final ComboBox<ZoneId> timeZoneSelector = new ComboBox<>();
    private final ToggleButton twelveHourButton = new ToggleButton("12-hour");
    private final ToggleButton twentyFourHourButton = new ToggleButton("24-hour");
    private final ToggleButton amButton = new ToggleButton("AM");
    private final ToggleButton pmButton = new ToggleButton("PM");
    private final Button clearButton = new Button("Clear");
    private final ReadOnlyObjectWrapper<Date> value = new ReadOnlyObjectWrapper<>();
    private final SpinnerValueFactory.IntegerSpinnerValueFactory hourFactory;
    private final SpinnerValueFactory.IntegerSpinnerValueFactory minuteFactory;
    private final SpinnerValueFactory.IntegerSpinnerValueFactory secondFactory;
    private final HBox timeZoneRow = new HBox(6);
    private final HBox periodRow = new HBox(4, amButton, pmButton);
    private final HBox formatRow = new HBox(5);
    private final HBox optionsRow = new HBox(8);
    private final ToggleGroup formatGroup = new ToggleGroup();
    private final ToggleGroup periodGroup = new ToggleGroup();
    private final boolean fixedTimeZone;
    private final boolean fixedHourFormat;
    private HourFormat hourFormat = HourFormat.TWENTY_FOUR_HOUR;
    private boolean updating;

    /** Creates a picker using the system time zone, 24-hour format, and the current date and time. */
    public DateTimePicker() {
        this(null, null, null);
    }

    /** Creates a picker with optional fixed settings and an initial value.
     *
     * @param timeZone fixed time zone, or null to display a time-zone selector
     * @param hourFormat fixed hour format, or null to display hour-format selectors
     * @param initialValue initial date-time, or null to use the current time
     */
    public DateTimePicker(ZoneId timeZone, HourFormat hourFormat, Date initialValue) {
        super(6);
        fixedTimeZone = timeZone != null;
        fixedHourFormat = hourFormat != null;
        getStyleClass().add("date-time-picker");
        setAlignment(Pos.CENTER_LEFT);

        datePicker.getStyleClass().add("date-time-picker-date");
        hourFactory = new SpinnerValueFactory.IntegerSpinnerValueFactory(0, 23, 0);
        minuteFactory = new SpinnerValueFactory.IntegerSpinnerValueFactory(0, 59, 0);
        secondFactory = new SpinnerValueFactory.IntegerSpinnerValueFactory(0, 59, 0);
        configureSpinner(hourSpinner, hourFactory);
        configureSpinner(minuteSpinner, minuteFactory);
        configureSpinner(secondSpinner, secondFactory);
        hourSpinner.getStyleClass().add("date-time-picker-time");
        minuteSpinner.getStyleClass().add("date-time-picker-time");
        secondSpinner.getStyleClass().add("date-time-picker-time");

        twelveHourButton.setToggleGroup(formatGroup);
        twentyFourHourButton.setToggleGroup(formatGroup);
        amButton.setToggleGroup(periodGroup);
        pmButton.setToggleGroup(periodGroup);
        formatRow.getChildren().addAll(twelveHourButton, twentyFourHourButton, periodRow);
        timeZoneRow.getChildren().addAll(new Label("Time zone"), timeZoneSelector);
        HBox timeRow = new HBox(3, hourSpinner, new Label(":"), minuteSpinner, new Label(":"), secondSpinner);
        HBox dateTimeRow = new HBox(8, datePicker, timeRow, clearButton);
        optionsRow.getChildren().addAll(timeZoneRow, formatRow);
        getChildren().addAll(dateTimeRow, optionsRow);
        clearButton.setTooltip(new Tooltip("Clear date and time"));

        initializeTimeZones(timeZone);
        initializeHourFormat(hourFormat);
        installListeners();
        updateOptionVisibility();
        setValue(initialValue == null ? new Date() : initialValue);
    }

    /** Returns the selected date, or null when no valid date is selected.
     *
     * @return the selected date
     */
    public LocalDate getDate() {
        return selectedDate();
    }

    /** Returns the current time zone selection.
     *
     * @return selected time zone, or null when no zone is selected
     */
    public ZoneId getTimeZone() {
        return timeZoneSelector.getValue();
    }

    /** Changes the time zone without changing the displayed local date or time.
     *
     * @param timeZone time zone to select, or null to clear the selection
     */
    public void setTimeZone(ZoneId timeZone) {
        if (timeZone != null && !timeZoneSelector.getItems().contains(timeZone)) {
            timeZoneSelector.getItems().add(timeZone);
            timeZoneSelector.getItems().sort((first, second) -> first.getId().compareTo(second.getId()));
        }
        timeZoneSelector.setValue(timeZone);
    }

    /** Returns the currently selected hour display format.
     *
     * @return selected hour format
     */
    public HourFormat getHourFormat() {
        return hourFormat;
    }

    /** Changes the hour display format while preserving the displayed local time.
     *
     * @param format hour format to select
     */
    public void setHourFormat(HourFormat format) {
        Objects.requireNonNull(format, "format");
        if (format == hourFormat) return;
        int localHour = localHourFromControls();
        updating = true;
        try {
            hourFormat = format;
            applyHourFormat(localHour);
        } finally {
            updating = false;
        }
        updateOptionVisibility();
        updateValue();
    }

    /** Returns the time-zone selector.
     *
     * @return time-zone combo box
     */
    public ComboBox<ZoneId> getTimeZoneSelector() {
        return timeZoneSelector;
    }

    /** Returns the button that selects the 12-hour format.
     *
     * @return 12-hour format toggle
     */
    public ToggleButton getTwelveHourButton() {
        return twelveHourButton;
    }

    /** Returns the button that selects the 24-hour format.
     *
     * @return 24-hour format toggle
     */
    public ToggleButton getTwentyFourHourButton() {
        return twentyFourHourButton;
    }

    /** Returns the AM selection toggle.
     *
     * @return AM toggle
     */
    public ToggleButton getAmButton() {
        return amButton;
    }

    /** Returns the PM selection toggle.
     *
     * @return PM toggle
     */
    public ToggleButton getPmButton() {
        return pmButton;
    }

    /** Returns the hour spinner.
     *
     * @return hour spinner
     */
    public Spinner<Integer> getHourSpinner() {
        return hourSpinner;
    }

    /** Returns the minute spinner.
     *
     * @return minute spinner
     */
    public Spinner<Integer> getMinuteSpinner() {
        return minuteSpinner;
    }

    /** Returns the second spinner.
     *
     * @return second spinner
     */
    public Spinner<Integer> getSecondSpinner() {
        return secondSpinner;
    }

    /** Returns the calendar control.
     *
     * @return date picker
     */
    public DatePicker getDatePicker() {
        return datePicker;
    }

    /** Returns the button that clears the date selection.
     *
     * @return clear button
     */
    public Button getClearButton() {
        return clearButton;
    }

    /** Returns the selected instant, or null when the displayed date-time is invalid.
     *
     * @return a copy of the selected date, or null
     */
    public Date getValue() {
        updateValue();
        Date selected = value.get();
        return selected == null ? null : new Date(selected.getTime());
    }

    /** Sets the instant displayed in the currently selected time zone.
     *
     * @param selected instant to display, or null to clear the date
     * @throws IllegalStateException if the time zone is not selected for a non-null instant
     */
    public void setValue(Date selected) {
        ZoneId zone = getTimeZone();
        if (selected != null && zone == null) {
            throw new IllegalStateException("Select a time zone before setting a date and time");
        }
        updating = true;
        try {
            if (selected == null) {
                datePicker.setValue(null);
                hourFactory.setValue(hourFormat == HourFormat.TWELVE_HOUR ? 12 : 0);
                minuteFactory.setValue(0);
                secondFactory.setValue(0);
                amButton.setSelected(true);
            } else {
                ZonedDateTime dateTime = selected.toInstant().atZone(zone);
                datePicker.setValue(dateTime.toLocalDate());
                datePicker.getEditor().setText(datePicker.getConverter().toString(dateTime.toLocalDate()));
                applyLocalTime(dateTime.getHour(), dateTime.getMinute(), dateTime.getSecond());
            }
        } finally {
            updating = false;
        }
        updateValue();
    }

    /** Exposes the selected-value property for binding and change observation.
     *
     * @return read-only selected-value property
     */
    public ReadOnlyObjectProperty<Date> valueProperty() {
        return value.getReadOnlyProperty();
    }

    /** Configures a spinner with a numeric value factory and a compact two-digit editor.
     *
     * @param spinner spinner control to configure
     * @param factory numeric value factory used by the control
     */
    private static void configureSpinner(Spinner<Integer> spinner,
                                         SpinnerValueFactory.IntegerSpinnerValueFactory factory) {
        spinner.setValueFactory(factory);
        spinner.setEditable(true);
        spinner.setPrefWidth(66);
        factory.setConverter(new javafx.util.StringConverter<>() {
            /** Converts a spinner value to a two-digit display string. */
            @Override
            public String toString(Integer value) {
                return value == null ? "" : String.format(java.util.Locale.ROOT, "%02d", value);
            }

            /** Parses a user-entered spinner value. */
            @Override
            public Integer fromString(String value) {
                return Integer.valueOf(value.trim());
            }
        });
    }

    /** Loads available time zones and applies the fixed or system-default selection.
     *
     * @param requestedZone fixed time zone, or null to use the system default
     */
    private void initializeTimeZones(ZoneId requestedZone) {
        Set<String> zoneIds = new TreeSet<>(ZoneId.getAvailableZoneIds());
        List<ZoneId> zones = new ArrayList<>(zoneIds.size());
        for (String id : zoneIds) zones.add(ZoneId.of(id));
        timeZoneSelector.getItems().setAll(zones);
        ZoneId zone = requestedZone == null ? ZoneId.systemDefault() : requestedZone;
        if (!timeZoneSelector.getItems().contains(zone)) timeZoneSelector.getItems().add(zone);
        timeZoneSelector.getItems().sort((first, second) -> first.getId().compareTo(second.getId()));
        timeZoneSelector.setValue(zone);
        timeZoneRow.setVisible(!fixedTimeZone);
        timeZoneRow.setManaged(!fixedTimeZone);
    }

    /** Initializes the hour-format toggles and corresponding spinner range.
     *
     * @param requestedFormat fixed format, or null to use the 24-hour default
     */
    private void initializeHourFormat(HourFormat requestedFormat) {
        HourFormat format = requestedFormat == null ? HourFormat.TWENTY_FOUR_HOUR : requestedFormat;
        hourFormat = format;
        twelveHourButton.setSelected(format == HourFormat.TWELVE_HOUR);
        twentyFourHourButton.setSelected(format == HourFormat.TWENTY_FOUR_HOUR);
        hourFactory.setMin(format == HourFormat.TWELVE_HOUR ? 1 : 0);
        hourFactory.setMax(format == HourFormat.TWELVE_HOUR ? 12 : 23);
        hourFactory.setValue(format == HourFormat.TWELVE_HOUR ? 12 : 0);
        amButton.setSelected(true);
        updateOptionVisibility();
    }

    /** Installs listeners that keep the selected-value property synchronized with the controls. */
    private void installListeners() {
        datePicker.valueProperty().addListener((observable, oldValue, newValue) -> {
            datePicker.getEditor().setText(newValue == null ? "" : datePicker.getConverter().toString(newValue));
            updateValue();
        });
        datePicker.getEditor().textProperty().addListener((observable, oldValue, newValue) -> updateValue());
        hourFactory.valueProperty().addListener((observable, oldValue, newValue) -> updateValue());
        minuteFactory.valueProperty().addListener((observable, oldValue, newValue) -> updateValue());
        secondFactory.valueProperty().addListener((observable, oldValue, newValue) -> updateValue());
        timeZoneSelector.valueProperty().addListener((observable, oldValue, newValue) -> updateValue());
        twelveHourButton.selectedProperty().addListener((observable, oldValue, selected) -> {
            if (selected) setHourFormat(HourFormat.TWELVE_HOUR);
        });
        twentyFourHourButton.selectedProperty().addListener((observable, oldValue, selected) -> {
            if (selected) setHourFormat(HourFormat.TWENTY_FOUR_HOUR);
        });
        amButton.selectedProperty().addListener((observable, oldValue, selected) -> updateValue());
        pmButton.selectedProperty().addListener((observable, oldValue, selected) -> updateValue());
        clearButton.setTooltip(new Tooltip("Clear date and time"));
        clearButton.setOnAction(event -> setValue(null));
    }

    /** Parses the text currently displayed in the editable date picker.
     *
     * @return the parsed date, or null when the editor text is blank or invalid
     */
    private LocalDate selectedDate() {
        String text = datePicker.getEditor().getText();
        if (text == null || text.isBlank()) return null;
        try {
            return datePicker.getConverter().fromString(text);
        } catch (DateTimeException | IllegalArgumentException exception) {
            return null;
        }
    }

    /** Converts the spinner values to a 24-hour clock hour, or -1 for an invalid period.
     *
     * @return 24-hour clock value, or -1 when the hour or period is invalid
     */
    private int localHourFromControls() {
        Integer hour = hourFactory.getValue();
        if (hour == null) return -1;
        if (hourFormat == HourFormat.TWENTY_FOUR_HOUR) return hour;
        if (!amButton.isSelected() && !pmButton.isSelected()) return -1;
        return hour % 12 + (pmButton.isSelected() ? 12 : 0);
    }

    /** Applies a local hour to the spinners and AM/PM selection in the active display format.
     *
     * @param hour hour from 0 through 23
     * @param minute minute from 0 through 59
     * @param second second from 0 through 59
     */
    private void applyLocalTime(int hour, int minute, int second) {
        if (hourFormat == HourFormat.TWELVE_HOUR) {
            hourFactory.setValue(hour % 12 == 0 ? 12 : hour % 12);
            amButton.setSelected(hour < 12);
            pmButton.setSelected(hour >= 12);
        } else {
            hourFactory.setValue(hour);
        }
        minuteFactory.setValue(minute);
        secondFactory.setValue(second);
    }

    /** Updates the displayed hour range and AM/PM controls for a selected format.
     *
     * @param hour current local hour, or -1 when the period is invalid
     */
    private void applyHourFormat(int hour) {
        if (hourFormat == HourFormat.TWELVE_HOUR) {
            hourFactory.setMin(1);
            hourFactory.setMax(12);
            hourFactory.setValue(hour < 0 || hour % 12 == 0 ? 12 : hour % 12);
            if (hour >= 0) {
                amButton.setSelected(hour < 12);
                pmButton.setSelected(hour >= 12);
            } else {
                periodGroup.selectToggle(null);
            }
        } else {
            hourFactory.setMin(0);
            hourFactory.setMax(23);
            hourFactory.setValue(hour < 0 ? 0 : hour);
        }
    }

    /** Updates visibility and layout management for optional zone, format, and period controls. */
    private void updateOptionVisibility() {
        boolean twelveHour = hourFormat == HourFormat.TWELVE_HOUR;
        boolean showFormat = !fixedHourFormat;
        timeZoneRow.setVisible(!fixedTimeZone);
        timeZoneRow.setManaged(!fixedTimeZone);
        twelveHourButton.setVisible(showFormat);
        twelveHourButton.setManaged(showFormat);
        twentyFourHourButton.setVisible(showFormat);
        twentyFourHourButton.setManaged(showFormat);
        periodRow.setVisible(twelveHour);
        periodRow.setManaged(twelveHour);
        boolean showOptions = !fixedTimeZone || showFormat || twelveHour;
        optionsRow.setVisible(showOptions);
        optionsRow.setManaged(showOptions);
    }

    /** Recalculates and publishes the selected instant unless a grouped update is in progress. */
    private void updateValue() {
        if (updating) return;
        Date selected = calculateValue();
        value.set(selected == null ? null : new Date(selected.getTime()));
    }

    /** Calculates a valid instant from the date, time, and zone controls.
     *
     * @return selected instant, or null when the controls do not form a valid local date-time
     */
    private Date calculateValue() {
        LocalDate date = selectedDate();
        ZoneId zone = getTimeZone();
        Integer minute = minuteFactory.getValue();
        Integer second = secondFactory.getValue();
        int hour = localHourFromControls();
        if (date == null || zone == null || hour < 0 || minute == null || second == null) return null;
        try {
            LocalDateTime local = date.atTime(hour, minute, second);
            List<ZoneOffset> offsets = zone.getRules().getValidOffsets(local);
            if (offsets.isEmpty()) return null;
            Instant instant = local.toInstant(offsets.getFirst()).truncatedTo(ChronoUnit.SECONDS);
            return Date.from(instant);
        } catch (DateTimeException | ArithmeticException | IllegalArgumentException exception) {
            return null;
        }
    }
}