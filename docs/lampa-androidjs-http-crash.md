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


## Follow-up: all-provider HTTP 404 investigation (2026-12-10)

The separate `player` branch now adds three diagnostic safeguards:

1. `LampacConfigStore` reads the effective configuration using the same merge order as Lampac: `base.conf` first, then `init.conf`; nested objects merge and arrays from `init.conf` replace base arrays. JSONC comments in `base.conf` are stripped without altering quoted URL strings. This prevents the Android module editor from treating inherited `LoadModules: [".*"]` as missing and writing an accidentally restrictive module list.
2. Lampac startup edits the exact `init.conf` next to the discovered `Core.dll`, not an arbitrary file returned by a recursive search. The GStreamer exclusion is written as JSON and atomically replaced.
3. The Android bridge writes `android-native-http.log` for local requests and failed HTTP requests. The WebView client separately captures HTTP errors for page resources and AJAX requests in `webview-http-errors.log`. Both logs record method, status, elapsed time where available, host/path (not query strings), and a safe reason; they do not record request headers, cookies, authorization values, or query tokens.

The Diagnostics screen has **Проверить модули и маршруты 404**. It requests `/version?type=build`, lists actually loaded module assemblies, checks `/`, `/lampainit.js`, `/online.js`, and `/lite/withsearch`, and compares provider manifests against the effective module config. The existing exported `lampac-log.txt` now also includes native HTTP, WebView HTTP-error, and module health logs.

Interpretation:
- Missing `Online` / HTTP 404 at `/online.js` or `/lite/withsearch`: root Online module was not registered.
- Missing `LampaWeb` / HTTP 404 at `/` or `/lampainit.js`: LampaWeb module was not registered.
- Those routes return 200 and a provider module is loaded, but its `/lite/<provider>` endpoint returns 404: inspect that provider's route/controller and the matching native HTTP log entry; this is not a global module-loader failure.
- The provider is absent from `assemblies.modules`: inspect its manifest, category/name in `LoadModules`/ `SkipModules`, and Lampac startup compilation log.

The device's actual `init.conf` and failing request log have not yet been collected, so the configuration-editor defect is a confirmed code issue but not yet proven to be the sole cause of the projector's observed 404s.


## Follow-up: PRoot startup failure code 127 (2026-12-10)

The projector screen showed: `Не удалось отключить несовместимый модуль GStreamer (код 127)`. Exit code 127 is the shell's command-not-found status. The corresponding startup command invoked `python3 -c` inside the Debian PRoot guest to parse and rewrite `init.conf`; that guest does not guarantee Python is installed. This caused the service to retry before Lampac itself could start.

The startup step no longer invokes `python3`, `jq`, `sed`, or `grep`. It now calls `LampacConfigStore.ensureModuleSkipped("GStreamer")` in the Android process. The helper reads the effective `base.conf` + `init.conf` configuration, preserves the inherited `SkipModules` array (arrays replace rather than merge), appends only the GStreamer exclusion, writes through the existing backup/atomic-replacement path, and verifies the saved setting before starting `Core.dll`.

The APK version is bumped to `1.1.14` (`versionCode 16`). CI explicitly checks that this startup path uses the Java config store and contains no `python3 -c` dependency. A fresh installation/start on the projector is still required to confirm the service starts successfully on the actual rootfs.


## Follow-up: distinguish the Lampa source list from registered provider routes

The earlier device health report tested only the shell routes and /lite/withsearch; it did not test the actual Online bootstrap chain used by Online/plugin.js:

- /externalids
- /lite/events
- /lifeevents
- each returned local /lite/{provider} route.

The new diagnostics check the first three directly. They then fetch GET /lite/events without a title or IDs, which enumerates the configured source list without running a film search. For each returned local 127.0.0.1:9118/lite/... path, the app sends OPTIONS only. In ASP.NET Core a GET-only action should match the route and return 405; a missing route returns 404. Non-local override hosts are skipped and never contacted.

The report now includes ProviderRoutes: sources=N; localRoutes=N; mapped=N; missing404=N plus up to 20 missing routes and up to 10 advertised external hostnames. This also reveals when listen.host or overridehost causes Lampa to receive links on a different host than 127.0.0.1. It distinguishes a module assembly loaded but controller route absent, a controller route present but provider search failing, and an externally overridden source that needs separate host/path diagnosis.

The PRoot host now creates files/cache before launching the engine, to remove the repeated non-fatal missing bind-source warning.

APK version for these checks: 1.1.15 (versionCode 17). The route probe does not prove provider websites are available; it checks only local route registration.


## Follow-up: native HTTP GET sentinel regression (2026-12-11)

The latest device log showed repeated `POST HTTP 405` responses for GET-only Lampa/Lampac routes such as `/online.js`, `/ts.js`, `/tmdbproxy.js`, and `/lite/{provider}`.

The pinned Lampa bundle's `updatePluginDB()` calls its native request layer with `post_data=false` for a body-less GET. The previous Android bridge treated JavaScript Boolean `false` as a payload, serialized it to the text `false`, and selected POST because a body was present. This was a bridge contract bug, not a set of independent Lampac route failures.

Bridge 1.1.16-16 now treats only Boolean `false` as Lampa's no-body sentinel. Missing/null values remain body-less; strings (including the literal string `"false"`), JSON objects/arrays, and other actual payload values remain bodies. An explicit `method`/`type` still takes precedence. JUnit tests cover the sentinel and payload cases, and CI runs `testDebugUnitTest` before packaging.

This fix targets the repeated 405 group. It does not resolve the separate CubProxy 500, the optional SISI/startpage 404s, the TorrServer GStreamer capability 404, or malformed native URLs.


## Follow-up: silent optional Android TV channel capability check (2026-12-11)

Lampa's pinned bundle calls `updateChannel(where)` when favorites are added or removed. That function checks AndroidJS API level 28 and emits the generic "Обновите приложение до версии 28" Bell notification when the embedded bridge does not advertise that API.

The HAKU embedded bridge currently implements native API level 16 (HTTP, external player/torrent handoff and related methods). Android TV launcher-channel synchronization is optional and is not implemented. The LampaWeb app.min.js patch now changes only this capability check to `checkVersion(28, true)`, which suppresses the misleading update notification while continuing to skip the unsupported channel-sync call. It does not advertise API 28 and does not change favorites, playback, or HTTP behavior.

APK version: 1.1.17 (versionCode 19), native bridge API remains 16.
