package com.nexa.ai

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner

class NexaMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        getSharedPreferences("nexa_push", MODE_PRIVATE)
            .edit().putString("fcm_token", token).apply()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        NexaAlerts.ensureChannels(this)
        val kind = message.data["kind"] ?: "message"
        val title = message.data["title"] ?: when (kind) {
            "call" -> "Incoming call"
            "connection" -> "Connection request"
            else -> "Nexa Connect"
        }
        val body = message.data["body"] ?: when (kind) {
            "call" -> "Someone is calling you"
            "connection" -> "You have a new connection request"
            else -> "You have a new message"
        }
        val channel = when (kind) {
            "call" -> "calls"
            "connection" -> "connections"
            else -> "messages"
        }
        NexaAlerts.post(this, channel, title, body)
    }
}
