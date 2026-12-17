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
    public static final String ACTION_FORCE_UPDATE = "dev.haku.lampac.FORCE_UPDATE";
    private static final String TAG = "LampacHAKU";
    private static final String CHANNEL = "lampac-runtime";
    private static final int NOTIFICATION_ID = 9118;
    private static final String LAMPAC_VERSION = LampacSecurityPolicy.APPROVED_LAMPAC_VERSION;
    // Older installs may not have persisted lampac_version; 1.93.1 was the prior bundled baseline.
    private static final String LEGACY_LAMPAC_VERSION_WITHOUT_PREF = "1.93.1";
    private static final String LAMPAC_RELEASE_API = "https://api.github.com/repos/lampac-nextgen/lampac/releases/latest";
    private static final String LAMPAC_SHA256 = LampacSecurityPolicy.APPROVED_LAMPAC_SHA256;
    private static final String LAMPAC_URL = LampacSecurityPolicy.APPROVED_LAMPAC_URL;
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
                if (ACTION_INSTALL_START.equals(action)) installAndStart(false);
                else if (ACTION_FORCE_UPDATE.equals(action)) installAndStart(true);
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

    private void installAndStart(boolean forceUpdate) throws Exception {
        ProjectorProotHost host = new ProjectorProotHost(this);
        publish("Проверяем нативный PRoot и готовим каталоги…");
        host.prepare();
        ProotLauncher launcher = new ProotLauncher(host);
        boolean arm32 = host.isArm32Process();
        File rootfs = host.rootfsDir;
        if (new File(rootfs, "opt/dotnet/dotnet").isFile() && containsCoreDll(new File(rootfs, "opt/lampac"))) {
            publish("Найден установленный Lampac. Запускаем без повторной загрузки…");
            tryUpdateLampac(host, launcher, forceUpdate);
            installTorrServerPatch(host, launcher);
            installJacRedMonitorPatch(host, launcher);
            installLampaWebPatch(host, launcher);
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
        String icu = arm32 ? "libicu76" : "libicu78";
        String packages = "set -e; apt-get update; apt-get install -y --no-install-recommends opensysusers; "
                + "dpkg --root=/ --configure -a; apt-get install -y --no-install-recommends ca-certificates curl fontconfig "
                + icu + " zlib1g tar nodejs unzip libgcc-s1 libstdc++6; apt-get clean; rm -rf /var/lib/apt/lists/*";
        int apt = runAsRoot(launcher, packages);
        if (apt != 0) throw new IOException("Установка системных пакетов Debian завершилась с кодом " + apt);

        String dotnetUrl = arm32 ? DOTNET_ARM32_URL : DOTNET_ARM64_URL;
        String dotnetHash = arm32 ? DOTNET_ARM32_SHA512 : DOTNET_ARM64_SHA512;
        String dotnetName = "aspnetcore-runtime-" + DOTNET_VERSION + (arm32 ? "-linux-arm.tar.gz" : "-linux-arm64.tar.gz");
        publish("Загружаем .NET " + DOTNET_VERSION + "…");
        File dotnet = downloadVerified(dotnetUrl, new File(host.cacheDir, dotnetName), "SHA-512", dotnetHash, MAX_DOTNET_TAR);
        File guestTmp = new File(host.rootfsDir, "tmp");
        if (!guestTmp.isDirectory() && !guestTmp.mkdirs()) throw new IOException("Не удалось подготовить /tmp Debian.");
        File guestDotnet = new File(guestTmp, dotnetName);
        publish("Передаём архив .NET в Debian…");
        copyFile(dotnet, guestDotnet);
        publish("Устанавливаем .NET в Debian…");
        int dotnetCode;
        try {
            dotnetCode = runAsRoot(launcher, "set -e; test -s /tmp/" + dotnetName + "; mkdir -p /opt/dotnet; tar -xzf /tmp/" + dotnetName + " -C /opt/dotnet; test -x /opt/dotnet/dotnet; rm -f /tmp/" + dotnetName);
        } finally { dotnet.delete(); guestDotnet.delete(); }
        if (dotnetCode != 0) throw new IOException("Установка .NET завершилась с кодом " + dotnetCode);

        publish("Загружаем Lampac NextGen " + LAMPAC_VERSION + " (архив около 480 МБ)…");
        File lampac = downloadVerified(LAMPAC_URL, new File(host.cacheDir, "lampac-nextgen.zip"),
                "SHA-256", LAMPAC_SHA256, MAX_LAMPAC_ZIP);
        long expanded = zipExpandedSize(lampac);
        long free = new StatFs(rootfs.getAbsolutePath()).getAvailableBytes();
        if (free < expanded + lampac.length() + 128L * 1024L * 1024L) {
            lampac.delete();
            throw new IOException("Недостаточно места в хранилище проектора для распаковки Lampac.");
        }
        File guestLampac = new File(guestTmp, "lampac-nextgen.zip");
        publish("Передаём архив Lampac в Debian…");
        copyFile(lampac, guestLampac);
        publish("Распаковываем Lampac и создаём конфигурацию локального сервера…");
        String install = "set -e; test -s /tmp/lampac-nextgen.zip; rm -rf /opt/lampac; mkdir -p /opt/lampac; unzip -q /tmp/lampac-nextgen.zip -d /opt/lampac; "
                + "core=$(find /opt/lampac -type f -name Core.dll -print -quit); test -n \"$core\"; "
                + "server_dir=$(dirname \"$core\"); test -f \"$server_dir/Shared.dll\"; "
                + "printf '%s\\n' '{\"listen\":{\"version\":true,\"ip\":\"127.0.0.1\",\"port\":9118,\"scheme\":\"http\",\"localhost\":\"127.0.0.1\"},\"chromium\":{\"enable\":false},\"gst\":{\"enable\":false},\"TorrServer\":{\"releases\":\"MatriX.152\",\"rdb\":false,\"tsport\":9085}}' > \"$server_dir/init.conf\"; "
                + "rm -f /tmp/lampac-nextgen.zip; test -x /opt/dotnet/dotnet";
        int installCode;
        try { installCode = runAsRoot(launcher, install); }
        finally { lampac.delete(); guestLampac.delete(); }
        if (installCode != 0) throw new IOException("Распаковка Lampac завершилась с кодом " + installCode);
        getSharedPreferences("lampac_haku", MODE_PRIVATE).edit()
                .putString("lampac_version", LAMPAC_VERSION).apply();
        installTorrServerPatch(host, launcher);
        installJacRedMonitorPatch(host, launcher);
        installLampaWebPatch(host, launcher);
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
        installTorrServerPatch(host, launcher);
        installJacRedMonitorPatch(host, launcher);
        installLampaWebPatch(host, launcher);
        applyTorrServer4kProfile(host);
        startServer(launcher);
    }

    private void tryUpdateLampac(ProjectorProotHost host, ProotLauncher launcher, boolean force) {
        if (!force && !getSharedPreferences("lampac_haku", MODE_PRIVATE).getBoolean("auto_update", false)) return;
        try { updateLampacIfNeeded(host, launcher, force); }
        catch (Exception error) {
            Log.w(TAG, "Lampac update failed; keeping installed version", error);
            publish("Обновление не удалось; запускаем установленный Lampac: " + safe(error.getMessage()));
        }
    }

    private void updateLampacIfNeeded(ProjectorProotHost host, ProotLauncher launcher, boolean force) throws Exception {
        long now = System.currentTimeMillis();
        long last = getSharedPreferences("lampac_haku", MODE_PRIVATE).getLong("lampac_update_check", 0L);
        if (!force && now - last < UPDATE_CHECK_INTERVAL) return;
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
        String latest = release.optString("tag_name", "").replaceFirst("^[vV]", "");
        String installed = getSharedPreferences("lampac_haku", MODE_PRIVATE).getString("lampac_version", LEGACY_LAMPAC_VERSION_WITHOUT_PREF);
        if (!latest.matches("^[0-9]+(\\.[0-9]+){1,3}$")) { publish("Не удалось распознать версию Lampac; оставлена текущая версия."); return; }
        getSharedPreferences("lampac_haku", MODE_PRIVATE).edit().putLong("lampac_update_check", now).apply();
        if (compareVersions(latest, installed) <= 0) {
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
        if (!LampacSecurityPolicy.isApprovedLampacRelease(latest, url, digest)) {
            publish("Релиз Lampac " + latest + " не входит в список проверенных версий; оставлена текущая версия.");
            Log.w(TAG, "Lampac release rejected by the pinned version, URL and SHA-256 policy");
            return;
        }
        File archive = new File(host.cacheDir, "lampac-update-" + latest + ".zip");
        publish("Загружаем проверенный Lampac " + latest + "…");
        File downloaded = downloadVerified(LAMPAC_URL, archive, "SHA-256", LAMPAC_SHA256, MAX_LAMPAC_ZIP);
        File guestTmp = new File(host.rootfsDir, "tmp");
        if (!guestTmp.isDirectory() && !guestTmp.mkdirs()) { downloaded.delete(); throw new IOException("Не удалось подготовить /tmp Debian."); }
        long expanded = zipExpandedSize(downloaded);
        long free = new StatFs(host.rootfsDir.getAbsolutePath()).getAvailableBytes();
        if (free < expanded + downloaded.length() + 128L * 1024L * 1024L) { downloaded.delete(); throw new IOException("Недостаточно места для архива и распаковки обновления Lampac."); }
        File guestArchive = new File(guestTmp, downloaded.getName());
        copyFile(downloaded, guestArchive);
        File currentCore = findFile(new File(host.rootfsDir, "opt/lampac"), "Core.dll");
        File currentConfig = currentCore == null ? null : new File(currentCore.getParentFile(), "init.conf");
        File savedConfig = new File(host.cacheDir, "lampac-init-preserved.conf");
        boolean hadConfig = currentConfig != null && currentConfig.isFile();
        if (hadConfig) copyFile(currentConfig, savedConfig);
        File guestConfig = new File(guestTmp, "lampac-init-preserved.conf");
        if (hadConfig) copyFile(savedConfig, guestConfig);
        publish("Устанавливаем Lampac " + latest + " (настройки сохраняются)…");
        String command = "set -e; test -s /tmp/" + downloaded.getName() + "; mkdir -p /opt/lampac; unzip -oq /tmp/" + downloaded.getName() + " -d /opt/lampac; "
                + "core=$(find /opt/lampac -type f -name Core.dll -print -quit); test -n \"$core\"; "
                + "dir=${core%/*}; test -f \"$dir/Shared.dll\"; "
                + (hadConfig ? "cp /tmp/lampac-init-preserved.conf \"$dir/init.conf\"; " : "")
                + "rm -f /tmp/" + downloaded.getName() + " /tmp/lampac-init-preserved.conf";
        int code;
        try { code = runAsRoot(launcher, command); } finally { downloaded.delete(); savedConfig.delete(); guestArchive.delete(); guestConfig.delete(); }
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

    private void installTorrServerPatch(ProjectorProotHost host, ProotLauncher launcher) throws Exception {
        File staged = new File(host.cacheDir, "torrserver-ModInit.cs");
        File guestStaged = new File(host.rootfsDir, "tmp/torrserver-ModInit.cs");
        try (InputStream input = getAssets().open("lampac-patches/TorrServer/ModInit.cs");
             FileOutputStream output = new FileOutputStream(staged)) {
            byte[] buffer = new byte[16 * 1024];
            int count;
            while ((count = input.read(buffer)) >= 0) if (count > 0) output.write(buffer, 0, count);
            output.getFD().sync();
        }
        File guestTmp = guestStaged.getParentFile();
        if (guestTmp != null && !guestTmp.isDirectory() && !guestTmp.mkdirs()) {
            staged.delete();
            throw new IOException("Не удалось подготовить Debian /tmp для Android-патча TorrServer.");
        }
        copyFile(staged, guestStaged);
        String command = "set -e; test -s /tmp/torrserver-ModInit.cs; core=$(find /opt/lampac -type f -name Core.dll -print -quit); "
                + "test -n \"$core\"; server_dir=$(dirname \"$core\"); "
                + "if [ -d \"$server_dir/Modules/TorrServer\" ]; then module_dir=\"$server_dir/Modules/TorrServer\"; "
                + "elif [ -d \"$server_dir/module/TorrServer\" ]; then module_dir=\"$server_dir/module/TorrServer\"; "
                + "else mkdir -p \"$server_dir/module/TorrServer\"; module_dir=\"$server_dir/module/TorrServer\"; fi; "
                + "cp /tmp/torrserver-ModInit.cs \"$module_dir/ModInit.cs\"; "
                + "rm -f /tmp/torrserver-ModInit.cs; test -s \"$module_dir/ModInit.cs\"";
        int code;
        try { code = runAsRoot(launcher, command); }
        finally {
            staged.delete();
            guestStaged.delete();
        }
        if (code != 0) throw new IOException("Не удалось применить Android ARM32-патч TorrServer (код " + code + ").");
        publish("Подготовлен выбор совместимой сборки TorrServer по архитектуре .NET-процесса.");
    }


    private void installJacRedMonitorPatch(ProjectorProotHost host, ProotLauncher launcher) throws Exception {
        File stagedMod = new File(host.cacheDir, "jacred-ModInit.cs");
        File stagedApi = new File(host.cacheDir, "jacred-ApiController.cs");
        File guestMod = new File(host.rootfsDir, "tmp/jacred-ModInit.cs");
        File guestApi = new File(host.rootfsDir, "tmp/jacred-ApiController.cs");
        try {
            copyAsset("lampac-patches/JacRed/ModInit.cs", stagedMod);
            copyAsset("lampac-patches/JacRed/ApiController.cs", stagedApi);
            File guestTmp = guestMod.getParentFile();
            if (guestTmp != null && !guestTmp.isDirectory() && !guestTmp.mkdirs())
                throw new IOException("Не удалось подготовить Debian /tmp для JacRed.");
            copyFile(stagedMod, guestMod);
            copyFile(stagedApi, guestApi);

            String command = "set -e; test -s /tmp/jacred-ModInit.cs; test -s /tmp/jacred-ApiController.cs; "
                    + "core=$(find /opt/lampac -type f -name Core.dll -print -quit); test -n \"$core\"; "
                    + "server_dir=$(dirname \"$core\"); "
                    + "if [ -d \"$server_dir/Modules/JacRed\" ]; then module_dir=\"$server_dir/Modules/JacRed\"; "
                    + "elif [ -d \"$server_dir/module/JacRed\" ]; then module_dir=\"$server_dir/module/JacRed\"; "
                    + "else echo 'JacRed module directory not found' >&2; exit 12; fi; "
                    + "test -s \"$module_dir/ModInit.cs\"; test -s \"$module_dir/ApiController.cs\"; "
                    + "[ -e \"$module_dir/ModInit.cs.android-upstream\" ] || cp \"$module_dir/ModInit.cs\" \"$module_dir/ModInit.cs.android-upstream\"; "
                    + "[ -e \"$module_dir/ApiController.cs.android-upstream\" ] || cp \"$module_dir/ApiController.cs\" \"$module_dir/ApiController.cs.android-upstream\"; "
                    + "cp /tmp/jacred-ModInit.cs \"$module_dir/ModInit.cs\"; "
                    + "cp /tmp/jacred-ApiController.cs \"$module_dir/ApiController.cs\"; "
                    + "rm -f /tmp/jacred-ModInit.cs /tmp/jacred-ApiController.cs; "
                    + "test -s \"$module_dir/ModInit.cs\"; test -s \"$module_dir/ApiController.cs\"";
            int code = runAsRoot(launcher, command);
            if (code != 0) throw new IOException("Не удалось применить оптимизированный мониторинг JacRed (код " + code + ").");
        } finally {
            stagedMod.delete(); stagedApi.delete(); guestMod.delete(); guestApi.delete();
        }
        publish("Мониторинг JacRed настроен: 30 минут, таймаут 5 секунд, максимум 2 проверки одновременно.");
    }

    private void installLampaWebPatch(ProjectorProotHost host, ProotLauncher launcher) throws Exception {
        File staged = new File(host.cacheDir, "lampaweb-ApiController.cs");
        File guestStaged = new File(host.rootfsDir, "tmp/lampaweb-ApiController.cs");
        try {
            copyAsset("lampac-patches/LampaWeb/ApiController.cs", staged);
            File guestTmp = guestStaged.getParentFile();
            if (guestTmp != null && !guestTmp.isDirectory() && !guestTmp.mkdirs())
                throw new IOException("Не удалось подготовить Debian /tmp для LampaWeb.");
            copyFile(staged, guestStaged);

            String command = "set -e; test -s /tmp/lampaweb-ApiController.cs; "
                    + "core=$(find /opt/lampac -type f -name Core.dll -print -quit); test -n \"$core\"; "
                    + "server_dir=$(dirname \"$core\"); "
                    + "if [ -d \"$server_dir/Modules/LampaWeb/Controllers\" ]; then module_dir=\"$server_dir/Modules/LampaWeb/Controllers\"; "
                    + "elif [ -d \"$server_dir/module/LampaWeb/Controllers\" ]; then module_dir=\"$server_dir/module/LampaWeb/Controllers\"; "
                    + "else echo 'LampaWeb controller directory not found' >&2; exit 12; fi; "
                    + "test -s \"$module_dir/ApiController.cs\"; "
                    + "[ -e \"$module_dir/ApiController.cs.android-upstream\" ] || cp \"$module_dir/ApiController.cs\" \"$module_dir/ApiController.cs.android-upstream\"; "
                    + "cp /tmp/lampaweb-ApiController.cs \"$module_dir/ApiController.cs\"; "
                    + "rm -f /tmp/lampaweb-ApiController.cs; "
                    + "grep -Fq 'embedded Android WebView' \"$module_dir/ApiController.cs\"; "
                    + "test -s \"$module_dir/ApiController.cs\"";
            int code = runAsRoot(launcher, command);
            if (code != 0) throw new IOException("Не удалось применить встроенную Lampa/TorrServer совместимость (код " + code + ").");
        } finally {
            staged.delete();
            guestStaged.delete();
        }
        publish("Встроенная Lampa настроена для торрент-воспроизведения в Android WebView.");
    }

    private void copyAsset(String assetPath, File target) throws IOException {
        try (InputStream input = getAssets().open(assetPath);
             FileOutputStream output = new FileOutputStream(target, false)) {
            byte[] buffer = new byte[16 * 1024];
            int count;
            while ((count = input.read(buffer)) >= 0) if (count > 0) output.write(buffer, 0, count);
            output.flush();
            output.getFD().sync();
        }
    }

    /**
     * One-time balanced 4K profile for the projector's 32-bit Android runtime.
     * Only stock Lampac defaults are changed; custom TorrServer settings are preserved.
     */
    private void applyTorrServer4kProfile(ProjectorProotHost host) throws Exception {
        android.content.SharedPreferences prefs = getSharedPreferences("lampac_haku", MODE_PRIVATE);
        boolean applyProfile = !prefs.getBoolean("torr_4k_profile_applied", false);

        File core = findFile(new File(host.rootfsDir, "opt/lampac"), "Core.dll");
        if (core == null) return;
        File serverDir = core.getParentFile();
        File dataDir = new File(serverDir, "data/ts");
        if (!dataDir.isDirectory() && !dataDir.mkdirs()) {
            throw new IOException("Не удалось создать каталог настроек TorrServer.");
        }
        File settings = new File(dataDir, "settings.json");
        File template = new File(serverDir, "module/TorrServer/settings.json");
        if (!template.isFile()) template = new File(serverDir, "Modules/TorrServer/settings.json");
        if (!template.isFile()) {
            Log.w(TAG, "TorrServer settings template was not found; leaving its configuration untouched");
            return;
        }

        JSONObject root;
        try {
            if (!settings.isFile()) copyFile(template, settings);
            root = new JSONObject(new String(java.nio.file.Files.readAllBytes(settings.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception invalidSettings) {
            File backup = new File(dataDir, "settings.json.android-invalid-backup");
            if (settings.isFile() && !backup.isFile()) copyFile(settings, backup);
            copyFile(template, settings);
            root = new JSONObject(new String(java.nio.file.Files.readAllBytes(settings.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8));
            Log.w(TAG, "Invalid TorrServer settings were backed up and restored from the stock template", invalidSettings);
        }

        JSONObject bt = root.optJSONObject("BitTorr");
        if (bt == null) {
            java.util.Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if ("BitTorr".equalsIgnoreCase(key) || "BitTorrent".equalsIgnoreCase(key)) {
                    bt = root.optJSONObject(key);
                    break;
                }
            }
        }
        if (bt == null) {
            File backup = new File(dataDir, "settings.json.android-invalid-backup");
            if (settings.isFile() && !backup.isFile()) copyFile(settings, backup);
            JSONObject defaults = new JSONObject(new String(java.nio.file.Files.readAllBytes(template.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8));
            bt = defaults.optJSONObject("BitTorr");
            if (bt == null) throw new IOException("В штатном шаблоне TorrServer отсутствует секция BitTorr.");
            root.put("BitTorr", new JSONObject(bt.toString()));
            writeTorrentSettingsAtomically(settings, root);
            bt = root.getJSONObject("BitTorr");
            publish("Настройки TorrServer восстановлены из штатного шаблона.");
        } else {
            root.put("BitTorr", bt);
        }

        JSONObject defaults = new JSONObject(new String(java.nio.file.Files.readAllBytes(template.toPath()),
                java.nio.charset.StandardCharsets.UTF_8)).optJSONObject("BitTorr");
        if (defaults != null) {
            java.util.Iterator<String> keys = defaults.keys();
            boolean changed = false;
            while (keys.hasNext()) {
                String key = keys.next();
                if (!bt.has(key)) {
                    bt.put(key, defaults.get(key));
                    changed = true;
                }
            }
            if (changed) {
                root.put("BitTorr", bt);
                writeTorrentSettingsAtomically(settings, root);
            }
        }

        if (!applyProfile) return;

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
        writeTorrentSettingsAtomically(settings, root);
        prefs.edit().putBoolean("torr_4k_profile_applied", true).apply();
        publish("Профиль TorrServer для 4K применён • кэш 128 МБ, предварительная загрузка 50%.");
    }

    private void writeTorrentSettingsAtomically(File settings, JSONObject root) throws IOException {
        File temp = new File(settings.getAbsolutePath() + ".tmp");
        try (FileOutputStream output = new FileOutputStream(temp, false)) {
            output.write((root.toString() + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            output.flush();
            output.getFD().sync();
        }
        if (settings.exists() && !settings.delete()) {
            temp.delete();
            throw new IOException("Не удалось заменить настройки TorrServer.");
        }
        if (!temp.renameTo(settings)) {
            temp.delete();
            throw new IOException("Не удалось атомарно сохранить настройки TorrServer.");
        }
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
        // GStreamer needs libglib-2.0.so.0, which is not installed in the projector rootfs.
        // Exclude the module itself: gst.enable=false does not stop .NET module initialization.
        try {
            LampacConfigStore configStore = new LampacConfigStore(this);
            if (configStore.enforceSecureDefaults()) {
                Log.w(TAG, "Applied safe init.conf migration: loopback-only listener, random TorrServer default password and restored upstream module exclusions.");
            }
            configStore.ensureModuleSkipped("GStreamer");
            Log.i(TAG, "GStreamer module excluded from Lampac startup via init.conf.");
        } catch (Exception error) {
            throw new IOException("Не удалось безопасно отключить несовместимый модуль GStreamer: "
                    + safe(error.getMessage()), error);
        }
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
                        String moduleHealth = inspectModuleHealth();
                        String readyMessage = "Lampac работает • " + moduleHealth;
                        publish(readyMessage);
                        updateNotification(readyMessage);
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

    private String inspectModuleHealth() {
        java.util.LinkedHashSet<String> loaded = new java.util.LinkedHashSet<>();
        String buildError = null;
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL("http://127.0.0.1:9118/version?type=build").openConnection();
            connection.setConnectTimeout(2500);
            connection.setReadTimeout(3500);
            connection.setRequestMethod("GET");
            int status = connection.getResponseCode();
            if (status != 200) {
                buildError = "GET /version?type=build HTTP " + status;
            } else {
                try (InputStream input = connection.getInputStream();
                     java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = input.read(buffer)) >= 0) {
                        if (count == 0) continue;
                        if (output.size() + count > 2 * 1024 * 1024)
                            throw new IOException("Слишком большой ответ /version?type=build");
                        output.write(buffer, 0, count);
                    }
                    JSONObject info = new JSONObject(output.toString("UTF-8"));
                    JSONObject assemblies = info.optJSONObject("assemblies");
                    org.json.JSONArray modules = assemblies == null ? null : assemblies.optJSONArray("modules");
                    if (modules != null) {
                        for (int i = 0; i < modules.length(); i++) {
                            JSONObject item = modules.optJSONObject(i);
                            if (item != null) {
                                String name = item.optString("name", "");
                                if (!name.isEmpty()) loaded.add(name);
                            }
                        }
                    } else {
                        buildError = "Ответ /version?type=build не содержит assemblies.modules";
                    }
                }
            }
        } catch (Exception error) {
            buildError = error.getClass().getSimpleName() + ": " + safe(error.getMessage());
        } finally {
            if (connection != null) connection.disconnect();
        }

        String[] required = {"Online", "LampaWeb"};
        java.util.List<String> missing = new java.util.ArrayList<>();
        for (String name : required) {
            boolean found = false;
            for (String item : loaded) if (name.equalsIgnoreCase(item)) { found = true; break; }
            if (!found) missing.add(name);
        }
        String[] sampleProviders = {"Aladin", "HDVB", "Gencit", "FanCDN"};
        java.util.List<String> providerState = new java.util.ArrayList<>();
        for (String name : sampleProviders) {
            boolean found = false;
            for (String item : loaded) if (name.equalsIgnoreCase(item)) { found = true; break; }
            providerState.add(name + "=" + (found ? "loaded" : "missing"));
        }

        String[] paths = {"/", "/lampainit.js", "/online.js", "/lite/withsearch"};
        java.util.List<String> routeState = new java.util.ArrayList<>();
        boolean route404 = false;
        for (String path : paths) {
            int status = probeRouteStatus(path);
            routeState.add(path + "=" + status);
            if (status == 404) route404 = true;
        }

        String report = "modules=" + loaded.size()
                + "; core=" + (missing.isEmpty() ? "OK" : "missing:" + String.join(",", missing))
                + "; providers=" + String.join(",", providerState)
                + "; routes=" + String.join(",", routeState)
                + (buildError == null ? "" : "; buildInfoError=" + buildError);
        appendServerLog("[ModuleHealth] " + report + System.lineSeparator()
                + "[LoadedModules] " + String.join(",", loaded) + System.lineSeparator());

        if (!missing.isEmpty() || route404 || buildError != null)
            return "ОШИБКА модулей • " + report;
        return report;
    }

    private int probeRouteStatus(String path) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL("http://127.0.0.1:9118" + path).openConnection();
            connection.setConnectTimeout(1800);
            connection.setReadTimeout(2500);
            connection.setRequestMethod("GET");
            return connection.getResponseCode();
        } catch (Exception error) {
            return -1;
        } finally {
            if (connection != null) connection.disconnect();
        }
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
