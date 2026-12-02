# Points of Interest



Create a GPXLab task "Add POIs" that operates similarly to other tasks ("Sanitize GPX" and "GPX Simplifier"). The goal of this task is to enrich a given GPX file with one or more points of interest (POI) waypoints retrieved from external POI data sources.

The Add POIs" task will use any of a multiple set of POI data sources that implement the `PoiSource` interface. This allows the use of multiple data sources and enables the addition of new ones to the task with minimal code changes. Many `PoiSource` implementations will use REST API calls. Some will use local database connections; others still will use repository abstractions. The `PoiSource` interface shall be defined to allow proper configuration, connection, execution, and, finally, cleanup processing.

The "Add POIs" task shall present the user with a parameter dialog asking for a GPX filename and a series of checkboxes indicating which set of POI waypoints to look up (representing `PoiSource` instances supported by the task) and include in the GPX file. The parameters dialog will also include a numeric value indicating a margin around the track's bounding box to expand the POI search across various data sources. This is a floating-point value indicating the number of kilometers to extend the search north, south, east, and west of the bounding box of the track in the GPS file. The default is 1.5 kilometers from the trail.

The connection parameters for services that require an API key are stored in the global JVault instance for the application (gpxlab.vault).

Results of processing will be written to a file with the "-POI" appended to the basename of the file in a manner similar to that in the "Sanitize GPX" and "GPX Simplifier" tasks. The source file shall never be modified.  As in the other tasks, the output file shall be specified by the user, with the task calculating a recommended output filename every time the user selects (e.g., "browses") a new GPX file to read.

Once the parameters dialog is dismissed, either the "Cancel" or "Execute" button is pressed. If the "Execute" button is pressed, the Status Dialog shall be displayed immediately, and the task shall update the status message and progress bar with each step of the task execution. The task shall update the Status Dialog often, opting to provide too much information over brevity.

If an exception or event occurs that prevents the normal completion of a fully enriched output file, the Error Dialog shall be displayed indicating the error. No data is to be written to the specified output file. Once the Error Dialog is dismissed, both the Error Dialog and the Status Dialog are to be dismissed.

The "Add POIs" task shall store all parameters present in the dialog box in the global configuration file when the "Execute" button is pressed, just as the other Tasks do. This shall allow the user to rerun the task with the same parameters multiple times without having to re-enter them each time. No parameters are saved in the global configuration if the user presses the "Cancel" button.

Prioritize successful completion over performance. It is acceptable to throttle requests and make the user wait rather than risk overloading the servers and causing the entire task to fail.

The first `PoiSource` created is OpenStreetMap (Overpass API) using OverpassQL.

Add a parameter to the "Add POIs" Parameter Dialog that controls whether unnamed POIs from any `PoiSource` are added. The parameter is set to "false" (unchecked) by default. The "Add Anonymous POIs" parameter allows any POI retrieved from a `PoiSource` without a name to be added to the GPX file. By default, the parameter is unchecked, and no POI retrieved from a `PoiSource` without a name (an anonymous POI) is added to the GPX file. The goal is to ignore unnamed POIs unless specifically directed by the user. 





Add another `PoiSource` the user can select from the "Add POIs" parameter dialog that retrieves POIs from OpenTripMap API.



Add another `PoiSource` the user can select from the "Add POIs" parameter dialog that retrieves POIs from the National Park Service API:

- #### [amenities](https://www.nps.gov/subjects/developer/api-documentation.htm#/amenities) Retrieve the amenity types (accessible restrooms, fire pit, picnic area, etc.) available in national parks.



| **Source**                       | **Primary Waypoint Types**                                   | **Access Method**                                         | **Auth / Cost**                           |
| -------------------------------- | ------------------------------------------------------------ | --------------------------------------------------------- | ----------------------------------------- |
| **OpenStreetMap (Overpass API)** | Trailheads, viewpoints, shelters, water sources, peaks, campsites, waterfalls | REST API (Overpass QL) or Overpass Turbo web UI           | Free, no key required on public instances |
| **USGS GNIS**                    | Official US peaks, ridges, falls, springs, arches, valleys, gaps | Web search or bulk flat-file downloads                    | Free, no key                              |
| **Recreation.gov (RIDB API)**    | Federal trailheads, campgrounds, ranger stations, permit entries | REST API (`ridb.recreation.gov/api/v1`) or bulk downloads | Free API key required                     |
| **National Park Service API**    | NPS places, visitor centers, campgrounds, parking lots, alerts | REST API (`developer.nps.gov/api/v1`)                     | Free API key required                     |
| **OpenTripMap API**              | Scenic, natural, and historic POIs with descriptions and Wikidata links | REST API (bounding box, radius, autosuggest)              | Free tier / paid plans, API key required  |
| **MediaWiki Geosearch**          | Geotagged Wikipedia articles (historic sites, landmarks, natural features) | REST/Action API (`list=geosearch`)                        | Free, no key                              |





Generate an abstract POI Repository class (`com.sdcote.gpxlab.data.PointOfInterest`) that acts as an interface to an underlying H2 database of `POI` entries. The goal of this abstract class is to make dynamic data available to code without complex database syntax. The developer only needs to reference the static `PointOfInterest` class and call static methods to add or retrieve data from the underlying POI inventory.

Look in the `../navista/src/main/java/com/sdcote/data` directory for examples in creating a static repository class. That package contains the `Location` and `SoftwareLicense` repositories (each extending `AbstractRepository`) to make interacting with those data sets easier for coders.

Copy that design and apply it to a `PointOfInterest` database (stored in the `db/` directory off the root of the current working directory), enabling storage and retrieval of all `POI` records.
The database schema should support storing and retrieving records from the OpenStreetMap Overpass API in support of a standard GPX `<wpt>` record.





POI Data for Download:
http://www.poi-factory.com/poifiles

https://scrap.io/poi-database-dataset-solutions

https://geodataviewer.com/blog/overture-maps-complete-guide

**USGS GNIS (Geographic Names Information System):** Downloadable by state or nationally through The National Map Download Application. It is a clean, flat dataset for official US topographic names (arches, basins, falls, gaps, ridges, springs, summits) that pairs well with local SQLite or H2 indexing.

**GeoNames Dumps:** Daily extracts are available at `download.geonames.org/export/dump` as a worldwide file (`allCountries.zip`) or individual country files (such as `US.zip`). Records are classified by feature class and code (for example, class `T` for hypsographic/mountain features and class `H` for streams, lakes, and waterfalls), making local filtering straightforward.