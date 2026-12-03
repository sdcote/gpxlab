# GetPoints

Create a task ("Get Points") in the GPXLab launcher menu that retrieves Points of Interest (POI or "points") from the `PointOfInterest` repository based on different search criteria. The goal of the task is to retrive groups of POI for inclusion in GPX files, geoJSON files, CSV files, and as front matter (YAML) for my static web site.

When selected, the task shall present the user with a parameter dialog asking for a set of operating parameters. The parameters dialog is to contain the following options:

- The optional name of the "Region" (e.g., State) of the points to retrieve
- The optional name of the "Symbol"  of the points to retrieve
- An optional list of "Tags"  of the points to retrieve. Any number of tags can be specified.
- An optional list of "Collections"  of the points to retrieve. Any number of collection names can be specified.
- An optional set of 4 coorinates as a group representing a "Bounding Box":
  - MinLat - minimum latitude
  - MinLon - minimum longitude
  - MaxLat - maximum latitude
  - MaxLon - maximum longitude

At least one set of parameters must be entered before the "Execute" button is enabled.

All parameters are to be saved in the main configuration when the user presses the "Execute" button. The parameters are not saved when the user presses the "Cancel" button. Refer to the other tasks in the project for details on how configuration parameters are to be saved between runs.

The parameters dialog is dismissed when either the "Cancel" or "Execute" button is pressed. If the "Execute" button is pressed, the Status Dialog shall be displayed immediately, and the task shall update the status message and progress bar with each step of the task execution. The task shall update the Status Dialog frequently, opting for too much information over brevity.

When processing is completed, the Status Dialog shall be automatically dismissed and a Results Panel shall be displayed containing a Results Table showing all the Points of Interest retrieved. The Results Panel shall be the main working display for the task.

If an exception or event occurs that prevents normal completion, the Error Dialog shall be displayed indicating the error.  Once the Error Dialog is dismissed, both the Error Dialog and the Status Dialog should be closed.

Any unexpected behavior or events shall generate warning log messages. Any behavior or events preventing successful completion of processing shall result in error log messages in addition to the display of the Error Dialog.

The Results Panel will contain a "Dismiss" button in the bottom right hand corner that will close the results panel.

The Results Panel will contain eight (8) buttons just under the Results Table:

- Copy to GPX
- Copy to geoJSON
- Copy to CSV
- Copy to YAML
- Save to GPX
- Save to geoJSON
- Save to CSV
- Save to YAML

The copy and save buttons will be in two rows of 4 with the "Copy" buttons on the first row and the corresponding "Save" buttons on the second row.

Copy to GPX - Saves the points in the Results Table into the clipboard as fromatted XML suitable for pasting into GPX files.

Copy to geoJSON - Saves the points in the Results Table into the clipboard as fromatted JSON suitable for pasting into geoJSON files.

Copy to CSV - Saves the points in the Results Table into the clipboard as fromatted CSV suitable for pasting into spreadsheets. The formatted CSV tet shall contain headers

Copy to YAML - Saves the points in the Results Table into the clipboard as fromatted YAML using the following as a template:

~~~yml
```yml
waypoints:
  - type: "campsite"
    name: "Ridge Dispersed Site"
    lat: 39.4785
    lon: -81.1790
    note: "Flat space for 2 tents, established fire ring."
  - type: "campsite"
    name: "Creekside Tent Pad"
    lat: 39.4710
    lon: -81.1860
    note: "Shaded site near water; room for 1 tent."
  - type: "poi"
    name: "Sandstone Overlook"
    lat: 39.4752
    lon: -81.1815
    note: "Best views in late afternoon."
  - type: "water"
    name: "Spring Crossing (Mile 3.4)"
    lat: 39.4720
    lon: -81.1841
    note: "Reliable flow; filter required."
  - type: "parking"
    name: "Trailhead Lot"
    lat: 39.4612
    lon: -81.1984
    note: "Gravel lot for ~10 cars."

```
~~~

YAML data mapping:

- The YAML element "type" is populated with the "symbol" field of the point.
- The YAML element "name" is populated with the "name" field of the point.
- The YAML element "lat" is populated with the "latitude" field of the point.
- The YAML element "lon" is populated with the "longitude" field of the point.
- The YAML element "note" is populated with the "comment" field of the point.

The corresponding "Save" buttons act just like the "Copy" buttons but for the fact that the task will prompt the user for a file name in to which the data will be written. The file chooser shall be populated with an appropriate name based on the search criteria (with the appropriate file extension: .gpx, .geojson, .csv, .yml)

The user can select individual rows from the Result Table. The "Copy" and "Save" operation buttons will act only on the selected rows. If no rows are selected by the user, the "Copy" and "Save" operations will operate on the entire result set.

The Results Table shall be read only. No editing of table data is permitted. THe user may only select rows and press one of the "Copy" and "Save" buttons to extract data from the `PointOfInterest` repository.

The Results Panel shall have a status bar displaying the number of records in the Results Table and if any rows are selected, the number of rows currentl selected. THis will give the user information on the size of the data set so as to make the decision whether or not to copy the data into memory or to save lage data sets to the file system. The status bar should be located along the bottom of the Results Panel. 

---

Update the `com.sdcote.gpxlab.GetPoints` task so that when the Results Panel is displayed and the user selects one of the "Copy" operations, the status bar should show the number of records have been copied to the clipboard. For example "34 GPX records copied to the clipboard"

Additionally, right-clicking on any row in the table should bring up a pop-up for "Select All" and "Select None" allowing the user to select all the records with a right-click or deselecting all records. This allows the user to clear their current selections.

---

Update the `com.sdcote.gpxlab.GetPoints` task so that when "Copy" operations are executed, the notification message that informs the user that records were copied to the clipboard, replaces the records and selected count. The GetPoints task should then set a background timer for 3 seconds that when expired, the record count is returned to the status bar. The effect is that the notification of the records being copied to the clipboard is temporary and the previous status message is returned to the status bar.

The status bar should only ever contain one line of text.

---

Add a popup menu item to the Results Table named "Tags" that displays a separate window (Tag Window) for the selected row (POI) that displays the selected POI and allows the user to view all the tags currently assigned to the POI and allows the user to assign new and existing tags to the POI. The goal of this operation is to provide a way to tag POI with any number of tags, and to remove unwanted tags from the POI.

The new Tag Window should be reusable by other classes so that it can be called from anywhere and allow the user to manage the tags assigned to a single POI.

The Tag Window shall contain "Cancel", "Apply," and "Done" buttons in the lower right corner of the window, allowing the user to abort changes (Cancel), save the changes and keep editing (Apply), and save the current changes and dismiss the window (Done). 

The user shall be presented with all the tags currently in the system and be allowed to choose from one of the existing tags, or to create a new tag and assign it to the currently displayed POI.

The UI should allow the user to manage the collection of tags as easily as it is to assign a tag to a POI.

The Tag Window should use modern, contemporary UI design principles.

---

Change the Tag Window so that the Cancel button is the leftmost button and that the "Done" button is the rightmost button with "Apply" set between them.



---

Update or create a reusable JavaFX popup map component that any JavaFX view or controller in this project can call to display a `Poi` instance on a map in a small, resizable window with zoom controls, and optionally render a related GPX track or GeoJSON geometry when available.

### Context and Project Conventions
- Inspect the existing `Poi` class and any related GPX or GeoJSON models/utilities, plus existing JavaFX UI classes, packages, build setup (Maven/Gradle), and Java/JavaFX versions before writing code.
- Match the codebase's existing package structure, styling conventions, and dependency style.
- Use free or open-source map tiles (such as OpenStreetMap via Leaflet.js in a JavaFX `WebView`) with proper attribution and without paid API keys or vendor lock-in.
- Keep Java implementation clean, idiomatic Java SE / JavaFX, and well-scoped.

### Functional Requirements
1. **Reusable Component / Service API:**
   - Provide a reusable class (such as `PoiMapView` or `PoiMapViewer`) that any JavaFX component can invoke with a `Poi` instance (for example, `show(Poi poi)` or `open(Poi poi, Window owner)`), as well as overloads or options that accept related GPX data/XML/file/path and/or GeoJSON data when available.
   - If the popup window is already open, update the displayed POI and any supplied GPX/GeoJSON overlay, fit or center the map appropriately, and bring the window to the front rather than spawning duplicate windows.
   - Support setting an optional owner `Window` and a default zoom level.

2. **Optional GPX and GeoJSON Overlay Rendering:**
   - Render a related GPX track (`<trk>` / `<trkseg>` / `<trkpt>`) or GeoJSON geometry (`Feature`, `FeatureCollection`, `LineString`, `MultiLineString`, `Polygon`, `MultiPolygon`, `Point`) on the map when provided.
   - Clear or replace prior GPX/GeoJSON layers when showing a new POI without a related track/geometry so stale overlays never remain on screen.
   - When a GPX or GeoJSON overlay is present, fit the map bounds to include both the geometry and the POI marker (with sensible padding and zoom limits), or fall back cleanly to centering on the POI coordinates when no geometry is provided.
   - Support parsing/converting GPX to GeoJSON or polyline coordinates cleanly without breaking if a GPX/GeoJSON payload is null, empty, or malformed (log/handle gracefully and still show the POI marker).

3. **Small Resizable Popup Window:**
   - Open in a compact secondary JavaFX `Stage` (for example, around `480x360` or `520x400`) with sensible minimum dimensions so resizing works cleanly.
   - Ensure the map container fills available space dynamically as the user resizes the window (`BorderPane` / `AnchorPane` / responsive CSS `100%` width and height).
   - Display the POI name/title (and an indicator when a GPX or GeoJSON overlay is shown) in the window title or header/popup.

4. **Zoom In / Zoom Out and Map Navigation:**
   - Support standard map zoom controls (zoom-in / zoom-out buttons or map zoom controls, plus scroll/double-click zooming).
   - Keep `WebView` and JavaScript bridge calls safe on the JavaFX Application Thread, including handling calls made before the HTML/map page finishes initial loading.
   - Properly escape POI strings and serialize GPX/GeoJSON payloads safely when passing data into JavaScript so quotes, newlines, or special characters cannot break script execution.

### Deliverables
- The reusable JavaFX component class(es) and any required classpath resource (such as an HTML/JS map template).
- Clear usage example(s) showing how another JavaFX controller or component calls it with a `Poi` alone and with related GPX or GeoJSON data.
- Unit or integration test(s) covering coordinate handling, string/JSON escaping, GPX-to-GeoJSON/overlay preparation, and state updates, plus brief notes on any added dependencies or tile usage considerations.

---

Add a popup menu item to the Results Table named "View" that displays a separate window (View Window) for the selected row (POI) that displays the selected POI on a map using the `com.sdcote.gpxlab.ui.PoiMapView` component.

---

Fix the layout and rendering issues in `PoiMapView` (`com.sdcote.gpxlab.ui.PoiMapView`) and its map page (`poi-map.html`) so the map fills the entire resizable popup window cleanly and renders map tiles without vertical seams or clipped regions.

### Observed Problems
- In the popup window, the map/WebView renders in only part of the window (leaving blank/gray space on the right and bottom).
- A thin vertical line/seam appears through the map tiles.

### Investigation and Fix Requirements
1. **Inspect `PoiMapView.java` and `poi-map.html` (and any related CSS/layout code):**
   - Check how `Stage`, `Scene`, layout panes (`BorderPane`), `WebView` size properties (`prefWidth`, `prefHeight`, `maxWidth`, `maxHeight`, or scene dimension listeners), and HTML/CSS viewport sizing (`html, body, #map`) interact on show and window resize.
   - Check how Leaflet (`L.map`) initializes and updates when the container size changes or when `showPoint(...)` runs before or after layout completes.

2. **Ensure Full-Window Resizing:**
   - Make `WebView` expand dynamically with the `Scene` and `Stage` across initial display, window resizing, and HiDPI/Retina scaling.
   - Trigger Leaflet size recalculation (`map.invalidateSize({ animate: false })` or equivalent) when the window is shown, resized, or updated via `showPoint(...)`, without breaking marker centering or overlay bounds fitting.

3. **Eliminate Tile Seam / Clipping Artifacts:**
   - Investigate and resolve any CSS subpixel/transform/overflow/box-sizing issues or `WebView` / Leaflet tile rendering artifacts causing vertical seams or partial tile drawing.
   - Keep `ViewState`, thread safety (`Platform.runLater` / FX thread checks), Base64 script encoding, and fallback behavior for invalid GPX/GeoJSON overlays intact.

### Deliverables
- Updated `PoiMapView.java`, `poi-map.html` (and any supporting styles/helpers) fixing the layout and tile rendering issues.
- Tests or verification steps confirming full-area rendering on initial open and after resizing the popup window.

---

Investigate and fix the persistent partial/clipped tile rendering and blank/gray regions in the POI popup map (`com.sdcote.gpxlab.ui.PoiMapView` and `poi-map.html`).

### What Is Happening Now
- Even after adding `BorderPane` layout/CSS passes, width/height listeners, and `resizeMap()` in `PoiMapView`, the popup map still renders with missing/gray rectangular areas and clipped or shifted tile seams (for example, top/bottom edge tiles appearing while interior/left regions remain blank or cut off mid-tile).

### Root-Cause Investigation Requirements
1. **Inspect `PoiMapView.java` and `poi-map.html` (and any CSS/JS assets):**
   - Trace the exact lifecycle order and timing between JavaFX `Stage.show()`, `Scene` sizing, `BorderPane` / `WebView` layout passes, `WebEngine` page load completion, `showPoint(...)`, and `resizeMap()`.
   - Check how `resizeMap()` in `poi-map.html` calls Leaflet's size invalidation (such as `map.invalidateSize(...)`) and whether repeated or out-of-order invalidations, CSS 3D transforms (`translate3d`), subpixel/Retina scaling, `overflow` rules, or tile layer/pane CSS in `poi-map.html` cause JavaFX `WebView` (WebKit) to clip or skip tile paint regions.
   - Check whether `poi-map.html` disables or alters Leaflet tile/zoom/fade animations (`fadeAnimation`, `zoomAnimation`, `markerZoomAnimation`) or CSS transitions that can leave intermediate/clipped frames in JavaFX `WebView`.

2. **Fix the Rendering and Resize Behavior:**
   - Ensure the `#map` container in `poi-map.html` always fills `100vw` / `100vh` (or `100%` of `html` and `body` with zero margin/padding and `box-sizing: border-box`) and that Leaflet's container and tile layers render completely without clipped/blank bands or tile seams on initial open, POI switch, overlay toggle, and window resize.
   - Coordinate JavaFX layout/resize events with `resizeMap()` cleanly so Leaflet invalidates its size reliably without fighting animations or leaving stale/blank tile regions.
   - Preserve existing public/package signatures, `ViewState` validation, JavaFX Application Thread safety, Base64 encoding, and graceful fallback when GPX or GeoJSON overlays are missing or invalid.

### Deliverables
- Updated `PoiMapView.java` and `poi-map.html` (plus any supporting styles/tests) with a clear explanation of the root cause(s) found.
- Verification steps or tests confirming clean full-window tile rendering and resizing with and without GPX/GeoJSON overlays.

---

Update the Tag Window to support multiple POIs at one time. This allows the user to change the tags for a batch of POI records at one time. 

If multiple POI records are selected, the Tag window will not show the details of a single POI, but show the count of POI records being acted upon.

The operation of the tag window is the same for multiple POI records as for a single one. 

---

