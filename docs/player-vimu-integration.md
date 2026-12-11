# Vimu integration in the embedded Lampa client

Status: implemented in the `player` branch. Bridge API 16 and its native HTTP request contract are covered by CI; the 1.1.16-16 false-sentinel regression fix is included in the current branch. Actual Vimu playback and playlist switching still require device verification.

## How it works

The local Lampac-served Lampa page is identified as an Android Lampa client by appending `lampa_client` to the WebView user agent. This activates the Android platform options in Lampa.

The local WebView exposes a small `AndroidJS` bridge at API level 16. It intentionally advertises only methods implemented by this app: `appVersion`, `exit`, `openTorrentLink`, and `openPlayer`. Newer bridge methods are not advertised, so Lampa does not call unimplemented voice, native HTTP, or TV-channel methods.

When Lampa requests Android playback:

1. The bridge checks installed Vimu package variants: `net.gtvbox.videoplayer`, `net.gtvbox.vimuhd`, and `net.gtvbox.vimu`.
2. If Vimu is installed, the app sends an `ACTION_VIEW` intent using Vimu's documented API.
3. If Vimu is not installed, Android's app chooser is shown for another compatible video player.
4. If Vimu returns playback state, the bridge updates the corresponding Lampa timeline entry.

## Data passed to Vimu

- URL and display title.
- HTTP headers, including the source's User-Agent and Referer when supplied by Lampa.
- Resume position converted from Lampa's seconds to milliseconds.
- External subtitle URLs.
- Multi-item playlists, with current item index support for Vimu 7.99+ and a remaining-items fallback for older versions.

Vimu result codes are handled for completed, interrupted, and failed playback. Returned position and duration are written back through `Lampa.Timeline.update`.

## Security boundary

The AndroidJS object is injected only when the app opens its own loopback server at `http://127.0.0.1:9118`. It is not injected when the user connects the WebView to an arbitrary remote Lampac server.

## User setup

1. Install Vimu separately on the Android TV device; this project does not redistribute or embed the third-party Vimu APK.
2. Open the local Lampa client.
3. In Lampa player settings, select **Android** for the main player (and for torrent playback where desired). A fresh Android-platform profile defaults to Android, but saved Lampa preferences may retain an earlier choice.
4. Launch a movie or episode. If Vimu is present, it is selected automatically; otherwise Android presents the compatible-player chooser.

## Verification still required

CI can verify compilation and the intent contract, but it cannot validate the installed Vimu version, device codecs, audio passthrough, external subtitles, or actual playback on the HAKU K3 Ultra Max. Test a single film, a multi-episode playlist, resume position, source headers, subtitles, and return-to-Lampa progress on the projector.
