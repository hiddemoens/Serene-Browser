# Zen Android

Unofficial, noncommercial Android companion for desktop Zen, built with GeckoView and Mozilla Application Services. Zen artwork and icon credits are in [NOTICE.txt](app/src/main/assets/NOTICE.txt).

## Build and test

Use JDK 21, Android SDK Platform 37 and the included Gradle wrapper.

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug
```

Open the tab counter to see Essentials, pins and open tabs. Swipe horizontally across Essentials or the tab list to switch Spaces. The Space heading uses the linked Container icon and the background takes its gradient colors from Zen. Use the page menu to pin a tab or add it to Essentials. Long-press New Tab to pick a Container. Site logins stay isolated by Container. The Settings gear opens Space, Container, bookmark and history controls.

## Settings and Private

Settings groups browser and website themes, per-Space color overrides, Essential density, address bar position, search, startup, media, zoom, tracking protection, cookies, HTTPS, local history and site behavior. Pages fill the available screen. Scroll down to hide the floating address bar and return to the top to show it. Pull down at the top and release to refresh. The numbered tab button opens the overview. A mask beside the address identifies Private browsing.

The floating bar, page menu and Space background share desktop Zen’s colors and texture. Choose **Settings → Appearance → Texture → Space default** to follow the desktop texture and strength. Choosing None, Grain, Sand, Denim or Tweed overrides texture on this device for the current Space.

The page menu includes Find in page and a desktop-site override. HTTP and HTTPS links can open in Zen Android when selected in Android’s default apps.

Private is the last Space. Swipe left from the last regular Space to enter. On a private page, open the tab overview and swipe right to leave. Private tabs run in a separate, temporary Gecko context. They are excluded from tab restoration, local history, the icon cache and Mozilla Sync. Leaving closes all private sessions and requests that Gecko clear their context. Private browsing does not hide traffic from websites or network operators.

GeckoView supports Android autofill. Browser passkey access depends on credential-provider approval.

## Mozilla Sync

Open Settings → Mozilla Sync. Sign in with the Mozilla account used on desktop Zen, or select Pair with desktop Zen and scan the QR from firefox.com/pair. QR scanning uses Google Play services. Restart in the login header starts a new authorization attempt. Passkey availability depends on the Android credential provider.

This preview uses the [public Firefox for Android OAuth client](https://github.com/mozilla-firefox/firefox/blob/main/mobile/android/fenix/app/src/main/java/org/mozilla/fenix/components/FxaServer.kt). Mozilla may display Firefox for Android at sign-in. This project has no dedicated client registration or official support from Mozilla or Zen. OAuth state is kept in Android Keystore-encrypted storage. Sign-in uses an isolated Gecko session limited to accounts.firefox.com.

**Settings → Mozilla Sync → Passwords** is opt-in. Enable password sync on desktop Zen as well. Choose a saved login on a matching HTTPS site or confirm saving a password to sync it with your other devices. Saved logins are shared across regular Spaces, while cookies stay in their Containers. Private pages do not offer or save Mozilla logins. Mozilla’s native password store protects login fields with a key wrapped by Android Keystore. Turning password sync off or signing out removes the local password store, including unsynced changes.

**Addresses**, **Bookmarks** and **History** each have their own switch under **Settings → Mozilla Sync**. Enable matching data types on desktop Zen.

- **Addresses** offers contact and shipping details on supported HTTPS forms in regular Spaces. Choose an entry to fill or confirm a save. Turning this off removes the phone’s address store, including unsynced changes. Payment cards are excluded.
- **Bookmarks** copies phone bookmarks to Mobile Bookmarks. The library shows synced web bookmarks with their folder paths. Long-press to rename or remove across devices. Phone bookmarks retain their Containers. Desktop bookmarks open in the current Space’s Container.
- **History** shares new regular visits while **Remember history** is on. Earlier local visits stay on this phone. History shows recent visits from other devices. Clearing history in the library also clears the sync store when enabled. **Privacy and security → Delete browsing data** clears only the local list and keeps synced copies.

Pausing bookmark or history sync hides synced entries and retains the sync database until sign-out. Signing out clears that database, including pending changes.

After the first successful **Sync now**, automatic sync runs on launch, when returning after five minutes, and after browsing changes while the app stays open. Turn it off in Mozilla Sync to use only manual refresh. Tap Zen Spaces there to refresh only the desktop layout.

**Sync now** shares open web tabs across Spaces and fetches other devices’ tabs. Send to device appears in the page menu. Enable Spaces sync on desktop Zen first. The app reads [Zen’s Spaces v3 collection](https://github.com/zen-browser/desktop/tree/dev/src/zen/sync) for Spaces, Containers, pins and Essentials and can add new pins and Essentials to existing desktop-linked Spaces. Local Space creation, renames, removals, ordering, folder structure and split views do not propagate to desktop. Container cookies stay on device. Signing out leaves local browsing data and imported Spaces on the phone.

Synced icons are read from embedded image data. If a web Essential has no icon, the app may request its HTTPS favicon and homepage to discover a same-origin icon, without cookies or redirects.

Tests cover preference persistence, account origins, QR validation, WebAuthn permissions, local data migration, account isolation, shortcut reconciliation and Mozilla Sync record interoperability. End-to-end verification requires a Mozilla account and desktop Zen.
