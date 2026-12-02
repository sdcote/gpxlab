# DedupPoints

Create a task ("Dedup Points") in the GPXLab launcher menu that scans all Points of Interest (POI or "points") in the `PointOfInterest` repository and finds duplicate points. The goal of the task is to allow the user to identify and merge duplicate POI records in the `PointOfInterest` repository.

When selected, the task shall present the user with a parameter dialog asking for a set of operating parameters. The parameters dialog is to contain the following options:

- A radio button named "Mode" that determines the mode of operation, either "Report Only" (default), "Interactive" or "Automatic".

All parameters are to be saved in the main configuration when the user presses the "Execute" button. The parameters are not saved when the user presses the "Cancel" button. Refer to the other tasks in the project for details on how configuration parameters are to be saved between runs.

The parameters dialog is dismissed when either the "Cancel" or "Execute" button is pressed. If the "Execute" button is pressed, the Status Dialog shall be displayed immediately, and the task shall update the status message and progress bar with each step of the task execution. The task shall update the Status Dialog frequently, opting for too much information over brevity.

If an exception or event occurs that prevents normal completion, the Error Dialog shall be displayed indicating the error.  Once the Error Dialog is dismissed, both the Error Dialog and the Status Dialog should be closed.

Any unexpected behavior or events shall generate warning log messages. Any behavior or events preventing successful completion of processing shall result in error log messages in addition to the display of the Error Dialog.

The mode of operation is as follows:

1. The entire repository is scanned for POIs with the exact same `latitude`, `longitude`, and `name` combination.
2. When a set of duplicate POIs is detected, if the task is in "Interactive" mode, a Results Panel is displayed containing a Result Table showing all the points with the same `latitude`, `longitude`, and `name` combination.  This result table is styled exactly like the Results Table in the `GetPoints` task.

   1. Immediately below the Results Table is a Status Bar that displays the details about the duplicate set containing the number of duplicates found.
   2. The user then selects an "original" record (table row) that is considered the record to be kept, with all other records being considered the duplicates.
   3. By default, the task pre-selects the oldest record (determined by the `created_at` timestamp), as it would do in automatic mode.
   4. The user can right-click on a record and "remove" it from the duplicate set. Removing the record prevents that record from being merged with the remaining records. The remove operation is accessed via a pop-up menu when right-clicking the row.
   5. The Results Panel shall contain "Cancel", "Next" and "Merge" buttons. The "Cancel" button allows the task to be aborted. The "Next" button skips to the next found duplicate. The "Merge" button performs a merge operation described below. The "Merge" button is disabled until a record is chosen.
3. When in "Report" mode, no merge is performed, and all the duplicate sets are "Skipped," ultimately just generating statistics for the processing results.
4. When in "Automatic" mode, the oldest record (determined by the `created_at` timestamp) is automatically selected as the "original" record that is to be kept. All other records will automatically be merged (described below) into the oldest original record.
5. When no (more) duplicates are detected, a Processing Results dialog box is displayed showing the statistics for the deduplication activity. The Processing Results dialog box shall contain the following information:

   1. Total points of interest records in the database
   2. Total duplicates discovered
   3. Total duplicates fixed
   4. Total duplicates skipped.

   The Processing Results box shall contain a "Dismiss" button in the bottom-right corner that closes the Processing Results box.

### The Merge Process

The merge process involves identifying the "original" POI record and enrolling that record in all the categories and tags of the duplicate records. Additionally, any missing column values on the original record are updated with the column values (if present) of the next oldest POI duplicate record. If none of the duplicate records contain the missing column value, the original column value shall remain empty.

Once the original POI record is enrolled into the same categories and tags as the duplicate records, the duplicate records are removed from the system. Removing a POI record from the system involves the following:

1. Removing the POI record from all categories to which it belongs. Category records should never point to a non-existent POI record.
2. Removing the POI record from all tag groups. Tag records should never point to non-existent POI records. 
3. Removing the POI record from the POI table.



---
