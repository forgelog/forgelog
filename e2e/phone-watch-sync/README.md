# Phone and watch sync tests on emulators

Tests sync with the real apps on a phone emulator and a watch emulator, paired through Google's own connection. No real device is needed.

The script only accepts emulators, because its tests erase ForgeLog's data.

## What it tests

| Test | While disconnected | After reconnecting |
|---|---|---|
| Finish | A set is ticked on the phone, a different one on the watch, and the watch finishes | The workout is in the phone's history once, with both sets |
| Discard | The phone discards the workout | It goes away on the watch and is not in the history |
| Keep watch | A different workout is started on each | The phone asks which to keep. Choosing the watch's opens it on the phone, and the phone's is deleted |
| Keep phone | The same | Choosing the phone's stays on it, and the watch's is deleted and leaves the watch |

Emulators cannot show real Bluetooth dropping out, or a watch sleeping to save battery. Check those on real devices.

## Set up once

You need the Android SDK with `adb` on your `PATH`, Python 3, and a Google account for the phone emulator. A spare account is best, because it stays signed in there.

### 1. Create two emulators

Create them in Android Studio's Device Manager. The setup was tested with:

| Emulator | Name | System image |
|---|---|---|
| Phone | `medium_phone` | Android 16 (API 36) **with Google Play** |
| Watch | `wear34` | Wear OS 5 (API 34) |

The phone image must include Google Play. For other names, set `PHONE_AVD` and `WATCH_AVD`.

### 2. Start them

```sh
cd e2e/phone-watch-sync
python3 sync_e2e.py start
```

The phone becomes `emulator-5554` and the watch `emulator-5556`.

### 3. Install Google's watch app on the phone emulator

1. Open the Play Store on the phone emulator and sign in. If Google asks for a passkey, choose "Try another way" to use a password. Skip backup and the other extras.
2. Install [Google Pixel Watch](https://play.google.com/store/apps/details?id=com.google.android.apps.wear.companion). It pairs watch emulators too. The older "Wear OS" app cannot be installed on this Android version.

Don't use "Set up watch" in that app. It searches over Bluetooth and does not find the emulator.

### 4. Pair them

```sh
python3 sync_e2e.py pair
```

Accept the terms on the phone emulator. Usage reports and location can be unticked. The script prints "Paired and connected" and closes the app; the rest of its setup is not needed.

The pairing is kept when the emulators are closed normally. If you start them yourself with `-no-snapshot-save`, it may be lost.

## Run the tests

```sh
python3 sync_e2e.py start
python3 sync_e2e.py pair      # only reconnects if they are already paired
gh release download v0.3.0 --pattern '*-release.apk' --dir /tmp/forgelog
python3 sync_e2e.py install /tmp/forgelog/forgelog-mobile-release.apk /tmp/forgelog/forgelog-wear-release.apk
python3 sync_e2e.py test
```

The tests take about 4 minutes. To test your own build, install its two APKs instead. Both must be signed with the same key, or Google does not let them talk to each other.

If a test fails, the script saves both screens in `screenshots/`.

## Test by hand

```sh
python3 sync_e2e.py cut       # disconnect
python3 sync_e2e.py join      # connect again
python3 sync_e2e.py status
```

## How the connection works

- The watch reaches the phone through port 5601 on the computer: `adb forward` on the phone and `adb reverse` on the watch.
- `pair` opens the watch app's emulator pairing screen with the watch's ID, which is what Android Studio's pairing assistant does.
- `cut` removes both ports and also turns off the phone's Wi-Fi and mobile data. Without that, Google keeps syncing them through the cloud.

## If something goes wrong

| Problem | What to do |
|---|---|
| "Not connected" | Run `pair` again. The ports are lost when an emulator or `adb` restarts. |
| The phone has no internet after a stopped test | Run `join`. |
| Pairing never finishes | Look at the phone emulator: it may be waiting for you to accept the terms. |
| Everything times out, but the screen looks right | Another tool is reading the screen (Maestro, Appium, Android Studio's Layout Inspector). Close it. |
| Typing goes wrong or the app closes at the start | A test tool replaced the keyboard. Run `adb -s emulator-5554 shell ime reset`. |
