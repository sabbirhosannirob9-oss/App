package com.nexa.ai

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * WebSocket transport for presence, calls and 12-hour server-retained chat.
 */
class SignalingClient(
    private val onEvent: (JSONObject) -> Unit,
    private val onState: (String) -> Unit
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()
    @Volatile private var socket: WebSocket? = null

    fun connect(url: String, id: String, name: String, about: String, accessToken: String, avatarUrl: String = "", gender: String = "", countryCode: String = "", countryName: String = "") {
        close()
        if (!url.startsWith("wss://") && !url.startsWith("ws://")) {
            onState("Invalid signaling URL")
            return
        }
        onState("Connecting…")
        if (accessToken.isBlank()) { onState("Sign in again to connect securely"); return }
        val request = Request.Builder().url(url.trim()).header("Authorization", "Bearer $accessToken").build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onState("Connected")
                webSocket.send(JSONObject()
                    .put("type", "register")
                    .put("profile", JSONObject().put("id", id).put("name", name).put("about", about)
                        .put("avatarUrl", avatarUrl).put("gender", gender)
                        .put("countryCode", countryCode).put("countryName", countryName))
                    .toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { JSONObject(text) }.onSuccess(onEvent)
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                // Binary payloads are not used by the signaling protocol.
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                onState("Disconnecting")
                webSocket.close(code, reason)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onState("Offline")
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onState("Connection failed: ${t.message ?: "network error"}")
            }
        })
    }

    fun send(value: JSONObject): Boolean = socket?.send(value.toString()) == true

    fun registerPushToken(token: String) {
        if (token.isBlank()) return
        send(JSONObject().put("type", "push-token").put("token", token))
    }

    fun syncConnections(userIds: List<String>) {
        val array = org.json.JSONArray()
        userIds.forEach { array.put(it) }
        send(JSONObject().put("type", "sync-connections").put("userIds", array))
    }
    fun setVisibility(online: Boolean) {
        setAppState(if (online) "online" else "away")
    }
    fun setAppState(status: String) {
        if (status != "online" && status != "away") return
        send(JSONObject().put("type", "app-state").put("status", status))
    }
    fun updateProfile(name: String, about: String, avatarUrl: String = "", gender: String = "", countryCode: String = "", countryName: String = "") {
        send(JSONObject().put("type", "profile-update")
            .put("profile", JSONObject().put("name", name).put("about", about).put("avatarUrl", avatarUrl)
                .put("gender", gender).put("countryCode", countryCode).put("countryName", countryName)))
    }
    fun requestConnection(userId: String) {
        send(JSONObject().put("type", "connect-request").put("to", userId))
    }
    fun respondConnection(requestId: String, accept: Boolean) {
        send(JSONObject().put("type", "connect-response")
            .put("requestId", requestId).put("accept", accept))
    }
    fun sendChat(userId: String, text: String): Boolean {
        return send(JSONObject().put("type", "chat").put("to", userId)
            .put("payload", JSONObject().put("text", text)))
    }

    fun sendChatAttachment(userId: String, name: String, mime: String, bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > 3 * 1024 * 1024) return false
        val attachment = JSONObject()
            .put("name", name.take(120))
            .put("mime", mime.take(120))
            .put("base64", Base64.encodeToString(bytes, Base64.NO_WRAP))
        return send(JSONObject().put("type", "chat").put("to", userId)
            .put("payload", JSONObject().put("attachment", attachment)))
    }

    fun requestChatHistory(userId: String): Boolean {
        return send(JSONObject().put("type", "chat-history").put("with", userId))
    }
    fun sendTyping(userId: String, typing: Boolean) {
        send(JSONObject().put("type", "typing").put("to", userId)
            .put("payload", JSONObject().put("isTyping", typing)))
    }
    fun markChatRead(userId: String) {
        send(JSONObject().put("type", "chat-read").put("to", userId))
    }
    fun sendSignal(type: String, userId: String, payload: JSONObject = JSONObject()) {
        send(JSONObject().put("type", type).put("to", userId).put("payload", payload))
    }
    fun close() {
        socket?.close(1000, "User disconnected")
        socket = null
    }
}
