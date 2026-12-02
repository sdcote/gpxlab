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
