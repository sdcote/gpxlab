package com.sdcote.gpxlab;

import javafx.scene.paint.Color;

import java.util.Locale;

/**
 * A command displayed by the GPXLab launcher.
 *
 * @param name the button label
 * @param description optional button tooltip text
 * @param badge optional SVG filename stored in the launcher's {@code badges/} resource directory
 * @param color optional button background color; {@code null} preserves the launcher's default colors
 * @param action the operation performed when the button is activated
 */
public record LauncherCommand(String name, String description, String badge, Color color, Runnable action) {

    /**
     * Validates the launcher command and normalizes optional badge metadata.
     *
     * @throws IllegalArgumentException if the command name or action is invalid, or the badge is not an SVG filename
     */
    public LauncherCommand {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Command name cannot be null or blank");
        }
        if (action == null) {
            throw new IllegalArgumentException("Command action cannot be null");
        }
        if (badge != null) {
            badge = badge.trim();
            if (badge.isEmpty()) {
                badge = null;
            } else if (badge.contains("/") || badge.contains("\\") || !badge.toLowerCase(Locale.ROOT).endsWith(".svg")) {
                throw new IllegalArgumentException("Command badge must be an SVG filename in the badges resource directory");
            }
        }
    }

    /**
     * Creates a command with an optional description and the launcher's default badge and colors.
     *
     * @param name the button label
     * @param description optional button tooltip text
     * @param action the operation performed when the button is activated
     */
    public LauncherCommand(String name, String description, Runnable action) {
        this(name, description, null, null, action);
    }

    /**
     * Creates a command with a custom badge and the launcher's default colors.
     *
     * @param name the button label
     * @param description optional button tooltip text
     * @param badge SVG filename stored in the launcher's {@code badges/} resource directory
     * @param action the operation performed when the button is activated
     */
    public LauncherCommand(String name, String description, String badge, Runnable action) {
        this(name, description, badge, null, action);
    }

    /**
     * Creates a command with a custom button color and the launcher's default badge.
     *
     * @param name the button label
     * @param description optional button tooltip text
     * @param color button background color
     * @param action the operation performed when the button is activated
     */
    public LauncherCommand(String name, String description, Color color, Runnable action) {
        this(name, description, null, color, action);
    }

    /**
     * Creates a command with the launcher's default badge and colors.
     *
     * @param name the button label
     * @param action the operation performed when the button is activated
     */
    public LauncherCommand(String name, Runnable action) {
        this(name, null, null, null, action);
    }
}