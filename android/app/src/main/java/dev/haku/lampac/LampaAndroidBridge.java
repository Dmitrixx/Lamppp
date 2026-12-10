package dev.haku.lampac;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Small, deliberately versioned Android bridge for the embedded Lampa client.
 *
 * Bridge level 10 implements the Lampa AndroidJS contract used for opening a
 * player and a torrent link. Higher bridge levels are not advertised until
 * their additional AndroidJS methods are implemented.
 */
public final class LampaAndroidBridge {
    private static final int VIMU_REQUEST_CODE = 7421;
    private static final String BRIDGE_VERSION = "1.1.11-10";
    private static final String VIMU_PLAYLIST_MIME = "application/vnd.gtvbox.filelist";
    private static final String[] VIMU_PACKAGES = {
            "net.gtvbox.videoplayer",
            "net.gtvbox.vimuhd",
            "net.gtvbox.vimu"
    };

    private final WeakReference<MainActivity> activityRef;
    private WebView webView;
    private JSONObject pendingData;
    private String pendingLink;
    private String pendingVimuPackage;

    LampaAndroidBridge(MainActivity activity, WebView webView) {
        this.activityRef = new WeakReference<>(activity);
        this.webView = webView;
    }

    @JavascriptInterface
    public String appVersion() {
        return BRIDGE_VERSION;
    }

    @JavascriptInterface
    public void exit() {
        MainActivity activity = activityRef.get();
        if (activity != null) activity.runOnUiThread(activity::finish);
    }

    /**
     * Preserve the official Lampa AndroidJS torrent-link contract. Magnet and
     * .torrent URLs are handed to Android's registered torrent client.
     */
    @JavascriptInterface
    public boolean openTorrentLink(String url, String jsonString) {
        MainActivity activity = activityRef.get();
        if (activity == null || url == null || url.trim().isEmpty()) return false;

        try {
            JSONObject metadata = new JSONObject(jsonString == null || jsonString.isEmpty() || "\\\"\\\"".equals(jsonString) ? "{}" : jsonString);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            if (url.regionMatches(true, 0, "magnet:", 0, 7)) {
                intent.setData(Uri.parse(url));
            } else {
                intent.setDataAndType(Uri.parse(url), "application/x-bittorrent");
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            intent.addCategory(Intent.CATEGORY_BROWSABLE);

            copyStringExtra(metadata, intent, "title");
            if (metadata.has("title")) {
                String title = metadata.optString("title");
                intent.putExtra(Intent.EXTRA_TITLE, title);
                intent.putExtra("displayName", title);
                intent.putExtra("forcename", title);
            }
            copyStringExtra(metadata, intent, "poster");
            if (metadata.has("media")) intent.putExtra("category", metadata.optString("media"));
            JSONObject extraData = metadata.optJSONObject("data");
            if (extraData != null) intent.putExtra("data", extraData.toString());

            activity.runOnUiThread(() -> {
                try {
                    activity.startActivity(intent);
                } catch (ActivityNotFoundException error) {
                    Toast.makeText(activity,
                            "Нет приложения, которое может открыть magnet или torrent-ссылку.",
                            Toast.LENGTH_LONG).show();
                } catch (Exception error) {
                    Toast.makeText(activity, "Не удалось открыть торрент: " + safeMessage(error),
                            Toast.LENGTH_LONG).show();
                }
            });
            return true;
        } catch (Exception error) {
            activity.runOnUiThread(() -> Toast.makeText(activity,
                    "Не удалось подготовить торрент-ссылку.", Toast.LENGTH_LONG).show());
            return false;
        }
    }

    @JavascriptInterface
    public void openPlayer(String link, String jsonString) {
        MainActivity activity = activityRef.get();
        if (activity == null) return;

        final JSONObject data;
        try {
            data = new JSONObject(jsonString == null || jsonString.isEmpty() ? "{}" : jsonString);
            if (!data.has("url") && link != null) data.put("url", link);
        } catch (Exception error) {
            JSONObject fallback = new JSONObject();
            try { fallback.put("url", link == null ? "" : link); }
            catch (JSONException ignored) { }
            activity.runOnUiThread(() -> launchPlayer(activity, link, fallback));
            return;
        }

        String videoUrl = data.optString("url", link == null ? "" : link);
        activity.runOnUiThread(() -> launchPlayer(activity, videoUrl, data));
    }

    private void launchPlayer(MainActivity activity, String url, JSONObject data) {
        if (url == null || url.trim().isEmpty()) {
            Toast.makeText(activity, "Lampa передала пустую ссылку на видео.", Toast.LENGTH_LONG).show();
            return;
        }

        InstalledVimu vimu = findVimu(activity);
        if (vimu == null) {
            launchGenericPlayer(activity, url, data);
            return;
        }

        try {
            Intent intent = buildVimuIntent(activity, vimu, url, data);
            pendingData = data;
            pendingLink = url;
            pendingVimuPackage = vimu.packageName;
            activity.startActivityForResult(intent, VIMU_REQUEST_CODE);
        } catch (ActivityNotFoundException error) {
            clearPending();
            Toast.makeText(activity, "Vimu найден, но его экран воспроизведения не открылся.",
                    Toast.LENGTH_LONG).show();
            launchGenericPlayer(activity, url, data);
        } catch (Exception error) {
            clearPending();
            Toast.makeText(activity, "Ошибка запуска Vimu: " + safeMessage(error),
                    Toast.LENGTH_LONG).show();
        }
    }

    private Intent buildVimuIntent(MainActivity activity, InstalledVimu vimu, String url,
                                   JSONObject data) throws JSONException {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setPackage(vimu.packageName);
        intent.addCategory(Intent.CATEGORY_DEFAULT);

        JSONArray playlist = data.optJSONArray("playlist");
        List<String> urls = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        int currentIndex = 0;

        if (playlist != null) {
            for (int i = 0; i < playlist.length(); i++) {
                JSONObject item = playlist.optJSONObject(i);
                if (item == null) continue;
                String itemUrl = item.optString("url", "");
                if (itemUrl.isEmpty()) continue;
                if (sameUrl(itemUrl, url)) currentIndex = urls.size();
                urls.add(itemUrl);
                String title = item.optString("title", "");
                titles.add(title.isEmpty() ? "Item " + (urls.size()) : title);
            }
        }

        if (urls.size() > 1) {
            intent.setDataAndType(Uri.parse(urls.get(currentIndex)), VIMU_PLAYLIST_MIME);
            intent.putStringArrayListExtra("asusfilelist", new ArrayList<>(
                    vimu.versionNumber >= 799 ? urls : urls.subList(currentIndex, urls.size())));
            intent.putStringArrayListExtra("asusnamelist", new ArrayList<>(
                    vimu.versionNumber >= 799 ? titles : titles.subList(currentIndex, titles.size())));
            if (vimu.versionNumber >= 799) intent.putExtra("startindex", currentIndex);
        } else {
            intent.setDataAndType(Uri.parse(url), "video/*");
        }

        String title = data.optString("title", "");
        if (title.isEmpty()) title = "Lampa video";
        intent.putExtra(Intent.EXTRA_TITLE, title);
        intent.putExtra("forcename", title);

        String[] headers = flattenHeaders(data.optJSONObject("headers"), activity);
        if (headers.length > 0) intent.putExtra("headers", headers);

        long positionMs = positionMillis(data);
        if (positionMs > 0) {
            intent.putExtra("position", (int) Math.min(Integer.MAX_VALUE, positionMs));
            intent.putExtra("startfrom", (int) Math.min(Integer.MAX_VALUE, positionMs));
            intent.putExtra("forceresume", true);
        }

        JSONObject currentItem = findCurrentItem(data, url);
        addSubtitles(intent, currentItem);
        if (data.optBoolean("iptv", false) || data.optBoolean("live", false))
            intent.putExtra("forcelive", true);

        return intent;
    }

    private void addSubtitles(Intent intent, JSONObject item) {
        if (item == null) return;
        JSONArray subtitles = item.optJSONArray("subtitles");
        if (subtitles == null || subtitles.length() == 0) return;

        ArrayList<String> subtitleUrls = new ArrayList<>();
        for (int i = 0; i < subtitles.length(); i++) {
            JSONObject subtitle = subtitles.optJSONObject(i);
            if (subtitle == null) continue;
            String subtitleUrl = subtitle.optString("url", subtitle.optString("src", ""));
            if (!subtitleUrl.isEmpty()) subtitleUrls.add(subtitleUrl);
        }
        if (!subtitleUrls.isEmpty()) {
            intent.putStringArrayListExtra("asussrtlist", subtitleUrls);
            intent.putExtra("forcedsrt", subtitleUrls.get(0));
        }
    }

    private String[] flattenHeaders(JSONObject object, MainActivity activity) {
        ArrayList<String> result = new ArrayList<>();
        boolean hasUserAgent = false;
        if (object != null) {
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if ("content-length".equalsIgnoreCase(key)) continue;
                String value = object.optString(key, "");
                if (value.isEmpty()) continue;
                result.add(key);
                result.add(value);
                if ("user-agent".equalsIgnoreCase(key)) hasUserAgent = true;
            }
        }
        if (!hasUserAgent) {
            String userAgent = activity.getPackageName();
            try {
                if (webView != null) userAgent = webView.getSettings().getUserAgentString();
            } catch (Exception ignored) { }
            if (userAgent != null && !userAgent.isEmpty()) {
                result.add("User-Agent");
                result.add(userAgent);
            }
        }
        return result.toArray(new String[0]);
    }

    private void launchGenericPlayer(MainActivity activity, String url, JSONObject data) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(Uri.parse(url), "video/*");
            intent.addCategory(Intent.CATEGORY_DEFAULT);
            String title = data.optString("title", "");
            if (!title.isEmpty()) intent.putExtra(Intent.EXTRA_TITLE, title);
            String[] headers = flattenHeaders(data.optJSONObject("headers"), activity);
            if (headers.length > 0) intent.putExtra("headers", headers);
            long position = positionMillis(data);
            if (position > 0) intent.putExtra("position", (int) Math.min(Integer.MAX_VALUE, position));
            activity.startActivity(Intent.createChooser(intent, "Выбрать видеоплеер"));
        } catch (ActivityNotFoundException error) {
            Toast.makeText(activity,
                    "Vimu не установлен и не найден другой внешний видеоплеер. Можно выбрать встроенный плеер Lampa в настройках.",
                    Toast.LENGTH_LONG).show();
        } catch (Exception error) {
            Toast.makeText(activity, "Не удалось открыть внешний плеер: " + safeMessage(error),
                    Toast.LENGTH_LONG).show();
        }
    }

    boolean onActivityResult(int requestCode, int resultCode, Intent result) {
        if (requestCode != VIMU_REQUEST_CODE) return false;
        MainActivity activity = activityRef.get();
        if (activity == null) {
            clearPending();
            return true;
        }

        if (resultCode == 4) {
            Toast.makeText(activity, "Vimu сообщил об ошибке воспроизведения.",
                    Toast.LENGTH_LONG).show();
            clearPending();
            return true;
        }

        if (resultCode == Activity.RESULT_FIRST_USER || resultCode == 2) {
            String returnedUrl = returnedUrl(result, pendingLink);
            long durationMs = result == null ? 0 : Math.max(0, result.getIntExtra("duration", 0));
            applyPlaybackResult(returnedUrl, 0, durationMs, true);
            clearPending();
            return true;
        }

        if (resultCode == Activity.RESULT_CANCELED || resultCode == Activity.RESULT_OK
                || resultCode == 3) {
            long positionMs = result == null ? 0 : Math.max(0, result.getIntExtra("position", 0));
            long durationMs = result == null ? 0 : Math.max(0, result.getIntExtra("duration", 0));
            String returnedUrl = returnedUrl(result, pendingLink);
            if (positionMs > 0 || durationMs > 0) {
                applyPlaybackResult(returnedUrl, positionMs, durationMs, false);
            }
            clearPending();
            return true;
        }

        clearPending();
        return true;
    }

    private void applyPlaybackResult(String returnedUrl, long positionMs, long durationMs, boolean ended) {
        MainActivity activity = activityRef.get();
        WebView view = webView;
        if (activity == null || view == null || pendingData == null) return;

        JSONObject item = findCurrentItem(pendingData, returnedUrl);
        JSONObject timeline = item == null ? pendingData.optJSONObject("timeline")
                : item.optJSONObject("timeline");
        if (timeline == null) return;

        try {
            JSONObject update = new JSONObject(timeline.toString());
            double oldDuration = timeline.optDouble("duration", 0);
            double duration = durationMs > 0 ? durationMs / 1000.0 : oldDuration;
            double time = ended ? (duration > 0 ? duration : oldDuration) : positionMs / 1000.0;
            if (!ended && duration <= 0) duration = oldDuration;
            double percent = ended ? 100.0
                    : duration > 0 ? Math.max(0.0, Math.min(100.0, time * 100.0 / duration))
                    : timeline.optDouble("percent", 0);

            update.put("time", time);
            update.put("duration", duration);
            update.put("percent", percent);

            String script = "(function(p){try{if(window.Lampa&&Lampa.Timeline&&Lampa.Timeline.update)"
                    + "Lampa.Timeline.update(p);}catch(e){}})(" + update.toString() + ");";
            activity.runOnUiThread(() -> {
                if (webView == view) {
                    try { view.evaluateJavascript(script, null); } catch (Exception ignored) { }
                }
            });
        } catch (JSONException ignored) { }
    }

    private JSONObject findCurrentItem(JSONObject data, String url) {
        JSONArray playlist = data.optJSONArray("playlist");
        if (playlist != null) {
            for (int i = 0; i < playlist.length(); i++) {
                JSONObject item = playlist.optJSONObject(i);
                if (item != null && sameUrl(item.optString("url", ""), url)) return item;
            }
        }
        return data;
    }

    private String returnedUrl(Intent result, String fallback) {
        if (result == null) return fallback;
        String value = result.getStringExtra("url");
        if (value == null || value.isEmpty()) {
            Uri uri = result.getData();
            if (uri != null) value = uri.toString();
        }
        return value == null || value.isEmpty() ? fallback : value;
    }

    private boolean sameUrl(String a, String b) {
        if (a == null || b == null) return false;
        if (a.equals(b)) return true;
        try { return Uri.decode(a).equals(Uri.decode(b)); }
        catch (Exception ignored) { return false; }
    }

    private long positionMillis(JSONObject data) {
        JSONObject timeline = data.optJSONObject("timeline");
        double seconds = data.optDouble("position", -1);
        if (seconds <= 0 && timeline != null) seconds = timeline.optDouble("time", -1);
        if (seconds <= 0 || Double.isNaN(seconds) || Double.isInfinite(seconds)) return 0;
        double millis = seconds * 1000.0;
        return millis >= Long.MAX_VALUE ? Long.MAX_VALUE : (long) millis;
    }

    private InstalledVimu findVimu(MainActivity activity) {
        PackageManager manager = activity.getPackageManager();
        InstalledVimu best = null;
        for (String packageName : VIMU_PACKAGES) {
            try {
                PackageInfo info = manager.getPackageInfo(packageName, 0);
                long code = BuildVersionCode(info);
                int parsedVersion = parseVersionNumber(info.versionName);
                long version = parsedVersion > 0 ? parsedVersion : code;
                InstalledVimu candidate = new InstalledVimu(packageName, version);
                if (best == null || candidate.versionNumber > best.versionNumber) best = candidate;
            } catch (PackageManager.NameNotFoundException ignored) { }
            catch (Exception ignored) { }
        }
        return best;
    }

    private long BuildVersionCode(PackageInfo info) {
        if (android.os.Build.VERSION.SDK_INT >= 28) return info.getLongVersionCode();
        // minSdk is 28, kept for completeness if this source is reused elsewhere.
        //noinspection deprecation
        return info.versionCode;
    }

    private int parseVersionNumber(String versionName) {
        if (versionName == null) return 0;
        Matcher matcher = Pattern.compile("(\\d+)\\.(\\d+)").matcher(versionName);
        if (!matcher.find()) return 0;
        try {
            return Integer.parseInt(matcher.group(1)) * 100 + Integer.parseInt(matcher.group(2));
        } catch (Exception ignored) {
            return 0;
        }
    }

    private void clearPending() {
        pendingData = null;
        pendingLink = null;
        pendingVimuPackage = null;
    }

    void detach() {
        webView = null;
        clearPending();
    }

    private static void copyStringExtra(JSONObject data, Intent intent, String key) {
        if (data.has(key)) intent.putExtra(key, data.optString(key));
    }

    private static String safeMessage(Exception error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }

    private static final class InstalledVimu {
        final String packageName;
        final long versionNumber;
        InstalledVimu(String packageName, long versionNumber) {
            this.packageName = packageName;
            this.versionNumber = versionNumber;
        }
    }
}
