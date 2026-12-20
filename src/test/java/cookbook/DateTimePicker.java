package cookbook;

import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

import java.io.PrintStream;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Objects;

/** Demonstrates the reusable Commons JavaFX date-time picker with optional and fixed settings. */
public final class DateTimePicker {
    private static final String WINDOW_TITLE = "Date-Time Picker Cookbook";
    private static final String DEFAULT_TITLE = "Default settings";
    private static final String UTC_TITLE = "Fixed UTC time zone";
    private static final String TWELVE_HOUR_TITLE = "Fixed 12-hour format";
    private static final String FIXED_TITLE = "Fixed UTC and 24-hour format";
    private static final String NO_SELECTION = "No valid date/time selected.";
    private static final Date SAMPLE_DATE = Date.from(Instant.parse("2025-01-15T13:45:30Z"));

    /** Prevents instances of the Java launcher class. */
    private DateTimePicker() {
    }

    /** Launches the JavaFX cookbook application.
     *
     * @param arguments JavaFX launcher arguments
     */
    public static void main(String[] arguments) {
        Application.launch(DemoApplication.class, arguments);
    }

    /** JavaFX application containing the cookbook demonstration UI. */
    public static final class DemoApplication extends Application {
        private final PrintStream console;

        /** Creates the cookbook application using the standard console output. */
        public DemoApplication() {
            this(System.out);
        }

        /** Creates the cookbook application with an output stream, primarily useful for testing.
         *
         * @param console stream to receive printed date values
         */
        DemoApplication(PrintStream console) {
            this.console = Objects.requireNonNull(console, "console");
        }

        /** Builds and displays the example tabs.
         *
         * @param stage JavaFX stage supplied by the application launcher
         */
        @Override
        public void start(Stage stage) {
            TabPane examples = new TabPane(
                    createExampleTab(DEFAULT_TITLE,
                            "new DateTimePicker() uses the system time zone and 24-hour format by default; both choices are available.",
                            new coyote.commons.javafx.DateTimePicker(), "print-default"),
                    createExampleTab(UTC_TITLE,
                            "A fixed UTC zone hides the time-zone selector; a null hour format leaves the format chooser available.",
                            new coyote.commons.javafx.DateTimePicker(ZoneOffset.UTC, null, SAMPLE_DATE), "print-utc"),
                    createExampleTab(TWELVE_HOUR_TITLE,
                            "A fixed 12-hour format hides the format chooser and shows AM/PM; a null zone prompts for a time zone.",
                            new coyote.commons.javafx.DateTimePicker(null,
                                    coyote.commons.javafx.DateTimePicker.HourFormat.TWELVE_HOUR, SAMPLE_DATE),
                            "print-twelve-hour"),
                    createExampleTab(FIXED_TITLE,
                            "Supplying both settings hides their selectors; the final argument initializes the displayed date and time.",
                            new coyote.commons.javafx.DateTimePicker(ZoneOffset.UTC,
                                    coyote.commons.javafx.DateTimePicker.HourFormat.TWENTY_FOUR_HOUR, SAMPLE_DATE),
                            "print-fixed"));
            stage.setTitle(WINDOW_TITLE);
            stage.setScene(new Scene(examples, 900, 270));
            stage.show();
        }

    /** Creates a tab containing its description, picker, and console-output action.
     *
     * @param title tab title and console label
     * @param description explanation of the constructor arguments
     * @param picker configured Commons date-time picker
     * @param buttonId stable identifier for the print action
     * @return configured example tab
     */
        private Tab createExampleTab(String title, String description,
                                     coyote.commons.javafx.DateTimePicker picker, String buttonId) {
            Button printButton = new Button("Print Date to Console");
            printButton.setId(buttonId);
            printButton.setOnAction(event -> printSelection(title, picker));
            VBox content = new VBox(12, new javafx.scene.control.Label(description), picker, printButton);
            content.setPadding(new Insets(16));
            return new Tab(title, content);
        }

    /** Prints the selected Java date, or an explanatory message for an empty or invalid selection.
     *
     * @param title label identifying the example
     * @param picker picker providing the current selection
     */
        private void printSelection(String title, coyote.commons.javafx.DateTimePicker picker) {
            Date selected = picker.getValue();
            console.println(title + ": " + (selected == null ? NO_SELECTION : selected));
        }
    }
}
