# Privacy Policy

Synkplay is a Syncplay client for Android, Android TV and iOS, built by **yuroyami**. This policy
says what the app sends, who receives it, and what stays on your device.

There is no account system, no analytics SDK, no advertising, and no crash-reporting service.
Synkplay has no server of its own.

## What the app sends, and to whom

The app contacts only the services below, and only at the moments that this section names. Each
service sees the IP address of your device when the app contacts it.

### The Syncplay server that you join

The server receives:

- your username and the room name
- the server password as an MD5 hash, when the server has a password
- the operator password of a managed room (a room where only its operators control playback),
  when you create that room or identify as its operator. The app does not hash this password.
- your chat messages
- your ready state, your playback position, and whether you play or pause
- the name, the size and the duration of the file that you play
- the file names and the links that you add to the shared playlist (the list of files that
  everyone in the room follows)

The server passes most of this to the other people in the room.

In the settings, you can share the file name and the file size as they are (the default), as a
short hash, or not at all. This choice does not cover the shared playlist: a file that you add
there goes to the server by its name.

While **Secure connection** is on, which is the default, the app asks the server to encrypt the
connection. When the server cannot encrypt, the app joins in plain text and shows a notice.
**Require encryption** makes the app refuse such a server instead.

### The web app

A browser cannot connect to most Syncplay servers itself. So the web app can send the data in the
list above through a web bridge, a small server that the operator of the website runs. The bridge
passes the data on to the Syncplay server and does not store it. The Syncplay server sees the IP
address of the bridge instead of yours.

The bridge of the website serves only some servers. For another server, the web app looks for a web
bridge at the address of that server. The people who run the server then see your IP address, as they
do when you join from the other apps.

### A server that you host

With **Host mine** on Home, your device runs a Syncplay server. The people who join send the data
in the list above to your device. Each time you start the server, the app asks a public-IP lookup
service (api.ipify.org) for your public address, so that the screen can show it.

When you turn on **Encrypt connections** for the server (Android and desktop), the app makes a
certificate once. The hosting panel shows its fingerprint, so that the people who join can check
it.

### Voice chat

Voice chat is off until you turn it on. The app asks you once before the first use. Voice chat is
not in the web app.

- **The Syncplay server and the people in your room.** Each connection to a server sends a voice
  entry with your username. The voice entry holds a protocol version and a public key, and no
  address. It is new for each connection. While your voice is on, the app sends short chat lines
  that hold your IP addresses and ports. The app sends them only while every other person in the
  room uses an app with voice chat, so Syncplay PC users do not get them. The server and every
  person in the room can read them. The app hides these lines in its own chat.
- **Address lookup servers.** While your voice is on, the app asks two STUN servers
  (stun.l.google.com and stun.cloudflare.com by default) for the public address of your device.
  You can change the list in the voice settings.
- **Your router.** When the app may use the local network, it asks your router for a public port
  for voice (NAT-PMP). The chat lines then also hold your addresses on the local network and that
  port. The router keeps the port for at most 2 hours.
- **The other members.** Your voice goes directly from your device to the devices of the other
  voice users in the room. It does not go through the Syncplay server. The app encrypts each voice
  connection with a key that only the two devices know. The app does not record voice.

When you turn voice off, the app tells the other members and stops all voice traffic.

### Klipy (GIFs and stickers)

- When you open the GIF panel, the app loads GIFs from Klipy: the trending list or your recent
  list.
- When you search, the app sends the search text.
- When you send a GIF, the app tells Klipy, so that the GIF appears in your recent list.
- Each request carries an ID. While **Remember recent GIFs** is on (the default), the app creates
  the ID once and keeps it. This ID holds the time when the app created it, plus random digits.
  Klipy can then link your requests from different launches. The recent list needs that link.
  When the setting is off, the app uses a new random ID at each launch. Klipy then cannot link two
  launches, and the recent list stays empty.
- A Klipy GIF in the room chat loads from Klipy by itself, whoever posted it. An image from any
  other site waits until you tap it.

### OpenSubtitles

- When you open **Search subtitles** while a video is open, the search starts at once. The app
  sends a search text that it makes from the file name of the video, and your language filter.
  When the file name holds a season and an episode number, the app sends them too. For a file on
  your device, the app also sends the OpenSubtitles hash of the file: a number that the app
  calculates from the file size and from the first and last 64 KB of the file. OpenSubtitles uses
  it to find subtitles made for that exact file.
- When you search again, the app sends your new search text, without the hash.
- When you download a subtitle, the app sends the ID of that subtitle.

### Media resolvers

A media resolver turns a page link, such as a YouTube link, into a video stream. The resolver
contacts the site of the link directly. No other service takes part.

- The desktop app and the exoOnly APK (the Android app with ExoPlayer only, from GitHub and
  IzzyOnDroid) have a resolver: NewPipe Extractor. It handles YouTube, SoundCloud, PeerTube,
  Bandcamp and media.ccc.de.
- The Google Play app, the full APK, the iOS app and the web app have no resolver. A link reaches
  the player as it is.

A resolver runs when you paste a link to one of these sites, and when the room plays such a link.
A link that someone else adds to the shared playlist plays by itself only when its site is on
your **Trusted domains** list. In an app with a resolver, the list starts with youtube.com and
youtu.be. In the other apps, the list starts empty. For any other site, the app asks you first.
In an app with a resolver, **Resolve streaming URLs** in the settings turns the resolver off.

### Reviews

At some starts, the iOS app asks the App Store for its review sheet, and the Google Play app and the
full APK ask Google Play. The store decides whether the sheet shows. Your rating goes to the store,
and the app never sees it. The library of Google Play in these Android apps is closed source. The
exoOnly APK, the desktop app and the web app never ask.

### The site of a video link

When you or the room play a link, your device loads the video directly from the site that hosts
it. The chapter list takes its still frames from the same video, so it can load parts of the video
from that site again.

### GitHub

- **Check for updates** in About asks GitHub for the newest release. The app checks only when you
  tap it, and it downloads nothing. The iOS app has no such check, because the App Store brings
  the updates there.
- **Report a bug** in About opens a GitHub issue form in your browser. The form already holds the
  app version, the platform, the system version, the device model and the engine names. GitHub
  receives nothing until you submit the form.

### Invite links

An invite link opens a page on yuroyami.github.io, which GitHub hosts. The room details, including
the server password, are in the part of the link after the `#` sign. Browsers do not send that
part to the server of the page. An invite link never holds the operator password.

## What stays on your device

- Your settings, your custom themes and your saved GIF favorites.
- Copies of the GIFs and stickers that the app showed, in an image cache of at most 250 MB. The
  system can clear the cache at any time.
- On Android with ExoPlayer, parts of a streamed video: about five minutes around the playhead,
  at most 2 GB. The app deletes them when you leave the room, and the system can clear them at
  any time.
- Your last join details: name, room, server, port, server password and operator password. The
  app saves them while **Remember joining info** is on, which is the default. The app saves the
  passwords in plain text.
- Your recent rooms: up to five, each with the name, the room, the server and the port. The list
  holds no password. The app keeps it while **Remember joining info** is on.
- The certificates that you chose to trust: for each server address, the fingerprint of its
  certificate. A different certificate at that address later gets a warning.
- The certificate of a server that you host with encryption, and its private key.
- The room shortcuts that you save. A shortcut holds the join details, including the server
  password. On iOS, a shortcut also holds the operator password when you pasted it with the room
  name. On Android, a shortcut pinned to the home screen stays on the launcher until you remove
  it.
- Where you stopped in up to 50 recent files: the file name, the position and the length. The app
  uses them for the offer to continue watching. **Continue watching** in the settings turns this
  off.
- The subtitles that you download.
- A local log for troubleshooting, kept for 7 days and at most 10 MB. It records what the app
  does, such as room events and web requests. Before a line is written, the app masks service
  keys, replaces usernames, room names, file names, server addresses, IP addresses and search text
  with placeholders such as `<user-1>`, and hides the part of each web address after the question
  mark. The app never sends the log anywhere. You can export it or clear it in the settings.

On Android, the app turns off cloud backup and device-to-device transfer for its data.

## Permissions

None of these permissions sends data anywhere beyond what this policy lists.

- **Notifications** (Android 13 and newer): the app asks when it starts. It uses notifications to
  show what plays in a room, and for a server that you host. The notification has no playback
  controls, so it cannot pause, play or seek the room. While voice chat is on, it has keys to
  listen, talk or leave the room.
- **Vibration** (Android): the app gives short feedback when you touch a control.
- **Videos** (Android TV only): on a television, the app asks to read the video library, so that
  it can list your videos. Android 12 and older call this permission storage. A phone or a tablet
  never asks, because it uses the system file picker.
  The app declares this permission for every device, so the store listing shows it for phones too.
- **Microphone**: the app asks the first time that you choose **Talk** in voice chat. The app
  records only while **Talk** is on, and it sends the sound only to the voice users of your room.
  **Talk** stays on when you leave the app or lock the phone. On Android, a notification then
  shows that the room uses the microphone.
- **Local network** (iOS): the app uses it when you host a server, so that devices on your network
  can join that server, and for voice chat with people on the same network.
- **Nearby devices** (Android 17 and newer): this is the name that Android gives to access to
  your local network. The app asks when you join a server on your network, when you host a
  server, or when you play a link to a device on your network. It uses the permission for
  nothing else.
- **Network access and background services** (Android, granted at install): the app uses them for
  the connection to the room, for playback, and for a server that you host.

## Changes to this policy

This policy changes when the app changes. The current version is always at this file's location
in the source repository.
