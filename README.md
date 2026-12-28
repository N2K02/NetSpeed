# NetSpeed

[![Latest release](https://img.shields.io/github/v/release/N2K02/NetSpeed?label=download)](https://github.com/N2K02/NetSpeed/releases/latest) ![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white) ![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white) [![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

NetSpeed is a free, open-source Android app that displays live download and upload speeds near the status-bar clock.

**[Download the latest APK](https://github.com/N2K02/NetSpeed/releases/latest)** · Android 8.0+

## Features

- Shows download and upload speeds for the whole phone.
- Keeps the status-bar meter on whenever NetSpeed is enabled; set its 1–10 second download/upload refresh interval (2 seconds by default) in Settings → Network refresh.
- Lets you adjust the meter position, refresh interval, text size, and text colour.
- Shows a live graph on Home, in bits (Kb, Mb) or bytes (KB, MB).
- Shows the data used today and this month on Home, split into Wi-Fi and mobile data (needs **Usage access**).
- Has a Quick Settings tile that turns the meter on or off. Add it in **Settings → Quick Settings tile**, or with the pencil in Quick Settings.
- Saves battery by itself: it checks less often while the network is quiet or Battery Saver is on, and pauses while the screen is off or an app is full screen.
- Learns on your phone how much data normally flows while the screen is off and points out unusual use. Nothing is sent anywhere.
- Supports light and dark themes.
- Includes an in-app updater.

## Install

1. [Download the latest APK](https://github.com/N2K02/NetSpeed/releases/latest).
2. Install the APK. If prompted, allow your browser to install unknown apps.
3. Open NetSpeed, grant **Display over other apps** permission, and adjust the meter position if needed.
4. If your phone stops the overlay in the background, set NetSpeed's battery usage to **Unrestricted** in system settings.

## Update the app

Open **Settings → About & updates** to check for and install a newer release. Android may ask you to allow NetSpeed to install updates the first time. Review the installer prompt to complete the update.

## Build from source

Requirements: JDK 17 and the Android SDK.

Build a release APK locally:

```bash
./gradlew assembleRelease
```

GitHub Actions handles automated release builds. Release signing uses repository-managed secrets; never commit signing passwords or private keys.

## License

MIT. See [LICENSE](LICENSE).
