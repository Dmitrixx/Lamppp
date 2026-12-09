package dev.haku.lampac;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/** Reads and safely edits Lampac's real init.conf and installed module manifests. */
final class LampacConfigStore {
    static final class Entry {
        final String name, category;
        final boolean enabled, source;
        Entry(String n, String c, boolean e, boolean s) { name=n; category=c; enabled=e; source=s; }
    }
    private final File initFile;
    private final File modulesDir;
    private final File torrentSettingsFile;
    private final File torrentSettingsTemplate;

    LampacConfigStore(Context context) throws IOException {
        ProjectorProotHost host = new ProjectorProotHost(context);
        File lampac = new File(host.rootfsDir, "opt/lampac");
        File core = find(lampac, "Core.dll");
        if (core == null) throw new IOException("Lampac не установлен.");
        File lampacRoot = core.getParentFile();
        initFile = new File(lampacRoot, "init.conf");
        File moduleRoot = new File(lampacRoot, "module");
        if (!moduleRoot.isDirectory()) moduleRoot = new File(lampacRoot, "Modules");
        if (!moduleRoot.isDirectory()) moduleRoot = findDirectory(lampacRoot, "module");
        if (moduleRoot == null || !moduleRoot.isDirectory()) moduleRoot = findDirectory(lampacRoot, "Modules");
        if (moduleRoot == null || !moduleRoot.isDirectory()) throw new IOException("Не найдена папка модулей Lampac.");
        modulesDir = moduleRoot;
        torrentSettingsFile = new File(new File(new File(lampacRoot, "data"), "ts"), "settings.json");
        File torrentModule = findModuleDirectory(modulesDir, "TorrServer", 0);
        torrentSettingsTemplate = torrentModule == null ? null : new File(torrentModule, "settings.json");
    }

    JSONObject read() throws IOException, JSONException {
        if (!initFile.isFile()) return new JSONObject();
        byte[] bytes = readBytes(initFile);
        String value = new String(bytes, StandardCharsets.UTF_8);
        if (value.startsWith("\uFEFF")) value = value.substring(1);
        return new JSONObject(value);
    }

    List<Entry> list(boolean sources) throws IOException, JSONException {
        JSONObject config = read();
        List<Entry> result = new ArrayList<>();
        collect(modulesDir, config, sources, result, 0);
        Collections.sort(result, Comparator.comparing((Entry e) -> e.category).thenComparing(e -> e.name));
        return result;
    }

    private void collect(File dir, JSONObject config, boolean sources, List<Entry> out, int depth) throws IOException, JSONException {
        if (depth > 5) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (!child.isDirectory()) continue;
            File manifest = new File(child, "manifest.json");
            if (manifest.isFile()) {
                JSONObject meta = new JSONObject(new String(readBytes(manifest), StandardCharsets.UTF_8));
                String name = child.getName();
                String category = dir.getName();
                boolean isSource = category.startsWith("Online");
                if (isSource == sources) {
                    boolean defaultEnabled = meta.optBoolean("enable", true);
                    boolean enabled;
                    if (sources) {
                        JSONObject module = config.optJSONObject(name);
                        enabled = module == null ? defaultEnabled : module.optBoolean("enable", defaultEnabled);
                    } else {
                        enabled = !isSkipped(config, name);
                    }
                    out.add(new Entry(name, category, enabled, isSource));
                }
            } else {
                collect(child, config, sources, out, depth + 1);
            }
        }
    }

    private boolean isSkipped(JSONObject config, String name) {
        JSONObject base = config.optJSONObject("BaseModule");
        JSONArray skip = base == null ? null : base.optJSONArray("SkipModules");
        if (skip == null) return false;
        for (int i=0;i<skip.length();i++) {
            String pattern=skip.optString(i, "");
            try { if (Pattern.matches(pattern, name)) return true; } catch (Exception ignored) {}
        }
        return false;
    }

    void setEnabled(String name, boolean source, boolean enabled) throws IOException, JSONException {
        JSONObject root = read();
        if (source) {
            JSONObject module = root.optJSONObject(name);
            if (module == null) module = new JSONObject();
            module.put("enable", enabled);
            root.put(name, module);
        } else {
            JSONObject base = root.optJSONObject("BaseModule");
            if (base == null) base = new JSONObject();
            JSONArray skip = base.optJSONArray("SkipModules");
            if (skip == null) skip = new JSONArray();
            JSONArray next = new JSONArray();
            String exact = "^" + name + "$";
            boolean found = false;
            for (int i=0;i<skip.length();i++) {
                String item=skip.optString(i, "");
                boolean exactMatch = item.equals(name) || item.equals(exact);
                if (exactMatch) { found = true; if (!enabled) next.put(item); }
                else next.put(item);
            }
            if (!enabled && !found) next.put(exact);
            base.put("SkipModules", next);
            root.put("BaseModule", base);
        }
        if (!source && "TorrServer".equals(name)) {
            JSONObject lampa = root.optJSONObject("LampaWeb");
            if (lampa == null) lampa = new JSONObject();
            JSONObject plugins = lampa.optJSONObject("initPlugins");
            if (plugins == null) plugins = new JSONObject();
            plugins.put("torrserver", enabled);
            lampa.put("initPlugins", plugins);
            root.put("LampaWeb", lampa);
        }
        write(root);
    }


    boolean hasModule(String name) {
        return findModuleDirectory(modulesDir, name, 0) != null;
    }

    boolean isModuleEnabled(String name) throws IOException, JSONException {
        for (Entry entry : list(false)) if (entry.name.equals(name)) return entry.enabled;
        return false;
    }

    String readRootPassword() throws IOException {
        File passwordFile = new File(initFile.getParentFile(), "passwd");
        if (!passwordFile.isFile() || passwordFile.length() < 8 || passwordFile.length() > 4096)
            throw new IOException("Файл пароля Lampac не найден или имеет неверный размер.");
        byte[] bytes = readBytes(passwordFile);
        String value = new String(bytes, StandardCharsets.UTF_8).replaceAll("[\\r\\n\\t ]+", "").trim();
        if (value.length() < 8) throw new IOException("Пароль Lampac пуст или повреждён.");
        return value;
    }

    JSONObject getModuleConfig(String name) throws IOException, JSONException {
        JSONObject value = read().optJSONObject(name);
        return value == null ? new JSONObject() : new JSONObject(value.toString());
    }

    JSONObject getModuleTemplate(String name) throws IOException, JSONException {
        File directory = findModuleDirectory(modulesDir, name, 0);
        if (directory == null) return new JSONObject();
        File example = new File(directory, "init.merge.example.json");
        if (!example.isFile()) return new JSONObject();
        JSONObject root = new JSONObject(new String(readBytes(example), StandardCharsets.UTF_8));
        JSONObject module = root.optJSONObject(name);
        return module == null ? new JSONObject() : module;
    }

    void saveModuleConfig(String name, JSONObject module) throws IOException, JSONException {
        if (name == null || !name.matches("[A-Za-z0-9_.-]{1,80}"))
            throw new IllegalArgumentException("Недопустимое имя модуля.");
        JSONObject root = read();
        root.put(name, module);
        write(root);
    }

    private static File findModuleDirectory(File dir, String name, int depth) {
        if (dir == null || depth > 7) return null;
        File[] files = dir.listFiles();
        if (files == null) return null;
        for (File file : files) {
            if (!file.isDirectory()) continue;
            if (name.equals(file.getName()) && new File(file, "manifest.json").isFile()) return file;
            File found = findModuleDirectory(file, name, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    String getTorrentRelease() throws IOException, JSONException {
        JSONObject module = read().optJSONObject("TorrServer");
        return module == null ? "MatriX.152" : module.optString("releases", "MatriX.152");
    }

    boolean getTorrentCheckFile() throws IOException, JSONException {
        JSONObject module = read().optJSONObject("TorrServer");
        return module == null || module.optBoolean("checkfile", true);
    }

    void saveTorrentModuleSettings(int port, String release, boolean checkFile) throws IOException, JSONException {
        if (port < 1024 || port > 65535)
            throw new IllegalArgumentException("Допустим порт от 1024 до 65535.");
        if (release == null || !("latest".equalsIgnoreCase(release)
                || release.matches("(?i)^MatriX\\.[0-9]+(\\.[0-9]+){0,2}$")))
            throw new IllegalArgumentException("Версия должна быть latest или тегом MatriX.x.");
        if (!"latest".equalsIgnoreCase(release)) {
            String[] parts = release.substring(release.indexOf('.') + 1).split("\\.");
            int major = Integer.parseInt(parts[0]);
            int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            if (major < 141 || (major == 141 && minor < 10))
                throw new IllegalArgumentException("Для Android ARM32 требуется MatriX.141.10 или новее.");
        }
        JSONObject root = read();
        JSONObject module = root.optJSONObject("TorrServer");
        if (module == null) module = new JSONObject();
        module.put("tsport", port);
        module.put("releases", "latest".equalsIgnoreCase(release) ? "latest" : release);
        module.put("checkfile", checkFile);
        root.put("TorrServer", module);
        write(root);
    }

    JSONObject getTorrentEngineSettings() throws IOException, JSONException {
        File source = torrentSettingsFile.isFile() ? torrentSettingsFile : torrentSettingsTemplate;
        if (source == null || !source.isFile())
            throw new IOException("Не найдены настройки TorrServer. Сначала установите и запустите модуль TorrServer.");
        JSONObject settings = new JSONObject(new String(readBytes(source), StandardCharsets.UTF_8));
        if (settings.optJSONObject("BitTorr") == null)
            throw new IOException("Файл settings.json не содержит секцию BitTorr.");
        return new JSONObject(settings.toString());
    }

    void saveTorrentEngineSettings(JSONObject settings) throws IOException, JSONException {
        if (settings == null || settings.optJSONObject("BitTorr") == null)
            throw new IllegalArgumentException("Не найдена секция BitTorr.");
        File parent = torrentSettingsFile.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs())
            throw new IOException("Не удалось создать каталог данных TorrServer.");
        File backup = new File(parent, "settings.json.android-backup");
        File tmp = new File(parent, "settings.json.android-tmp");
        byte[] data = (settings.toString(2) + "\n").getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
            out.getFD().sync();
        }
        if (torrentSettingsFile.isFile()) copy(torrentSettingsFile, backup);
        if (torrentSettingsFile.exists() && !torrentSettingsFile.delete()) {
            tmp.delete();
            throw new IOException("Не удалось заменить settings.json.");
        }
        if (!tmp.renameTo(torrentSettingsFile)) {
            try {
                copy(tmp, torrentSettingsFile);
                tmp.delete();
            } catch (IOException error) {
                if (backup.isFile()) copy(backup, torrentSettingsFile);
                tmp.delete();
                throw error;
            }
        }
    }

    int getPort(String section, String field, int fallback) throws IOException, JSONException {
        JSONObject obj=read().optJSONObject(section);
        return obj==null?fallback:obj.optInt(field,fallback);
    }

    void setPort(String section, String field, int value) throws IOException, JSONException {
        JSONObject root=read();
        JSONObject obj=root.optJSONObject(section);
        if(obj==null)obj=new JSONObject();
        obj.put(field,value); root.put(section,obj); write(root);
    }

    String readRaw() throws IOException {
        if (!initFile.isFile()) return "{}";
        return new String(readBytes(initFile), StandardCharsets.UTF_8);
    }

    void saveRaw(String json) throws IOException, JSONException {
        JSONObject validated = new JSONObject(json);
        write(validated);
    }

    boolean hasBackup() {
        return new File(initFile.getParentFile(), "init.conf.android-backup").isFile();
    }

    void restoreBackup() throws IOException, JSONException {
        File backup = new File(initFile.getParentFile(), "init.conf.android-backup");
        if (!backup.isFile()) throw new IOException("Резервная копия не найдена.");
        JSONObject validated = new JSONObject(new String(readBytes(backup), StandardCharsets.UTF_8));
        write(validated);
    }

    private void write(JSONObject root) throws IOException, JSONException {
        File parent=initFile.getParentFile();
        if(!parent.isDirectory()&&!parent.mkdirs()) throw new IOException("Не удалось создать каталог конфигурации.");
        File backup=new File(parent,"init.conf.android-backup");
        if(initFile.isFile()) copy(initFile,backup);
        File tmp=new File(parent,"init.conf.android-tmp");
        byte[] data=(root.toString(2)+"\n").getBytes(StandardCharsets.UTF_8);
        try(FileOutputStream out=new FileOutputStream(tmp)){out.write(data);out.getFD().sync();}
        if(initFile.exists()&&!initFile.delete()) throw new IOException("Не удалось заменить init.conf.");
        if(!tmp.renameTo(initFile)) {
            copy(tmp,initFile); tmp.delete();
        }
    }

    private static File find(File dir,String name) {
        File[] files=dir==null?null:dir.listFiles(); if(files==null)return null;
        for(File f:files){if(f.isFile()&&name.equals(f.getName()))return f;if(f.isDirectory()){File x=find(f,name);if(x!=null)return x;}}
        return null;
    }
    private static File findDirectory(File dir,String name) {
        File[] files=dir==null?null:dir.listFiles(); if(files==null)return null;
        for(File f:files){if(f.isDirectory()&&name.equals(f.getName()))return f;if(f.isDirectory()){File x=findDirectory(f,name);if(x!=null)return x;}}
        return null;
    }
    private static byte[] readBytes(File f) throws IOException {
        try(FileInputStream in=new FileInputStream(f);java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream()){
            byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)out.write(b,0,n);return out.toByteArray();
        }
    }
    private static void copy(File from,File to) throws IOException {
        try(FileInputStream in=new FileInputStream(from);FileOutputStream out=new FileOutputStream(to)){
            byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)out.write(b,0,n);out.getFD().sync();
        }
    }
}
