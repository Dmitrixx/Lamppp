package dev.haku.lampac;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.security.SecureRandom;

final class LampacSecurityPolicy {
    static final String LOCAL_BIND_ADDRESS = "127.0.0.1";
    static final String APPROVED_LAMPAC_VERSION = "1.93.2";
    static final String APPROVED_LAMPAC_URL =
            "https://github.com/lampac-nextgen/lampac/releases/download/1.93.2/lampac-nextgen.zip";
    static final String APPROVED_LAMPAC_SHA256 =
            "a85f207224b6420970adcf09d4c0bdb77c6c4062b39ad8b9fc5c03c76bba5590";

    private static final String TORRSERVER_RELEASE = "MatriX.152";
    private static final SecureRandom RANDOM = new SecureRandom();

    private LampacSecurityPolicy() { }

    static boolean migrateInstallDefaults(JSONObject init, JSONObject baseConfig)
            throws JSONException {
        if (init == null) throw new IllegalArgumentException("init.conf must not be null");
        boolean changed = false;

        JSONObject listen = init.optJSONObject("listen");
        String previousIp = listen == null ? "" : listen.optString("ip", "");
        if (isLegacyGeneratedModuleOverride(init, previousIp)) {
            JSONObject initBase = init.optJSONObject("BaseModule");
            JSONObject base = baseConfig == null ? null : baseConfig.optJSONObject("BaseModule");
            JSONArray inheritedSkip = base == null ? null : base.optJSONArray("SkipModules");
            if (inheritedSkip != null) {
                JSONArray mergedSkip = new JSONArray(inheritedSkip.toString());
                addUniqueIgnoreCase(mergedSkip, "GStreamer");
                initBase.remove("LoadModules");
                initBase.put("SkipModules", mergedSkip);
                init.put("BaseModule", initBase);
                changed = true;
            }
        }

        if (listen == null) listen = new JSONObject();
        String configuredIp = listen.optString("ip", "").trim();
        JSONObject accsdb = init.optJSONObject("accsdb");
        boolean networkAuthenticationEnabled = accsdb != null && accsdb.optBoolean("enable", false);
        boolean loopbackOnly = configuredIp.isEmpty()
                || "any".equalsIgnoreCase(configuredIp)
                || "0.0.0.0".equals(configuredIp)
                || "127.0.0.1".equals(configuredIp)
                || "localhost".equalsIgnoreCase(configuredIp)
                || "::1".equals(configuredIp);
        // A non-loopback bind is allowed only when Lampac's account database
        // authentication is explicitly enabled. This keeps existing LAN
        // access only when its authentication boundary is active.
        if (!loopbackOnly && !networkAuthenticationEnabled) {
            listen.put("ip", LOCAL_BIND_ADDRESS);
            init.put("listen", listen);
            changed = true;
        } else if (loopbackOnly && (configuredIp.isEmpty()
                || "any".equalsIgnoreCase(configuredIp) || "0.0.0.0".equals(configuredIp))) {
            listen.put("ip", LOCAL_BIND_ADDRESS);
            init.put("listen", listen);
            changed = true;
        }

        JSONObject torrServer = init.optJSONObject("TorrServer");
        if (torrServer == null) torrServer = new JSONObject();
        String defaultPassword = torrServer.optString("defaultPasswd", "");
        if (defaultPassword.isEmpty() || "ts".equals(defaultPassword)) {
            torrServer.put("defaultPasswd", randomSecret());
            init.put("TorrServer", torrServer);
            changed = true;
        } else if (!init.has("TorrServer")) {
            init.put("TorrServer", torrServer);
            changed = true;
        }
        return changed;
    }

    private static boolean isLegacyGeneratedModuleOverride(JSONObject init, String previousIp)
            throws JSONException {
        if (!"0.0.0.0".equals(previousIp)) return false;
        JSONObject torrServer = init.optJSONObject("TorrServer");
        if (torrServer == null || !TORRSERVER_RELEASE.equals(torrServer.optString("releases", "")))
            return false;
        JSONObject base = init.optJSONObject("BaseModule");
        if (base == null || !isExactly(base.optJSONArray("LoadModules"), ".*"))
            return false;
        JSONArray skip = base.optJSONArray("SkipModules");
        return skip != null && (skip.length() == 0 || isExactly(skip, "GStreamer"));
    }

    private static boolean isExactly(JSONArray values, String expected) {
        return values != null && values.length() == 1
                && expected.equals(values.optString(0, ""));
    }

    private static void addUniqueIgnoreCase(JSONArray values, String expected) throws JSONException {
        for (int i = 0; i < values.length(); i++) {
            if (expected.equalsIgnoreCase(values.optString(i, ""))) return;
        }
        values.put(expected);
    }

    private static String randomSecret() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        char[] hex = new char[bytes.length * 2];
        final char[] alphabet = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 0xff;
            hex[i * 2] = alphabet[value >>> 4];
            hex[i * 2 + 1] = alphabet[value & 0x0f];
        }
        return new String(hex);
    }

    static boolean isApprovedLampacRelease(String version, String assetUrl, String digest) {
        return APPROVED_LAMPAC_VERSION.equals(version)
                && APPROVED_LAMPAC_URL.equals(assetUrl)
                && ("sha256:" + APPROVED_LAMPAC_SHA256).equalsIgnoreCase(digest == null ? "" : digest);
    }

    static String expectedTorrServerSha256(String release, String assetName) {
        if (!TORRSERVER_RELEASE.equals(release) || assetName == null) return null;
        switch (assetName) {
            case "TorrServer-android-arm7":
                return "b0268b7394aa070b9272d94314dddc39d986f20dffb7ce582514a301fe15f486";
            case "TorrServer-gst-linux-arm64":
                return "043a27cb8031d600307a536eb8bdb684ba139b05f3c3b0218fcc58798d1c8af2";
            case "TorrServer-linux-arm64":
                return "4c4de4e0a3f3ecf7ad1efe233cf0287043e35381f1caa8a225dfa89a46c4b7d9";
            case "TorrServer-linux-arm7":
                return "f3260c6dd7cc11eb76bc8cbc36b6a89f76d4962d739332eeb1279a361de93165";
            default:
                return null;
        }
    }
}
