package dev.haku.lampac;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.StatFs;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import id.or.oo.pr.engine.ProotLauncher;

/**
 * Owns the local Lampac server process. All rootfs/runtime files stay in app-private storage;
 * only the PRoot executables are launched from Android's nativeLibraryDir.
 */
public final class LampacRuntimeService extends Service {
    public static final String ACTION_INSTALL_START = "dev.haku.lampac.INSTALL_START";
    public static final String ACTION_START = "dev.haku.lampac.START";
    public static final String ACTION_STOP = "dev.haku.lampac.STOP";
    private static final String TAG = "LampacHAKU";
    private static final String CHANNEL = "lampac-runtime";
    private static final int NOTIFICATION_ID = 9118;
    private static final String LAMPAC_VERSION = "1.93.2";
    private static final String LAMPAC_RELEASE_API = "https://api.github.com/repos/lampac-nextgen/lampac/releases/latest";
    private static final String LAMPAC_SHA256 = "a85f207224b6420970adcf09d4c0bdb77c6c4062b39ad8b9fc5c03c76bba5590";
    private static final String LAMPAC_URL = "https://github.com/lampac-nextgen/lampac/releases/download/1.93.2/lampac-nextgen.zip";
    private static final String ALADIN_CURL_VERSION = "2.4.2";
    private static final String ALADIN_CURL_URL = "https://github.com/lexiforest/curl-impersonate/releases/download/v2.4.2/libcurl-impersonate-v2.4.2.arm-linux-gnueabihf.tar.gz";
    private static final String ALADIN_CURL_SHA256 = "d5968ff560a88a1e2de618385a30dee82beeef759269a5b5674bdd55da02b5ac";
    private static final String ALADIN_SHIM_SHA256 = "8bd5cbf01105115d95fba7fe73af56f20e72e481bcddb6e77b6b5a353213e9c1";
    private static final long MAX_ALADIN_CURL_ARCHIVE = 32L * 1024L * 1024L;
    private static final long UPDATE_CHECK_INTERVAL = 24L * 60L * 60L * 1000L;
    private static final String DOTNET_VERSION = "10.0.15";
    private static final String DOTNET_ARM32_SHA512 = "487a707e8e16080424e239fb8eeabccaa9d91a520197322d28de8d1dc15ed21edcce2de15f77ee8fa776e27f14708afdc5fa2dfabc75cef459872197de60a589";
    private static final String DOTNET_ARM64_SHA512 = "1d82a6822871c0e750d2d3d3b9b27657d24a2083eb999c2f78b39b0cd10862178cb2c6d21f941579cd521baf5738a78d3378e5754c5895a93d7546135eb40ec6";
    private static final String DOTNET_ARM32_URL = "https://builds.dotnet.microsoft.com/dotnet/aspnetcore/Runtime/10.0.15/aspnetcore-runtime-10.0.15-linux-arm.tar.gz";
    private static final String DOTNET_ARM64_URL = "https://builds.dotnet.microsoft.com/dotnet/aspnetcore/Runtime/10.0.15/aspnetcore-runtime-10.0.15-linux-arm64.tar.gz";
    private static final long MAX_LAMPAC_ZIP = 700L * 1024L * 1024L;
    private static final long MAX_DOTNET_TAR = 180L * 1024L * 1024L;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private volatile ProotLauncher.Session serverSession;
    private volatile boolean operationRunning;
    private android.os.PowerManager.WakeLock cpuWakeLock;

    @Override public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopServer();
            return START_NOT_STICKY;
        }
        startForeground(NOTIFICATION_ID, notification("Подготовка встроенного Lampac…"));
        acquireCpuWakeLock();
        if (operationRunning) return START_STICKY;
        operationRunning = true;
        stopping.set(false);
        worker.execute(() -> {
            try {
                if (ACTION_INSTALL_START.equals(action)) installAndStart();
                else startInstalledServer();
            } catch (Exception error) {
                Log.e(TAG, "Lampac operation failed", error);
                publish("Ошибка: " + safe(error.getMessage()));
            } finally {
                operationRunning = false;
                if (serverSession == null) {
                    releaseCpuWakeLock();
                    stopForeground(true);
                    stopSelf();
                }
            }
        });
        return START_STICKY;
    }

    private void installAndStart() throws Exception {
        ProjectorProotHost host = new ProjectorProotHost(this);
        publish("Проверяем нативный PRoot и готовим каталоги…");
        host.prepare();
        ProotLauncher launcher = new ProotLauncher(host);
        boolean arm32 = host.isArm32Process();
        File rootfs = host.rootfsDir;
        if (new File(rootfs, "opt/dotnet/dotnet").isFile() && containsCoreDll(new File(rootfs, "opt/lampac"))) {
            publish("Найден установленный Lampac. Запускаем без повторной загрузки…");
            tryUpdateLampac(host, launcher, true);
            ensureIcuRuntime(host, launcher);
            installTorrServerPatch(host, launcher);
            installAladinPatch(host, launcher);
            applyTorrServer4kProfile(host);
            startServer(launcher);
            return;
        }
        if (!new File(rootfs, "etc/debian_version").isFile()) {
            String image = arm32 ? "docker.io/arm32v7/debian:13-slim" : "docker.io/library/debian:forky-slim";
            publish("Загружаем Debian для " + (arm32 ? "ARMv7" : "ARM64") + "…");
            int code = execute(launcher, Arrays.asList("install", image, "--override-alias", ProjectorProotHost.DEBIAN_ALIAS));
            if (code != 0 || !new File(rootfs, "etc/debian_version").isFile()) {
                throw new IOException("Установка Debian завершилась с кодом " + code);
            }
        }

        publish("Устанавливаем системные библиотеки Debian…");
        String packages = "set -e; apt-get update; icu_pkg=''; "
                + "for p in libicu78 libicu76 libicu74 libicu72 libicu70 libicu67; do "
                + "if apt-cache show \"$p\" >/dev/null 2>&1; then icu_pkg=\"$p\"; break; fi; done; "
                + "test -n \"$icu_pkg\"; apt-get install -y --no-install-recommends opensysusers; "
                + "dpkg --root=/ --configure -a; apt-get install -y --no-install-recommends ca-certificates curl fontconfig "
                + "\"$icu_pkg\" zlib1g tar nodejs unzip libgcc-s1 libstdc++6; apt-get clean; rm -rf /var/lib/apt/lists/*";
        int apt = runAsRoot(launcher, packages);
        if (apt != 0) throw new IOException("Установка системных пакетов Debian завершилась с кодом " + apt);

        String dotnetUrl = arm32 ? DOTNET_ARM32_URL : DOTNET_ARM64_URL;
        String dotnetHash = arm32 ? DOTNET_ARM32_SHA512 : DOTNET_ARM64_SHA512;
        String dotnetName = "aspnetcore-runtime-" + DOTNET_VERSION + (arm32 ? "-linux-arm.tar.gz" : "-linux-arm64.tar.gz");
        publish("Загружаем .NET " + DOTNET_VERSION + "…");
        File dotnet = downloadVerified(dotnetUrl, new File(host.cacheDir, dotnetName), "SHA-512", dotnetHash, MAX_DOTNET_TAR);
        publish("Устанавливаем .NET в Debian…");
        int dotnetCode = runAsRoot(launcher, "set -e; mkdir -p /opt/dotnet; tar -xzf /tmp/" + dotnetName + " -C /opt/dotnet; test -x /opt/dotnet/dotnet; rm -f /tmp/" + dotnetName);
        dotnet.delete();
        if (dotnetCode != 0) throw new IOException("Установка .NET завершилась с кодом " + dotnetCode);

        publish("Загружаем Lampac NextGen " + LAMPAC_VERSION + " (архив около 480 МБ)…");
        File lampac = downloadVerified(LAMPAC_URL, new File(host.cacheDir, "lampac-nextgen.zip"),
                "SHA-256", LAMPAC_SHA256, MAX_LAMPAC_ZIP);
        long expanded = zipExpandedSize(lampac);
        long free = new StatFs(rootfs.getAbsolutePath()).getAvailableBytes();
        if (free < expanded + 128L * 1024L * 1024L) {
            lampac.delete();
            throw new IOException("Недостаточно места в хранилище проектора для распаковки Lampac.");
        }
        publish("Распаковываем Lampac и создаём конфигурацию локального сервера…");
        String install = "set -e; rm -rf /opt/lampac; mkdir -p /opt/lampac; unzip -q /tmp/lampac-nextgen.zip -d /opt/lampac; "
                + "core=$(find /opt/lampac -type f -name Core.dll -print -quit); test -n \"$core\"; "
                + "server_dir=$(dirname \"$core\"); test -f \"$server_dir/Shared.dll\"; "
                + "printf '%s\\n' '{\"listen\":{\"version\":true,\"ip\":\"0.0.0.0\",\"port\":9118,\"scheme\":\"http\",\"localhost\":\"127.0.0.1\"},\"BaseModule\":{\"LoadModules\":[\".*\"],\"SkipModules\":[]},\"chromium\":{\"enable\":false},\"gst\":{\"enable\":false},\"TorrServer\":{\"releases\":\"MatriX.152\",\"rdb\":false,\"defaultPasswd\":\"ts\",\"tsport\":9085}}' > \"$server_dir/init.conf\"; "
                + "rm -f /tmp/lampac-nextgen.zip; test -x /opt/dotnet/dotnet";
        int installCode = runAsRoot(launcher, install);
        lampac.delete();
        if (installCode != 0) throw new IOException("Распаковка Lampac завершилась с кодом " + installCode);
        // Record the exact upstream base before applying version-gated module overlays.
        getSharedPreferences("lampac_haku", MODE_PRIVATE).edit()
                .putString("lampac_version", LAMPAC_VERSION)
                .apply();
        installTorrServerPatch(host, launcher);
        installAladinPatch(host, launcher);
        applyTorrServer4kProfile(host);
        publish("Lampac установлен. Запускаем локальный сервер…");
        startServer(launcher);
    }

    private void startInstalledServer() throws Exception {
        ProjectorProotHost host = new ProjectorProotHost(this);
        host.prepare();
        File rootfs = host.rootfsDir;
        if (!new File(rootfs, "opt/dotnet/dotnet").isFile() || !containsCoreDll(new File(rootfs, "opt/lampac"))) {
            throw new IOException("Lampac ещё не установлен. Нажмите «Установить и запустить».");
        }
        ProotLauncher launcher = new ProotLauncher(host);
        tryUpdateLampac(host, launcher, false);
        ensureIcuRuntime(host, launcher);
        installTorrServerPatch(host, launcher);
        installAladinPatch(host, launcher);
        applyTorrServer4kProfile(host);
        startServer(launcher);
    }

    /**
     * .NET globalization requires system ICU when invariant mode is disabled.
     * Older projector rootfs images may predate the current Lampac runtime, so
     * verify the actual Debian userspace and repair the ICU runtime before Core starts.
     */
    private void ensureIcuRuntime(ProjectorProotHost host, ProotLauncher launcher) throws Exception {
        File report = new File(host.cacheDir, "lampac-icu-check.txt");
        report.delete();
        appendAladinDiagnostic(host, "ICU_RUNTIME_CHECK_START");
        String command = "set -e; report=/tmp/lampac-icu-check.txt; "
                + "{ echo \"uname=$(uname -m)\"; "
                + "echo \"dpkg_arch=$(dpkg --print-architecture 2>/dev/null || echo unknown)\"; "
                + "echo \"long_bits=$(getconf LONG_BIT 2>/dev/null || echo unknown)\"; "
                + "dpkg-query -W -f='\u0024{binary:Package} \u0024{Version} \u0024{db:Status-Status}\\n' 'libicu*' 2>/dev/null || true; "
                + "ldconfig -p 2>/dev/null | grep -E 'libicu(uc|i18n)\\.so\\.' || true; } > \"\u0024report\"; "
                + "if ldconfig -p 2>/dev/null | grep -qE 'libicuuc\\.so\\.[0-9]+' "
                + "&& ldconfig -p 2>/dev/null | grep -qE 'libicui18n\\.so\\.[0-9]+'; then "
                + "echo ICU_PRESENT >> \"\u0024report\"; "
                + "else echo ICU_MISSING >> \"\u0024report\"; apt-get update -qq; "
                + "icu_pkg=''; for p in libicu78 libicu76 libicu74 libicu72 libicu70 libicu67; do "
                + "if apt-cache show \"\u0024p\" >/dev/null 2>&1; then icu_pkg=\"\u0024p\"; break; fi; done; "
                + "if [ -z \"\u0024icu_pkg\" ]; then echo NO_COMPATIBLE_ICU_PACKAGE >> \"\u0024report\"; exit 41; fi; "
                + "echo ICU_INSTALLING:\u0024icu_pkg >> \"\u0024report\"; "
                + "DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \"\u0024icu_pkg\" >> \"\u0024report\" 2>&1; "
                + "ldconfig; "
                + "ldconfig -p 2>/dev/null | grep -qE 'libicuuc\\.so\\.[0-9]+'; "
                + "ldconfig -p 2>/dev/null | grep -qE 'libicui18n\\.so\\.[0-9]+'; "
                + "echo ICU_READY:\u0024icu_pkg >> \"\u0024report\"; fi";
        int code;
        try {
            code = runAsRoot(launcher, command);
        } finally {
            if (report.isFile()) {
                try (InputStream input = new FileInputStream(report)) {
                    byte[] bytes = new byte[(int) Math.min(report.length(), 48L * 1024L)];
                    int count = input.read(bytes);
                    if (count > 0) {
                        String[] lines = new String(bytes, 0, count, java.nio.charset.StandardCharsets.UTF_8).split("\\R");
                        appendAladinDiagnostic(host, "ICU_RUNTIME_REPORT_BEGIN");
                        for (String line : lines) if (!line.trim().isEmpty())
                            appendAladinDiagnostic(host, "ICU_RUNTIME " + line);
                    }
                } catch (Exception error) {
                    appendAladinDiagnostic(host, "ICU_RUNTIME_REPORT_READ_FAILED type=" + error.getClass().getSimpleName());
                }
            } else {
                appendAladinDiagnostic(host, "ICU_RUNTIME_REPORT_MISSING");
            }
            report.delete();
        }
        appendAladinDiagnostic(host, "ICU_RUNTIME_CHECK_FINISHED exitCode=" + code);
        if (code != 0) {
            throw new IOException("Не удалось проверить или установить ICU для .NET (код " + code + ").");
        }
    }

    private void tryUpdateLampac(ProjectorProotHost host, ProotLauncher launcher, boolean force) {
        android.content.SharedPreferences preferences = getSharedPreferences("lampac_haku", MODE_PRIVATE);
        String savedVersion = preferences.getString("lampac_version", "");
        boolean unknownVersion = savedVersion == null || savedVersion.trim().isEmpty()
                || "0.0.0".equals(savedVersion.trim());
        // Migrate installations created before we persisted the Lampac version.
        // This one-time pinned recovery is not disabled by the routine auto-update switch.
        if (unknownVersion) {
            appendAladinDiagnostic(host, "LAMPAC_VERSION_RECOVERY_START previous="
                    + (savedVersion == null ? "null" : savedVersion) + " target=" + LAMPAC_VERSION);
            try {
                installPinnedLampac(host, launcher);
            } catch (Exception error) {
                appendAladinDiagnostic(host, "LAMPAC_VERSION_RECOVERY_FAILED type="
                        + error.getClass().getSimpleName() + " message=" + safe(error.getMessage()));
                Log.w(TAG, "Lampac version recovery failed; keeping installed server", error);
                publish("Не удалось проверить базовую версию Lampac: " + safe(error.getMessage()));
            }
            return;
        }
        if (!force && !preferences.getBoolean("auto_update", true)) return;
        try { updateLampacIfNeeded(host, launcher, force); }
        catch (Exception error) {
            Log.w(TAG, "Lampac update failed; keeping installed version", error);
            publish("Обновление не удалось; запускаем установленный Lampac: " + safe(error.getMessage()));
        }
    }

    /**
     * Install the pinned base release when an older app has no trustworthy version
     * marker. Existing init.conf is copied out and restored after extraction.
     */
    private void installPinnedLampac(ProjectorProotHost host, ProotLauncher launcher) throws Exception {
        File archive = new File(host.cacheDir, "lampac-pinned-" + LAMPAC_VERSION + ".zip");
        File savedConfig = new File(host.cacheDir, "lampac-init-preserved.conf");
        File downloaded = downloadVerified(LAMPAC_URL, archive, "SHA-256", LAMPAC_SHA256, MAX_LAMPAC_ZIP);
        try {
            long expanded = zipExpandedSize(downloaded);
            long free = new StatFs(host.rootfsDir.getAbsolutePath()).getAvailableBytes();
            if (free < expanded + 128L * 1024L * 1024L)
                throw new IOException("Недостаточно места для восстановления Lampac " + LAMPAC_VERSION + ".");

            File currentCore = findFile(new File(host.rootfsDir, "opt/lampac"), "Core.dll");
            File currentConfig = currentCore == null ? null : new File(currentCore.getParentFile(), "init.conf");
            boolean hadConfig = currentConfig != null && currentConfig.isFile();
            if (hadConfig) copyFile(currentConfig, savedConfig);

            appendAladinDiagnostic(host, "LAMPAC_VERSION_RECOVERY_ARCHIVE_VERIFIED bytes=" + downloaded.length());
            publish("Восстанавливаем базовую версию Lampac " + LAMPAC_VERSION + " (настройки сохраняются)…");
            String command = "set -e; mkdir -p /opt/lampac; "
                    + "unzip -oq /tmp/" + downloaded.getName() + " -d /opt/lampac; "
                    + "core=$(find /opt/lampac -type f -name Core.dll -print -quit); test -n \"$core\"; "
                    + "dir=$(dirname \"$core\"); test -f \"$dir/Shared.dll\"; "
                    + (hadConfig ? "cp /tmp/lampac-init-preserved.conf \"$dir/init.conf\"; " : "")
                    + "rm -f /tmp/" + downloaded.getName() + " /tmp/lampac-init-preserved.conf";
            int code = runAsRoot(launcher, command);
            if (code != 0) throw new IOException("Восстановление Lampac завершилось с кодом " + code + ".");

            getSharedPreferences("lampac_haku", MODE_PRIVATE).edit()
                    .putString("lampac_version", LAMPAC_VERSION)
                    .putLong("lampac_update_check", System.currentTimeMillis())
                    .apply();
            appendAladinDiagnostic(host, "LAMPAC_VERSION_RECOVERY_DONE version=" + LAMPAC_VERSION
                    + " initConfPreserved=" + hadConfig);
            publish("Базовая версия Lampac " + LAMPAC_VERSION + " подтверждена. Устанавливаем патчи…");
        } finally {
            downloaded.delete();
            archive.delete();
            savedConfig.delete();
        }
    }

    private void updateLampacIfNeeded(ProjectorProotHost host, ProotLauncher launcher, boolean force) throws Exception {
        long now = System.currentTimeMillis();
        android.content.SharedPreferences preferences = getSharedPreferences("lampac_haku", MODE_PRIVATE);
        long last = preferences.getLong("lampac_update_check", 0L);
        String savedVersion = preferences.getString("lampac_version", "");
        // An unknown installed version is never trusted solely because the last
        // update check was recent: the Aladin overlay is pinned to a known base.
        if (!force && LAMPAC_VERSION.equals(savedVersion) && now - last < UPDATE_CHECK_INTERVAL) return;
        publish("Проверяем новую версию Lampac…");
        JSONObject release;
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(LAMPAC_RELEASE_API).openConnection();
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "Lampac-HAKU-Android");
            if (connection.getResponseCode() != 200) throw new IOException("GitHub вернул HTTP " + connection.getResponseCode());
            byte[] data;
            try (InputStream in = connection.getInputStream(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
                byte[] b = new byte[8192]; int n;
                while ((n = in.read(b)) >= 0) if (n > 0) { if (out.size() > 1024 * 1024) throw new IOException("Слишком большой ответ GitHub."); out.write(b, 0, n); }
                data = out.toByteArray();
            }
            release = new JSONObject(new String(data, java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception error) {
            publish("Не удалось проверить обновление Lampac; запускаем установленную версию.");
            Log.w(TAG, "Lampac update check failed", error);
            return;
        } finally { if (connection != null) connection.disconnect(); }
        getSharedPreferences("lampac_haku", MODE_PRIVATE).edit().putLong("lampac_update_check", now).apply();
        String latest = release.optString("tag_name", "").replaceFirst("^[vV]", "");
        // Unknown versions must be upgraded/verified before a version-specific
        // module patch is allowed to overlay the installed source.
        String installed = getSharedPreferences("lampac_haku", MODE_PRIVATE).getString("lampac_version", "0.0.0");
        if (!latest.matches("^[0-9]+(\\\\.[0-9]+){1,3}$")) { publish("Не удалось распознать версию Lampac; оставлена текущая версия."); return; }
        if (latest.isEmpty() || compareVersions(latest, installed) <= 0) {
            publish("Lampac актуален • " + (latest.isEmpty() ? LAMPAC_VERSION : latest));
            return;
        }
        JSONObject asset = null;
        org.json.JSONArray assets = release.optJSONArray("assets");
        if (assets != null) for (int i = 0; i < assets.length(); i++) {
            JSONObject candidate = assets.optJSONObject(i);
            if (candidate != null && "lampac-nextgen.zip".equals(candidate.optString("name"))) { asset = candidate; break; }
        }
        if (asset == null) { publish("Для Lampac " + latest + " не найден ZIP-архив; оставлена текущая версия."); return; }
        String url = asset.optString("browser_download_url", "");
        String digest = asset.optString("digest", "");
        if (!digest.matches("(?i)^sha256:[0-9a-f]{64}$")) { publish("У релиза Lampac нет SHA-256; обновление пропущено."); return; }
        File archive = new File(host.cacheDir, "lampac-update-" + latest + ".zip");
        publish("Загружаем Lampac " + latest + "…");
        File downloaded = downloadVerified(url, archive, "SHA-256", digest.substring(7), MAX_LAMPAC_ZIP);
        long expanded = zipExpandedSize(downloaded);
        long free = new StatFs(host.rootfsDir.getAbsolutePath()).getAvailableBytes();
        if (free < expanded + 128L * 1024L * 1024L) { downloaded.delete(); throw new IOException("Недостаточно места для обновления Lampac."); }
        File currentCore = findFile(new File(host.rootfsDir, "opt/lampac"), "Core.dll");
        File currentConfig = currentCore == null ? null : new File(currentCore.getParentFile(), "init.conf");
        File savedConfig = new File(host.cacheDir, "lampac-init-preserved.conf");
        boolean hadConfig = currentConfig != null && currentConfig.isFile();
        if (hadConfig) copyFile(currentConfig, savedConfig);
        publish("Устанавливаем Lampac " + latest + " (настройки сохраняются)…");
        String command = "set -e; mkdir -p /opt/lampac; unzip -oq /tmp/" + downloaded.getName() + " -d /opt/lampac; "
                + "core=$(find /opt/lampac -type f -name Core.dll -print -quit); test -n \"$core\"; "
                + "dir=${core%/*}; test -f \"$dir/Shared.dll\"; "
                + (hadConfig ? "cp /tmp/lampac-init-preserved.conf \"$dir/init.conf\"; " : "")
                + "rm -f /tmp/" + downloaded.getName() + " /tmp/lampac-init-preserved.conf";
        int code;
        try { code = runAsRoot(launcher, command); } finally { downloaded.delete(); savedConfig.delete(); }
        if (code != 0) throw new IOException("Обновление Lampac завершилось с кодом " + code + ".");
        getSharedPreferences("lampac_haku", MODE_PRIVATE).edit().putString("lampac_version", latest).apply();
        publish("Lampac обновлён до " + latest + ". Запускаем сервер…");
    }

    private int compareVersions(String a, String b) {
        String[] x = a.split("[.-]"), y = b.split("[.-]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? leadingNumber(x[i]) : 0;
            int q = i < y.length ? leadingNumber(y[i]) : 0;
            if (p != q) return p < q ? -1 : 1;
        }
        return 0;
    }

    private int leadingNumber(String value) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\d+)").matcher(value);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    private File findFile(File dir, String name) {
        File[] files = dir == null ? null : dir.listFiles();
        if (files == null) return null;
        for (File file : files) {
            if (file.isFile() && name.equals(file.getName())) return file;
            if (file.isDirectory()) { File found = findFile(file, name); if (found != null) return found; }
        }
        return null;
    }

    private void copyAssetToFile(String assetName, File target) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs())
            throw new IOException("Не удалось создать каталог временных файлов Aladin.");
        try (InputStream input = getAssets().open(assetName);
             FileOutputStream output = new FileOutputStream(target, false)) {
            byte[] buffer = new byte[16 * 1024];
            int count;
            while ((count = input.read(buffer)) >= 0) if (count > 0) output.write(buffer, 0, count);
            output.flush();
            output.getFD().sync();
        }
    }

    private void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        if (!file.delete()) Log.w(TAG, "Unable to remove temporary path: " + file.getName());
    }

    /**
     * Experimental ARMHF native TLS client for Aladin. The upstream native patch is
     * pinned to Lampac 1.93.2; the legacy resolver remains in the module as fallback.
     * Native download/installation is best-effort and must never prevent Lampac startup.
     */
    private void installAladinPatch(ProjectorProotHost host, ProotLauncher launcher) {
        String installedVersion = getSharedPreferences("lampac_haku", MODE_PRIVATE)
                .getString("lampac_version", "0.0.0");
        boolean arm32Process = host.isArm32Process();
        boolean arm64Process = android.os.Process.is64Bit();
        appendAladinDiagnostic(host, "PATCH_CHECK lampacVersion=" + installedVersion
                + " requiredVersion=" + LAMPAC_VERSION + " arm32Process=" + arm32Process
                + " arm64Process=" + arm64Process
                + " supportedAbis=" + java.util.Arrays.toString(android.os.Build.SUPPORTED_ABIS));
        if (!LAMPAC_VERSION.equals(installedVersion)) {
            appendAladinDiagnostic(host, "PATCH_SKIPPED reason=lampac_version_mismatch");
            publish("Патч Aladin пропущен: требуется Lampac " + LAMPAC_VERSION + "; используется штатный модуль.");
            return;
        }
        if (!arm32Process && !arm64Process) {
            appendAladinDiagnostic(host, "PATCH_SKIPPED reason=unsupported_process_architecture");
            publish("Патч Aladin пропущен: архитектура процесса не поддерживается.");
            return;
        }

        File stageDir = new File(host.cacheDir, "aladin-patch");
        File archive = new File(host.cacheDir, "libcurl-impersonate-armhf.tar.gz");
        boolean nativeReady = false;
        try {
            String[] files = {
                    "AladinBorth.cs", "AladinBrowser.cs", "AladinGuard.cs", "AladinHls.cs", "AladinNative.cs",
                    "Controller.cs", "CurlClient.cs", "Model.cs", "ModInit.cs", "ModuleConf.cs",
                    "native/curl_shim.c", "manifest.json"
            };
            for (String name : files)
                copyAssetToFile("lampac-patches/Aladin/" + name, new File(stageDir, name));

            // PRoot's guest /tmp is rootfs/tmp; TMPDIR only controls PRoot's own
            // loader cache and does not expose Android's cacheDir inside Debian.
            // Copy every staged source file into the guest filesystem explicitly.
            File guestStageDir = new File(host.rootfsDir, "tmp/aladin-patch");
            deleteTree(guestStageDir);
            if (!guestStageDir.mkdirs())
                throw new IOException("Не удалось подготовить временный каталог Aladin внутри Debian.");
            for (String name : files) {
                File source = new File(stageDir, name);
                File target = new File(guestStageDir, name);
                copyFile(source, target);
            }

            if (arm32Process) {
            File coreForNative = findFile(new File(host.rootfsDir, "opt/lampac"), "Core.dll");
            File nativeDir = new File(coreForNative == null
                    ? new File(host.rootfsDir, "opt/lampac") : coreForNative.getParentFile(), "native");
            File nativeLib = new File(nativeDir, "libcurl-impersonate.so.4.8.0");
            File nativeShim = new File(nativeDir, "libaladin_curl_shim.so");
            File nativeVersion = new File(nativeDir, ".haku-aladin-version");
            String installedNativeVersion = "";
            if (nativeVersion.isFile()) {
                try {
                    installedNativeVersion = new String(
                            java.nio.file.Files.readAllBytes(nativeVersion.toPath()),
                            java.nio.charset.StandardCharsets.UTF_8).trim();
                } catch (IOException ignored) { }
            }
            if (nativeLib.isFile() && nativeShim.isFile()
                    && ALADIN_CURL_VERSION.equals(installedNativeVersion)) {
                nativeReady = true;
            } else {
                File shim = new File(stageDir, "native/libaladin_curl_shim.so");
                try {
                    File shimBase64 = new File(stageDir, "native/libaladin_curl_shim.so.b64");
                    copyAssetToFile("lampac-patches/Aladin/native/libaladin_curl_shim.so.b64", shimBase64);
                    byte[] encodedShim = java.nio.file.Files.readAllBytes(shimBase64.toPath());
                    byte[] decodedShim = android.util.Base64.decode(encodedShim, android.util.Base64.DEFAULT);
                    if (decodedShim.length < 512 || decodedShim.length > 64 * 1024)
                        throw new IOException("Некорректный размер ARMHF Aladin shim.");
                    String shimHash = hex(MessageDigest.getInstance("SHA-256").digest(decodedShim));
                    if (!ALADIN_SHIM_SHA256.equals(shimHash))
                        throw new IOException("Контрольная сумма ARMHF Aladin shim не совпала.");
                    try (FileOutputStream shimOutput = new FileOutputStream(shim, false)) {
                        shimOutput.write(decodedShim);
                        shimOutput.flush();
                        shimOutput.getFD().sync();
                    }
                    // The installer runs inside Debian, so stage the decoded ARMHF
                    // shim in the guest rootfs rather than relying on Android paths.
                    copyFile(shim, new File(guestStageDir, "native/libaladin_curl_shim.so"));
                    shimBase64.delete();
                    publish("Загружаем нативный TLS-клиент Aladin ARMHF…");
                    File downloadedCurl = downloadVerified(ALADIN_CURL_URL, archive, "SHA-256", ALADIN_CURL_SHA256, MAX_ALADIN_CURL_ARCHIVE);
                    copyFile(downloadedCurl, new File(host.rootfsDir, "tmp/libcurl-impersonate-armhf.tar.gz"));
                    String nativeInstall = "set -e; arch=$(dpkg --print-architecture); "
                            + "if [ \"$arch\" != armhf ]; then echo \"Unsupported Debian architecture: $arch\"; exit 42; fi; "
                            + "core=$(find /opt/lampac -type f -name Core.dll -print -quit); test -n \"$core\"; server_dir=$(dirname \"$core\"); native_dir=\"$server_dir/native\"; "
                            + "mkdir -p \"$native_dir\" /tmp/aladin-patch/native; "
                            + "tar -xzf /tmp/libcurl-impersonate-armhf.tar.gz -C /tmp/aladin-patch/native libcurl-impersonate.so.4.8.0; "
                            + "install -m 0755 /tmp/aladin-patch/native/libcurl-impersonate.so.4.8.0 \"$native_dir/libcurl-impersonate.so.4.8.0\"; "
                            + "install -m 0755 /tmp/aladin-patch/native/libaladin_curl_shim.so \"$native_dir/libaladin_curl_shim.so\"; "
                            + "ln -sfn libcurl-impersonate.so.4.8.0 \"$native_dir/libcurl-impersonate.so.4\"; "
                            + "if command -v ldd >/dev/null 2>&1; then missing=$(ldd \"$native_dir/libcurl-impersonate.so.4.8.0\" 2>&1 | grep 'not found' || true); "
                            + "if [ -n \"$missing\" ]; then echo \"Missing Aladin native dependencies:\"; echo \"$missing\"; rm -f \"$native_dir/libcurl-impersonate.so.4.8.0\" \"$native_dir/libcurl-impersonate.so.4\" \"$native_dir/libaladin_curl_shim.so\"; exit 43; fi; fi; "
                            + "printf '%s\\n' '" + ALADIN_CURL_VERSION + "' > \"$native_dir/.haku-aladin-version\"; "
                            + "test -s \"$native_dir/libcurl-impersonate.so.4.8.0\"; "
                            + "test -s \"$native_dir/libaladin_curl_shim.so\"";
                    int nativeCode = runAsRoot(launcher, nativeInstall);
                    nativeReady = nativeCode == 0;
                    if (!nativeReady) Log.w(TAG, "Aladin ARMHF native install returned " + nativeCode + "; legacy fallback remains enabled");
                } catch (Exception nativeError) {
                    Log.w(TAG, "Aladin native library unavailable; legacy fallback remains enabled", nativeError);
                } finally {
                    archive.delete();
                }
            }

            } else {
                // Do not load the 32-bit ARMHF .so into this 64-bit ARM64 Debian process.
                // The patched Aladin module retains its managed HttpClient fallback.
                appendAladinDiagnostic(host,
                        "NATIVE_TLS_SKIPPED architecture=arm64 reason=arm64_libcurl_shim_not_packaged fallback=HttpClient");
            }

            StringBuilder install = new StringBuilder("set -e; core=$(find /opt/lampac -type f -name Core.dll -print -quit); "
                    + "test -n \"$core\"; server_dir=$(dirname \"$core\"); "
                    + "if [ -d \"$server_dir/module/OnlineRUS/Aladin\" ]; then module_dir=\"$server_dir/module/OnlineRUS/Aladin\"; "
                    + "elif [ -d \"$server_dir/Modules/OnlineRUS/Aladin\" ]; then module_dir=\"$server_dir/Modules/OnlineRUS/Aladin\"; "
                    + "else module_dir=\"$server_dir/module/OnlineRUS/Aladin\"; fi; "
                    + "mkdir -p \"$(dirname \"$module_dir\")\"; new_dir=\"$module_dir.haku-new\"; backup_dir=\"$module_dir.haku-backup\"; "
                    + "if [ ! -d \"$module_dir\" ] && [ -d \"$backup_dir\" ]; then mv \"$backup_dir\" \"$module_dir\"; fi; "
                    + "rm -rf \"$new_dir\"; if [ -d \"$module_dir\" ]; then cp -a \"$module_dir\" \"$new_dir\"; else mkdir -p \"$new_dir\"; fi; "
                    + "mkdir -p \"$new_dir/native\"; ");
            String[] overlayFiles = {
                    "AladinBorth.cs", "AladinBrowser.cs", "AladinGuard.cs", "AladinHls.cs", "AladinNative.cs",
                    "Controller.cs", "CurlClient.cs", "Model.cs", "ModInit.cs", "ModuleConf.cs",
                    "native/curl_shim.c"
            };
            for (String name : overlayFiles)
                install.append("cp /tmp/aladin-patch/").append(name).append(" \"$new_dir/").append(name).append("\"; ");
            install.append("cp /tmp/aladin-patch/manifest.json \"$new_dir/manifest.json\"; ")
                    .append("rm -rf \"$backup_dir\"; ")
                    .append("if [ -d \"$module_dir\" ]; then mv \"$module_dir\" \"$backup_dir\"; fi; ")
                    .append("if mv \"$new_dir\" \"$module_dir\"; then rm -rf \"$backup_dir\"; ")
                    .append("else if [ -d \"$backup_dir\" ]; then mv \"$backup_dir\" \"$module_dir\"; fi; exit 44; fi; ")
                    .append("rm -rf /tmp/aladin-patch; ");
            int patchCode = runAsRoot(launcher, install.toString());
            if (patchCode != 0) throw new IOException("Не удалось атомарно установить исходники Aladin (код " + patchCode + ").");
            appendAladinDiagnostic(host, "PATCH_INSTALLED nativeReady=" + nativeReady);
            publish(nativeReady
                    ? "Aladin: ARMHF TLS-клиент установлен; старый способ сохранён как резервный."
                    : "Aladin: исходники обновлены; нативный TLS недоступен, будет использован резервный способ.");
        } catch (Exception error) {
            appendAladinDiagnostic(host, "PATCH_FAILED type=" + error.getClass().getSimpleName()
                    + " message=" + safe(error.getMessage()));
            Log.w(TAG, "Aladin patch was not applied; keeping the original module where possible", error);
            publish("Патч Aladin не применён; Lampac продолжит запуск со штатным модулем: " + safe(error.getMessage()));
        } finally {
            archive.delete();
            deleteTree(stageDir);
            deleteTree(new File(host.rootfsDir, "tmp/aladin-patch"));
            new File(host.rootfsDir, "tmp/libcurl-impersonate-armhf.tar.gz").delete();
        }
    }

    /**
     * Write diagnostics to both plausible guest /tmp backing locations.
     * The PRoot version bundled on some devices binds Android cache to /tmp;
     * other layouts leave guest /tmp backed by rootfs/tmp. Export both so the
     * diagnostic path is never silently guessed.
     */
    private void appendAladinDiagnostic(ProjectorProotHost host, String message) {
        String line = "[ALADIN-HOST] " + java.time.Instant.now().toString() + " "
                + safe(message) + System.lineSeparator();
        File[] targets = {
                new File(host.cacheDir, "aladin-diagnostics.log"),
                new File(host.rootfsDir, "tmp/aladin-diagnostics.log")
        };
        for (File target : targets) {
            try {
                File parent = target.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs())
                    throw new IOException("cannot create diagnostics directory");
                try (FileOutputStream output = new FileOutputStream(target, true)) {
                    output.write(line.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    output.flush();
                    output.getFD().sync();
                }
            } catch (Exception error) {
                Log.w(TAG, "Unable to append Aladin diagnostic marker (" + target.getName() + ")", error);
            }
        }
    }

    private void installTorrServerPatch(ProjectorProotHost host, ProotLauncher launcher) throws Exception {
        File staged = new File(host.cacheDir, "torrserver-ModInit.cs");
        try (InputStream input = getAssets().open("lampac-patches/TorrServer/ModInit.cs");
             FileOutputStream output = new FileOutputStream(staged)) {
            byte[] buffer = new byte[16 * 1024];
            int count;
            while ((count = input.read(buffer)) >= 0) if (count > 0) output.write(buffer, 0, count);
            output.getFD().sync();
        }
        String command = "set -e; core=$(find /opt/lampac -type f -name Core.dll -print -quit); "
                + "test -n \"$core\"; server_dir=$(dirname \"$core\"); "
                + "if [ -d \"$server_dir/Modules/TorrServer\" ]; then module_dir=\"$server_dir/Modules/TorrServer\"; "
                + "elif [ -d \"$server_dir/module/TorrServer\" ]; then module_dir=\"$server_dir/module/TorrServer\"; "
                + "else mkdir -p \"$server_dir/module/TorrServer\"; module_dir=\"$server_dir/module/TorrServer\"; fi; "
                + "cp /tmp/torrserver-ModInit.cs \"$module_dir/ModInit.cs\"; "
                + "rm -f /tmp/torrserver-ModInit.cs; test -s \"$module_dir/ModInit.cs\"";
        int code;
        try { code = runAsRoot(launcher, command); }
        finally { staged.delete(); }
        if (code != 0) throw new IOException("Не удалось применить Android ARM32-патч TorrServer (код " + code + ").");
        publish("Подготовлен выбор совместимой сборки TorrServer по архитектуре .NET-процесса.");
    }


    /**
     * One-time balanced 4K profile for the projector's 32-bit Android runtime.
     * Only stock Lampac defaults are changed; custom TorrServer settings are preserved.
     */
    private void applyTorrServer4kProfile(ProjectorProotHost host) throws Exception {
        android.content.SharedPreferences prefs = getSharedPreferences("lampac_haku", MODE_PRIVATE);
        if (prefs.getBoolean("torr_4k_profile_applied", false)) return;

        File core = findFile(new File(host.rootfsDir, "opt/lampac"), "Core.dll");
        if (core == null) return;
        File serverDir = core.getParentFile();
        File dataDir = new File(serverDir, "data/ts");
        if (!dataDir.isDirectory() && !dataDir.mkdirs()) {
            throw new IOException("Не удалось создать каталог настроек TorrServer.");
        }
        File settings = new File(dataDir, "settings.json");
        if (!settings.isFile()) {
            File template = new File(serverDir, "module/TorrServer/settings.json");
            if (!template.isFile()) template = new File(serverDir, "Modules/TorrServer/settings.json");
            if (template.isFile()) copyFile(template, settings);
        }
        if (!settings.isFile()) return;

        JSONObject root = new JSONObject(new String(
                java.nio.file.Files.readAllBytes(settings.toPath()),
                java.nio.charset.StandardCharsets.UTF_8));
        JSONObject bt = root.optJSONObject("BitTorr");
        if (bt == null) return;

        long cacheSize = bt.optLong("CacheSize", 100663296L);
        int readAhead = bt.optInt("ReaderReadAHead", 83);
        int preload = bt.optInt("PreloadCache", 0);
        boolean stockDefaults = (cacheSize == 100663296L || cacheSize == 67108864L)
                && (readAhead == 83 || readAhead == 95)
                && (preload == 0 || preload == 50)
                && !bt.optBoolean("UseDisk", false);
        if (!stockDefaults) {
            prefs.edit().putBoolean("torr_4k_profile_applied", true).apply();
            publish("Сохранены пользовательские настройки TorrServer; профиль 4K не применялся.");
            return;
        }

        bt.put("CacheSize", 134217728L);
        bt.put("ReaderReadAHead", 95);
        bt.put("PreloadCache", 50);
        bt.put("UseDisk", false);
        bt.put("ResponsiveMode", true);
        root.put("BitTorr", bt);

        File temp = new File(settings.getAbsolutePath() + ".tmp");
        try (FileOutputStream output = new FileOutputStream(temp, false)) {
            output.write(root.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            output.flush();
            output.getFD().sync();
        }
        if (settings.exists() && !settings.delete()) {
            temp.delete();
            throw new IOException("Не удалось заменить настройки TorrServer.");
        }
        if (!temp.renameTo(settings)) {
            temp.delete();
            throw new IOException("Не удалось сохранить профиль TorrServer.");
        }
        prefs.edit().putBoolean("torr_4k_profile_applied", true).apply();
        publish("Профиль TorrServer для 4K применён • кэш 128 МБ, предварительная загрузка 50%.");
    }

    private synchronized void acquireCpuWakeLock() {
        try {
            android.os.PowerManager manager = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (manager == null) return;
            if (cpuWakeLock == null) {
                cpuWakeLock = manager.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,
                        "LampacHAKU:Runtime");
                cpuWakeLock.setReferenceCounted(false);
            }
            if (!cpuWakeLock.isHeld()) cpuWakeLock.acquire();
        } catch (Exception error) {
            Log.w(TAG, "Unable to acquire CPU wake lock", error);
        }
    }

    private synchronized void releaseCpuWakeLock() {
        try {
            if (cpuWakeLock != null && cpuWakeLock.isHeld()) cpuWakeLock.release();
        } catch (Exception error) {
            Log.w(TAG, "Unable to release CPU wake lock", error);
        }
    }

    private void applyAladinProxyCompatibilityPatch(ProotLauncher launcher) throws Exception {
        // Keep large Aladin CDN headers out of the /proxy URL. This is the
        // upstream forceMd5 fix for the 414 URI Too Long failure.
        String command = "set -e; f=$(find /opt/lampac -type f -path '*/Aladin/Controller.cs' -print -quit); "
                + "if [ -n \"$f\" ]; then "
                + "if grep -q 'HostStreamProxy(file, headers: streamHeaders, force_streamproxy: true)' \"$f\"; then "
                + "sed -i 's/HostStreamProxy(file, headers: streamHeaders, force_streamproxy: true)/HostStreamProxy(file, headers: streamHeaders, force_streamproxy: true, forceMd5: true)/' \"$f\"; "
                + "fi; fi";
        int code = runAsRoot(launcher, command);
        if (code != 0) throw new IOException("Не удалось применить совместимость Aladin (код " + code + ").");
    }

    private void startServer(ProotLauncher launcher) throws Exception {
        int consecutiveFailures = 0;
        while (!stopping.get()) {
            long attemptStarted = android.os.SystemClock.elapsedRealtime();
            try {
                startServerOnce(launcher);
                if (stopping.get()) return;
                throw new IOException("Процесс Lampac завершился без команды остановки.");
            } catch (Exception error) {
                if (stopping.get()) return;
                long lived = android.os.SystemClock.elapsedRealtime() - attemptStarted;
                if (lived >= 5L * 60L * 1000L) consecutiveFailures = 0;
                consecutiveFailures++;
                if (consecutiveFailures > 10) throw error;
                long delayMs = Math.min(60000L, 2000L << Math.min(consecutiveFailures - 1, 5));
                long delaySeconds = Math.max(1L, delayMs / 1000L);
                publish("Lampac завершился: " + safe(error.getMessage())
                        + ". Автоперезапуск через " + delaySeconds + " сек. (попытка " + consecutiveFailures + "/10)");
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    if (stopping.get()) return;
                    throw new IOException("Ожидание перезапуска Lampac прервано.", interrupted);
                }
            }
        }
    }

    private void startServerOnce(ProotLauncher launcher) throws Exception {
        applyAladinProxyCompatibilityPatch(launcher);
        // GStreamer needs libglib-2.0.so.0, which is not installed in the projector rootfs.
        // Exclude the module itself: gst.enable=false does not stop .NET module initialization.
        String disableGst = "set -e; cfg=$(find /opt/lampac -type f -name init.conf -print -quit); test -n $cfg; "
                + "if ! grep -q GStreamer $cfg; then "
                + "if grep -Eq '\\x22SkipModules\\x22[[:space:]]*:[[:space:]]*\\[[[:space:]]*\\]' $cfg; then "
                + "sed -i -E 's/\\x22SkipModules\\x22[[:space:]]*:[[:space:]]*\\[[[:space:]]*\\]/\\x22SkipModules\\x22:[\\x22GStreamer\\x22]/' $cfg; "
                + "else sed -i -E 's/\\x22SkipModules\\x22([[:space:]]*:[[:space:]]*\\[)/\\x22SkipModules\\x22:[\\x22GStreamer\\x22,/' $cfg; fi; fi; "
                + "grep -q GStreamer $cfg";
        int gstConfigCode = runAsRoot(launcher, disableGst);
        if (gstConfigCode != 0) throw new IOException("Не удалось отключить несовместимый модуль GStreamer (код " + gstConfigCode + ").");
        String command = "set -e; core=$(find /opt/lampac -type f -name Core.dll -print -quit); "
                + "test -n \"$core\"; cd \"$(dirname \"$core\")\"; "
                + "export DOTNET_ROOT=/opt/dotnet DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=0 "
                + "DOTNET_CLI_TELEMETRY_OPTOUT=1 DOTNET_NOLOGO=1 PLAYWRIGHT_NODEJS_PATH=/usr/bin/node PATH=/opt/dotnet:$PATH; "
                + "exec /opt/dotnet/dotnet ./Core.dll";
        final ProotLauncher.Session activeSession = launcher.runCommand(
                Arrays.asList("login", ProjectorProotHost.DEBIAN_ALIAS, "--user", "root", "--", command), 30, 160);
        if (activeSession == null) throw new IOException("Не удалось запустить процесс Lampac через PRoot");
        serverSession = activeSession;
        publish("Lampac запускается на 127.0.0.1:9118…");
        final AtomicBoolean readyAnnounced = new AtomicBoolean(false);
        final long started = android.os.SystemClock.elapsedRealtime();
        // PRoot's output read may block while Lampac is quiet. Probe HTTP on a
        // separate thread so the dashboard changes to READY as soon as the API responds.
        Thread readinessWatcher = new Thread(() -> {
            while (!stopping.get() && activeSession.getExitCode() == null
                    && !readyAnnounced.get()) {
                if (probeLocalServer()) {
                    if (readyAnnounced.compareAndSet(false, true)) {
                        publish("Lampac работает • http://127.0.0.1:9118");
                        updateNotification("Lampac работает • 127.0.0.1:9118");
                    }
                    break;
                }
                if (android.os.SystemClock.elapsedRealtime() - started > 5 * 60_000L) {
                    publish("Ошибка: Lampac не ответил на порту 9118 за 5 минут.");
                    break;
                }
                try { Thread.sleep(700); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); break; }
            }
        }, "Lampac-readiness");
        readinessWatcher.setDaemon(true);
        readinessWatcher.start();
        byte[] buffer = new byte[8192];
        try {
            // Keep a local session reference: stopServer() may close the session from
            // another thread, but must never make this worker dereference a null field.
            while (!stopping.get() && activeSession.getExitCode() == null) {
                int count = activeSession.read(buffer, 0, buffer.length);
                if (count > 0) {
                    String line = new String(buffer, 0, count, java.nio.charset.StandardCharsets.UTF_8);
                    appendServerLog(line);
                    Log.i(TAG, safe(line));
                } else {
                    Thread.sleep(100);
                }
            }
            Integer code = activeSession.getExitCode();
            if (!stopping.get()) throw new IOException("Процесс Lampac завершился с кодом " + code);
        } finally {
            readinessWatcher.interrupt();
            if (serverSession == activeSession) serverSession = null;
            try { activeSession.close(); } catch (Exception ignored) { }
        }
    }

    private int runAsRoot(ProotLauncher launcher, String command) throws Exception {
        return execute(launcher, Arrays.asList("login", ProjectorProotHost.DEBIAN_ALIAS, "--user", "root", "--", command));
    }

    private int execute(ProotLauncher launcher, List<String> args) throws Exception {
        ProotLauncher.Session session = launcher.runCommand(args, 24, 120);
        if (session == null) throw new IOException("Не удалось создать PTY-сессию PRoot");
        byte[] buffer = new byte[8192];
        try {
            while (!stopping.get() && session.getExitCode() == null) {
                int count = session.read(buffer, 0, buffer.length);
                if (count > 0) Log.i(TAG, safe(new String(buffer, 0, count, java.nio.charset.StandardCharsets.UTF_8)));
                else Thread.sleep(60);
            }
            if (stopping.get()) throw new IOException("Операция остановлена пользователем");
            Integer code = session.getExitCode();
            return code == null ? -1 : code;
        } finally {
            session.close();
        }
    }

    private File downloadVerified(String source, File target, String algorithm, String expected, long maxBytes) throws Exception {
        File part = new File(target.getAbsolutePath() + ".part");
        part.delete();
        String current = source;
        MessageDigest digest = MessageDigest.getInstance(algorithm);
        long total = 0;
        int redirects = 0;
        try {
            while (true) {
                URI uri = URI.create(current);
                if (!"https".equalsIgnoreCase(uri.getScheme()) || !allowedHost(uri.getHost())) {
                    throw new IOException("Загрузка отклонена: недоверенный HTTPS-адрес.");
                }
                HttpURLConnection connection = (HttpURLConnection) new URL(current).openConnection();
                connection.setConnectTimeout(20000);
                connection.setReadTimeout(90000);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty("User-Agent", "Lampac-HAKU-Android");
                try {
                    int code = connection.getResponseCode();
                    if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                        if (++redirects > 5) throw new IOException("Слишком много перенаправлений при загрузке.");
                        String location = connection.getHeaderField("Location");
                        if (location == null) throw new IOException("Отсутствует адрес перенаправления.");
                        current = uri.resolve(location).toString();
                        continue;
                    }
                    if (code != 200) throw new IOException("Сервер загрузки вернул HTTP " + code);
                    long declared = connection.getHeaderFieldLong("Content-Length", -1);
                    if (declared > maxBytes) throw new IOException("Архив превышает допустимый размер.");
                    try (InputStream in = new BufferedInputStream(connection.getInputStream());
                         FileOutputStream out = new FileOutputStream(part)) {
                        byte[] buf = new byte[64 * 1024];
                        int n;
                        while ((n = in.read(buf)) >= 0) {
                            if (n == 0) continue;
                            if (stopping.get()) throw new IOException("Загрузка остановлена пользователем.");
                            total += n;
                            if (total > maxBytes) throw new IOException("Архив превышает допустимый размер.");
                            digest.update(buf, 0, n);
                            out.write(buf, 0, n);
                        }
                        out.getFD().sync();
                    }
                    break;
                } finally {
                    connection.disconnect();
                }
            }
            String actual = hex(digest.digest());
            if (!actual.equalsIgnoreCase(expected)) throw new IOException("Контрольная сумма загруженного файла не совпадает.");
            if (target.exists() && !target.delete()) throw new IOException("Не удалось заменить предыдущий архив.");
            if (!part.renameTo(target)) throw new IOException("Не удалось сохранить загруженный архив.");
            return target;
        } catch (Exception error) {
            part.delete();
            throw error;
        }
    }

    private boolean allowedHost(String host) {
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("api.github.com") || h.equals("github.com") || h.equals("release-assets.githubusercontent.com")
                || h.equals("objects.githubusercontent.com") || h.equals("builds.dotnet.microsoft.com");
    }

    private long zipExpandedSize(File archive) throws IOException {
        long total = 0;
        int count = 0;
        try (ZipFile zip = new ZipFile(archive)) {
            java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
            boolean core = false;
            boolean shared = false;
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (++count > 120000) throw new IOException("Слишком много файлов в архиве Lampac.");
                String name = entry.getName();
                if (name.startsWith("/") || name.indexOf((char) 92) >= 0 || name.indexOf((char) 0) >= 0) throw new IOException("Архив Lampac содержит недопустимый путь.");
                for (String segment : name.split("/")) if (segment.equals("..") || segment.equals(".")) throw new IOException("Архив Lampac содержит traversal-путь.");
                if (name.endsWith("/Core.dll") || name.equals("Core.dll")) core = true;
                if (name.endsWith("/Shared.dll") || name.equals("Shared.dll")) shared = true;
                if (!entry.isDirectory()) {
                    if (entry.getSize() < 0 || entry.getSize() > 512L * 1024L * 1024L) throw new IOException("Недопустимый размер файла в архиве Lampac.");
                    total += entry.getSize();
                    if (total > 10L * 1024L * 1024L * 1024L) throw new IOException("Архив Lampac слишком велик после распаковки.");
                }
            }
            if (!core || !shared) throw new IOException("В архиве Lampac отсутствуют Core.dll или Shared.dll.");
        }
        return total;
    }

    private void copyFile(File source, File target) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("Не удалось подготовить временный каталог.");
        try (InputStream in = new BufferedInputStream(new FileInputStream(source));
             BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = in.read(buffer)) >= 0) if (count > 0) out.write(buffer, 0, count);
            out.flush();
        }
    }

    private boolean containsCoreDll(File directory) {
        File[] files = directory.listFiles();
        if (files == null) return false;
        for (File file : files) {
            if (file.isFile() && "Core.dll".equals(file.getName())) return true;
            if (file.isDirectory() && containsCoreDll(file)) return true;
        }
        return false;
    }

    private boolean probeLocalServer() {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL("http://127.0.0.1:9118/version?type=hash").openConnection();
            connection.setConnectTimeout(800);
            connection.setReadTimeout(1000);
            connection.setRequestMethod("GET");
            int code = connection.getResponseCode();
            return code >= 200 && code < 300;
        } catch (Exception ignored) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void stopServer() {
        stopping.set(true);
        ProotLauncher.Session session = serverSession;
        if (session != null) {
            try { session.write(new byte[]{3}); } catch (Exception ignored) { }
            try { session.close(); } catch (Exception ignored) { }
            // The start worker owns clearing serverSession in its finally block.
        }
        publish("Lampac остановлен");
        worker.shutdownNow();
        releaseCpuWakeLock();
        stopForeground(true);
        stopSelf();
    }

    private void publish(String message) {
        String safe = safe(message);
        getSharedPreferences("lampac_haku", MODE_PRIVATE).edit().putString("runtime_status", safe).apply();
        updateNotification(safe);
    }

    private final Object logLock = new Object();
    private static final long MAX_SERVER_LOG_BYTES = 1024L * 1024L;

    private void appendServerLog(String chunk) {
        if (chunk == null || chunk.isEmpty()) return;
        String cleaned = redactLogSecrets(chunk).replaceAll("\\u001B\\[[0-?]*[ -/]*[@-~]", "");
        byte[] bytes = cleaned.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        synchronized (logLock) {
            try {
                File log = new File(getFilesDir(), "lampac.log");
                if (log.exists() && log.length() + bytes.length > MAX_SERVER_LOG_BYTES) {
                    File backup = new File(getFilesDir(), "lampac.log.1");
                    if (backup.exists()) backup.delete();
                    if (!log.renameTo(backup)) log.delete();
                }
                try (FileOutputStream output = new FileOutputStream(log, true)) {
                    output.write(bytes);
                    output.flush();
                }
            } catch (IOException error) {
                Log.w(TAG, "Unable to write Lampac server log", error);
            }
        }
    }

    private String redactLogSecrets(String value) {
        String result = value.replaceAll("(?i)([?&](?:token(?:_[a-z0-9]+)?|uid|api[_-]?key|password|passwd|secret|cookie|authorization)=)[^&#\\s]+", "$1[СКРЫТО]");
        result = result.replaceAll("(?im)^((?:authorization|cookie|set-cookie|x-api-key)\\s*[:=]\\s*).+$", "$1[СКРЫТО]");
        result = result.replaceAll("(?i)(\"(?:token(?:_[a-z0-9]+)?|uid|api[_-]?key|password|passwd|secret|cookie|authorization)\"\\s*:\\s*\")[^\"]*", "$1[СКРЫТО]");
        return result;
    }

    private String safe(String value) {
        if (value == null || value.trim().isEmpty()) return "Неизвестная ошибка";
        return redactLogSecrets(sanitize(value)).replaceAll("(?i)(api[_-]?key|token(?:_[a-z0-9]+)?|uid|password|passwd|secret|cookie|authorization)\\s*[:=]\\s*[^\\s,;]+", "$1=[скрыто]").trim();
    }

    private String sanitize(String value) {
        return value.replaceAll("\\u001B\\[[0-?]*[ -/]*[@-~]", "").replaceAll("[\\r\\n\\t]+", " ").trim();
    }

    private String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return out.toString();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "Встроенный Lampac", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Состояние локального медиасервера");
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
    }

    private Notification notification(String message) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        return builder.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Lampac • HAKU")
                .setContentText(message)
                .setContentIntent(pending)
                .setOngoing(true)
                .build();
    }

    private void updateNotification(String message) {
        try { getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification(message)); }
        catch (Exception ignored) { }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        stopping.set(true);
        ProotLauncher.Session session = serverSession;
        if (session != null) session.close();
        worker.shutdownNow();
        releaseCpuWakeLock();
        super.onDestroy();
    }
}
