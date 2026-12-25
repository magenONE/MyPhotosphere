# MyPhotosphere

Capture full **360° photospheres** on Android (like the old Google Camera "Photo Sphere"), stitched on the phone and saved in the standard GPano format, so Google Photos and other viewers show them as 360°.

Cattura vere **sfere a 360°** su Android (come la vecchia modalità "Photo Sphere" di Google Camera), cucite sul telefono e salvate nel formato standard GPano.

*Made by magen1 for the good old photosphere photographers.*

## Features
- Guided capture: spherical grid, level, thumbnails of shots already taken
- Portrait or landscape (locked after the first shot)
- Alignment with ORB feature matching (OpenCV) and two-band blending
- Field-of-view self-calibration, partial-sphere cropping
- Tiny Planet tool, Italian/English, no ads, no tracking, no network, no Google Play Services

## Requirements
Android 10 (API 29) or later, a rotation sensor, 64-bit ARM phone. Developed and tested on a Pixel 8a only: other devices are untested.

## Build
Open the folder in Android Studio and press Run, or `./gradlew assembleRelease`.

## License
GNU General Public License v3.0 or later. See [LICENSE](LICENSE). Copyright (C) 2026 magen1.
Third-party: OpenCV (Apache-2.0), AndroidX / CameraX / Jetpack Compose (Apache-2.0).
