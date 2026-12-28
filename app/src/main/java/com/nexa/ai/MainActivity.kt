package com.nexa.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.net.Uri
import android.Manifest
import android.provider.Settings
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import android.media.MediaRecorder
import android.location.LocationManager
import android.location.Geocoder
import java.util.Locale
import android.location.Location
import android.location.LocationListener
import android.media.MediaPlayer
import java.io.File
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import com.google.firebase.messaging.FirebaseMessaging
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner

private val Ink = Color(0xFF080D17)
private val Panel = Color(0xFF121C2B)
private val Panel2 = Color(0xFF1B2A3E)
private val Aqua = Color(0xFFB45CFF)
private val Violet = Color(0xFF742BFF)
private val Muted = Color(0xFF91A0B5)

private data class Contact(val id: String, val name: String, val about: String = "", val presence: String = "offline", val avatarUrl: String = "", val gender: String = "", val age: Int = 0, val genderVerified: Boolean = false, val locationVerified: Boolean = false, val countryCode: String = "", val countryName: String = "")
private data class ChatMessage(val body: String, val mine: Boolean, val imageBytes: ByteArray? = null, val voiceBytes: ByteArray? = null, val timestamp: Long = System.currentTimeMillis(), val messageId: String = "", val mimeType: String = "", val status: String = "sent", val translatedBody: String? = null)

private object LocalProfile {
    private const val PREFS = "nexa_local_profile"
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun isReady(context: Context) = prefs(context).getBoolean("ready", false)
    fun id(context: Context) = prefs(context).getString("id", "") ?: ""
    fun name(context: Context) = prefs(context).getString("name", "") ?: ""
    fun about(context: Context) = prefs(context).getString("about", "") ?: ""
    fun gender(context: Context) = prefs(context).getString("gender", "Prefer not to say") ?: "Prefer not to say"
    fun age(context: Context) = prefs(context).getInt("age", 18)
    fun avatar(context: Context) = prefs(context).getString("avatar_url", "") ?: ""
    fun countryCode(context: Context) = prefs(context).getString("country_code", "") ?: ""
    fun countryName(context: Context) = prefs(context).getString("country_name", "") ?: ""
    fun translationLanguage(context: Context) = prefs(context).getString("translation_language", "") ?: ""
    fun saveTranslationLanguage(context: Context, code: String) { prefs(context).edit().putString("translation_language", code).apply() }
    fun saveCountry(context: Context, code: String, country: String) { prefs(context).edit().putString("country_code", code.uppercase(Locale.ROOT)).putString("country_name", country).apply() }
    fun isDiscoverable(context: Context) = prefs(context).getBoolean("discoverable", true)
    fun saveDiscoverable(context: Context, visible: Boolean) { prefs(context).edit().putBoolean("discoverable", visible).apply() }
    private const val DEFAULT_SERVER_URL = "wss://nexa-connect-signaling.onrender.com/signal"
    fun serverUrl(context: Context) = (prefs(context).getString("server_url", "") ?: "").ifBlank { DEFAULT_SERVER_URL }
    fun saveServerUrl(context: Context, url: String) { prefs(context).edit().putString("server_url", url.trim()).apply() }
    fun bindAuthIdentity(context: Context, userId: String) {
        if (userId.isBlank()) return
        val store = prefs(context)
        val previousOwner = store.getString("auth_user_id", "") ?: ""
        val editor = store.edit()
        if (previousOwner.isNotBlank() && previousOwner != userId) editor.clear()
        editor.putString("auth_user_id", userId).putString("id", userId).apply()
    }
    fun save(context: Context, name: String, about: String, gender: String = "Prefer not to say", age: Int = 18, avatarUrl: String = "") {
        prefs(context).edit().putBoolean("ready", true)
            .putString("id", NexaAuth.userId(context).ifBlank { id(context).ifBlank { UUID.randomUUID().toString() } })
            .putString("name", name.trim()).putString("about", about.trim())
            .putString("gender", gender).putInt("age", age).putString("avatar_url", avatarUrl).apply()
    }
    fun contacts(context: Context): List<Contact> {
        val raw = prefs(context).getString("contacts", "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                Contact(item.optString("id"), item.optString("name"), item.optString("about"), gender = item.optString("gender"), age = item.optInt("age"))
            }
        }.getOrDefault(emptyList())
    }
    fun saveContacts(context: Context, contacts: List<Contact>) {
        val array = JSONArray()
        contacts.forEach { c ->
            array.put(JSONObject().put("id", c.id).put("name", c.name).put("about", c.about).put("gender", c.gender).put("age", c.age))
        }
        prefs(context).edit().putString("contacts", array.toString()).apply()
    }
}

class MainActivity : ComponentActivity() {
    companion object { var pendingAuthCallback by mutableStateOf<Uri?>(null) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingAuthCallback = intent?.data
        NexaAlerts.ensureChannels(this)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4101)
        }
        setContent { NexaAuthGate { onSignedOut -> NexaMainApp(onSignedOut) } }
    }
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingAuthCallback = intent.data
    }
}

@Composable
private fun NexaMainApp(onSignedOut: () -> Unit) {
    val context = LocalContext.current
    LocalProfile.bindAuthIdentity(context, NexaAuth.userId(context))
    var profileReady by remember { mutableStateOf(LocalProfile.isReady(context)) }
    var profileName by remember { mutableStateOf(LocalProfile.name(context)) }
    var profileAbout by remember { mutableStateOf(LocalProfile.about(context)) }
    var profileGender by remember { mutableStateOf(LocalProfile.gender(context)) }
    var profileAge by remember { mutableIntStateOf(LocalProfile.age(context)) }
    var profileAvatar by remember { mutableStateOf(LocalProfile.avatar(context)) }
    var profileSaving by remember { mutableStateOf(false) }
    var profileSaveError by remember { mutableStateOf("") }
    var online by remember { mutableStateOf(LocalProfile.isDiscoverable(context)) }
    var verifiedOnly by remember { mutableStateOf(false) }
    var dark by remember { mutableStateOf(true) }
    var tab by remember { mutableStateOf("Discover") }
    var genderFilter by remember { mutableStateOf("Everyone") }
    var selectedContact by remember { mutableStateOf<Contact?>(null) }
    var contacts by remember { mutableStateOf(LocalProfile.contacts(context)) }
    var serverUrl by remember { mutableStateOf(LocalProfile.serverUrl(context)) }
    var signalState by remember { mutableStateOf("Not connected") }
    var verificationStatuses by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var verificationMessage by remember { mutableStateOf("") }
    val activeUsers = remember { mutableStateListOf<Contact>() }
    val incomingRequests = remember { mutableStateListOf<Pair<String, Contact>>() }
    val liveMessages = remember { mutableStateMapOf<String, androidx.compose.runtime.snapshots.SnapshotStateList<ChatMessage>>() }
    val typingUsers = remember { mutableStateMapOf<String, Boolean>() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val signalingRef = remember { arrayOfNulls<SignalingClient>(1) }
    var lastBackPressAt by remember { mutableLongStateOf(0L) }
    BackHandler(enabled = true) {
        when {
            selectedContact != null -> selectedContact = null
            tab != "Discover" -> tab = "Discover"
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressAt < 2000L) {
                    (context as? ComponentActivity)?.finish()
                } else {
                    lastBackPressAt = now
                    Toast.makeText(context, "Press back again to exit", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Gender verification must capture a fresh selfie from the camera, not open the gallery.
    val genderEvidencePicker = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) {
            verificationMessage = "Uploading private camera photo for manual review…"
            Thread {
                val result = runCatching {
                    val evidenceBytes = compressVerificationBitmap(bitmap)
                    val path = NexaAuth.uploadVerificationEvidence(context, evidenceBytes, "gender")
                    NexaAuth.submitVerificationRequest(context, "gender", path,
                        JSONObject().put("declaredGender", profileGender).put("capture_source", "camera"))
                    NexaAuth.verificationStatuses(context)
                }
                bitmap.recycle()
                mainHandler.post {
                    result.onSuccess { verificationStatuses = it; verificationMessage = "Camera selfie submitted for manual gender review." }
                        .onFailure { verificationMessage = it.message ?: "Gender verification submission failed." }
                }
            }.start()
        } else {
            verificationMessage = "Camera capture cancelled. Tap Verify to try again."
        }
    }
    val locationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true || grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true) {
            verificationMessage = "Checking your approximate location…"
            val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            var finished = false
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (finished) return
                    finished = true
                    runCatching { manager.removeUpdates(this) }
                    // Android 9+ exposes mock-provider metadata. This is a useful
                    // fraud signal, not a cryptographic guarantee against spoofing.
                    if (location.isFromMockProvider) {
                        verificationMessage = "Mock location detected. Disable mock-location apps and try again."
                        return
                    }
                    if (!location.hasAccuracy() || location.accuracy > 2000f ||
                        System.currentTimeMillis() - location.time !in 0..120000L) {
                        verificationMessage = "Location is too inaccurate or outdated. Try again outdoors."
                        return
                    }
                    Thread {
                        val result = runCatching {
                            @Suppress("DEPRECATION")
                            val country = Geocoder(context, Locale.getDefault())
                                .getFromLocation(location.latitude, location.longitude, 1)?.firstOrNull()
                            val countryCode = country?.countryCode?.uppercase(Locale.ROOT)
                                .orEmpty().takeIf { it.matches(Regex("[A-Z]{2}")) }.orEmpty()
                            val countryName = country?.countryName.orEmpty()
                            if (countryCode.isBlank()) throw IOException("Could not determine your country from GPS. Try again in an open area.")
                            LocalProfile.saveCountry(context, countryCode, countryName)
                            if (LocalProfile.isReady(context)) {
                                NexaAuth.upsertProfile(context, profileName, profileAbout, profileGender, profileAge,
                                    profileAvatar, online, countryCode, countryName)
                            }
                            // A fresh, accurate, non-mock GPS fix verifies location automatically.
                            // No admin review request is created for GPS.
                            NexaAuth.saveAutomaticLocationVerification(context, countryCode, countryName)
                            NexaAuth.verificationStatuses(context)
                        }
                        mainHandler.post {
                            result.onSuccess { verificationStatuses = it; verificationMessage = "GPS location verified automatically. No admin review needed." }
                                .onFailure { verificationMessage = it.message ?: "Location verification failed." }
                        }
                    }.start()
                }
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
                @Deprecated("Deprecated in Android")
                override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
            }
            try {
                val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
                    .filter { manager.isProviderEnabled(it) }
                if (providers.isEmpty()) {
                    verificationMessage = "Location is switched off. Android requires you to enable it; opening the system location controls…"
                    // Android does not allow apps to silently switch GPS on. Show the
                    // system location panel where the user can enable it without hunting
                    // through the full Settings app.
                    runCatching {
                        val panelIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                        } else {
                            Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                        }
                        context.startActivity(panelIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                } else {
                    // Prefer a fresh cached fix first; GPS can take a long time to acquire indoors.
                    val cached = providers.mapNotNull { provider ->
                        runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
                    }.filter { it.hasAccuracy() && it.accuracy <= 2000f &&
                        System.currentTimeMillis() - it.time in 0..120000L && !it.isFromMockProvider }
                        .maxByOrNull { it.time }
                    if (cached != null) {
                        listener.onLocationChanged(cached)
                    } else {
                        providers.forEach { provider ->
                            runCatching { manager.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper()) }
                        }
                        mainHandler.postDelayed({
                            if (!finished) {
                                finished = true
                                runCatching { manager.removeUpdates(listener) }
                                verificationMessage = "No recent GPS/network fix yet. Move near a window or outdoors and retry."
                            }
                        }, 30000L)
                    }
                }
            } catch (_: SecurityException) {
                verificationMessage = "Location permission is required."
            }
        } else {
            verificationMessage = "Location permission was not granted."
        }
    }
    LaunchedEffect(profileReady) {
        if (profileReady) {
            val result = runCatching { withContext(Dispatchers.IO) { NexaAuth.verificationStatuses(context) } }
            result.onSuccess { verificationStatuses = it }
        }
    }
    val signaling = remember {
        SignalingClient(
            onEvent = { event -> mainHandler.post {
                when (event.optString("type")) {
                    "registered" -> {
                        signalState = "Connected"
                        signalingRef[0]?.syncConnections(contacts.map { it.id })
                        FirebaseMessaging.getInstance().token
                            .addOnSuccessListener { token -> signalingRef[0]?.registerPushToken(token) }
                    }
                    "presence-list" -> {
                        val existingProfiles = activeUsers.associateBy { it.id }
                        activeUsers.clear()
                        val users = event.optJSONArray("users") ?: JSONArray()
                        for (i in 0 until users.length()) {
                            val item = users.optJSONObject(i) ?: continue
                            val id = item.optString("id")
                            val old = existingProfiles[id]
                            activeUsers.add(Contact(id, item.optString("name"), item.optString("about"), item.optString("status", "online"),
                                item.optString("avatarUrl").ifBlank { old?.avatarUrl.orEmpty() }, item.optString("gender").ifBlank { old?.gender.orEmpty() }, old?.age ?: 0,
                                countryCode = item.optString("countryCode").ifBlank { old?.countryCode.orEmpty() }, countryName = item.optString("countryName").ifBlank { old?.countryName.orEmpty() }))
                        }
                    }
                    "incoming-connect-request" -> {
                        val user = event.optJSONObject("user") ?: return@post
                        val requester = Contact(user.optString("id"), user.optString("name"), user.optString("about"))
                        incomingRequests.add(event.optString("requestId") to requester)
                        NexaAlerts.post(context, "connections", "Connection request", "${requester.name} wants to connect with you")
                    }
                    "connection-established" -> {
                        val user = event.optJSONObject("user") ?: return@post
                        val contact = Contact(user.optString("id"), user.optString("name"), user.optString("about"))
                        if (contacts.none { it.id == contact.id }) {
                            contacts = contacts + contact
                            LocalProfile.saveContacts(context, contacts)
                        }
                        incomingRequests.removeAll { it.second.id == contact.id }
                    }
                    "typing" -> {
                        val from = event.optString("from")
                        val payload = event.optJSONObject("payload") ?: JSONObject()
                        typingUsers[from] = payload.optBoolean("isTyping")
                    }
                    "chat-read" -> {
                        val ids = event.optJSONArray("ids") ?: JSONArray()
                        for (i in 0 until ids.length()) {
                            val id = ids.optString(i)
                            liveMessages.values.forEach { list ->
                                val index = list.indexOfFirst { it.messageId == id }
                                if (index >= 0) list[index] = list[index].copy(status = "read")
                            }
                        }
                    }
                    "chat-delivered" -> {
                        val id = event.optString("id")
                        liveMessages.values.forEach { list ->
                            val index = list.indexOfFirst { it.messageId == id }
                            if (index >= 0 && list[index].status != "read") list[index] = list[index].copy(status = "delivered")
                        }
                    }
                    "chat" -> {
                        val from = event.optString("from")
                        val payload = event.optJSONObject("payload") ?: return@post
                        val attachment = payload.optJSONObject("attachment")
                        val mime = attachment?.optString("mime").orEmpty()
                        val bytes = attachment?.optString("base64")?.takeIf { it.isNotBlank() }?.let {
                            runCatching { android.util.Base64.decode(it, android.util.Base64.DEFAULT) }.getOrNull()
                        }
                        val body = payload.optString("text").ifBlank {
                            attachment?.optString("name").orEmpty().ifBlank { "Attachment" }
                        }
                        val incomingId = event.optString("id")
                        val incomingList = liveMessages.getOrPut(from) { mutableStateListOf() }
                        incomingList.add(ChatMessage(body, false,
                            if (mime.startsWith("image/")) bytes else null,
                            if (mime.startsWith("audio/")) bytes else null,
                            messageId = incomingId, mimeType = mime,
                            status = if (selectedContact?.id == from) "read" else event.optString("status", "delivered")))
                        val targetLanguage = LocalProfile.translationLanguage(context)
                        if (targetLanguage.isNotBlank() && mime.isBlank() && body.isNotBlank()) {
                            Thread {
                                val translated = NexaAuth.translateIncoming(context, body, targetLanguage, LocalProfile.serverUrl(context))
                                if (!translated.isNullOrBlank()) mainHandler.post {
                                    val current = liveMessages[from]
                                    val index = current?.indexOfFirst { it.messageId == incomingId } ?: -1
                                    if (index >= 0) current?.set(index, current[index].copy(translatedBody = translated))
                                }
                            }.start()
                        }
                        if (selectedContact?.id == from) signalingRef[0]?.markChatRead(from)
                        val sender = contacts.firstOrNull { it.id == from }?.name ?: "New message"
                        if (selectedContact?.id != from) NexaAlerts.post(context, "messages", sender, body)
                    }
                    "chat-sent" -> {
                        val id = event.optString("id")
                        val peerId = event.optString("to")
                        liveMessages[peerId]?.lastOrNull()?.let { last ->
                            if (last.messageId.isBlank()) {
                                val index = liveMessages[peerId]?.lastIndex ?: -1
                                if (index >= 0) liveMessages[peerId]?.set(index, last.copy(messageId = id, status = event.optString("status", "sent")))
                            }
                        }
                    }
                    "chat-history" -> {
                        val peerId = event.optString("with")
                        val rows = event.optJSONArray("messages") ?: JSONArray()
                        val list = liveMessages.getOrPut(peerId) { mutableStateListOf() }
                        list.clear()
                        for (i in 0 until rows.length()) {
                            val row = rows.optJSONObject(i) ?: continue
                            val payload = row.optJSONObject("payload") ?: JSONObject()
                            val attachment = payload.optJSONObject("attachment")
                            val mime = attachment?.optString("mime").orEmpty()
                            val bytes = attachment?.optString("base64")?.takeIf { it.isNotBlank() }?.let {
                                runCatching { android.util.Base64.decode(it, android.util.Base64.DEFAULT) }.getOrNull()
                            }
                            val body = payload.optString("text").ifBlank {
                                attachment?.optString("name").orEmpty().ifBlank { "Attachment" }
                            }
                            list.add(ChatMessage(body, row.optString("sender_id") == LocalProfile.id(context),
                                if (mime.startsWith("image/")) bytes else null,
                                if (mime.startsWith("audio/")) bytes else null,
                                messageId = row.optString("id"), mimeType = mime, status = row.optString("status", "sent")))
                        }
                    }
                    "connect-request-declined" -> signalState = "Connection request declined"
                    "peer-offline" -> signalState = "That person is offline"
                    "error" -> signalState = event.optString("code", "Signaling error")
                }
            } },
            onState = { state -> mainHandler.post {
                signalState = state
                if (state == "Offline" || state.startsWith("Connection failed")) liveMessages.values.forEach { it.clear() }
            } }
        ).also { signalingRef[0] = it }
    }
    var onboardingStep by remember { mutableStateOf(0) }
    val activeIds = activeUsers.map { it.id }.distinct()
    LaunchedEffect(activeIds) {
        if (activeIds.isNotEmpty()) {
            val presenceSnapshot = activeUsers.associateBy { it.id }
            val profiles = runCatching {
                withContext(Dispatchers.IO) { NexaAuth.discoverProfiles(context, activeIds) }
            }.getOrDefault(emptyList())
            val profilesById = profiles.associateBy { it.id }
            // Keep the live presence entries visible while profile metadata is loading or unavailable.
            // A failed/empty Supabase profile lookup must never erase a user who is online on signaling.
            val enriched = activeIds.mapNotNull { id ->
                val live = presenceSnapshot[id] ?: return@mapNotNull null
                val profile = profilesById[id]
                if (profile == null) live else Contact(
                    profile.id, profile.name.ifBlank { live.name }, profile.about.ifBlank { live.about },
                    live.presence, profile.avatarUrl.ifBlank { live.avatarUrl }, profile.gender.ifBlank { live.gender },
                    profile.age.takeIf { it > 0 } ?: live.age, profile.genderVerified, profile.locationVerified,
                    profile.countryCode.ifBlank { live.countryCode }, profile.countryName.ifBlank { live.countryName }
                )
            }
            if (enriched.isNotEmpty()) {
                activeUsers.clear()
                activeUsers.addAll(enriched)
            }
        }
    }

    DisposableEffect(signaling) {
        val lifecycle = ProcessLifecycleOwner.get().lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (profileReady && online) signaling.setAppState("online")
                Lifecycle.Event.ON_STOP -> if (profileReady) signaling.setAppState("away")
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); signaling.close() }
    }
    LaunchedEffect(selectedContact?.id) {
        selectedContact?.let { peer ->
            signaling.requestChatHistory(peer.id)
        }
    }
    LaunchedEffect(profileReady, serverUrl, profileName, profileAbout) {
        if (profileReady && serverUrl.isNotBlank()) {
            LocalProfile.saveServerUrl(context, serverUrl)
            Thread {
                // Refresh the Supabase session before opening the authenticated socket.
                if (NexaAuth.refreshToken(context).isNotBlank()) runCatching { NexaAuth.refresh(context) }
                val token = NexaAuth.accessToken(context)
                mainHandler.post {
                    if (token.isNotBlank()) {
                        signaling.connect(serverUrl, LocalProfile.id(context), profileName, profileAbout, token, profileAvatar, profileGender, LocalProfile.countryCode(context), LocalProfile.countryName(context))
                    } else {
                        signalState = "Sign in again to reconnect securely"
                    }
                }
            }.start()
        }
    }
    LaunchedEffect(online) { if (profileReady) signaling.setAppState(if (online) "online" else "away") }

    val bg = if (dark) Ink else Color(0xFFF3F6FA)
    val panel = if (dark) Panel else Color.White
    val fg = if (dark) Color(0xFFF4F7FC) else Color(0xFF172033)
    val secondary = if (dark) Muted else Color(0xFF68758A)

    MaterialTheme(colorScheme = if (dark) darkColorScheme(
        background = bg, surface = panel, onBackground = fg, onSurface = fg,
        primary = Aqua, secondary = Violet
    ) else lightColorScheme(
        background = bg, surface = panel, onBackground = fg, onSurface = fg,
        primary = Color(0xFF087F78), secondary = Color(0xFF6554C0)
    )) {
        if (!profileReady) {
            if (onboardingStep < 3) IntroScreen(
                page = onboardingStep,
                onContinue = { onboardingStep = (onboardingStep + 1).coerceAtMost(3) },
                onSkip = { onboardingStep = 3 },
                fg = fg, muted = secondary, dark = dark
            ) else ProfileSetupScreen(
                fg = fg, muted = secondary, panel = panel, saving = profileSaving,
                saveError = profileSaveError,
                verificationStatuses = verificationStatuses,
                verificationMessage = verificationMessage,
                onGenderVerification = { genderEvidencePicker.launch(null) },
                onLocationVerification = { locationPermissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
                onBack = { onboardingStep = 2 },
                onSave = { name, about, gender, age, avatarUri, selectedPreset ->
                    profileSaveError = ""
                    profileSaving = true
                    Thread {
                        val result = runCatching {
                            val avatarUrl = when {
                                avatarUri != null -> NexaAuth.uploadAvatar(context, compressAvatar(context, avatarUri))
                                else -> "nexa-avatar://$selectedPreset"
                            }
                            NexaAuth.upsertProfile(context, name, about, gender, age, avatarUrl, true, LocalProfile.countryCode(context), LocalProfile.countryName(context))
                            LocalProfile.save(context, name, about, gender, age, avatarUrl)
                            avatarUrl
                        }
                        mainHandler.post {
                            profileSaving = false
                            result.onSuccess { avatarUrl ->
                                profileName = name.trim(); profileAbout = about.trim()
                                profileGender = gender; profileAge = age; profileAvatar = avatarUrl
                                profileReady = true
                            }.onFailure { profileSaveError = it.message ?: "Could not save your profile. Please try again." }
                        }
                    }.start()
                }
            )
        } else {
            Scaffold(
                containerColor = bg,
                bottomBar = {
                    if (selectedContact == null) NavigationBar(containerColor = panel) {
                        val items = listOf(
                            Triple("Discover", Icons.Default.Explore, "Discover"),
                            Triple("Chats", Icons.Default.ChatBubbleOutline, "Chats"),
                            Triple("Connections", Icons.Default.PeopleAlt, "Connections"),
                            Triple("Me", Icons.Default.PersonOutline, "Profile")
                        )
                        items.forEach { item ->
                            NavigationBarItem(
                                selected = tab == item.first,
                                onClick = {
    if (item.first == "Discover" && tab == "Discover" && selectedContact == null) {
        // Re-register the current session to receive a fresh presence-list.
        Thread {
            val token = NexaAuth.accessToken(context)
            mainHandler.post {
                if (token.isNotBlank() && serverUrl.isNotBlank()) {
                    activeUsers.clear()
                    signaling.connect(serverUrl, LocalProfile.id(context), profileName, profileAbout, token)
                } else {
                    signalState = "Sign in again to refresh online people"
                }
            }
        }.start()
    } else {
        tab = item.first
    }
},
                                icon = { Icon(item.second, contentDescription = item.third) },
                                label = { Text(item.third, fontSize = 10.sp, fontWeight = if (tab == item.first) FontWeight.SemiBold else FontWeight.Normal) }
                            )
                        }
                    }
                }
            ) { padding ->
                if (selectedContact != null) {
                    ChatScreen(
                        contact = selectedContact!!, fg = fg, muted = secondary, panel = panel,
                        messages = liveMessages.getOrPut(selectedContact!!.id) { mutableStateListOf() },
                        isPeerTyping = typingUsers[selectedContact!!.id] == true,
                        onTyping = { typing -> signaling.sendTyping(selectedContact!!.id, typing) },
                        onSendFile = { name, mime, bytes ->
                            val peerId = selectedContact!!.id
                            if (signaling.sendChatAttachment(peerId, name, mime, bytes)) {
                                liveMessages.getOrPut(peerId) { mutableStateListOf() }
                                    .add(ChatMessage(if (mime.startsWith("audio/")) "Voice message" else name, true,
                                        if (mime.startsWith("image/")) bytes else null,
                                        if (mime.startsWith("audio/")) bytes else null, mimeType = mime))
                            } else signalState = "Could not send attachment. Check connection, storage setup and 3 MB size limit."
                        },
                        onSend = { message ->
                            val peerId = selectedContact!!.id
                            if (signaling.sendChat(peerId, message)) {
                                liveMessages.getOrPut(peerId) { mutableStateListOf() }.add(ChatMessage(message, true))
                            } else signalState = "Message could not be sent. Check your connection."
                        },
                        onBack = { signaling.sendTyping(selectedContact!!.id, false); selectedContact = null }
                    )
                } else when (tab) {
                     "Chats" -> InboxScreen(
                        contacts = contacts, messages = liveMessages.mapValues { it.value.toList() }, fg = fg, muted = secondary, panel = panel,
                        onOpen = { selectedContact = it }, padding = padding
                    )
                    "Connections" -> ConnectionsScreen(
                        contacts = contacts, requests = incomingRequests.toList(), fg = fg, muted = secondary, panel = panel,
                        onAccept = { request -> signaling.respondConnection(request.first, true) },
                        onReject = { request -> signaling.respondConnection(request.first, false); incomingRequests.remove(request) },
                        onOpen = { selectedContact = it },
                        onRemove = {
                            contacts = contacts.filterNot { c -> c.id == it.id }
                            LocalProfile.saveContacts(context, contacts)
                        },
                        padding = padding
                    )
                    "Me" -> ProfileScreen(
                        name = profileName, about = profileAbout, gender = profileGender, age = profileAge,
                        avatarUrl = profileAvatar, online = online, onSignedOut = onSignedOut,
                        dark = dark, fg = fg, muted = secondary, panel = panel,
                        verifiedOnly = verifiedOnly, onVerifiedOnlyChange = { verifiedOnly = it },
                        onOnlineChange = { visible ->
                            online = visible
                            LocalProfile.saveDiscoverable(context, visible)
                            Thread {
                                runCatching { NexaAuth.upsertProfile(context, profileName, profileAbout, profileGender, profileAge, profileAvatar, visible, LocalProfile.countryCode(context), LocalProfile.countryName(context)) }
                            }.start()
                        },
                        onDarkChange = { dark = it },
                        serverUrl = serverUrl, signalState = signalState,
                        onServerUrlChange = { serverUrl = it; LocalProfile.saveServerUrl(context, it) },
                        onDisconnect = { signaling.close(); signalState = "Offline" },
                        onSave = { name, about, gender, age, avatarUri, presetAvatar ->
                            Thread {
                                val result = runCatching {
                                    val avatarUrl = when { avatarUri != null -> NexaAuth.uploadAvatar(context, compressAvatar(context, avatarUri)); presetAvatar != null -> "nexa-avatar://$presetAvatar"; else -> profileAvatar }
                                    NexaAuth.upsertProfile(context, name, about, gender, age, avatarUrl, online, LocalProfile.countryCode(context), LocalProfile.countryName(context))
                                    LocalProfile.save(context, name, about, gender, age, avatarUrl)
                                    avatarUrl
                                }
                                mainHandler.post {
                                    result.onSuccess { avatarUrl ->
                                        profileName = name; profileAbout = about; profileGender = gender
                                        profileAge = age; profileAvatar = avatarUrl
                                        signaling.updateProfile(name, about, avatarUrl, gender, LocalProfile.countryCode(context), LocalProfile.countryName(context))
                                    }
                                }
                            }.start()
                        },
                        onGenderVerification = { genderEvidencePicker.launch(null) },
                        onLocationVerification = {
                            val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                            val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                            if (fine || coarse) {
                                locationPermissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                            } else {
                                locationPermissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                            }
                        },
                        verificationStatuses = verificationStatuses,
                        verificationMessage = verificationMessage,
                        padding = padding
                    )
                    else -> ActiveScreen(
                        name = profileName, online = online, fg = fg, muted = secondary,
                        panel = panel, padding = padding, users = activeUsers.toList(),
                        signalState = signalState, genderFilter = genderFilter, verifiedOnly = verifiedOnly,
                        onGenderFilterChange = { genderFilter = it },
                        onConnect = { signaling.requestConnection(it.id) },
                        onOnlineChange = { online = it }
                    )
                }
            }
        }
    }
}

private fun compressAvatar(context: Context, uri: Uri): ByteArray {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val boundsStream = context.contentResolver.openInputStream(uri)
        ?: throw IllegalArgumentException("Could not read selected avatar")
    boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalArgumentException("Invalid image")
    var sample = 1
    while (bounds.outWidth / sample > 640 || bounds.outHeight / sample > 640) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IllegalArgumentException("Could not decode selected avatar")
    val output = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output)
    bitmap.recycle()
    return output.toByteArray()
}

private fun compressVerificationBitmap(source: Bitmap): ByteArray {
    val maxSide = 1600f
    val ratio = minOf(1f, maxSide / maxOf(source.width, source.height).toFloat())
    val bitmap = if (ratio < 1f) Bitmap.createScaledBitmap(source, (source.width * ratio).toInt().coerceAtLeast(1),
        (source.height * ratio).toInt().coerceAtLeast(1), true) else source
    val output = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output)
    if (bitmap !== source) bitmap.recycle()
    val bytes = output.toByteArray()
    if (bytes.size > 5 * 1024 * 1024) throw IllegalArgumentException("Verification image must be under 5 MB")
    return bytes
}

private fun compressVerificationEvidence(context: Context, uri: Uri): ByteArray {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        ?: throw IllegalArgumentException("Could not read verification image")
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalArgumentException("Invalid verification image")
    var sample = 1
    while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IllegalArgumentException("Could not decode verification image")
    val output = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output)
    bitmap.recycle()
    val bytes = output.toByteArray()
    if (bytes.size > 5 * 1024 * 1024) throw IllegalArgumentException("Verification image must be under 5 MB")
    return bytes
}

@Composable
private fun NetworkPhoto(url: String, modifier: Modifier, contentDescription: String? = null) {
    var bitmap by remember(url) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(url) {
        bitmap = if (url.isBlank()) null else withContext(Dispatchers.IO) {
            runCatching { URL(url).openConnection().apply { connectTimeout = 5000; readTimeout = 5000 }.getInputStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
        }
    }
    if (bitmap != null) Image(bitmap!!.asImageBitmap(), contentDescription, modifier = modifier, contentScale = ContentScale.Crop)
}
@Composable
private fun CountryFlag(countryCode: String, size: Dp = 22.dp) {
    val code = countryCode.lowercase(Locale.ROOT)
    if (code.matches(Regex("[a-z]{2}"))) {
        NetworkPhoto("https://flagcdn.com/w80/$code.png", Modifier.size(size).clip(RoundedCornerShape(4.dp)), "Country flag")
    }
}
@Composable
private fun AvatarView(url: String, name: String, size: Dp, localUri: Uri? = null, gender: String = "") {
    val context = LocalContext.current
    val female = gender.equals("Woman", true)
    val male = gender.equals("Man", true)
    val base = if (female) Color(0xFFB52B91) else if (male) Color(0xFF2379C9) else Violet
    val accent = if (female) Color(0xFFFF91C8) else if (male) Color(0xFF70D8FF) else Aqua
    Box(Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(base, accent))),
        contentAlignment = Alignment.Center) {
        if (localUri != null) {
            var localBitmap by remember(localUri) { mutableStateOf<Bitmap?>(null) }
            LaunchedEffect(localUri) { localBitmap = withContext(Dispatchers.IO) { runCatching { localUri.let { uri -> android.graphics.BitmapFactory.decodeStream(context.contentResolver.openInputStream(uri)) } }.getOrNull() } }
            if (localBitmap != null) Image(localBitmap!!.asImageBitmap(), "Selected avatar", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(Icons.Default.Person, null, tint = Color.White, modifier = Modifier.size(size * 0.62f))
        } else if (url.startsWith("nexa-avatar://")) {
            val preset = url.substringAfter("nexa-avatar://").toIntOrNull()?.coerceIn(1, 16) ?: 1
            NexaPresetAvatar(preset, Modifier.fillMaxSize())
        } else if (url.isNotBlank()) {
            NetworkPhoto(url, Modifier.fillMaxSize().clip(CircleShape), "Profile avatar")
        } else {
            Icon(Icons.Default.Person, contentDescription = if (female) "Female avatar" else if (male) "Male avatar" else "Profile avatar",
                tint = Color.White, modifier = Modifier.size(size * 0.62f))
        }
    }
}

@Composable
private fun IntroScreen(page: Int, onContinue: () -> Unit, onSkip: () -> Unit, fg: Color, muted: Color, dark: Boolean) {
    val titles = listOf("Nexa Connect", "Chat Freely", "Discover People")
    val subtitles = listOf(
        "Meet new people, make real connections in a secure and private way.",
        "Send text, share images and voice messages instantly.",
        "Share private voice messages with your connections."
    )
    val details = listOf(
        "Discover • Connect • Chat",
        "Text • Images • Voice messages",
        "Voice notes • Private chat"
    )
    val icons = listOf(Icons.Default.PeopleAlt, Icons.Default.Forum, Icons.Default.Explore)
    Box(Modifier.fillMaxSize().background(
        Brush.verticalGradient(listOf(Color(0xFF09051B), Color(0xFF10052A), Color(0xFF050713)))
    ).padding(horizontal = 26.dp, vertical = 30.dp)) {
        Column(Modifier.align(Alignment.Center).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(150.dp).clip(RoundedCornerShape(42.dp)).background(
                Brush.linearGradient(listOf(Color(0xFFB000FF), Color(0xFF4B16FF), Color(0xFF172DFF)))
            ), Alignment.Center) {
                Icon(icons[page], null, tint = Color.White, modifier = Modifier.size(76.dp))
            }
            Spacer(Modifier.height(38.dp))
            Text(titles[page], color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Text(details[page], color = Color(0xFFD7C7FF), fontSize = 13.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            Text(subtitles[page], color = Color(0xFFB9B4CC), fontSize = 14.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(36.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(3) { index ->
                    Box(Modifier.size(if (index == page) 11.dp else 9.dp).clip(CircleShape)
                        .background(if (index == page) Color(0xFFB000FF) else Color(0xFF393052)))
                }
            }
        }
        Button(onClick = onContinue, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(18.dp), colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF7515F5), contentColor = Color.White
            )) {
            Text(if (page == 2) "Get Started" else "Next", fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(9.dp))
            Icon(Icons.Default.ArrowForward, null)
        }
        if (page < 2) {
            TextButton(onClick = onSkip, modifier = Modifier.align(Alignment.TopEnd)) {
                Text("Skip", color = Color(0xFFB9A9D8))
            }
        }
    }
}

@Composable
private fun NexaPresetAvatar(index: Int, modifier: Modifier = Modifier) {
    // These 16 bundled PNGs are the canonical Nexa profile avatar set.
    val avatarResources = intArrayOf(
        R.drawable.avatar_01_sunglasses_boy,
        R.drawable.avatar_02_anime_boy,
        R.drawable.avatar_03_headphone_girl,
        R.drawable.avatar_04_moon_silhouette,
        R.drawable.avatar_05_masked_hood,
        R.drawable.avatar_06_blue_sunglasses_boy,
        R.drawable.avatar_07_pink_headphone_girl,
        R.drawable.avatar_08_gamer_boy,
        R.drawable.avatar_09_white_hair_mask,
        R.drawable.avatar_10_white_headphone_girl,
        R.drawable.avatar_11_neon_crown,
        R.drawable.avatar_12_purple_rose,
        R.drawable.avatar_13_moonlit_tree,
        R.drawable.avatar_14_neon_city,
        R.drawable.avatar_15_astronaut,
        R.drawable.avatar_16_purple_smoke
    )
    val resourceId = avatarResources[(index - 1).coerceIn(0, avatarResources.lastIndex)]
    Image(
        painter = painterResource(id = resourceId),
        contentDescription = "Nexa avatar $index",
        modifier = modifier,
        contentScale = ContentScale.Crop
    )
}

@Composable
private fun ProfileSetupScreen(
    fg: Color, muted: Color, panel: Color, saving: Boolean, saveError: String,
    verificationStatuses: Map<String, String>, verificationMessage: String,
    onGenderVerification: () -> Unit, onLocationVerification: () -> Unit,
    onBack: () -> Unit, onSave: (String, String, String, Int, Uri?, Int) -> Unit
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var about by remember { mutableStateOf("") }
    var gender by remember { mutableStateOf("Prefer not to say") }
    var birthDate by remember { mutableStateOf<java.util.Calendar?>(null) }
    var avatarUri by remember { mutableStateOf<Uri?>(null) }
    var selectedPreset by remember { mutableIntStateOf(1) }
    var genderExpanded by remember { mutableStateOf(false) }
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { avatarUri = it }
    val genderOptions = listOf("Woman", "Man", "Non-binary", "Prefer not to say")
    val age = birthDate?.let { dob ->
        val today = java.util.Calendar.getInstance()
        var years = today.get(java.util.Calendar.YEAR) - dob.get(java.util.Calendar.YEAR)
        if (today.get(java.util.Calendar.DAY_OF_YEAR) < dob.get(java.util.Calendar.DAY_OF_YEAR)) years--
        years
    }
    val dateLabel = birthDate?.let {
        java.text.SimpleDateFormat("dd MMMM yyyy", Locale.getDefault()).format(it.time)
    } ?: "Select your date of birth"
    Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(24.dp)) {
        TextButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null); Text(" Back") }
        Spacer(Modifier.height(20.dp))
        Text("Create your profile", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
        Text("Choose how people see you in Discover.", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarView(if (avatarUri == null) "nexa-avatar://$selectedPreset" else "", name.ifBlank { "Nexa" }, 76.dp, localUri = avatarUri, gender = gender)
            Spacer(Modifier.width(14.dp))
            Column {
                Text("Your avatar", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("Select a Nexa avatar or use your own photo.", color = Muted, fontSize = 11.sp)
                TextButton(onClick = { avatarPicker.launch("image/*") }) { Text(if (avatarUri == null) "Upload your photo" else "Change photo") }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Choose an avatar", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(9.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            (1..16).toList().chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    row.forEach { avatarId ->
                        Box(Modifier.size(66.dp).clip(CircleShape)
                            .then(if (avatarUri == null && selectedPreset == avatarId) Modifier.padding(2.dp).background(Aqua, CircleShape).padding(3.dp) else Modifier)
                            .clickable { avatarUri = null; selectedPreset = avatarId }) {
                            NexaPresetAvatar(avatarId, Modifier.fillMaxSize().clip(CircleShape))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(22.dp))
        Text("Your name *", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(value = name, onValueChange = { name = it.take(32) }, modifier = Modifier.fillMaxWidth(),
            singleLine = true, placeholder = { Text("Enter your display name") })
        Spacer(Modifier.height(14.dp))
        Text("Gender", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Box {
            OutlinedButton(onClick = { genderExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                Text(gender, Modifier.weight(1f), textAlign = TextAlign.Start)
                Icon(Icons.Default.ExpandMore, null)
            }
            DropdownMenu(expanded = genderExpanded, onDismissRequest = { genderExpanded = false }) {
                genderOptions.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { gender = option; genderExpanded = false }) }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("Date of birth *", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        OutlinedButton(onClick = {
            val initial = java.util.Calendar.getInstance().apply { add(java.util.Calendar.YEAR, -18) }
            val selected = birthDate ?: initial
            val picker = android.app.DatePickerDialog(context, { _, year, month, day ->
                birthDate = java.util.Calendar.getInstance().apply {
                    set(java.util.Calendar.YEAR, year)
                    set(java.util.Calendar.MONTH, month)
                    set(java.util.Calendar.DAY_OF_MONTH, day)
                }
            }, selected.get(java.util.Calendar.YEAR), selected.get(java.util.Calendar.MONTH), selected.get(java.util.Calendar.DAY_OF_MONTH))
            picker.datePicker.maxDate = System.currentTimeMillis()
            picker.show()
        }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.DateRange, null)
            Text(dateLabel, Modifier.weight(1f), textAlign = TextAlign.Start)
            Icon(Icons.Default.ExpandMore, null)
        }
        if (age != null) Text(if (age >= 18) "Age: $age years" else "You must be at least 18 years old.",
            color = if (age >= 18) Muted else Color(0xFFFF9A9A), fontSize = 11.sp)
        Spacer(Modifier.height(16.dp))
        Text("Verification", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text("Requests are reviewed before a verified badge is shown.", color = Muted, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(panel).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Badge, null, tint = Aqua)
            Column(Modifier.weight(1f).padding(start = 9.dp)) {
                Text("Gender verification", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                Text("Status: " + (verificationStatuses["gender"] ?: "Not submitted"), color = Muted, fontSize = 10.sp)
            }
            TextButton(onClick = onGenderVerification, enabled = verificationStatuses["gender"] != "pending") { Text("Open camera") }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(panel).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.LocationOn, null, tint = Aqua)
            Column(Modifier.weight(1f).padding(start = 9.dp)) {
                Text("Location verification", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                Text("Status: " + when (verificationStatuses["location"]) {
                    "pending" -> "Pending review — waiting for admin approval"
                    "approved" -> "Approved"
                    "rejected" -> "Rejected — resubmit after correcting"
                    else -> "Not submitted"
                }, color = Muted, fontSize = 10.sp)
            }
            TextButton(onClick = onLocationVerification, enabled = verificationStatuses["location"] != "pending") { Text("Verify") }
        }
        if (verificationMessage.isNotBlank()) Text(verificationMessage, color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 7.dp))
        Spacer(Modifier.height(16.dp))
        Text("About (optional)", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(value = about, onValueChange = { about = it.take(100) }, modifier = Modifier.fillMaxWidth(),
            minLines = 2, maxLines = 3, placeholder = { Text("A little about you…") })
        if (saveError.isNotBlank()) Text(saveError, color = Color(0xFFFF9A9A), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(24.dp))
        Button(onClick = {
            if (name.isNotBlank() && age != null && age in 18..99) onSave(name.trim(), about.trim(), gender, age, avatarUri, selectedPreset)
        }, enabled = name.isNotBlank() && age != null && age in 18..99 && !saving,
            modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)) {
            if (saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
            else Text("Continue to Nexa", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun ActiveScreen(
    name: String, online: Boolean, fg: Color, muted: Color, panel: Color,
    padding: PaddingValues, users: List<Contact>, signalState: String,
    genderFilter: String, verifiedOnly: Boolean, onGenderFilterChange: (String) -> Unit,
    onConnect: (Contact) -> Unit, onOnlineChange: (Boolean) -> Unit
) {
    val filteredUsers = users.filter { user ->
            when (genderFilter) {
                "Women" -> user.gender.equals("Woman", true)
                "Men" -> user.gender.equals("Man", true)
                "Non-binary" -> user.gender.equals("Non-binary", true)
                else -> true
            } && (!verifiedOnly || (user.genderVerified && user.locationVerified))
    }
    val listState = rememberLazyListState()
    val scrollOffset = remember { derivedStateOf { listState.firstVisibleItemScrollOffset + listState.firstVisibleItemIndex * 220 } }
    LazyColumn(Modifier.fillMaxSize().padding(padding), state = listState, contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        stickyHeader {
            Column(Modifier.fillMaxWidth().background(Ink).padding(bottom = 8.dp)) {
                CollapsingPageHeader("Discover", "Meet new people. Start a conversation.", Icons.Default.Explore, fg, muted, 0, panel)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Everyone", "Women", "Men", "Non-binary").forEach { option ->
                        FilterChip(selected = genderFilter == option, onClick = { onGenderFilterChange(option) },
                            label = { Text(option, fontSize = 11.sp) }, leadingIcon = if (genderFilter == option) ({ Icon(Icons.Default.Check, null, modifier = Modifier.size(15.dp)) }) else null)
                    }
                }
            }
        }
        item {
            Button(onClick = { filteredUsers.randomOrNull()?.let(onConnect) },
                enabled = filteredUsers.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(15.dp)) {
                Icon(Icons.Default.Shuffle, null)
                Spacer(Modifier.width(8.dp))
                Text("Find a random stranger")
            }
        }
        if (users.isEmpty()) item {
            EmptyState(if (online) "No one online yet" else "You are offline",
                "People who are online will appear here. Invite someone to Nexa Connect to get started.",
                Icons.Default.Explore, fg, muted)
        }
        if (users.isNotEmpty() && filteredUsers.isEmpty()) item {
            EmptyState("No matching people", "Try another gender filter or turn off verified-only filtering.",
                Icons.Default.FilterAltOff, fg, muted)
        }
        items(filteredUsers, key = { it.id }) { user ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(panel).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AvatarView(user.avatarUrl, user.name, 62.dp, gender = user.gender)
                Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(user.name, color = fg, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                        Spacer(Modifier.width(7.dp))
                        Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF39D98A)))
                        Text("Online", color = Color(0xFF39D98A), fontSize = 10.sp)
                    }
                    Text(listOf(user.gender.takeIf { it.isNotBlank() }, user.age.takeIf { it > 0 }?.let { "$it years" }).filterNotNull().joinToString(" · "),
                        color = muted, fontSize = 11.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (user.countryCode.isNotBlank()) CountryFlag(user.countryCode, 20.dp)
                        Text(user.countryName.ifBlank { "Location not verified" }, color = muted, fontSize = 10.sp, maxLines = 1)
                    }
                    val verificationLabels = listOfNotNull(
                        "Gender verified".takeIf { user.genderVerified },
                        "Location verified".takeIf { user.locationVerified }
                    )
                    if (verificationLabels.isNotEmpty()) Text(verificationLabels.joinToString(" · "), color = Aqua, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                }
                Button(onClick = { onConnect(user) }, shape = RoundedCornerShape(13.dp),
                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 7.dp)) { Text("Connect", fontSize = 11.sp) }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(panel).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Shield, null, tint = Violet)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("Private by design", color = fg, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Text("Only selected profile details are public. Chat messages and media are deleted from the server after 12 hours.",
                        color = muted, fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun ConnectionsScreen(
    contacts: List<Contact>, requests: List<Pair<String, Contact>>, fg: Color, muted: Color, panel: Color,
    onAccept: (Pair<String, Contact>) -> Unit, onReject: (Pair<String, Contact>) -> Unit,
    onOpen: (Contact) -> Unit, onRemove: (Contact) -> Unit, padding: PaddingValues
) {
    val scrollState = rememberScrollState()
    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(scrollState).padding(20.dp)) {
        CollapsingPageHeader("Connections", "People you have connected with", Icons.Default.PeopleAlt, fg, muted, scrollState.value, panel)
        Spacer(Modifier.height(18.dp))
        if (requests.isNotEmpty()) {
            Text("Requests (${requests.size})", color = fg, fontWeight = FontWeight.Bold)
            requests.forEach { request ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(request.second.name, color = fg, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onReject(request) }) { Text("Reject", color = muted) }
                    Button(onClick = { onAccept(request) }) { Text("Accept") }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        if (contacts.isEmpty()) EmptyState("No connections yet", "When you connect with someone, their profile will stay in this list on this device.", Icons.Default.PeopleAlt, fg, muted)
        else contacts.forEach { contact ->
                ContactRow(contact, fg, muted, panel, onOpen) {
                    onRemove(contact)
                }
        }
    }
}

@Composable
private fun InboxScreen(
    contacts: List<Contact>, messages: Map<String, List<ChatMessage>>, fg: Color, muted: Color, panel: Color,
    onOpen: (Contact) -> Unit, padding: PaddingValues
) {
    var query by remember { mutableStateOf("") }
    val filteredContacts = contacts.filter { it.name.contains(query, true) || it.about.contains(query, true) ||
        messages[it.id]?.lastOrNull()?.body?.contains(query, true) == true }
    val scrollState = rememberScrollState()
    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(scrollState).padding(20.dp)) {
        CollapsingPageHeader("Chats", "Temporary conversations · messages expire after 12 hours", Icons.Default.ChatBubbleOutline, fg, muted, scrollState.value, panel)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search people or recent messages") }, leadingIcon = { Icon(Icons.Default.Search, null) },
            singleLine = true, shape = RoundedCornerShape(16.dp))
        Spacer(Modifier.height(12.dp))
        if (contacts.isEmpty()) EmptyState("Your inbox is waiting", "People you connect with will appear here. Their names remain on this phone; message history expires from the server after 12 hours.", Icons.Default.ChatBubbleOutline, fg, muted)
        else if (filteredContacts.isEmpty()) EmptyState("No matches", "Try another name or message keyword.", Icons.Default.Search, fg, muted)
        else {
            filteredContacts.forEach { contact ->
                val conversation = messages[contact.id].orEmpty()
                val lastMessage = conversation.lastOrNull()
                val unreadCount = conversation.count { !it.mine && it.status != "read" }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(panel)
                    .clickable { onOpen(contact) }.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                    AvatarView("", contact.name, 46.dp, gender = contact.gender)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(contact.name, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(lastMessage?.body?.ifBlank { "Attachment" } ?: contact.about.ifBlank { "Open temporary chat" },
                            color = muted, fontSize = 10.sp, maxLines = 1)
                    }
                    if (unreadCount > 0) Box(Modifier.padding(end = 6.dp).size(21.dp).clip(CircleShape).background(Aqua), contentAlignment = Alignment.Center) { Text(unreadCount.coerceAtMost(99).toString(), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                    Icon(Icons.Default.ChevronRight, null, tint = muted)
                }
            }
        }
    }
}

@Composable
private fun ContactRow(
    contact: Contact, fg: Color, muted: Color, panel: Color,
    onOpen: (Contact) -> Unit, onRemove: () -> Unit
) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(panel)
        .clickable { onOpen(contact) }.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
        AvatarView(contact.avatarUrl, contact.name, 46.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(contact.name, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(contact.about.ifBlank { "Connected contact" }, color = muted, fontSize = 10.sp, maxLines = 1)
        }
        IconButton(onClick = onRemove) { Icon(Icons.Default.MoreVert, null, tint = muted) }
    }
}

@Composable
private fun ChatScreen(
    contact: Contact, fg: Color, muted: Color, panel: Color,
    messages: androidx.compose.runtime.snapshots.SnapshotStateList<ChatMessage>,
    isPeerTyping: Boolean, onTyping: (Boolean) -> Unit,
    onSendFile: (String, String, ByteArray) -> Unit,
    onSend: (String) -> Unit, onBack: () -> Unit
) {
    val context = LocalContext.current
    var draft by remember { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordFile by remember { mutableStateOf<File?>(null) }
    var attachmentMenu by remember { mutableStateOf(false) }
    var emojiPanel by remember { mutableStateOf(false) }
    var searchExpanded by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    val visibleMessages = messages.filter { searchText.isBlank() || it.body.contains(searchText, true) }
    var typingVisible by remember { mutableStateOf(false) }
    LaunchedEffect(isPeerTyping) { typingVisible = isPeerTyping; if (isPeerTyping) { kotlinx.coroutines.delay(2800); typingVisible = false } }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: byteArrayOf()
            val name = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else "Attachment"
            } ?: "Attachment"
            if (bytes.size in 1..(3 * 1024 * 1024)) onSendFile(name, context.contentResolver.getType(uri) ?: "application/octet-stream", bytes)
        }
    }
    val chatScroll = rememberScrollState()
    val recordPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) runCatching {
            val file = File(context.cacheDir, "nexa-voice-${System.currentTimeMillis()}.m4a")
            val media = MediaRecorder().apply {
                setAudioSource(MediaRecorder.AudioSource.MIC); setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC); setAudioEncodingBitRate(64000)
                setAudioSamplingRate(22050); setOutputFile(file.absolutePath); prepare(); start()
            }
            recordFile = file; recorder = media; recording = true
        }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: byteArrayOf()
            if (bytes.size <= 3 * 1024 * 1024) onSendFile("Image", context.contentResolver.getType(uri) ?: "image/jpeg", bytes)
        }
    }
    LaunchedEffect(messages.size) { chatScroll.animateScrollTo(chatScroll.maxValue) }
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF10182A), Color(0xFF080D17), Color(0xFF11152A))))) {
        Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(Color(0xFF1C2942), Color(0xFF171B35), Color(0xFF252047)))).padding(horizontal = 7.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null, tint = fg) }
            AvatarView(contact.avatarUrl, contact.name, 42.dp)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(contact.name, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(if (typingVisible) "typing…" else "Private chat · 12-hour auto-delete", color = if (typingVisible) Aqua else muted, fontSize = 10.sp)
            }
            IconButton(onClick = { searchExpanded = !searchExpanded; if (!searchExpanded) searchText = "" }) { Icon(Icons.Default.Search, null, tint = Aqua) }
        }
        if (searchExpanded) OutlinedTextField(value = searchText, onValueChange = { searchText = it }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), placeholder = { Text("Search this conversation") }, leadingIcon = { Icon(Icons.Default.Search, null) }, trailingIcon = { IconButton(onClick = { searchText = "" }) { Icon(Icons.Default.Close, null) } }, singleLine = true, shape = RoundedCornerShape(14.dp))
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(chatScroll).padding(horizontal = 12.dp, vertical = 12.dp)) {
            if (messages.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(top = 54.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Lock, null, tint = Violet, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("Temporary chat", color = fg, fontWeight = FontWeight.Bold)
                    Text("Messages, photos, voice notes and files are automatically deleted from the server after 12 hours.", color = muted, fontSize = 11.sp, textAlign = TextAlign.Center, lineHeight = 17.sp)
                }
            } else {
                if (visibleMessages.isEmpty()) Text("No matching messages", color = muted, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(18.dp), textAlign = TextAlign.Center)
                visibleMessages.forEach { msg ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = if (msg.mine) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Bottom) {
                        Column(
                            Modifier.widthIn(max = 270.dp).clip(
                                RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = if (msg.mine) 18.dp else 5.dp, bottomEnd = if (msg.mine) 5.dp else 18.dp)
                            ).background(Brush.linearGradient(if (msg.mine) listOf(Color(0xFF6244D9), Color(0xFF365DCE)) else listOf(Color(0xFF26364B), Color(0xFF1A2638)))).padding(9.dp)
                        ) {
                            if (msg.voiceBytes != null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { runCatching {
                                        val file = File(context.cacheDir, "nexa-play-${System.currentTimeMillis()}.m4a")
                                        file.writeBytes(msg.voiceBytes)
                                        MediaPlayer().apply { setDataSource(file.absolutePath); setOnCompletionListener { it.release(); file.delete() }; prepare(); start() }
                                    } }, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.PlayArrow, null, tint = Color.White) }
                                    Text("Voice message", color = Color.White, fontSize = 13.sp)
                                }
                            } else if (msg.imageBytes != null) {
                                val bitmap = remember(msg.imageBytes) { BitmapFactory.decodeByteArray(msg.imageBytes, 0, msg.imageBytes.size) }
                                if (bitmap != null) Image(bitmap.asImageBitmap(), contentDescription = msg.body, modifier = Modifier.widthIn(max = 245.dp).heightIn(max = 230.dp).clip(RoundedCornerShape(12.dp)))
                            } else {
                                Text(msg.body, color = Color.White, fontSize = 14.sp, lineHeight = 19.sp)
                                if (!msg.mine && !msg.translatedBody.isNullOrBlank()) {
                                    Spacer(Modifier.height(5.dp))
                                    Text(msg.translatedBody, color = Color(0xFFE4D9FF), fontSize = 13.sp, lineHeight = 18.sp)
                                    Text("Translated", color = Color(0xFFBCA7FF), fontSize = 9.sp)
                                }
                            }
                            if (msg.mine) Text(when (msg.status) { "read" -> "Seen"; "delivered" -> "Delivered"; else -> "Sent" }, color = Color.White.copy(alpha = 0.72f), fontSize = 9.sp, modifier = Modifier.align(Alignment.End))
                        }
                    }
                }
            }
        }
        if (emojiPanel) Row(Modifier.fillMaxWidth().background(Color(0xFF172236)).padding(horizontal = 6.dp, vertical = 3.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf("😀", "😂", "😍", "🥰", "👍", "❤️", "🔥", "🙏").forEach { emoji -> TextButton(onClick = { draft += emoji }) { Text(emoji, fontSize = 19.sp) } }
        }
        Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(Color(0xFF1B2940), Color(0xFF191B34)))).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                IconButton(onClick = { attachmentMenu = true }) { Icon(Icons.Default.Add, null, tint = Aqua) }
                DropdownMenu(expanded = attachmentMenu, onDismissRequest = { attachmentMenu = false }) {
                    DropdownMenuItem(text = { Text("Photo or image") }, leadingIcon = { Icon(Icons.Default.Image, null) }, onClick = { attachmentMenu = false; imagePicker.launch("image/*") })
                    DropdownMenuItem(text = { Text("Document or file") }, leadingIcon = { Icon(Icons.Default.AttachFile, null) }, onClick = { attachmentMenu = false; filePicker.launch(arrayOf("*/*")) })
                }
            }
            IconButton(onClick = { emojiPanel = !emojiPanel }) { Text("☺", color = Aqua, fontSize = 24.sp) }
            IconButton(onClick = {
                if (recording) {
                    runCatching { recorder?.stop() }; recorder?.release(); recorder = null; recording = false
                    val file = recordFile
                    if (file != null && file.exists()) { runCatching { val bytes = file.readBytes(); if (bytes.size <= 3 * 1024 * 1024) onSendFile("Voice message", "audio/mp4", bytes) }; file.delete() }
                    recordFile = null
                } else recordPermission.launch(Manifest.permission.RECORD_AUDIO)
            }) { Icon(if (recording) Icons.Default.Stop else Icons.Default.Mic, null, tint = if (recording) Color(0xFFFF4058) else muted) }
            OutlinedTextField(value = draft, onValueChange = { draft = it; onTyping(it.isNotBlank()) }, modifier = Modifier.weight(1f), placeholder = { Text("Message") }, singleLine = true, shape = RoundedCornerShape(18.dp))
            IconButton(onClick = { if (draft.isNotBlank()) { onSend(draft.trim()); draft = ""; onTyping(false); emojiPanel = false } }) { Icon(Icons.Default.Send, null, tint = Aqua) }
        }
    }
}
@Composable
private fun ProfileScreen(
    name: String, about: String, gender: String, age: Int, avatarUrl: String,
    online: Boolean, dark: Boolean, verifiedOnly: Boolean, onVerifiedOnlyChange: (Boolean) -> Unit,
    fg: Color, muted: Color, onSignedOut: () -> Unit,
    panel: Color, onOnlineChange: (Boolean) -> Unit, onDarkChange: (Boolean) -> Unit,
    serverUrl: String, signalState: String, onServerUrlChange: (String) -> Unit, onDisconnect: () -> Unit,
    onSave: (String, String, String, Int, Uri?, Int?) -> Unit,
    onGenderVerification: () -> Unit, onLocationVerification: () -> Unit,
    verificationStatuses: Map<String, String>, verificationMessage: String, padding: PaddingValues
) {
    val context = LocalContext.current
    var editName by remember(name) { mutableStateOf(name) }
    var editAbout by remember(about) { mutableStateOf(about) }
    var editGender by remember(gender) { mutableStateOf(gender) }
    var editAge by remember(age) { mutableStateOf(age.toString()) }
    var avatarUri by remember { mutableStateOf<Uri?>(null) }
    var genderExpanded by remember { mutableStateOf(false) }
    var showFaceVerification by remember { mutableStateOf(false) }
    var showEditAccount by remember { mutableStateOf(false) }
    var translationLanguage by remember { mutableStateOf(LocalProfile.translationLanguage(context)) }
    var languageSearch by remember { mutableStateOf("") }
    var languageExpanded by remember { mutableStateOf(false) }
    val availableLanguages = remember {
        Locale.getAvailableLocales().mapNotNull { locale ->
            val code = locale.language
            val title = locale.getDisplayLanguage(Locale.ENGLISH)
            if (code.isNotBlank() && title.isNotBlank()) code to title else null
        }.distinctBy { it.first }.sortedBy { it.second.lowercase(Locale.ROOT) }
    }
    if (showEditAccount) {
        EditAccountScreen(name, about, gender, age, avatarUrl, fg, muted, panel,
            onBack = { showEditAccount = false },
            onSave = { n, a, g, years, photo, preset -> onSave(n, a, g, years, photo, preset); showEditAccount = false })
        return
    }
    if (showFaceVerification) NexaFaceVerificationDialog(onDismiss = { showFaceVerification = false })
    val profileScroll = rememberScrollState()
    Column(Modifier.fillMaxSize().padding(padding)) {
        CollapsingPageHeader("Your profile", "Manage your account and privacy", Icons.Default.PersonOutline, fg, muted, 0, panel)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(profileScroll).padding(20.dp)) {
        Spacer(Modifier.height(14.dp))
        Text("Verification center", color = fg, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text("Badges appear only after a moderator approves your request.", color = muted, fontSize = 11.sp)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(Color(0xFF202044), Color(0xFF142B3D)))).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xFF9B6CFF).copy(alpha = .18f)), Alignment.Center) {
                Icon(Icons.Default.Face, null, tint = Color(0xFFB99AFF), modifier = Modifier.size(25.dp))
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text("Face identity check", color = fg, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text("Reference photo + live camera challenge", color = muted, fontSize = 10.sp)
                Text("Status: " + (if (verificationStatuses["face"] == "approved") "Verified" else "Not verified"), color = if (verificationStatuses["face"] == "approved") Aqua else muted, fontSize = 10.sp)
            }
            TextButton(onClick = { showFaceVerification = true }) { Text("Start", color = Color(0xFFB99AFF)) }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(panel).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Badge, null, tint = Aqua)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text("Gender verification", color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text("Submit a private document for human review. Never visible on your public profile.", color = muted, fontSize = 10.sp)
                Text("Status: " + (verificationStatuses["gender"] ?: "Not submitted").replaceFirstChar { it.uppercase() },
                    color = if (verificationStatuses["gender"] == "approved") Aqua else muted, fontSize = 10.sp)
            }
            TextButton(onClick = onGenderVerification, enabled = verificationStatuses["gender"] != "pending") { Text("Submit") }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(panel).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.LocationOn, null, tint = Aqua)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text("Location verification", color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text("Uses approximate GPS coordinates for private review; never shown to other users.", color = muted, fontSize = 10.sp)
                Text("Status: " + when (verificationStatuses["location"]) {
                    "pending" -> "Pending review — waiting for admin approval"
                    "approved" -> "Approved"
                    "rejected" -> "Rejected — resubmit after correcting"
                    else -> "Not submitted"
                }, color = if (verificationStatuses["location"] == "approved") Aqua else muted, fontSize = 10.sp)
            }
            TextButton(onClick = onLocationVerification, enabled = verificationStatuses["location"] != "pending") { Text("Verify") }
        }
        if (verificationMessage.isNotBlank()) Text(verificationMessage, color = muted, fontSize = 11.sp, modifier = Modifier.padding(top = 7.dp))
        Text("Your chosen profile details appear in Discover.", color = muted, fontSize = 11.sp)
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(panel).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            AvatarView(avatarUrl, name, 58.dp, gender = gender)
            Column(Modifier.weight(1f).padding(start = 13.dp)) {
                Text(name, color = fg, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(if (online) "Visible as active" else "Hidden from Discover", color = if (online) Aqua else muted, fontSize = 10.sp)
                Text("Gender-based avatar", color = muted, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(15.dp))
        Button(onClick = { showEditAccount = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Default.Edit, null); Spacer(Modifier.width(8.dp)); Text("Edit account")
        }
        Spacer(Modifier.height(18.dp))
        Text("Settings", color = fg, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Discovery", color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Your visibility", color = fg, fontSize = 12.sp); Text(if (online) "You appear online by default" else "Hidden from Discover", color = muted, fontSize = 10.sp) }
                Switch(checked = online, onCheckedChange = onOnlineChange)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Verified profiles only", color = fg, fontSize = 12.sp); Text("Both gender and location approved", color = muted, fontSize = 10.sp) }
                Switch(checked = verifiedOnly, onCheckedChange = onVerifiedOnlyChange)
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("Message translation", color = fg, fontWeight = FontWeight.Bold)
        Text("Incoming text is translated when supported. Original text always stays visible if translation fails. Text is sent securely to the translation provider only when this setting is enabled; photos and voice notes are not translated.", color = muted, fontSize = 11.sp, lineHeight = 16.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = languageSearch, onValueChange = { languageSearch = it; languageExpanded = true },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text(if (translationLanguage.isBlank()) "Search 100+ languages" else availableLanguages.firstOrNull { it.first == translationLanguage }?.second ?: "Choose language") },
            trailingIcon = { IconButton(onClick = { languageExpanded = !languageExpanded }) { Icon(Icons.Default.ExpandMore, null) } })
        DropdownMenu(expanded = languageExpanded, onDismissRequest = { languageExpanded = false }, modifier = Modifier.heightIn(max = 300.dp)) {
            DropdownMenuItem(text = { Text("Off — show original messages") }, onClick = {
                translationLanguage = ""; LocalProfile.saveTranslationLanguage(context, ""); languageSearch = ""; languageExpanded = false
            })
            availableLanguages.filter { languageSearch.isBlank() || it.second.contains(languageSearch, true) || it.first.equals(languageSearch, true) }
                .take(80).forEach { (code, title) ->
                    DropdownMenuItem(text = { Text("${title} (${code})") }, onClick = {
                        translationLanguage = code; LocalProfile.saveTranslationLanguage(context, code); languageSearch = ""; languageExpanded = false
                    })
                }
        }
        Text(if (translationLanguage.isBlank()) "Translation is off" else "Selected: ${availableLanguages.firstOrNull { it.first == translationLanguage }?.second ?: translationLanguage}",
            color = Aqua, fontSize = 10.sp)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(panel).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.DarkMode, null, tint = Violet)
            Text("Dark appearance", Modifier.weight(1f).padding(start = 10.dp), color = fg)
            Switch(checked = dark, onCheckedChange = onDarkChange)
        }
        Spacer(Modifier.height(18.dp))
        Text("Connection server", color = fg, fontWeight = FontWeight.Bold)
        Text(signalState, color = muted, fontSize = 11.sp)
        Text("Nexa Connect server is configured automatically. No URL entry is needed.",
            color = muted, fontSize = 11.sp, lineHeight = 16.sp)
        Spacer(Modifier.height(8.dp))
        Spacer(Modifier.height(18.dp))
        Text("Notifications & sounds", color = fg, fontWeight = FontWeight.Bold)
        var alertsOn by remember { mutableStateOf(NexaAlerts.enabled(context)) }
        var vibrationOn by remember { mutableStateOf(NexaAlerts.vibrate(context)) }
        val messageSoundPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) runCatching {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                NexaAlerts.setMessageUri(context, uri); NexaAlerts.ensureChannels(context); NexaAlerts.preview(context, uri)
            }
        }
        val connectionSoundPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) runCatching {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                NexaAlerts.setConnectionUri(context, uri); NexaAlerts.ensureChannels(context); NexaAlerts.preview(context, uri)
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Notifications", Modifier.weight(1f), color = fg)
            Switch(checked = alertsOn, onCheckedChange = { alertsOn = it; NexaAlerts.setEnabled(context, it) })
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Vibration", Modifier.weight(1f), color = fg)
            Switch(checked = vibrationOn, onCheckedChange = { vibrationOn = it; NexaAlerts.setVibrate(context, it); NexaAlerts.ensureChannels(context) })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Message notification sound", color = fg, fontSize = 12.sp)
                Text(if (NexaAlerts.hasCustomMessage(context)) "Custom sound selected" else "Nexa signature sound", color = muted, fontSize = 10.sp)
            }
            TextButton(onClick = { messageSoundPicker.launch(arrayOf("audio/*")) }) { Text("Choose") }
            TextButton(onClick = { NexaAlerts.preview(context, NexaAlerts.messageUri(context)) }) { Text("Preview") }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Connection request sound", color = fg, fontSize = 12.sp)
                Text(if (NexaAlerts.hasCustomConnection(context)) "Custom sound selected" else "Nexa connection chime", color = muted, fontSize = 10.sp)
            }
            TextButton(onClick = { connectionSoundPicker.launch(arrayOf("audio/*")) }) { Text("Choose") }
            TextButton(onClick = { NexaAlerts.preview(context, NexaAlerts.connectionUri(context)) }) { Text("Preview") }
        }
        Spacer(Modifier.height(12.dp))
        Spacer(Modifier.height(18.dp))
        Text("Account", color = fg, fontWeight = FontWeight.Bold)
        Text("Signed in as " + NexaAuth.email(context), color = muted, fontSize = 11.sp)
        var showDeleteConfirm by remember { mutableStateOf(false) }
        var accountBusy by remember { mutableStateOf(false) }
        var accountMessage by remember { mutableStateOf("") }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onSignedOut, modifier = Modifier.weight(1f), enabled = !accountBusy) { Text("Sign out") }
            Button(onClick = { showDeleteConfirm = true }, modifier = Modifier.weight(1f), enabled = !accountBusy,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB83245))) { Text("Delete account") }
        }
        if (accountMessage.isNotBlank()) Text(accountMessage, color = Color(0xFFFF9A9A), fontSize = 11.sp)
        if (showDeleteConfirm) AlertDialog(
            onDismissRequest = { if (!accountBusy) showDeleteConfirm = false },
            title = { Text("Delete Nexa account?") },
            text = { Text("This permanently deletes your Nexa login and cloud profile. This action cannot be undone. Your local contacts will also be cleared.") },
            confirmButton = {
                TextButton(enabled = !accountBusy, onClick = {
                    accountBusy = true
                    Thread {
                        val result = runCatching { NexaAuth.deleteAccount(context) }
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            accountBusy = false
                            if (result.isSuccess) { showDeleteConfirm = false; onSignedOut() }
                            else accountMessage = result.exceptionOrNull()?.message ?: "Account deletion failed"
                        }
                    }.start()
                }) { Text(if (accountBusy) "Deleting…" else "Delete permanently", color = Color(0xFFB83245)) }
            },
            dismissButton = { TextButton(enabled = !accountBusy, onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
        )
        Text("Privacy", color = fg, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("Your Discover profile is stored in your account. Connected contact names stay on this phone. Chat messages and media are retained for up to 12 hours, then deleted automatically.",
            color = muted, fontSize = 11.sp, lineHeight = 17.sp)
        Spacer(Modifier.height(16.dp))
        Text("Nexa Connect • Android", color = muted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun EditAccountScreen(
    name: String, about: String, gender: String, age: Int, avatarUrl: String,
    fg: Color, muted: Color, panel: Color, onBack: () -> Unit,
    onSave: (String, String, String, Int, Uri?, Int?) -> Unit
) {
    var editName by remember { mutableStateOf(name) }
    var editAbout by remember { mutableStateOf(about) }
    var editGender by remember { mutableStateOf(gender) }
    var editAge by remember { mutableStateOf(age.toString()) }
    var avatarUri by remember { mutableStateOf<Uri?>(null) }
    var selectedPreset by remember(avatarUrl) { mutableIntStateOf(avatarUrl.substringAfter("nexa-avatar://", "").toIntOrNull()?.coerceIn(1, 16) ?: 0) }
    var genderExpanded by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> avatarUri = uri; if (uri != null) selectedPreset = 0 }
    Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(22.dp)) {
        TextButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null); Text(" Back") }
        Text("Edit account", color = fg, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text("Update your WhatsApp-style profile details.", color = muted, fontSize = 12.sp)
        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (avatarUri != null) AvatarView("", editName, 82.dp, localUri = avatarUri, gender = editGender)
            else AvatarView(if (selectedPreset in 1..16) "nexa-avatar://$selectedPreset" else avatarUrl, editName, 82.dp, gender = editGender)
            Spacer(Modifier.width(15.dp))
            Column {
                Text("Profile photo", color = fg, fontWeight = FontWeight.SemiBold)
                Text("Choose a photo from your phone gallery.", color = muted, fontSize = 11.sp)
                TextButton(onClick = { picker.launch("image/*") }) { Text("Choose photo") }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Choose a Nexa avatar", color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Spacer(Modifier.height(9.dp))
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            (1..16).toList().chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    row.forEach { avatarId ->
                        Box(Modifier.size(64.dp).clip(CircleShape)
                            .then(if (avatarUri == null && selectedPreset == avatarId) Modifier.border(2.dp, Aqua, CircleShape).padding(3.dp) else Modifier)
                            .clickable { selectedPreset = avatarId; avatarUri = null }) {
                            NexaPresetAvatar(avatarId, Modifier.fillMaxSize().clip(CircleShape))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(value = editName, onValueChange = { editName = it.take(32) }, modifier = Modifier.fillMaxWidth(),
            label = { Text("Name") }, singleLine = true, colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = fg, unfocusedTextColor = fg, disabledTextColor = muted,
                cursorColor = Aqua, focusedBorderColor = Aqua, unfocusedBorderColor = muted,
                focusedLabelColor = Aqua, unfocusedLabelColor = muted,
                focusedPlaceholderColor = muted, unfocusedPlaceholderColor = muted,
                focusedContainerColor = panel, unfocusedContainerColor = panel
            ))
        Spacer(Modifier.height(12.dp))
        Box {
            OutlinedButton(onClick = { genderExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                Text(editGender, Modifier.weight(1f), textAlign = TextAlign.Start); Icon(Icons.Default.ExpandMore, null)
            }
            DropdownMenu(expanded = genderExpanded, onDismissRequest = { genderExpanded = false }) {
                listOf("Woman", "Man", "Non-binary", "Prefer not to say").forEach { option ->
                    DropdownMenuItem(text = { Text(option) }, onClick = { editGender = option; genderExpanded = false })
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(value = editAge, onValueChange = { editAge = it.filter(Char::isDigit).take(2) }, modifier = Modifier.fillMaxWidth(),
            label = { Text("Age") }, singleLine = true, colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = fg, unfocusedTextColor = fg, disabledTextColor = muted,
                cursorColor = Aqua, focusedBorderColor = Aqua, unfocusedBorderColor = muted,
                focusedLabelColor = Aqua, unfocusedLabelColor = muted,
                focusedPlaceholderColor = muted, unfocusedPlaceholderColor = muted,
                focusedContainerColor = panel, unfocusedContainerColor = panel
            ))
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(value = editAbout, onValueChange = { editAbout = it.take(100) }, modifier = Modifier.fillMaxWidth(),
            label = { Text("About") }, minLines = 2, maxLines = 3, colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = fg, unfocusedTextColor = fg, disabledTextColor = muted,
                cursorColor = Aqua, focusedBorderColor = Aqua, unfocusedBorderColor = muted,
                focusedLabelColor = Aqua, unfocusedLabelColor = muted,
                focusedPlaceholderColor = muted, unfocusedPlaceholderColor = muted,
                focusedContainerColor = panel, unfocusedContainerColor = panel
            ))
        Spacer(Modifier.height(22.dp))
        Button(onClick = {
            val years = editAge.toIntOrNull()
            if (editName.isNotBlank() && years != null && years in 18..99) onSave(editName.trim(), editAbout.trim(), editGender, years, avatarUri, selectedPreset.takeIf { it in 1..16 })
        }, enabled = editName.isNotBlank() && editAge.toIntOrNull()?.let { it in 18..99 } == true,
            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(15.dp)) { Text("Save changes") }
    }
}


@Composable
private fun CollapsingPageHeader(
    title: String, subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    fg: Color, muted: Color, scrollOffset: Int, headerBackground: Color
) {
    val progress = (scrollOffset / 150f).coerceIn(0f, 1f)
    val headerHeight = 76.dp - (progress * 28f).dp
    Column(
        Modifier.fillMaxWidth()
            .offset { androidx.compose.ui.unit.IntOffset(0, scrollOffset.coerceAtLeast(0)) }
            .zIndex(2f)
            .background(headerBackground)
            .height(headerHeight),
        verticalArrangement = Arrangement.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = fg, fontSize = (25f - progress * 5f).sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (progress < 0.85f) {
                    Text(subtitle, color = muted, fontSize = 11.sp, maxLines = 1)
                }
            }
            Box(Modifier.size(42.dp - (progress * 7f).dp).clip(RoundedCornerShape(14.dp))
                .background(Brush.linearGradient(listOf(Violet, Aqua))), Alignment.Center) {
                Icon(icon, null, tint = Ink, modifier = Modifier.size(22.dp - (progress * 3f).dp))
            }
        }
    }
}

@Composable
private fun EmptyState(
    title: String, detail: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    fg: Color, muted: Color
) {
    Column(Modifier.fillMaxWidth().padding(top = 70.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(68.dp).clip(RoundedCornerShape(23.dp)).background(Panel2), Alignment.Center) {
            Icon(icon, null, tint = Aqua, modifier = Modifier.size(31.dp))
        }
        Spacer(Modifier.height(15.dp))
        Text(title, color = fg, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Spacer(Modifier.height(6.dp))
        Text(detail, color = muted, fontSize = 11.sp, lineHeight = 17.sp, textAlign = TextAlign.Center)
    }
}
