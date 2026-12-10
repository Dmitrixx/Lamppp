# Lampa AndroidJS startup crash: `Cannot read properties of undefined (reading 'find')`

Date: 2026-12-10  
Affected branch: `player`  
Fixed bridge version: `1.1.12-16`

## Observed stack

The projector screenshot shows this call chain:

```text
TypeError: Cannot read properties of undefined (reading 'find')
  at new Item$1 (.../app.min.js:12375:10)
  at Object.push$8 [as push] (.../app.min.js:12389:5)
  at checkVersion (.../app.min.js:42552:14)
  at Object.httpReq (.../app.min.js:42493:9)
  at android_go (.../app.min.js:43300:15)
  at _native (.../app.min.js:43308:35)
  at Request.native (.../app.min.js:42927:7)
  at updatePluginDB (.../app.min.js:46398:23)
```

## Root cause confirmed from the pinned Lampa bundle

The project pins Lampa bundle commit `6e34cbbbc8c07118c2610ee29a9218ed0801e01f`.

In that exact `app.min.js`:

- `AndroidJS.httpReq(JSON.stringify(data), index)` is called only when `checkVersion(16)` succeeds.
- `checkVersion` parses the numeric suffix returned by `AndroidJS.appVersion()`.
- If the suffix is below 16, the app calls `Bell.push("Обновите приложение до версии 16")`.
- The stack's `Item$1` constructor appends a notification using `bell.find(...)`. In this startup path the bell container has not yet been initialized, so the notification itself throws the observed TypeError.

The previous bridge returned `1.1.11-10`. That was enough for `openPlayer` and `openTorrentLink`, but it did not satisfy the native HTTP requirement.

The Lampa source also confirms that `Request.native()` uses the Android HTTP path whenever `Platform.is('android')` is true. Its `Android.httpCall()` reads the native response through `AndroidJS.getResp(index)`.

This explains why the failure appears during `updatePluginDB`: plugin code is being fetched and cached during startup, and that operation reaches the Android native request API.

## Fix in this branch

The bridge now reports `1.1.12-16` and implements the complete contract needed up to level 16:

- `appVersion()`
- `exit()`
- `openPlayer()`
- `openTorrentLink()`
- `openYoutube()`
- `clearDefaultPlayer()`
- `httpReq(json, requestId)`
- `getResp(requestId)`

Native HTTP requests execute asynchronously. They pass request method, request body, headers, WebView User-Agent, cookies, timeout, text/base64 response mode, and optional response headers. The bridge stores the result and calls `Lampa.Android.httpCall(requestId, 'complite'|'error')`, matching the contract in the pinned Lampa bundle.

The app no longer claims API level 10 while exposing an Android platform that invokes native HTTP APIs. Unsupported bridge methods above level 16 (including voice and TV-channel integration) are still not advertised.

## Verification boundary

Static contract checks are included in GitHub Actions. The Android build validates Java compilation and packages the bridge. A real projector test is still required to verify:

1. Lampa opens without the green exception screen.
2. `updatePluginDB` completes and plugin cache requests receive responses.
3. Online sources and catalog requests work.
4. Vimu launches and returns playback progress.
5. Torrent links still open.

If the exact same screen remains after installing the new APK, export a fresh Lampac log and report whether the first request returns an HTTP code or a native bridge error.
