# Zen Android

Unofficial Android browser prototype built with Mozilla GeckoView.

Build with JDK 17 or newer and Android SDK Platform 37.

```sh
./gradlew assembleDebug
```

Open the tab panel from the bottom toolbar to switch or create Spaces,
assign a Container, open or close tabs, and save the current page as an
Essential. Long-press an Essential to remove it. Each Container has its own
GeckoView session context. Space, Container, and Essential settings are local
to the app. Open tabs are kept in memory while the activity is alive.

Desktop Zen sync is pending. This prototype does not connect to a Mozilla
account or modify a desktop profile.
