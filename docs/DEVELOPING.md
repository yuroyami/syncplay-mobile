# Developing Synkplay

This guide explains how to build, run and check Synkplay, a Kotlin Multiplatform client for
[Syncplay](https://syncplay.pl/). Run every command from the repository root. On Windows, use
`kotlin.bat` in place of `./kotlin`.

Two words appear everywhere in this repository:

- A **room** is the group of people who watch together. A Syncplay server keeps everyone in the
  room at the same position.
- An **engine** is one of the video players that the app can drive, such as ExoPlayer or mpv.

## Project map

| Location | Contents |
|---|---|
| [`shared/`](../shared) | The Compose UI, the room state, the protocol, the sync decisions and the built-in server. Platform code lives in the platform source sets. |
| [`shared/src@nonWeb/`](../shared/src@nonWeb) | Code that a browser cannot run: TCP sockets, the KitePlayer engine and blocking reads. |
| [`shared/src@jvmShared/`](../shared/src@jvmShared) | The Netty client, for Android and desktop. |
| [`shared/src@nonIos/`](../shared/src@nonIos) | Code for every platform except iOS: the request of the update check. The App Store brings the updates of the iOS app. |
| [`resolver/`](../resolver) | The media resolver. A media resolver turns a page link, such as a YouTube link, into a video stream. Only the desktop app and the exoOnly APK link this module. |
| [`play-review/`](../play-review) | The review sheet of Google Play. The library behind it is closed source, so only the Google Play app and the full APK link this module. |
| [`androidApp/`](../androidApp), [`iosApp/`](../iosApp), [`desktopApp/`](../desktopApp), [`webApp/`](../webApp) | The platform app shells. |
| [`webBridge/`](../webBridge) | The web bridge: a small server program that connects the web app to Syncplay servers. See [Web](#web). |
| [`build-plugins/`](../build-plugins) | Local build plugins: the generated constants and the release identity, the KSP run, VLCKit, the quality gates, the Android release checks and the desktop installers. |
| [`tools/android-lint/`](../tools/android-lint) | A small program that runs Android Lint on the Android app. |
| [`tools/echo-test/`](../tools/echo-test) | A small app that measures how well a device removes the movie sound from its microphone. |
| [`scripts/deploy_web.py`](../scripts/deploy_web.py) | Puts the web app and the web bridge on a server. |
| [`scripts/android_release.py`](../scripts/android_release.py) | Builds and checks the Android release files. |

The protocol code is a Kotlin port of the official Syncplay client. `RoomViewmodel` holds one
room. It owns the managers of that room, such as `PlayerManager`, `ProtocolManager` and
`SharedPlaylistManager`. The sync decision is a pure function: `decideSync()` in
`app/protocol/sync/SyncDecision.kt`.

Netty carries the client connection on Android and desktop. SwiftNIO carries it on iOS. Both can
upgrade the connection to TLS when the server offers it. The shared Ktor transport is a fallback
without TLS.

A certificate that the system does not trust is not a plain failure. The app shows its SHA-256
fingerprint, and the person can trust that fingerprint for that server address. `CertificatePins`
keeps the answer, and a later, different certificate for the same address gets a warning. The
check is `PinningTrustManager` on Android and desktop, and the custom verification in
`SwiftNioNetworkManager.swift` on iOS. Nothing trusts a certificate that no one has seen.

The built-in server offers TLS only when the host turns on **Encrypt connections**, which is off
by default, because Syncplay for PC refuses the host's own certificate. The server then makes an
EC certificate once (`HostCertificate`), keeps it in the app's storage, and shows its fingerprint
in the hosting panel. Only the Netty server engines on Android and desktop can switch a socket to
TLS in the middle of a connection, so an iOS host does not offer the switch.

Read [`CONTRIBUTING.md`](../CONTRIBUTING.md) before you change anything. It has the ground rules,
the gate commands, the source-set rules and the known traps. Open work is in the issue tracker.

## Toolchain

The build uses the [Kotlin Toolchain](https://github.com/JetBrains/kotlin-toolchain): the
`./kotlin` script at the repository root. [`project.yaml`](../project.yaml) lists the modules, and
each module has a `module.yaml`. The script downloads the pinned toolchain on the first run.

- The toolchain downloads the JDK that the build needs (JDK 25, `jvm.jdk.version` in
  [`common.module-template.yaml`](../common.module-template.yaml)). You do not install a JDK for
  the build.
- Dependency versions are in the version catalog, [`libs.versions.toml`](../libs.versions.toml).
- Android uses compile SDK **37.2**, target SDK **37**, Build Tools **37.0.0** and **min SDK 26**
  (Android 8.0). The values are in [`androidApp/module.yaml`](../androidApp/module.yaml). The
  toolchain builds Android with its bundled Android Gradle plugin. The release build of the full
  app also needs the default NDK of that plugin, **NDK 28.2.13676358**. The plugin strips the
  native libraries with it, and `scripts/android_release.py` extracts the native debug symbols
  with it. The exoOnly APK needs no NDK.
- iOS needs macOS and Xcode. The deployment target is **iOS 15.0**. The build has an arm64 device
  target and an arm64 simulator target.

Set `ANDROID_HOME` to the Android SDK. If it is not set, the toolchain downloads an SDK of its own.

The app name, the version and the generated constants are in the `app-config` block of
[`shared/module.yaml`](../shared/module.yaml). `app-config` is a local build plugin in
[`build-plugins/app-config`](../build-plugins/app-config). It generates `KiteBuildConfig`, and its
commands write the version into the Android, desktop and Xcode files.

## Android

The Android app has two builds:

- **full**: ExoPlayer, mpv and KitePlayer. The app ID is `com.yuroyami.syncplay`. Google Play gets
  this app as a bundle (AAB). It has no media resolver.
- **exoOnly**: ExoPlayer only. The app ID is `com.reddnek.syncplay`, so this app installs next to
  the full app. It is the only Android app with the media resolver, and it holds no Google Play
  library.

Build a debug APK of the full app:

```bash
./kotlin build -m androidApp -p android
```

The APK is `build/tasks/_androidApp_buildAndroidDebug/gradle-project-debug.apk`. It holds every
ABI. Install it on a connected device with `./kotlin run -m androidApp`.

The exoOnly app exists only as a release build. [Releases](#releases) shows how to build it.
`scripts/android_release.py` builds the release APK with the exoOnly app ID, and with
`KiteBuildConfig.EXOPLAYER_ONLY` set to true. For this build only, it adds the `resolver` module to
`androidApp/module.yaml` and the rules of `androidApp/proguard-rules-resolver.pro` to
`androidApp/proguard-rules.pro`. It also leaves out the `play-review` module. After the build, it
puts back the old text of both changed files. Then it removes the mpv libraries and the KitePlayer libraries (`libkitecodec_jni.so` and
`libkiteplayer_libass_jni.so`) from the APK, and signs the APK again. The only player code left
is the ExoPlayer FFmpeg audio extension, which ExoPlayer uses.

The toolchain stores the native libraries uncompressed. For the full universal APK, the script
compresses them and sets `android:extractNativeLibs` to true, which makes the download about half
as big. The exoOnly APK and the AAB keep the uncompressed libraries.

The script also checks each release APK:

- The exoOnly APK fails the check when a player library is inside.
- The full APK and the AAB fail the check when an entry name or an entry content holds a trace of
  the media resolver, such as its package or the host of its streams.
- The exoOnly APKs fail the check when their dex files miss the resolver class or the extractor.
- The exoOnly APK fails the check when its dex files hold the review sheet of Google Play, or any
  class of a Google Play library.
- The full APK fails the check when it misses that review sheet, or when it has an ABI without the
  KitePlayer decoder.
- Each APK fails the check when its ABIs differ from `abiFilters` in `androidApp/module.yaml`.
- Each APK fails the check when its code calls a Java API above min SDK 26 outside a guarded
  call. The toolchain has no core library desugaring, so such a call crashes on older devices.
- Each APK fails the check when it holds a class of Tink or of a Google Play library. The full APK
  may hold only the packages that the review sheet of Google Play brings.
  [`scripts/apk_api_check.py`](../scripts/apk_api_check.py) does this check and the one above with
  `dexdump` and `aapt2` from the Build Tools.
- Each APK fails the check when R8 renamed or removed a class or a member that native code or a
  `META-INF/services` file finds by name.
  [`scripts/check_r8_names.py`](../scripts/check_r8_names.py) does this check with `dexdump`.
- The AAB fails the check when its own R8 map differs from the map that the release uploads to
  Google Play.

mpv comes prebuilt from [libmpvKt](https://github.com/yuroyami/libmpvKt), through the Maven
repository that [`common.module-template.yaml`](../common.module-template.yaml) declares. There is
no local mpv build. KitePlayer comes from Maven Central.

The Android Gradle plugin inside the toolchain writes no native debug symbols. So
`scripts/android_release.py` writes them itself: it extracts the debug sections of each native
library of the release build with the NDK's `llvm-objcopy`, into
`AndroidAppOutput/symbols/native-debug-symbols.zip`. libmpvKt ships mpv and FFmpeg stripped, so
those libraries have no debug sections. The release workflow runs
[`add-libmpvkt-symbols.sh`](../.github/scripts/add-libmpvkt-symbols.sh), which takes their symbol
files from the libmpvKt release and adds them to the same file. The Play upload sends that file.
Each libmpvKt release from 0.3.0 on attaches these symbol files. The script fails when a symbol
file does not match the library in the APK.

To test local builds of the `io.github.yuroyami` libraries (such as KitePlayer), add
`- mavenLocal` to `repositories` in
[`common.module-template.yaml`](../common.module-template.yaml), and do not commit it. A release
build with that entry fails on purpose, because nobody else could rebuild it.

### Baseline profile

A baseline profile lists the code that Android compiles ahead of time when it installs the app.
Both release builds package
[`baseline-prof.txt`](../androidApp/src/main/baselineProfiles/baseline-prof.txt). A build never
generates this file, so every machine builds the same APK. The file in the repository is a
hand-written first profile. It covers the app's own packages on the way from a cold start to an
open room.

The repository has no generator for a measured profile, because the Kotlin Toolchain has no module
type for Android tests that drive a device. To measure a new profile, use a separate Gradle
project with the Baseline Profile plugin against an installed release build. Then replace
`baseline-prof.txt` with its output.

## Android TV

The same APK runs on phones and on Android TV. On a television, people use the app with a remote
(D-pad). The app keeps its content inside a safe margin at the screen edge. It also lists the
videos on the device itself, because a remote cannot use the system file picker.

These rules apply to television work:

- An Android phone emulator never counts as verification.
- You can use the Android TV emulator for television work. A real television decides the final
  pass.
- Do not add a second focus style for television. The drawn controls already paint the focus
  ring (see `app/uicomponents/controls/ControlSupport.kt`).

### Check focus without an emulator

`TvFieldEscapeTest`, `TvModalFocusTest` and `TvControlsTest` press keys against the render harness.
The render harness is a set of desktop tests that draw real composables without a device. So most
focus rules need no emulator. These tests run with `./kotlin test -m shared -p jvm`.

### Set up the emulator

The steps and the faults below come from an Apple silicon Mac. Another host can need a different
GPU mode, or an x86_64 system image.

Install the system image:

```bash
$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager "system-images;android-36;google-tv;arm64-v8a"
```

Create the device:

```bash
$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager create avd -n tv-1080p -k "system-images;android-36;google-tv;arm64-v8a" -d tv_1080p
```

Start the emulator. It boots in about a minute.

```bash
$ANDROID_HOME/emulator/emulator -avd tv-1080p -no-snapshot -gpu swiftshader_indirect -no-audio -no-boot-anim
```

### Use the emulator

Send a remote key. The other keys are `KEYCODE_DPAD_UP`, `KEYCODE_DPAD_LEFT`,
`KEYCODE_DPAD_RIGHT`, `KEYCODE_DPAD_CENTER` and `KEYCODE_BACK`.

```bash
adb shell input keyevent KEYCODE_DPAD_DOWN
```

Take a screenshot. The focused control draws its focus ring, so the screenshot shows where the
focus is.

```bash
adb exec-out screencap -p > tv.png
```

The system image has no file picker, so the app shows its own video list. Copy a video to the
emulator:

```bash
adb push video.mp4 /sdcard/Movies/
```

Then tell the media scanner about the file. After that, the video list of the app shows it.

```bash
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Movies/video.mp4
```

### Known faults

- The accessibility dump returns no root node while a video decodes. During playback, read the
  screen from screenshots.
- mpv's video output on the software renderer takes all the processor time of the emulator. Test
  with ExoPlayer, and judge mpv on a real device.
- Both GPU modes of the emulator can fail after a while, and `adb` then hangs. Restart the
  emulator.
- The official server drops connections that arrive less than 3 seconds apart. When you restart
  the app often, test in solo mode (watching alone, with no server). To start solo mode, open
  About from the logo on Home, then pick **Watch alone**.
- The television keyboard floats over the app and reports a height of zero. Code must check
  whether the keyboard is visible, not how tall it is.

## iOS

Prepare VLCKit, the iOS video engine. The `vlckit` build plugin downloads the VLCKit archive of the
version in [`shared/module.yaml`](../shared/module.yaml), checks its SHA-256, and writes
`build/vlckit/VLCKit.xcframework`. The archive stays in `~/Library/Caches/Synkplay/VLCKit`, so
this step downloads it once.

```bash
./kotlin do prepareVlcKit
```

Open the project:

```bash
open iosApp/module.xcodeproj
```

Build the `app` scheme in Xcode. For a device build, select a development team. The first build
phase of the app target runs the Kotlin Toolchain, which builds the shared code as a framework.
The Swift code imports it as `KotlinModules`. The project links and embeds VLCKit from
`build/vlckit/`, and it gets SwiftNIO as Swift packages.

Build the app for the simulator without Xcode open:

```bash
./kotlin build -m iosApp -p iosSimulatorArm64
```

To check only that the Kotlin code compiles for iOS:

```bash
./kotlin build -m shared -p iosArm64
```

This check does not compile the Swift shell or its bridges. A change to a Kotlin type that Swift
uses also needs a full Xcode build.

### Privacy manifest

`iosApp/src/PrivacyInfo.xcprivacy` declares the APIs on Apple's required-reason list that the
final app calls, and the data that the app collects. The API list comes from the built bundle,
because dependencies call these APIs too. Read it from a simulator build:

```bash
nm -u Synkplay.app/Synkplay.debug.dylib Synkplay.app/Frameworks/*.framework/* | grep -E '_(f?stat|lstat|fstatat|f?statv?fs|getattrlist|mach_absolute_time)$'
```

| Category | Who calls it | Reason |
|---|---|---|
| File timestamp | the app, the Kotlin framework, VLCKit (`stat`, `fstat`, `lstat`, `fstatat`) | `C617.1` files in the app container, `3B52.1` files that the user picked |
| System boot time | the Kotlin framework, VLCKit (`mach_absolute_time`) | `35F9.1` time between events in the app |
| Disk space | VLCKit (`fstatfs`) | `E174.1` space checks before a file is written |
| User defaults | VLCKit (`NSUserDefaults`) | `CA92.1` data of the app itself |

SwiftNIO ships its own manifests. The collected data matches the App Store privacy answers, see
[`STORE_DECLARATIONS.md`](../STORE_DECLARATIONS.md). Check the table again after you add or
upgrade a dependency.

## Desktop

Run the desktop app:

```bash
./kotlin run -m desktopApp
```

To see code changes without a restart, add `--compose-hot-reload`. This option runs the app on the
JetBrains Runtime.

Build an installer on the operating system that it is for. jpackage cannot build an installer for
another operating system.

```bash
./kotlin do packageDesktop -m desktopApp
```

The command writes a DMG on macOS, an MSI on Windows and a DEB on Linux into
`build/desktop/desktopApp/`. On Windows, jpackage needs WiX 3 on the `PATH`. The `desktop-package`
build plugin takes jpackage from the JDK of the build. The app gets a Java runtime with every module
of that JDK except `jdk.jlink` and `jdk.jpackage`, because a JDK without a `jmods` folder cannot put
them into a runtime. On macOS, jpackage does not accept a version that starts with 0. So the macOS
package of a `0.x.y` app has the version `1.x.y`. The app itself still shows its real version. The
macOS app needs macOS 12.0 or later, because its FFmpeg is built for that version.

KitePlayer is the only desktop engine. Its decoder comes with the KiteFFmpeg dependency, so there
is no separate download task. The desktop app draws video on the Compose canvas, so that the room
controls over the video can take clicks. To log every protocol line, set
`SYNKPLAY_DEBUG_PROTOCOL=true` for the build.

## Web

The web app joins a room, plays video and keeps it in sync with the other apps. It runs at
[synkplay.vps.webdock.cloud](https://synkplay.vps.webdock.cloud). You can also build it and host it yourself.

A browser cannot open a TCP socket, and the official servers and the server of Syncplay PC take only
TCP. So the web app needs the **web bridge**: a small server program, in [`webBridge/`](../webBridge),
that carries each line between a browser and a Syncplay server. A room that a Synkplay app hosts on
your own network needs no bridge.

The bridge of the public web app connects only to the official servers. People who run their own
Syncplay server can run a bridge next to it. [The guide for them](WEB_BRIDGE.md) has the steps.

### Run it on your computer

1. Download the web files of KitePlayer, then build the web app and the bridge:

   ```bash
   python3 scripts/deploy_web.py player
   ./kotlin build -m webApp -p wasmJs
   ./kotlin package -m webBridge -f executable-jar
   ```

2. Open `build/tasks/_webApp_buildWasmJsAppWasmJsDebug/index.html`. Set the bridge address in it. The
   next build resets this file.

   ```html
   <meta name="synkplay-bridge" content="ws://localhost:9100">
   ```

3. Start the bridge. It needs Java 21 or later.

   ```bash
   java -jar build/tasks/_webBridge_executableJarJvm/webBridge-jvm-executable.jar --port 9100 --origin http://localhost:8080
   ```

4. Serve the folder of the web app:

   ```bash
   python3 -m http.server 8080 -d build/tasks/_webApp_buildWasmJsAppWasmJsDebug
   ```

5. Open `http://localhost:8080`. An address such as
   `http://localhost:8080/?user=Web&room=<room>&server=syncplay.pl&port=8997` joins a room directly.

The web app has two engines. The browser's own `<video>` is the default. KitePlayer decodes the file
itself in a web worker, a background thread of the browser. Its files are in the `player` folder of the
page, about 3 MB compressed, and a browser downloads them only when somebody enters a room with
KitePlayer. A new KitePlayer version also needs new addresses and checksums in `scripts/deploy_web.py`.

Compile the shared code for the browser without the app:

```bash
./kotlin build -m shared -p wasmJs
```

### Host it

One small Linux server is enough for the page and the bridge. The size with 1 GB of memory works. You
also need a domain name. A page on https can open only an encrypted WebSocket (`wss`), so Caddy, the
web server, gets a certificate for the domain and passes `/bridge/` to the bridge.

1. Create a server with a clean **Ubuntu 24.04** image, without a ready-made web server. Add your SSH
   key.
2. Point the domain at the server: an A record for its IPv4 address, and an AAAA record for its IPv6
   address if it has one.
3. Set up the server once. Use your own domain, and the SSH user and address of the server. The user
   needs root rights or `sudo`.

   ```bash
   python3 scripts/deploy_web.py setup watch.example.org --ssh admin@192.0.2.10
   ```

4. Build and upload the web app and the bridge. Repeat this step for each new version.

   ```bash
   python3 scripts/deploy_web.py deploy watch.example.org --ssh admin@192.0.2.10
   ```

If the provider has a "User data" field for new servers, you can skip step 3. Run `setup` without
`--ssh` to print the setup script, then paste it into that field. In that case, deploy as `root`.

Without `--ssh`, `deploy` connects as `root@<domain>`. It uploads the files, starts the bridge, then
checks that both addresses answer. Install `brotli` first (`brew install brotli`), because it makes the
download smaller than gzip does. A new version restarts the bridge, so open rooms reconnect once.

The setup is in [`webBridge/deploy/setup-server.sh`](../webBridge/deploy/setup-server.sh). It installs
Caddy and Java, adds the bridge as a service without root rights, and closes every port except SSH, 80
and 443. The user who runs the setup can later upload files and restart the bridge without a password.
Ubuntu installs its security updates by itself.

- To see the messages of the bridge, run `sudo journalctl -u synkplay-bridge` on the server.
- `https://<domain>/bridge/health` answers 200 while the bridge runs.
- To allow another Syncplay server, add `--server <host:port>` to the `ExecStart` line of the service.
  The first `--server` replaces the official servers, so name those too if you want them.
  `java -jar /opt/synkplay/webBridge.jar --help` lists all options.

To host the page and the bridge in another way, set the bridge address in `index.html` yourself, and
start the bridge with `--origin <address of the page>`. Behind a reverse proxy, add `--trust-proxy`.
Compress the page. The `stage` command removes the debug names from the WebAssembly files and compresses
them. The first visit then downloads about 6 MB with Brotli, or 8 MB with gzip.

### Limits of the bridge

The bridge is not an open proxy. [`SECURITY.md`](../SECURITY.md) has the rules that a change must keep.

- It connects only to the servers in its list. Without `--server`, these are the official servers.
- It takes connections only from the pages that `--origin` names.
- The first line must be a Syncplay `Hello`. A line that is not Syncplay JSON closes the connection.
- It limits the connections of one visitor, the connections in total, and the lines per second.
- It leaves about 3 seconds between two connections to the official server, which refuses one address
  that connects faster. All visitors of a bridge share its address. So one bridge brings about 20
  people per minute into rooms of the official servers. Other servers have no such gap, unless you set
  one with `--dial-gap`.

### How it works

- **Servers.** `WebSocketNetworkManager` sends the same JSON lines as the other apps, over a
  WebSocket. `WebSocketBridge` makes the address of the bridge and reads its close codes.
- **The way to a server.** `WebSocketRoute` asks the bridge of the page first. When that bridge does not
  allow the server, a page on https asks the host of the server for a bridge of its own, at
  `wss://<host>/synkplay-bridge/`. With no answer there, the room shows that this website cannot
  connect to the server.
- **Without a bridge.** The app's own built-in server takes TCP and WebSocket clients on one port. It
  looks at the first bytes of each connection (`WebSocketGate` on Android and the desktop,
  `ClientLines` on iOS). A page on http, or from localhost, joins it directly when the page has no
  bridge or the bridge does not allow that server. A page on https cannot, because the built-in server
  has no certificate that a browser trusts.
- **Encryption.** The bridge encrypts its connection to the server and checks the certificate against
  the host name. The lock in the room is closed only when the page uses https and the bridge reports
  an encrypted server connection.
- **Video.** `WebVideoImpl` puts one `<video>` element in the page under the Compose canvas and erases
  the canvas over it.
- **Subtitles.** A browser reads only WebVTT, so `WebVtt.kt` converts SRT, SSA and ASS. The styling of
  SSA and ASS is lost.

### What a browser plays

The browser decides which formats play. The table shows Chrome on macOS.

| File | Plays |
|---|---|
| MP4 with H.264 and AAC | Yes |
| WebM with VP8 and Opus | Yes |
| MKV with H.264 and AAC | Yes. Firefox and Safari can refuse MKV. |
| MP4 with HEVC | Yes, where the device has an HEVC decoder |
| MKV with AC-3 sound | Picture only, with a message about the sound |
| AVI | No |

A refused file shows a message that names its format. A link must point directly at a media file, and
a page on https plays only https links.

### What a browser cannot do

- hosting a server, because a tab cannot listen on a port
- the media resolver, because the `resolver` module runs on the JVM only
- scanning a folder for the shared playlist (the list of files that everyone in the room follows)
- files on disk, so the web client keeps no log file and no downloaded subtitles

Settings persist in the browser's localStorage. The saved resume positions are a setting, so they
persist too.

## Engine capabilities

Pick the engine on Home before you join. Home shows what each engine supports. The room creates
the engine once. The room settings configure that engine, and they do not switch to another one.

| Platform and engine | Default | Playback and subtitles | Chapters | Picture-in-picture |
|---|---|---|---|---|
| Android, mpv | Yes, in the full app | Broad format support. Embedded and external subtitles, with libass styling. | Yes | Yes |
| Android, ExoPlayer | Yes, in the exoOnly app | The device's video codecs, plus the bundled FFmpeg audio extension. Embedded and external subtitles. | No | Yes |
| Android, KitePlayer | No (experimental) | FFmpeg playback. Embedded and external subtitles, with styled ASS. | Yes | Yes |
| iOS, VLCKit | Yes | Broad format support. Embedded and external subtitles. | Yes | Yes |
| iOS, AVPlayer | No | The formats that iOS supports. Embedded text tracks. No external subtitle files. | No | Yes |
| iOS, KitePlayer | No (experimental) | FFmpeg playback. Embedded and external subtitles, with styled ASS. | Yes | Yes |
| Desktop, KitePlayer | Yes (the only engine) | FFmpeg playback. Embedded and external subtitles, with styled ASS. | Yes | No |
| Web, browser video | Yes | The formats that the browser supports. Embedded text tracks, and external subtitles without their styling. See [Web](#web). | No | No |
| Web, KitePlayer | No (experimental) | FFmpeg playback without the graphics chip. Embedded and external subtitles, with styled ASS. ASS without a font in the file gets simpler styling. No DTS or MPEG-4 Part 2, and only links that other pages may read. See [Web](#web). | Yes | No |

On Android, picture-in-picture belongs to the app window, so it works with every engine. The
window opens by itself when you leave the app from a room that shows a video, so the Android room
has no picture-in-picture key. On iOS, VLCKit and AVPlayer open the window by themselves only
while the video plays, so the iOS room keeps the key. On Android, the app ships for
arm64-v8a, armeabi-v7a and x86_64, and KitePlayer runs on all three.

What plays depends on the file and on the device. When you change an engine adapter, check its
lifecycle, its subtitle selection and its playback on a real device.

The app is under the [AGPL-3.0 licence](../LICENSE), with an [app store exception](../APP_STORE_EXCEPTION.md) under section 7. Its components keep their own licences.
The licences screen in About lists them for the running build, each with its version and its full
licence text:

- The Maven dependencies are listed in
  [`aboutlibraries.json`](../shared/composeResources/files/aboutlibraries.json), with the texts
  in `shared/config/aboutlibraries/licenses/`. `python3 scripts/licences.py` writes the file from
  the dependency graph and the POM files in the toolchain's download cache. Run it after each
  dependency change, and commit the new file with that change. The release workflow runs
  `python3 scripts/licences.py --check` and fails when the file is out of date.
- The libraries that only the `resolver` module brings are listed in
  [`ResolverLicences.kt`](../resolver/src/app/player/resolver/pages/ResolverLicences.kt), in the
  same format. `python3 scripts/licences.py` writes this file too. Only the desktop app and the
  exoOnly APK link the module, so only their licences screens list these libraries.
- Native code inside a library, the iOS packages, the original Syncplay and the two services are
  hand-written in
  [`Attributions.kt`](../shared/src/app/home/components/Attributions.kt). Each
  bundled FFmpeg build has its own licence, see [`docs/ffmpeg-extension.md`](ffmpeg-extension.md).

Do not infer the licence of a bundled decoder from the licence of its Kotlin wrapper.

## Verification

Run the tests:

```bash
./kotlin test -m shared -p jvm -p android
```

Run the desktop tests again with the coverage check:

```bash
python3 scripts/coverage.py
```

Run the static checks:

```bash
./kotlin do qualityGates
./kotlin do detekt
./kotlin check appVersion storeMetadata defaultStrings
```

Compile the web target:

```bash
./kotlin build -m shared -p wasmJs
```

Run Android Lint on the app. It reads the libraries of the debug build, so build that first:

```bash
./kotlin build -m androidApp -p android
./kotlin run -m android-lint
```

Test the connection handlers of the iOS client on a Mac, with no simulator:

```bash
swift test --package-path iosApp/NioHandlerTests
```

What these commands check:

- `-p jvm` runs the common tests on the desktop JVM, and the desktop-only tests. `-p android`
  runs the common tests against the Android implementations on the host JVM.
- The common tests cover sync decisions and position reports, wire parsing, server flows, room
  passwords, invite links, file comparison, ping and clock offset, slash commands, resume
  storage, settings backup and rate limiting.
- The render harness writes its images to `shared/build/design-goldens/`.
- The Swift package in `iosApp/NioHandlerTests` tests the line decoder and the TLS handshake
  tracker of the iOS client. Its source is a link to `iosApp/src/NioConnectionHandlers.swift`,
  so the app and the tests build the same file.
- `scripts/coverage.py` runs the `-p jvm` tests with the Kover coverage agent. It fails when the
  line coverage of `app.protocol` and `app.server` drops below `COVERAGE_FLOOR` in the script.
  Raise the floor when coverage grows. Do not lower it. The report is
  `build/coverage/html/index.html`.
- `qualityGates` runs nine checks, such as the string resource and locale checks. `detekt` uses
  the rule set of this repository. The three checks after them are listed in
  [CONTRIBUTING.md](../CONTRIBUTING.md#3-what-the-gates-check).
- Android Lint writes its reports to `build/android-lint/`. Pass `-- --exitcode` to make an error
  fail the run.

The live subtitle test is off by default. It needs the network, and each run uses one download
from the daily quota of the OpenSubtitles key (5 a day on the free plan). Run it only when you
need it:

```bash
./kotlin test -m shared -p jvm --jvm-args=-Dsynkplay.liveSubtitles=true --include-classes=app.subtitles.SubtitleDownloadE2ETest
```

Tests on the host do not prove native decoding, picture-in-picture, backgrounding and
interruptions, lock-screen controls, television remote navigation, or sync between two devices.

- Check these paths on a real Android device over ADB, and on a real iPhone or iPad.
- An Android phone emulator does not count as verification. For television work, see
  [Android TV](#android-tv).
- Check a sync change with two devices in one room. Go through a file change, a pause, a seek,
  the end of a file, backgrounding and a reconnect. A compile on each platform does not show that
  these work.

## Releases

The manual [Release workflow](../.github/workflows/release.yml) runs the quality gates, detekt and
the three checks, and in a second job the desktop tests with the coverage check and the Android
host tests. It builds Android and iOS only after both jobs pass, so a failing test stops the
release before any upload.

- The store uploads are optional. You select the Play track when you start the workflow.
- The desktop packages are on by default: a dmg for macOS on Apple silicon, an msi for Windows and
  a deb for Linux. Each one is built on its own system.
- The macOS app is signed and notarized only when the repository has the secrets
  `MACOS_DEVELOPER_ID_P12_BASE64` and `MACOS_DEVELOPER_ID_P12_PASSWORD`: a "Developer ID
  Application" certificate and its password. Notarization uses the App Store Connect key of the iOS
  upload. Without the certificate, the app has an ad-hoc signature, and the README tells users how
  to open it.
- To test the signed path locally, set `SYNKPLAY_MAC_SIGN_IDENTITY` to a signing identity of your
  keychain before `./kotlin do packageDesktop -m desktopApp`.
- The GitHub release waits for the builds, including enabled desktop builds. It does not wait for
  the store uploads.
- The GitHub release gets the APKs, the IPA, the [web bridge](WEB_BRIDGE.md) and any desktop
  installers. The AAB goes only to the Play upload job.

To make a release:

1. Set `version` in the `app-config` block of `shared/module.yaml`.
2. Write the version into the Android, desktop and Xcode files, then review the change:

   ```bash
   ./kotlin do syncAppVersion
   ```

3. Print the version and the version code that the build uses:

   ```bash
   ./kotlin do printReleaseIdentity
   ```

4. Add the release notes to [`CHANGELOG.md`](../CHANGELOG.md), under a `## <version>` heading.
5. Write a Play summary of that section, by hand, to
   `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`. Put the most important
   changes first. The `storeMetadata` check fails when the summary is missing, longer than 500
   characters, shorter than 40, or a placeholder such as "Maintenance update.", and when
   `CHANGELOG.md` has no section for the version.
6. Run the checks in [Verification](#verification). Commit the release inputs.
7. Start the Release workflow. Select the Play track and the destinations.
8. Check the artifacts and the status of each destination.

A second run for a version that already has a release replaces the files and the notes of that
release, as long as the tag points at the commit of the run. The AltStore feed,
`altstore_yuroyami.json`, gets the version when the release is published, from the
[AltStore workflow](../.github/workflows/altstore.yml). That workflow can also run by hand.

The [release-body script](../.github/scripts/release-body.sh) writes the download table, the
changelog and the dependency table of the release notes. Print the dependency data that it uses:

```bash
./kotlin do printDependencyTable
```

Build the release APKs, the full AAB, the R8 mapping and the native debug symbols on your machine,
into `AndroidAppOutput/`. The script deletes that folder first. Pass `--output <folder>` to write
somewhere else:

```bash
python3 scripts/android_release.py
```

The script builds the two apps one after the other and checks the set of output files. It also
checks that the release certificate signed each APK, and that each APK carries the version being
released. The check needs `apksigner` and `aapt2` from the SDK build tools. The script finds them
through `ANDROID_HOME`, and fails when it cannot. Pass `--allow-unverified` only for a test build
that is not for release. `--full-only` and `--exo-only` build one app.

A local release build needs the signing keystore, `keystore/syncplaykey.jks`, and a
`keystore.properties` file at the repository root. git ignores both. The file holds four keys:

```properties
storeFile=../keystore/syncplaykey.jks
storePassword=...
keyAlias=...
keyPassword=...
```

`storeFile` is relative to `androidApp/`. The CI writes the file from repository secrets. A release
build without the file fails. Set `SYNKPLAY_UNSIGNED_RELEASE=true` to build unsigned files on
purpose. Debug builds need no keystore, so contributors can build them without the signing
credentials.

### App Store encryption answer

`iosApp/src/Info.plist` has no `ITSAppUsesNonExemptEncryption` key since 0.28.0. The file is
committed, and no build step writes it. Voice chat encrypts its audio end to end (X25519 and
ChaCha20-Poly1305, see `docs/VOICE_PROTOCOL.md`), so the encryption answer is given in App Store
Connect for each build.

- Without the key, App Store Connect asks the export compliance questions for each new build. The
  build shows "Missing Compliance" and cannot go to TestFlight or to review before they are answered.
- Do not set the key to true on its own. The upload then fails with "Invalid Export Compliance
  Code", because App Store Connect also expects `ITSEncryptionExportComplianceCode`.
- When the answers need export compliance documentation, Apple must approve it first. Then add
  `ITSAppUsesNonExemptEncryption` set to true and `ITSEncryptionExportComplianceCode` with the
  approved code by hand, and later builds skip the questions.
- Sources: [Complying with encryption export regulations](https://developer.apple.com/documentation/security/complying-with-encryption-export-regulations)
  and [Export compliance documentation for encryption](https://developer.apple.com/help/app-store-connect/reference/app-information/export-compliance-documentation-for-encryption/).

### Reproducing a published APK

The exoOnly APK is built so that anyone can rebuild it from source and compare it with the
published file. IzzyOnDroid checks each release this way. The build needs no keystore, no
`local.properties`, no repository secret and no NDK.

Since 0.27.0, the Kotlin Toolchain builds the app. Release 0.26.0 and older were built with
Gradle. For those releases, follow this section in the docs of their tag.

The build needs:

- git, Python 3, unzip, and wget or curl, with network access. The `./kotlin` script downloads the
  toolchain and the dependencies. No NDK and no C compiler are needed.
- One JDK, or none. The build uses `JAVA_HOME` when it points to a JDK 25, and the toolchain's
  own command line uses `KOTLIN_CLI_JAVA_HOME` when it points to a Java 25 runtime. On Ubuntu
  24.04 both can be `/usr/lib/jvm/java-25-openjdk-amd64` (package `openjdk-25-jdk-headless`).
  Each one that is not set is downloaded. Release 0.28.0 and older need a JDK 21 for `JAVA_HOME`.
- An Android SDK with the packages `platforms;android-37.2` and `build-tools;37.0.0`. Set
  `ANDROID_HOME` to it. The script checks the APK with `aapt2`, `apksigner`, `dexdump` and
  `zipalign` from these Build Tools. When a package is missing, the toolchain installs it.

A `yuroyami.keyOpenSubsApi` entry in `local.properties`, or the `SYNKPLAY_OPENSUBTITLES_KEY`
environment variable, replaces the committed OpenSubtitles key. Your APK then differs from the
published file. Remove both before you build.

1. Check out the tag of the release. A tag is `v` followed by the version, so release 0.27.0 has
   the tag `v0.27.0`.
2. Build the unsigned exoOnly APK:

   ```bash
   SYNKPLAY_UNSIGNED_RELEASE=true python3 scripts/android_release.py --exo-only
   ```

3. Find the APK in `AndroidAppOutput/`. Its name ends in `-unsigned.apk`, so nobody can take it
   for a release. `SYNKPLAY_UNSIGNED_RELEASE=true` skips signing on purpose, even on a machine that
   holds the keystore.
4. Copy the signature from the published APK onto your APK with
   [apksigcopier](https://github.com/obfusk/apksigcopier). The published APK has only an APK
   Signature Scheme v2 signature. Apart from that signature block and the zero bytes that
   apksigner puts before it, it is the unsigned APK.
5. Compare the two files byte for byte.

These parts of the build keep the APK the same on every machine. Keep them when you change the
build:

- The toolchain pins Kotlin, the Android Gradle plugin and R8. The JDK is always version 25, and
  the bytecode target stays 21 (`jvm.release`). Release 0.28.0 and older used JDK 21, and two
  vendor builds of that JDK (Temurin and Ubuntu's OpenJDK) gave the same APK for release 0.25.0.
  Two vendor builds of JDK 25 are not compared yet.
- The `common-ksp` plugin sorts the code that Lyricist generates for the strings. Lyricist writes
  it in the order that the file system lists the string files, and that order differs between
  machines.
- `scripts/android_release.py` writes the APK itself. Each entry keeps the compressed bytes of the
  toolchain build, and the script aligns the entries as `zipalign -P 16 4` does. So the APK does
  not depend on the zlib or the zipalign of the machine.
- The native libraries go into the APK as the dependencies ship them. The Android Gradle plugin
  strips them only when its default NDK is installed. So the script takes them from the build
  before that step.
- R8 keeps the original names in this APK. `scripts/android_release.py` adds `-dontobfuscate` to
  `androidApp/proguard-rules.pro` for the exoOnly build only. Then a difference between two builds
  shows the name of the class that changed. The full APK and the AAB are obfuscated.
- The exoOnly build gets the `resolver` module and its R8 rules from tracked files only: the script
  adds the line `- //resolver` to `androidApp/module.yaml` and the text of
  `androidApp/proguard-rules-resolver.pro` to the R8 rules. It also removes the line
  `- //play-review` from `androidApp/module.yaml`. These changes are the same on every run.

To test a change to the build, build the APK in two clean clones in two different folders, and
compare the two files.

The `reproduce-exo` job of `.github/workflows/release.yml` runs these steps in a clean
`ubuntu:noble` container on every release, with the JDKs from apt. The release stops when the
rebuilt APK differs from the published one, or when the toolchain downloads a JDK.

A `./kotlin` run that fails on a download is tried again, up to three times in all. The
build-tools folder can hold marker files of the packages that the toolchain installed, so the
scripts look only at folders whose name is a version.
