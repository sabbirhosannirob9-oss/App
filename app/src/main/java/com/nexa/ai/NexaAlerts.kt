package com.nexa.ai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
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
    private const val CALL_URI = "call_uri"
    private const val RINGBACK_URI = "ringback_uri"
    private var ringtone: Ringtone? = null

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean(ENABLED, true)
    fun vibrate(context: Context) = prefs(context).getBoolean(VIBRATE, true)
    fun messageUri(context: Context): Uri? = prefs(context).getString(MESSAGE_URI, null)?.let(Uri::parse)
    fun callUri(context: Context): Uri? = prefs(context).getString(CALL_URI, null)?.let(Uri::parse)
    fun ringbackUri(context: Context): Uri? = prefs(context).getString(RINGBACK_URI, null)?.let(Uri::parse)
    fun setEnabled(context: Context, value: Boolean) { prefs(context).edit().putBoolean(ENABLED, value).apply() }
    fun setVibrate(context: Context, value: Boolean) { prefs(context).edit().putBoolean(VIBRATE, value).apply() }
    fun setMessageUri(context: Context, uri: Uri?) { prefs(context).edit().putString(MESSAGE_URI, uri?.toString()).apply() }
    fun setCallUri(context: Context, uri: Uri?) { prefs(context).edit().putString(CALL_URI, uri?.toString()).apply() }
    fun setRingbackUri(context: Context, uri: Uri?) { prefs(context).edit().putString(RINGBACK_URI, uri?.toString()).apply() }

    private fun channelId(context: Context, kind: String): String {
        val uri = if (kind == "calls") callUri(context) else messageUri(context)
        return "nexa_${kind}_${(uri?.toString() ?: "default").hashCode()}_${vibrate(context)}"
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java)
        listOf("messages", "calls", "connections").forEach { kind ->
            val isCall = kind == "calls"
            val uri = (if (isCall) callUri(context) else messageUri(context))
                ?: RingtoneManager.getDefaultUri(if (isCall) RingtoneManager.TYPE_RINGTONE else RingtoneManager.TYPE_NOTIFICATION)
            val attrs = AudioAttributes.Builder()
                .setUsage(if (isCall) AudioAttributes.USAGE_NOTIFICATION_RINGTONE else AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            val channel = NotificationChannel(channelId(context, kind),
                when (kind) { "calls" -> "Incoming calls"; "connections" -> "Connections"; else -> "Messages" },
                NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Nexa Connect $kind alerts"
                setSound(uri, attrs)
                enableVibration(vibrate(context))
            }
            manager.createNotificationChannel(channel)
        }
    }

    fun post(context: Context, kind: String, title: String, body: String) {
        if (!enabled(context)) return
        ensureChannels(context)
        val channelKind = when (kind) { "calls" -> "calls"; "connections" -> "connections"; else -> "messages" }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(context, kind.hashCode(),
            intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(context, channelId(context, channelKind))
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(title).setContentText(body)
            .setContentIntent(pending).setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(if (channelKind == "calls") NotificationCompat.CATEGORY_CALL else NotificationCompat.CATEGORY_MESSAGE)
        runCatching { NotificationManagerCompat.from(context).notify((kind + title).hashCode(), builder.build()) }
    }

    fun startCallTone(context: Context) {
        stopCallTone()
        if (!enabled(context)) return
        val uri = callUri(context) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        ringtone = RingtoneManager.getRingtone(context.applicationContext, uri)?.also {
            if (Build.VERSION.SDK_INT >= 28) it.isLooping = true
            it.play()
        }
    }
    fun startRingbackTone(context: Context) {
        stopCallTone()
        if (!enabled(context)) return
        val uri = ringbackUri(context) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        ringtone = RingtoneManager.getRingtone(context.applicationContext, uri)?.also {
            if (Build.VERSION.SDK_INT >= 28) it.isLooping = true
            it.play()
        }
    }
    fun stopCallTone() { runCatching { ringtone?.stop() }; ringtone = null }
    fun preview(context: Context, uri: Uri?) {
        val selected = uri ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        runCatching { RingtoneManager.getRingtone(context, selected)?.play() }
    }
}