# Changelog

Written for people who use the app. The full engineering history is in the commit log.

## 0.28.1

- When you tap a chat message, its time now shows beside the name, as in "Sam - 9:05 PM". The message no longer moves down to make room for it.
- Fixed the newest chat message in the landscape room, which took no tap on a phone. In both views, the newest message now also stays in view when its time shows.
- While you type, the newest chat messages now stay above the keyboard. Before, the keyboard could cover them.
- Android: picture-in-picture now also opens when you leave the app from a room with no video loaded. The window shows the room artwork and the newest chat messages. This does not apply to a room that you watch alone.
- Android: fixed the status strip at the top of the portrait room, which could turn white and move when the keyboard or the GIF panel opened, on some phones.
- Android: page links (YT, SoundCloud and others) now play only in the ExoPlayer-only APK. The Google Play app and the full APK no longer play them, and play only links that point directly at a media file or stream. The desktop app still plays page links.

### Dependency Updates:
- Ktor is updated to 3.6.3, Coil to 3.7.0, kotlinx.coroutines to 1.12.0-rc01, kotlinx-datetime to 0.9.0, AndroidX Core to 1.20.0 and AndroidX DataStore to 1.4.0-alpha01.

## 0.28.0

- Chat messages no longer show their time at the end of the line. Tap a message to see its time, and tap it again to hide it. A long press still copies the message.
- GIFs in chat now keep their own shape instead of a square. They all have the same height.
- A GIF without its own loop setting now loops, as in other chat apps. Before, it played once and stopped.
- The GIFs that you send are now the small files that the GIF panel shows. They load faster, use less data, and your own GIF appears in chat at once.
- A GIF that cannot load, such as a very large one, now shows a broken-image mark. Before, it showed as an empty box.
- The GIF key is now off when everyone else in the room uses Syncplay PC, which cannot show GIFs. A tap on the key tells you why.
- Fixed a crash of the GIF panel that some search results caused.
- The GIF panel now offers Retry when the next page of results does not load. Before, the list stopped there without a message.
- A GIF in the panel that did not load can no longer be sent.
- A GIF whose link is longer than the server allows in one chat message is no longer sent, and a message says why. Before, the server cut the link, so the others got a broken link.
- A GIF that you add to your favourites right after another one is no longer lost.
- A chat message or GIF that could not go out while the connection was down now waits until the app is back in the room. If you changed rooms in the meantime, it is dropped. Before, it could reach the people of the new room.
- When you leave a room and join it again before you close the app, the room opens with the card or panel that you left open, such as the room settings, at the same scroll position. After the app closes, or in any other room, the room opens with the user info card.
- The user info card now slides in when you enter a room. Before, it appeared at once with no movement.
- The user info card now has one view in place of the compact and expanded views. Each row shows the name, the file duration and the file size on one line, and the file name under it. Text that is too long shrinks to fit. The "You" label, the "Same file" and "Different file" words and the "Nobody else is here yet" line are removed. The chat still warns when a file differs. A member without a file shows no duration and no size.
- With "Chat background opacity" above 0, the background of each chat line over the video now spans the full width of the chat, so the lines line up. The lines that fade in over the video and the picture-in-picture lines keep a background as wide as their text.
- While you type a chat message, the message field now grows up to the tabs at the top right, so a long message stays in view. The room status above the chat moves out of the way until you stop typing.
- The tabs at the top right now fold back 2.5 seconds after you last touch them, or at once when you tap elsewhere. Before, any touch in the room kept them open, sometimes for a long time.
- A new file in the room now starts at 0:00 for everyone. Before, it started at the time of the previous file, which could show a scene that nobody had reached yet.
- Lost headphones now pause the video on your phone also while the room is on screen, so the sound never moves to the phone speaker. Before, this worked only in the background. The room keeps playing. Press play to continue on the speaker. Headset buttons still change nothing.
- The in-room settings now use smaller text and rows, so more settings fit beside the video.
- Phones and tablets: in the landscape room, the key that turns the room to portrait is now behind the More key.
- Phones and tablets: a popup with a text field, such as Managed room, no longer opens the keyboard by itself. Tap the field to type.
- A text field no longer grows a little taller when its clear key appears.
- Android: in the landscape room, the chat and the keys at the top now keep the same margin from the screen edge whichever way you turn the phone.
- Android: picture-in-picture now also opens when you leave the app from a room with a paused video. The picture-in-picture key is removed, because leaving the app opens the window.
- Android: the picture-in-picture window now takes the shape of the video instead of a fixed wide shape, and it opens out of the picture itself.
- Android: picking a file in the room no longer shrinks the room into picture-in-picture.
- Android: leaving the app no longer opens picture-in-picture for a file that holds only sound or that failed to open.
- Android: when you lock the phone while the picture-in-picture window shows, your video now pauses as it does when you leave the app. The room keeps playing. Before, your video played on behind the lock screen. This does not apply when "Keep the sound in the background" is on.
- Android: a question such as Leave room no longer covers the picture-in-picture window. It shows again when you open the room in full.
- Picture-in-picture now shows only the newest chat message, and a GIF there takes at most a quarter of the window, so the small window stays clear.
- Android, ExoPlayer: a video link now keeps about five minutes around the playhead on the device, so a seek back in that time needs no new download. This works with servers that send parts of a file on request, which most servers do. Nothing is downloaded ahead on a metered network, such as mobile data. The app deletes these copies when you leave the room. (#179, contributed by @mukulhase)
- Android and iOS: when the device gets its network back, the app now connects again at once. Before, it could wait up to a minute.
- Android 17: the app now asks for the local network permission before it joins a server on your own network, hosts a server for other devices, or plays a link to a local address. Before, such a connection timed out with no reason. Servers on the internet, such as the official servers, never needed this permission.
- Android: the vibrations for room events, such as a chat message or someone leaving, now work on a phone with touch feedback switched off. They follow the phone's notification vibration setting now. Before, such a phone never vibrated for them.
- KitePlayer: the app no longer crashes when a play, pause or seek reaches the player after it has closed.
- iOS: a GIF or sticker no longer flashes white when the chat hides and shows again.
- iOS: with AVPlayer, picture-in-picture now opens by itself when you leave the app while the video plays, as it already did with VLCKit.
- iOS: picture-in-picture with KitePlayer now frees its last picture when it closes.
- iOS: the 15 second keys of the KitePlayer picture-in-picture window now move the whole room. Before, they moved only your phone.
- iOS, KitePlayer: the play key of the picture-in-picture window now works like the play key on screen, so it follows the room's ready rules. Before, it started the video for the whole room at once.
- iOS: the picture-in-picture key now appears only once the video shows a picture. Before, it also showed for a file with only sound.
- iOS VLC: the picture-in-picture key now works right after a file opens. Before, it did nothing until the first picture showed.
- iOS VLC: a paused video no longer plays for a moment after picture-in-picture closes.
- iOS VLC: fixed a rare case where the position ran ahead of the video after several seeks while paused, which could pull the room forward (#233).
- iOS: when the server that you host can no longer take new connections, it now stops, and the host panel says why. Before, the panel still showed Running.
- iOS: YouTube links no longer play. The iOS app plays a file from the device, or a link that points directly at a media file or stream. Android and desktop still play page links.
- iOS: "Check for updates" is removed from About. The App Store and AltStore bring the updates.
- Android TV and desktop: the first arrow press of a remote or a keyboard now lands on the main key: Join room on the home screen, and the add key or the play key in a room. The home screen no longer starts with the cursor in Username.
- macOS: fullscreen now fills the whole screen. Before, an empty bar stayed across the top of the screen (#251, reported by bigchige).

### Dependency Updates:
- GIFs and stickers are now decoded by ImageKodec 0.5.0 on every platform. Before, each platform had its own decoder.
- Compose Multiplatform is updated to 1.13.0, Media3 (ExoPlayer) to 1.12.0-rc01, Ktor to 3.6.2, Conscrypt to 2.10.0 and SwiftNIO to 2.105.3.
- iOS: the YouTubeKit library is removed.
- Android: the app no longer has a build for 32-bit x86 devices. No such phone can run it, and KitePlayer has no decoder for it. 64-bit x86 stays.
- The ExoPlayer-only APK now also comes as one smaller file per processor type, for app stores with a size limit (#166).
- For contributors: tests now check that the iOS app has no media resolver and no update check. The new source folder `src@nonIos` holds code that the iOS app must not carry.

## 0.27.0

- The room has a new portrait view with the video on top and chat below (#235, #236, #237, #238, #239, #240, #241, #244)
- The room opens in the view you used last: landscape, the default, or portrait. The full-screen key turns the room to the other view and keeps that view for the next rooms. It does NOT follow the device rotation. (#243, #249).
- A new in-room setting "Keep the sound in the background" keeps the room's sound playing when you leave the app or lock the phone. The video stops on this phone only. Your phone follows the room but never pauses or seeks it, so you can listen with headphones while others watch a shared screen. A call, lost headphones or a room paused for 10 minutes stop the sound on your phone until you come back. The setting is off by default, on phones and tablets only. (#125, issue by @etank0)
- After a reconnect or a new file, a phone that had left the app could pull the whole room back to its old position. It now takes the room's position. (#125)
- Slightly improved colors and theming across the app. Each theme now builds its accent colours from one scale that stays readable on its background. While a video buffers, the play key turns round and its color moves along that scale.
- On the home screen, a clock key next to the join key now shows the list of the **recent** rooms. Before, the recent rooms were a list under the join key.
- In chat, the messages of one person now share one coloured line along their left edge, like the room events. Your own messages use your name colour. Each other person gets a shade of the friend colour, picked from the name. People in the same room get shades that are easy to tell apart.
- Chat text over video is easier to read (when the settings are still on default state). Its black outline is thicker, and its shadow is on by default. The outline and the shadow now have the same size on every screen. Before, they were thinner on a sharper screen.
- Over video, a fading message from another person no longer disappears when your own message, or a message you have already seen, arrives. Each new message starts the fade again. (#162, fixed by @mukulhase)
- Android: fixed an issue that prevented incoming messages from appearing in the small picture-in-picture small window frame.
- When the room controls are hidden, a new chat message now shows at its own place in the chat list, not in the middle of the screen. When the controls come back, the message stays where it is.
- Changed some of how room messages read, for more fidelity with how Syncplay PC reads. (#216)
- On a server where rooms can see each other, chat now also shows who joins, leaves or opens a file in another room, as Syncplay PC does. This obviously doesn't apply to the official servers since the cross-room message readings are disabled. (#216)
- On a server where rooms can see each other, an opposite case also is fixed: the room operator line showed in every room. It now shows only in the operator's own room. (#213)
- Your own join no longer writes a line in chat, because Syncplay PC does not write one either. (#216)
- In German, Spanish, French, Russian and Chinese, more room messages now use the words of Syncplay PC. (#215)
- When a server refuses you, for example because the server password is wrong, the room now shows the server's message once and stops trying. Before, it tried to join again and again without end. (#211)
- The track selection and seek panels were only partly translated in languages other than English. They are now fully translated. (#232)
- In a managed room, a person who is not an operator could press Play and be told to unpause again, which could never work for them. (#212)
- Moving to another room with /room now writes a line that names the new room, for you and for the people you left. (#214)
- A fast swipe from the top or bottom edge, to open the status bar or go home, no longer changes the volume or the brightness. (#137, reported by @shipwr3ckd)
- A tap next to the tabs of the GIF panel no longer hides the room controls.
- Leaving a room with several quick taps on Yes no longer crashes the app.
- The home screen no longer crashes the app in a very narrow window, such as a split-screen window at its smallest size.
- Android: switching dark mode, or changing the font size or the display size, while you are in a room with mpv or ExoPlayer no longer crashes the app.
- Android: the text menu of a field no longer offers Autofill, because a tap on it could crash the app after the field had closed. Paste still works.
- iOS: a failed join now says at once whether the server name was not found or the server refused. Before, it waited 10 seconds and gave a general reason. (#227)
- iOS VLC: a file that cannot load now reports so. (#234)
- iOS VLC: after a seek, the position could stop moving while the video played on. The app now sees a stopped position and seeks once more. (#233)
- iOS: the engine picker now describes the engines that iOS has. (#221)
- Android TV: video now always takes the display path that can carry HDR, also with frosted glass on. (#224)
- Android TV: while the room controls are hidden, the remote's focus now stays on the video. A D-pad press shows the controls and lands on the play key. (#177, fixed by @mukulhase)
- Desktop: the picture-in-picture key is gone, because it did nothing. (#223). Instead, the room has a full-screen key next to the seek bar. It switches the window between full screen and windowed, as the F key does. (#222)
- Desktop: each release now has installers for macOS (Apple silicon), Windows and Linux. Apple and Microsoft have not signed them yet, so the system asks you once before the first start. The [README](https://github.com/yuroyami/syncplay-mobile#on-a-computer) says what to click. (#222). It's advisable to use the official Syncplay PC for desktop use. The Desktop installers are compiled from untested code which I do not intend to test or maintain. I'm offering them for convenience.
- macOS: the app now fills the whole window, title bar included. The close, minimize and full-screen buttons sit in the app's top corner, next to the top bar and the message box.

### Dependency Updates:
- KitePlayer is updated to 0.4.0. It no longer pauses for a moment now and then, as it did in 0.26.0. (#178). It also supports HLS and DASH now, even 360° video.
- iOS VLC: updated to VLCKit 4.0.0a26.
- Android: ExoPlayer is updated to Media3 1.12.0-beta01.
- iOS: the connection library is updated to SwiftNIO 2.105.0.
- The app is now built with the Kotlin Toolchain instead of Gradle. Nothing changes in how the app works.
- The ExoPlayer-only APK is reproducible again, so IzzyOnDroid can verify it. The 0.26.0 APK failed that check. (#166)
- The licence now has an App Store exception to the AGPL, because the app ships on the App Store. (#225)
- For contributors: the contributing guide and the security docs match the code again. More tests now cover iOS TLS errors, the room's seek rules and the screenshot states, and two screenshot runs give the same images. (#219, #220, #228, #229, #230, #248)

## 0.26.0

- iOS: picture-in-picture now works with AVPlayer and KitePlayer.
- A hosted room can now encrypt its connections. Turn on Encrypt connections when you host. When a server's certificate is not trusted by the system, the app shows its fingerprint and lets you decide.
- Small drifts between watchers are now corrected with a speed change of half a percent, which nobody notices, instead of a jump.
- Headset buttons, the lock screen and the notification no longer pause or seek the whole room by accident. On a TV, the remote's media keys still control the room.
- When a connection fails, the app now says why.
- Home keeps your five recent rooms under the join key.
- KitePlayer is now on 0.2.0. Its audio visualizer studies a linked song in seconds and remembers it, and switching between the visualizer and the video no longer cuts the sound.
- The audio visualizer now asks once before it first turns on, because it can flash. Reduce motion also calms it, with no flashes at all. Two patterns that flashed too often on a busy beat were fixed.
- ExoPlayer now shows chapters from MKV and MP4 files, and each chapter shows a still frame.
- The seek bar shows what is buffered with mpv, KitePlayer and AVPlayer.
- An audio or subtitle track that you pick now carries to the next file, by its language.
- Subtitle searches now send the episode and the file's hash, for better matches.
- Media folders show when the app lost access to them. A playlist file that none of your folders holds is marked, and you can point the app to it.
- The hosted server now limits connections and drops a client that floods it.
- A chat line or a playlist change can no longer reach the server twice after a reconnect.
- Joining from a link, a shortcut or a Quick Action now works at any time.
- Screen readers: the room controls stay on screen while a screen reader runs.
- Android: you can pick the app's language in the system's per-app language setting.
- Android: a baseline profile makes the app start faster.
- About now lists the open source licences, and its panel is liquid glass.
- iOS VLC: updated to VLCKit 4.0.0a24.
- The log now hides identifying details and limits its size.
- Notices now fade in and out.
- Small fixes for Android TV focus, the picture-in-picture offer, mpv volume and ExoPlayer subtitles.

## 0.25.0

- Audio files can now be played. (#168, requested by @gili-gili)
- Audio files show a visualizer. You can turn it off in the room's player settings.
- The visualizer changes patterns on its own, or you can pick one.
- Fixed the keyboard closing after one letter on Home. (#167, #170, reported by @gili-gili and @rkpsx7, fixed by @mvanhorn)
- Android TV: every control now works with a remote. (#159, contributed by @mukulhase)
- Android TV: the app lists your videos when no file picker is available. (#163, contributed by @mukulhase)
- Invite links are now https links, clickable in any messenger. The page opens the app or links to the stores.
- The room's side panels are merged into one.
- You can now set chat colours, and names in event messages are coloured.
- Long press a GIF to save it or copy its link. Long press a message to copy it.
- Chat messages over the video fade out, and new ones are marked.
- GIF and sticker controls share one row. Sending one clears the search text.
- The shared playlist can be reordered by dragging. After a disconnect, the app offers to restore it.
- Tracks show more detail, and video tracks can be selected.
- mpv on Android now uses libmpvKt, which fixes video track selection.
- iOS: the screen stays on in rooms, including after switching engines.
- iOS VLC: fixed the seek bar freezing and the room jumping backward. (#158, reported by @yvchenko)
- Fixed rapid seeks losing the latest position, and an unfinished seek moving a new file.
- iOS VLC: fixed seeking in Picture-in-Picture, and the resume offer when watching alone.
- Home shows what each engine supports.
- Invalid join links and port numbers are now rejected.
- Screen readers can now reach the join form.
- The ExoPlayer-only APK is now reproducible, so IzzyOnDroid can verify it. (#105, #172, requested by @IzzySoft)

## 0.24.0

- The whole app was redrawn. It now has one set of controls, five text sizes, colours from the theme, and frosted panels over the video on devices that support them.
- KitePlayer is a new experimental engine, written for this app on top of FFmpeg. It runs on Android, iOS and desktop.
- KitePlayer supports chapters, external and styled subtitles, https links, and speeds from 0.25x to 4x without a change in pitch.
- KitePlayer seeks to the exact frame in one step. Files with tens of thousands of subtitle lines do not slow it down.
- The engines are now ExoPlayer, mpv and KitePlayer on Android, and AVPlayer, VLCKit and KitePlayer on iOS. VLC on Android and mpv on iOS were removed, and VLCKit is the iOS default.
- Fixed the phantom pause. An engine that stops on its own no longer pauses the whole room. (#148, reported by @wingoku)
- If you load your file after the room has started, you now sync to the room. Before, you stayed paused at the start.
- A file that is still opening no longer pulls the whole room back to the start.
- A phone that comes back from the background now follows the room. Before, it pulled the room back.
- iOS VLC: on a video from a network share, a seek bar drag no longer sends the room back to the start. The seek bar now waits for the real length of the video. (#158, reported by @yvchenko)
- Before playback starts, the room shows that it is waiting for the video and who it is waiting for.
- You can change the app's language in settings, on every platform, without a restart.
- All seven translations are complete: Arabic, German, Spanish, French, Polish, Russian and Chinese.
- Fixed a crash when you opened settings. A text string was defined twice, and the build now checks for duplicates. (#151, reported by @OusamaAsherM)
- YouTube links work again. A YouTube link that a friend adds to the shared playlist also works, with no setup. (#127, requested by @girlmaya)
- SoundCloud, PeerTube, Bandcamp and media.ccc.de links also work, on Android and desktop. iOS supports YouTube links only.
- You can share a room as an invite link, and open an invite link to join a room.
- Subtitle search and download work again. You can pick the subtitle language, and a failed search tells you why. (#155, reported by @SamSammy7998)
- When you watch alone, the app remembers where you stopped in a file and offers to continue from there. (#138, requested by @ZediAlreadyTaken)
- The volume can go above 100 on engines that support a boost (mpv, ExoPlayer and VLCKit). The device volume goes up first, then the engine boost. (#113, requested by @RaXorX)
- The room can follow the device rotation or stay in landscape. A setting controls this. (#93, requested by @archisync)
- You can export your settings to a file and import them back. (#112, requested by @RaXorX)
- Encrypted connections now check the server certificate against the server name you typed.
- You can require encryption. The app then refuses a server without encryption before it sends anything.
- The app also runs on desktop (Windows, macOS and Linux) with KitePlayer. This release has no desktop installers yet.
- Home is one form with your name, the server, the engine and Join. It fits a phone in both orientations, a tablet and a desktop window.
- The room has a rail for its actions and a status line. The controls hide while the video plays, and a tap shows them again.
- Settings have a search box and grouped rows, and show values in readable units. You edit colours in place.
- The settings of each engine are now inside the Player category.
- Theme previews show a small copy of the app. The theme creator shows the result of a seed colour before you save.
- Watch alone is now in About. To open About, tap the logo on Home.
- Double taps add up to one jump. A long press shows where a seek will land before the seek happens.
- Audio and subtitle choices now stay after a reload on every engine, and follow your preferred languages.
- The track picker now marks accessibility captions, audio description and forced tracks.
- When a file ends, the playlist moves on once, not once for each person in the room.
- A time offset for each person lets you watch two different versions of the same film together.
- The thresholds for rewind, slowdown and fast-forward are now settings.
- Chat colours follow the theme, so chat stays readable on a light theme.
- Chat timestamps follow the 12-hour or 24-hour setting of your device.
- The chat box accepts slash commands: /ready, /room, /seek, /op, /users and /help.
- Volume and brightness have their own controls, so you do not have to swipe.
- You can mute someone. Image links from other people stay hidden until you tap them.
- The user list has a compact view and a detailed view. The detailed view shows each person's file, its length and size, and whether it matches yours.
- You can undo a playlist change.
- Android: the lock screen and headset controls now work in the room. They follow the same readiness rules as the play button.
- You can reduce motion in settings.
- A screen reader now announces who is ready, connection changes and new messages.
- When the controls are hidden, new chat messages now show at the top centre, under the notices, in a readable size. Before, they were small and at the left edge.
- Picture-in-Picture now opens with an animation from the video.
- On a TV, the room controls stay inside the visible part of the screen.
- The locked screen tells you how to unlock it.
- The room shows whether your connection is encrypted.
- Panels now look right on light themes.
- The play button no longer moves while the video buffers. It shows a round animation until the engine catches up.
- The custom skip button is now between the two jump buttons.
- A bug report sent from the app now includes the engine, the build and the device.
- After a dropped connection, the app waits longer before each new try.
- A connection that never finishes its setup now stops instead of hanging.
- If you leave the server address empty, the app joins the official server.
- The network you use can no longer switch the app's own services to plain HTTP.
- A pasted link is checked against the site it really opens, not the text shown for it.
- Hosting is now on Home, under the server choice, with the address first.
- The hosting screen and its notification use the app's language.
- The built-in server now drops a silent client after the timeout it advertises.
- An operator password now works only for its own room.
- Fixed creating a managed room not copying the password to your clipboard.
- Audio and subtitle language names now show in your language.
- About lists the libraries the app uses, and can check for a newer version.
- A damaged settings file no longer crashes the app at launch. The app starts with default settings and tells you.
- Keys for online services are never written to the log, so a log you share contains none.
- You can tell the GIF service to forget you between sessions.
- Reading settings and writing logs no longer delay the screen at startup.
- Android 13 and newer can theme the launcher icon. (#143, requested by @dav23r)
- The Android downloads are now two files: the full universal APK and the smaller ExoPlayer-only APK. The per-CPU files are gone, and Google Play gives each phone only what it needs.
