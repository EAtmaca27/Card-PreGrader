# Card-PreGrader

Card-PreGrader is an Android app that measures the centering of Pokémon cards
using your phone's camera. It provides preliminary measurements and an estimate
of the highest PSA grade allowed by centering; it does not replace professional
grading.

## Features

- **Photo mode:** Capture a photo at the highest resolution available to other
  apps on your device, then measure from the still image.
- **Live mode:** Measure in the camera preview while compensating for hand
  movement relative to the card.
- **Import:** Load existing images from your gallery and rotate them if needed.
- **Automatic capture:** Take a photo when the card is in frame and the phone
  is level and still. For two-sided measurements, the app waits for you to turn
  the card over before capturing the other side. This feature can be disabled
  in Settings.
- **Measurement guide:** Measure the right, left, top, and bottom edges, doing
  the outer edge before the inner edge on each side.
- **Controls:** Tap the screen or press Volume Up to save a measurement line.
  Press Volume Down to undo the previous step.
- **Saved measurements:** Progress is saved after each step so you can resume
  from **Measurements**. Photos and result images are also saved in your
  gallery under `Pictures/Card PreGrader`.
- **Centering results:** View centering in millimeters and percentages, along
  with the highest PSA grade the centering measurement allows.
- **Gallery and designs:** Browse saved cards in the **Pregrader** and
  **Centered Cards** folders. Choose from **Measuring Tool**, **Color Tiles**,
  or **Modern Classic** designs, each available in light and dark modes.
  In **Color Tiles**, choose an element when saving a card.

## Requirements

- Android 10 or newer

## Build and test

- Run measurement module tests: `./gradlew :measure:test`
- Build the debug app: `./gradlew :app:assembleDebug`
- Run instrumented tests on a connected device: `./gradlew :app:connectedDebugAndroidTest`

## Project structure

- `measure/` contains the measurement calculations and image tracking, without
  Android dependencies.
- `app/` contains the Android UI and camera functionality.
- Each design uses a style containing its `cg` attributes in
  `app/src/main/res/values/styles.xml` and an entry in `Designs.kt` that
  specifies its layouts.

Fonts used by the app include IBM Plex Sans, Gabarito, Figtree, and Instrument
Sans. They are licensed under the SIL Open Font License; license texts are in
`app/src/main/assets`.
