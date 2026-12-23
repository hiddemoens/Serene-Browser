package org.zenandroid

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class ZenFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        (application as ZenApplication).websitePush?.updateToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data.isNotEmpty()) {
            (application as ZenApplication).websitePush?.receive(message.data)
        }
    }
}
