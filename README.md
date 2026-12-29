<p align="center">
  <img src="docs/images/Banner.jpg" width="855px" alt="Banner">
</p>

# MyPhotosphere

Capture full **360° photospheres** on Android, like the old Google Camera "Photo Sphere" mode. The sphere is stitched on your phone and saved in the standard GPano format, so Google Photos and other viewers show the 360° badge and let you drag and rotate.

**The app is available in English and Italian** (it follows your phone language; you can also choose in Options).

*Made by magen1 for the good old photosphere photographers.*

## About this project
I am not a programmer. I am just an old Pixel user who was annoyed when Google removed first Tiny Planet and then Photo Sphere. With the help of Claude, I decided to build my own solution, as close as possible to what I need, to be able to do again what I used to do back in the Nexus 4 days.

If you miss the same thing, I hope it is useful to you too.

## Features
- Introductory tutorial with animations and a practice viewfinder
- Guided capture: spherical grid of targets, level indicator, thumbnails of the shots already taken, undo of the last shot
- Portrait or landscape: rotate the phone freely before you start; the orientation is then locked until you finish or cancel
- Alignment with ORB feature matching (OpenCV) and two-band blending
- Field-of-view self-calibration, automatic cropping of partial spheres
- Optional location in the photo data (EXIF)
- Tiny Planet tool: turn and zoom the planet with your fingers
- No ads, no tracking, no network access, no Google Play Services

## Screenshots
<p align="center">
<a href="docs/images/start.jpg"> <img src="docs/images/start.jpg" width="240" alt="Start screen"> </a>
<a href="docs/images/capturing.jpg"> <img src="docs/images/capturing.jpg" width="240" alt="Capture in progress"> </a>
<a href="docs/images/tutorial.jpg"> <img src="docs/images/tutorial.jpg" width="240" alt="Tutorial"> </a>
</p>
<p align="center">
<a href="docs/images/result.jpg"> <img src="docs/images/result.jpg" width="100%" alt="Finished sphere"> </a>
</p>
<p align="center">
<a href="docs/images/tinyplanet.jpg"> <img src="docs/images/tinyplanet.jpg" width="240" alt="Tiny Planet editor"> </a>
<a href="docs/images/options.jpg"> <img src="docs/images/options.jpg" width="240" alt="Options"> </a>
<a href="docs/images/panotest.jpg"> <img src="docs/images/panotest.jpg" width="300" alt="Panorama"> </a>
</p>

## Requirements
Android 10 (API 29) or later, a rotation sensor, a 64-bit ARM phone.
Mainly developed on a Pixel 8a, and also tried on a Motorola g84, a Samsung tablet and an Oukitel phone. Other devices are untested: please report what you find.

## Installation
1. Download `MyPhotosphere-1.1.apk` from the [Releases](../../releases) page.
2. Open it on your phone. Android will ask you to allow installing apps from this source (your browser or file manager): allow it.
3. Play Protect may warn that the app is from an unknown developer. This is normal for apps installed outside the Play Store. Choose "Install anyway".
4. Open the app: a short tutorial shows how to shoot and asks for the **camera** permission.

Note: Google has announced a developer verification program for apps on certified Android devices. How it will affect apps installed outside the Play Store is still evolving, so if installation is blocked on your phone, please open an issue.

<p align="center">
<a href="docs/images/planet.gif"> <img src="docs/images/planet.gif" width="300" alt="Tiny Planet output"> </a>
</p>

## Taking your first sphere
- **The first sphere calibrates the camera by itself.** Phones report a field of view that is often too wide, so the app measures the real one while stitching. The result is saved and used for the next spheres.
- **For the first sphere choose an open place** with buildings or trees that are far away and clearly visible. Avoid rooms and walls close to you: there are too few details to match, and calibration can be poor.
- Calibration is different for every phone (for example about 0.83 on a Pixel 8a and about 0.99 on a Motorola g84). The report written after stitching shows the value found.
- **Keep the camera above one fixed spot on the ground and turn the phone in place.** A good trick is to pick a reference on the ground (a manhole, a puddle, a stain) and hold the phone hovering above it, at a steady height. Take small steps around it, so that you move and the phone does not. This matters most in narrow places (rooms, alleys, courtyards), where objects are close and even a small shift of the camera causes parallax: doubled edges and visible seams.
- **Holding the phone sideways (landscape) is recommended.**
- Wait a moment at each target until the shot is taken. Do not tilt the phone away from the circle: a shot taken while the phone is tilted or moving can leave a hole.
- Pay special attention to the sky and the ground, where it is hard to see the screen: a badly aimed shot there leaves an uncovered corner. If the thumbnail looks wrong, use the button that redoes the last shot.
- Moving subjects (people, cars, leaves) can appear doubled. Wait for them to leave the frame.
- Exposure and white balance are fixed when you start the sphere, so all photos match.
- When all targets are done the app **stitches by itself**. You can also press **Finish** earlier to stitch what you have: a partial sphere is cropped to the covered area.

## Options
**Sound after each shot** – On by default: a short beep when the shot is taken, a low double beep if the phone was far from the circle when the photo was taken and the shot has to be redone. It uses the media volume, so it is silent if that is turned down.

**Save the location** – Saves the coordinates of the place where you started the sphere into the photo data (EXIF), so Google Photos can show it on the map. The location permission is optional and is requested only when you turn this on. If you share the file you also share the position. Everything stays on the phone.

**Keep the partial photos** – If on, after stitching the single photos are copied to `DCIM/MyPhotosphere/Partials`, together with the session data (`sessione.txt`, `scatti.csv`, `risultato.txt`). Turn it **on** if you want to be able to use "Reprocess". If off, they are deleted.

**Hide the partial photos** – Stops the single photos from filling your gallery. Tap it, and in the Android picker check that you are in `DCIM/MyPhotosphere/Partials`, then press "Use this folder". It is a one-time permission. The line under the name tells you whether they are hidden.

**Watch the tutorial again** – Reopens the introduction shown the first time you start the app.

**Last session** – *Reprocess* stitches the last session again (needs "Keep the partial photos"). *Delete* frees the space used by the last session inside the app.

**Language** – System, Italian or English.

**Troubleshooting** – Closed by default. *Circle delay*: leave it at the default (200 ms) unless the circles lag behind the image on your phone, then increase it. *Technical data*: field of view, calibration and sensor of your phone, useful when reporting a problem.

## Where are my spheres?
In `DCIM/MyPhotosphere`, so Google Photos and the gallery pick them up. If you do not see the 360° badge in Google Photos, wait a minute or restart the Photos app; the badge needs the file to be fully scanned.

## Troubleshooting
- **Poor or odd sphere on the first try:** repeat it outdoors, away from walls, and keep the phone steady.
- **Hole in the sky or ground:** a shot was taken while the phone was tilted. Redo the sphere, or use "redo last shot" in time.
- **Visible seams or ghosts:** parallax from near objects (the phone moved away from its pivot point while you turned), or moving subjects. Rotate the phone on the spot and shoot in a quiet scene.
- **The app closes while stitching:** the phone may be short of memory. Close other apps and try again, and please report it with the phone model.
- **Circles lag behind the image:** increase the circle delay in Options, under "Troubleshooting".
- **Partial photos appear in the gallery:** use "Hide the partial photos" in Options.
- **Strange field-of-view values:** each phone is different; the value is re-estimated at every stitch.

## Reporting problems
Open an [issue](../../issues) with the phone model, Android version, and, if you can, the `risultato.txt` and `sessione.txt` files from `DCIM/MyPhotosphere/Partials`. They contain no photos.

## Build
Open the folder in Android Studio and press Run, or run `./gradlew assembleRelease` (release builds need your own signing key).

## License
GNU General Public License v3.0 or later. See [LICENSE](LICENSE). Copyright (C) 2026 magen1.
Third-party: OpenCV (Apache-2.0), AndroidX / CameraX / Jetpack Compose (Apache-2.0).
