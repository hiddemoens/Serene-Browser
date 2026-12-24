package org.serene.android;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Base64;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class RecordTest {
    // Public test fixture from Mozilla application-services/components/sync15/src/key_bundle.rs (MPL 2.0).
    @Test public void mozillaFixtureAndRoundTrip() throws Exception {
        var decoder = Base64.getDecoder();
        SyncBundle bundle = new SyncBundle(decoder.decode("9K/wLdXdw+nrTtXo4ZpECyHFNr4d7aYHqeg3KW9+m6Q="),
                decoder.decode("MMntEfutgLTc8FlTLQFms8/xMPmCldqPlq/QQXEjx70="));
        JSONObject payload = new JSONObject().put("IV", "GX8L37AAb2FZJMzIoXlX8w==")
                .put("hmac", "b1e6c18ac30deb70236bc0d65a46f7a4dce3b8b0e02cf92182b914e3afa5eebc")
                .put("ciphertext", "NMsdnRulLwQsVcwxKW9XwaUe7ouJk5Wn80QhbD80l0HEcZGCynh45qIbeYBik0lgcHbKmlIxTJNwU+OeqipN+/j7MqhjKOGIlvbpiPQQLC6/ffF2vbzL0nzMUuSyvaQzyGGkSYM2xUFt06aNivoQTvU2GgGmUK6MvadoY38hhW2LCMkoZcNfgCqJ26lO1O0sEO6zHsk3IVz6vsKiJ2Hq6VCo7hu123wNegmujHWQSGyf8JeudZjKzfi0OFRRvvm4QAKyBWf0MgrW1F8SFDnVfkq8amCB7NhdwhgLWbN+21NitNwWYknoEWe1m6hmGZDgDT32uxzWxCV8QqqrpH/ZggViEr9uMgoy4lYaWqP7G5WKvvechc62aqnsNEYhH26A5QgzmlNyvB+KPFvPsYzxDnSCjOoRSLx7GG86wT59QZw=");
        JSONObject envelope = new JSONObject().put("id", "5qRsgXWRJZXr").put("payload", payload.toString());
        JSONObject record = bundle.open(envelope);
        assertEquals("5qRsgXWRJZXr", record.getString("id"));
        assertEquals(record.toString(), bundle.open(bundle.seal(record)).toString());
        payload.put("hmac", "0".repeat(64));
        envelope.put("payload", payload.toString());
        assertThrows(IllegalStateException.class, () -> bundle.open(envelope));
    }
}
