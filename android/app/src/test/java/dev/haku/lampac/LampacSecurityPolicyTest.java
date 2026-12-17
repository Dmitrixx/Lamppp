package dev.haku.lampac;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LampacSecurityPolicyTest {
    @Test
    public void generatedLegacyConfigIsMigratedWithoutLosingOtherSettings() throws Exception {
        JSONObject init = new JSONObject(
                "{\"listen\":{\"ip\":\"0.0.0.0\",\"port\":9118,\"localhost\":\"127.0.0.1\"},"
                + "\"BaseModule\":{\"LoadModules\":[\".*\"],\"SkipModules\":[]},"
                + "\"TorrServer\":{\"releases\":\"MatriX.152\",\"defaultPasswd\":\"ts\",\"tsport\":9085},"
                + "\"custom\":{\"keep\":true}}");
        JSONObject base = new JSONObject(
                "{\"BaseModule\":{\"LoadModules\":[\".*\"],\"SkipModules\":["
                + "\"Catalog\",\"Tracks\",\"Transcoding\",\"WebLog\",\"CacheMedia\","
                + "\"ForkPlayerXML\",\"MsxNative\",\"Potok\",\"TelegramAuth\","
                + "\"TelegramAuthBot\",\"QRAuth\",\"SeriesNotify\"]}}");

        assertTrue(LampacSecurityPolicy.migrateInstallDefaults(init, base));
        assertEquals("127.0.0.1", init.getJSONObject("listen").getString("ip"));
        assertEquals(9118, init.getJSONObject("listen").getInt("port"));
        assertTrue(init.getJSONObject("custom").getBoolean("keep"));

        String generatedPassword = init.getJSONObject("TorrServer").getString("defaultPasswd");
        assertNotEquals("ts", generatedPassword);
        assertTrue(generatedPassword.matches("[0-9a-f]{32}"));

        JSONObject modules = init.getJSONObject("BaseModule");
        assertFalse(modules.has("LoadModules"));
        JSONArray skip = modules.getJSONArray("SkipModules");
        assertEquals(13, skip.length());
        assertEquals("Catalog", skip.getString(0));
        assertEquals("SeriesNotify", skip.getString(11));
        assertEquals("GStreamer", skip.getString(12));
        assertFalse(LampacSecurityPolicy.migrateInstallDefaults(init, base));
    }

    @Test
    public void customPasswordAndCustomModulePolicyArePreserved() throws Exception {
        JSONObject init = new JSONObject(
                "{\"listen\":{\"ip\":\"192.168.12.211\"},"
                + "\"BaseModule\":{\"LoadModules\":[\"OnlineRUS\"],\"SkipModules\":[\"Catalog\"]},"
                + "\"accsdb\":{\"enable\":true},"
                + "\"TorrServer\":{\"releases\":\"MatriX.152\",\"defaultPasswd\":\"my-private-pass\"}}");

        assertFalse(LampacSecurityPolicy.migrateInstallDefaults(init, new JSONObject()));
        assertEquals("192.168.12.211", init.getJSONObject("listen").getString("ip"));
        assertEquals("my-private-pass", init.getJSONObject("TorrServer").getString("defaultPasswd"));
        assertEquals("OnlineRUS", init.getJSONObject("BaseModule").getJSONArray("LoadModules").getString(0));
        assertEquals("Catalog", init.getJSONObject("BaseModule").getJSONArray("SkipModules").getString(0));
    }

    @Test
    public void explicitLanBindIsForcedToLoopbackWithoutAccsdbAuthentication() throws Exception {
        JSONObject init = new JSONObject(
                "{\"listen\":{\"ip\":\"192.168.12.211\"},"
                + "\"TorrServer\":{\"releases\":\"MatriX.152\",\"defaultPasswd\":\"private-pass\"}}");

        assertTrue(LampacSecurityPolicy.migrateInstallDefaults(init, new JSONObject()));
        assertEquals("127.0.0.1", init.getJSONObject("listen").getString("ip"));
        assertEquals("private-pass", init.getJSONObject("TorrServer").getString("defaultPasswd"));
    }

    @Test
    public void wildcardLanBindIsAllowedOnlyWhenAccsdbIsEnabled() throws Exception {
        JSONObject init = new JSONObject(
                "{\"listen\":{\"ip\":\"0.0.0.0\"},"
                + "\"accsdb\":{\"enable\":true},"
                + "\"BaseModule\":{\"LoadModules\":[\"OnlineRUS\"],\"SkipModules\":[\"Catalog\"]},"
                + "\"TorrServer\":{\"releases\":\"MatriX.152\",\"defaultPasswd\":\"private-pass\"}}");

        assertFalse(LampacSecurityPolicy.migrateInstallDefaults(init, new JSONObject()));
        assertEquals("0.0.0.0", init.getJSONObject("listen").getString("ip"));
    }

    @Test
    public void newInstallInheritsUpstreamModuleDefaults() throws Exception {
        JSONObject init = new JSONObject(
                "{\"listen\":{\"ip\":\"127.0.0.1\"},"
                + "\"TorrServer\":{\"releases\":\"MatriX.152\",\"tsport\":9085}}");

        assertTrue(LampacSecurityPolicy.migrateInstallDefaults(init, new JSONObject()));
        assertFalse(init.has("BaseModule"));
        assertTrue(init.getJSONObject("TorrServer").getString("defaultPasswd").matches("[0-9a-f]{32}"));
    }

    @Test
    public void onlyExactLampacReleaseAssetAndDigestAreApproved() {
        assertTrue(LampacSecurityPolicy.isApprovedLampacRelease(
                "1.93.2", LampacSecurityPolicy.APPROVED_LAMPAC_URL,
                "sha256:" + LampacSecurityPolicy.APPROVED_LAMPAC_SHA256));
        assertFalse(LampacSecurityPolicy.isApprovedLampacRelease(
                "1.93.3", LampacSecurityPolicy.APPROVED_LAMPAC_URL,
                "sha256:" + LampacSecurityPolicy.APPROVED_LAMPAC_SHA256));
        assertFalse(LampacSecurityPolicy.isApprovedLampacRelease(
                "1.93.2", "https://example.invalid/lampac.zip",
                "sha256:" + LampacSecurityPolicy.APPROVED_LAMPAC_SHA256));
        assertFalse(LampacSecurityPolicy.isApprovedLampacRelease(
                "1.93.2", LampacSecurityPolicy.APPROVED_LAMPAC_URL,
                "sha256:0000000000000000000000000000000000000000000000000000000000000000"));
    }

    @Test
    public void torrServerHashesArePinnedToMatriX152Assets() {
        assertEquals("b0268b7394aa070b9272d94314dddc39d986f20dffb7ce582514a301fe15f486",
                LampacSecurityPolicy.expectedTorrServerSha256("MatriX.152", "TorrServer-android-arm7"));
        assertEquals("043a27cb8031d600307a536eb8bdb684ba139b05f3c3b0218fcc58798d1c8af2",
                LampacSecurityPolicy.expectedTorrServerSha256("MatriX.152", "TorrServer-gst-linux-arm64"));
        assertEquals("4c4de4e0a3f3ecf7ad1efe233cf0287043e35381f1caa8a225dfa89a46c4b7d9",
                LampacSecurityPolicy.expectedTorrServerSha256("MatriX.152", "TorrServer-linux-arm64"));
        assertNull(LampacSecurityPolicy.expectedTorrServerSha256("latest", "TorrServer-linux-arm64"));
        assertNull(LampacSecurityPolicy.expectedTorrServerSha256("MatriX.152", "unknown-asset"));
    }
}
