# Nexa AI — Native Android

Premium Jetpack Compose Android starter. Package: `com.nexa.ai`.

## Included
- Premium dashboard with gradient hero and elevated tool cards
- Chat interface with local preview reply (not a live AI connection)
- Session activity screen
- Dark/light appearance toggle
- Bottom navigation
- Min SDK 23; designed to run on Android 10+

## Build
Open in Android Studio with JDK 17, sync Gradle, then Build > Build APK(s).

## Live AI status
The current chat is a UI preview. No AI provider is connected yet. Add a secure backend endpoint before enabling live responses. Never embed a private provider API key in the APK. Image analysis and voice require separate backend/provider integrations and runtime permissions.

## Roadmap
1. Connect secure AI backend and streaming chat.
2. Persist conversations locally and add search/delete.
3. Add image upload/analysis flow.
4. Add translation and writing/study modes.
5. Add voice input/output with permission handling.
6. Add automated Android build and device testing.
