package com.nexa.ai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

object NexaAlerts {
    private const val PREFS = "nexa_alert_preferences"
    private const val ENABLED = "enabled"
    private const val VIBRATE = "vibrate"
    private const val MESSAGE_URI = "message_uri"
    private const val CONNECTION_URI = "connection_uri"
    private const val VOICE_CALL_URI = "voice_call_uri"
    private const val VIDEO_CALL_URI = "video_call_uri"
    private const val LEGACY_CALL_URI = "call_uri"
    private const val RINGBACK_URI = "ringback_uri"
    private var ringtone: Ringtone? = null
    private var callPlayer: MediaPlayer? = null
    private val rampHandler = Handler(Looper.getMainLooper())

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun resourceUri(context: Context, resourceId: Int): Uri =
        Uri.parse("android.resource://${context.packageName}/$resourceId")

    fun enabled(context: Context) = prefs(context).getBoolean(ENABLED, true)
    fun vibrate(context: Context) = prefs(context).getBoolean(VIBRATE, true)

    fun messageUri(context: Context): Uri =
        prefs(context).getString(MESSAGE_URI, null)?.let(Uri::parse)
            ?: resourceUri(context, R.raw.nexa_message_notification)
    fun connectionUri(context: Context): Uri =
        prefs(context).getString(CONNECTION_URI, null)?.let(Uri::parse)
            ?: resourceUri(context, R.raw.nexa_connection_request)
    fun voiceCallUri(context: Context): Uri =
        prefs(context).getString(VOICE_CALL_URI, null)?.let(Uri::parse)
            ?: prefs(context).getString(LEGACY_CALL_URI, null)?.let(Uri::parse)
            ?: resourceUri(context, R.raw.nexa_incoming_voice_call)
    fun videoCallUri(context: Context): Uri =
        prefs(context).getString(VIDEO_CALL_URI, null)?.let(Uri::parse)
            ?: resourceUri(context, R.raw.nexa_incoming_video_call)
    fun ringbackUri(context: Context): Uri =
        prefs(context).getString(RINGBACK_URI, null)?.let(Uri::parse)
            ?: resourceUri(context, R.raw.nexa_outgoing_ringback)

    fun hasCustomMessage(context: Context) = prefs(context).contains(MESSAGE_URI)
    fun hasCustomConnection(context: Context) = prefs(context).contains(CONNECTION_URI)
    fun hasCustomVoiceCall(context: Context) = prefs(context).contains(VOICE_CALL_URI) || prefs(context).contains(LEGACY_CALL_URI)
    fun hasCustomVideoCall(context: Context) = prefs(context).contains(VIDEO_CALL_URI)
    fun hasCustomRingback(context: Context) = prefs(context).contains(RINGBACK_URI)

    fun setEnabled(context: Context, value: Boolean) { prefs(context).edit().putBoolean(ENABLED, value).apply() }
    fun setVibrate(context: Context, value: Boolean) { prefs(context).edit().putBoolean(VIBRATE, value).apply() }
    fun setMessageUri(context: Context, uri: Uri?) { prefs(context).edit().putString(MESSAGE_URI, uri?.toString()).apply() }
    fun setConnectionUri(context: Context, uri: Uri?) { prefs(context).edit().putString(CONNECTION_URI, uri?.toString()).apply() }
    fun setVoiceCallUri(context: Context, uri: Uri?) { prefs(context).edit().putString(VOICE_CALL_URI, uri?.toString()).apply() }
    fun setVideoCallUri(context: Context, uri: Uri?) { prefs(context).edit().putString(VIDEO_CALL_URI, uri?.toString()).apply() }
    fun setCallUri(context: Context, uri: Uri?) { setVoiceCallUri(context, uri) }
    fun setRingbackUri(context: Context, uri: Uri?) { prefs(context).edit().putString(RINGBACK_URI, uri?.toString()).apply() }

    private fun uriFor(context: Context, kind: String): Uri = when (kind) {
        "messages" -> messageUri(context)
        "connections" -> connectionUri(context)
        "video_calls" -> videoCallUri(context)
        "calls" -> voiceCallUri(context)
        else -> messageUri(context)
    }

    private fun channelId(context: Context, kind: String): String {
        val uri = uriFor(context, kind)
        return "nexa_${kind}_${uri.toString().hashCode()}_${vibrate(context)}_v3"
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java)
        listOf("messages", "connections", "calls", "video_calls").forEach { kind ->
            val isCall = kind == "calls" || kind == "video_calls"
            val attrs = AudioAttributes.Builder()
                .setUsage(if (isCall) AudioAttributes.USAGE_NOTIFICATION_RINGTONE else AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            val channel = NotificationChannel(
                channelId(context, kind),
                when (kind) {
                    "calls" -> "Incoming voice calls"
                    "video_calls" -> "Incoming video calls"
                    "connections" -> "Connection requests"
                    else -> "Messages"
                },
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Nexa Connect $kind alerts"
                setSound(if (isCall) null else uriFor(context, kind), attrs)
                enableVibration(vibrate(context))
            }
            manager.createNotificationChannel(channel)
        }
    }

    fun post(context: Context, kind: String, title: String, body: String) {
        if (!enabled(context)) return
        ensureChannels(context)
        val channelKind = when (kind) {
            "calls", "voice_calls" -> "calls"
            "video_calls" -> "video_calls"
            "connections" -> "connections"
            else -> "messages"
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context, kind.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(context, channelId(context, channelKind))
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(title).setContentText(body)
            .setContentIntent(pending).setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(if (channelKind == "calls" || channelKind == "video_calls")
                NotificationCompat.CATEGORY_CALL else NotificationCompat.CATEGORY_MESSAGE)
        runCatching {
            NotificationManagerCompat.from(context).notify((kind + title).hashCode(), builder.build())
        }
    }

    private fun playSoftLoop(context: Context, uri: Uri) {
        stopCallTone()
        if (!enabled(context)) return
        runCatching {
            val player = MediaPlayer()
            callPlayer = player
            player.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            player.setDataSource(context.applicationContext, uri)
            player.isLooping = true
            player.setVolume(0f, 0f)
            player.setOnPreparedListener { ready ->
                if (callPlayer !== ready) { ready.release(); return@setOnPreparedListener }
                ready.start()
                rampVolume(ready, 0.02f)
            }
            player.setOnErrorListener { failed, _, _ ->
                if (callPlayer === failed) callPlayer = null
                failed.release()
                true
            }
            player.prepareAsync()
        }
    }

    private fun rampVolume(player: MediaPlayer, volume: Float) {
        rampHandler.postDelayed({
            if (callPlayer === player && runCatching { player.isPlaying }.getOrDefault(false)) {
                val next = (volume + 0.025f).coerceAtMost(0.22f)
                runCatching { player.setVolume(next, next) }
                if (next < 0.22f) rampVolume(player, next)
            }
        }, 260L)
    }

    fun startCallTone(context: Context, video: Boolean = false) {
        playSoftLoop(context, if (video) videoCallUri(context) else voiceCallUri(context))
    }

    fun startRingbackTone(context: Context) {
        playSoftLoop(context, ringbackUri(context))
    }

    fun stopCallTone() {
        runCatching { ringtone?.stop() }
        ringtone = null
        rampHandler.removeCallbacksAndMessages(null)
        runCatching { callPlayer?.stop(); callPlayer?.release() }
        callPlayer = null
    }

    fun preview(context: Context, uri: Uri?) {
        val selected = uri ?: messageUri(context)
        runCatching { RingtoneManager.getRingtone(context, selected)?.play() }
    }
}