# Zen Android

Unofficial Android browser prototype built with Mozilla GeckoView.

Build with JDK 17 or newer and Android SDK Platform 37.

```sh
./gradlew assembleDebug
```

Open the tab counter to see the current Space, Essentials, pinned pages,
and open tabs. Swipe across the tab list or tap a Space along the bottom to
switch. Use the page menu to pin a page or add it to Essentials. Long-press
a link to open it in a different Container, or long-press New tab to choose
the Container for a blank tab.

The bottom toolbar gear opens Settings. Spaces and Containers can be
managed there. Changing a Space's default Container applies to future tabs.
Previously saved shortcuts and open pages keep their original Containers.

Sync status is available under Settings → Sync. Spaces, Container definitions,
and shortcuts are stored locally. Open tabs are kept in memory while the
activity is alive.

## Upstream references

- [Zen’s Space manager](https://github.com/zen-browser/desktop/blob/dev/src/zen/spaces/ZenSpaceManager.mjs)
  separates Essentials, pins, and normal tabs within the desktop sidebar.
- [Firefox Android’s Settings](https://github.com/mozilla-firefox/firefox/blob/main/mobile/android/fenix/app/src/main/java/org/mozilla/fenix/settings/SettingsFragment.kt)
  exposes account state and sign-in near the top of settings.
- [Zen’s Spaces engine](https://github.com/zen-browser/desktop/blob/dev/src/zen/sync/ZenSpacesSync.sys.mjs)
  uses a dedicated Firefox Sync collection. [Mozilla’s Android sync manager](https://github.com/mozilla/application-services/blob/main/components/sync_manager/src/manager.rs)
  currently dispatches to a fixed set of engines that excludes Spaces.
