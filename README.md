# GPXLab

This project contains a JavaFX application for maintaining GPX files.

## Overview

When I hike, I want to keep track of my routes and waypoints. GPXLab is a tool that helps me do that.

## Workflow

After I hike, I download my tracks to my workstation where I view and edit them. GPXLab allows me to sanitize and anonymize my GPX files so I can turn them into routes that I can share with others.

Once on my workstation, I run the `Sanitizer` to remove sensitive information from my GPX files and make them more suitable for sharing.

I then run the GPXLab `Simplifier` to reduce the number of trackpoints from thousands to hundreds so others can more easily upload these GPX files to their devices.

Next, I manually edit the tracks in an external tool to remove any side tracks and other data not directly related to the trail. For example, if I take a break for a snack or to look around, I remove the trackpoints associated with that break. This is also where I manually resolve GPS jitter when erroneous readings are recorded. Canyons and hollows are notorious from causing GPS signals to bounce.

I also enrich my GPX files with Points of Interest (POIs) and other metadata to enhance the PFX file. Not only do these POIs make the GPX file more useful, but they also make exploring more interesting.

Once the GPX files are ready, I upload them to my website for others to discover.

## Features

## Password Vault
Secrets Management is handled with a custom secrets vault (JVault). The GPXLab UI requires the JVM system property `vault.password` on startup. Configure it in the launch environment rather than storing a password in the project.

### Configuration
The launcher reads `.gpxlab` in the working directory and writes it on normal exit. File → Settings edits configuration and applies logging changes immediately. The `Logger` section accepts `categories` (an array or delimiter-separated string); the default categories are INFO, NOTICE, WARN, ERROR and FATAL. `vaultfile` defaults to `gpxlab.vault`; changing it takes effect on the next launch.

### Launcher badges
Launcher task buttons display scalable SVG badges from `src/main/resources/badges/`. The bundled `default-badge.svg` is used whenever a command does not specify a badge. To customize a command, provide an SVG filename and optionally a JavaFX `Color` when constructing its `LauncherCommand`, for example `new LauncherCommand("Load Points", "Import waypoints", "load-points.svg", Color.STEELBLUE, LoadPoints::display)`. Place `load-points.svg` in the badges resource directory; omitting the color keeps the existing launcher colors, and omitting the badge uses the default graphic.

### Sanitizer
Choose **Sanitize GPX**, select a readable file and one or more sanitizers, then click **Execute**. Each file selection suggests a sibling `-sanitized.gpx` output; the output path can be edited. Existing output requires overwrite confirmation. Executed parameters are saved in `.gpxlab` and restored next time; canceling does not save changes. Selecting metadata removal also removes the `creator` attribute; because GPX 1.1 requires that attribute, this output is intentionally not strictly GPX 1.1 compliant. To add a sanitizer, implement `ISanitizer` and register it in `SanitizeGPX`.

### GPX Simplifier
Choose **GPX Simplifier** to reduce track points using minimum step distance, centerline tolerance, and elevation smoothing settings. Selecting an input suggests a `-simplified.gpx` output; you can change it and confirm before overwriting an existing file. Executed settings are remembered in `.gpxlab`; canceling does not save them.

### GPX Editor
The GPX Editor saves the selected file directly after the save chooser's overwrite prompt. While editing map coordinates, press **Ctrl-Z** on Windows/Linux or **Cmd-Z** on macOS to undo a move; the editor retains the latest 99 moves by default. Set `GpxEditor.undoLimit` in `.gpxlab` to a nonnegative integer to change the history size; `0` disables map-move undo, and missing or invalid values use the default.

### POI Repository
`com.sdcote.gpxlab.data.PointOfInterest` stores latitude, longitude, elevation, name, comment, description, source, and symbol in the `poi` table, along with database creation/modification timestamps and a region value. Each `Entry` exposes its generated database ID and timestamps. Named collections and tags can be assigned to POIs; searches can require all supplied tag names, all supplied collection names, or both, with exact case-sensitive matching. The API also supports coordinate and bounding-box searches, symbol updates, count, and deletion. GPX fields not listed here are not persisted.

Add POIs caches every retrieved waypoint by exact coordinates by default, including unnamed points excluded from the output GPX; a later result at the same coordinates replaces the earlier cached waypoint. Clear **Cache Retrieved POIs in Repository** to disable caching for that run. Cache failures abort the operation and prevent publication of the output file.

The H2 database is created at `./db/PointOfInterest` relative to the process working directory; tests or other callers can select another database base path with `PointOfInterest.setDatabasePath(Path)`. On first use, the repository renames `cmt`, `desc`, `src`, and `sym` to `comment`, `description`, `source`, and `symbol`, preserving their values. It drops the `time`, `magvar`, `geoidheight`, `link`, `type`, `fix`, `sat`, `hdop`, `vdop`, `pdop`, `ageofdgpsdata`, and `dgpsid` columns; values in those columns cannot be retained in the reduced schema. Back up the database before its first open after this upgrade. The migration is restartable after partial DDL and stops before changing an unrecognized or conflicting POI schema. Existing IDs, coordinates, retained waypoint fields, region, timestamps, collection/tag relationships, and unrelated tables are preserved. Legacy waypoint XML migration remains staged and retryable. OSM identity, arbitrary source tags, and GPX extensions are not stored by the waypoint schema. `PointOfInterest.shutdown()` closes the pool, and subsequent calls reopen the same configured database.

### Anonymous Points
**Anonymous Points** scans the POI repository for points whose name is missing, empty, or whitespace-only. **Report Only** is the default and reports the number found without changing the repository. **Interactive** lets you delete or skip each point; **Automatic** permanently deletes every matching point. The parameters dialog can exclude unnamed points that have a nonblank description or comment. Deleted POIs are removed from their category and tag memberships as part of the repository deletion.

### POI map popup
JavaFX controllers can display a `com.sdcote.gpxlab.poi.Poi` with:

```java
PoiMapPopup.show(poi);
PoiMapPopup.showGpx(poi, owner, 14, Path.of("route.gpx"));
PoiMapPopup.showGeoJson(poi, owner, 14, geoJson);
```

Import `com.sdcote.gpxlab.ui.PoiMapView` and `java.nio.file.Path` as needed. JavaFX must already be running. Calls reuse the open window; its owner is set when the window is created and cannot be changed until it is closed. GPX file reading and overlay validation happen on the calling thread. Invalid overlays are logged and the POI remains visible. Zoom ranges from 0 to 19.

The popup adds the `javafx-web` dependency and loads Leaflet 1.9.4 from unpkg and attributed OpenStreetMap tiles over the internet. Follow the [OpenStreetMap tile usage policy](https://operations.osmfoundation.org/policies/tiles/); availability depends on those external services and their policies. No API key is required.

To verify map layout, open a POI using **View** and check that tiles fill the window on all sides. Resize it larger and smaller, including on a HiDPI display, and check for blank areas or tile seams while zooming and panning. Open another POI in the same window and, when available, repeat with a GPX or GeoJSON overlay: the marker and overlay should both remain visible. Close and reopen the window and repeat the initial-size check.

Use the target button below the zoom controls to recenter on the current POI without changing zoom. To verify, zoom and pan away, press the button, then repeat after switching POIs and with an overlay displayed.

### Bounding box picker
`com.sdcote.gpxlab.ui.BoundingBoxPicker` is an embeddable JavaFX control that exposes the selected `com.sdcote.gpxlab.poi.BoundingBox` (`south`, `west`, `north`, `east`) as an observable property. Add the picker to a layout and observe its property on the JavaFX application thread:

```java
import com.sdcote.gpxlab.poi.BoundingBox;
import com.sdcote.gpxlab.ui.BoundingBoxPicker;

BoundingBoxPicker picker = new BoundingBoxPicker(new BoundingBox(39.2, -81.4, 40.1, -80.3));
picker.boundingBoxProperty().addListener((observable, previous, selected) -> {
    if (selected != null) {
        useBounds(selected.south(), selected.west(), selected.north(), selected.east());
    }
});
mapContainer.setCenter(picker);
```

An empty picker can start at a chosen center and zoom with `new BoundingBoxPicker(latitude, longitude, zoom)`. The map toolbar supports drawing, editing, and deleting its single rectangle; **Clear box** resets the selection. `setBoundingBox` and `clear` marshal calls to the FX thread, while reading or accessing `boundingBoxProperty()` is FX-thread-only. Call `dispose()` when permanently removing an embedded picker to detach listeners and release the WebView bridge.

For a modal flow, use `new BoundingBoxPickerDialog(owner, initialBounds).showAndWait()`; an accepted rectangle is returned in the optional result, while canceling or closing returns empty. The **Get Points** dialog also provides **Choose on map...** and **Clear box** beside its coordinate fields.

The picker bundles Leaflet 1.9.4 under `src/main/resources/com/sdcote/gpxlab/ui/leaflet/` and Leaflet.draw 1.0.4 under `src/main/resources/com/sdcote/gpxlab/ui/leaflet-draw/`; their BSD-2-Clause and MIT notices are under `src/main/resources/com/sdcote/gpxlab/ui/map-licenses/`. Only OpenStreetMap tiles are fetched from the network, with attribution and an application-specific user agent; no map API key is needed. Use the tiles interactively, do not bulk-download or prefetch them, and follow the [OpenStreetMap tile usage policy](https://operations.osmfoundation.org/policies/tiles/). The standard OSM tile service is best-effort and requires an internet connection.

## Build & Run
Build with Java 25 and `mvn clean package`, then run `java -Dvault.password=YOUR_PASSWORD -jar target/gpxlab-0.1.jar`. The executable JAR includes runtime dependencies and JavaFX native libraries for the platform on which it was built; build separately for other platforms.

## Summary
GPXLab is a JavaFX application that allows you to sanitize and anonymize my GPX files so I can turn them into routes that I can share with others. It is a set of personal utilities that I use for my personal outdoor activities.