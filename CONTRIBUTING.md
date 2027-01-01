# Contributing to Synkplay

This guide is for people and for coding agents.

- People: read sections 1 to 4 before your first change. Read the rest when you work in that area.
- Coding agents: read the whole guide before your first edit.

Open work lives in [GitHub Issues](https://github.com/yuroyami/syncplay-mobile/issues). The
repository has no planning folder and no private roadmap. A `plan:` label groups the issues of one
plan, and a `tracking` issue holds the goal and the order of work of that plan.

Words that this guide uses:

- A **room** is the group of people who watch together through a Syncplay server.
- An **engine** is one of the video players that the app can drive: ExoPlayer, mpv, KitePlayer,
  AVPlayer, VLCKit or the browser's video element.
- The **reference** is the official Syncplay client and server, written in Python:
  <https://github.com/Syncplay/syncplay>. Several parts of this app match it line for line on
  purpose, so read section 7 before you tidy any of them. Git ignores `syncplay-pc-src-master/`,
  so you can keep a local copy of the reference there.
- The **hosted server** is the Syncplay server that the app can run itself, so that other people
  can join a room on your device.
- The **room controls** are the buttons, the seek bar and the chat that show over the video.

---

## 1. Ground rules

- Stay on `master`. Do not create a branch, a worktree or a pull request unless someone asks for
  one.
- Do not use em dashes or en dashes in code, comments, documentation, commit messages or issue
  text. Use a colon, a comma, parentheses or two sentences.
- Keep comments to one or two lines. Say why, not what. A file full of narration is worse than a
  file with none.
- Write for a reader whose first language is not English and who has five minutes. Use short
  sentences, plain verbs and one idea per sentence.
- A contribution is licensed under the AGPL-3.0 with the
  [app store exception](APP_STORE_EXCEPTION.md), like the rest of the code.
- Do not commit secrets. The release build reads the signing keystore and its passwords from
  `keystore.properties` at the repository root, which git ignores.
- Two API keys are in the repository:
  - The KLIPY key (the animated image search) is committed on purpose, so that outside builds
    match the published ones.
  - The OpenSubtitles key has a committed fallback. The `SYNKPLAY_OPENSUBTITLES_KEY` environment
    variable, or a `yuroyami.keyOpenSubsApi` entry in `local.properties`, replaces the fallback.
- An Android phone emulator never counts as verification. Test on a real device over `adb`, or
  check the code by reading it and say that this is what you did.
- For television work, you may use the Android TV emulator. See
  [Android TV](docs/DEVELOPING.md#android-tv) for the setup. A real television still decides the
  final pass.

## 2. Before you commit

The build uses the Kotlin Toolchain: the `./kotlin` script at the repository root, with
`project.yaml` and one `module.yaml` per module. On Windows, use `kotlin.bat` in place of
`./kotlin`. The script downloads the toolchain, the JDK and Kotlin itself on the first run.

Run the gates. They are fast, and they catch things that review does not.

```bash
./kotlin test -m shared -p jvm
./kotlin do qualityGates
./kotlin do detekt
```

If you changed Android or iOS code, also compile that side:

```bash
./kotlin build -m shared -p android -p iosSimulatorArm64
```

If you changed `shared/src`, also compile the web target:

```bash
./kotlin build -m shared -p wasmJs
```

A Kotlin compile does not prove that the Swift bridges still work. If you changed anything that
the iOS app calls across the Kotlin and Swift boundary, build the Xcode project against the new
framework.

`scripts/coverage.py` checks the line coverage floor of the `app.protocol` and `app.server`
packages (`COVERAGE_FLOOR` in the script). It runs the desktop tests with the Kover coverage agent.
The Release workflow runs it too. Run it when you change those packages:

```bash
python3 scripts/coverage.py
```

The floor is a ratchet. Raise it when you add tests. Never lower it to make a build pass.

For an Android release:

- Add a store note under `fastlane/metadata/android/en-US/changelogs/`, named by the version code.
  Write it by hand as a summary of the version's `CHANGELOG.md` section. It has 40 to 500
  characters and is not a placeholder such as "Maintenance update.", or the `storeMetadata` check
  fails.
- The version code is `1`, then the major version in three digits, the minor version in three, the
  patch in two and the rebuild number in one. So 0.25.0 with rebuild 1 is `1000025001`.

### Other commands

Run the desktop app:

```bash
./kotlin run -m desktopApp
```

Print the release identity (versions, build numbers, application id and iOS deployment target):

```bash
./kotlin do printReleaseIdentity
```

Write the app version and the build numbers into the Android, desktop and Xcode files:

```bash
./kotlin do syncAppVersion
```

Check that every platform file has the app version, that the store texts fit, and that the
default strings match the English strings:

```bash
./kotlin check appVersion storeMetadata defaultStrings
```

Build both Android APKs and the bundle into `AndroidAppOutput/`. The script deletes that folder
first:

```bash
python3 scripts/android_release.py
```

After a dependency change, write the data file of the licences screen again, and commit it with the
change. The release workflow fails when the file is out of date:

```bash
python3 scripts/licences.py
```

To log every protocol line that the app sends and receives, set `SYNKPLAY_DEBUG_PROTOCOL=true`
for the build.

### The app-config plugin

`app-config` is a local build plugin in `build-plugins/app-config`. Its block in
`shared/module.yaml` holds the app name, the version, the rebuild number, the two API keys and the
brand colors. The plugin generates `KiteBuildConfig`, the object of constants that the app reads.

- The Android, desktop and Xcode files hold their own copies of the version. They are committed,
  so Xcode can build without a Kotlin run first.
- After you change the version or the rebuild number, run `./kotlin do syncAppVersion`. The
  `appVersion` check fails until you do.
- `IS_DEBUG` is true for an Xcode Debug build, and for `./kotlin build`, `run`, `test` and `task`
  without `-v release`. Every other run counts as a release, so a shipped file never gets the
  debug-only code.

## 3. What the gates check

`./kotlin do qualityGates` runs the gates in `build-plugins/quality-gates/src/qualityGates.kt`.
Each gate exists because the thing it checks went wrong before. If you add a gate, plant a
violation first and confirm that the gate fails on it.

| Gate | What it stops |
|---|---|
| `checkProtocolThrows` | A call to `error`, `check`, `checkNotNull`, `require` or `requireNotNull` in inbound protocol code or in the hosted server's `ClientConnection.kt` |
| `checkStringResources` | A duplicate string or plural key in any language |
| `checkLocaleParity` | A key that exists in a translation but not in English, or a `locales_config.xml` whose languages differ from `language_codes`, the list of languages that the app offers. It only reports missing translations, unless you set `SYNKPLAY_STRICT_LOCALES=true` |
| `checkStringArguments` | A translation whose placeholders differ in order or number from English, or an English string that repeats a placeholder |
| `checkPlaceholderComments` | An English string with a placeholder that has no comment directly above it naming each placeholder |
| `checkDeadResources` | Nothing. It only warns about strings and drawables that nothing references |
| `checkSettingsReachable` | A preference that declares a title, a summary and an icon, but that no settings or engine code names |
| `checkDestroyContract` | An engine `destroy()` that does not set `isInitialized = false` before it cancels `playerSupervisorJob` |
| `checkBlockingReads` | A `runBlocking` or `readBlockingOrNull` call in app code, other than the startup read of the preference store in `Datastore.kt`, the helper behind it and the iOS crash hook |

These two checks of the `app-config` plugin run with `./kotlin check`:

| Check | What it stops |
|---|---|
| `storeMetadata` | A store short description over 80 characters, a full description over 4000, a Play release note that is missing, over 500 characters or a placeholder, or a version with no section in `CHANGELOG.md` |
| `appVersion` | An Android, desktop or Xcode file whose version or build number differs from the app version in `shared/module.yaml` |

The `defaultStrings` check of the `common-ksp` plugin fails when `values/strings.xml` is not the
English file without the untranslatable keys.

Other checks:

- `scripts/android_release.py` checks each release APK. It fails when the ExoPlayer-only APK
  carries a native library whose name starts with a forbidden prefix, such as `libmpv`,
  `libkitecodec` or `libkiteplayer`. It also fails when the full APK has an ABI without the
  KitePlayer decoder, `libkitecodec_jni.so`. The ExoPlayer-only build is the Android build with
  ExoPlayer as its only engine.
- The same script fails when the full APK or the AAB holds a trace of the media resolver
  (`RESOLVER_MARKERS`, which include the site names of its settings text), in an entry name or in
  an entry content. The page hosts of the resolver
  (`RESOLVER_DEX_MARKERS`) count only in a dex file, because libmpv and OkHttp name them too.
  The script also fails when the dex files of an ExoPlayer-only APK miss the resolver class or the
  extractor (`RESOLVER_CLASSES`).
- The same script fails when an ExoPlayer-only APK holds any class of a Google Play library, or when
  the full APK misses the review sheet of Google Play (`PLAY_MARKERS`).
- `StoreBuildsHaveNoMediaResolverTest` in `shared/test@jvm` fails when the code of `shared`, a
  module file of a store app, the R8 rules of the store build or the licence file of `shared` names
  the media resolver. It also fails when a string names a media site, or when mpv starts with its
  own link script.
- The design lint is a test in `shared/test@jvm` (`DesignLintTest.kt`). It fails on:
  - a Material 3 component import (`ColorScheme` is allowed)
  - an `sp` literal outside `Tokens.kt`
  - `MaterialTheme` or a ripple outside `Tokens.kt` and `SaveableTheme.kt`
  - text under 11sp
  - a `clickable`, `combinedClickable`, `selectable` or `toggleable` without semantics
- `./kotlin do detekt` runs the default rules of detekt, except the `comments` rule set and the
  rules that `config/detekt/detekt.yml` switches off by name. Each rule reports with the severity
  error, so one finding fails the run.
- `./kotlin run -m android-lint` runs Android Lint on the app with the rules in `lint.xml`. Build
  the debug app first (`./kotlin build -m androidApp -p android`). The reports go to
  `build/android-lint/`.

## 4. How the code is laid out

The app is Kotlin Multiplatform. One shared module holds nearly everything, and thin shells host
it.

| Module | What it is |
|---|---|
| `shared` | The app: protocol, sync, engines, the hosted server and the whole interface. The Android activity, `SyncplayActivity`, is in `shared/src@android` |
| `androidApp` | The Android application: manifest, resources, signing and packaging. It holds no Kotlin code |
| `desktopApp` | A Compose for Desktop window |
| `resolver` | The media resolver: it turns the page link of a media site into a stream. Only the desktop app and the ExoPlayer-only APK link it |
| `play-review` | The review sheet of Google Play. Its library is closed source, so the ExoPlayer-only APK does not link it |
| `webApp` | A browser entry point |
| `webBridge` | The web bridge: a small JVM server that carries the protocol between a browser and a Syncplay server. No app links it |
| `iosApp` | An Xcode project with Swift bridges |
| `build-plugins/*` | Local build plugins: the generated constants and the version sync (`app-config`), the KSP run (`common-ksp`), VLCKit (`vlckit`), the gates (`quality-gates`), the Android release checks (`android-release`) and the desktop installers (`desktop-package`) |
| `tools/android-lint` | A small program that runs Android Lint on the app |
| `tools/echo-test/*` | A small app that measures how well a device removes the movie sound from its microphone ([README](tools/echo-test/README.md)). No Synkplay app links it |

Put new build logic in a local build plugin, as a task, a check or a command.

The source folders of `shared`. A folder named `src@x` holds the code for the platforms in `x`:

```
src ─┬─ src@nonWeb ─┬─ src@jvmShared ─┬─ src@android
     │              │                 └─ src@jvm (desktop)
     │              └─ src@ios
     └─ src@wasmJs

src@nonIos is a side set: src@android, src@jvm and src@wasmJs also see it.

test ─── test@nonWeb ─┬─ test@jvm (desktop)
                      └─ test@android
```

- `src` is the code that every platform runs, and a browser is one of the platforms.
- `src@nonWeb` holds what a browser has no equivalent for: a TCP socket, a native decoder, a real
  file system, a thread that may block.
- `src@jvmShared` holds files that Android and desktop share, not copies. The Netty network client
  lives there. The media resolver is not in `shared` at all: it is the `resolver` module.
- `src@nonIos` holds what the iOS app must not carry. Today that is the request of the update
  check (`GitHubReleases.kt`).
- The `aliases` block of `shared/module.yaml` defines `nonWeb`, `jvmShared` and `nonIos`.
- Before you add code to `src@nonWeb`, ask whether it would compile in a browser. If it would, it
  belongs in `src`.
- The test folders follow the same split. A test that blocks a thread goes in `test@nonWeb`.
  `./kotlin test -m shared -p jvm` also runs the common and non-web tests.
- `./kotlin test` runs only the classes whose names end in `Test` or `Tests`. A test class with
  another name never runs, so end the name of each test class with `Test`.
- **Never write `Dispatchers.IO`, `runBlocking` or a direct file system write in `src`.** Each one
  breaks the web build. Use these instead:
  - `app.utils.ioDispatcher`. On the web it is `Dispatchers.Default`.
  - `readBlockingOrNull`. On the web it returns null.
  - `FileKitCompat`. On the web its functions throw `UnsupportedOperationException`.

Two build checks read source folders, and both find them on disk, so a new source folder is
covered with no edit:

- detekt scans every `src`, `src@*`, `test` and `test@*` folder of `shared`, `androidApp`,
  `desktopApp`, `webApp` and `resolver` (`modules` of the `quality-gates` plugin in
  `shared/module.yaml`). Its exclusions skip every test folder.
- `checkProtocolThrows` scans `app/protocol` in every main source folder of `shared`, including
  `src@jvmShared`, and the server's `ClientConnection.kt`.

## 5. Traps

Each item below is code that looks wrong but is needed, or a rule that prevents a known defect.
In each case, the obvious change is the wrong one. A line that ends with an issue number or a
commit hash points at the change that taught it.

### Playback and the room

The client answers each `State` message from the server with a `State` of its own. This guide
calls that answer the state acknowledgement. The ignore counters (`ignoringOnTheFly` in the
protocol) mark a play state change that the other side has not confirmed yet.

- **Never read a live `isPlaying()` on an outbound path.** VLCKit applies play and pause
  asynchronously, so a stale read makes the public server send out a pause that nobody asked for.
  Read `expectedPlaying`.
- **Call `noteExpectedPlaybackState` before you touch the engine, not after.** Some engines,
  ExoPlayer among them, report the change synchronously from inside `play()` and `pause()`, so the
  other order is a race.
- An engine that never reached the expected state has not left it. While `expectationMet` is false,
  or while no file is open (`isFileOpen`), a stopped engine is no pause. Without this, a phone that
  buffers, or a member with no file, pauses the whole room (#253, #254).
- **An engine's report names its file.** Pass the file to `onEngineFileReady`,
  `onEngineDurationChanged` and `onEngineLoadFailed`. A late report about the last file otherwise
  gives the new one the old length (#261).
- The state acknowledgement sends `play = !paused` from the inbound message. If you put the
  engine's own state there, the room sees an unpause that nobody asked for.
- `pausedChanged` compares the inbound paused flag with the room's last known state, never with
  the player. A comparison with the player sends notices while an engine catches up.
- The periodic state acknowledgement never sets the seek flag. This app owns its player and
  announces real seeks explicitly, so a seek flag there causes a flood of seeks.
- **Announce a seek before you move the engine.** In the other order, the room's own correction
  pulls the player back.
- The room dispatcher (`RoomEventDispatcher`) checks that media is loaded before every play, pause
  and seek. VLCKit also checks in its own play and pause, because its native play reads the media
  before it validates it.
- The drift correction (the rewind, slowdown or fast-forward that brings a player back to the room)
  runs only with media loaded, in the foreground, and with no seek pending. With no media, the
  difference looks like several seconds of lag and fires a notice about nothing.
- The base player installs the media and clears the duration **before** the engine loads, because
  load events read the current media.
- The position that the app sends comes from `reportableStatePositionSec`, not from the engine. A
  client that has just loaded a file would otherwise report a position near zero and pull the whole
  room back.
- A seek's origin and target travel with the sent state in a `LocalSeek`. The `LocalSeek` never
  goes on the wire, and the server's echo returns it only once (`consumeSeekEcho`).
- A seek that the ignore counters hold back stays queued as the latest intent, and a later pause
  or play keeps it. Dropping it or sending it early leaves the room on the slower peer's position
  (f9ea907f).
- A seek of less than one second still moves the player. It only skips the chat notice and the
  undo record.
- Online, the server's echo of a seek fills the undo history. Only solo mode records a seek for
  undo when it sends it.
- `controlPlayback` does nothing while the device is held: nothing reaches the engine and nothing
  goes to the room. A device that listens away (see below) moves its own engine, but sends nothing
  to the room.
- Readiness is the Syncplay feature where each person marks themselves ready before play starts.
  When the room supports it, a play that the readiness conditions refuse marks the user as ready
  instead.
- The seek bar shows a preview while you drag it and seeks once on release. It takes the seek
  origin from the engine on the first drag event.
- Only a press or a drag puts the seek bar in use. Focus alone must never freeze the track.
- An arrow key steps with `stepBy`, which adds the jumps of a held key up and seeks once. A
  `seekBy` for each key repeat floods the room (#309).
- Key the state of the seek bar, the gestures and the chapters to the loaded file (for example
  `remember(media?.location)`), except what a longer-lived pointer handler writes (#312), and check the media again when the seek commits. Otherwise a drag
  that starts on one file seeks the next file (71e1ee6a).
- `analyzeChapters` has one caller, the seek bar. mpv, VLCKit and KitePlayer clear the chapter
  list before they fill it, so a second caller blanks the chapter marks. ExoPlayer, AVPlayer and
  the web engine do nothing there.
- The base `jumpToChapter` only announces the seek, because each engine moves itself. Never add a
  seek to the base.
- On the web, the `<video>` element, or the canvas of KitePlayer, lies under the Compose canvas,
  which is erased over it. Do not move it into `HtmlElementView`: that covers the room's controls and
  takes their clicks (#217).
- Keep every engine's position sample fresh on a timer. The room reports that cached sample and
  extrapolates it for 2 seconds at most, so a frozen sample pulls every peer back (#158).
- Keep the video surface composed once the player is ready. Hide it with an `alpha` modifier placed
  before the `background` modifier. Then the engine is not torn down, and an empty room does not
  paint black.
- The video layer keeps one place in the composition in both room layouts, and only its bounds
  change in portrait. A rotation then keeps the engine and its surface (#238).
- On Android, set the picture-in-picture flag before you ask the system to enter
  picture-in-picture. Then hide the room controls.
- On Android, the whole app window becomes the picture-in-picture window. There the room composes
  the video and `FadingMessageLayout`, and nothing else. The layout ignores the state of the room
  controls, because the Home key can enter picture-in-picture before they hide. It shows
  `PIP_LINES` lines at most, and each line always has a plate. `PipChatTest` checks this.
- On iOS, the picture-in-picture window floats over an app that keeps its full size
  (`pictureInPictureFloats`). The room keeps its normal layout, and `PipFloatingCard` fills the
  video area. Read `collectPipFillsWindow()` for layout, and `hasEnteredPipMode` for the
  lifecycle.
- Android keeps the last picture-in-picture parameters and merges new ones into them. So set
  `setAutoEnterEnabled` in every update, also to false, and turn it off when the room screen
  leaves (`onRoomScreen`). Otherwise the Home key opens picture-in-picture outside the room.
- Android 8 to 11 have no auto-enter, so `onUserLeaveHint` asks for picture-in-picture there. The
  system also calls it when the app opens a screen of its own, such as a file picker, so the
  activity skips it then.
- On Android, the room has no picture-in-picture key. The window opens by itself when the person
  leaves the app from a room that shows a picture, playing or paused, or from a room with other
  people and no file (`opensWindowOnLeave`, read by `entersOnLeave`). With no file, the window
  shows the room artwork and the newest chat lines. A solo room with no file opens no window. So
  `offersPictureInPictureKey` is false there, and the rail and the More page show no key.
- Android 12 and later decide on auto-enter from the last parameters that the app set. So the
  room calls `onPlayback` for each play state, each loaded file, each removed file and each new
  track list, and the activity builds the parameters again. A file without a picture, or with its
  video switched off, then opens no empty window.
- With no file, the picture-in-picture parameters set 16:9 each time (`pipWindowShape`). Android
  merges new parameters into the old ones, so a shape that is left out keeps the shape of the last
  video.
- iOS opens the window by itself only while the video plays
  (`canStartPictureInPictureAutomaticallyFromInline`). AVPlayer sets the flag, and VLCKit sets it
  in its own controller. KitePlayer builds its window surface only when `start()` runs, so it
  cannot open the window by itself. For these reasons, iOS keeps the key.
- An iOS engine reports its picture-in-picture window through `pictureInPictureChanged`, never by
  writing `hasEnteredPipMode`. A window that closes while the app is in the background must start
  the hold, because the app's stop call skipped the room while the window was open.
- AVPlayer's picture-in-picture play and pause key changes the rate directly. While the window is
  open, the engine sends that change to the room. A pause right after the headphones go away
  holds this phone instead.
- The room screen tells `platformCallback.onPlayback` each play state that the engine reports. On
  Android, the play or pause key of the picture-in-picture window reads `isNowPlaying`. Some engines
  set it a moment after `pause()` returns, and a pause from another person never goes through
  `controlPlayback`. So the call in `controlPlayback` alone leaves the old key in the window.
- When the app stops, the player pauses on this device only, unless the app is in
  picture-in-picture or the "Keep the sound in the background" setting applies. The room is not told.
- "Held" and "away" are two different states. A device is held while any `HoldReason` is set: it
  stays paused, reports the room's position and takes no correction. A device is away while the
  room is off screen. An away device that is not held listens away: it plays the sound, follows
  the room and never sends a pause, a seek or a correction to the room.
- The first-sync step skips a held device. Without that check, a reconnect or a new file while
  held seeks the whole room to the held device's stale position.
- The sync field `isInBackground` (in `SyncContext` and `PositionInputs`) now means "held". Keep the
  name, because the replay JSON files use it as a key.
- Hold only through `hold(reason)` and release only through `release(reason)`. They pause once on
  the first reason and re-anchor once on the last. A direct `pause()` from platform code leaves
  the room thinking this device still plays.
- Android starts the media service in the foreground while the room is on screen with background
  sound possible (`backgroundSoundReady`). Android 17 refuses a foreground start from the
  background without an error, so a later start leaves a locked phone silent.

### Engine lifecycle

- **Destroy in one order: set `isInitialized = false`, cancel `playerSupervisorJob`, then release
  the native engine.** A position tracker that outlives teardown reaches a released engine.
  `checkDestroyContract` checks the first two steps. It does not check the release step.
- mpv starts a new core for every file. Stop the old core's flows before that core closes, so that
  its last events (an end of file, a shutdown) never reach the next file.
- mpv runs with `keep-open=always` and `idle=yes`, so a core survives the end of its file and a file
  that cannot open. `eof-reached` reports the end then, not the `EndFile` event (#257, #281).
- AVPlayer keeps one player and swaps its item. A new player for each file leaves the old one sounding
  and "playing", and loses its volume (#258).
- ExoPlayer's audio focus handling stays off. With it on, an audio focus loss pauses ExoPlayer, and
  the app sends that pause to the whole room.
- ExoPlayer's playback reads the video cache but never writes to it, and only `ExoBufferAhead`
  writes. A playback that writes keeps every byte that it plays, and the cache grows past its
  window. Each load also gets its own cache key, so a link whose file the server replaced never
  plays old bytes.
- `SeekMapReportingExtractors` must pass every setting of `ExtractorsFactory` on to the real
  factory. A setting that it drops (subtitle transcoding is one) stops the subtitles inside a
  file from showing.
- The base `seekTo` writes the target into the position sample at once, so the next state
  acknowledgement reports the target. Every other engine calls it before it seeks. VLCKit calls it
  only when it submits a held seek to the native player.
- The base `seekTo` has no hold check. `controlPlayback` and the sync decision handle holds.

### VLCKit on iOS

VLCKit is the iOS engine built on libVLC. The app pins VLCKit 4.0.0a26 (`vlcKitVersion` of the
`vlckit` plugin in `shared/module.yaml`).

- Keep these VLCKit protections. Each one defends against the asynchronous behaviour of VLCKit 4:
  - the post-seek guard (`seekGuard`)
  - the first-frame priming flag (`primingFirstFrame`)
  - the replay of a play that a held-back pause overrode (`VlcDeferredPlay`)
  - the 250 ms debounce on the Paused state
  - the deferred startup seek (`VlcSeekRequests`)
  - the drawable barrier (see below)
- VLCKit's `time` property reads an interpolated cache that can stall while the video plays. Read
  the native clock through `VlcClock.h`, which the engine polls every 250 ms (#158).
- `VlcClock.h` borrows VLCKit's native player pointer. Never release the pointer, because the
  wrapper owns it (71e1ee6a).
- The native VLC clock returns 0 once its input stops. `VlcClock.h` reports that as unavailable,
  so the end-of-file check keeps the last real position (71e1ee6a).
- Since libVLC 4.0.0a20, the native time and length are in microseconds. `VlcClock.h` returns them
  as they are, and `vlcMillisFromMicros` rounds them to milliseconds. VLCKit's own time API
  (`setTime:`, `VLCTime`, chapter offsets) still uses milliseconds. Recheck both units on any
  upgrade.
- Since libVLC 4.0.0a20, a pause that arrives while the input buffers waits until the buffering
  ends. This applies to `:start-paused` on new media and to a pause right after a seek. Until the
  pause happens, the input reports Playing and ignores a play. `primingFirstFrame` hides that
  Playing state at the start, and `VlcDeferredPlay` plays again when the late pause arrives.
- Since libVLC 4.0.0a20, buffering is not a player state. `mediaPlayerBufferingChanged` reports it
  from 0 to 1, and sends exactly 1 when the buffer is full. The first open sends no 0, so the
  Opening state starts the waiting indicator.
- Since libVLC 4.0.0a23, libVLC repaints the video when the app returns to the foreground. The
  engine repaints the video itself only after picture-in-picture closes.
- Keep `VLCEventsLegacyConfiguration`. Without it, VLCKit 4 runs callbacks on libVLC threads, some
  of them under its timer lock, where a native getter can re-enter libVLC (#156).
- Legacy delivery queues only the state value, and the wrapper's `state` is a cache. Check the
  live native state with `SyncplayVlcStateMatches` before you act on an event (71e1ee6a).
- Compare VLCKit media with `compare()` or with the native descriptor, never by reference or URL.
  On 4.0.0a19, MediaChanged swapped the wrapper for the same file (71e1ee6a). Newer versions reuse
  the wrapper, but a reference compare still proves nothing about the native media.
- The drawable barrier, `player.drawable = player.drawable` before `setMedia`, is not a no-op. The
  synchronous setter drains the queued play and pause calls (71e1ee6a).
- After a media swap, VLCKit can report the old Playing state before the new input exists.
  `VlcSeekRequests` holds one startup seek until the input can seek, for 30 seconds at most
  (71e1ee6a).
- A paused VLC seek leaves the native clock on the old position until playback resumes.
  `VlcSeekGuard` holds the target on purpose, so never force playback to confirm the seek
  (71e1ee6a).
- VLCKit's seek-end signal is not an acknowledgement of one seek. Only the native clock reaching
  the target shows that a seek landed, and `VlcSeekCompletion` waits for that (71e1ee6a).

### Protocol and wire format

The Syncplay protocol sends one JSON message per line. This section names these message types:
`Hello` (the handshake), `State` (play state and position), `Set` (changes to the room, a user or
the playlist) and `List` (the user list).

- **Malformed inbound input must throw `SerializationException` and nothing else.** The hosted
  server's `ClientConnection.handlePacket` drops the client on any exception. Only a
  `SerializationException` gets the error "Failed to parse message". Any other exception gets
  "Internal server error" and is logged as a broken handler, so a malformed line must not look
  like a bug. `checkProtocolThrows` enforces the rule.
- The client's `NetworkManager.processPacket` skips a line that it cannot parse, whatever the
  exception, and keeps the session. The reference client drops the connection instead. The skip is
  on purpose, because the official server sends shapes that strict models reject (#152).
- Catch a TLS handshake failure inside `RoomCallback.onReceivedTLS`. The catch there ends the
  connection and starts a retry.
- A server `Error` ends the connection for good (`RoomCallback.onServerError`). The server closes
  the socket after it, and a retry would be refused again. The one exception is an error that
  names `startTLS` while the TLS question is open. That server has no TLS, so the room goes on
  without it.
- A transport reports a socket that closed during the handshake with `callback.onConnectionFailed()`.
  That call waits for the lines that arrived before the close (`NetworkManager.afterPendingLines`),
  so a server `Error` reaches the room before the closed socket does.
- **The inbound consumer, which handles server messages one at a time, must never suspend on the
  main thread.** The state handler starts its work on Main with `launch` and does not wait for it.
  A `withContext(Main)` there can deadlock the whole pipeline at cold start.
- Encode each wire message through its own `toJson()`. Encoding through the `WireMessage`
  interface type uses the polymorphic serializer, which adds a `"type"` class discriminator that
  the protocol does not allow.
- The `List` request placeholder defaults to `JsonNull`, not to a Kotlin `null`. With a Kotlin
  `null`, the message becomes `{}` and the server does not recognise it.
- **Position on the wire stays full precision.** Rounding breaks the server's own desync
  detection and its choice of the slowest watcher.
- A controlled room is a room that only its operators can control, after they enter the room's
  operator password. Keep the file comparison and the controlled-room hashing byte-identical to
  the reference. A tidied regex breaks file matching and operator passwords across clients.
- Never send a `features` key inside a `Set` message. The reference server has no handler for it
  and drops the sender's connection. `SetFeaturesIsInboundOnlyTest` fails the build if a builder
  emits one. `Hello` sends `features` on purpose.
- The TLS request is written byte for byte as Syncplay PC writes it, with the spaces. Some servers
  sit behind a proxy that compares the raw line and drops anything else (#252).
- Syncplay PC reads many keys without a default and disconnects when one is missing, such as `file`
  in each `List` row. `SyncplayPcKeysTest` checks the raw JSON of the hosted server (#255).
- The hosted server takes browsers on the TCP port. `WebSocketGate` must stay the first handler of
  both Netty pipelines, and the iOS server must read and write only through `ClientLines` (#218).
- The web client counts a bridged socket as open only after the bridge says that the server is
  connected. Before that, a dial that fails looks like a lost connection instead of a failed one.
- `WebSocketBridge` in `shared` and `BrowserLink` in `webBridge` hold the same close codes and the
  same ready message. The two modules share no code, so change both together.
- People run older versions of the bridge next to their own servers, while the web app is always the
  newest. So never change the path `/synkplay-bridge/`, the `server` query, the ready message or the
  meaning of a close code. Only add to them (#331).
- `Hello`, `State`, the TLS request and every `List` request never go into the replay queue for a
  reconnect. A replayed `State` carries an old position and pulls the room back.
- The reconnect re-anchor (`resetSyncAnchorForReconnect`) also clears the ignore counters. The
  file-load re-anchor (`reanchorSyncOnFileLoad`) does not. Do not merge them.
- Fast-forward needs the fast-forward setting. Then it applies only to a person who cannot control
  a controlled room, or to a user who turned on the option that stops the room slowing down for
  them (`dontSlowWithMe`). This matches the reference client.
- The server password digest is lowercase hex on both sides, as the reference's `hexdigest` makes
  it. Uppercase breaks every server.
- Apply the playlist change of a `Set` message before its playlist index, so that a bundled index
  resolves against the new list.
- The roster (the list of people in the room) models only the current room. Joins to other rooms
  become notices.
- Never send `uiMode` in the features of `Hello`. Syncplay PC always sends it, and the official
  server adds it for a PC client that sent no features. `canShowGifs` reads a member with `uiMode`
  and without `gifs` as Syncplay PC, which cannot show GIFs.
- A new feature that writes something into chat for other clients needs a claim in the features
  of `Hello` and a check of the other members before it writes. Syncplay PC shows every chat line
  as text. `gifs` and the voice entry are the two such claims today.
- On a server without the voice relay, a client writes a control line only when every other member
  of its room has a voice entry (`VoiceSignalling`). A link that is up stays up. Keep the join and
  leave path (`VoiceController.onMembers`) as well as the `List` reply, or a member without voice
  can see a line before the next `List` reply.

### Interface

Glass is the frosted, see-through panel style, built with the Haze library. The render harness
(`DesignHarness` in `shared/test@jvm`) draws composables without a window, and it can press
keys.

The portrait room is the room screen in a window taller than wide, outside picture-in-picture
(`RoomPortraitFrame`). From top to bottom it has the status strip, the stage (the 16:9 video area),
the tab row, the main box (chat, or one page in place of chat) and the composer (the chat input
row).

Glass:

- Glass inside a Haze source cannot sample the capture that contains it. So the glass style keeps
  the default `Behind` source selection: with `All`, the render thread recurses until it dies.
- Glass inside the room samples the room's own capture of the video layer (`roomHazeState`), never
  the app-wide capture that it sits inside.
- Only `glassEnabled()` and `glassEnabledNow()` decide whether glass is on. ExoPlayer and mpv
  choose their video surface from `glassEnabledNow()` once, when they are created. KitePlayer reads
  `glassEnabled()` during composition and switches its render path live.
- Glass keeps a transparent background, a 40 percent inner dim applied before the tint, and Haze's
  Performance mode, which samples the capture at a lower resolution. The dim is black on dark
  themes and white on light themes.
- Glass cannot sample a `SurfaceView` or a native video view. Over one, a glass panel shows a plain
  tonal fill, and that is correct. With glass on, ExoPlayer and mpv draw into a `TextureView` and
  KitePlayer draws on the Compose canvas, so glass can blur their video.
- Below Android 12 and on low-memory devices, `videoSurfaceSupportsGlass()` is false, so ExoPlayer
  and mpv keep the `SurfaceView`.
- Pages in the portrait main box have no video under them. They get a null `LocalHazeState`, so
  glass falls back to the tonal panel and runs no capture (#238).
- The tonal panel is translucent. So each page in the portrait main box draws the room ground under
  itself (`PageGround`, or the ground in `PortraitPage`). Without it, chat shows through the page.

Frames and the room controls:

- Every dialog and panel goes through the one `Modal` frame (`Modal.kt`). `Modal` owns the dialog
  window, the scrim, the entry focus, scrolling, the keyboard inset, Escape and Back.
- Four small overlays are plain `Popup`s instead: the long-press menu of a GIF in chat
  (`ChatMediaMenu.kt`), the desktop hover tooltip (`GlyphButton.kt`), the help tip (`HelpTip.kt`)
  and the recent rooms layer on the home screen (`RecentRooms.kt`).
- In the desktop test scene, a plain `Popup` that takes focus does not close on Escape. So the
  recent rooms layer closes on Escape in its own key handler.
- The recent rooms layer is a popup so that it takes no room in the home form. Opening it moves
  nothing on the home screen: `RecentRoomsLayerTest` checks the join row and every labelled node
  on each frame.
- `fillMaxWidth(fraction).widthIn(max)` never caps anything. A width cap has to be one layout step,
  as in the `widthFraction` modifier of `Modal`.
- Give a modal one accent or primary action. Each one claims the modal's entry focus, and with two,
  the first one attached takes it (533fd252).
- The room controls fade out and stay composed, because the chat draft, the GIF drawer and the drag
  state of the seek bar live inside them. Only picture-in-picture and the lock mode remove them.
- In the portrait room, only the stage fades. Chat and the pages sit under it, so only scrubbing,
  the leave and managed room dialogs and a resting mouse pointer hold its controls up (#238).
- A tap on the room background with the keyboard open only clears focus. Without the keyboard, and
  once the player is ready, the tap hides the room controls. In the portrait room, only a tap on
  the stage counts, and the gestures act only there too (#238).
- Hidden room controls must not own remote focus. The video layer takes it and handles wake keys
  (`HiddenControlsAccessTest`), because Compose can consume keys before `Activity.onKeyDown`.
- A direction-pad key shows hidden room controls when a video is loaded and the screen is not
  locked. Centre and Enter also play or pause, Left and Right seek, and Up and Down only show them.
  Centre and Enter act on release, because focus moves to Play 150 ms after the controls show and
  the repeats of a long press would press Play too (#177).
- Room gestures ignore drags that start inside the system gesture, cutout and waterfall insets. The
  top and bottom guards are at least 8 percent of the height. The portrait stage is clear of the top
  and bottom screen edges, so it keeps only the 8 percent guards (`screenEdges = false`, #238).
- Anything that a long-lived pointer coroutine reads goes through `rememberUpdatedState`. The
  activity handles its own configuration changes, so a rotation restarts nothing.

The portrait room:

- The portrait layout turns on the one-page mode of `RoomUiStateManager` (`onePage`). In this mode,
  a page that opens closes every other page: the side panels, the GIF drawer (`gifPanelVisible`),
  the Controls page (`controlPanel`) and the More page (`railActionsExpanded`) (#239).
- Open and close a page only through its toggle function, such as `toggleGifPanel` or
  `toggleMorePage`. A flag that you set directly skips the one-page rule, and two pages can then
  stack.
- When the one-page mode starts, one open page stays. The GIF drawer wins, then a side panel, then
  the Controls page, then the More page. Outside the mode, the landscape rules stay: a panel and the
  GIF drawer can be open together.
- In the one-page mode, `back()` shows chat when a page is open. With no page open, Back asks to
  leave. Back never changes the view of the room (#244, #249).
- The app remembers the last room and its open panels (`RoomMemory`, the `misc_last_room`
  preference). The same server, port and room name reopen those panels. A new page or panel flag
  in `RoomUiStateManager` must also go into `RoomPanels`, `panels()` and `restore()`.
- `invalidate()` cancels the saving of the panels before it resets them. Keep that order, or every
  room reopens with no panel.
- A nested settings page needs a key (`InlineEditorHost.open`). The settings panel reopens a stored
  page when the row with that key appears.
- Every room of `RoomRig` has the same server and name. The rig sets the last room before each
  test and clears it after, so a test never inherits the panels of another test.
- The room has two views, landscape and portrait (`RoomOrientation`). The room opens in the view
  that `ROOM_ORIENTATION` stores, and landscape is the default. The device never picks the view,
  and no settings row shows it (#249).
- The full-screen key is the only control of the view. A tap turns the room to the other view and
  stores that view, so the view lasts across rooms and restarts. In the landscape room of a phone
  or a tablet, the key is the first room action behind the rail's More cell, because it is rarely
  used. The desktop and web apps keep the key on the bottom bar, and there it switches the
  window between full screen and windowed. A column rail of these two apps has no More cell: it
  always shows the room actions (`PlatformCallback.keepsRoomActionsOpen`). The web app also goes full
  screen when a room opens, and again after a file dialog, because Chrome leaves full screen for the
  dialog (`WebPlatformCallback.enterFullScreen`). On a phone, the key follows the window shape:
  a tall window offers landscape, and a wide one offers portrait. So the key stays true where the
  system ignores the request.
- A stored value that is not a view, such as the old `Auto`, reads as landscape
  (`RoomOrientation.of`). `RoomOrientationMigration` only removes the key of the old "Follow
  device rotation" switch.
- On a phone or a tablet, show the full-screen key only where `platformCallback.canHoldLandscape`
  is true. Android 16 and later ignore an orientation request on a screen whose smallest width is
  600dp or more, when the app targets API 36 or later, and Synkplay does. iOS 15 applies a new
  orientation mask only at the next rotation.
- The seek row of the portrait stage holds, from start to end, the full-screen key, the seek bar
  and the add key (`PortraitAddKey`). The add key opens and closes the add media page, so the tab
  row has no add tab. Before a file loads, the large add key sits under the logo, and the
  full-screen key keeps its corner at the start.
- Notices sit at the top centre of the stage while its controls are hidden. While the controls
  show, the stage has no free row between the Controls key and the play key, so the notices sit
  under the stage. There they push the main box down (`NoticeInset`), so a notice covers no chat
  line and no page header.
- The status strip (`RoomStatusStrip`) is the band above the stage. It shows the time of day, the
  connection, the room name and the state text, so nothing of the status sits on the video. The
  strip is as tall as the status bar at rest or the notch, whichever is taller, and at least as
  tall as the room name with a margin (`portraitStripHeight`). A solo room has the strip too, with
  the clock alone.
- The status bar at rest is its height when it shows, whether or not it shows now
  (`statusBarsAtRest` of `PlatformCallback`). On Android it is `statusBarsIgnoringVisibility`,
  which `maskHiddenSystemBars` does not change. So the strip never moves when the system shows or
  hides its bars, for example with the keyboard or the GIF drawer.
- The strip and the composer have one ground colour, `Palette.roomBar`: the panel colour laid on
  the room ground, so it is opaque.
- The clock of the strip shows hours and minutes in the 12-hour or 24-hour format of the device,
  without AM or PM (`generateClockstamp(period = false)`). It wakes on each minute boundary, so the
  strip does not recompose between minutes. A screen reader skips the clock, because the strip is
  a live region and would speak each new minute.
- The room screen reads `portraitStripHeight` once. The strip, the stage, the video layer and the
  notices all take that one value as plain padding or height, never `windowInsetsPadding`. Two
  reads of the insets in two places can differ for a frame, and then the strip and the video do
  not line up.
- While the system shows its own status bar over the room (split screen, or a phone that brings
  the bar back), the strip keeps its ground and its height, but shows nothing, so two clocks never
  overlap. Android 11 and later report the bar to `SystemStatusBar` from the decor listener of
  `maskHiddenSystemBars`, before the mask: the bar shows while its inset at the top of the window
  is not zero. Below Android 11 the insets keep the height of a hidden status bar, so nothing is
  reported there. The other platforms report nothing.
- The strip keeps its text out of the camera cutouts. On Android, `reportTopCutouts` puts the
  cutouts of the window insets into `TopCutouts`, an empty list when there are none. The other
  platforms report nothing, and the strip then takes a notch in the middle, with a width guessed
  from the height of the inset (`middleNotchShare`). A report of no cutouts gets no guess, or a
  phone without a notch would get a gap in the middle of its strip.
- Beside a wide notch, as on an iPhone with a notch, a side of the strip gets less than 80dp. The
  strip is then compact (`CompactStretch`): it keeps smaller margins, and it drops the lock, the
  episode tag and the people glyph. The strip is compact too when the clock, the connection
  square, the lock and the episode tag do not fit whole at the start (`startFloor`), as beside the
  Dynamic Island. The clock always stays, and the room name gives way first.
- `reportTopCutouts` listens on the content view, because `maskHiddenSystemBars` owns the insets
  listener of the decor view. A second listener on the decor view replaces the first one.

Chat:

- Put each chat row's tap shield (an empty tap handler, so that a near miss does not hide the room
  controls) before its inset padding. Apply the cutout inset to each row, not to the column. Never
  reuse the outer modifier on the inner text field.
- The landscape chat sits at the start edge. It pads that edge by the deeper side of the cutout
  (`mirroredCutoutInsets`), so its keys keep clear of the screen corner whichever way the phone is
  turned. The rail and the side panels use the same insets on both sides.
- The GIF key comes first in both composers, then the voice key. A room without chat has no
  composer, so there the voice key stays on the bottom bar of the landscape room and at the end of
  the portrait tab row.
- The voice key opens the voice panel (`VoicePanel.kt`) with three sliders: Hear, Speak and the
  media volume. Hear and Speak also set the voice mode, so keep that rule in `applyHearLevel` and
  `applySpeakLevel`, where `VoiceRegressionTest` covers it. The consent card shows only until the
  first yes.
- Wrap the sender and the message body in separate first-strong isolates. Event lines are not
  wrapped as a whole, but each name inside them goes through `isolated()`. The name colouring finds
  names by those isolates.
- Mark chat messages as seen only while the room controls are visible, and keep `seen` a plain
  field. Otherwise the fading chat shows nothing. In the portrait room, the chat stays on screen, so
  a line counts as seen while no page covers the chat (#238).
- Force-clear the chat focus when the room controls hide, or the keyboard stays up behind a field
  that nobody can see. In the portrait room, the composer stays on screen. A hide there clears focus
  only inside the stage, and a show takes focus only when nothing under the stage holds it (#238).
- The lines of one person form a group (`grouped`: the same sender within a minute). A 2dp dash in
  the person's colour runs down the start edge of the whole group, like the dash of an event line.
  A GIF or a sticker sits under the name, with no card around it.
- A tap on a chat line shows its time. On a line that shows the name, the time sits on the name's
  line ("Sam - 9:05 PM", `NameLine`), and the row keeps its height, so the lines shown while the
  room controls are hidden keep their places. A long name gives way with an ellipsis. On a line
  without a name (a grouped line or an event), the time sits above the line.
- While the chat list follows the newest line, it keeps its end in view whenever its layout changes
  without a new message: the newest row grows, or the list gets shorter (the keyboard opens). Only
  a scroll by the reader ends the following. Without this, the list keeps its first row in place,
  and the newest line slides under the bottom edge.
- In the landscape room, the chat dock ends above the keyboard (`keyboard` of `RoomFrame`): its
  bottom padding is the larger of the keyboard and the bottom bar with the gesture area. The
  composer sits at the top of the dock, so without this the newest messages hide under the
  keyboard while the person types. The other docks do not move.
- In the landscape room, the picture also ends above the keyboard while the chat field has the focus
  (`rememberPictureLift`), so the subtitles stay in view. It resizes once, after the keyboard stops
  moving, because a native video surface stutters when it resizes on every frame (#160).
- A dock of the landscape room takes every touch inside its bounds, also where it draws nothing
  (`holdsHudWhileHovered` is a pointer input, and the docks are siblings). So a dock must not be
  larger than what it shows. The bottom bar pads for the gesture areas of the sides and the bottom
  only. With the top area too, the bar grows on a phone, and the newest chat line under it gets no
  tap.
- `nameColor` gives each person a colour. The local user keeps the self colour. Every other person
  gets one of 15 shades of the friend colour (`shadeOf`): five hue turns of up to 48 degrees, each
  at three lightness steps. The name picks a shade through an FNV-1a hash (`preferredShade`).
- In a room, `personShades` moves a person whose shade is the same as, or next to, the shade of
  someone who came earlier. So up to four people always stay two steps apart, and a later message
  never moves a shade. The room screen provides the result as `LocalPersonShades`, so every chat
  view gives a person the same colour.
- Do not change the hash or the shades, because every person in every room then gets a new
  colour.
- In the portrait main box, each group has a band of its own (`chatBands`), and the bands take
  turns between the room ground and `ChatBand`. The bands fill the full width, so the chat pane
  there has no side margin.
- Chat in the portrait main box sits on the room ground, not over video (`ChatBox` with
  `onGround`). Its text is never smaller than `Type.note`, and it has no outline, shadow or
  background. The chat settings for outline, shadow and background apply to the landscape room only
  (#242).
- Build the style of chat over video with `overVideoStyle`, never by hand. The chat list, the lines
  shown while the room controls are hidden and the fading lines all use it, so a line looks the
  same in each.
- The outline and the shadow of chat text are in dp (`OutlinedText`). The outline setting counts
  steps of `OutlineStep`. Before 0.27.0 it counted pixels up to 30, so `overVideoStyle` takes a
  stored value above `MSG_OUTLINE_MAX` as `MSG_OUTLINE_MAX`.
- The background setting draws a black plate behind each line over video, only as wide as its
  text (`Modifier.plate`). The plate draws 1dp outside the line at the top and the bottom, so a line
  has the same height with and without a plate. The lines shown while the room controls are hidden
  rely on that, because they take their places from the chat list.
- Over video, a neutral event line is as light as chat text (`eventColor`). On the room ground it
  keeps the event colour.
- The portrait composer is `ChatComposer` with `bar`. While the GIF drawer is open, its field is the
  drawer's search, so a tap on the field closes any other page and keeps the drawer.
- The portrait composer bar runs to the bottom edge of the screen. It pads its content for the
  keyboard and the gesture area, and its ground fills that inset. So the tab row and the main box
  above it never pad for those insets. The main box clips its content, so a page that slides in
  never shows under the composer.
- The "New messages" marker over a portrait page counts only the lines from other people that came
  after the page opened and are not seen yet. A tap on it closes the page and scrolls chat to the
  newest line (#239).
- Chat never strips backslashes. The JSON layer escapes them.
- The chat message cap is the server's advertised limit, floored at 1, so that a server that
  advertises 0 cannot block every message.
- `AnimatedImage` draws GIFs and stickers on every platform from shared code: Coil fetches and
  caches the files, and ImageKodec decodes them. It reads Coil's memory cache during composition
  (`AnimatedImages.cached`), so a cached image draws on its first frame. A load that waits for the
  loader's result shows one empty frame on a device, so never route a cache hit through it.
- Pass the opacity of an animated image as the `alpha` parameter of `AnimatedImage`. At alpha 0
  the animation stops and keeps its place.
- ImageKodec builds every frame of an animation at full size before it scales them.
  `AnimatedImageBudget.plan` bounds that memory with the frame count, so a very long GIF plays
  only its first frames.
- Give each GIF tile a fixed size, full width with a square aspect ratio, and let the image fill it
  with `matchParentSize`, so the grid does not move while images load.
- A GIF in a chat line has the height of a GIF tile, and its width follows its own aspect ratio
  (`ChatMedia`). Until its size is known, the box is 4:3. A very thin GIF stays at least half as
  wide as it is tall. A refused or failed image shows a broken-image glyph, never an empty box.
- Chat sends the link that the GIF tile shows: the sm file of a Klipy GIF, else the md file, else
  the hd file (`KlipyUtils.panelFile`). Chat draws a GIF at the height of a tile, so a larger file
  only costs data. The image cache key is the link, so the sent line reuses the image of the tile.
  The web app shows the smaller xs file in the tile (`KlipyMedia.tileUrl`) and still sends the sm
  file, because a browser decodes images on the thread that draws the page.
  Keep the limits of `AnimatedImageBudget`, because older versions and other senders still send
  large files.
- A favourite matches by its link and by its Klipy id (`isSameAs`). A favourite saved by an older
  version also holds the larger file in `KlipyMedia.fullUrl`, so keep that field readable.
- The GIF key is off only when the room has other members and none of them can show GIFs
  (`gifsBlocked`). Guard the send path as well as the key.
- Keep `expectSuccess = true` on the animated image client, and leave `coerceInputValues` off. Then
  a refused request never decodes as an empty result.

Media, playlist and settings:

- Keep the composable that holds a file picker launcher on screen until the picker returns. If the
  host closes first, the launcher leaves composition and the picked file is lost.
- Set the playlist shuffle flag before you launch the file picker, because the picker's callback
  reads the flag and then clears it.
- Remove a media folder from the preference and from `MediaAccessRegistry` in the same step, or its
  saved access grant leaks.
- Never compare a saved media folder and a file by the text of their paths alone. The two can name
  one folder in different ways, through a link (`/var` is `/private/var` on macOS) or after a
  rename that the bookmark follows. `MediaAccessRegistry.forgetDirectory` compares every name.
- `MultiChoice.entries` stays a composable lambda, because a cached map stops a language change from
  reaching the labels.
- In the navigation setup (`AdamScreen.kt`), apply the saveable state decorator before the
  ViewModel store decorator. Reach the room's ViewModel only through its weak reference.
- The home form fills in a random room name on purpose. A fixed default would put strangers in the
  same room.
- On Android, `EnterRoomMode` hides the system bars again after every composition, because popups
  bring them back. `ExitRoomMode` is the first call on the home screen.
- In the room, `EnterRoomMode` also turns off the contrast scrim of the navigation bar (API 29 and
  up) and gives the bar light buttons. So the bar stays clear over the composer, also with 3-button
  navigation. Leaving the room puts both values back.
- In the room, `EnterRoomMode` also sets the window background to black, and leaving the room puts
  the old background back. The day theme gives the window a near-white background, and a frame
  where the window shows through would be white.
- `EnterRoomMode` hides the system bars again each time the keyboard opens or closes. Some phones
  show the bars with the keyboard and leave them.
- `EnterRoomMode` takes a `RoomRotation`. `Landscape` maps to `SCREEN_ORIENTATION_SENSOR_LANDSCAPE`
  on Android and to the landscape mask on iOS (#243). `Portrait` maps to
  `SCREEN_ORIENTATION_PORTRAIT` and to the portrait mask (#249). The room never turns with the
  device.
- The in-room settings panel gives its body the compact list sizes and text (`ListMetrics.Compact`,
  `TypeRoles.compact()`), so a row is 36dp tall with a 13sp label. A switch, a stepper or a swatch
  there is only as tall as the row (`ListMetrics.touch`), not 48dp, or its row would grow again.
  Code that the panel shows reads row heights, the gutter and the touch height from
  `LocalListMetrics`, never from `Space`. A `Modal` sets both back, so a dialog opened from the
  panel looks like every other dialog.
- Compose's `TextAutoSize` never shrinks a label that an ellipsis has already cut, because the cut
  text counts as fitting. Give a shrinking label a `FontSizeRange` through the app's `Text` in
  `app.uicomponents.controls`.

Television:

- Gate television behaviour on `LocalIsTelevision`, never on `isTelevision()` inside a
  composable. The render harness sets the local to test a remote (533fd252).
- A control that a remote must press uses `clickable`, `toggleable` or `selectable`, which already
  fire on Center. Do not add key handlers to controls (533fd252).
- Use the drawn controls only. Do not add a Material control or a second focus style for
  television, because `controlStates` in `ControlSupport.kt` already paints the focus ring.
- `Field` handles the direction pad and the Center key. On a television the field stays read-only
  until Center opens the keyboard, and the direction pad moves focus out of it.
- `Modal` places the entry focus under a remote or a keyboard: on the field that the caller names,
  or else on its first field, or else on its primary or accent action.
- A screen opens with nothing focused. `arrowEntersAt` sends the first arrow press from there to
  the main action of the screen: Join room on the home screen, and the add key or the play key in
  the room. Do not focus a field when a screen opens, or the first press moves away from it.
- Check whether the keyboard is visible, not its height (`softKeyboardVisible`). A television
  keyboard floats over the app and reports no height.
- The render harness can press keys. `TvFieldEscapeTest`, `TvModalFocusTest` and `TvControlsTest`
  use it, so most focus rules are tested without an emulator.
- Use the same dp sizes on a television as on a phone. Android TV already draws a 1080p screen at
  960 by 540 dp, so `Tokens.kt` has no television branch. Do not add television scaling.

### Strings and resources

Lyricist generates Kotlin string objects from the `strings.xml` files, and the app reads every
string through them.

- **Never use `<plurals>`.** Lyricist collapses every form to zero, one, two and other, which is
  wrong for Russian, Polish and Arabic. Use keys with the suffixes `_zero`, `_one`, `_two`, `_few`,
  `_many` and `_other`, and the `pluralForm` helper in `app/i18n/Plurals.kt`.
- Put every `<string>` before the `<string-array>` lists at the end of each file. Lyricist reads the
  elements in order.
- **Never reorder placeholders in a translation.** Lyricist strips the position markers (`%1$`)
  and fills the placeholders from left to right. A reordered translation prints the room name where
  the password goes. `checkStringArguments` catches it.
- **Say what each placeholder holds.** Put a comment directly above every English string with a
  placeholder, for example `<!-- %1$s is a user name, %2$s is a time, such as 1:23:45. -->`. Say
  where the string appears when its length matters. Weblate shows the comment to translators.
  `checkPlaceholderComments` fails on a string whose comment does not name each placeholder.
- Edit only `values-en/strings.xml`. Then run `./kotlin do syncDefaultStrings`. It writes
  `values/strings.xml` from that file, without the keys in `values/strings_untranslatable.xml`.
  The `defaultStrings` check fails until you do.
- Lyricist copies each string into a Kotlin string literal, so a backslash in `strings.xml` is a
  Kotlin escape. Use a valid Kotlin escape such as `\n`, `\t`, `\uXXXX`, `\"` or `\\`. An escape
  that Kotlin does not know stops the build.
- **The app offers only the languages in `language_codes`**, a list in
  `values/strings_untranslatable.xml`. A language folder that is not on the list is unfinished:
  translators can work on it, and no user sees it. `./kotlin do qualityGates` prints how much of
  each language is translated.
- To offer a language, add it to `language_codes`, to `language_names` at the same position, and to
  `androidApp/res/xml/locales_config.xml`. `checkLocaleParity` fails until the lists match. Check
  that `pluralForm` has the plural rule of the language.
- Weblate (the translation site) reads the language folders from `master`. It sends new
  translations as a pull request. No workflow runs on that pull request, so run
  `./kotlin do qualityGates` on its branch. Then merge it with a merge commit. A squash gives
  Weblate a conflict on its next update.
- Do not add an SVG to the Compose resources. An SVG does not load on Android.
- Resource fonts do not load in the render harness, so the golden tests judge layout and spacing,
  not letterforms.

### Build and packaging

- **Never add a generated build-config field called `DEBUG`.** `KiteBuildConfig` is a public
  object, so each field becomes a property in the exported Objective-C header. Xcode defines
  `DEBUG=1` in Debug builds, so the header stops compiling. The field is `IS_DEBUG`.
- Only the libmpvkt library ships `libc++_shared.so`. If a second dependency brings its own copy,
  the merge fails. Then find out which copy is newer. Do not add a `pickFirst`, because it can ship
  the older copy.
- The ExoPlayer-only build is not free of native code. It still carries:
  - an audio decoder (`libffmpegJNI.so`)
  - a security provider (`libconscrypt_jni.so`)
  - the preference store (`libdatastore_shared_counter.so`)
  - a graphics library (`libandroidx.graphics.path.so`)
- The ExoPlayer-only APK keeps the name `syncplay-<version>-exo-only.apk`, because the
  IzzyOnDroid updater finds the file by that name. An unsigned release adds `-unsigned` before
  `.apk`.
- IzzyOnDroid takes at most 30 MB per APK. Check the size of the ExoPlayer-only APK when you add a
  native library to it.
- Every APK holds exactly the ABIs of `abiFilters` in `androidApp/module.yaml`: arm64-v8a,
  armeabi-v7a and x86_64. 32-bit x86 is not shipped, because KitePlayer has no x86 decoder.
- The ExoPlayer-only APK has its own application id, `com.reddnek.syncplay`.
  `scripts/android_release.py` puts it into `androidApp/module.yaml` for that build only, and puts
  the full id back afterwards.
- The PNG launcher icons and the iOS app icon are drawn from `synkplay_fg.png` and
  `synkplay_bg.png`. Change the source artwork, then run `./kotlin do syncAppIcons`. Do not edit
  the generated icons by hand.
- The macOS package turns a `0.x.y` app version into `1.x.y`, because jpackage rejects a version
  that starts with zero. Do not sync the two versions.
- The Kotlin Toolchain starts the Kotlin/Native compiler with a fixed heap of 3 GB. The Release
  link of the iOS framework needs about 5.5 GB, so it fails with `Java heap space`. Set
  `_JAVA_OPTIONS=-Xmx7g` for a Release build with `xcodebuild`. The JVM reads this variable after
  its command line, so this value replaces the fixed one. The toolchain logs the JVM notice about
  the variable as an `ERROR` line, and the build still passes. The archive step of the Release
  workflow sets the variable. Xcode sees it only when you start Xcode from that shell.
- Keep the two sorts in the `common-ksp` plugin. `LocaleOrder.kt` sorts the language table, and
  `StringOrder.kt` sorts the members of the string interface and of each language object. Lyricist
  writes both in the order that it reads the folders and the string files, and that order differs
  between machines (#166).
- The `common-ksp` plugin runs the Lyricist and Ktorfit processors on the common code. The
  processor versions in its `plugin.yaml` must equal the `lyricist` and `ktorfit` versions in
  `libs.versions.toml`, or the build fails.
- No repository uses the local Maven repository. To test a local build of a library, add
  `- mavenLocal` to `repositories` in `common.module-template.yaml`, and never commit it. A release
  build fails while that entry is there.
- The Kotlin Toolchain cannot turn off the dependency block in the bundle. Only Google can read
  that block, and only Google Play gets the bundle. The release APKs carry no dependency block,
  because `scripts/android_release.py` signs them again with a signature that has none.
- The toolchain stores the native libraries uncompressed, and it has no setting to change that.
  `scripts/android_release.py` compresses them in the full universal APK, and sets
  `android:extractNativeLibs` to true in the compiled manifest of that APK. The ExoPlayer-only APK
  and the AAB keep them uncompressed. The ExoPlayer-only APK must rebuild byte for byte, and the
  compressed bytes would depend on the zlib of the machine.
- `scripts/android_release.py` writes the release APKs with its own zip writer (`write_apk`). Each
  entry keeps the compressed bytes of the toolchain build, and the writer aligns the entries as
  `zipalign -P 16 4` does. Do not go back to `zipfile.writestr` or a `zipalign` run. Both make
  the ExoPlayer-only APK depend on the zlib or the zipalign of the machine (#166).
- The ExoPlayer-only APK takes its native libraries from the merged libraries of the release
  build, before the Android Gradle plugin strips them. The plugin strips only when its default NDK
  is installed, so a stripped copy makes the APK depend on the NDK of the machine (#166).
- Keep the `-dontobfuscate` line that `scripts/android_release.py` adds to the ExoPlayer-only
  build. A difference in a rebuilt APK then names the class that changed (#166).
- The full APK and the AAB are obfuscated, because Google Play asks for it. A stack trace from them
  needs the R8 mapping of that release. It is `mapping.txt` in
  `synkplay-<version>-full-mapping.zip` on the GitHub release. Unzip it, then run
  `retrace <mapping> <trace>` from the Android command-line tools to read the trace.
- Do not set `android:extractNativeLibs` in `AndroidManifest.xml`. The Android Gradle plugin of the
  toolchain fails the build on it.
- The ExoPlayer DASH, HLS and RTSP modules have no imports and are not dead code. ExoPlayer loads
  them by reflection.
- Keep both ExoPlayer layouts, because the surface type of `PlayerView` can only be set in XML.
  The code finds them by name (`appResource` in `app/utils/AppResources.kt`), and
  `androidApp/res/raw/keep.xml` keeps them through the resource shrinker.
- Each platform's engine list needs exactly one default engine. The engine preference picks the
  first default at startup.
- The desktop tests need `$compose.desktop.currentOs` (`test-dependencies@jvm`), because the
  render harness loads its Skia library from it.
- The hosting foreground service starts as the last step of a successful start, and it stays
  `START_NOT_STICKY`. So a killed process does not bring back a notification with no server behind
  it.

Store review:

- The home screen asks for a review on the 2nd, the 5th and every 10th launch
  (`countLaunchForReview`). The store decides whether its review sheet shows, and it never tells
  the app.
- `shared` must not depend on the `play-review` module. `linkedStoreReview` (in `src@android`) loads
  `app.review.play.PlayReview` by its class name, so an app that does not link the module never
  asks. Keep the class name, the package and its rule in `androidApp/proguard-rules.pro`.
- Keep the line `- //play-review` in `androidApp/module.yaml`. `scripts/android_release.py` removes
  it for the ExoPlayer-only build, because IzzyOnDroid takes only free software.

Media resolver:

- `shared` must not depend on the `resolver` module. `linkedMediaResolver` (in `src@jvmShared`)
  loads `app.player.resolver.pages.PageMediaResolver` by its class name, so an app that does not
  link the module has no resolver. Keep the class name and the package. `PageMediaResolverTest`
  fails when they differ from the name in `shared`.
- The Android `mediaResolver` asks for the lookup only when `KiteBuildConfig.EXOPLAYER_ONLY` is
  true. The flag is a constant, so R8 drops the lookup and its class name from the full APK and the
  AAB. Keep it a constant: a flag that the app reads at run time keeps the lookup in those files.
- Never add `- //resolver` to `androidApp/module.yaml`, and never move the resolver rules into
  `androidApp/proguard-rules.pro`. `scripts/android_release.py` adds both for the ExoPlayer-only
  build only, from `androidApp/proguard-rules-resolver.pro`, and puts the files back afterwards.
- Never write the name of a media site into a string of `shared`. The strings are compiled into
  every app. The settings text of the resolver takes its list of sites from `MediaResolver.sites`.
- mpv has a script of its own (`ytdl_hook`) that hands a page link to a yt-dlp program, and mpv
  loads it by default. `MpvImpl.startOptions` passes `ytdl=no`, so the full Android app never
  loads it. Keep that option. The text of the script stays inside `libmpv.so`, because it is part
  of the mpv build.
- `mediaResolver` is lazy. `Preferences.TRUSTED_DOMAINS` reads its trusted domains when
  `Preferences` starts, and nothing has to install the resolver before that.
- The libraries that only the `resolver` module brings are listed in `ResolverLicences.kt` in that
  module, not in `aboutlibraries.json` of `shared`. `scripts/licences.py` writes both files. The
  licences screen adds the rows of `MediaResolver.licences` to its list.

### Platform

- Desktop pins KitePlayer to the Compose canvas (`forcesComposeCanvas`). macOS sends a click to the
  topmost native view, so a native video surface would take every click meant for the room
  controls.
- KitePlayer fetches network media through its own `kiteplayer-network` module, which uses Ktor
  (OkHttp on Android and desktop, Darwin on iOS).
- On desktop, a resolved stream opens through `labelledStreamPath` (`LabelledStream.kt` in
  `src@jvm`). It wraps KitePlayer's own reader in `ReadThroughMediaIo`, under the label that
  `MediaResolver.streamLabel` gives. The resolver module gives `youtube:<video id>/<format>`.
  - The label keeps the visualizer's study of a song across plays. YouTube gives the stream a new
    address on every resolve, and the study is keyed by the item's address.
  - The read-through serves a short forward skip from the open stream. Without it, a scan of the
    audio opens a new request for every video chunk that it skips.
- The audio visualizer can flash, so keep both of its guards (`VisualizerSafety.kt`):
  - It asks once before it first turns on, and it draws nothing before that answer. Every switch
    that turns it on goes through `VisualizerNotice`, and the drawing sits in `AfterVisualizerNotice`.
  - It follows Reduce motion, the app's switch or the platform setting, through
    `AudioVizState.reducedMotion`. That takes its flashes away.
- Android 17 blocks every address on the device's Wi-Fi or Ethernet network until the person
  grants `ACCESS_LOCAL_NETWORK`, and a blocked connection only times out. Call
  `LocalNetworkAccess.ensure` before new code reaches an address that can be on that network.
- On Android, KitePlayer opens a picked file by its real path when it can, and otherwise through
  the `fd:` protocol. Never reopen a descriptor through `/proc/self/fd`, because real devices refuse
  it.
- On iOS, hold exactly one security scope for the video, and never start access to the same file
  twice. Release the scope when you switch to a link.
- On iOS, subtitle files hold their own scopes. The base player releases them together with the
  video's scope, and VLCKit releases its subtitle scope when the next subtitle replaces it or at
  teardown.
- On the web, `KiteWebImpl` drives KitePlayer in a web worker. The worker reports its position five
  times a second, so `KitePlayhead` fills the time in between. Read the position there, not from
  `progress`. After an update of KitePlayer, also update the addresses and checksums in
  `scripts/deploy_web.py`: the worker refuses the page code of another release.
- `webApp/resources/kite-worker-files.mjs` and `kite-libass.mjs` work around two gaps of KitePlayer 0.4.0
  on the web. The first lets the worker read a picked subtitle file. The second lets KitePlayer draw ASS
  subtitles that bring no font. After an update of KitePlayer, test both cases without these files, and
  remove what is no longer needed.
- KitePlayer changes ship in this order: KiteFFmpeg, then KitePlayer, then this app. Maven Central
  shows what really shipped.
- `KiteImpl` keeps its player in a `StateFlow`, not in Compose state, because the engine is built
  off the main thread.
- Declare the query parameters of the subtitle service (`OpenSubtitlesAPI`) in alphabetical order.
  The service answers any other order with a redirect, which costs one round trip on every search.
- Set only the `Accept` header on the animated image client. A second `User-Agent` header gets the
  request flagged.
- The layout stays left to right in every language, Arabic included. That is a decision, not an
  oversight.
- On macOS, the desktop app draws under the title bar, and `MacTitleBar` adds an empty unified
  toolbar through JNA, so the window buttons center in a 52 point bar. It finds the window by its
  title, so keep the window title "Synkplay". Call `objc_msgSend` only through fixed-arity
  overloads: on Apple silicon, a variadic JNA call passes the arguments in the wrong place.
- AppKit keeps a toolbar on screen in fullscreen, so `MacTitleBar` hides the toolbar while the
  window is fullscreen. It reads the fullscreen state from AppKit on each resize, so the green
  button and the F key take the same path (#251).
- A top row that starts at the left edge of a screen reads `LocalWindowControls`, so it starts
  after the macOS window buttons. A new screen with its own top row needs the same padding.

## 6. Standing decisions

A change that contradicts one of these is wrong, however good the reasoning. If you think one
should change, open an issue and say why. Do not just do it.

1. **Password fields show the password in plain text, on purpose.** No masking. This is a
   usability ruling, not a defect. The passwords are also stored in plain preferences, which
   SECURITY.md lists as a known limit.
2. **Do not rewrite the protocol, the sync algorithm, the server or the serialization.** Make
   small, targeted fixes only.
3. **This app owns its player.** The reference client drives an external player over an
   inter-process channel, and it works around not knowing what that player is doing. Do not port
   those workarounds here.
4. **Inbound processing is serial** on both the client and the server: one message at a time, in
   arrival order, as in the reference.
5. **Change the sync algorithm through the pure functions**, not through the message handler. The
   sync decision (`SyncDecision.kt`) and the reported position are pure functions with tests, and
   that is what makes them provable.
6. **Protocol and server code read time from `SyncClock`**, never from the system clock. Then a
   test can advance time instead of sleeping.
7. **The mpv native build lives outside this repository.** The app gets mpv from the published
   `libmpvkt` artifacts. Do not add the native build back here.
8. **An Android phone emulator never counts as verification.** The Android TV emulator may be used
   for television work (see [Android TV](docs/DEVELOPING.md#android-tv)). A real television still
   decides the final pass.
9. **Android TV support adds no second focus style.** The drawn controls already paint the focus
   ring.
10. **The engine picker is not a popup.** It is part of the home form.
11. **The roster header keeps its small icon switch** between the compact and the expanded list,
    and it does not repeat the user count.
12. **Each Android build ships one universal APK**, with no ABI splits. Google Play still gets the
    bundle and serves each phone only its own libraries.
13. **There is no QR code and no local network discovery for joining.** The people in a room are
    usually in different places, and the invite link covers sharing.
14. **Mute hides one person's chat for the rest of the session and nothing more.** A stronger block
    is not planned.
15. **There is no button to report a user, on purpose.** The "Report a bug" link in About stays.
16. **The six chat colours have their own defaults** (`MessagePalette.kt`) and do not follow the
    theme. Other people get shades of the friend colour, not colours of their own, so the friend
    colour setting still sets the colour of everybody else.
17. **The KLIPY API key is committed in plain text on purpose**, so that outside builds match the
    published ones.
18. **The Google Play app, the full APK, the iOS app and the web app carry no media resolver.** A
    media resolver turns the page link of a media site into a stream. The store policies limit apps
    that take media from a site such as YouTube without that site's authorization (App Review
    guideline 5.2.3 for iOS). The resolver lives in the `resolver` module, and only the desktop app
    and the ExoPlayer-only APK link it. Never put resolver code in `shared`.
    `StoreBuildsHaveNoMediaResolverTest`, `IosHasNoMediaResolverTest` and the checks of
    `scripts/android_release.py` enforce it.
19. **The iOS app has no update check.** The App Store brings the updates there, and an app from
    the App Store must not send people to a download from another place. The request to GitHub
    lives in `src@nonIos`, and About shows the update row only where `latestRelease` is not null.
    `IosHasNoUpdateCheckTest` checks it.
    The web app shows a status in place of the button (`WebBuildStatus`), because the page is
    always the newest build.

## 7. Things that look wrong and are correct

Do not "fix" these. Each one was checked, and each one is deliberate.

- The latency service (`PingService`) assigns the round-trip value before it validates it. That
  matches the reference line for line.
- The client's fallback of zero for a missing position matches the reference. The server's
  handling of an absent play state is a different case. Do not unify the two.
- When the app builds an outgoing `State`, it resets the server's ignore counter with a
  compare-and-set. That is safer than the reference's unconditional reset, on purpose. Do not
  restore parity there.
- The room copies its watcher list for each broadcast. The copy lets a broadcast remove a watcher
  without a concurrent modification.
- The hosted server does not run a command that arrives before the handshake, and it drops that
  client (`requireLogged`). The reference server still runs the command, so this is stricter on
  purpose. Keep it when you add a message type.
- The hosted server drops a client on the first line that it cannot parse, as the reference server
  does (`ClientConnection.handlePacket`).
- `ControlledServerRoom.getControllers()` returns an empty list on purpose, as in the reference.
  Controller status comes from `canControl`.
- Server tests may check state right after `handlePacket`, because `onServerThread` returns only
  when its work is done.
- The chrome surface (`chromeSurface`, the panel without blur that floats over the video) is fixed
  dark whatever the theme is, because the room keeps the video area dark.
- The glass panel's inner wash, sheen and rim follow `palette.isDark`. A fixed pair of colours
  looks wrong on light themes.

## 8. Reporting and tracking

- A defect or a missing capability goes in an issue. Say what you see, what you expected, and how
  to reproduce it without naming a file that only you have.
- A security problem goes to [SECURITY.md](SECURITY.md), not to a public issue.
- A check that needs real hardware is a section of the
  [device checks discussion](https://github.com/yuroyami/syncplay-mobile/discussions/250), not an
  issue. Add a new check there as a new section. Run it on a physical device, and on Android with a
  release build, because only a release build goes through the shrinker. Write the result in a
  comment, also when the run finds nothing. A fault that a check finds gets an issue of its own.
- A commit that closes an issue says `Fixes #n`.
- Commit messages are plain sentences.
- When a commit carries over a contributor's mechanism, for example from their pull request,
  credit that person with a `Co-authored-by` trailer.
- If you find a trap that belongs in section 5, add it in the same change. Keep it to one or two
  lines, and point at the issue or commit that taught it.
