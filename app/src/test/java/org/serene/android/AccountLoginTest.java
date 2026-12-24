package org.serene.android;

import android.content.pm.PackageManager;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class AccountLoginTest {
    @Test public void browserDeclaresBothGeckoCredentialPermissions() throws Exception {
        var app = RuntimeEnvironment.getApplication();
        var info = app.getPackageManager().getPackageInfo(app.getPackageName(), PackageManager.GET_PERMISSIONS);
        var permissions = java.util.Arrays.asList(info.requestedPermissions);
        for (String action : new String[]{"QUERY_CANDIDATE_CREDENTIALS", "SET_ORIGIN"}) {
            assertTrue(action, permissions.contains("android.permission.CREDENTIAL_MANAGER_" + action));
        }
    }

    @Test public void onlyMozillaAccountOriginMaySendLoginMessages() {
        assertTrue(AccountLogin.allowed("https://accounts.firefox.com/oauth"));
        assertTrue(AccountLogin.allowed("https://accounts.firefox.com:443/signin"));
        assertFalse(AccountLogin.allowed("https://accounts.firefox.com@other.example/signin"));
        assertFalse(AccountLogin.allowed("https://accounts.firefox.com.other.example"));
        assertFalse(AccountLogin.allowed("http://accounts.firefox.com/"));
        assertFalse(AccountLogin.allowed("https://accounts.firefox.com:444/"));
        assertFalse(AccountLogin.allowed(null));
    }

    @Test public void qrAcceptsOnlyMozillaPairingFragments() {
        String url = "https://accounts.firefox.com/pair#channel_id=abc&channel_key=def";
        assertTrue(AccountLogin.pairingLink(url));
        assertTrue(AccountLogin.pairingLink(url + "&v=2"));
        assertFalse(AccountLogin.pairingLink(url + "&v=3"));
        assertFalse(AccountLogin.pairingLink(url + "&channel_id=xyz"));
        assertFalse(AccountLogin.pairingLink(url.replace('#', '?')));
        assertFalse(AccountLogin.pairingLink(url.replace("pair", "login")));
        assertFalse(AccountLogin.pairingLink(url.replace("firefox.com", "example.com")));
    }
}
