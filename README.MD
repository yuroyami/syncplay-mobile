# Synkplay

<!-- Keep the banner a plain image with a width and a height. GitHub then reserves its space while it loads. -->
<p align="center">
  <img src="art/readme/banner.avif" width="960" height="680" alt="Synkplay: everyone in sync. Three friends watch the same film on a phone, a laptop and a TV. When one of them pauses, plays or seeks, the other two screens follow. On Google Play and the App Store. Works with the official Syncplay.">
</p>

Synkplay is an unofficial [Syncplay](https://syncplay.pl/) app. When one person pauses, plays or skips, the video does the same for everyone in the room. Friends who use the official Syncplay on a computer can join too.

Everyone plays their own copy of the video, from a file or a link. Synkplay never sends your video or your screen to anyone.

## Download

<table align="center">
  <tr>
    <th align="left">Android</th>
    <td>
      <a href="https://play.google.com/store/apps/details?id=com.yuroyami.syncplay"><img src="art/badges/google-play.png" width="140" height="42" alt="Get it on Google Play"></a>
      <a href="https://github.com/yuroyami/syncplay-mobile/releases/latest"><img src="art/badges/get-it-on-github.png" width="140" height="42" alt="Get the APK on GitHub"></a>
      <a href="https://apt.izzysoft.de/fdroid/index/apk/com.reddnek.syncplay"><img src="art/badges/IzzyOnDroid.png" width="140" height="42" alt="Get it on IzzyOnDroid"></a>
    </td>
  </tr>
  <tr>
    <th align="left">iPhone &amp; iPad</th>
    <td>
      <a href="https://apps.apple.com/app/id6760187432"><img src="art/badges/app-store.png" width="140" height="42" alt="Download on the App Store"></a>
      <a href="https://github.com/yuroyami/syncplay-mobile/releases/latest"><img src="art/badges/Download_Blue.png" width="140" height="42" alt="Download the IPA"></a>
      <a href="https://celloserenity.github.io/altdirect/?url=https://raw.githubusercontent.com/yuroyami/syncplay-mobile/refs/heads/master/altstore_yuroyami.json"><img src="art/badges/AltSource_Blue.png" width="140" height="42" alt="Add to AltStore"></a>
    </td>
  </tr>
  <tr>
    <th align="left">Computer</th>
    <td>
      <a href="https://github.com/yuroyami/syncplay-mobile/releases/latest"><img src="art/badges/macos.png" width="140" height="42" alt="Download for macOS"></a>
      <a href="https://github.com/yuroyami/syncplay-mobile/releases/latest"><img src="art/badges/windows.png" width="140" height="42" alt="Download for Windows"></a>
      <a href="https://github.com/yuroyami/syncplay-mobile/releases/latest"><img src="art/badges/linux.png" width="140" height="42" alt="Download for Linux"></a>
    </td>
  </tr>
  <tr>
    <th align="left">Web</th>
    <td>
      <a href="https://synkplay.vps.webdock.cloud"><img src="art/badges/web-app.png" width="140" height="42" alt="Open Synkplay in your browser"></a>
    </td>
  </tr>
</table>

Synkplay needs Android 8.0 or newer, or iOS 15.0 or newer. The computer buttons open the latest GitHub release, where you pick the file for your system. The web app needs no install: open it and join a room.

<details>
<summary><b>Install it on macOS, Windows or Linux</b></summary>

| System | File | Needs |
|---|---|---|
| macOS | `Synkplay-<version>.dmg` | A Mac with Apple silicon (M1 or newer), macOS 12 or newer |
| Windows | `Synkplay-<version>.msi` | Windows 10 or 11, 64-bit |
| Linux | `synkplay_<version>_amd64.deb` | Debian, Ubuntu or a related system, 64-bit |

The installers are not signed by Apple or Microsoft yet, so the system asks you once before the first start:

- **macOS:** open the app once and close the warning. Then open **System Settings > Privacy & Security** and click **Open Anyway** next to Synkplay.
- **Windows:** when SmartScreen shows "Windows protected your PC", click **More info**, then **Run anyway**.

</details>

<details>
<summary><b>Which download should I pick?</b></summary>

- **On Android**, Google Play is the easiest way. The APK on GitHub is the same app, with all three video players (mpv, ExoPlayer and KitePlayer). A store update can arrive later than the GitHub release, because the stores review each build.
- **IzzyOnDroid** has a smaller build with ExoPlayer only. The GitHub release also has it. Android treats it as a separate app instead of an update to the full one, which means the two can sit side by side with their own settings.
- **On iPhone and iPad**, use the App Store. To sideload instead, [set up AltStore Classic](https://faq.altstore.io/) and tap **AltSource** above.
- **On a computer**, the installed app plays many more formats. The web app plays only what your browser can play. MP4 with H.264 is a safe choice, and AVI does not work.
- **The web app** has no voice chat, and it cannot host a room. It joins the official servers, and other servers that [run the web bridge](docs/WEB_BRIDGE.md). You can also [host the web app yourself](docs/DEVELOPING.md#web).

</details>

## Start a room

1. Everyone joins the same room: the same server, port and room name. The official Syncplay server is filled in for you.
2. Everyone opens the same video, from a file or a link.
3. Press play when everyone shows as **Ready**.

To invite friends, tap **Share the room** and send them the link. The link carries the room password, so send it only to people you want in the room.

To watch by yourself, tap the logo on Home and pick **Watch alone**.

## In the room

- **Chat** with emoji and GIFs.
- **Voice chat** for up to five Synkplay users. It is experimental, and the web app does not have it. The voice goes directly between your devices, encrypted.
- **A shared playlist** that plays the next file by itself.
- **Subtitles** from a file, or from a search on OpenSubtitles.
- **Your own time offset**, when your copy has a longer intro.
- **Picture-in-picture** on Android and iOS.
- **Host mine** on Home runs a room on your own device.

You decide whether the room sees your file name and size as they are, hashed, or not at all.

## Screenshots

<p align="center">
  <a href="art/screenshots/android-portrait.png"><img src="art/screenshots/android-portrait.webp" width="180" alt="Home on Android in portrait"></a>
  &nbsp;&nbsp;
  <a href="art/screenshots/android-landscape.png"><img src="art/screenshots/android-landscape.webp" width="500" alt="A room on Android in landscape, with the video, the controls and the chat"></a>
</p>

## Help

<details>
<summary><b>A video or subtitle does not play right</b></summary>

Leave the room, pick another video player on Home (Synkplay calls them engines) and join again. Home shows what each engine supports, and the [engine table](docs/DEVELOPING.md#engine-capabilities) compares them all.

The default engine is mpv in the full Android app, ExoPlayer in the IzzyOnDroid app and VLCKit on iOS. KitePlayer is still experimental, and AVPlayer cannot load subtitle files.

</details>

<details>
<summary><b>The web app cannot connect to my own Syncplay server</b></summary>

A browser cannot talk to a Syncplay server by itself. [Set up the web bridge](docs/WEB_BRIDGE.md), a small program that runs next to your server. Your friends then type the same address and port as in the other apps.

</details>

For anything else you can [report a bug](https://github.com/yuroyami/syncplay-mobile/issues/new?template=bug_report.yml), [ask a question](https://github.com/yuroyami/syncplay-mobile/discussions) or [request a feature](https://github.com/yuroyami/syncplay-mobile/issues/new?template=feature_request.yml).

## Contributing

Translations help the most, and you can add one on [Weblate](https://hosted.weblate.org/engage/syncplay-mobile/). Bug reports with steps to reproduce are welcome too, as are tested patches. [DEVELOPING.md](docs/DEVELOPING.md) explains how to build and test the app, and how to [check that a published APK matches the source](docs/DEVELOPING.md#reproducing-a-published-apk). If you want to support development, there is a [Ko-fi page](https://ko-fi.com/sidenaakram).

<details>
<summary><b>Credits</b></summary>

- [Syncplay](https://syncplay.pl/) and [Et0h](https://github.com/Et0h), for the original project and their help.
- [soredake](https://github.com/soredake), for testing.
- [Osanosa](https://github.com/Osanosa), for contributions.
- [mukulhase](https://github.com/mukulhase), for Android TV support.
- [mvanhorn](https://github.com/mvanhorn), for the Home keyboard fix.
- [Zhaodaidai](https://github.com/Zhaodaidai), DoncanC, [ivy-reps](https://github.com/ivy-reps) and everyone translating on Weblate.
- Translators on Weblate so far: Arif Budiman (Indonesian), bleach4u and Ettore Atalan (German), coqre (Spanish), Cosimo (Italian), Daniel (Romanian), Danila Schelkov (Russian), MXFia19 (French), Ok 2.0 (Polish), Tomás Alves (Portuguese) and 大王叫我来巡山 (Chinese).

</details>

## License

Synkplay is free software under the [AGPL-3.0 license](LICENSE), with an [app store exception](APP_STORE_EXCEPTION.md) that allows distribution through the App Store and Google Play. The [release notes](CHANGELOG.md) list what changed in each version, and the [privacy policy](PRIVACY_POLICY.md) covers what happens to your data.
