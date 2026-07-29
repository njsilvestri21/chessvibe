# ChessVibe

A minimal Android app that wraps **chess.com** in a WebView and adds native vibration —
both a JavaScript bridge the page can call, and an automatic light haptic on every tap.

Kotlin · minSdk 24 (Android 7.0) · compileSdk/targetSdk 35 · AGP 8.10.1 · Gradle 8.14.3

---

## Build

**Locally** — open the folder in Android Studio and hit Run, or:

```bash
# Point at your SDK (or let Android Studio create local.properties for you)
echo "sdk.dir=$ANDROID_HOME" > local.properties

./gradlew assembleDebug          # -> app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Requires JDK 17+. For a release build, add a signing config to `app/build.gradle.kts` and
run `./gradlew assembleRelease`.

**Without a local toolchain** — push this repo to GitHub and run the included
`.github/workflows/build.yml` (Actions tab → Build APK → Run workflow). GitHub's runners
already have the Android SDK; the finished `app-debug.apk` appears as a downloadable
artifact on the run summary.

### This has to be built as an Android project

Third-party "website to APK" wrapper services can't produce this app. They package a folder
of web assets and expect an `index.html` at the root; what makes vibration work here is
Kotlin code — `addJavascriptInterface` binding a native `Vibrator` into the WebView — which
only exists when the Gradle project is compiled. An APK from a wrapper service will render
`index.html`, but `window.Android` won't exist inside it.

**Which APK am I running?** Open the app. Built from this project, it loads chess.com; you
only reach the bundled page if the network fails. If you land on the bundled page, its
diagnostics block should read `url: file:///android_asset/index.html` and
`window.Android: present`. A URL pointing anywhere else, or a missing `window.Android`,
means the APK wasn't built from this source.

---

## What's in it

| File | Role |
|---|---|
| `MainActivity.kt` | WebView setup, navigation rules, tap haptics, JS shim injection |
| `Haptics.kt` | Vibrator wrapper — handles the API 24/26/29/31 differences |
| `HapticBridge.kt` | The `@JavascriptInterface` object exposed to the page |
| `app/src/main/assets/index.html` | Bundled local page: offline fallback + haptics tester |
| `index.html` (repo root) | Byte-identical copy, for tooling that expects one at the archive root |

### index.html

The app's normal content is remote — it loads `https://www.chess.com/` — so nothing local is
required to render it. But `app/src/main/assets/index.html` ships inside the APK and is
served from `file:///android_asset/index.html`. It does two jobs:

- **Offline fallback.** If a top-level page load fails (`onReceivedError`, or a 5xx from
  `onReceivedHttpError`), the WebView swaps to this page instead of Chromium's grey error
  screen. It shows live connection status via `navigator.onLine` and a Retry button back to
  chess.com.
- **Haptics tester.** Buttons for tick / click / heavy / double / a 200 ms buzz / a
  multi-pulse pattern / a tap-haptics toggle, plus a readout of whether the bridge is
  connected and whether the device has amplitude control. Useful for confirming vibration
  works without needing to be mid-game.

The bridge's origin allowlist includes this page (`file:///android_asset/`) alongside
chess.com, so the shim gets injected there and the test buttons actually fire. It's fully
self-contained — no external CSS, fonts, or scripts — so it works with no network.

**Reading the status line.** The page finds the bridge three ways, in order: the injected
`window.NativeHaptics` shim; failing that, the raw `window.Android` interface wrapped
locally (so injection timing can't break it); failing that, nothing.

| Status | Meaning |
|---|---|
| `Bridge connected` | Running in the app, native vibration working |
| `Bridge connected · using window.Android directly` | In the app; the shim didn't inject, raw interface in use |
| `Bridge connected, but this device reports no vibrator motor` | Emulator, or hardware without a motor |
| `Preview mode — not running inside the app` | Opened in a browser. Expected — there's no WebView to bridge to |
| `window.Android is present but incomplete` | A real bug: the interface was registered but methods are missing |

The diagnostics block underneath spells out exactly what's present (`window.Android`,
`NativeHaptics`, `navigator.vibrate`, and whether the page thinks it's in the app), so a
failure points at a specific cause rather than a generic "not found".

In preview mode the buttons fall back to the standard `navigator.vibrate()`, which does work
in mobile Chrome — so you can feel *something* without installing, just not the native
predefined effects.

To make it the startup screen rather than just a fallback, change `start_url` in
`res/values/strings.xml` to `file:///android_asset/index.html`.

The root-level copy is there only because some wrapper and packaging tools scan for an
`index.html` at the top of the archive. It isn't referenced by the build — delete it if
nothing on your side needs it, and note that edits to it don't reach the app. The one the
APK uses is the one under `assets/`.

### Vibration

`Haptics.kt` picks the right platform call for the device:

- API 31+ → `VibratorManager.getDefaultVibrator()`
- API 26+ → `VibrationEffect.createOneShot` / `createWaveform`, with amplitude control where the hardware has it
- API 29+ → `VibrationEffect.createPredefined` for the crisp system effects (tick/click/heavy/double)
- API 24–25 → the legacy `vibrator.vibrate(ms)` path

Durations are clamped to 5 s so a runaway script can't sit on the motor.

### Tap haptics

`ACTION_DOWN` anywhere in the WebView fires `performHapticFeedback(VIRTUAL_KEY)`. That routes
through the system haptic pipeline, so if the user has turned off touch feedback in Settings
it stays quiet. The listener returns `false`, so it never swallows a gesture. Toggle it at
runtime from JS with `NativeHaptics.setTapHaptics(false)`.

---

## The JavaScript API

Injected on every chess.com page load as `window.NativeHaptics` (the raw bridge is
`window.Android` if you prefer to call it directly):

```js
NativeHaptics.supported()          // device has a vibrator motor
NativeHaptics.amplitude()          // device can vary buzz strength

NativeHaptics.buzz(40)             // 40 ms
NativeHaptics.buzz(40, 128)        // 40 ms at half strength (where supported)
NativeHaptics.pattern([0, 40, 60, 40])       // delay, buzz, pause, buzz
NativeHaptics.pattern([0, 200, 200], 1)      // loop from index 1 until cancel()

NativeHaptics.tick()               // light — piece pickup
NativeHaptics.click()              // standard — piece placed
NativeHaptics.heavy()              // strong — capture
NativeHaptics.doubleClick()        // two pulses — check / your turn

NativeHaptics.cancel()
NativeHaptics.setTapHaptics(false)
```

`navigator.vibrate()` is also rewired to the native motor, so any existing web code that
already asks for vibration works without changes.

Wait for the API before using it:

```js
document.addEventListener('nativehapticsready', () => NativeHaptics.click());
```

### Trying it out

With the app running and USB debugging on:

```bash
adb shell input keyevent 82   # or just open chrome://inspect on your desktop
```

Then in the DevTools console attached to the WebView:

```js
NativeHaptics.pattern([0, 60, 80, 60])
```

---

## Safety notes

`addJavascriptInterface` injects into **every** frame, including third-party ad iframes. So
every bridge method checks the host of the page currently on screen against an allowlist
(`chess.com`, `chesscomfiles.com`) before touching the motor; the same allowlist decides
what stays in-app versus opening in the system browser. `HapticBridge` is kept from being
stripped by R8 in `proguard-rules.pro`.

If you'd rather not use `addJavascriptInterface` at all, `androidx.webkit` is already a
dependency — swap in `WebViewCompat.addWebMessageListener(webView, "NativeHaptics",
setOf("https://*.chess.com"), listener)`, which enforces the origin at the framework level.
It's a message-passing API, so the page-side calls become `postMessage` strings instead of
direct method calls.

Cleartext traffic is off, mixed content is blocked, and `VIBRATE` + `INTERNET` are the only
meaningful permissions requested.

---

## Known limits

- The `VIEW` intent filter for chess.com links only takes effect after the user turns on
  *Settings → Apps → ChessVibe → Open by default*. Unverified web links can't claim
  themselves on Android 12+, and app-link verification would need a file hosted on
  chess.com. Delete that second `<intent-filter>` in the manifest if you don't want it.
- At `targetSdk = 35` Android 15 enforces edge-to-edge and ignores the theme's
  `statusBarColor` / `navigationBarColor`; they still apply on older versions. The root
  layout uses `fitsSystemWindows`, so content is inset correctly either way.

---

## Tweaks

- **Different site** → `res/values/strings.xml` → `start_url`, plus `ALLOWED_HOSTS` in `MainActivity.kt`
- **No tap haptics** → set `HapticBridge.tapHapticsEnabled = false`, or delete the `setOnTouchListener` block
- **App name / colours** → `res/values/strings.xml`, `res/values/colors.xml`
- **Package id** → `namespace` and `applicationId` in `app/build.gradle.kts`

### Auto-buzzing on moves

The bridge is deliberately passive — nothing buzzes on a move unless something calls it.
Chess.com's board markup isn't a stable API, but if you want to try it, inject a
`MutationObserver` on `wc-chess-board` from `injectHapticShim` and map the class changes to
`NativeHaptics.click()` / `.heavy()`. Expect to re-check it after their frontend updates.

---

## Legal

This wraps a site you don't own. It's fine for personal use; don't publish it to Play as if
it were an official chess.com client. Chess.com also ships a real native app, which will
beat a WebView on board performance.
