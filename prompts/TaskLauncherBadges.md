# Task Launcher Badges

Update the `com.sdcote.gpxlab.LauncherApp` and the design of Tasks launched by the GPXLab task launcher in that it supports placement of an SVG badge image to the left of the label on all task launcher buttons. The goal of this update is to allow the developer to specify a custom image on every button of the launcher so that the user can easily find the task they are looking for without reading every button.

All graphics shall be an SVG that the developer will create and maintain.

Buttons shall be stored in the `badges/` directory; `src/main/resources/badges` in the project directory structure

The button graphic shall be appropriate to the button's size. While the button graphics are an SVG, they should be scalable to any size required by the launcher.

A default SVG is to be created for all buttons to use initially. It should be appropriate for the project and for the application's main purpose: managing GPX files. This default badge should be stored in a file named `src/main/resources/badges/default-badge.svg`. 

Additionally, all buttons should be able to be different colors. The developer should be able to assign different colors to each button to further distinguish them and to visually group buttons related to the same set of functions.

Buttons should retain the existing color scheme unless other colors are specified. 



---

The placement of the button badge shall be on the left side of the button, with equal padding around the top, bottom, and left of the badge graphic from the edges of the button. The location of the label text shall have no effect on the placement of the badge graphic. All buttons have the badge located in the same place relative to their button.  For example, if the badge graphic is 10 pixels from the left edge of the button, all buttons will have their respective badge graphics 10 pixels from the left edge of their buttons 

The remaining space on the button shall be used for the button label, which shall be centered within that space.