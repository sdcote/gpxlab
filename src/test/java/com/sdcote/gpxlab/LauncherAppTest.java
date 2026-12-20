package com.sdcote.gpxlab;

import coyote.commons.cfg.Config;
import coyote.commons.log.Log;
import javafx.application.Platform;
import javafx.css.PseudoClass;
import javafx.geometry.Bounds;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class LauncherAppTest {
    /** Starts JavaFX for launcher control tests. */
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

    /** Verifies launcher tasks are grouped on the requested ordered, non-closable tabs. */
    @Test
    void startDisplaysTasksOnOrderedCategoryTabs() throws Exception {
        LauncherApp app = new LauncherApp();
        Stage stage = onFxThread(() -> {
            Stage launcher = new Stage();
            app.start(launcher);
            return launcher;
        });
        try {
            TabPane tabs = onFxThread(() -> (TabPane) ((VBox) ((BorderPane) stage.getScene().getRoot()).getCenter())
                    .getChildren().get(1));

            assertEquals(List.of("GPX", "POI", "Tags"),
                    tabs.getTabs().stream().map(Tab::getText).toList());
            assertTrue(tabs.getTabs().stream().allMatch(tab -> !tab.isClosable()));
            assertEquals(List.of(
                            "Tools for cleaning, simplifying, and converting GPX files.",
                            "Tools for adding, importing, searching, cleaning, and managing points of interest.",
                            "Tools for managing POI categories and tags."),
                    tabs.getTabs().stream().map(tab -> tab.getTooltip().getText()).toList());
            assertEquals(List.of("Sanitize GPX", "GPX Simplifier", "KML to GPX", "GPX Editor"),
                    buttonNames(tabs.getTabs().get(0)));
            assertEquals(List.of("Add POIs to GPX", "Load Points from GPX", "Get Points", "Dedup Points",
                            "Anonymous Points", "Manage Symbols"),
                    buttonNames(tabs.getTabs().get(1)));
            assertEquals(List.of("Manage Categories", "Manage POI Tags"), buttonNames(tabs.getTabs().get(2)));
        } finally {
            onFxThread(() -> {
                stage.close();
                return null;
            });
        }
    }

    /** Verifies POI management commands render the POI badge while other launcher tabs retain the default badge. */
    @Test
    void poiManagementCommandsUsePoiBadge() throws Exception {
        LauncherApp app = new LauncherApp();
        List<String> poiCommandNames = List.of("Add POIs to GPX", "Load Points from GPX", "Get Points", "Dedup Points",
                "Anonymous Points", "Manage Symbols");
        List<LauncherCommand> poiCommands = app.commands().stream()
                .filter(command -> poiCommandNames.contains(command.name()))
                .toList();

        assertEquals(6, poiCommands.size());
        assertTrue(poiCommands.stream().allMatch(command -> "default-poi-badge.svg".equals(command.badge())));

        TabPane tabs = onFxThread(app::createTaskTabs);
        List<ImageView> poiBadges = onFxThread(() -> {
            GridPane grid = (GridPane) ((ScrollPane) tabs.getTabs().get(1).getContent()).getContent();
            return grid.getChildren().stream().map(Button.class::cast)
                    .map(LauncherAppTest::badgeImage).toList();
        });
        List<ImageView> otherBadges = onFxThread(() -> tabs.getTabs().stream()
                .filter(tab -> !tab.getText().equals("POI"))
                .flatMap(tab -> ((GridPane) ((ScrollPane) tab.getContent()).getContent()).getChildren().stream())
                .map(Button.class::cast).map(LauncherAppTest::badgeImage).toList());

        assertEquals(6, poiBadges.size());
        assertFalse(otherBadges.isEmpty());
        ImageView defaultBadge = otherBadges.getFirst();
        assertNotNull(defaultBadge.getImage());
        assertFalse(defaultBadge.getImage().isError());
        assertTrue(otherBadges.stream().allMatch(imageView -> imageView.getImage() == defaultBadge.getImage()));
        assertTrue(poiBadges.stream().allMatch(imageView -> imageView.getImage() != null
                && !imageView.getImage().isError() && imageView.getImage() != defaultBadge.getImage()));
    }

    /** Verifies launcher tab headers keep the dark palette for selected, unselected, and hovered states. */
    @Test
    void tabsUseDarkThemeForDefaultSelectedAndHoveredStates() throws Exception {
        Stage stage = onFxThread(() -> {
            Stage launcher = new Stage();
            launcher.setScene(new Scene(new LauncherApp().createTaskTabs(), 600, 400));
            launcher.show();
            launcher.getScene().getRoot().applyCss();
            launcher.getScene().getRoot().layout();
            return launcher;
        });
        try {
            onFxThread(() -> {
                TabPane tabs = (TabPane) stage.getScene().getRoot();
                Node selectedTab = tabHeader(tabs, "GPX");
                Node unselectedTab = tabHeader(tabs, "POI");
                Label selectedLabel = (Label) selectedTab.lookup(".tab-label");
                Label unselectedLabel = (Label) unselectedTab.lookup(".tab-label");

                assertEquals(Color.web("#2b2b2b"), tabBackground(selectedTab));
                assertEquals(Color.WHITE, selectedLabel.getTextFill());
                assertEquals(Color.web("#383b3d"), tabBackground(unselectedTab));
                assertEquals(Color.web("#cccccc"), unselectedLabel.getTextFill());

                unselectedTab.pseudoClassStateChanged(PseudoClass.getPseudoClass("hover"), true);
                tabs.applyCss();
                assertEquals(Color.web("#484b4d"), tabBackground(unselectedTab));
                assertEquals(Color.WHITE, unselectedLabel.getTextFill());

                tabs.getSelectionModel().select(1);
                tabs.applyCss();
                assertEquals(Color.web("#383b3d"), tabBackground(selectedTab));
                assertEquals(Color.web("#cccccc"), selectedLabel.getTextFill());
                assertEquals(Color.web("#2b2b2b"), tabBackground(unselectedTab));
                assertEquals(Color.WHITE, unselectedLabel.getTextFill());
                return null;
            });
        } finally {
            onFxThread(() -> {
                stage.close();
                return null;
            });
        }
    }

    /** Verifies a command can be added to a later category and runs from its selected tab. */
    @Test
    void addedCommandAppearsOnItsSpecifiedTabAndRemainsActionable() throws Exception {
        AtomicBoolean called = new AtomicBoolean();
        LauncherApp app = new LauncherApp();
        onFxThread(() -> {
            app.setTabTooltip("  Custom Tasks ", "  Custom category tooltip  ");
            app.addCommand("Custom Tasks", new LauncherCommand("Custom task", "Custom tooltip", () -> called.set(true)));
            app.addCommand("Unannotated Tasks", new LauncherCommand("Unannotated task", () -> {}));
            return null;
        });
        TabPane tabs = onFxThread(app::createTaskTabs);
        Tab customTab = tabs.getTabs().getLast();

        assertEquals("Unannotated Tasks", customTab.getText());
        Tab describedTab = tabs.getTabs().get(tabs.getTabs().size() - 2);
        assertEquals("Custom Tasks", describedTab.getText());
        assertEquals("Custom category tooltip", onFxThread(() -> describedTab.getTooltip().getText()));
        assertNull(onFxThread(customTab::getTooltip));
        assertEquals(List.of("Custom task"), buttonNames(describedTab));
        assertEquals(List.of("Unannotated task"), buttonNames(customTab));
        onFxThread(() -> {
            app.setTabTooltip("Custom Tasks", " ");
            return null;
        });
        TabPane clearedTabs = onFxThread(app::createTaskTabs);
        assertNull(onFxThread(() -> clearedTabs.getTabs().get(clearedTabs.getTabs().size() - 2).getTooltip()));

        onFxThread(() -> {
            tabs.getSelectionModel().select(describedTab);
            ((Button) ((GridPane) ((ScrollPane) describedTab.getContent()).getContent()).getChildren().getFirst()).fire();
            return null;
        });

        assertSame(describedTab, onFxThread(() -> tabs.getSelectionModel().getSelectedItem()));
        assertTrue(called.get());
    }

    /** Verifies tab tooltip configuration rejects missing titles and accepts clearing an optional description. */
    @Test
    void setTabTooltipRejectsInvalidTitles() {
        LauncherApp app = new LauncherApp();

        assertThrows(IllegalArgumentException.class, () -> app.setTabTooltip(null, "description"));
        assertThrows(IllegalArgumentException.class, () -> app.setTabTooltip("  ", "description"));
        assertDoesNotThrow(() -> app.setTabTooltip("Custom Tasks", null));
    }

    /** Verifies command registration rejects missing tab names and commands. */
    @Test
    void addCommandRejectsInvalidRegistration() {
        LauncherApp app = new LauncherApp();
        LauncherCommand command = new LauncherCommand("Valid command", () -> {});

        assertThrows(IllegalArgumentException.class, () -> app.addCommand(null, command));
        assertThrows(IllegalArgumentException.class, () -> app.addCommand("  ", command));
        assertThrows(IllegalArgumentException.class, () -> app.addCommand("Custom Tasks", null));
        assertEquals(12, app.commands().size());
    }

    /** Returns the command button names displayed in a launcher tab. */
    private static List<String> buttonNames(Tab tab) {
        Node content = tab.getContent();
        return ((GridPane) ((ScrollPane) content).getContent())
                .getChildren().stream().map(node -> ((Button) node).getText()).toList();
    }

    /** Returns the tab header node with the given title. */
    private static Node tabHeader(TabPane tabs, String title) {
        return tabs.lookupAll(".tab").stream()
                .filter(node -> ((Label) node.lookup(".tab-label")).getText().equals(title))
                .findFirst().orElseThrow();
    }

    /** Returns the solid background fill applied to a tab header node. */
    private static Color tabBackground(Node tabHeader) {
        return (Color) ((Region) tabHeader).getBackground().getFills().getFirst().getFill();
    }

    /** Verifies the tag manager is available as a launcher command. */
    @Test
    void includesManagePoiTagsCommand() {
        LauncherCommand command = new LauncherApp().commands().stream()
                .filter(item -> item.name().equals("Manage POI Tags"))
                .findFirst().orElseThrow();

        assertTrue(command.description().contains("tags"));
        assertNotNull(command.action());
    }

    /** Verifies the symbol manager is available in POI management with the POI badge. */
    @Test
    void includesManageSymbolsCommand() {
        LauncherCommand command = new LauncherApp().commands().stream()
                .filter(item -> item.name().equals("Manage Symbols"))
                .findFirst().orElseThrow();

        assertTrue(command.description().contains("symbols"));
        assertEquals("default-poi-badge.svg", command.badge());
        assertNotNull(command.action());
    }

    /** Verifies the category manager is available as a launcher command. */
    @Test
    void includesManageCategoriesCommand() {
        LauncherCommand command = new LauncherApp().commands().stream()
                .filter(item -> item.name().equals("Manage Categories"))
                .findFirst().orElseThrow();

        assertTrue(command.description().contains("categories"));
        assertNotNull(command.action());
    }

    /** Verifies command validation, the legacy constructor, and action execution. */
    @Test
    void commandValidatesAndRunsAction() {
        assertThrows(IllegalArgumentException.class, () -> new LauncherCommand(null, () -> {}));
        assertThrows(IllegalArgumentException.class, () -> new LauncherCommand(" ", () -> {}));
        assertThrows(IllegalArgumentException.class, () -> new LauncherCommand("test", null));
        AtomicBoolean called = new AtomicBoolean();
        LauncherCommand command = new LauncherCommand("test", () -> called.set(true));
        command.action().run();
        assertTrue(called.get());
        assertNull(command.description());
    }

    /** Verifies optional badge and color metadata while preserving existing constructors. */
    @Test
    void commandSupportsOptionalBadgeAndColorMetadata() {
        LauncherCommand defaultCommand = new LauncherCommand("default", "description", () -> {});
        LauncherCommand customCommand = new LauncherCommand(
                "custom", "description", "custom-badge.svg", Color.CORNFLOWERBLUE, () -> {});

        assertNull(defaultCommand.badge());
        assertNull(defaultCommand.color());
        assertEquals("custom-badge.svg", customCommand.badge());
        assertEquals(Color.CORNFLOWERBLUE, customCommand.color());
        assertNull(new LauncherCommand("blank badge", "", "  ", null, () -> {}).badge());
        assertThrows(IllegalArgumentException.class,
                () -> new LauncherCommand("path badge", null, "../badge.svg", null, () -> {}));
        assertThrows(IllegalArgumentException.class,
                () -> new LauncherCommand("non-svg badge", null, "badge.png", null, () -> {}));
    }

    /** Verifies that launcher buttons display the default and custom scalable SVG badges. */
    @Test
    void commandButtonsRenderDefaultAndCustomSvgBadges() throws Exception {
        LauncherApp app = new LauncherApp();
        ImageView defaultBadge = onFxThread(() -> badgeImage(app.createCommandButton(
                new LauncherCommand("default", () -> {}))));
        ImageView customBadge = onFxThread(() -> badgeImage(app.createCommandButton(
                new LauncherCommand("custom", null, "custom-badge.svg", null, () -> {}))));

        assertNotNull(defaultBadge.getImage());
        assertFalse(defaultBadge.getImage().isError());
        assertEquals(0, defaultBadge.getFitWidth());
        assertEquals(32, defaultBadge.getFitHeight());
        assertEquals(32, defaultBadge.getBoundsInLocal().getWidth());
        assertNotNull(customBadge.getImage());
        assertFalse(customBadge.getImage().isError());
        assertNotSame(defaultBadge.getImage(), customBadge.getImage());
        assertEquals(64, customBadge.getImage().getWidth());
        assertEquals(32, customBadge.getImage().getHeight());
        assertEquals(64, customBadge.getBoundsInLocal().getWidth());
        assertEquals(32, customBadge.getBoundsInLocal().getHeight());
        assertTrue(customBadge.isPreserveRatio());
    }

    /** Verifies badges keep a fixed inset and labels are centered in the remaining button space. */
    @Test
    void commandButtonBadgesKeepTheirPositionAndLabelsUseRemainingSpace() throws Exception {
        List<Button> buttons = onFxThread(() -> {
            LauncherApp app = new LauncherApp();
            Button shortLabel = app.createCommandButton(new LauncherCommand("A", () -> {}));
            Button longLabel = app.createCommandButton(new LauncherCommand("A much longer task label", () -> {}));
            Button narrowWideBadge = app.createCommandButton(
                    new LauncherCommand("A long label in a narrow button", null, "custom-badge.svg", null, () -> {}));
            shortLabel.setPrefWidth(400);
            longLabel.setPrefWidth(400);
            narrowWideBadge.setPrefWidth(400);
            narrowWideBadge.setMaxWidth(220);
            VBox buttonBox = new VBox(10, shortLabel, longLabel, narrowWideBadge);
            buttonBox.setAlignment(Pos.TOP_LEFT);
            buttonBox.setPrefWidth(420);
            buttonBox.resize(420, 180);
            new Scene(buttonBox, 420, 180);
            buttonBox.applyCss();
            buttonBox.layout();
            return List.of(shortLabel, longLabel, narrowWideBadge);
        });

        Bounds shortBadge = assertBadgePositionAndLabelLayout(buttons.getFirst());
        Bounds longBadge = assertBadgePositionAndLabelLayout(buttons.get(1));
        Bounds wideBadge = assertBadgePositionAndLabelLayout(buttons.getLast());

        assertEquals(shortBadge.getMinX(), longBadge.getMinX(), 1);
        assertEquals(shortBadge.getMinX(), wideBadge.getMinX(), 1);
        assertEquals(shortBadge.getMinY(), longBadge.getMinY(), 1);
        assertEquals(shortBadge.getMinY(), wideBadge.getMinY(), 1);
        assertEquals(64, wideBadge.getWidth(), 1);
        assertEquals(32, wideBadge.getHeight(), 1);
        assertTrue(buttons.getLast().getWidth() < buttons.getFirst().getWidth());
        Label narrowLabel = onFxThread(() -> (Label) ((HBox) buttons.getLast().getGraphic())
                .getChildren().getLast());
        assertTrue(onFxThread(() -> narrowLabel.getWidth() < narrowLabel.prefWidth(-1)));

        onFxThread(() -> {
            buttons.getFirst().getOnMouseEntered().handle(null);
            return null;
        });
        Bounds hoveredBadge = assertBadgePositionAndLabelLayout(buttons.getFirst());
        assertEquals(shortBadge.getMinX(), hoveredBadge.getMinX(), 1);
        assertEquals(shortBadge.getMinY(), hoveredBadge.getMinY(), 1);
        onFxThread(() -> {
            buttons.getFirst().getOnMouseExited().handle(null);
            return null;
        });
    }

    /** Verifies a button badge has symmetric edge padding and its label fills the remaining width. */
    private static Bounds assertBadgePositionAndLabelLayout(Button button) throws Exception {
        return onFxThread(() -> {
            HBox layout = (HBox) button.getGraphic();
            button.applyCss();
            button.layout();
            layout.layout();
            ImageView imageView = (ImageView) layout.getChildren().getFirst();
            Label label = (Label) layout.getChildren().getLast();
            Bounds badgeBounds = button.sceneToLocal(imageView.localToScene(imageView.getBoundsInLocal()));
            Bounds labelBounds = label.getBoundsInParent();

            assertEquals(button.getText(), label.getText());
            assertEquals(button.getInsets().getLeft(), badgeBounds.getMinX(), 1);
            assertEquals(button.getInsets().getTop(), badgeBounds.getMinY(), 1);
            assertEquals(button.getInsets().getBottom(), button.getHeight() - badgeBounds.getMaxY(), 1);
            assertEquals(Pos.CENTER, label.getAlignment());
            assertEquals(OverrunStyle.ELLIPSIS, label.getTextOverrun());
            assertEquals((labelBounds.getMinX() + layout.getWidth()) / 2,
                    (labelBounds.getMinX() + labelBounds.getMaxX()) / 2, 1);
            assertTrue(label.getWidth() > 0, () -> "button width=" + button.getWidth()
                    + ", graphic width=" + layout.getWidth() + ", graphic pref width=" + layout.prefWidth(-1)
                    + ", label width=" + label.getWidth() + ", image width=" + imageView.getBoundsInLocal().getWidth());
            return badgeBounds;
        });
    }

    /** Returns the badge image nested in a command button's graphic row. */
    private static ImageView badgeImage(Button button) {
        HBox layout = (HBox) button.getGraphic();
        return (ImageView) layout.getChildren().getFirst();
    }

    /** Verifies that launcher buttons retain their descriptions and invoke their actions. */
    @Test
    void commandButtonsKeepTooltipAndRunActions() throws Exception {
        AtomicBoolean called = new AtomicBoolean();
        LauncherApp app = new LauncherApp();
        Button button = onFxThread(() -> app.createCommandButton(
                new LauncherCommand("Run task", "Task tooltip", () -> called.set(true))));

        assertEquals("Run task", onFxThread(button::getText));
        Tooltip tooltip = onFxThread(button::getTooltip);
        assertEquals("Task tooltip", onFxThread(tooltip::getText));
        onFxThread(() -> {
            button.fire();
            return null;
        });
        assertTrue(called.get());
    }

    /** Verifies missing and malformed custom badges use the bundled default graphic. */
    @Test
    void invalidCustomBadgesFallBackToDefaultSvg() throws Exception {
        LauncherApp app = new LauncherApp();
        ImageView defaultBadge = onFxThread(() -> badgeImage(app.createCommandButton(
                new LauncherCommand("default", () -> {}))));
        ImageView missingBadge = onFxThread(() -> badgeImage(app.createCommandButton(
                new LauncherCommand("missing", null, "missing.svg", null, () -> {}))));
        ImageView malformedBadge = onFxThread(() -> badgeImage(app.createCommandButton(
                new LauncherCommand("malformed", null, "malformed-badge.svg", null, () -> {}))));

        assertSame(defaultBadge.getImage(), missingBadge.getImage());
        assertSame(defaultBadge.getImage(), malformedBadge.getImage());
    }

    /** Verifies custom button colors affect normal and hover states, while defaults remain unchanged. */
    @Test
    void commandButtonColorsAreOptionalAndRestoreAfterHover() throws Exception {
        LauncherApp app = new LauncherApp();
        Button defaultButton = onFxThread(() -> app.createCommandButton(new LauncherCommand("default", () -> {})));
        Button customButton = onFxThread(() -> app.createCommandButton(
                new LauncherCommand("custom", null, null, Color.CORNFLOWERBLUE, () -> {})));
        String normalStyle = onFxThread(customButton::getStyle);

        assertEquals(LauncherApp.BUTTON_STYLE, onFxThread(defaultButton::getStyle));
        assertTrue(normalStyle.contains("rgb(100,149,237)"));
        onFxThread(() -> {
            customButton.getOnMouseEntered().handle(null);
            return null;
        });
        String hoverStyle = onFxThread(customButton::getStyle);
        assertNotEquals(normalStyle, hoverStyle);
        onFxThread(() -> {
            customButton.getOnMouseExited().handle(null);
            return null;
        });
        assertEquals(normalStyle, onFxThread(customButton::getStyle));
        onFxThread(() -> {
            defaultButton.getOnMouseEntered().handle(null);
            return null;
        });
        assertEquals(LauncherApp.BUTTON_HOVER_STYLE, onFxThread(defaultButton::getStyle));
    }

    /** Verifies logging configuration accepts the supported Navista formats. */
    @Test
    void loggingSupportsNavistaFormats() {
        assertEquals(List.of(), LauncherApp.extractCategories(null));
        assertEquals(List.of("INFO", "WARN", "ERROR"), LauncherApp.extractCategories("INFO, WARN|ERROR"));
        assertEquals(List.of("INFO", "DEBUG"), LauncherApp.extractCategories(new Object[]{"INFO", null, "DEBUG"}));
        Config section = new Config();
        Config array = new Config();
        array.setArrayBias(true);
        array.add("WARN");
        array.add("ERROR");
        section.put("Category", array);
        assertEquals(List.of("WARN", "ERROR"), LauncherApp.extractCategories(section));
        assertEquals(List.of("WARN", "ERROR"), LauncherApp.extractCategories(array));
        Config config = new Config();
        LauncherApp.initLogging(config);
        assertNotNull(config.get("Logger"));
        assertTrue(Log.isLogging(Log.INFO));
        Config custom = new Config();
        custom.put("logger", "DEBUG");
        LauncherApp.initLogging(custom);
        assertFalse(Log.isLogging(Log.INFO));
        LauncherApp.initLogging(null);
    }

    /** Verifies a missing configuration file is initialized and persisted. */
    @Test
    void missingConfigurationIsCreatedOnRead(@TempDir Path directory) {
        Path path = directory.resolve("settings.json");
        assertDoesNotThrow(() -> GPXLab.readConfig(path.toString()));
        assertNotNull(GPXLab.CONFIG);
        assertTrue(Files.isRegularFile(path));
        GPXLab.readConfig(path.toString());
        assertNotNull(GPXLab.CONFIG);
    }

    /** Verifies configuration creation failures leave the application usable. */
    @Test
    void configurationCreationFailureUsesEmptyConfig(@TempDir Path directory) {
        Path path = directory.resolve("missing").resolve("settings.json");
        assertDoesNotThrow(() -> GPXLab.readConfig(path.toString()));
        assertNotNull(GPXLab.CONFIG);
        assertFalse(Files.exists(path));
    }

    /** Verifies the launcher persists configuration when it stops. */
    @Test
    void configurationPersistsOnStop(@TempDir Path directory) {
        String path = directory.resolve("settings.json").toString();
        GPXLab.readConfig(path);
        GPXLab.CONFIG.put("test", "value");
        new LauncherApp().stop();
        GPXLab.readConfig(path);
        assertEquals("value", GPXLab.CONFIG.getString("test"));
    }

    /** Verifies vault opening rejects a missing password after applying its default file. */
    @Test
    void missingVaultPasswordIsRejected() {
        String original = System.getProperty("vault.password");
        try {
            System.clearProperty("vault.password");
            Config config = new Config();
            assertThrows(IllegalStateException.class, () -> LauncherApp.openVault(config));
            assertEquals("gpxlab.vault", config.getString("vaultfile"));
        } finally {
            if (original != null) System.setProperty("vault.password", original);
        }
    }

    /** Runs a launcher control operation on the JavaFX application thread. */
    private static <T> T onFxThread(Callable<T> callable) throws Exception {
        if (Platform.isFxApplicationThread()) return callable.call();
        FutureTask<T> task = new FutureTask<>(callable);
        Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }
}