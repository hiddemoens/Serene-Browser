package org.zenandroid

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import mozilla.appservices.fxaclient.*
import mozilla.components.support.AppServicesInitializer
import mozilla.appservices.remotetabs.RemoteTabRecord
import mozilla.appservices.remotetabs.TabsStore
import mozilla.appservices.sync15.DeviceType
import mozilla.appservices.sync15.EngineChoicesModel
import mozilla.appservices.syncmanager.*
import mozilla.appservices.viaduct.RustHttpConfig
import mozilla.components.lib.fetch.httpurlconnection.HttpURLConnectionClient
import org.json.JSONArray
import java.security.KeyStore
import java.util.concurrent.Executors
import java.util.function.Consumer
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One serialized worker owns account state, native stores and SyncManager. */
class MozillaSync private constructor(private val context: Context) {
    companion object {
        // Firefox Android's public OAuth flow. This fork is independently maintained.
        private const val CLIENT_ID = "a2270f727f45f648"
        private const val REDIRECT = "urn:ietf:wg:oauth:2.0:oob:oauth-redirect-webchannel"
        private const val SYNC = "https://identity.mozilla.com/apps/oldsync"
        private const val KEY_ALIAS = "zen.mozilla.account"
        private var instance: MozillaSync? = null

        @JvmStatic @Synchronized fun get(context: Context): MozillaSync =
            instance ?: MozillaSync(context.applicationContext).also { instance = it }
    }

    data class Page(val title: String, val url: String, val device: String)
    data class Target(val id: String, val name: String)

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("mozilla", Context.MODE_PRIVATE)
    private val deviceName = "Zen Android on " + Build.MODEL
    private var account: FxaClient? = null
    private var tabs: TabsStore? = null
    private var manager: SyncManager? = null
    private var networkingReady = false
    @Volatile var pending = false
        private set

    @Volatile var busy = false
        private set
    @Volatile var pages: List<Page> = loadPages("remote")
        private set
    @Volatile var received: List<Page> = loadPages("received")
        private set
    @Volatile var targets: List<Target> = emptyList()
        private set
    @Volatile var desktopRecords: String? = null
        private set
    @Volatile var desktopAccount: String? = null
        private set
    @Volatile var desktopStatus = prefs.getString("spacesStatus", null) ?: "Tap to sync Spaces separately"
        private set
    val connected get() = prefs.contains("account")
    val lastSync get() = prefs.getLong("lastSync", 0)
    var automatic: Boolean
        get() = prefs.getBoolean("automatic", true)
        set(value) { prefs.edit().putBoolean("automatic", value).apply() }

    private fun run(done: Consumer<String?>, operation: () -> Unit) {
        if (busy) {
            done.accept("Another account operation is running.")
            return
        }
        busy = true
        worker.execute {
            var error: String? = null
            try {
                if (!networkingReady) {
                    AppServicesInitializer.init(AppServicesInitializer.Config(null))
                    RustHttpConfig.setClient(lazy { HttpURLConnectionClient() })
                    networkingReady = true
                }
                operation()
            } catch (failure: Exception) {
                android.util.Log.w("ZenSync", failure.javaClass.simpleName + " " +
                    failure.stackTrace.take(7).joinToString(" ") { it.className + "." + it.methodName + ":" + it.lineNumber })
                error = when (failure) {
                    is SyncFailure -> failure.message
                    is FxaException.Network -> "Could not reach Mozilla. Check your connection."
                    else -> "Mozilla account request failed. Please try again."
                }
            } catch (failure: LinkageError) {
                android.util.Log.e("ZenSync", failure.javaClass.simpleName)
                error = "Mozilla’s native library could not start."
            }
            main.post {
                busy = false
                done.accept(error)
            }
        }
    }

    private class SyncFailure(message: String) : Exception(message)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return generator.generateKey()
    }

    private fun protect(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()), Base64.NO_WRAP)
    }

    private fun reveal(value: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    }

    private fun client(): FxaClient {
        account?.let { return it }
        val saved = prefs.getString("account", null)
        val client = if (saved != null) FxaClient.fromJSONString(reveal(saved))
            else FxaClient(FxaConfig(FxaServer.Release, CLIENT_ID, REDIRECT))
        try {
            client.processEvent(FxaEvent.Initialize(DeviceConfig(deviceName, DeviceType.MOBILE,
                listOf(DeviceCapability.SEND_TAB))))
            account = client
            return client
        } catch (failure: Exception) {
            client.close()
            throw failure
        }
    }

    fun begin(pairingUrl: String?, onUrl: Consumer<String>, done: Consumer<String?>) =
        authorize(pairingUrl, false, onUrl, done)

    fun beginPair(onUrl: Consumer<String>, done: Consumer<String?>) =
        authorize(null, true, onUrl, done)

    private fun authorize(pairingUrl: String?, pairV2: Boolean, onUrl: Consumer<String>,
                          done: Consumer<String?>) = run(done) {
        check(!connected)
        pending = false
        val scopes = listOf("profile", SYNC)
        val event = when {
            pairingUrl != null -> FxaEvent.BeginPairingFlow(pairingUrl, "sync", scopes, "pairing")
            pairV2 -> FxaEvent.BeginOAuthFlow("sync", scopes, "webchannel-pairing")
            else -> FxaEvent.BeginOAuthFlow("sync", scopes, "preferences")
        }
        val state = client().processEvent(event) as? FxaState.Authenticating
            ?: throw SyncFailure("Could not start sign-in.")
        check(Uri.parse(state.oauthUrl).let { it.scheme == "https" && it.host == "accounts.firefox.com" })
        pending = true
        main.post { onUrl.accept(state.oauthUrl) }
    }

    fun complete(code: String, state: String, done: Consumer<String?>) = run(done) {
        check(pending && !connected)
        pending = false
        val client = client()
        try {
            check(client.processEvent(FxaEvent.CompleteOAuthFlow(code, state)) == FxaState.Connected)
            check(client.getAccessToken(SYNC).key != null)
            saveAccount(client)
        } catch (failure: Exception) {
            client.close()
            account = null
            throw failure
        }
    }

    private fun saveAccount(client: FxaClient) {
        check(prefs.edit().putString("account", protect(client.toJSONString())).commit())
    }

    private fun loadPages(name: String): List<Page> {
        val array = runCatching { JSONArray(prefs.getString(name, "[]")) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            array.optJSONArray(i)?.let { Page(it.optString(0), it.optString(1), it.optString(2)) }
        }
    }

    private fun savePages(name: String, list: List<Page>) {
        val array = JSONArray()
        for (page in list) array.put(JSONArray().put(page.title).put(page.url).put(page.device))
        prefs.edit().putString(name, array.toString()).apply()
    }

    fun dismiss(page: Page) {
        received = received - page
        savePages("received", received)
    }

    fun linked(spaceId: String): Boolean {
        val uid = prefs.getString("uid", null) ?: return false
        return spaceId.startsWith(DesktopSpaces.prefix(uid))
    }

    fun merged(count: Int) {
        desktopStatus = when (count) {
            0 -> "Couldn’t read this desktop layout. Tap to retry."
            1 -> "1 Space synced · Tap to refresh"
            else -> "$count Spaces synced · Tap to refresh"
        }
        desktopRecords = null
        prefs.edit().putString("spacesStatus", desktopStatus).apply()
    }

    fun sync(local: List<Page>, localRecords: String, spacesOnly: Boolean, scheduled: Boolean,
             done: Consumer<String?>) = run(done) {
        desktopRecords = null
        desktopAccount = null
        check(connected)
        val client = client()
        val token = client.getAccessToken(SYNC)
        val scopeKey = token.key ?: throw SyncFailure("Mozilla did not grant Sync access.")
        val auth = SyncAuthInfo(scopeKey.kid, token.token, scopeKey.k, client.getTokenServerEndpointURL())
        if (!spacesOnly) syncTabs(client, auth, local, if (scheduled) SyncReason.SCHEDULED else SyncReason.USER)
        desktopStatus = try {
            val uid = client.getProfile().uid
            desktopAccount = uid
            prefs.edit().putString("uid", uid).apply()
            desktopRecords = SpacesStorage(auth).exchange(DesktopSpaces.additions(localRecords, uid))
            "Desktop layout received"
        } catch (unavailable: SpacesStorage.Unavailable) {
            unavailable.message ?: "Desktop Zen → Settings → Sync Settings → Spaces → Sync Now"
        } catch (failure: Exception) {
            "Spaces sync failed. Retry after desktop Zen has synced."
        }
        prefs.edit().putString("spacesStatus", desktopStatus).apply()
        if (!spacesOnly) refreshDevices(client)
        saveAccount(client)
    }

    private fun syncTabs(client: FxaClient, auth: SyncAuthInfo, local: List<Page>, reason: SyncReason) {
        val device = DeviceSettings(client.getCurrentDeviceId(), deviceName, DeviceType.MOBILE, listOf("tabs"))
        val store = tabs ?: TabsStore(context.getDatabasePath("mozilla-tabs.db").absolutePath).also {
            it.registerWithSyncManager()
            tabs = it
        }
        val now = System.currentTimeMillis()
        store.setLocalTabs(local.mapIndexed { index, page ->
            RemoteTabRecord(page.title, listOf(page.url), null, now, index = index.toUInt())
        })
        val engine = manager ?: SyncManager().also { manager = it }
        val result = engine.sync(SyncParams(reason, SyncEngineSelection.Some(listOf("tabs")),
            EngineChoicesModel.Device, emptyMap(), auth, prefs.getString("state", null), device))
        prefs.edit().putString("state", result.persistedState).apply()
        saveAccount(client)
        if (result.status != ServiceStatus.OK || !result.successful.contains("tabs")) {
            throw SyncFailure("Tab sync did not finish. Check your connection and retry.")
        }
        val remote = store.getAll().filter { it.clientId != device.fxaDeviceId }.flatMap { source ->
            source.remoteTabs.mapNotNull { tab ->
                tab.urlHistory.firstOrNull()?.let { Page(tab.title, it, source.clientName) }
            }
        }
        pages = remote
        savePages("remote", pages)
        prefs.edit().putLong("lastSync", now).apply()
    }

    private fun refreshDevices(client: FxaClient) {
        try {
            val arrivals = client.pollDeviceCommands().filterIsInstance<IncomingDeviceCommand.TabReceived>()
                .mapNotNull { cmd ->
                    val entry = cmd.payload.entries.lastOrNull() ?: return@mapNotNull null
                    if (entry.isPrivate) return@mapNotNull null
                    Page(entry.title, entry.url, cmd.sender?.displayName ?: "Another device")
                }
            if (arrivals.isNotEmpty()) {
                received = (arrivals + received).distinct()
                savePages("received", received)
            }
        } catch (_: FxaException) {
            // Device commands can be unavailable while regular Sync still succeeds.
        }
        targets = try {
            client.getDevices(true).filter {
                !it.isCurrentDevice && DeviceCapability.SEND_TAB in it.capabilities
            }.map { Target(it.id, it.displayName) }
        } catch (_: FxaException) { emptyList() }
    }

    fun send(id: String, title: String, url: String, done: Consumer<String?>) = run(done) {
        check(connected)
        val client = client()
        client.sendSingleTab(id, title, url)
        saveAccount(client)
    }

    fun disconnect(done: Consumer<String?>) = run(done) {
        try {
            client().disconnect()
        } finally {
            account?.close()
            account = null
            pending = false
            manager?.close()
            manager = null
            tabs?.close()
            tabs = null
            prefs.edit().clear().commit()
            context.deleteDatabase("mozilla-tabs.db")
            desktopRecords = null
            desktopAccount = null
            desktopStatus = "Enable Spaces sync on desktop Zen"
            received = emptyList()
            pages = emptyList()
            targets = emptyList()
        }
    }
}
