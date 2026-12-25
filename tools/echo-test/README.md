# Echo test

A small app that measures how well a device removes the sound of a movie from its microphone. It is a test tool for the voice chat work. No Synkplay app links it, and it installs next to Synkplay.

An echo canceller removes the sound of the loudspeaker from the microphone. The test plays a loud movie-like sound, records a person who reads a text, and measures what is left of both.

## Modules

| Module | What it holds |
|---|---|
| `echo-test` | The test sound, the recording, the measurements and the screen |
| `echo-test-android` | The Android app. It compares the raw microphone with the canceller of the phone in normal mode and in call mode |
| `echo-test-ios` | The iPhone app. It compares the raw microphone with the voice processing of Apple in two session modes |
| `echo-test-desktop` | The Mac app, for Apple silicon. It compares the raw microphone with the canceller of WebRTC, which gets the movie sound as its reference |

## Run a test

1. Go to a quiet room and unplug all headphones.
2. Set the media volume as loud as you watch a movie.
3. Open the app, press **Start** and follow the text on the screen. A round takes 38 seconds.
4. Repeat the test when the result says that the voice was too quiet.

Run it on the Mac from a terminal, because macOS asks for the microphone in the name of that terminal:

```bash
./kotlin run -m echo-test-desktop
```

Build the Android app:

```bash
./kotlin build -m echo-test-android -p android
```

Build the iPhone app, or open `echo-test-ios/module.xcodeproj` in Xcode:

```bash
./kotlin build -m echo-test-ios -p iosArm64
```

## Read the result

| Value | Meaning |
|---|---|
| Voice over the movie that is left | How far the voice stands above the rest of the movie. Higher is better |
| Better than the raw microphone by | The same value, compared with the raw microphone |
| Voice while the movie plays | How much quieter the voice gets while the movie plays. 0 dB is ideal, and "lost" means that the voice cannot be told apart |

The word above the values uses fixed limits (`EchoScore.verdict`). The limits are a first guess, so press **Hear what your friends would hear** too.

## Files

Each test saves its recordings, the movie sound and a report.

| Device | Folder |
|---|---|
| Android | `/sdcard/Android/data/com.yuroyami.syncplay.echotest/files/`. Copy it with `adb pull` |
| iPhone | The Files app, On My iPhone, Echo Test |
| Mac | `Synkplay echo test` in the home folder |

The Mac app can run the canceller of WebRTC on the recordings of a phone. Give it the full path of the folder of one test:

```bash
./kotlin run -m echo-test-desktop -- /path/to/the/folder
```
