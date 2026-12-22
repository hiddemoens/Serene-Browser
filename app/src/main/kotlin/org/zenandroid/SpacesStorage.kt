package org.zenandroid

import mozilla.appservices.syncmanager.SyncAuthInfo
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection

/** Sync 1.5 storage for Zen's custom Spaces v3 collection, outside the stock tabs engine. */
internal class SpacesStorage(private val auth: SyncAuthInfo) {
    private val random = SecureRandom()
    private lateinit var credentials: JSONObject
    private lateinit var bundle: SyncBundle

    private data class Response(val body: String, val timestamp: String?, val next: String?)
    class Unavailable(message: String? = null) : Exception(message)

    private fun connect() {
        val tokenServer = auth.tokenserverUrl.trimEnd('/')
        val endpoint = if (tokenServer.endsWith("/1.0/sync/1.5")) tokenServer else "$tokenServer/1.0/sync/1.5"
        val token = request(URL(endpoint), "Bearer " + auth.fxaAccessToken, keyId = auth.kid)
        credentials = JSONObject(token.body)
        val meta = JSONObject(get("meta/global").body).getString("payload")
        val version = JSONObject(meta).optJSONObject("engines")?.optJSONObject("spaces")?.optInt("version")
        if (version != null && version != 3) throw Unavailable("Desktop uses Spaces v$version. This build supports v3.")
        val key = Base64.getUrlDecoder().decode(auth.syncKey)
        require(key.size == 64)
        val root = SyncBundle(key.copyOfRange(0, 32), key.copyOfRange(32, 64))
        val keys = root.open(JSONObject(get("crypto/keys").body))
        val pair = keys.optJSONObject("collections")?.optJSONArray("spaces") ?: keys.getJSONArray("default")
        val base64 = Base64.getDecoder()
        bundle = SyncBundle(base64.decode(pair.getString(0)), base64.decode(pair.getString(1)))
    }

    private fun url(path: String) = URL(credentials.getString("api_endpoint").trimEnd('/') + "/storage/" + path)

    private fun authorization(url: URL, method: String): String {
        val time = System.currentTimeMillis() / 1000
        val nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(9).also(random::nextBytes))
        val port = if (url.port < 0) url.defaultPort else url.port
        val header = listOf("hawk.1.header", time, nonce, method, url.file, url.host.lowercase(), port, "", "", "")
            .joinToString("\n")
        val mac = hmac(credentials.getString("key").toByteArray(), header)
        val signature = Base64.getEncoder().encodeToString(mac)
        val id = credentials.getString("id")
        return """Hawk id="$id", ts="$time", nonce="$nonce", mac="$signature"""".trim()
    }

    private fun get(path: String, timestamp: String? = null): Response {
        val target = url(path)
        return request(target, authorization(target, "GET"), timestamp = timestamp)
    }

    private fun request(url: URL, authorization: String, keyId: String? = null,
                        timestamp: String? = null, body: String? = null): Response {
        require(url.protocol == "https" && url.userInfo == null)
        val connection = url.openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Authorization", authorization)
            connection.setRequestProperty("Accept", "application/json")
            keyId?.let { connection.setRequestProperty("X-KeyID", it) }
            timestamp?.let { connection.setRequestProperty("X-If-Unmodified-Since", it) }
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            when (val status = connection.responseCode) {
                200 -> Unit
                404 -> throw Unavailable()
                401, 403 -> throw Unavailable("Mozilla denied Spaces access. Sign in again.")
                412 -> throw Unavailable("Desktop changed during sync. Tap to refresh.")
                429, 503 -> throw Unavailable("Mozilla Sync is busy. Try again later.")
                else -> throw Unavailable("Mozilla Sync returned HTTP $status. Tap to retry.")
            }
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            return Response(text, connection.getHeaderField("X-Last-Modified"),
                connection.getHeaderField("X-Weave-Next-Offset"))
        } finally {
            connection.disconnect()
        }
    }

    /** Fetch a consistent snapshot. Only publish newly created pins in already known desktop Spaces. */
    fun exchange(additions: List<JSONObject>): String {
        connect()
        val records = linkedMapOf<String, JSONObject>()
        var stamp: String? = null
        var offset: String? = null
        do {
            val suffix = offset?.let { "&offset=" + URLEncoder.encode(it, "UTF-8") } ?: ""
            val response = get("spaces?full=1&limit=500$suffix", stamp)
            if (stamp == null) stamp = response.timestamp
            check(stamp != null && stamp == response.timestamp)
            val page = JSONArray(response.body)
            for (i in 0 until page.length()) {
                val envelope = page.getJSONObject(i)
                val record = bundle.open(envelope)
                records[record.getString("id")] = record
            }
            offset = response.next
        } while (!offset.isNullOrEmpty())
        val layout = records["layout"]?.optJSONObject("data") ?: throw Unavailable(
            "No layout yet. On desktop, open Settings → Sync Settings, turn on Spaces and click Sync Now.")
        val spaces = layout.getJSONArray("spaces")
        val destinations = (0 until spaces.length()).map { spaces.getString(it) }.toSet()
        val batch = JSONArray()
        for (addition in additions) {
            val id = addition.getString("id")
            val tab = addition.getJSONObject("data")
            if (id in records || tab.optString("url").isBlank()) continue
            if (tab.getBoolean("essential")) {
                val context = tab.optString("containerGuid")
                if (destinations.none { records[it]?.optJSONObject("data")?.optString("containerGuid") == context }) continue
            } else if (tab.optString("workspaceUuid") !in destinations) continue
            // The desktop applier handles tab records independently. Its next snapshot
            // updates the layout order, avoiding overwrites of folders or split views.
            batch.put(bundle.seal(addition))
            records[id] = addition
        }
        if (batch.length() > 0) {
            val target = url("spaces?batch=true&commit=true")
            val response = request(target, authorization(target, "POST"), timestamp = stamp, body = batch.toString())
            val result = JSONObject(response.body)
            check(result.getJSONObject("failed").length() == 0 && result.getJSONArray("success").length() == batch.length())
        }
        return JSONArray(records.values.toList()).toString()
    }
}

private fun hmac(key: ByteArray, value: String): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(value.toByteArray())
    }

/** Mozilla's legacy Sync record wire format. Verify the MAC before decrypting. */
internal class SyncBundle(encryptionKey: ByteArray, private val macKey: ByteArray) {
    private val key = SecretKeySpec(encryptionKey, "AES")
    private val encoder = Base64.getEncoder()
    private val decoder = Base64.getDecoder()

    init {
        require(encryptionKey.size == 32 && macKey.size == 32)
    }

    fun open(envelope: JSONObject): JSONObject {
        val payload = JSONObject(envelope.getString("payload"))
        val ciphertext = payload.getString("ciphertext")
        val hex = payload.getString("hmac")
        require(hex.length == 64)
        val tag = ByteArray(32) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        check(MessageDigest.isEqual(tag, hmac(macKey, ciphertext)))
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(decoder.decode(payload.getString("IV"))))
        val result = JSONObject(String(cipher.doFinal(decoder.decode(ciphertext)), Charsets.UTF_8))
        check(result.getString("id") == envelope.getString("id"))
        return result
    }

    fun seal(record: JSONObject): JSONObject {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val ciphertext = encoder.encodeToString(cipher.doFinal(record.toString().toByteArray()))
        val tag = hmac(macKey, ciphertext).joinToString("") { "%02x".format(it) }
        val payload = JSONObject().put("IV", encoder.encodeToString(cipher.iv))
            .put("ciphertext", ciphertext).put("hmac", tag)
        return JSONObject().put("id", record.getString("id")).put("payload", payload.toString())
    }
}
