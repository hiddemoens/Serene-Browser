package org.serene.android

import android.app.ActivityManager
import android.app.Application
import android.os.Build
import android.os.Process
import android.util.Log
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailabilityLight
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import org.mozilla.geckoview.GeckoRuntime

class SereneApplication : Application() {
    internal var websitePush: WebsitePush? = null
        private set
    var websitePushAvailable: Boolean = false
        private set

    @get:JvmName("adBlocking")
    internal val adBlocking by lazy { AdBlocking(this) }

    private val browserRuntime = lazy(LazyThreadSafetyMode.NONE) {
        GeckoRuntime.create(this).also {
            adBlocking.install(it)
            it.setWebNotificationDelegate(WebsiteNotifications(this))
            it.webPushController.setDelegate(websitePush?.takeIf { push -> push.isEnabled })
        }
    }

    val runtime: GeckoRuntime get() = browserRuntime.value

    override fun onCreate() {
        super.onCreate()
        if (inMainProcess()) refreshWebsitePush()
    }

    private fun firebaseMessaging(): FirebaseMessaging {
        val options = FirebaseOptions.Builder()
            .setApplicationId(BuildConfig.ZEN_FIREBASE_APP_ID)
            .setApiKey(BuildConfig.ZEN_FIREBASE_API_KEY)
            .setProjectId(BuildConfig.ZEN_FIREBASE_PROJECT_ID)
            .setGcmSenderId(BuildConfig.ZEN_FIREBASE_SENDER_ID)
            .build()
        if (FirebaseApp.getApps(this).none { it.name == FirebaseApp.DEFAULT_APP_NAME }) {
            FirebaseApp.initializeApp(this, options)
        }
        return FirebaseMessaging.getInstance()
    }

    fun refreshWebsitePush(): Boolean {
        val available = BuildConfig.ZEN_PUSH_HOST.isNotEmpty() && try {
            GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(this) == ConnectionResult.SUCCESS
        } catch (_: RuntimeException) {
            false
        } catch (_: LinkageError) {
            false
        }
        try {
            if (available && websitePush == null) websitePush = WebsitePush(this, firebaseMessaging())
            websitePush?.setEnabled(available && BrowserPreferences(this).enabled(WEBSITE_PUSH_PREF, false))
            if (browserRuntime.isInitialized()) {
                runtime.webPushController.setDelegate(websitePush?.takeIf { it.isEnabled })
            }
            websitePushAvailable = available && websitePush != null
            return websitePushAvailable
        } catch (failure: RuntimeException) {
            Log.w("SereneWebPush", failure.javaClass.simpleName)
        } catch (failure: LinkageError) {
            Log.w("SereneWebPush", failure.javaClass.simpleName)
        }
        websitePush = null
        websitePushAvailable = false
        if (browserRuntime.isInitialized()) runtime.webPushController.setDelegate(null)
        return false
    }

    companion object {
        const val WEBSITE_PUSH_PREF = "backgroundWebPush"
    }

    fun clearWebsitePushSubscriptions() = websitePush?.clearSubscriptions()
        ?: org.mozilla.geckoview.GeckoResult.fromValue<Void>(null)

    private fun inMainProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getProcessName()
        } else {
            getSystemService(ActivityManager::class.java).runningAppProcesses
                ?.firstOrNull { it.pid == Process.myPid() }?.processName
        }
        return name == packageName
    }
}
