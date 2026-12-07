package dev.haku.lampac;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.os.Build;
import android.os.Process;
import android.system.Os;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.nio.file.Files;

import id.or.oo.pr.engine.ProotHost;

/** Private app-owned PRoot filesystem layout. Executables stay in nativeLibraryDir (Android W^X). */
final class ProjectorProotHost implements ProotHost {
    static final String DEBIAN_ALIAS = "lampac-debian";
    final File prefixDir;
    final File homeDir;
    final File cacheDir;
    final File rootfsDir;
    final File nativeDir;
    private final Context context;

    ProjectorProotHost(Context context) {
        this.context = context.getApplicationContext();
        prefixDir = new File(this.context.getFilesDir(), "lampac/pr");
        homeDir = new File(this.context.getFilesDir(), "lampac/home");
        cacheDir = new File(this.context.getCacheDir(), "lampac-pr");
        nativeDir = new File(this.context.getApplicationInfo().nativeLibraryDir);
        rootfsDir = new File(prefixDir, "var/lib/pr/containers/" + DEBIAN_ALIAS + "/rootfs");
    }

    @Override public File getPrefixDir() { return prefixDir; }
    @Override public File getHomeDir() { return homeDir; }
    @Override public String getPackageName() { return context.getPackageName(); }
    @Override public File getCacheDir() { return cacheDir; }

    @Override public List<String> getDnsServers() {
        List<String> result = new ArrayList<>();
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network network = cm == null ? null : cm.getActiveNetwork();
            LinkProperties properties = cm == null || network == null ? null : cm.getLinkProperties(network);
            if (properties != null) {
                properties.getDnsServers().forEach(address -> {
                    String host = address.getHostAddress();
                    if (host != null && !host.isEmpty() && !result.contains(host) && result.size() < 3) result.add(host);
                });
            }
        } catch (Exception ignored) { }
        return result;
    }

    boolean isArm32Process() {
        return !Process.is64Bit() && hasAbi("armeabi-v7a");
    }

    boolean isSupported() {
        return (Process.is64Bit() && hasAbi("arm64-v8a")) || isArm32Process();
    }

    private boolean hasAbi(String wanted) {
        for (String abi : Build.SUPPORTED_ABIS) if (wanted.equalsIgnoreCase(abi)) return true;
        return false;
    }

    void prepare() throws IOException {
        if (!isSupported()) throw new IOException("Для встроенного PRoot нужен ARM64 или ARMv7 Android.");
        String[] libs = {"libpr-cli.so", "libproot.so", "libproot-loader.so", "libptyjni.so"};
        for (String name : libs) {
            if (findLibrary(name) == null) {
                ApplicationInfo info = context.getApplicationInfo();
                String secondary = info.secondaryNativeLibraryDir == null ? "(нет)" : info.secondaryNativeLibraryDir;
                throw new IOException("Не найдена нативная библиотека " + name + ". Каталог: "
                        + nativeDir.getAbsolutePath() + "; дополнительный каталог: " + secondary
                        + "; 64-битный процесс: " + Process.is64Bit() + "; ABI устройства: "
                        + java.util.Arrays.toString(Build.SUPPORTED_ABIS)
                        + ". Переустановите актуальный APK для ARMv7.");
            }
        }
        File[] dirs = {
            prefixDir, homeDir, cacheDir, new File(prefixDir, "bin"),
            new File(prefixDir, "tmp"), new File(prefixDir, "etc/pr"),
            new File(prefixDir, "var/lib/pr/installed-rootfs"), new File(prefixDir, "var/lib/pr/dlcache")
        };
        for (File dir : dirs) {
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("Не удалось создать " + dir);
            if (!dir.isDirectory()) throw new IOException("Путь PRoot не является каталогом: " + dir);
        }
        link("libpr-cli.so", "bin/pr-cli");
        link("libproot.so", "bin/proot");
        link("libproot-loader.so", "bin/proot-loader");
    }

    private File findLibrary(String library) {
        File primary = new File(nativeDir, library);
        if (primary.isFile()) return primary;
        String secondaryPath = context.getApplicationInfo().secondaryNativeLibraryDir;
        if (secondaryPath != null) {
            File secondary = new File(secondaryPath, library);
            if (secondary.isFile()) return secondary;
        }
        return null;
    }

    private void link(String library, String relative) throws IOException {
        File target = findLibrary(library);
        if (target == null) throw new IOException("Не найдена библиотека " + library + " в " + nativeDir);
        File link = new File(prefixDir, relative);
        File parent = link.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("Не удалось создать " + parent);
        try {
            if (android.system.Os.readlink(link.getAbsolutePath()).equals(target.getAbsolutePath())) return;
        } catch (Exception ignored) { }
        try { Files.deleteIfExists(link.toPath()); } catch (Exception ignored) { }
        if (link.exists() && !link.delete()) throw new IOException("Не удалось заменить ссылку " + link);
        try { Os.symlink(target.getAbsolutePath(), link.getAbsolutePath()); }
        catch (Exception error) { throw new IOException("Не удалось создать ссылку на " + library, error); }
    }
}
