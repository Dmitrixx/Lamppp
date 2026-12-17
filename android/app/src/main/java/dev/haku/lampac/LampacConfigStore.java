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
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/** Reads and safely edits Lampac's real init.conf and installed module manifests. */
final class LampacConfigStore {
    static final class Entry {
        final String name, category;
        final boolean enabled, source, manifestEnabled, loadAllowed;
        Entry(String n, String c, boolean e, boolean s, boolean m, boolean l) {
            name=n; category=c; enabled=e; source=s; manifestEnabled=m; loadAllowed=l;
        }
    }
    private final File initFile;
    private final File baseConfigFile;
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
        baseConfigFile = new File(lampacRoot, "base.conf");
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

    /**
     * Lampac does not read init.conf in isolation. It loads config/base.conf first
     * and then applies init.conf recursively, replacing arrays. Module visibility
     * must use the same effective BaseModule settings or the Android editor can
     * mistake every module for disabled and overwrite the default LoadModules
     * pattern when enabling a single category.
     */
    JSONObject readEffective() throws IOException, JSONException {
        JSONObject effective = new JSONObject();
        if (baseConfigFile.isFile()) {
            String baseText = new String(readBytes(baseConfigFile), StandardCharsets.UTF_8);
            if (baseText.startsWith("\\uFEFF")) baseText = baseText.substring(1);
            effective = new JSONObject(stripJsonComments(baseText));
        }
        JSONObject init = read();
        mergeObjects(effective, init);
        return effective;
    }

    /**
     * Applies one-time security migrations to generated defaults while preserving
     * explicitly customized settings. Failed atomic replacement leaves init.conf intact.
     */
    boolean enforceSecureDefaults() throws IOException, JSONException {
        JSONObject init = read();
        JSONObject base = new JSONObject();
        if (baseConfigFile.isFile()) {
            String baseText = new String(readBytes(baseConfigFile), StandardCharsets.UTF_8);
            if (baseText.startsWith("\\uFEFF")) baseText = baseText.substring(1);
            base = new JSONObject(stripJsonComments(baseText));
        }
        if (!LampacSecurityPolicy.migrateInstallDefaults(init, base)) return false;
        write(init);
        return true;
    }

    /** Remove JSONC comments without touching comment markers inside quoted URLs or strings. */
    private static String stripJsonComments(String source) {
        StringBuilder out = new StringBuilder(source.length());
        boolean inString = false;
        boolean escaped = false;
        boolean lineComment = false;
        boolean blockComment = false;

        for (int i = 0; i < source.length(); i++) {
            char ch = source.charAt(i);
            char next = i + 1 < source.length() ? source.charAt(i + 1) : (char) 0;

            if (lineComment) {
                if (ch == 10 || ch == 13) {
                    lineComment = false;
                    out.append(ch);
                }
                continue;
            }
            if (blockComment) {
                if (ch == '*' && next == '/') {
                    blockComment = false;
                    i++;
                } else if (ch == 10 || ch == 13) {
                    out.append(ch);
                }
                continue;
            }
            if (inString) {
                out.append(ch);
                if (escaped) escaped = false;
                else if (ch == 92) escaped = true;
                else if (ch == '"') inString = false;
                continue;
            }
            if (ch == '"') {
                inString = true;
                out.append(ch);
            } else if (ch == '/' && next == '/') {
                lineComment = true;
                i++;
            } else if (ch == '/' && next == '*') {
                blockComment = true;
                i++;
            } else {
                out.append(ch);
            }
        }
        return out.toString();
    }

    private static void mergeObjects(JSONObject target, JSONObject override) throws JSONException {
        java.util.Iterator<String> keys = override.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            Object value = override.get(key);
            Object current = target.opt(key);
            if (current instanceof JSONObject && value instanceof JSONObject) {
                mergeObjects((JSONObject) current, (JSONObject) value);
            } else {
                target.put(key, value);
            }
        }
    }

    List<Entry> list(boolean sources) throws IOException, JSONException {
        JSONObject init = read();
        if (normalizeLegacySkipEntries(init)) write(init);
        JSONObject effective = readEffective();
        List<Entry> result = new ArrayList<>();
        collect(modulesDir, effective, sources, result, 0);
        Collections.sort(result, Comparator.comparing((Entry e) -> e.category).thenComparing(e -> e.name));
        return result;
    }

    private boolean normalizeLegacySkipEntries(JSONObject config) throws JSONException {
        JSONObject base = config.optJSONObject("BaseModule");
        JSONArray skip = base == null ? null : base.optJSONArray("SkipModules");
        if (skip == null) return false;
        JSONArray normalized = new JSONArray();
        boolean changed = false;
        for (int i=0;i<skip.length();i++) {
            String item = skip.optString(i, "");
            if (item.matches("^\\^[A-Za-z0-9_.-]+\\$")) {
                item = item.substring(1, item.length()-1);
                changed = true;
            }
            normalized.put(item);
        }
        if (changed) base.put("SkipModules", normalized);
        return changed;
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
                    boolean manifestEnabled = meta.optBoolean("enable", true);
                    boolean loadAllowed = isLoadAllowed(config, name, category);
                    boolean enabled = manifestEnabled && loadAllowed && !isSkipped(config, name, category);
                    out.add(new Entry(name, category, enabled, isSource, manifestEnabled, loadAllowed));
                }
            } else {
                collect(child, config, sources, out, depth + 1);
            }
        }
    }

    private boolean isSkipped(JSONObject config, String name, String category) {
        JSONObject base = config.optJSONObject("BaseModule");
        JSONArray skip = base == null ? null : base.optJSONArray("SkipModules");
        if (skip == null) return false;
        for (int i=0;i<skip.length();i++) {
            String item = skip.optString(i, "");
            if (item.equalsIgnoreCase(name) || item.equalsIgnoreCase(category)) return true;
            // Migrate compatibility with the older Android editor's ^ExactName$ entries.
            if (item.equalsIgnoreCase("^" + name + "$") || item.equalsIgnoreCase("^" + category + "$")) return true;
        }
        return false;
    }

    private boolean isLoadAllowed(JSONObject config, String name, String category) {
        JSONObject base = config.optJSONObject("BaseModule");
        JSONArray load = base == null ? null : base.optJSONArray("LoadModules");
        if (load == null || load.length() == 0) return false;
        for (int i=0;i<load.length();i++) {
            String pattern = load.optString(i, "");
            if (".*".equals(pattern) || pattern.equalsIgnoreCase(name) || pattern.equalsIgnoreCase(category))
                return true;
            // Lampac treats a LoadModules item as regex only when it has one of
            // the same metacharacters checked by Startup.cs.
            if (pattern.indexOf('*') >= 0 || pattern.indexOf('?') >= 0 || pattern.indexOf('[') >= 0) {
                try {
                    if (Pattern.compile(pattern, Pattern.CASE_INSENSITIVE).matcher(name).find()
                            || Pattern.compile(pattern, Pattern.CASE_INSENSITIVE).matcher(category).find())
                        return true;
                } catch (Exception ignored) { }
            }
        }
        return false;
    }

    void setEnabled(String name, boolean source, boolean enabled) throws IOException, JSONException {
        JSONObject root = read();
        normalizeLegacySkipEntries(root);
        JSONObject effective = readEffective();
        Entry target = null;
        for (Entry entry : list(source)) if (entry.name.equals(name)) { target = entry; break; }
        if (target == null) throw new IOException("Элемент не найден: " + name);
        if (enabled && !target.manifestEnabled)
            throw new IOException(name + " отключён в manifest.json. Настройки init.conf не могут включить его.");

        JSONObject effectiveBase = effective.optJSONObject("BaseModule");
        JSONObject base = effectiveBase == null ? new JSONObject()
                : new JSONObject(effectiveBase.toString());
        JSONArray skip = base.optJSONArray("SkipModules");
        if (skip == null) skip = new JSONArray();
        JSONArray next = new JSONArray();
        boolean found = false;
        for (int i=0;i<skip.length();i++) {
            String item = skip.optString(i, "");
            boolean exactMatch = item.equalsIgnoreCase(name) || item.equalsIgnoreCase("^" + name + "$");
            if (exactMatch) {
                found = true;
                if (!enabled) next.put(name);
            } else next.put(item);
        }
        if (!enabled && !found) next.put(name);
        if (enabled && isCategorySkipped(effective, target.category))
            throw new IOException("Категория " + target.category + " отключена целиком. Сначала включите категорию.");
        base.put("SkipModules", next);

        if (enabled && !isLoadAllowed(effective, name, target.category)) {
            JSONArray load = base.optJSONArray("LoadModules");
            if (load == null) load = new JSONArray();
            boolean all = false;
            for (int i=0;i<load.length();i++) if (".*".equals(load.optString(i, ""))) all = true;
            if (!all) {
                JSONArray expanded = new JSONArray();
                for (int i=0;i<load.length();i++) expanded.put(load.opt(i));
                expanded.put(name);
                base.put("LoadModules", expanded);
            }
        }
        root.put("BaseModule", base);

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

    /**
     * Ensure that an incompatible optional module is excluded from Lampac startup.
     * Use the same effective config semantics as Lampac itself, then persist through
     * the Android-side atomic config writer. This deliberately requires no shell
     * utilities (python3, jq, sed, grep) inside the PRoot guest.
     */
    void ensureModuleSkipped(String moduleName) throws IOException, JSONException {
        if (moduleName == null || !moduleName.matches("[A-Za-z0-9_.-]{1,80}"))
            throw new IllegalArgumentException("Недопустимое имя модуля.");

        JSONObject root = read();
        JSONObject effective = readEffective();
        JSONObject effectiveBase = effective.optJSONObject("BaseModule");
        JSONArray effectiveSkip = effectiveBase == null ? null : effectiveBase.optJSONArray("SkipModules");

        if (containsIgnoreCase(effectiveSkip, moduleName))
            return;

        JSONObject initBase = root.optJSONObject("BaseModule");
        if (initBase == null) initBase = new JSONObject();

        // Arrays replace rather than merge in Lampac. Copy the inherited skip list
        // before appending, otherwise adding one item would re-enable base exclusions.
        JSONArray updated = effectiveSkip == null
                ? new JSONArray()
                : new JSONArray(effectiveSkip.toString());
        updated.put(moduleName);
        initBase.put("SkipModules", updated);
        root.put("BaseModule", initBase);
        write(root);

        JSONObject verified = readEffective();
        JSONObject verifiedBase = verified.optJSONObject("BaseModule");
        if (!containsIgnoreCase(verifiedBase == null ? null : verifiedBase.optJSONArray("SkipModules"), moduleName))
            throw new IOException("Настройка SkipModules не сохранилась: " + moduleName);
    }

    private static boolean containsIgnoreCase(JSONArray values, String expected) {
        if (values == null) return false;
        for (int i = 0; i < values.length(); i++) {
            if (expected.equalsIgnoreCase(values.optString(i, "")))
                return true;
        }
        return false;
    }

    void setCategoryEnabled(String category, boolean enabled) throws IOException, JSONException {
        if (category == null || !category.matches("[A-Za-z0-9_.-]{1,80}"))
            throw new IllegalArgumentException("Недопустимое имя категории.");
        JSONObject root = read();
        JSONObject effective = readEffective();
        JSONObject effectiveBase = effective.optJSONObject("BaseModule");
        JSONObject base = effectiveBase == null ? new JSONObject()
                : new JSONObject(effectiveBase.toString());
        JSONArray skip = base.optJSONArray("SkipModules");
        if (skip == null) skip = new JSONArray();
        JSONArray next = new JSONArray();
        boolean found = false;
        for (int i=0;i<skip.length();i++) {
            String item = skip.optString(i, "");
            if (item.equalsIgnoreCase(category) || item.equalsIgnoreCase("^" + category + "$")) {
                found = true;
                if (!enabled) next.put(category);
            } else next.put(item);
        }
        if (!enabled && !found) next.put(category);
        base.put("SkipModules", next);

        if (enabled && !isLoadAllowed(effective, category, category)) {
            JSONArray load = base.optJSONArray("LoadModules");
            if (load == null) load = new JSONArray();
            boolean all = false;
            for (int i=0;i<load.length();i++) if (".*".equals(load.optString(i, ""))) all = true;
            if (!all) {
                JSONArray expanded = new JSONArray();
                for (int i=0;i<load.length();i++) expanded.put(load.opt(i));
                expanded.put(category);
                base.put("LoadModules", expanded);
            }
        }
        root.put("BaseModule", base);
        write(root);
    }

    private boolean isCategorySkipped(JSONObject config, String category) {
        JSONObject base = config.optJSONObject("BaseModule");
        JSONArray skip = base == null ? null : base.optJSONArray("SkipModules");
        if (skip == null) return false;
        for (int i=0;i<skip.length();i++) {
            String item = skip.optString(i, "");
            if (item.equalsIgnoreCase(category) || item.equalsIgnoreCase("^" + category + "$")) return true;
        }
        return false;
    }

    boolean hasModule(String name) {
        return findModuleDirectory(modulesDir, name, 0) != null;
    }

    boolean isModuleEnabled(String name) throws IOException, JSONException {
        for (Entry entry : list(false)) if (entry.name.equals(name)) return entry.enabled;
        return false;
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

    JSONObject getJacRedConfig() throws IOException, JSONException {
        JSONObject value = read().optJSONObject("JacRed");
        return value == null ? new JSONObject() : new JSONObject(value.toString());
    }

    JSONObject getJacRedTrackerConfig(String trackerName) throws IOException, JSONException {
        validateTrackerName(trackerName);
        JSONObject jacred = getJacRedConfig();
        JSONObject jackett = jacred.optJSONObject("Jackett");
        JSONObject tracker = jackett == null ? null : jackett.optJSONObject(trackerName);
        return tracker == null ? new JSONObject() : new JSONObject(tracker.toString());
    }

    void saveJacRedConfig(JSONObject config) throws IOException, JSONException {
        if (config == null) throw new IllegalArgumentException("Пустая конфигурация JacRed.");
        JSONObject root = read();
        root.put("JacRed", new JSONObject(config.toString()));
        write(root);
    }

    void saveJacRedConfigAndLampaPlugin(JSONObject config, boolean pluginEnabled) throws IOException, JSONException {
        if (config == null) throw new IllegalArgumentException("Пустая конфигурация JacRed.");
        JSONObject root = read();
        root.put("JacRed", new JSONObject(config.toString()));
        JSONObject lampa = root.optJSONObject("LampaWeb");
        if (lampa == null) lampa = new JSONObject();
        JSONObject plugins = lampa.optJSONObject("initPlugins");
        if (plugins == null) plugins = new JSONObject();
        plugins.put("jacred", pluginEnabled);
        lampa.put("initPlugins", plugins);
        root.put("LampaWeb", lampa);
        write(root);
    }

    void saveJacRedTrackerConfig(String trackerName, JSONObject tracker) throws IOException, JSONException {
        validateTrackerName(trackerName);
        if (tracker == null) throw new IllegalArgumentException("Пустые настройки трекера.");
        JSONObject root = read();
        JSONObject jacred = root.optJSONObject("JacRed");
        if (jacred == null) jacred = new JSONObject();
        JSONObject jackett = jacred.optJSONObject("Jackett");
        if (jackett == null) jackett = new JSONObject();
        jackett.put(trackerName, new JSONObject(tracker.toString()));
        jacred.put("Jackett", jackett);
        root.put("JacRed", jacred);
        write(root);
    }

    private static void validateTrackerName(String name) {
        String[] supported = {
                "Rutor","Megapeer","TorrentBy","Kinozal","NNMClub","Bitru","Toloka",
                "Rutracker","BigFanGroup","Selezen","Lostfilm","Anilibria","Animelayer","Anifilm"
        };
        if (name == null) throw new IllegalArgumentException("Не задан трекер.");
        for (String value : supported) if (value.equals(name)) return;
        throw new IllegalArgumentException("Неизвестный торрент-трекер: " + name);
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
                || release.matches("^MatriX\\.[0-9]+(\\.[0-9]+){0,2}$")))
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
        JSONObject defaults = readTorrentTemplate();
        JSONObject settings = new JSONObject();
        boolean repair = false;

        if (torrentSettingsFile.isFile()) {
            try {
                settings = new JSONObject(new String(readBytes(torrentSettingsFile), StandardCharsets.UTF_8));
            } catch (JSONException invalidJson) {
                File backup = new File(torrentSettingsFile.getParentFile(), "settings.json.android-invalid-backup");
                if (!backup.isFile()) copy(torrentSettingsFile, backup);
                repair = true;
            }
        } else {
            repair = true;
        }

        JSONObject bitTorr = settings.optJSONObject("BitTorr");
        if (bitTorr == null) {
            // Some older/third-party settings files use a different section casing/name.
            bitTorr = findObjectIgnoreCase(settings, "BitTorr");
            if (bitTorr == null) bitTorr = findObjectIgnoreCase(settings, "BitTorrent");
            if (bitTorr == null) bitTorr = defaults.optJSONObject("BitTorr");
            if (bitTorr == null) throw new IOException("В штатном шаблоне TorrServer отсутствует секция BitTorr.");
            bitTorr = new JSONObject(bitTorr.toString());
            settings.put("BitTorr", bitTorr);
            repair = true;
        }

        JSONObject defaultBitTorr = defaults.optJSONObject("BitTorr");
        if (defaultBitTorr != null) {
            java.util.Iterator<String> keys = defaultBitTorr.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (!bitTorr.has(key)) {
                    bitTorr.put(key, defaultBitTorr.get(key));
                    repair = true;
                }
            }
        }

        if (repair) saveTorrentEngineSettings(settings);
        return new JSONObject(settings.toString());
    }

    private JSONObject readTorrentTemplate() throws IOException, JSONException {
        if (torrentSettingsTemplate != null && torrentSettingsTemplate.isFile()) {
            JSONObject template = new JSONObject(new String(readBytes(torrentSettingsTemplate), StandardCharsets.UTF_8));
            if (template.optJSONObject("BitTorr") != null) return template;
        }
        JSONObject bitTorr = new JSONObject();
        bitTorr.put("CacheSize", 100663296L);
        bitTorr.put("ConnectionsLimit", 25);
        bitTorr.put("DisableDHT", false);
        bitTorr.put("DisablePEX", false);
        bitTorr.put("DisableTCP", false);
        bitTorr.put("DisableUPNP", false);
        bitTorr.put("DisableUTP", false);
        bitTorr.put("DisableUpload", false);
        bitTorr.put("DownloadRateLimit", 0);
        bitTorr.put("EnableDLNA", false);
        bitTorr.put("EnableDebug", false);
        bitTorr.put("EnableIPv6", false);
        bitTorr.put("EnableRutorSearch", false);
        bitTorr.put("ForceEncrypt", false);
        bitTorr.put("FriendlyName", "");
        bitTorr.put("PeersListenPort", 0);
        bitTorr.put("PreloadCache", 0);
        bitTorr.put("ReaderReadAHead", 83);
        bitTorr.put("RemoveCacheOnDrop", false);
        bitTorr.put("ResponsiveMode", false);
        bitTorr.put("RetrackersMode", 1);
        bitTorr.put("SslCert", "");
        bitTorr.put("SslKey", "");
        bitTorr.put("SslPort", 0);
        bitTorr.put("TorrentDisconnectTimeout", 180);
        bitTorr.put("TorrentsSavePath", "");
        bitTorr.put("UploadRateLimit", 0);
        bitTorr.put("UseDisk", false);
        JSONObject template = new JSONObject();
        template.put("BitTorr", bitTorr);
        return template;
    }

    private static JSONObject findObjectIgnoreCase(JSONObject source, String expected) {
        java.util.Iterator<String> keys = source.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (expected.equalsIgnoreCase(key)) return source.optJSONObject(key);
        }
        return null;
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
        if (torrentSettingsFile.isFile()) copyAtomically(torrentSettingsFile, backup);
        try {
            replaceAtomically(tmp, torrentSettingsFile);
        } finally {
            if (tmp.exists()) tmp.delete();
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
        if(initFile.isFile()) copyAtomically(initFile,backup);
        File tmp=new File(parent,"init.conf.android-tmp");
        byte[] data=(root.toString(2)+"\n").getBytes(StandardCharsets.UTF_8);
        try(FileOutputStream out=new FileOutputStream(tmp)){out.write(data);out.getFD().sync();}
        try {
            replaceAtomically(tmp,initFile);
        } finally {
            if(tmp.exists()) tmp.delete();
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

    private static void replaceAtomically(File source, File destination) throws IOException {
        try {
            Files.move(source.toPath(), destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException | UnsupportedOperationException error) {
            throw new IOException("Файловая система не поддерживает атомарную замену " + destination.getName()
                    + "; исходный файл оставлен без изменений.", error);
        }
    }

    private static void copyAtomically(File source, File destination) throws IOException {
        File parent = destination.getParentFile();
        if (parent == null || (!parent.isDirectory() && !parent.mkdirs()))
            throw new IOException("Не удалось подготовить каталог резервной копии.");
        File temporary = new File(parent, destination.getName() + ".android-copy-tmp");
        try {
            copy(source, temporary);
            replaceAtomically(temporary, destination);
        } finally {
            if (temporary.exists()) temporary.delete();
        }
    }
}
