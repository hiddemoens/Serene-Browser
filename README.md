# Serene Browser

<img src="docs/serene-banner.png" width="640" alt="Serene Browser">

Unofficial mobile companion for Zen Browser. Browse in Spaces, keep your favorite sites in Essentials, and pick up tabs from desktop Zen.

[![Download latest APK](https://img.shields.io/badge/Download-latest_APK-2EA44F?style=for-the-badge&logo=android&logoColor=white)](https://github.com/hiddemoens/Serene-Browser/releases/latest#assets)
[![Releases](https://img.shields.io/badge/Releases-24292F?style=for-the-badge&logo=github&logoColor=white)](https://github.com/hiddemoens/Serene-Browser/releases)

## Join closed testing on Google Play

Use Zen on desktop and have an Android phone? Help test Serene’s Spaces, Containers, and optional Mozilla Sync. Tester invite requests are welcome from any country.

[Request a tester invite](mailto:hiddelmoens@gmail.com?subject=Serene%20Browser%20closed%20test) with the email address you use for Google Play. After receiving the opt-in link, install Serene, try it in everyday use, and reply with feedback. If you can, stay opted in for at least 14 days.

## Known issues

**Passkeys on Android.** Creating or using website passkeys stored in Google Password Manager can fail in Serene, including when signing in to a Mozilla account for Sync. Google Password Manager requires [browser approval](https://developer.android.com/identity/sign-in/privileged-apps) before Serene can use Android Credential Manager to handle passkeys on behalf of websites. We’ve requested approval and are awaiting confirmation from Google. Use another sign-in method if the site offers one.

## Screenshots

<img src="docs/screenshots/studio.webp" width="185" alt="Studio Space with Essentials, pinned reference pages, and open tabs"> <img src="docs/screenshots/explore.webp" width="185" alt="Explore Space with its own Essentials and theme"> <img src="docs/screenshots/reading.webp" width="185" alt="Reading Space with book and library shortcuts"> <img src="docs/screenshots/browsing.webp" width="185" alt="Serene displaying a Project Gutenberg book page">

On tablets, keep the workspace attached beside the page or float it over the page. Both views below show the same sample Reading Space as the phone screenshots.

<img src="docs/screenshots/tablet-docked.webp" width="380" alt="Tablet with the Reading Space attached beside a book page"> <img src="docs/screenshots/tablet-floating.webp" width="380" alt="Tablet with the Reading Space floating over the same book page">

## Install

Requires **Android 8.0 or later**. Open **Download latest APK** and choose the `arm64-v8a` APK under **Assets** for most phones. Choose `armeabi-v7a` for 32-bit ARM devices or `x86_64` for 64-bit Intel/AMD devices and emulators.

Open the downloaded APK and tap **Install**. If Android asks, allow installs from the app you used to open the file. For updates to Serene, use **Settings → App updates → Check for updates**.

Serene installs alongside the earlier Zen Android app. Use **Settings → Layout and settings backup** in both apps to transfer your layout and supported settings. Reconnect Mozilla Sync to retrieve synced data. Website sessions stay in Zen Android, so sign in again in Serene.

## Browsing

- Tap the home icon to see Essentials, pinned tabs, and open tabs. Swipe sideways to switch Spaces.
- Use Containers to keep work and personal site logins separate. Swipe past the last regular Space to open Private browsing.
- Use the page menu to pin a tab, add it to Essentials, find text on the page, or request the desktop site.

## Connect to desktop Zen

Open **Settings → Mozilla Sync** and sign in with the same Mozilla account you use on desktop Zen. Mozilla may display **Firefox for Android** during sign-in.

Enable Spaces sync on desktop Zen, then tap **Sync now** on your phone to sync Spaces, Containers, pinned tabs, and Essentials both ways. Custom desktop icons appear on your phone, and website sign-ins stay in each device’s Containers. Bookmarks, history, passwords, and addresses each have their own switch under **Mozilla Sync**.

## License and source

Original Serene Browser source code is licensed under the [Mozilla Public License 2.0](LICENSE). Bundled dependencies, artwork, and icons carry their own licenses. [Third-party notices and source links](app/src/main/assets/NOTICE.txt)

For source matching a published APK, use the source link on its [release page](https://github.com/hiddemoens/Serene-Browser/releases). Tap the version at the bottom of **Settings** to view licenses and source links.

[Privacy Policy](PRIVACY.md) · [Terms and Conditions](TERMS.md)
