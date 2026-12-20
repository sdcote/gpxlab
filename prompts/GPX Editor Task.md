Create a task ("GPX Editor") in the GPXLab launcher menu on the  "GPX Functions" tab that prompts for a GPX file name and opens a GPX Editor window using Leaflet. There will be a map panel and a data panel as shown in the attached images.

The goal of this "GPX Editor" is to allow users to load GPX files and edit their data visually using the Map and Data panels.

The Parameters Dialog for the task prompts the user to load a GPX file. As with other GXLab tasks, the selected values are saved in GPXLab.CONFIG` when the user presses the "Execute" button and are not saved when the user presses the "Cancel" button.

The Map Panel displays the currently selected track, route, or waypoint on a set of openly accessible map tiles.

The Data Panel contains 5 tabs: Waypoints, Routes, Tracks, Info, and Data.

The Waypoint Tab contains the list of waypoints in the GPX file. The top portion of the tab contains a table of waypoints in the file. The bottom half of the Waypoint Tab contains two text boxes that allow the user to edit the Description and Comments of the currently selected waypoint in the waypoint table.  At the bottom of the Waypoint tab are buttons to add, delete, and edit waypoints in the waypoint list. There is a "Center" button that centers the currently selected waypoint on the Map Panel. If no waypoint is selected, the display shows all the waypoints centered in the Map Panel.

The Routes Tab shows a table of all routes at the top of the panel, followed by the selected route's name, description, and comment in three fields below the route table. There are "Add Route" and "Delete Route" buttons that add a route to the table or delete the currently selected route. Following the buttons is a table of all the route points in the selected route. Routes are read-only.

The Tracks Tab shows a table of all tracks at the top of the panel, followed by the selected track's name, description, and comment in three fields below the tracks table. There are "Add Track" and "Delete Track" buttons that add a track to the table or delete the currently selected track. Tracks are added immediately below the currently selected track, or, if no track is selected, to the end of the track table. Below the buttons is a Track Segment table showing the track segments. There are "Add Segment" and "Delete Segment" buttons that add a track segment to the table or delete the currently selected track segment. Added segments are added immediately below the currently selected segment, or if no segment is selected, to the end of the segment table. The third track segment button is the "Zoom" button, which displays the selected track segment in the center of the Map Panel and zooms the Map Panel view to show all points in the track segment. Immediately below the track segment buttons is the Track Point table showing the individual track points for the track segment along with calculated data such as length, speed, bearing, and other data based on the values in the current track point in relation to the previous track points in the list and the values of the track point itself. Immediately following the Track Point table is a set of buttons to add, delete, and edit track point data, and to center and zoom the Map Panel on the selected track point.

While the Tracks tab is displayed, the Map Panel shows all track points on the map, including the entire route between them. Each track point is depicted as an arrow pointing to the next track point in the list, indicating the direction of travel from that point to the next. The user can pan and zoom anywhere in the map. The user can select a track point on the map, which selects the corresponding track point in the Track Point table. The user can drag the track point on the map to move it to new coordinates. Moving track pointnt on the map changes the corresponding tracpoint'sts coordinates. This is a core function of this task, allowing the user to manually move track points on the map to edit the coordinates of the corresponding track point. Double-clicking a track point on the map opens an editor dialog box to change all data elements for that track point. Selecting a track point on the map shows its name and corrdinates.

The Info Tab shows a table of name-value pairs for GPX metadata. Selecting one of the metadata elements show the editable value of that elements data. THis allows the user to edit metadata for the GPX file.

The Raw Tab displays a read-only text field containing the formatted XML for the current GPX file based on the current GPX model in memory. This allows the user to see how the edits made on other screens have affected the GPX model. THe user can select any text from the Raw data view and copy it to the clipboard.

THe GPX Editor task shall have a Save and Cancel button in the lower right of the dialog box. If the user preses "Save" a file dialog box will be displayed allowing the user to save the data to a file. The default will be the input file name. If the user preses "Cancel" the GPX Editor dialog box shall be dismissed. If there is any unsaved data (the user has modified any data in the model since opening) the user is prompted to confirm the loss of updates.

---

Update the "GPX Editor" task to affect the following changes:

- All UI elements on the data panel should have the same look and feel as the rest of the application.
- Rename the "Execute" button on the parameters dialog box to "Open"
- Rename the "Cancel button on the main dialog box to "Dismiss"
- On the "Waypoints" Tab, create a popup menu on that contain the "Add", "Delete", "Edit", and "Center" menu the perform the exact same functions as the buttons on the bottom of the  tab panel and remove the buttons. The Add, delete, edit, and center functions are only accessible by right-clicking on the waypoint and chosing the option from the popup menu.
- Add a "Zoom" option to as the first (top) menu option on the waypoint popup menu that zooms into the waypoint and displays the name and coordinates for the selected waypoint.
- When the user double-clicks on a waypoint, the "zoom" option is called automatically. This is the default option for waypoints.
- In the lefthand corner of data panel, add a "Bounds"  button what zooms the Map panel view out to show all all the waypoints, route points or track points, depending on the currently active tab. THe button is disabled when showing the Info or Data tabs.
- When zoomed into a waypoint, route point, or trackpoint, then name of the point is bolded in the map to make the information easier to read.
- On the Tracks tab, if there is no value for the Name, Description, or Comments of the trail, provide a faint prompt text indicating what is to go in the field. THe user should be able to know what they can add to that field when it is blank.
- The "Add Track" and "Delete Track" buttons should be removed, and thier functionality placed in a popup menu for the track. Right clicking on a track shall allow the user to add or delete a track. THe popup menu options shall be simply named "Add" and "Delete"
- A "Zoom" popup menu option shall be added to the Track popup menu allowing the user to zoom (either in or out) to the extents of the currently selected track.
- A popup menu will be added to the track segments table and all the functionality of the "Add Segment", "Delete Segment", and "Zoom Segment buttons shall be moved to the popup menu. Remove the duplicate buttons for track segments.
- All the buttons of the Track Points table shall be moved to a popup menu on the track point table. The Add, Delete, Edit, Center, and Zoom functions are only accessible via popup menu when right-clicking the waypoint row.
- Double-clicking a track point results in zooming to the track point on the map panel. The trackpoint is labled with the name of the track in bold, appened with the segment number and the track point number, for example "Grandma Gatewood Trail (1:24)" indicating track 24 of segment 1 of the "Grandma Gatewood Trail". THe second line contains the coordinates and elevation for the trackpoint. 
- The is a defect in the current Map Panel in that moving a waypoint or a trackpoint on the map does not change the coordinates of the associated waypoint or trackpoint nor the track the moved trackpoint should represent. Since this is the main editing mechanism for wayoiunts and tracepoints, it is critical that when the user moves the waypoint or trackpoint, the corresponding points latitude and longitude are updated to reflect the ne location of the point on the map. Additionally, when moving the trackpoint, the route must be redrawn to include the new coordinate.
- The data tab shows the XML of the current GPX model with additional line feeds resulting in a blank line between each line of text. THere should be no blank lines between line of XML data.

---

Update the "GPX Editor" task to make the following changes:

- Remove the "Confirm overwrite" when pressing "Save" since the dialog box already asks to overwrite the existing file.
- When displaying the name ad coordinate for a waypoint or trackpoint, do not dispaly the elevation if the elevation is missing or a 0 value. For example if there is no elevation the title should not include " - Elevation:" nor should it display " - Elevation: 0.000000 m" 

Add the ability to undo a change when moving coordinates. For example, if the user accidentally moves a point on the map instead of panning, they can press Ctrl-Z on Windows or Cmd-Z on Mac to undo the operation. The undo function keeps a list of 99 changes (default, but configurable in the global `GPXLab.CONFIG` configuration).

---

Update the "GPX Editor" task to make the following changes:

- When a track point is selected on the map, the associated track point in the Tracks tab track point table should be selected and displayed for the user to edit. This may involve scrolling to the track point in the track point table so it is visible to the user, preferably centered in the list.
- When a waypoint is selected on the map, the associated waypoint in the Waypoints tab waypoint table should be selected and displayed for the user to edit. This may involve scrolling to the waypoint in the waypoint table so it is visible to the user, preferably centered in the list.
- The Info tab name-value table should show the entire name (the column should be sized to show the entire name) and the value column should be sized to consume the rest of the space. The field below the table that allows the user to edit the value should be roughly half the size of the tab panel, making it easy to edit multi-line values.
- When the user makes only one change and then presses undo (Ctrl-Z or Cmd-Z), the file should appear as unmodified in the UI since the only change has been undone. 
- The file should appear modified only when any value in the editor differs from the corresponding value in the file on the file system. Resetting any value to its previous value (as reflected in the last save state or the last loaded state) should result in the data in the GPX Editor appearing as unmodified.
- Any field expecting a date should present the user with a date picker so the user can easily enter dates.
- Any field expecting a time or datatime value (e.g., track points) should present the user with a date-time picker so the user can accurately enter date-time values.
- Next to the "Bounds" button on the data panel, there shall be a "Toggle Markers" button that toggles whether the direction of travel is indicated or if just a simple point is displayed. Track markers can make it difficult to see surrounding areas on the map, so the user should be able to toggle between a simple point marker and the arrow showing the direction of travel to the next waypoint.
- Next to the "Toggle Markers" button shall be a "Simplify Track" that shall call the code in the `GpxSimplifier` to simplify the currently selected track segment. It will prompt the user for "Minimum step", "RDP Maximum deviation", and "Elevation smoothing radius" in the same way as the parameters dialog box for the "Simplify GPX" task. The input for the operation is the currently loaded GPX data (as shown in the "Raw" tab), and the output shall be the currently loaded GPX model in the UI. Calling this operation shall mark the currently loaded GPX data as modified. The user shall be able to see the results of the simplification before saving the data.
- Next to the "Simplify Track" button shall be a "Get Waypoints" button that will use the logic in `AddPois` to add waypoints to the currently loaded model. When pressed, the user shall be presented with a parameter dialog box like the AddPois task, except there will be no import or output file, as both the input and output shall be the current GPX model. Calling "Get Waypoints" shall result in the GPX model being displayed as modified. This operation will never add duplicate points to the model, i.e., if a waypoint with the same name, latitude, and longitude triplet already exists in the GPX editor, it will not be added to the model. Calling this operation multiple times with the same parameters will produce the same set of waypoints in the GPX editor; this operation is idempotent.

---

Any and all values expecting a DateTime value should use the `coyote.commons.javafx.DateTimePicker` and enter the selected DateTime into the field in the correct format for the GPX specification. If only a Date is expected, then the JavaFX Date picker is to be used.

---

The DateTime picker on the "Edit Track Point" dialog should show the clear button to the right of the time entry so that everything is on one line. Making the Date field smaller is acceptable to make everything fit on one line.

Date and time entry in the "Edit Track Point" dialog should be performed in the local timezone, but the value should be stored in the timezone required by the GPX specification.

---

Double-clicking a route point zooms to that point on the map panel. The route point is labeled with the route name in bold, followed by the route point number, for example, "Grandma Gatewood Trail (14)" indicating route point 14 of the "Grandma Gatewood Trail". The second line contains the coordinates and elevation for the route point. Null and 0 elevations are not displayed.

Selecting the "Get Waypoints" button retrieves waypoints for both tracks and routes. For each route and track in the GPX file, the "Get Waypoints" function shall use all tracks and routes to determine what waypoints to retrieve.

---

When displaying data for a waypoint, route point, or track point, the marker shall contain the name, coordinates, elevation, and, on the last line, a small hyperlink named "Google" which, when clicked, opens a browser window showing the coordinates in Google Maps. The goal of this added link is to allow the user to conduct further research on the waypoint, route point, or track point using Google Maps and related resources.