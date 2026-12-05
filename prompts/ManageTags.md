# Manage Tags

Create a task ("Manage POI Tags") in the GPXLab launcher menu that opens a full-featured tag editor using the `PointOfInterest` repository as the source and destination of all programmatic tag operations. The goal of this task is to allow the user to completely manage tags assigned to Points of Interest (POI).

When selected, the task shall present the user with a Tag Manager dialog that represents the sole interface between the user and the tags stored in the `PointOfInterest` repository.

The top of the dialog box is a text field (Search Box) that allows the user to search for tags.

Immediately below the search box is a list of tags (Tag List) that the user can operate on.

Initially, the Tag List shows all tags defined in the system.

When the user starts typing text in the search box, the tags listed in the Tag List change to  list only those tags matching the search criteria in the search box. With every character that changes in the search box, the search criteria presently in the box is applied to the list of tags in the system, and the list only shows matching tags. If no tags in the system match, the tag list remains empty.

Text in the search box matches on partial completion starting from the left of the tag. When the user enters "a", all tags beginning with the letter "a" (case-insensitive) are displayed.  When the user enters another letter, only tags beginning with those two letters (case-insensitive) are displayed in the tag list.

Wildcards are supported in the search. If the user enters '*' - any number of characters will match. If the user enters a '?' character, only a single character is wildcarded. This allows the user to search for 'b\*tr?mp' to find "BoatRamp" - the '\*' matches "oa" (multiple characters) and the '?' matches the single 'a' character. This is the primary wildcard use case. Others may be added later, so the wildcard design should allow more complicated wildcard syntax.

Next to the search box is a button labeled "Add". This button adds the current value of the search box into the system as a new tag. This button is only enabled when there is text in the search box, the search does not contain any wildcards, and the tag list is empty.

The add operation cannot add duplicate tags. A search must be conducted prior to adding the tag to ensure the tag is unique and does not already exist in the system.

A tag must never contain wildcard characters. The add operation must check before adding a tag and present the user with a message that the given tag contains illegal characters.

Tags in the tag list can be selected. Multiple tags in the list can be selected. Right-clicking on any of the selected tags displays the tag list popup menu.

The tag list popup menu shall contain an option to delete the selected tags. The user is prompted to confirm the deletion of tags from the system. If multiple tags are selected and the delete option is chosen, the user will be shown the count of tags about to be deleted. For example, "Delete (5) tags?" Once confirmed, the tag(s) are immediately removed from the system through the `PointOfInterest` repository.

left-clicking on a tag unselects all selected tags in the tag list.

left-clicking while selecting the command key on Mac or the Control key on Windows allows for multiple tags to be selected.

Left-clicking while pressing the shift key allows a range of tags to be selected.

Right-clicking on a single tag unselects all other selected tags and displays the popup menu using just that tag as the target of the operation

Pressing the escape key unselects all selected tags in the tag list.

The `PointOfInterest` repository must ensure referential integrity and remove all tags from POIs before completely removing a tag. There must not be tag records in the repository for deleted tags.

The Tag Manager dialog box shall include a "Dismiss" button in the lower-right corner, allowing the user to close it.
