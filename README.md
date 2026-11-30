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

### Sanitizer
Choose **Sanitize GPX**, select a readable file and one or more sanitizers, then click **Execute**. Each file selection suggests a sibling `-sanitized.gpx` output; the output path can be edited. Existing output requires overwrite confirmation. Executed parameters are saved in `.gpxlab` and restored next time; canceling does not save changes. Selecting metadata removal also removes the `creator` attribute; because GPX 1.1 requires that attribute, this output is intentionally not strictly GPX 1.1 compliant. To add a sanitizer, implement `ISanitizer` and register it in `SanitizeGPX`.

### GPX Simplifier
Choose **GPX Simplifier** to reduce track points using minimum step distance, centerline tolerance, and elevation smoothing settings. Selecting an input suggests a `-simplified.gpx` output; you can change it and confirm before overwriting an existing file. Executed settings are remembered in `.gpxlab`; canceling does not save them.

### POI Repository
`com.sdcote.gpxlab.data.PointOfInterest` stores standard GPX 1.1 waypoint fields in one H2 `poi` table. Each inserted record receives a generated database ID; callers can insert, update, find by ID, find by exact latitude/longitude, search an inclusive northwest/southeast bounding box, count, and delete records. Multiple links are retained in the single `link` column. Add POIs caches every retrieved waypoint by exact coordinates by default, including unnamed points excluded from the output GPX; a later result at the same coordinates replaces the earlier cached waypoint. Clear **Cache Retrieved POIs in Repository** to disable caching for that run. Cache failures abort the operation and prevent publication of the output file.

The H2 database is created at `./db/PointOfInterest` relative to the process working directory; tests or other callers can select another database base path with `PointOfInterest.setDatabasePath(Path)`. On first use, the repository migrates waypoint XML from the previous POI schema, then drops its old tag table and every other table in this dedicated database. The new schema has no columns for OSM identity, arbitrary OSM tags, or GPX extensions; those values are not retained by migration. `PointOfInterest.shutdown()` closes the pool, and subsequent calls reopen the same configured database.

## Build & Run
Build with Java 25 and `mvn clean package`, then run `java -Dvault.password=YOUR_PASSWORD -jar target/gpxlab-0.1.jar`. The executable JAR includes runtime dependencies and JavaFX native libraries for the platform on which it was built; build separately for other platforms.

## Summary
GPXLab is a JavaFX application that allows you to sanitize and anonymize my GPX files so I can turn them into routes that I can share with others. It is a set of personal utilities that I use for my personal outdoor activities.