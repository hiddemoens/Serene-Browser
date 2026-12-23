package org.zenandroid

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
    private val app: ZenApplication,
    private val firebase: FirebaseMessaging,
) : WebPushDelegate {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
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

    fun start() {
        // Fresh installs only register with Firebase when a site subscribes.
        if (firebase.isAutoInitEnabled) {
            firebase.token.addOnSuccessListener(::updateToken)
            firebase.token.addOnFailureListener(::reportFailure)
        }
    }

    fun updateToken(token: String) {
        worker.execute {
            try {
                register(token)
                manager.verifyConnection(false).forEach { subscription ->
                    main.post { app.runtime.webPushController.onSubscriptionChanged(subscription.scope) }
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
            try {
                val message = manager.decrypt(data)
                val bytes = message.result.toByteArray()
                main.post {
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
        val result = GeckoResult<WebPushSubscription>()
        firebase.isAutoInitEnabled = true
        firebase.token.addOnSuccessListener { token ->
            complete(result) {
                register(token)
                val key = appServerKey?.let { Base64.encodeToString(it, BASE64_FLAGS) }.orEmpty()
                manager.subscribe(scope, key).toGecko(scope, appServerKey)
            }
        }.addOnFailureListener { result.completeExceptionally(it) }
        return result
    }

    override fun onGetSubscription(scope: String): GeckoResult<WebPushSubscription> =
        complete(GeckoResult()) { manager.getSubscription(scope)?.toGecko(scope, null) }

    override fun onUnsubscribe(scope: String): GeckoResult<Void> = complete(GeckoResult()) {
        manager.unsubscribe(scope)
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
        Log.w("ZenWebPush", failure.javaClass.simpleName)
    }

    private companion object {
        const val BASE64_FLAGS = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
    }
}
