package org.serene.android

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class SereneFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        (application as SereneApplication).websitePush?.updateToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data.isNotEmpty()) {
            (application as SereneApplication).websitePush?.receive(message.data)
        }
    }
}
