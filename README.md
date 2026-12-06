# GameTranslator

Android English → Vietnamese game translator. This first MVP uses a movable overlay, Android's user-approved screen capture (MediaProjection), on-device text recognition (ML Kit Text Recognition), and ML Kit's downloadable translation model. The game remains visible underneath; the overlay displays the Vietnamese translation.

## Run

1. Open this project in Android Studio (JDK 17; Android SDK 35).
2. Sync Gradle and run the `app` configuration on an Android 8.0+ device.
3. Tap **Bắt đầu dịch overlay**. Grant the overlay permission, then approve Android's screen-sharing prompt.
4. Switch to a game. Drag the translation card to reposition it. Return to this app and tap **Dừng dịch** to stop capture.

The first translation may need a network connection to download ML Kit's English/Vietnamese model. OCR and translation then run on-device. Screen capture is explicitly consented to by the user and runs only while the foreground service is active.

## MVP scope / limitations

- This is a starter implementation: it currently translates recognized screen text as a single overlay card, rather than locating and replacing each individual game label.
- Secure/DRM-protected screens, some games, and OEM-specific capture restrictions may produce a blank capture. It cannot change the game's own pixels or input.
- OCR is sampled from the captured display; rapid scene changes, stylized fonts, animation, small text, or the overlay appearing in captured frames can affect results. Use the Android system capture indicator and stop action to end the session.
- Accessibility-based interaction, audio translation, selectable game profiles, and per-text bounding-box placement are not included.

## Next design steps

1. Stabilize capture and lifecycle across rotation, Android versions, and OEMs.
2. Filter/deduplicate OCR blocks and show concise translations in movable, optionally translucent cards.
3. Add language/model status, capture interval and overlay opacity controls.
4. Add a privacy screen and tests for OCR-to-translation behavior and permission denial paths.
