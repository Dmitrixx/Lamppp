package dev.haku.lampac;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Small, deliberately versioned Android bridge for the embedded Lampa client.
 *
 * Bridge level 16 implements the AndroidJS methods used by this Lampa build:
 * external video/torrent launch plus native HTTP requests used to load plugins.
 * Higher bridge levels are not advertised until their methods are implemented.
 */
public final class LampaAndroidBridge {
    private static final int VIMU_REQUEST_CODE = 7421;
    private static final String BRIDGE_VERSION = "1.1.17-16";
    private static final String VIMU_PLAYLIST_MIME = "application/vnd.gtvbox.filelist";
    private static final String[] VIMU_PACKAGES = {
            "net.gtvbox.videoplayer",
            "net.gtvbox.vimuhd",
            "net.gtvbox.vimu"
    };

    private final WeakReference<MainActivity> activityRef;
    private final ExecutorService httpExecutor = Executors.newFixedThreadPool(4);
    private final ConcurrentHashMap<String, String> httpResponses = new ConcurrentHashMap<>();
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

    /** Native HTTP request API required by Lampa Android bridge level 16. */
    @JavascriptInterface
    public void httpReq(String requestJson, int returnIndex) {
        final JSONObject params;
        try {
            params = new JSONObject(requestJson == null || requestJson.trim().isEmpty()
                    ? "{}" : requestJson);
            String requestUrl = params.optString("url", "");
            if (requestUrl.isEmpty()) throw new IllegalArgumentException("URL cannot be empty");
            httpExecutor.execute(() -> performHttpRequest(params, returnIndex));
        } catch (Exception error) {
            storeHttpError(returnIndex, 0, "Invalid native HTTP request: " + safeMessage(error), "");
            dispatchHttpResult(returnIndex, false);
        }
    }

    /** Lampa calls this synchronously from Android.httpCall after the async request completes. */
    @JavascriptInterface
    public String getResp(String index) {
        if (index == null) return "";
        String result = httpResponses.remove(index);
        return result == null ? "" : result;
    }

    @JavascriptInterface
    public boolean supportsHttpBodyEncoding(String encoding) {
        return "base64".equalsIgnoreCase(encoding);
    }

    @JavascriptInterface
    public void openYoutube(String videoId) {
        MainActivity activity = activityRef.get();
        if (activity == null || videoId == null || videoId.trim().isEmpty()) return;
        String target = videoId.startsWith("http://") || videoId.startsWith("https://")
                ? videoId : "https://www.youtube.com/watch?v=" + Uri.encode(videoId);
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(target));
            activity.runOnUiThread(() -> {
                try { activity.startActivity(intent); }
                catch (Exception error) {
                    Toast.makeText(activity, "Не удалось открыть YouTube: " + safeMessage(error),
                            Toast.LENGTH_LONG).show();
                }
            });
        } catch (Exception error) {
            Toast.makeText(activity, "Некорректная ссылка YouTube.", Toast.LENGTH_LONG).show();
        }
    }

    /** This embedded client does not keep a persistent default-player selection. */
    @JavascriptInterface
    public void clearDefaultPlayer() {
        // Playback target is resolved from installed Vimu packages on every request.
    }

    private final Object nativeHttpLogLock = new Object();
    private static final long MAX_NATIVE_HTTP_LOG_BYTES = 512L * 1024L;

    private void appendNativeHttpLog(String method, String address, int status,
                                     long elapsedMs, String detail) {
        MainActivity activity = activityRef.get();
        if (activity == null) return;
        java.io.File log = new java.io.File(activity.getFilesDir(), "android-native-http.log");
        String line = System.currentTimeMillis() + " "
                + (method == null || method.isEmpty() ? "?" : method)
                + " HTTP " + status + " " + elapsedMs + "ms "
                + (address == null || address.isEmpty() ? "<invalid-url>" : address)
                + (detail == null || detail.isEmpty() ? "" : " [" + detail + "]")
                + System.lineSeparator();
        synchronized (nativeHttpLogLock) {
            try {
                byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
                if (log.isFile() && log.length() + bytes.length > MAX_NATIVE_HTTP_LOG_BYTES) {
                    java.io.File backup = new java.io.File(activity.getFilesDir(), "android-native-http.log.1");
                    if (backup.exists()) backup.delete();
                    if (!log.renameTo(backup)) log.delete();
                }
                try (java.io.FileOutputStream output = new java.io.FileOutputStream(log, true)) {
                    output.write(bytes);
                    output.flush();
                }
            } catch (Exception ignored) { }
        }
    }

    private void performHttpRequest(JSONObject params, int returnIndex) {
        HttpURLConnection connection = null;
        int status = 0;
        long startedAt = System.currentTimeMillis();
        URL url = null;
        String method = "";
        String address = "";
        String failure = "";
        try {
            String requestUrl = params.optString("url", "");
            url = new URL(requestUrl);
            String port = url.getPort() < 0 ? "" : ":" + url.getPort();
            address = url.getProtocol() + "://" + url.getHost() + port + url.getPath();
            connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(true);

            int timeout = params.optInt("timeout", 15000);
            timeout = Math.max(1000, Math.min(timeout, 120000));
            connection.setConnectTimeout(timeout);
            connection.setReadTimeout(timeout);

            method = params.optString("method", params.optString("type", ""))
                    .trim().toUpperCase(Locale.ROOT);
            Object postData = params.opt("post_data");
            String bodyEncoding = params.optString("bodyEncoding", "");
            byte[] requestBody = null;
            String contentType = params.optString("contentType", "");

            if (postData != JSONObject.NULL && NativeHttpRequestPolicy.hasBody(postData)) {
                String bodyText;
                if (postData instanceof JSONObject || postData instanceof JSONArray) {
                    bodyText = postData.toString();
                    if (contentType.isEmpty()) contentType = "application/json";
                } else {
                    bodyText = String.valueOf(postData);
                    if (contentType.isEmpty()) {
                        try { new JSONObject(bodyText); contentType = "application/json"; }
                        catch (Exception ignored) { contentType = "application/x-www-form-urlencoded"; }
                    }
                }
                if ("base64".equalsIgnoreCase(bodyEncoding)) {
                    requestBody = java.util.Base64.getDecoder().decode(bodyText);
                    if (contentType.isEmpty()) contentType = "application/octet-stream";
                } else {
                    requestBody = bodyText.getBytes(StandardCharsets.UTF_8);
                }
            }

            if (method.isEmpty()) method = NativeHttpRequestPolicy.defaultMethod(requestBody != null);
            if ("GET".equals(method) || "HEAD".equals(method)) requestBody = null;
            if (!("GET".equals(method) || "HEAD".equals(method) || "POST".equals(method)
                    || "PUT".equals(method) || "PATCH".equals(method) || "DELETE".equals(method)
                    || "OPTIONS".equals(method))) {
                throw new IllegalArgumentException("Unsupported HTTP method: " + method);
            }
            connection.setRequestMethod(method);

            JSONObject headers = params.optJSONObject("headers");
            boolean hasUserAgent = false;
            if (headers != null) {
                Iterator<String> keys = headers.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    String value = headers.optString(key, "");
                    if (value.isEmpty() || "content-length".equalsIgnoreCase(key)
                            || "host".equalsIgnoreCase(key) || "connection".equalsIgnoreCase(key)
                            || "transfer-encoding".equalsIgnoreCase(key)) continue;
                    connection.setRequestProperty(key, value);
                    if ("user-agent".equalsIgnoreCase(key)) hasUserAgent = true;
                }
            }

            if (!hasUserAgent) {
                String userAgent = null;
                WebView current = webView;
                try { if (current != null) userAgent = current.getSettings().getUserAgentString(); }
                catch (Exception ignored) { }
                if (userAgent != null && !userAgent.isEmpty())
                    connection.setRequestProperty("User-Agent", userAgent);
            }

            try {
                String cookie = CookieManager.getInstance().getCookie(requestUrl);
                if (cookie != null && !cookie.isEmpty()
                        && (headers == null || !headers.has("Cookie"))) {
                    connection.setRequestProperty("Cookie", cookie);
                }
            } catch (Exception ignored) { }

            if (requestBody != null) {
                if (!contentType.isEmpty() && (headers == null || !containsHeader(headers, "Content-Type")))
                    connection.setRequestProperty("Content-Type", contentType);
                connection.setDoOutput(true);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(requestBody);
                    output.flush();
                }
            }

            status = connection.getResponseCode();
            InputStream responseStream = status >= 400
                    ? connection.getErrorStream() : connection.getInputStream();
            byte[] responseBytes = responseStream == null ? new byte[0]
                    : readLimited(responseStream, 20 * 1024 * 1024);
            String responseText = "base64".equalsIgnoreCase(params.optString("dataType", ""))
                    ? java.util.Base64.getEncoder().encodeToString(responseBytes)
                    : new String(responseBytes, StandardCharsets.UTF_8);

            try {
                List<String> setCookies = connection.getHeaderFields().get("Set-Cookie");
                if (setCookies != null) {
                    CookieManager manager = CookieManager.getInstance();
                    for (String cookie : setCookies) manager.setCookie(requestUrl, cookie);
                    manager.flush();
                }
            } catch (Exception ignored) { }

            if (status >= 400) {
                storeHttpError(returnIndex, status, "HTTP " + status, responseText);
                dispatchHttpResult(returnIndex, false);
                return;
            }

            if (params.optBoolean("returnHeaders", false)) {
                JSONObject result = new JSONObject();
                result.put("body", responseText);
                result.put("status", status);
                JSONObject responseHeaders = new JSONObject();
                for (java.util.Map.Entry<String, List<String>> entry : connection.getHeaderFields().entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null) continue;
                    responseHeaders.put(entry.getKey(), new JSONArray(entry.getValue()));
                }
                result.put("headers", responseHeaders);
                httpResponses.put(String.valueOf(returnIndex), result.toString());
            } else {
                httpResponses.put(String.valueOf(returnIndex), responseText);
            }
            dispatchHttpResult(returnIndex, true);
        } catch (Exception error) {
            failure = error.getClass().getSimpleName();
            storeHttpError(returnIndex, status, "Native HTTP request failed: " + safeMessage(error), "");
            dispatchHttpResult(returnIndex, false);
        } finally {
            if (connection != null) connection.disconnect();
            boolean localRequest = url != null && ("127.0.0.1".equals(url.getHost())
                    || "localhost".equalsIgnoreCase(url.getHost()));
            if (status >= 400 || status == 0 || localRequest) {
                appendNativeHttpLog(method, address, status,
                        Math.max(0L, System.currentTimeMillis() - startedAt), failure);
            }
        }
    }

    private static boolean containsHeader(JSONObject headers, String name) {
        Iterator<String> keys = headers.keys();
        while (keys.hasNext()) if (name.equalsIgnoreCase(keys.next())) return true;
        return false;
    }

    private static byte[] readLimited(InputStream input, int maxBytes) throws Exception {
        try (InputStream in = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            int total = 0;
            while ((count = in.read(buffer)) != -1) {
                total += count;
                if (total > maxBytes) throw new java.io.IOException("HTTP response exceeds 20 MB limit");
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    private void storeHttpError(int index, int status, String message, String responseText) {
        try {
            JSONObject error = new JSONObject();
            error.put("status", status);
            error.put("message", message == null ? "HTTP request failed" : message);
            error.put("responseText", responseText == null ? "" : responseText);
            httpResponses.put(String.valueOf(index), error.toString());
        } catch (JSONException ignored) {
            httpResponses.put(String.valueOf(index), "{\"status\":" + status + "}");
        }
    }

    private void dispatchHttpResult(int index, boolean success) {
        WebView target = webView;
        if (target == null) {
            httpResponses.remove(String.valueOf(index));
            return;
        }
        String callback = success ? "complite" : "error";
        target.post(() -> {
            if (webView != target) {
                httpResponses.remove(String.valueOf(index));
                return;
            }
            String script = "if(window.Lampa&&Lampa.Android&&Lampa.Android.httpCall){"
                    + "Lampa.Android.httpCall(" + index + ",'" + callback + "');}";
            try { target.evaluateJavascript(script, null); }
            catch (Exception ignored) { httpResponses.remove(String.valueOf(index)); }
        });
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
            JSONObject metadata = new JSONObject(jsonString == null || jsonString.isEmpty() || "\"\"".equals(jsonString) ? "{}" : jsonString);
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
