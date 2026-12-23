package org.zenandroid

import android.app.ActivityManager
import android.app.Application
import android.os.Build
import android.os.Process
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import org.mozilla.geckoview.GeckoRuntime

class ZenApplication : Application() {
    internal var websitePush: WebsitePush? = null
        private set

    val runtime: GeckoRuntime by lazy(LazyThreadSafetyMode.NONE) {
        GeckoRuntime.create(this).also {
            it.setWebNotificationDelegate(WebsiteNotifications(this))
            websitePush?.let(it.webPushController::setDelegate)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.ZEN_PUSH_HOST.isEmpty() || !inMainProcess()) return

        val options = FirebaseOptions.Builder()
            .setApplicationId(BuildConfig.ZEN_FIREBASE_APP_ID)
            .setApiKey(BuildConfig.ZEN_FIREBASE_API_KEY)
            .setProjectId(BuildConfig.ZEN_FIREBASE_PROJECT_ID)
            .setGcmSenderId(BuildConfig.ZEN_FIREBASE_SENDER_ID)
            .build()
        if (FirebaseApp.getApps(this).none { it.name == FirebaseApp.DEFAULT_APP_NAME }) {
            FirebaseApp.initializeApp(this, options)
        }
        websitePush = WebsitePush(this, FirebaseMessaging.getInstance()).also { it.start() }
    }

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
