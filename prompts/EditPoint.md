# Edit Point

# Task: Create a Reusable `EditPoint` JavaFX Dialog Box in GPXLab

Build a reusable JavaFX dialog box (`EditPoint`) in the GPXLab application that allows any component to open a dialog for editing all aspects of a Point of Interest (POI) / waypoint.

## Core Requirements

1. **Reusable Dialog API**
   - Expose a clean, reusable JavaFX dialog component/controller that accepts a POI identifier or `PointOfInterest` instance and can be invoked from any view or controller in GPXLab.
   - Support modal or owner-window attachment appropriate to the existing JavaFX UI architecture in GPXLab.

2. **POI Fields & Multi-Line Text Editing**
   - Expose all editable fields of the POI to the user (such as name, coordinates/latitude/longitude, elevation, symbol/type, timestamps, and any other POI attributes present in the domain model).
   - Provide scrollable multi-line text areas (`TextArea` inside a scroll pane or built-in scrolling) for both **Comment** and **Description**.
   - Ensure both Comment and Description support standard multi-line editing and clipboard operations (cut, copy, paste, undo/redo) as expected in a basic text editor.

3. **Map / Point Preview (`PoiMapView`)**
   - Display the point data alongside a map/view panel using or matching the existing reusable `PoiMapView` component.
   - Keep the map preview synchronized with coordinate edits (and/or allow point positioning if supported by `PoiMapView`).

4. **Categories and Tags Management**
   - Allow the user to add a point to any number of **categories** and remove categories as appropriate, respecting GPXLab's category semantics.
   - Allow the user to add and remove **tags** on the point.

5. **Action Buttons & State Semantics**
   - Include **Cancel**, **Revert**, **Save**, and **Dismiss** controls in the lower button bar/ring of the dialog box:
     - **Cancel:** Discards current unsaved edits (after confirmation if dirty) and closes the dialog box.
     - **Revert:** Discards current unsaved edits (after confirmation if dirty), reloads the POI from the `PointOfInterest` repository, resets dirty tracking, and keeps the dialog open.
     - **Save:** Persists the current state of the POI (including fields, multi-line comment/description, categories, and tags) to the `PointOfInterest` repository, updates baseline state, and keeps the dialog open (matching the non-closing save/apply behavior).
     - **Dismiss:** Closes the `EditPoint` dialog box (after confirmation if unsaved changes are present).

6. **Unsaved Changes Confirmation ("Are You Sure" Pattern)**
   - Track whether any form field, multi-line text area, category assignment, or tag differs from the last saved/loaded state.
   - When the user triggers **Cancel**, **Revert**, or **Dismiss** while unsaved changes exist, display a confirmation prompt warning that unsaved changes will be lost if they continue, proceeding only if confirmed.

7. **"Get Points" Results Table Context Menu Integration**
   - In the **Get Points** results table popup/context menu, add an **Edit** menu item positioned immediately below the **View** menu item.
   - Selecting **Edit** opens the `EditPoint` dialog for the selected POI and refreshes/reflects saved updates in the table as needed.

## Verification & Testing
- Add unit and/or JavaFX UI tests covering dirty-state detection, confirmation prompts on Cancel/Revert/Dismiss with unsaved changes, Revert reloading from the `PointOfInterest` repository, Save persistence, tag/category updates, and multi-line comment/description editing.
- Inspect existing `PoiMapView`, `PointOfInterest` repository, and Get Points table context menu code in GPXLab before implementing so naming, conventions, and threading (JavaFX Application Thread vs. repository I/O) align with the codebase.

---

