# LoadPoints

Create a task ("Load Points") in the GPXLab launcher menu that loads a GPX file containing waypoints (`wpt`nodes) and adds them to the `PointOfInterest` repository. The goal of the task is to represent the main bulk import path of points of interest into the main PointsOfInterest repository.

When selected, the task shall present the user with a parameter dialog asking for a set of operating parameters. The parameters dialog is to contain the following options:

- The name of the GPX file to load
- The optional name of the "Region" (e.g., State) to assign to every point
- The optional name of the "Symbol" to assign to every point
- An optional list of "Tags" to be applied to every point. Any number of tags can be specified.
- An optional list of "Collections" the point should be added to. Any number of collection names can be specified.

All parameters are to be saved in the main configuration when the user presses the "Execute" button. The parameters are not saved when the user presses the "Cancel" button. Refer to the other tasks in the project for details on how configuration parameters are to be saved between runs.

The parameters dialog is dismissed when either the "Cancel" or "Execute" button is pressed. If the "Execute" button is pressed, the Status Dialog shall be displayed immediately, and the task shall update the status message and progress bar with each step of the task execution. The task shall update the Status Dialog frequently, opting for too much information over brevity.

When processing is completed, the Status Dialog shall be updated showing the results of processing:

- Number of records read in
- Number of points saved in the `PointOfInterest` repository.

If an exception or event occurs that prevents normal completion, the Error Dialog shall be displayed indicating the error.  Once the Error Dialog is dismissed, both the Error Dialog and the Status Dialog should be closed.

Task execution involves:

1. opening the specified file
2. reading through the file and iterating over each waypoint node
3. Adding the waypoint as a new point of interest in the `PointOfInterest` repository using that class's static methods to interact with the dynamic data behind the repository.

For each waypoint `wpt`:

- Save the  latitude( `lat` attribute)
- Save the longitude (`lon` attribute)
- Save the elevation (`ele` node), if present.
- Save the name (`name` element)
- Save the comment (`cmt` element)
- Save the description (`desc` element)
- Save the symbol (`sym` element) if a symbol is not provided in the parameters. The symbol parameter overrides the value in the `wpt` node.

Comment and Description text should translate XML character representations into standard text characters. For example, `&#10;` should be converted to the line feed character, and  `&amp;` should be converted to the "&"  (ampersand) character.

Comment and Description text should translate HTML into standard text characters or strip HTML if it does not represent a character. For example, `&nbsp;` should be converted to the space character, and  `&amp;` should be converted to the "&"  (ampersand) character. Symbols like `&reg;` — Registered trademark (`®`) shall be converted along with Reserved HTML Syntax Characters, Punctuation & Typography, Whitespace and Layout, Currency and Math, and Arrows. All other HTML that does not unambiguously translate into plain text shall be stripped from the value.

Generate a unique identifier for each point added.

Every waypoint is to be added to the PointOfInterest repository. There shall be no attempt to update existing waypoints. Deduplication shall be handled separately. Multiple runs on the same file will result in duplicate endpoints.

If any waypoint contains GPX extensions, the `<extensions>.<gpxx:WaypointExtension>.<gpxx:Categories>.<gpxx:Category>` should be considered a Collection Name. The value of the `Category` node shall cause the task to ensure that a collection with that name exists and that the point is added to that collection. This is true even if one or more "Collections" are provided in the parameters dialog. In such cases, the point will be added to both the specified collections and the one specified in the Category extension node. 
The category should also be used if the extension is specified without the namespace: `<extensions>.<WaypointExtension>.<Categories>.<Category>` .

Values in the `apt.sym` node shall be normalized in that if a URL is found in the `sym` (symbol) field, the base name of the resource is to be used as the symbol name. For example, if this is encountered in a `wpt` node:
`<sym>http://maps.google.com/mapfiles/kml/shapes/cycling.png</sym>`
the symbol name should be normalized to `cycling`, with the rest of the URL discarded. Note that file extensions (like `.jpg`) should be removed from the resource name.

Any unexpected behavior or events shall generate warning log messages. Any behavior or events preventing successful completion of processing shall result in error log messages in addition to the display of the Error Dialog.

---

Update the `LoadPoints` task to recognize regions in any waypoint GPX extensions. The `<extensions>.<gpxx:WaypointExtension>.<gpxx:Address>.<gpxx:State>` should be considered the `region` for the waypoint and take prescedence when setting the region of the POI. The `region` should also be used if the extension is specified without the namespace: `<extensions>.<WaypointExtension>.<Address>.<State>` .

---

### LoadPoints - Batch mode

Update the `LoadPoints` task to allow the user to select a directory as well as a file name. If a user selects a directory, LoadPoints loads all the GPX files in that directory and processes all the file as one batch.

The batch load is NOT recursive. Only the specified directory is to be processed. Subdirectories of the specified directory are not to be processed. THis implies that only one directory is processed at a time and that the user will move any files out of that directory after it has been loaded.

#### Auto Tagging

When in batch mode, the `LoadPoints` task shall use the base name of the file to create tags that are applied to the loaded points in that file.

The base names of the files (path and extenstion are excluded) are used to generate Tags that are applied to the points loaded from that file. The base file name is parsed into separate tokens. Tokens are strings delimited with spaces, underlines, hyphens, parentheses (open and closed), or dashes.

All open and closed parentheses are to be stripped from the token before any processing checks. A token of "(1)" should be evaluated a simply "1". A token of "(revised)" should be evaluated as "revised".

Single quotes and apostrophes are to be stripped from tags. The token "Henry's" should be normalized to "Henrys"

All tokens are to be capitalized. THe first letter of all tokens shall be upper-case and all subsequent characters are to be lower-case.

Tokens representing english language articles like "a" and "the" are ignored.

Tokens representing english language prepositions like "of", "at", and "in" are ignored.

Numbers, by them selves, are not to be used as tokens. For example, a token of "(1)" should be evaluated at "1" since parentheses are stripped from the token as the fist step in processing. since the token of "1" is a numeric, is is not to be used as a token.

Single characters are not to be considered tokens. Tokens are always two or more characters.

Punctuation and special characters are not to be considered tokens. 

Any token containing more than one decimal point shall not be considered a numeric. 

Tags derived from tokens are to be added to the token database only if they do not exist. There shall never be duplicate tokens in the global collection of tokens. This implies that before a token is added to the database of tokens, it is checked to see if it already exists. If the token does not exist in the system, it is added. If the token already exists, the existing token is used.

The following list of words (case-insensitive) are not to be used as tokens:

- Area
- Areas
- GPX
- Region
- Regions
- List
- Lists

#### Auto Regions

If the `LoadPoints` task is running in batch mode, it will use the tokens of the base name of the file currently being processed to discover the region for the point and if there is no region assigned in the GPX `wpt` element shall use that discovered region token to update the region of the POI.

State names (case insensitive) and two-letter state abbreviations (case-sensitive) are used to populate the "Region" for the point and are not to be used as a tag. If the base  name of a file contains the tokens "maine" or "ME" the batch mode shall recognize that file as contaning points for the region of "Maine" and use that state as that points `region`. State names must NOT override state names found in GPX extensions. If a GPX `wpt` element contains `<extensions>.<gpxx:WaypointExtension>.<gpxx:Address>.<gpxx:State>` that `State` value should be used and not the token discovered in the base name of the file.

---



