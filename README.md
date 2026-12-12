# Pebble Android TV remote

Use your Pebble Time 2 as a remote for Android TV and Google TV. Swipe on the watch to move around, tap to select, and use the buttons for volume, Back and Home.

<p align="center">
  <img src="screenshots/watch-picker.png" width="200" alt="Picking a TV on the watch">
  <img src="screenshots/watch-remote.png" width="200" alt="The remote on the watch">
  <img src="screenshots/watch-volume.png" width="200" alt="Volume up on the watch">
</p>

## What you need

- A **Pebble Time 2**. The remote needs its touchscreen.
- An **Android phone** (Android 10 or newer) with the **Pebble app** by Core Devices.
- An **Android TV or Google TV** on the same Wi-Fi as the phone. Nothing needs installing on the TV.

## Install

1. Download `pebble-android-tv-remote.apk` and `pebble-android-tv-remote.pbw` from the [latest release](../../releases/latest).
2. Install the APK on your phone. Android will ask you to allow installs from your browser or file manager.
3. Install the watch app: open the `.pbw` on your phone and choose the Pebble app.
   If the Pebble app doesn't offer to install it, use the [Pebble SDK](https://developer.repebble.com) instead:
   `pebble install --phone <phone IP> pebble-android-tv-remote.pbw`

## Set up

1. Open **Pebble Android TV remote** on your phone.
2. Tap **Find TVs** and pick your TV, or tap **Add by IP**.
3. The TV shows a 6 character code. Type it in.
4. Do the same for any other TVs.

Tap a TV in the list to pair it again, test the connection, rename it or remove it.

<p align="center">
  <img src="screenshots/phone-list.png" width="250" alt="List of TVs">
  <img src="screenshots/phone-add.png" width="250" alt="Adding a TV by IP address">
  <img src="screenshots/phone-dark.png" width="250" alt="List of TVs in dark mode">
</p>

## Use it

Open **TV Remote** on the watch. With one TV, the remote opens straight away. With more, pick one from the list.

| On the watch | On the TV |
|---|---|
| Swipe up, down, left or right in the box | Move up, down, left or right |
| Tap the box | OK |
| Up / Down button (hold to repeat) | Volume up / down |
| Select (middle) button | Home |
| Back button | Back |
| Hold Back | Closes the watch app |

The bottom of the box shows *Connected*, *Can't reach the TV* or *Not paired*.
To switch to another TV, hold Back to close the app and open it again.

<p align="center">
  <img src="screenshots/watch-applist.png" width="200" alt="TV Remote in the watch's app list">
</p>

## How it works

```
Pebble watch --Bluetooth--> Pebble app --PebbleKit Android 2--> Pebble Android TV remote --Wi-Fi--> Android TV
```

- The watch app sends each swipe or button press to the phone app with [PebbleKit Android 2](https://github.com/pebble-dev/PebbleKitAndroid2).
- The phone app talks to the TV with the Android TV Remote protocol (v2), the one Google's own TV remote app uses:
  TLS on ports 6466 and 6467, paired with a code shown on the TV.
- The first time it runs, the phone app makes its own certificate and keeps it. The TV remembers it after pairing.
- **Find TVs** looks for `_androidtvremote2._tcp` on the local network.
- Everything stays on your local network. No accounts or internet servers.

## Build from source

**Phone app** (`android-app/`, Kotlin): JDK 17 and the Android SDK (platform 36). Open the folder in Android Studio, or:

```bash
cd android-app
./gradlew assembleDebug
```

The APK ends up in `android-app/app/build/outputs/apk/debug/`.

**Watch app** (`watch-app/`, C): the [Pebble SDK](https://developer.repebble.com) (`pebble` tool).

```bash
cd watch-app
pebble build
```

The watch app ends up in `watch-app/build/watch-app.pbw`.

The watch app's `package.json` lists the phone app (`com.pebbletvremote`) under `companionApp`.
That is what lets the Pebble app pass watch messages to the phone app, so if you change the package name, change it in both places.

### Project layout

```
android-app/                  Phone app
  .../MainActivity.kt         TV list, search and pairing screens
  .../PebbleService.kt        Gets messages from the watch, sends status back
  .../Remote.kt               Keeps one connection per TV
  .../TvConnection.kt         Remote control session with a TV
  .../Pairing.kt              Pairing with a TV
  .../Identity.kt             The phone's certificate
  .../Proto.kt                Just enough protobuf for the TV protocol
watch-app/                    Watch app
  src/c/main.c
screenshots/
```

### Watch and phone messages

Message keys, numbered from 10000 in the order of `messageKeys` in `watch-app/package.json`: `cmd`, `tv`, `count`, `names`, `status`.

| Direction | Message |
|---|---|
| watch to phone | `{cmd: "list"}` |
| phone to watch | `{count: N, names: "TV 1\nTV 2"}` |
| watch to phone | `{cmd: "select", tv: i}`: connect now and reply with the status |
| watch to phone | `{cmd: "up" \| "down" \| "left" \| "right" \| "ok" \| "volup" \| "voldown" \| "home" \| "back", tv: i}` |
| phone to watch | `{status: "Connected"}` |

`tv` is the TV's position in the phone app's list.

## Thanks

- [pebble-mouse](https://github.com/TheBart91/pebble-mouse) by TheBart91, which showed how to use the Pebble Time 2 touchscreen and PebbleKit Android 2.
- [androidtvremote2](https://github.com/tronikos/androidtvremote2), used as the reference for the Android TV Remote protocol.

## Licence

[MIT](LICENSE).

This is an independent project, not made by or linked to Google or Core Devices. Pebble, Android TV and Google TV are trademarks of their owners.
