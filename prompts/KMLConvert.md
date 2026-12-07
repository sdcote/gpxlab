# KmlToGpx

Create a task ("KML to GPX") in the GPXLab launcher menu that loads a KML file and converts it to a GPX file THe goal of the task is to take KML from applications that do not support GPX and convert them faithfully into GPX files.

When selected, the task shall present the user with a parameter dialog asking for a set of operating parameters. The parameters dialog is to contain the following options:

- The name of the KML file to load (Input File)
- The name of the GPX to create (Output File). 

The name of the output file is automatically suggested based on the input file name. Everytime an input file is specified, the suggested output filename is updated.

The default output filename is the input filename with the extension changed to ".gpx".

All parameters are to be saved in the main configuration when the user presses the "Execute" button. The parameters are not saved when the user presses the "Cancel" button. Refer to the other tasks in the project for details on how configuration parameters are to be saved between runs.

The parameters dialog is dismissed when either the "Cancel" or "Execute" button is pressed. If the "Execute" button is pressed, the Status Dialog shall be displayed immediately, and the task shall update the status message and progress bar with each step of the task execution. The task shall update the Status Dialog frequently, opting for too much information over brevity.

When processing is completed, the Status Dialog shall be updated showing the results of processing including any related statistics, such as point converted, etc.

If an exception or event occurs that prevents normal completion, the Error Dialog shall be displayed indicating the error.  Once the Error Dialog is dismissed, both the Error Dialog and the Status Dialog should be closed.

# Task: Implement a Standards-Compliant KML-to-GPX Converter

Before writing code, inspect the existing `com.sdcote.gpxlab` package structure, coding conventions, and logging setup so the new classes fit seamlessly into the project.

## Technical Constraints
- **Language & Build:** Java 25, Maven.
- **Dependencies:** Use ONLY existing dependencies in `pom.xml` (`io.jenetics:jpx` 4.0.1, `org.jsoup:jsoup` 1.24.1, and standard JDK 25 APIs). Do NOT add new dependencies.
- **GPX Standard:** Produce strictly compliant GPX 1.1 output using JPX (`io.jenetics.jpx.GPX`).
- **No Extensions:** Do NOT generate `<extensions>` elements anywhere in the GPX output (`GPX`, `Metadata`, `WayPoint`, `Route`, `Track`, or `TrackSegment`). All KML data must be represented using standard GPX 1.1 elements only.

## Core Requirements
Create a converter class (e.g., `com.sdcote.gpxlab.KmlToGpx`) and an immutable configuration record (e.g., `KmlConversionOptions` with sensible defaults) that converts KML input (`Path`, `InputStream`, or `String`) into a JPX `GPX` object and supports writing directly to a GPX 1.1 `Path` or `OutputStream`.

The converter must support producing `<wpt>`, `<rte>`, and `<trk>` elements together in a single GPX file, preserving all KML data insofar as the GPX 1.1 specification allows.

### 1. XML Parsing & Namespace Handling
- Parse KML using JDK `javax.xml.parsers.DocumentBuilderFactory` with namespace awareness enabled (`setNamespaceAware(true)`).
- Harden the parser against XXE attacks (disable DOCTYPE declarations and external entities).
- Support KML 2.2 (`http://www.opengis.net/kml/2.2`), KML 2.1 (`http://earth.google.com/kml/2.1`), namespace-less KML, Google extension namespace `gx` (`http://www.google.com/kml/ext/2.2`), and Atom namespace (`http://www.w3.org/2005/Atom`). Match elements by local name where appropriate so minor namespace variations do not drop data.
- Parse KML `<coordinates>` tuples (`lon,lat[,alt]`, whitespace-delimited) and `<gx:coord>` tuples (`lon lat [alt]`, space-delimited).
- Validate coordinate bounds (`lat` in `[-90, 90]`, `lon` in `[-180, 180]`) and handle missing altitudes or malformed coordinate tokens gracefully (log a warning and skip the invalid tuple rather than failing the entire file).

### 2. Document-Level Metadata Mapping (`<metadata>`)
Map top-level `<Document>` (or root `<Folder>`) elements to GPX `<metadata>`:
- `<name>` -> `metadata.name`
- `<description>` -> `metadata.desc` (sanitized to plain text; extract any HTML `<a href>` links into `metadata.link`)
- `<atom:author>` / `<atom:name>` / `<atom:email>` -> `metadata.author` (`Person`)
- `<atom:link>` -> `metadata.link` (`Link`)
- `<TimeStamp><when>` or `<TimeSpan><begin>` -> `metadata.time`
- Compute `<bounds>` (`minlat`, `maxlat`, `minlon`, `maxlon`) across all emitted waypoints, route points, and track points and set it on `metadata.bounds`.

### 3. Geometry Mapping (`<wpt>`, `<rte>`, `<trk>`)
Recursively traverse `<Document>` and nested `<Folder>` elements, tracking the folder hierarchy path for each `<Placemark>`.

- **`<Point>` -> `<wpt>` (`WayPoint`):**
  - Map `lon`, `lat`, and optional `alt` (`ele`).
  - Map `<TimeStamp><when>` (or `<TimeSpan><begin>`) to `<time>`.
- **`<gx:Track>` -> `<trk>` (`Track` with one `TrackSegment`):**
  - Pair `<when>` timestamps with `<gx:coord>` entries by index. Preserve `lat`, `lon`, optional `ele`, and optional `time` on each track point.
- **`<gx:MultiTrack>` -> `<trk>` (`Track` with multiple `TrackSegment`s):**
  - Convert each child `<gx:Track>` into a separate `TrackSegment` under the same `Track`.
- **`<LineString>` -> `<trk>` or `<rte>`:**
  - Classify `<LineString>` elements using deterministic rules configurable via `KmlConversionOptions`:
    1. Explicit `ExtendedData` hint (e.g., a `type` or `gpxType` data field equal to `route` or `track`, case-insensitive).
    2. Ancestor `<Folder><name>` heuristic (e.g., a folder named `Route` or `Routes` maps to `<rte>`; `Track` or `Tracks` maps to `<trk>`).
    3. Configurable default policy (defaulting to `<trk>`, with an option to map all `LineString`s to `<rte>`).
- **`<MultiGeometry>`:**
  - Process all child geometries recursively, inheriting the parent `<Placemark>` metadata.
  - Multiple `<LineString>` children classified as tracks become multiple `<trkseg>` elements within a single `<trk>`.
  - Multiple `<Point>` children become separate `<wpt>` elements.
  - Mixed geometries (e.g., a `<Point>` and a `<LineString>` in one `<MultiGeometry>`) emit both the `<wpt>` and the `<trk>`/`<rte>`.
- **`<Polygon>`:**
  - Controlled by a `PolygonPolicy` option (default: `AS_CLOSED_TRACK`, with options for `AS_CLOSED_ROUTE` or `SKIP`).
  - Extract `outerBoundaryIs/LinearRing/coordinates` (and optionally `innerBoundaryIs` rings as additional `<trkseg>`s) ensuring the ring is closed.

### 4. Preserving Non-Geometry KML Data Without `<extensions>`
Map all remaining `<Placemark>` metadata into standard GPX 1.1 fields:
- **`<name>`** -> `<name>`
- **`<description>`** -> Use Jsoup to:
  1. Extract all `<a href="...">` elements as GPX `<link>` entries (using the anchor text as `link.text`).
  2. Convert HTML to readable plain text (preserving line breaks for `<br>`, `<p>`, `<li>`, and `<tr>` rather than collapsing everything into one line) and store it in `<desc>`.
- **`<Snippet>`** -> `<cmt>` (when present and distinct from `<description>`).
- **`<atom:link>`** -> GPX `<link>`.
- **Folder hierarchy** -> Store the ancestor `<Folder>` path (e.g., `Trails / Day 1`) in `<type>` on `<wpt>`, `<rte>`, and `<trk>`.
- **Style / Icon mapping (best-effort):** Resolve `<styleUrl>` references against `<Style>` and `<StyleMap>` (preferring the `normal` pair). If an `<IconStyle><Icon><href>` is present, extract a clean icon name (filename without extension) and map it to `<sym>` on `<wpt>`. Ignore purely visual KML styling (colors, line widths, fill opacity) that GPX 1.1 cannot represent.
- **Additional structured fields (`<address>`, `<phoneNumber>`, `<TimeSpan>` end time, `<ExtendedData>` `<Data>` and `<SchemaData>/<SimpleData>`):**
  - Append non-empty values as clean `Key: Value` lines into `<cmt>` (or `<desc>` if `<cmt>` is used for `<Snippet>`), avoiding duplicate entries already mapped to other GPX fields.
  - Make inclusion of `ExtendedData` configurable in `KmlConversionOptions` (default: enabled).

## Deliverables & Verification
1. Implement the converter, options record, and any supporting internal parser helpers in an appropriate package under `com.sdcote.gpxlab`.
2. Write comprehensive JUnit 6 (`org.junit.jupiter`) unit tests covering:
   - A single KML file producing `<metadata>`, `<wpt>`, `<rte>`, and `<trk>` together in one GPX 1.1 file.
   - `<gx:Track>` with timestamps and elevations, `<gx:MultiTrack>`, `<MultiGeometry>` (both homogeneous and mixed), and `<Polygon>` policies.
   - `<LineString>` classification via folder names, `ExtendedData` hints, and default options.
   - HTML `<description>` sanitization with Jsoup, including `<a href>` link extraction to GPX `<link>` elements.
   - Preservation of `<Snippet>`, `<address>`, `<phoneNumber>`, `<TimeSpan>`, `<Folder>` hierarchy, `<StyleMap>`/`<IconStyle>` to `<sym>`, and `<ExtendedData>` (`<Data>` and `<SimpleData>`).
   - Strict verification that serialized GPX XML contains **zero** `<extensions>` elements and round-trips cleanly through `GPX.Reader.DEFAULT.read(...)`.
   - Edge cases: missing altitudes, invalid coordinates, empty placemarks, multiple KML namespaces, and XXE payload rejection.
3. Run `mvn test` and confirm all tests pass cleanly.

---

Add a toggle to the "KmlToGpx" task Dialog Box named "Generate Waypoint Frontmatter" that when  it is selected, generates a YAML file (named similar to the "Output GPX file" parameter except for an extension of `.yml`) that contains any `Placemark` data in the KML file. The primary goal is to convert the "Placemark" data into "waypoint" data used in the frontmatter on my Hugo articles that drive Leaflet maps. A critical element to this conversion is to translate image links from KML place marks into waypoint data my Hugo shortcodes can convert to photo waypoints in Leaflet maps and photo galleries. 

Below is an example of Hugo frontmatter intended to support various shortcodes on the site:

The following is an example of waypoints defined in the Frontmatter:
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
    images:
      - "photos/sandstone-overlook-1.jpg"
      - "photos/sandstone-overlook-2.jpg"
      - "photos/sandstone-overlook-3.jpg"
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
    marker: "custom1"
 - type: "poi"
    name: "Wildcat Mine"
    lat: 39.3752
    lon: -81.1845
    marker: "mine"
    image: "photos/wildcat-mine.jpg"
    note: "Entrance to the old Wildcat mine."
 
```

An example KML to YAML conversion is below:

```xml
<Placemark>
<name>My Photo - 8/19/25, 9:01:58AM</name>
<description><![CDATA[Location: 39.79506, -83.82863<br>
Elevation: 987.53 ft<br>
Time Created: 8/19/25, 9:01:58 AM EDT<br>
<img src="a34abcffa7ba4397d00b0cffacf28eed.jpg"><br>]]></description>
<styleUrl>#sh_ylw-pushpin</styleUrl>
<Point>
<coordinates>-83.82863,39.79506,301.0</coordinates>
</Point>
</Placemark>
```

Should be converted to the following YAML frontmatter:
```yaml
- type: "image"
    name: "My Photo - 8/19/25, 9:01:58AM"
    lat: 39.79506
    lon: -83.82863
    image: "a34abcffa7ba4397d00b0cffacf28eed.jpg"
```

This is designed to primarilly support the GaiaGPS iOS application export of KML/KMZ files that contain all photos captures with the app.
