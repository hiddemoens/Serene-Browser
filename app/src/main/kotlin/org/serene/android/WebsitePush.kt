package org.serene.android

import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import com.google.firebase.messaging.FirebaseMessaging
import mozilla.appservices.push.BridgeType
import mozilla.appservices.push.PushConfiguration
import mozilla.appservices.push.PushHttpProtocol
import mozilla.appservices.push.PushManager
import mozilla.appservices.push.SubscriptionResponse
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.WebPushDelegate
import org.mozilla.geckoview.WebPushSubscription
import java.io.File
import java.util.concurrent.Executors

/** Gecko owns site permission and service workers. Mozilla's push library owns the wire protocol and keys. */
internal class WebsitePush(
    private val app: SereneApplication,
    private val firebase: FirebaseMessaging,
) : WebPushDelegate {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile var isEnabled = false
        private set
    private var currentToken: String? = null
    private val manager: PushManager by lazy(LazyThreadSafetyMode.NONE) {
        MozillaSync.get(app).initialize()
        PushManager(
            PushConfiguration(
                serverHost = BuildConfig.ZEN_PUSH_HOST,
                httpProtocol = PushHttpProtocol.HTTPS,
                bridgeType = BridgeType.FCM,
                senderId = BuildConfig.ZEN_PUSH_ROUTE,
                databasePath = File(app.filesDir, "website-push.sqlite").absolutePath,
                verifyConnectionRateLimiter = null,
            ),
        )
    }

    fun setEnabled(enabled: Boolean) {
        val changed = isEnabled != enabled
        isEnabled = enabled
        if (!enabled) {
            firebase.isAutoInitEnabled = false
        } else if (changed && File(app.filesDir, "website-push.sqlite").isFile) {
            firebase.isAutoInitEnabled = true
            firebase.token.addOnSuccessListener(::updateToken).addOnFailureListener(::reportFailure)
        }
    }

    fun updateToken(token: String) {
        worker.execute {
            if (!isEnabled) return@execute
            try {
                register(token)
                manager.verifyConnection(false).forEach { subscription ->
                    main.post {
                        if (isEnabled) app.runtime.webPushController.onSubscriptionChanged(subscription.scope)
                    }
                }
            } catch (failure: Exception) {
                reportFailure(failure)
            }
        }
    }

    private fun register(token: String) {
        if (currentToken != token) {
            manager.update(token)
            currentToken = token
        }
    }

    fun receive(data: Map<String, String>) {
        worker.execute {
            if (!isEnabled) return@execute
            try {
                val message = manager.decrypt(data)
                val bytes = message.result.toByteArray()
                main.post {
                    if (!isEnabled) return@post
                    val controller = app.runtime.webPushController
                    if (bytes.isEmpty()) controller.onPushEvent(message.scope)
                    else controller.onPushEvent(message.scope, bytes)
                }
            } catch (failure: Exception) {
                reportFailure(failure)
            }
        }
    }

    override fun onSubscribe(scope: String, appServerKey: ByteArray?): GeckoResult<WebPushSubscription> {
        if (!isEnabled) return GeckoResult.fromValue(null)
        val result = GeckoResult<WebPushSubscription>()
        firebase.token.addOnSuccessListener { token ->
            complete(result) {
                if (!isEnabled) return@complete null
                register(token)
                val key = appServerKey?.let { Base64.encodeToString(it, BASE64_FLAGS) }.orEmpty()
                val subscription = manager.subscribe(scope, key).toGecko(scope, appServerKey)
                main.post {
                    if (isEnabled) firebase.isAutoInitEnabled = true
                }
                subscription.takeIf { isEnabled }
            }
        }.addOnFailureListener { result.completeExceptionally(it) }
        return result
    }

    override fun onGetSubscription(scope: String): GeckoResult<WebPushSubscription> =
        complete(GeckoResult()) {
            if (isEnabled) manager.getSubscription(scope)?.toGecko(scope, null) else null
        }

    override fun onUnsubscribe(scope: String): GeckoResult<Void> = complete(GeckoResult()) {
        manager.unsubscribe(scope)
        null
    }

    fun clearSubscriptions(): GeckoResult<Void> = complete(GeckoResult()) {
        if (File(app.filesDir, "website-push.sqlite").isFile) {
            manager.unsubscribeAll()
            firebase.isAutoInitEnabled = false
        }
        null
    }

    private fun <T> complete(result: GeckoResult<T>, operation: () -> T?): GeckoResult<T> {
        worker.execute {
            try {
                result.complete(operation())
            } catch (failure: Exception) {
                reportFailure(failure)
                result.completeExceptionally(failure)
            }
        }
        return result
    }

    private fun SubscriptionResponse.toGecko(scope: String, appServerKey: ByteArray?): WebPushSubscription =
        WebPushSubscription(
            scope,
            subscriptionInfo.endpoint,
            appServerKey,
            Base64.decode(subscriptionInfo.keys.p256dh, BASE64_FLAGS),
            Base64.decode(subscriptionInfo.keys.auth, BASE64_FLAGS),
        )

    private fun reportFailure(failure: Exception) {
        Log.w("SereneWebPush", failure.javaClass.simpleName)
    }

    private companion object {
        const val BASE64_FLAGS = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
    }
}
