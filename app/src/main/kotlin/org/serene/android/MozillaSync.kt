package org.serene.android

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import mozilla.appservices.fxaclient.*
import mozilla.appservices.db_crypto.KeyManager
import mozilla.appservices.db_crypto.createKey
import mozilla.appservices.logins.DatabaseLoginsStorage
import mozilla.appservices.logins.Login
import mozilla.appservices.logins.LoginEntry
import org.mozilla.geckoview.Autocomplete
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
        private const val PASSWORD_DB = "mozilla-logins.sqlite"
        private const val ADDRESS_KEY = "wrappedAddressKey"
        private const val LOGIN_KEY = "wrappedLoginKey"
        private const val KEY_ALIAS = "zen.mozilla.account"
        private var instance: MozillaSync? = null

        @JvmStatic @Synchronized fun get(context: Context): MozillaSync =
            instance ?: MozillaSync(context.applicationContext).also { instance = it }
    }

    data class Page(val title: String, val url: String, val device: String)
    data class LibraryItem(val guid: String, val title: String, val url: String, val folder: String,
                           val mobileId: String? = null)
    data class Target(val id: String, val name: String)
    data class SavedLogin(val id: String, val origin: String, val username: String, val realm: String?)

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("mozilla", Context.MODE_PRIVATE)
    private val library = SyncLibrary(context, prefs)
    private val deviceName = context.getString(R.string.browser_name) + " on " + Build.MODEL
    private var account: FxaClient? = null
    private var addresses: SyncAddresses? = null
    private var logins: DatabaseLoginsStorage? = null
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
    @Volatile var desktopAcknowledged: String? = null
        private set
    @Volatile var desktopStatus = prefs.getString("spacesStatus", null) ?: "Tap to sync Spaces separately"
        private set
    val connected get() = prefs.contains("account")
    val addressesEnabled get() = connected && prefs.getBoolean("addresses", prefs.contains(ADDRESS_KEY))
    val addressesStatus get() = if (!addressesEnabled) "Off · Fill contact and shipping details"
        else prefs.getString("addressesStatus", null) ?: "On · Waiting for first sync"
    val passwordsEnabled get() = connected && prefs.getBoolean("passwords", prefs.contains(LOGIN_KEY))
    val passwordsStatus get() = if (!passwordsEnabled) "Off · Use saved logins from desktop Zen"
        else prefs.getString("passwordsStatus", null) ?: "On · Waiting for first sync"
    val bookmarksEnabled get() = connected && prefs.getBoolean("bookmarks", false)
    val historyEnabled get() = connected && prefs.getBoolean("history", false)
    @Volatile var bookmarks: List<LibraryItem> = emptyList()
        private set
    @Volatile var history: List<LibraryItem> = emptyList()
        private set
    @Volatile var bookmarksRefreshed = false
        private set
    @Volatile var removedBookmarks: Set<String> = emptySet()
        private set
    val lastSync get() = prefs.getLong("lastSync", 0)
    var automatic: Boolean
        get() = prefs.getBoolean("automatic", true)
        set(value) { prefs.edit().putBoolean("automatic", value).apply() }

    @Synchronized internal fun initialize() {
        if (!networkingReady) {
            AppServicesInitializer.init(AppServicesInitializer.Config(null))
            RustHttpConfig.setClient(lazy { HttpURLConnectionClient() })
            networkingReady = true
        }
    }

    private fun run(done: Consumer<String?>, operation: () -> Unit) {
        if (busy) {
            done.accept("Another account operation is running.")
            return
        }
        busy = true
        worker.execute {
            var error: String? = null
            try {
                initialize()
                operation()
            } catch (failure: Exception) {
                android.util.Log.w("SereneSync", failure.javaClass.simpleName + " " +
                    failure.stackTrace.take(7).joinToString(" ") { it.className + "." + it.methodName + ":" + it.lineNumber })
                error = when (failure) {
                    is SyncFailure -> failure.message
                    is FxaException.Network -> "Could not reach Mozilla. Check your connection."
                    else -> "Mozilla account request failed. Please try again."
                }
            } catch (failure: LinkageError) {
                android.util.Log.e("SereneSync", failure.javaClass.simpleName)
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

    private fun storageSecret(preference: String, database: String): String {
        prefs.getString(preference, null)?.let { return reveal(it) }
        check(!context.getDatabasePath(database).exists())
        val secret = createKey()
        check(prefs.edit().putString(preference, protect(secret)).commit())
        return secret
    }

    // Only the serialized account worker opens, syncs or removes the local login store.
    private fun loginStore(): DatabaseLoginsStorage {
        check(passwordsEnabled)
        initialize()
        logins?.let { return it }
        val secret = storageSecret(LOGIN_KEY, PASSWORD_DB)
        val manager = object : KeyManager {
            override fun getKey() = secret.toByteArray()
        }
        val storage = DatabaseLoginsStorage(context.getDatabasePath(PASSWORD_DB).absolutePath, manager)
        try {
            storage.registerWithSyncManager()
            logins = storage
            return storage
        } catch (failure: Exception) {
            storage.close()
            throw failure
        }
    }

    private fun clearPasswords() {
        prefs.edit().remove(LOGIN_KEY).remove("passwordsStatus").commit()
        val storage = logins
        logins = null
        try {
            storage?.close()
        } finally {
            context.deleteDatabase(PASSWORD_DB)
        }
    }

    fun setPasswords(enabled: Boolean, done: Consumer<String?>) = run(done) {
        check(connected)
        if (!enabled) {
            check(prefs.edit().putBoolean("passwords", false).commit())
            clearPasswords()
        } else if (!passwordsEnabled) {
            clearPasswords()
            check(prefs.edit().putBoolean("passwords", true).commit())
            try {
                loginStore()
            } catch (_: Exception) {
                prefs.edit().putBoolean("passwords", false).commit()
                clearPasswords()
                throw SyncFailure("Could not open encrypted password storage.")
            }
        }
    }

    private fun addressStore(): SyncAddresses {
        check(addressesEnabled)
        initialize()
        return addresses ?: SyncAddresses(context, storageSecret(ADDRESS_KEY, SyncAddresses.DB))
            .also { addresses = it }
    }

    private fun clearAddresses() {
        prefs.edit().remove(ADDRESS_KEY).remove("addressesStatus").commit()
        val storage = addresses
        addresses = null
        try { storage?.close() } finally { context.deleteDatabase(SyncAddresses.DB) }
    }

    fun setAddresses(enabled: Boolean, done: Consumer<String?>) = run(done) {
        check(connected)
        if (!enabled) {
            check(prefs.edit().putBoolean("addresses", false).commit())
            clearAddresses()
        } else if (!addressesEnabled) {
            clearAddresses()
            check(prefs.edit().putBoolean("addresses", true).commit())
            try {
                addressStore()
            } catch (_: Exception) {
                prefs.edit().putBoolean("addresses", false).commit()
                clearAddresses()
                throw SyncFailure("Could not open address storage.")
            }
        }
    }

    fun fetchAddresses(done: Consumer<Array<Autocomplete.Address>>) {
        worker.execute {
            val result = try { addressStore().all() } catch (_: Exception) { emptyArray() }
            main.post { done.accept(if (addressesEnabled) result else emptyArray()) }
        }
    }

    fun saveAddress(address: Autocomplete.Address, done: Consumer<Boolean>) {
        worker.execute {
            val success = try {
                addressStore().save(address)
                prefs.edit().putString("addressesStatus", "On · Changes waiting to sync").apply()
                true
            } catch (_: Exception) { false }
            main.post { done.accept(success) }
        }
    }

    private var savedCards: SavedCards? = null

    private fun cardStore(create: Boolean): SavedCards? {
        savedCards?.let { return it }
        val local = context.getSharedPreferences("saved-cards", Context.MODE_PRIVATE)
        val wrapped = local.getString("key", null) ?: if (create) {
            protect(createKey()).also { check(local.edit().putString("key", it).commit()) }
        } else return null
        initialize()
        return SavedCards(context, reveal(wrapped)).also { savedCards = it }
    }

    fun cardCandidates(done: Consumer<Array<Autocomplete.CreditCard>>) {
        worker.execute {
            val result = try { cardStore(false)?.candidates() } catch (_: Exception) { null }
            main.post { done.accept(result ?: emptyArray()) }
        }
    }

    fun resolveCard(id: String, done: Consumer<Autocomplete.CreditCard?>) {
        worker.execute {
            val result = try { cardStore(false)?.get(id) } catch (_: Exception) { null }
            main.post { done.accept(result) }
        }
    }

    fun saveCard(card: Autocomplete.CreditCard, done: Consumer<Boolean>) {
        worker.execute {
            val success = try {
                checkNotNull(cardStore(true)).save(card)
                true
            } catch (_: Exception) { false }
            main.post { done.accept(success) }
        }
    }

    fun removeCard(id: String, done: Consumer<Boolean>) {
        worker.execute {
            val success = try { cardStore(false)?.remove(id) == true } catch (_: Exception) { false }
            main.post { done.accept(success) }
        }
    }

    fun loginUsed(guid: String, origin: String) {
        worker.execute {
            if (passwordsEnabled) try {
                val store = loginStore()
                if (store.get(guid)?.origin == origin) store.touch(guid)
            } catch (_: Exception) {
                // A concurrent sync may have removed the login.
            }
        }
    }

    fun fetchLogins(origin: String, done: Consumer<Array<Autocomplete.LoginEntry>>) {
        val domain = Uri.parse(origin).host ?: return done.accept(emptyArray())
        worker.execute {
            val matches = try {
                if (!passwordsEnabled) emptyArray() else loginStore()
                    .getByBaseDomain(domain)
                    .filter { it.httpRealm == null && LoginPrompts.matches(origin, it.origin, it.formActionOrigin) }
                    .map { autocompleteLogin(it) }.toTypedArray()
            } catch (_: Exception) {
                emptyArray()
            }
            main.post { done.accept(if (passwordsEnabled) matches else emptyArray()) }
        }
    }

    private fun autocompleteLogin(login: Login) = Autocomplete.LoginEntry.Builder()
        .guid(login.id).origin(login.origin).formActionOrigin(login.formActionOrigin)
        .username(login.username).password(login.password).build()

    fun resolveLoginForFill(origin: String, suggestion: Autocomplete.LoginEntry,
                            done: Consumer<Autocomplete.LoginEntry?>) {
        worker.execute {
            val current = try {
                if (!passwordsEnabled) null else suggestion.guid?.let { loginStore().get(it) }?.takeIf {
                    it.username == suggestion.username && it.httpRealm == null && it.password.isNotEmpty() &&
                        LoginPrompts.matches(origin, it.origin, it.formActionOrigin)
                }?.let { autocompleteLogin(it) }
            } catch (_: Exception) {
                null
            }
            main.post { done.accept(if (passwordsEnabled) current else null) }
        }
    }

    fun listSavedLogins(done: Consumer<List<SavedLogin>?>) {
        worker.execute {
            val entries = try {
                if (!passwordsEnabled) emptyList() else loginStore().list()
                    .map { SavedLogin(it.id, it.origin, it.username, it.httpRealm) }
                    .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, SavedLogin::origin)
                        .thenBy(String.CASE_INSENSITIVE_ORDER, SavedLogin::username))
            } catch (_: Exception) {
                null
            }
            main.post { done.accept(if (passwordsEnabled) entries else emptyList()) }
        }
    }

    fun readSavedPassword(id: String, done: Consumer<String?>) {
        worker.execute {
            val password = try {
                if (passwordsEnabled) loginStore().get(id)?.password else null
            } catch (_: Exception) {
                null
            }
            main.post { done.accept(if (passwordsEnabled) password else null) }
        }
    }

    fun saveLogin(login: Autocomplete.LoginEntry, done: Consumer<Boolean>) {
        worker.execute {
            val success = try {
                val origin = checkNotNull(LoginPrompts.httpsOrigin(login.origin))
                check(login.httpRealm == null && login.password.isNotEmpty() &&
                    LoginPrompts.matches(origin, login.origin, login.formActionOrigin))
                val entry = LoginEntry(origin, null, LoginPrompts.httpsOrigin(login.formActionOrigin).orEmpty(),
                    "", "", login.password, login.username.orEmpty())
                loginStore().addOrUpdate(entry)
                markPasswordChanges()
                true
            } catch (_: Exception) { false }
            main.post { done.accept(success) }
        }
    }

    fun addSavedLogin(website: String, username: String, password: String, done: Consumer<String?>) {
        changeSavedLogin(done) { store ->
            val origin = checkNotNull(LoginPrompts.httpsOrigin(website))
            val entry = LoginEntry(origin, null, "", "", "", password, username)
            store.add(entry)
        }
    }

    fun updateSavedLogin(saved: SavedLogin, previousPassword: String, username: String, password: String,
                         done: Consumer<String?>) {
        changeSavedLogin(done) { store ->
            val current = store.get(saved.id)
            if (current == null || current.origin != saved.origin || current.httpRealm != saved.realm ||
                current.username != saved.username || current.password != previousPassword) {
                throw SyncFailure("This login changed. Reopen Saved passwords and try again.")
            }
            if (current.username != username || current.password != password) {
                store.update(current.id, LoginEntry(current.origin, current.httpRealm, current.formActionOrigin,
                    current.usernameField, current.passwordField, password, username))
            }
        }
    }

    private fun changeSavedLogin(done: Consumer<String?>, change: (DatabaseLoginsStorage) -> Unit) {
        val key = prefs.getString(LOGIN_KEY, null)
        worker.execute {
            val error = try {
                check(key != null && prefs.getString(LOGIN_KEY, null) == key)
                change(loginStore())
                markPasswordChanges()
                null
            } catch (failure: SyncFailure) {
                failure.message
            } catch (_: mozilla.appservices.logins.LoginsApiException.InvalidRecord) {
                "Could not save this login. Check for an existing login with the same website and username."
            } catch (_: Exception) {
                "Could not save this login."
            }
            main.post { done.accept(error) }
        }
    }

    private fun markPasswordChanges() {
        prefs.edit().putString("passwordsStatus", "On · Changes waiting to sync").apply()
    }

    fun libraryStatus(history: Boolean): String {
        val name = if (history) "history" else "bookmarks"
        if (!prefs.getBoolean(name, false)) return if (history) "Off · Share new visits" else "Off · Share bookmarks"
        return prefs.getString(name + "Status", null) ?: "On · Waiting for first sync"
    }

    fun setLibrary(isHistory: Boolean, enabled: Boolean, done: Consumer<String?>) = run(done) {
        check(connected)
        val name = if (isHistory) "history" else "bookmarks"
        if (enabled) library.open()
        check(prefs.edit().putBoolean(name, enabled).remove(name + "Status").commit())
        if (!enabled) {
            if (isHistory) history = emptyList() else {
                bookmarks = emptyList()
                removedBookmarks = emptySet()
            }
        }
    }

    // Queue mutations behind any active sync instead of dropping changes while busy.
    private fun libraryTask(isHistory: Boolean, done: Consumer<Boolean>?, task: () -> Unit) {
        fun enabled() = if (isHistory) historyEnabled else bookmarksEnabled
        if (!enabled()) return
        worker.execute {
            if (!enabled()) return@execute
            val success = try {
                initialize()
                task()
                true
            } catch (_: Exception) {
                val key = if (isHistory) "historyStatus" else "bookmarksStatus"
                prefs.edit().putString(key, "On · Could not update local sync storage").apply()
                false
            }
            if (done != null) main.post { done.accept(success) }
        }
    }

    fun loadLibrary(isHistory: Boolean, done: Consumer<Boolean>) = libraryTask(isHistory, done) {
        if (isHistory) history = library.recent() else bookmarks = library.bookmarks()
    }

    fun visited(title: String, url: String) {
        val at = System.currentTimeMillis()
        libraryTask(true, null) { library.visit(title, url, at) }
    }

    fun forget(url: String?, done: Consumer<Boolean>) = libraryTask(true, done) {
        library.forget(url)
        history = library.recent()
    }

    @JvmName("editMobile")
    internal fun editMobile(item: WorkspaceStore.Shortcut, title: String?, first: Boolean,
                            done: Consumer<Boolean>) = libraryTask(false, done) {
        library.editMobile(item, title, first)
        if (!first && title == null) bookmarks = bookmarks.filterNot { it.mobileId == item.id() }
    }

    fun editBookmark(guid: String, title: String?, done: Consumer<Boolean>) = libraryTask(false, done) {
        library.edit(guid, title, false)
        bookmarks = library.bookmarks()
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
            check(prefs.edit()
                .putString("account", protect(client.toJSONString()))
                .putBoolean("bookmarks", true)
                .putBoolean("history", true)
                .putBoolean("passwords", true)
                .putBoolean("addresses", true)
                .commit())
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

    val desktopUid get() = if (connected) prefs.getString("uid", null) else null

    fun merged(count: Int) {
        desktopStatus = when (count) {
            0 -> "Couldn’t read this desktop layout. Tap to retry."
            1 -> "1 Space synced · Tap to refresh"
            else -> "$count Spaces synced · Tap to refresh"
        }
        desktopRecords = null
        desktopAcknowledged = null
        prefs.edit().putString("spacesStatus", desktopStatus).apply()
    }

    @JvmName("sync")
    internal fun sync(local: List<Page>, mobile: List<WorkspaceStore.Shortcut>, localLayout: DesktopLayoutSync.Snapshot?,
                      layoutBaseline: String,
                      spacesOnly: Boolean, scheduled: Boolean, done: Consumer<String?>) = run(done) {
        desktopRecords = null
        desktopAccount = null
        desktopAcknowledged = null
        bookmarksRefreshed = false
        check(connected)
        val client = client()
        val token = client.getAccessToken(SYNC)
        val scopeKey = token.key ?: throw SyncFailure("Mozilla did not grant Sync access.")
        val auth = SyncAuthInfo(scopeKey.kid, token.token, scopeKey.k, client.getTokenServerEndpointURL())
        removedBookmarks = emptySet()
        val failures = if (spacesOnly) emptyList() else syncEngines(client, auth, local, mobile,
            if (scheduled) SyncReason.SCHEDULED else SyncReason.USER)
        desktopStatus = try {
            val uid = client.getProfile().uid
            desktopAccount = uid
            prefs.edit().putString("uid", uid).apply()
            val exchange = SpacesStorage(auth).exchange(localLayout?.takeIf { it.account() == uid }, layoutBaseline)
            desktopRecords = exchange.records
            desktopAcknowledged = exchange.acknowledged
            "Desktop layout synced"
        } catch (unavailable: SpacesStorage.Unavailable) {
            unavailable.message ?: "Desktop Zen → Settings → Sync Settings → Spaces → Sync Now"
        } catch (failure: Exception) {
            "Spaces sync failed. Retry after desktop Zen has synced."
        }
        prefs.edit().putString("spacesStatus", desktopStatus).apply()
        if (!spacesOnly) refreshDevices(client)
        saveAccount(client)
        if (failures.isNotEmpty()) throw SyncFailure("Could not sync ${failures.joinToString()}. Tap Sync now to retry.")
    }

    private fun syncEngines(client: FxaClient, auth: SyncAuthInfo, local: List<Page>,
                            mobile: List<WorkspaceStore.Shortcut>, reason: SyncReason): List<String> {
        val engines = mutableListOf("tabs")
        val failures = mutableListOf<String>()
        fun prepare(name: String, enabled: Boolean, open: () -> Unit) {
            if (!enabled) return
            try {
                open()
                engines.add(name)
            } catch (_: Exception) {
                failures.add(name)
                prefs.edit().putString(name + "Status", "On · Could not prepare sync storage").apply()
            }
        }
        prepare("passwords", passwordsEnabled) { loginStore() }
        prepare("addresses", addressesEnabled) { addressStore() }
        prepare("bookmarks", bookmarksEnabled) {
            library.open()
            library.importMobile(mobile)
        }
        prepare("history", historyEnabled) { library.open() }
        val device = DeviceSettings(client.getCurrentDeviceId(), deviceName, DeviceType.MOBILE, engines)
        val store = tabs ?: TabsStore(context.getDatabasePath("mozilla-tabs.db").absolutePath).also {
            it.registerWithSyncManager()
            tabs = it
        }
        val now = System.currentTimeMillis()
        store.setLocalTabs(local.mapIndexed { index, page ->
            RemoteTabRecord(page.title, listOf(page.url), null, now, index = index.toUInt())
        })
        val engine = manager ?: SyncManager().also { manager = it }
        val result = try {
            engine.sync(SyncParams(reason, SyncEngineSelection.Some(engines),
                EngineChoicesModel.Device, emptyMap(), auth, prefs.getString("state", null), device))
        } catch (failure: Exception) {
            for (name in engines - "tabs") prefs.edit().putString(name + "Status", "On · Sync interrupted").apply()
            throw failure
        }
        prefs.edit().putString("state", result.persistedState).apply()
        saveAccount(client)
        for (name in engines - "tabs") {
            val status = if (name !in result.successful) {
                failures.add(name)
                "On · Sync failed. Tap Sync now to retry."
            } else try {
                when (name) {
                    "addresses" -> "On · ${addressStore().count()} saved addresses"
                    "passwords" -> "On · ${loginStore().count()} saved logins"
                    "bookmarks" -> {
                        val (tree, removed) = library.reconcile(mobile)
                        bookmarks = tree
                        removedBookmarks = removed
                        bookmarksRefreshed = true
                        "On · ${bookmarks.size} web bookmarks"
                    }
                    else -> {
                        history = library.recent()
                        "On · History synced"
                    }
                }
            } catch (_: Exception) {
                failures.add(name)
                "On · Could not read synced data"
            }
            prefs.edit().putString(name + "Status", status).apply()
        }
        if (result.status != ServiceStatus.OK || !result.successful.contains("tabs")) {
            return failures + "tabs"
        }
        val remote = store.getAll().filter { it.clientId != device.fxaDeviceId }.flatMap { source ->
            source.remoteTabs.mapNotNull { tab ->
                tab.urlHistory.firstOrNull()?.let { Page(tab.title, it, source.clientName) }
            }
        }
        pages = remote
        savePages("remote", pages)
        prefs.edit().putLong("lastSync", now).apply()
        return failures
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
            library.disconnect()
            history = emptyList()
            bookmarks = emptyList()
            removedBookmarks = emptySet()
            prefs.edit().clear().commit()
            try { clearPasswords() } finally { clearAddresses() }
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
