# Zen Android

Unofficial, noncommercial Android companion for desktop Zen, built with GeckoView and Mozilla Application Services. Zen artwork and icon credits are in [NOTICE.txt](app/src/main/assets/NOTICE.txt).

## Build and test

Use JDK 21, Android SDK Platform 37 and the included Gradle wrapper.

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug
```

Open the tab counter to see Essentials, pins and open tabs. Swipe horizontally across Essentials or the tab list to switch Spaces. The Space heading uses the linked Container icon and the background takes its gradient colors from Zen. Use the page menu to pin a tab or add it to Essentials. Long-press New Tab to pick a Container. Site logins stay isolated by Container. The Settings gear opens Space, Container, bookmark and history controls.

## Mozilla Sync

Open Settings → Mozilla Sync. Sign in with the Mozilla account used on desktop Zen, or select Pair with desktop Zen and scan the QR from firefox.com/pair. QR scanning uses Google Play services. Restart in the login header starts a new authorization attempt. Passkey availability depends on the Android credential provider.

This preview uses the [public Firefox for Android OAuth client](https://github.com/mozilla-firefox/firefox/blob/main/mobile/android/fenix/app/src/main/java/org/mozilla/fenix/components/FxaServer.kt). Mozilla may display Firefox for Android at sign-in. This project has no dedicated client registration or official support from Mozilla or Zen. OAuth state is kept in Android Keystore-encrypted storage. Sign-in uses an isolated Gecko session limited to accounts.firefox.com.

After the first successful **Sync now**, automatic sync runs on launch, when returning after five minutes, and after browsing changes while the app stays open. Turn it off in Mozilla Sync to use only manual refresh. Tap Zen Spaces there to refresh only the desktop layout.

**Sync now** shares open web tabs across Spaces and fetches other devices’ tabs. Send to device appears in the page menu. Enable Spaces sync on desktop Zen first. The app reads [Zen’s Spaces v3 collection](https://github.com/zen-browser/desktop/tree/dev/src/zen/sync) for Spaces, Containers, pins and Essentials and can add new pins and Essentials to existing desktop-linked Spaces. Local Space creation, renames, removals, ordering, folder structure, split views, bookmarks and history do not propagate to desktop. Container cookies stay on device. Signing out leaves local browsing data and imported Spaces on the phone.

Tests cover account origins, QR validation, WebAuthn permissions, local data migration, account isolation, shortcut reconciliation and Mozilla Sync record interoperability. End-to-end verification requires a Mozilla account and desktop Zen.
