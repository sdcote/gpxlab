The "Edit Point" dialog shall present a dropdown list of symbols currently in the database, allowing the user to pick an existing symbol.

THe goal of this edit is to help the user quickly locate and select an existing symbol from the PointOfInterest repositoy

The symbol dropdown shall perform as a live update selection mechanism where the user can start typing a symbol and the dialog shall start filtering the list matching any portion of the existing list of symbols. 

The user does not have to select an existing symbol and may type in a new symbol that does not exist in the PointOfInterest repository.

---

Update the "Edit Point" dialog to show  "Cancel", "Revert", "Save", and "Dismiss" buttons. All three buttons shall be in the lower-right corner of the dialog box, in the order shown above.

The title of the dialog box shall change to include an asterisk appended to the name, indicating that unsaved changes are present in the edit dialog. 

When the user presses "Dismiss", if the dialog box contains unsaved changes, the user will be asked to abandon changes. If they select "Yes," then the dialog box will be closed. If they press "No," they will be returned to the Edit Dialog box to save their changes.

The Cancel button is disabled until there are unsaved changes in the Edit Dialog box. If the user presses the "Cancel" button, the Edit Dialog box will be dismissed without confirming the saving of unsaved data.  This is operationally the same as the user pressing the "Dismiss" button with unsaved data and subsequently pressing "Yes."

The "Revert" button shall revert all data to its last saved state, disabling the "Cancel" button since there are no unsaved changes in the Edit Dialog box.

The save button shall operate as before, updating the point of interest in the database.

---

The buttons on the Edit Dialog box are too close to the right and bottom edges of the dialog box. There should be the same amount of padding to the right and bottom of the buttons as there are with other components in the dialog box. There should be a uniform margin around the entire inside of the dialog box edges so components do not "bleed" into the edges of the dialog box.

---

The last update increased the padding between the edit panel (left and top margins) and the map tile panel (top and right margins).

It appears that the edit panel and map tile panel are too far from the edges of the dialog box. They should be reverted to their original offsets from the left, top, and right edges. The buttons should share the same original margins with the left and bottom edges of the dialog box.

---

Align the button to the right side of the dialog box.

---

On the Edit Dialog box, swap the positions of the Comment and Description fields so that the Description field comes before the Comment field.

---





Update the Edit Dialog box to improve its tagging capabilities.

Just below the search box, there shall be a scrollable list of tags populated with all the tags currently defined in the PointOfInterest repository. The size of the scrollable list should be large enough to show only 3 tags at a time.

Display the current scrollable list of tags applied to the point being edited below the search box for the tag.

The goal of the update is to allow the user to begin typing tag names to find an existing tag to select for adding to the POI.