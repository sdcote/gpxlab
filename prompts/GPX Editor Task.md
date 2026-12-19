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







