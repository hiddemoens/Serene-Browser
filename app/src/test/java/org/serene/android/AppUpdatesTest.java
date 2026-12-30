package org.serene.android;

import android.content.pm.Signature;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class AppUpdatesTest {
    private static final String APK = "Serene-Browser-v0.10.0-arm64-v8a.apk";
    private static final String PAGE = "https://github.com/hiddemoens/Serene-Browser/releases/tag/v0.10.0";
    private static final String URL = PAGE.replace("/tag/", "/download/") + "/" + APK;
    private static final String HASH = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    private JSONObject release() throws Exception {
        JSONObject asset = new JSONObject().put("name", APK).put("browser_download_url", URL)
                .put("size", 229840671).put("digest", "sha256:" + HASH);
        return new JSONObject().put("tag_name", "v0.10.0").put("html_url", PAGE)
                .put("assets", new JSONArray().put(asset));
    }

    @Test public void stableTagsCompareNumerically() throws Exception {
        SereneRelease update = SereneRelease.parse(release(), "0.9.9", "arm64-v8a", "armeabi-v7a");
        assertEquals("0.10.0", update.version());
        assertEquals(229840671, update.size());
        assertEquals(URL, update.url());
        assertNull(SereneRelease.parse(release(), "0.10.0"));
        assertNull(SereneRelease.parse(release(), "1.0.0"));
        assertNull(SereneRelease.parse(release().put("prerelease", true), "0.9.9"));
        assertNull(SereneRelease.parse(release().put("draft", true), "0.9.9"));
        assertFalse(SereneRelease.newer("1.0.0-beta", "0.9.9"));
        assertFalse(SereneRelease.newer("01.0.0", "0.9.9"));
    }

    @Test public void selectsNativeApkInDeviceOrderRegardlessOfAssetOrder() throws Exception {
        JSONObject json = release();
        JSONArray assets = json.getJSONArray("assets");
        for (String abi : List.of("armeabi-v7a", "x86_64")) {
            assets.put(new JSONObject(assets.getJSONObject(0).toString().replace("arm64-v8a", abi)));
            assertEquals(URL.replace("arm64-v8a", abi), SereneRelease.parse(json, "0.9.9", abi, "arm64-v8a").url());
        }
        assertThrows(IOException.class, () -> SereneRelease.parse(json, "0.9.9", "x86"));
        assertThrows(IOException.class, () -> SereneRelease.parse(release(), "0.9.9", "armeabi-v7a"));
    }

    @Test public void rejectsWrongOriginAssetAndMissingChecksum() throws Exception {
        JSONObject json = release();
        JSONObject asset = json.getJSONArray("assets").getJSONObject(0);
        asset.put("browser_download_url", URL.replace("github.com", "example.com"));
        assertThrows(IOException.class, () -> SereneRelease.parse(json, "0.9.9", "arm64-v8a"));
        asset.put("browser_download_url", URL).put("name", "other.apk");
        assertThrows(IOException.class, () -> SereneRelease.parse(json, "0.9.9", "arm64-v8a"));
        asset.put("name", APK).remove("digest");
        assertThrows(IOException.class, () -> SereneRelease.parse(json, "0.9.9", "arm64-v8a"));
    }

    @Test public void followsRepositoryNameFromGitHubReleaseMetadata() throws Exception {
        String renamed = "renamed-owner/new-project-name";
        String current = "hiddemoens/Serene-Browser";
        JSONObject json = release().put("html_url", PAGE.replace(current, renamed));
        assertThrows(IOException.class, () -> SereneRelease.parse(json, "0.9.9", "arm64-v8a"));
        json.getJSONArray("assets").getJSONObject(0).put("browser_download_url", URL.replace(current, renamed));
        assertEquals(URL.replace(current, renamed), SereneRelease.parse(json, "0.9.9", "arm64-v8a").url());
        json.put("html_url", PAGE.replace("github.com", "example.com"));
        assertThrows(IOException.class, () -> SereneRelease.parse(json, "0.9.9", "arm64-v8a"));
    }

    @Test public void downloadRequiresExactLengthAndDigest() throws Exception {
        SereneRelease update = new SereneRelease("0.10.0", URL, 3, HASH);
        var output = new ByteArrayOutputStream();
        var progress = new ArrayList<Integer>();
        update.copyVerified(new ByteArrayInputStream("abc".getBytes()), output, progress::add);
        assertEquals("abc", output.toString());
        assertEquals(List.of(100), progress);
        for (String invalid : List.of("ab", "abd", "abcd")) {
            assertThrows(IOException.class, () -> update.copyVerified(
                    new ByteArrayInputStream(invalid.getBytes()), output, progress::add));
        }
    }

    @Test public void onlySameSignerAndIncreasingVersionCodeCanUpdate() {
        Signature[] signer = {new Signature("abcd")};
        assertTrue(SereneRelease.compatible(1, signer, 2, signer));
        assertFalse(SereneRelease.compatible(2, signer, 2, signer));
        assertFalse(SereneRelease.compatible(3, signer, 2, signer));
        assertFalse(SereneRelease.compatible(1, signer, 2, new Signature[]{new Signature("1234")}));
        assertFalse(SereneRelease.compatible(1, null, 2, null));
    }

    @Test public void checksShareProcessDeadlineAndManualChecksResetIt() {
        org.robolectric.util.ReflectionHelpers.setStaticField(UpdateSchedule.class, "lastCheck", -1L);
        var activity = org.robolectric.Robolectric.buildActivity(BrowserActivity.class).get();
        var schedule = new UpdateSchedule(activity, enabled -> fail());
        assertFalse(schedule.start(false));
        assertTrue(schedule.start(true));
        schedule.checked();
        schedule.stop();
        var main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper());
        main.idleFor(java.time.Duration.ofMinutes(5));
        var reopened = new UpdateSchedule(activity, enabled -> fail());
        assertFalse(reopened.start(true));
        reopened.checked();
        reopened.stop();
        main.idleFor(java.time.Duration.ofSeconds(599));
        assertFalse(reopened.start(true));
        reopened.stop();
        main.idleFor(java.time.Duration.ofSeconds(1));
        assertTrue(reopened.start(true));
        reopened.stop();
    }

    @Test public void installerCanOnlyReceiveFilesFromUpdateDirectory() {
        var context = RuntimeEnvironment.getApplication();
        String authority = context.getPackageName() + ".updates";
        File file = new File(context.getCacheDir(), "updates/Serene-Browser.apk");
        var uri = UpdateProvider.getUriForFile(context, authority, file);
        assertEquals("content", uri.getScheme());
        assertEquals(authority, uri.getAuthority());
        assertThrows(IllegalArgumentException.class, () -> UpdateProvider.getUriForFile(context,
                authority, new File(context.getCacheDir(), "other.apk")));
    }
}
