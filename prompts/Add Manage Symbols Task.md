Add a "Manage Symbols" task to the "POI Management" tab of the GPXLab launcher that queries all the POIs in the PointOfInterest repository and displays a list of distinct values from the `symbol` column of the `POI` table.

All operations shall be performed through the `PointOfInterest` repository class. Do not access the database directly.

The user shall be able to search for a symbol similar to the ability to search for tags in tag management components.

---

Right-clicking on a symbol in the "Manage POI Symbols" list should allow a "Get Points" popup menu option that performs a "Get Points" that shows all the points with that selected symbol value. This performs the same action as calling "Get Points" with the symbol parameter populated with the selected symbol value. The goal is to allow the user to see which POIs have that symbol and edit them from the Get Points result table.

---

Add a "Refresh" button to the "Manage POI Symbols" dialog that conducts a new search for symbols and repopulates the list. The goal is to allow the user to refresh the list of distinct symbols in the database after the user edits a POI in another dialog box, potentially removing the sole instance of the symbol name.

---

Update the "Manage Symbols" task to provide a "Move" operation that allows all the POIs with the given symbol to be moved to another existing symbol. While viewing the results of the "Manage Symbols" task, the user should be able to right-click on a symbol value from the "Manage POI Symbols" list and select "Move" from a pop-up menu. When the Move option is selected, another dialog is displayed that lists all distinct symbol values. The user can then select one from the list and press either the "Cancel" or Move" buttons. If "Cancel is pressed, the dialog box is dismissed, and nothing happens.  If no option is selected, the "Move" button is disabled. The "Move" button is only enabled when a symbol is selected from the list. The "Cancel" button is always enabled.

When the user selects the "Move" button after having selected a symbol from the list, the task shall change the symbol value in the database for all POIs with the selected symbol value. The "Manage POI Symbols" is then refreshed to ensure no orphaned values exist on the list.

---

In the "Move POIs to Symbol" dialog, add an active search field that lets the user start typing the name of the symbol to use, and the list in the dialog only shows symbols that match that value. The match is case-insensitive, and the value in the search box can match anywhere in the symbol.

---

In the "Move POIs to Symbol" dialog, move the "Refresh" button to the bottom of the dialog box next to the "Dismiss" button and add a "Clear" button in the previous location of the "Refresh" button that clears out the filter field and shows the entire list of symbols.

---

Update the "Manage POI Symbols" live search field to match anywhere (case-insensitive) in the symbol name.

Additionally, move the "Refresh" button to the immediate left of the "Dismiss" button.

---