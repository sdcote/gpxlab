package com.sdcote.gpxlab;

import coyote.commons.StringUtil;
import coyote.commons.cfg.Config;
import coyote.commons.dataframe.DataField;
import coyote.commons.dataframe.DataFrame;
import coyote.commons.log.Log;
import com.sdcote.gpxlab.ui.PoiCategoryManagerDialog;
import com.sdcote.gpxlab.ui.PoiSymbolManagerDialog;
import com.sdcote.gpxlab.ui.PoiTagManagerDialog;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.apache.batik.transcoder.TranscoderException;
import org.apache.batik.transcoder.TranscoderInput;
import org.apache.batik.transcoder.TranscoderOutput;
import org.apache.batik.transcoder.image.PNGTranscoder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class LauncherApp extends Application {
    static final String LOGGER_TAG = "Logger";
    static final String CATEGORIES_TAG = "categories";
    static final String VAULT_FILE_TAG = "vaultfile";
    static final String ROOT_STYLE = "-fx-background-color: #2b2b2b;";
    static final String LABEL_STYLE = "-fx-text-fill: #ffffff; -fx-font-size: 24px; -fx-font-weight: bold; -fx-font-family: 'Segoe UI', sans-serif;";
    static final String BUTTON_STYLE = "-fx-background-color: #3c3f41; -fx-text-fill: #ffffff; -fx-font-size: 16px; -fx-padding: 15px; -fx-cursor: hand; -fx-background-radius: 5px;";
    static final String BUTTON_HOVER_STYLE = "-fx-background-color: #4c5052; -fx-text-fill: #ffffff; -fx-font-size: 16px; -fx-padding: 15px; -fx-cursor: hand; -fx-background-radius: 5px;";
    static final String MENU_STYLE = "-fx-base: #3c3f41; -fx-background-color: #3c3f41; -fx-border-color: #4c5052; -fx-border-width: 0 0 1px 0; -fx-font-family: 'Segoe UI', sans-serif; -fx-font-size: 13px;";
    private static final String APP_TITLE = "GPXLab";
    private static final String GPX_FUNCTIONS_TAB = "GPX";
    private static final String POI_MANAGEMENT_TAB = "POI";
    private static final String MISC_TAB = "Tags";
    private static final String GPX_FUNCTIONS_TOOLTIP = "Tools for cleaning, simplifying, and converting GPX files.";
    private static final String POI_MANAGEMENT_TOOLTIP = "Tools for adding, importing, searching, cleaning, and managing points of interest.";
    private static final String MISC_TOOLTIP = "Tools for managing POI categories and tags.";
    private static final String SCROLL_PANE_STYLE = "-fx-background: #2b2b2b; -fx-background-color: #2b2b2b;";
    private static final String BADGE_DIRECTORY = "/badges/";
    private static final String DEFAULT_BADGE = "default-badge.svg";
    private static final String DEFAULT_POI_BADGE = "default-poi-badge.svg";
    private static final float SVG_IMAGE_WIDTH = 64;
    private static final double BADGE_DISPLAY_SIZE = 32;
    private static final String DEFAULT_BUTTON_COLOR = "#3c3f41";
    private static final String HOVER_BUTTON_COLOR = "#4c5052";
    private Stage launcherStage;
    private final Map<String, Image> badgeCache = new HashMap<>();
    private final Map<String, List<LauncherCommand>> commandsByTab = new LinkedHashMap<>();
    private final Map<String, String> tabTooltips = new HashMap<>();
    private final List<LauncherCommand> commands = new ArrayList<>();

    /** Creates the launcher and registers its built-in commands under their task categories. */
    public LauncherApp() {
        addCommand(GPX_FUNCTIONS_TAB,
                new LauncherCommand("Sanitize GPX", "Remove selected information from a GPX file.", SanitizeGPX::display));
        addCommand(GPX_FUNCTIONS_TAB,
                new LauncherCommand("GPX Simplifier", "Simplify GPX tracks while preserving their centerline.", SimplifyGPX::display));
        addCommand(GPX_FUNCTIONS_TAB,
                new LauncherCommand("KML to GPX", "Convert KML files to standard GPX 1.1.", KmlToGpxTask::display));
        addCommand(GPX_FUNCTIONS_TAB,
                new LauncherCommand("GPX Editor", "View and edit GPX waypoints, routes, tracks, and metadata.",
                        GpxEditorTask::display));
        addCommand(POI_MANAGEMENT_TAB,
                new LauncherCommand("Add POIs to GPX", "Enrich a GPX file by adding points of interest near tracks.", DEFAULT_POI_BADGE,
                        AddPois::display));
        addCommand(POI_MANAGEMENT_TAB,
                new LauncherCommand("Load Points from GPX", "Import GPX waypoints into the POI repository.", DEFAULT_POI_BADGE,
                        LoadPoints::display));
        addCommand(POI_MANAGEMENT_TAB,
                new LauncherCommand("Dedup Points", "Find and merge duplicate repository points.", DEFAULT_POI_BADGE,
                        DedupPoints::display));
        addCommand(POI_MANAGEMENT_TAB,
                new LauncherCommand("Anonymous Points", "Find and remove unnamed points of interest.", DEFAULT_POI_BADGE,
                        AnonymousPoints::display));
        addCommand(POI_MANAGEMENT_TAB,
                new LauncherCommand("Get Points", "Search and export points from the repository.", DEFAULT_POI_BADGE,
                        GetPoints::display));
        addCommand(POI_MANAGEMENT_TAB,
                new LauncherCommand("Manage Symbols", "Search distinct symbols used by points in the POI repository.",
                        DEFAULT_POI_BADGE, () -> PoiSymbolManagerDialog.show(launcherStage)));
        addCommand(MISC_TAB,
                new LauncherCommand("Manage Categories", "Search, add, rename, and delete POI categories.",
                        () -> PoiCategoryManagerDialog.show(launcherStage)));
        addCommand(MISC_TAB,
                new LauncherCommand("Manage POI Tags", "Search, add, and delete tags in the POI repository.",
                        () -> PoiTagManagerDialog.show(launcherStage)));
        setTabTooltip(GPX_FUNCTIONS_TAB, GPX_FUNCTIONS_TOOLTIP);
        setTabTooltip(POI_MANAGEMENT_TAB, POI_MANAGEMENT_TOOLTIP);
        setTabTooltip(MISC_TAB, MISC_TOOLTIP);
    }

    public static void main(String[] args) {
        launch(args);
    }

    /**
     * Returns an immutable snapshot of the launcher commands.
     *
     * @return configured commands in display order
     */
    List<LauncherCommand> commands() {
        return List.copyOf(commands);
    }

    /**
     * Registers a command on the tab named by {@code tabTitle}, creating that tab at the end of the tab order
     * when it does not already exist.
     *
     * @param tabTitle the non-blank title of the tab that will contain the command
     * @param command the command to add to that tab
     * @throws IllegalArgumentException if the tab title is null or blank, or the command is null
     */
    void addCommand(String tabTitle, LauncherCommand command) {
        if (StringUtil.isBlank(tabTitle)) throw new IllegalArgumentException("Tab title cannot be null or blank");
        if (command == null) throw new IllegalArgumentException("Command cannot be null");
        String normalizedTabTitle = tabTitle.trim();
        commandsByTab.computeIfAbsent(normalizedTabTitle, ignored -> new ArrayList<>()).add(command);
        commands.add(command);
    }

    /**
     * Sets the optional hover description for a launcher tab, or clears it when the description is null or blank.
     * The tab title is trimmed so it matches the title normalization used when commands are registered.
     *
     * @param tabTitle the non-blank title of the tab to describe
     * @param description optional tooltip text; null or blank removes any existing description
     * @throws IllegalArgumentException if the tab title is null or blank
     */
    void setTabTooltip(String tabTitle, String description) {
        if (StringUtil.isBlank(tabTitle)) throw new IllegalArgumentException("Tab title cannot be null or blank");
        String normalizedTabTitle = tabTitle.trim();
        if (StringUtil.isBlank(description)) {
            tabTooltips.remove(normalizedTabTitle);
        } else {
            tabTooltips.put(normalizedTabTitle, description.trim());
        }
    }

    /**
     * Creates the ordered launcher tabs and places each tab's commands in a scrollable button grid.
     *
     * @return a non-closable tab pane containing all registered command categories
     */
    TabPane createTaskTabs() {
        TabPane tabs = new TabPane();
        tabs.getStyleClass().add("launcher-tabs");
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.setStyle(ROOT_STYLE);
        ErrorDialog.applyDarkTabStyles(tabs, null);
        commandsByTab.forEach((tabTitle, tabCommands) -> {
            Tab tab = new Tab(tabTitle);
            tab.setClosable(false);
            String tooltipText = tabTooltips.get(tabTitle);
            if (StringUtil.isNotBlank(tooltipText)) tab.setTooltip(new Tooltip(tooltipText));
            ScrollPane panel = new ScrollPane(createButtonGrid(tabCommands));
            panel.setFitToWidth(true);
            panel.setStyle(SCROLL_PANE_STYLE);
            tab.setContent(panel);
            tabs.getTabs().add(tab);
        });
        return tabs;
    }

    @Override
    public void init() {
        GPXLab.readConfig();
        initLogging(GPXLab.CONFIG);
        openVault(GPXLab.CONFIG);
    }

    static void openVault(Config config) {
        String vaultFile = config.getString(VAULT_FILE_TAG);
        if (StringUtil.isBlank(vaultFile)) {
            vaultFile = GPXLab.DEFAULT_VAULT_FILE;
            config.set(VAULT_FILE_TAG, vaultFile);
        }
        String password = System.getProperty("vault.password");
        if (StringUtil.isBlank(password)) {
            throw new IllegalStateException("The `vault.password` system property is not defined.");
        }
        GPXLab.loadVault(vaultFile, password);
    }

    public static void initLogging(Config config) {
        Log.initDefaultLogging();
        if (config == null) return;
        Object logger = config.get(LOGGER_TAG);
        if (logger == null) logger = config.get("logger");
        if (logger == null) {
            Config section = new Config();
            Config defaults = new Config();
            defaults.setArrayBias(true);
            defaults.add(Log.INFO);
            defaults.add(Log.NOTICE);
            defaults.add(Log.WARN);
            defaults.add(Log.ERROR);
            defaults.add(Log.FATAL);
            section.put(CATEGORIES_TAG, defaults);
            config.put(LOGGER_TAG, section);
            logger = section;
        }
        List<String> categories = extractCategories(logger);
        if (!categories.isEmpty()) {
            Log.stopLoggingAllCategories();
            for (String category : categories) Log.startLogging(category);
        }
    }

    public static List<String> extractCategories(Object logger) {
        List<String> categories = new ArrayList<>();
        if (logger instanceof DataFrame frame) {
            if (frame.isArray() || frame.isArrayBiased()) {
                addFrame(categories, frame);
            } else {
                DataField field = frame.getFieldIgnoreCase(CATEGORIES_TAG);
                if (field == null) field = frame.getFieldIgnoreCase("category");
                if (field != null) addValues(categories, field.getObjectValue());
                for (int i = 0; i < frame.getFieldCount(); i++) {
                    DataField item = frame.getField(i);
                    if (item.getName() == null || item.getName().trim().isEmpty()) {
                        addValues(categories, item.getObjectValue());
                    }
                }
            }
        } else {
            addValues(categories, logger);
        }
        return categories;
    }

    private static void addFrame(List<String> categories, DataFrame frame) {
        for (int i = 0; i < frame.getFieldCount(); i++) {
            addValues(categories, frame.getField(i).getObjectValue());
        }
    }

    private static void addValues(List<String> categories, Object value) {
        if (value instanceof DataFrame frame) {
            addFrame(categories, frame);
        } else if (value instanceof Object[] values) {
            for (Object item : values) addValues(categories, item);
        } else if (value != null && StringUtil.isNotBlank(value.toString())) {
            for (String token : value.toString().split("[,:;|\\s]+")) {
                if (StringUtil.isNotBlank(token)) categories.add(token.trim());
            }
        }
    }

    @Override
    public void start(Stage stage) {
        launcherStage = stage;
        BorderPane root = new BorderPane();
        root.setStyle(ROOT_STYLE);
        root.setTop(createMenuBar());
        VBox content = new VBox(15);
        content.setPadding(new Insets(30));
        content.setAlignment(Pos.TOP_CENTER);
        content.setFillWidth(true);
        Label title = new Label(APP_TITLE);
        title.setStyle(LABEL_STYLE);
        VBox.setMargin(title, new Insets(0, 0, 20, 0));
        TabPane tabs = createTaskTabs();
        VBox.setVgrow(tabs, Priority.ALWAYS);
        content.getChildren().addAll(title, tabs);
        root.setCenter(content);
        stage.setTitle(APP_TITLE);
        stage.setScene(new Scene(root, 600, 700));
        stage.show();
    }

    MenuBar createMenuBar() {
        MenuBar bar = new MenuBar();
        bar.setStyle(MENU_STYLE);
        Menu file = new Menu("File");
        MenuItem settings = new MenuItem("Settings");
        settings.setOnAction(event -> openSettings());
        MenuItem exit = new MenuItem("Exit");
        exit.setOnAction(event -> Platform.exit());
        file.getItems().addAll(settings, new SeparatorMenuItem(), exit);
        bar.getMenus().add(file);
        return bar;
    }

    private void openSettings() {
        ConfigEditor editor = new ConfigEditor(GPXLab.CONFIG);
        editor.setOnApply(LauncherApp::applyConfig);
        Config result = editor.showAndWaitResult();
        if (result != null) applyConfig(result);
    }

    private static void applyConfig(Config config) {
        GPXLab.CONFIG = config;
        initLogging(config);
    }

    GridPane createButtonGrid(List<LauncherCommand> commandList) {
        GridPane grid = new GridPane();
        grid.setHgap(15);
        grid.setVgap(15);
        grid.setAlignment(Pos.TOP_CENTER);
        grid.setMaxWidth(Double.MAX_VALUE);
        for (int i = 0; i < 2; i++) {
            ColumnConstraints column = new ColumnConstraints();
            column.setPercentWidth(50);
            column.setHgrow(Priority.ALWAYS);
            grid.getColumnConstraints().add(column);
        }
        if (commandList != null) {
            for (int i = 0; i < commandList.size(); i++) {
                Button button = createCommandButton(commandList.get(i));
                GridPane.setHgrow(button, Priority.ALWAYS);
                GridPane.setFillWidth(button, true);
                grid.add(button, i % 2, i / 2);
            }
        }
        return grid;
    }

    /**
     * Creates a launcher button with its configured badge, tooltip, color, and action. The badge is anchored at the
     * button's padded left edge, while the label is centered in and truncated to the remaining graphic area.
     *
     * @param command the command represented by the button
     * @return the configured launcher button
     */
    Button createCommandButton(LauncherCommand command) {
        Button button = new Button(command.name());
        button.setMaxWidth(Double.MAX_VALUE);
        button.setStyle(buttonStyle(command.color(), false));
        Image badge = loadBadge(command.badge());
        if (badge != null) {
            HBox graphic = new HBox(10);
            graphic.setAlignment(Pos.CENTER_LEFT);
            graphic.prefWidthProperty().bind(Bindings.createDoubleBinding(
                    () -> Math.max(0, button.getWidth() - button.getInsets().getLeft() - button.getInsets().getRight()),
                    button.widthProperty(), button.insetsProperty()));

            ImageView imageView = new ImageView(badge);
            imageView.setFitHeight(BADGE_DISPLAY_SIZE);
            imageView.setPreserveRatio(true);
            imageView.setSmooth(true);

            Label label = new Label(command.name());
            label.setAlignment(Pos.CENTER);
            label.setMinWidth(0);
            label.setMaxWidth(Double.MAX_VALUE);
            label.setTextOverrun(OverrunStyle.ELLIPSIS);
            label.setStyle("-fx-text-fill: #ffffff; -fx-font-size: 16px; -fx-font-weight: bold;");
            HBox.setHgrow(label, Priority.ALWAYS);
            graphic.getChildren().addAll(imageView, label);

            button.setGraphic(graphic);
            button.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        }
        if (StringUtil.isNotBlank(command.description())) button.setTooltip(new Tooltip(command.description()));
        button.setOnMouseEntered(event -> button.setStyle(buttonStyle(command.color(), true)));
        button.setOnMouseExited(event -> button.setStyle(buttonStyle(command.color(), false)));
        button.setOnAction(event -> command.action().run());
        return button;
    }

    /**
     * Returns the launcher button style for the given color and interaction state.
     *
     * @param color optional button background color
     * @param hovered whether the pointer is over the button
     * @return CSS style preserving the launcher's defaults when no custom color is supplied
     */
    private String buttonStyle(Color color, boolean hovered) {
        if (color == null) return hovered ? BUTTON_HOVER_STYLE : BUTTON_STYLE;
        Color background = hovered ? color.deriveColor(0, 1, 1.2, 1) : color;
        String defaultStyle = hovered ? BUTTON_HOVER_STYLE : BUTTON_STYLE;
        String existingColor = hovered ? HOVER_BUTTON_COLOR : DEFAULT_BUTTON_COLOR;
        return defaultStyle.replace(existingColor, colorAsCss(background));
    }

    /**
     * Converts a JavaFX color to an RGB CSS color literal.
     *
     * @param color the color to convert
     * @return the CSS {@code rgb(...)} or {@code rgba(...)} literal
     */
    private String colorAsCss(Color color) {
        String values = Math.round(color.getRed() * 255) + ","
                + Math.round(color.getGreen() * 255) + ","
                + Math.round(color.getBlue() * 255);
        if (color.getOpacity() == 1) return "rgb(" + values + ")";
        return "rgba(" + values + "," + color.getOpacity() + ")";
    }

    /**
     * Loads and caches an SVG badge, falling back to the bundled default on failure.
     *
     * @param badgeName optional badge filename
     * @return the rendered image, or {@code null} if even the default resource cannot be loaded
     */
    private Image loadBadge(String badgeName) {
        String filename = StringUtil.isNotBlank(badgeName) ? badgeName : DEFAULT_BADGE;
        if (badgeCache.containsKey(filename)) return badgeCache.get(filename);
        Image badge;
        try {
            badge = renderSvgBadge(filename);
        } catch (IOException | TranscoderException | RuntimeException exception) {
            Log.error("Could not load launcher badge '" + filename + "'", exception);
            badge = DEFAULT_BADGE.equals(filename) ? null : loadBadge(DEFAULT_BADGE);
        }
        badgeCache.put(filename, badge);
        return badge;
    }

    /**
     * Rasterizes a classpath SVG badge for display in a JavaFX image view.
     *
     * @param filename SVG filename in the launcher's badge resource directory
     * @return the rasterized SVG image
     * @throws IOException if the resource is missing or its PNG conversion cannot be decoded
     * @throws TranscoderException if Batik cannot parse or rasterize the SVG
     */
    private Image renderSvgBadge(String filename) throws IOException, TranscoderException {
        URL resource = LauncherApp.class.getResource(BADGE_DIRECTORY + filename);
        if (resource == null) throw new IOException("Badge resource not found: " + filename);
        PNGTranscoder transcoder = new PNGTranscoder();
        transcoder.addTranscodingHint(PNGTranscoder.KEY_WIDTH, SVG_IMAGE_WIDTH);
        byte[] pngBytes;
        try (InputStream svgInput = resource.openStream(); ByteArrayOutputStream pngOutput = new ByteArrayOutputStream()) {
            transcoder.transcode(new TranscoderInput(svgInput), new TranscoderOutput(pngOutput));
            pngBytes = pngOutput.toByteArray();
        }
        Image image = new Image(new ByteArrayInputStream(pngBytes));
        if (image.isError()) throw new IOException("Could not decode rendered badge: " + filename, image.getException());
        return image;
    }

    @Override
    public void stop() {
        GPXLab.saveConfig();
    }
}