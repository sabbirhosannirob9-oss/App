package com.nexa.ai

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.net.Uri
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.net.URL
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import android.media.MediaRecorder
import android.media.MediaPlayer
import java.io.File
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import com.google.firebase.messaging.FirebaseMessaging
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import org.webrtc.PeerConnection

private val Ink = Color(0xFF080D17)
private val Panel = Color(0xFF121C2B)
private val Panel2 = Color(0xFF1B2A3E)
private val Aqua = Color(0xFFB45CFF)
private val Violet = Color(0xFF742BFF)
private val Muted = Color(0xFF91A0B5)

private data class Contact(val id: String, val name: String, val about: String = "", val presence: String = "offline", val avatarUrl: String = "", val gender: String = "", val age: Int = 0)
private data class ChatMessage(val body: String, val mine: Boolean, val imageBytes: ByteArray? = null, val voiceBytes: ByteArray? = null, val timestamp: Long = System.currentTimeMillis(), val messageId: String = "", val mimeType: String = "", val status: String = "sent")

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
                Contact(item.optString("id"), item.optString("name"), item.optString("about"))
            }
        }.getOrDefault(emptyList())
    }
    fun saveContacts(context: Context, contacts: List<Contact>) {
        val array = JSONArray()
        contacts.forEach { c ->
            array.put(JSONObject().put("id", c.id).put("name", c.name).put("about", c.about))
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
    var online by remember { mutableStateOf(LocalProfile.isDiscoverable(context)) }
    var dark by remember { mutableStateOf(true) }
    var tab by remember { mutableStateOf("Discover") }
    var genderFilter by remember { mutableStateOf("Everyone") }
    var selectedContact by remember { mutableStateOf<Contact?>(null) }
    var contacts by remember { mutableStateOf(LocalProfile.contacts(context)) }
    var serverUrl by remember { mutableStateOf(LocalProfile.serverUrl(context)) }
    var signalState by remember { mutableStateOf("Not connected") }
    var rtcIceServers by remember { mutableStateOf<List<PeerConnection.IceServer>>(emptyList()) }
    val activeUsers = remember { mutableStateListOf<Contact>() }
    val incomingRequests = remember { mutableStateListOf<Pair<String, Contact>>() }
    val liveMessages = remember { mutableStateMapOf<String, androidx.compose.runtime.snapshots.SnapshotStateList<ChatMessage>>() }
    val typingUsers = remember { mutableStateMapOf<String, Boolean>() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val signalingRef = remember { arrayOfNulls<SignalingClient>(1) }
    val callManagerRef = remember { arrayOfNulls<WebRtcCallManager>(1) }
    var activeCall by remember { mutableStateOf<Contact?>(null) }
    var incomingOffer by remember { mutableStateOf<Pair<Contact, JSONObject>?>(null) }
    var callStatus by remember { mutableStateOf("Calling…") }
    var callVideo by remember { mutableStateOf(false) }
    var microphoneOn by remember { mutableStateOf(true) }
    var cameraOn by remember { mutableStateOf(true) }
    var speakerOn by remember { mutableStateOf(false) }
    var remoteVideoTrack by remember { mutableStateOf<org.webrtc.VideoTrack?>(null) }
    var queuedCall by remember { mutableStateOf<Pair<Contact, Boolean>?>(null) }
    var queuedIncomingOffer by remember { mutableStateOf<Pair<Contact, JSONObject>?>(null) }
    val callPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val request = queuedCall
        val incoming = queuedIncomingOffer
        queuedCall = null
        queuedIncomingOffer = null
        val wantsVideo = incoming?.second?.optString("mode") == "video" || request?.second == true
        if ((request != null || incoming != null) && grants[Manifest.permission.RECORD_AUDIO] == true &&
            (!wantsVideo || grants[Manifest.permission.CAMERA] == true)) {
            val peer = incoming?.first ?: request!!.first
            callVideo = wantsVideo
            activeCall = peer
            val manager = WebRtcCallManager(context, peer.id, wantsVideo,
                sendSignal = { type, to, payload -> signalingRef[0]?.sendSignal(type, to, payload) },
                onState = { state -> mainHandler.post { callStatus = state; if (state == "Connected") NexaAlerts.stopCallTone() } },
                onRemoteVideo = { track -> mainHandler.post { remoteVideoTrack = track } },
                iceServers = rtcIceServers
            )
            callManagerRef[0] = manager
            speakerOn = wantsVideo
            manager.setSpeakerEnabled(wantsVideo)
            if (incoming != null) {
                manager.acceptOffer(incoming.second)
                incomingOffer = null
            } else { NexaAlerts.startRingbackTone(context); manager.createOffer() }
        } else {
            callStatus = if (wantsVideo) "Microphone and camera permission required" else "Microphone permission required"
        }
    }
    val signaling = remember {
        SignalingClient(
            onEvent = { event -> mainHandler.post {
                when (event.optString("type")) {
                    "registered" -> {
                        val servers = event.optJSONArray("iceServers") ?: JSONArray()
                        val parsedServers = mutableListOf<PeerConnection.IceServer>()
                        for (i in 0 until servers.length()) {
                            val item = servers.optJSONObject(i) ?: continue
                            val urls = item.optJSONArray("urls") ?: JSONArray()
                            val urlList = (0 until urls.length()).mapNotNull { urls.optString(it).takeIf { value -> value.isNotBlank() } }
                            if (urlList.isEmpty()) continue
                            val builder = PeerConnection.IceServer.builder(urlList)
                            val username = item.optString("username")
                            val credential = item.optString("credential")
                            if (username.isNotBlank()) builder.setUsername(username)
                            if (credential.isNotBlank()) builder.setPassword(credential)
                            parsedServers.add(builder.createIceServer())
                        }
                        rtcIceServers = parsedServers
                        signalState = if (event.optBoolean("turnConfigured")) "Connected · TURN ready" else "Connected · STUN only"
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
                                old?.avatarUrl.orEmpty(), old?.gender.orEmpty(), old?.age ?: 0))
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
                    "offer" -> {
                        val from = event.optString("from")
                        val payload = event.optJSONObject("payload") ?: JSONObject()
                        val peer = contacts.firstOrNull { it.id == from } ?: Contact(from, "Connected person")
                        if (payload.optString("mode") == "data") {
                            val manager = WebRtcCallManager(context, peer.id, false,
                                sendSignal = { type, to, body -> signalingRef[0]?.sendSignal(type, to, body) },
                                onState = { state -> mainHandler.post { signalState = state } },
                                onRemoteVideo = {},
                                iceServers = rtcIceServers,
                                onDataMessage = { raw -> mainHandler.post {
                                    runCatching { JSONObject(raw) }.getOrNull()?.let { packet ->
                                        if (packet.optString("type") == "text") {
                                            liveMessages.getOrPut(peer.id) { mutableStateListOf() }
                                                .add(ChatMessage(packet.optString("body"), false))
                                            if (selectedContact?.id != peer.id) NexaAlerts.post(context, "messages", peer.name, packet.optString("body"))
                                        }
                                    }
                                } },
                                onFileReceived = { name, mime, bytes -> mainHandler.post {
                                    liveMessages.getOrPut(peer.id) { mutableStateListOf() }
                                        .add(ChatMessage(if (mime.startsWith("audio/")) "Voice message" else name, false,
                                            if (mime.startsWith("image/")) bytes else null,
                                            if (mime.startsWith("audio/")) bytes else null))
                                    if (selectedContact?.id != peer.id) NexaAlerts.post(context, "messages", peer.name, if (mime.startsWith("audio/")) "Voice message" else "Photo")
                                } },
                                dataOnly = true
                            )
                            callManagerRef[0]?.close()
                            callManagerRef[0] = manager
                            manager.acceptOffer(payload)
                        } else {
                            incomingOffer = peer to payload
                            callStatus = "Incoming call"
                            val isVideoCall = payload.optString("mode") == "video"
                            NexaAlerts.post(context, if (isVideoCall) "video_calls" else "voice_calls",
                                if (isVideoCall) "Incoming video call" else "Incoming voice call", peer.name)
                            NexaAlerts.startCallTone(context, isVideoCall)
                        }
                    }
                    "answer" -> { NexaAlerts.stopCallTone(); event.optJSONObject("payload")?.let { callManagerRef[0]?.acceptAnswer(it) } }
                    "ice" -> event.optJSONObject("payload")?.let { callManagerRef[0]?.addRemoteIce(it) }
                    "bye" -> {
                        NexaAlerts.stopCallTone()
                        callManagerRef[0]?.close()
                        callManagerRef[0] = null
                        activeCall = null
                        incomingOffer = null
                        remoteVideoTrack = null
                        callStatus = "Call ended"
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
                        liveMessages.getOrPut(from) { mutableStateListOf() }.add(
                            ChatMessage(body, false,
                                if (mime.startsWith("image/")) bytes else null,
                                if (mime.startsWith("audio/")) bytes else null,
                                messageId = event.optString("id"), mimeType = mime, status = if (selectedContact?.id == from) "read" else event.optString("status", "delivered"))
                        )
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
            val profiles = runCatching { withContext(Dispatchers.IO) { NexaAuth.discoverProfiles(context, activeIds) } }.getOrDefault(emptyList())
            val presenceById = activeUsers.associateBy { it.id }
            val enriched = profiles.map { profile ->
                val presence = presenceById[profile.id]?.presence ?: "offline"
                Contact(profile.id, profile.name, profile.about, presence, profile.avatarUrl, profile.gender, profile.age)
            }
            activeUsers.clear()
            activeUsers.addAll(enriched)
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
        onDispose { lifecycle.removeObserver(observer); signaling.close(); callManagerRef[0]?.close() }
    }
    LaunchedEffect(selectedContact?.id) {
        selectedContact?.let { peer ->
            signaling.requestChatHistory(peer.id)
        }
    }
    LaunchedEffect(profileReady, serverUrl, profileName, profileAbout) {
        if (profileReady && serverUrl.isNotBlank()) {
            LocalProfile.saveServerUrl(context, serverUrl)
            signaling.connect(serverUrl, LocalProfile.id(context), profileName, profileAbout)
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
                onBack = { onboardingStep = 2 },
                onSave = { name, about, gender, age, avatarUri ->
                    profileSaving = true
                    Thread {
                        val result = runCatching {
                            val avatarUrl = if (avatarUri != null) NexaAuth.uploadAvatar(context, compressAvatar(context, avatarUri)) else profileAvatar
                            NexaAuth.upsertProfile(context, name, about, gender, age, avatarUrl)
                            LocalProfile.save(context, name, about, gender, age, avatarUrl)
                            avatarUrl
                        }
                        mainHandler.post {
                            profileSaving = false
                            result.onSuccess { avatarUrl ->
                                profileName = name.trim(); profileAbout = about.trim()
                                profileGender = gender; profileAge = age; profileAvatar = avatarUrl
                                profileReady = true
                            }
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
                                onClick = { tab = item.first },
                                icon = { Icon(item.second, contentDescription = item.third) },
                                label = { Text(item.third, fontSize = 10.sp, fontWeight = if (tab == item.first) FontWeight.SemiBold else FontWeight.Normal) }
                            )
                        }
                    }
                }
            ) { padding ->
                if (activeCall != null || incomingOffer != null) {
                    CallScreen(
                        contact = activeCall ?: incomingOffer!!.first,
                        incoming = incomingOffer != null && activeCall == null,
                        video = callVideo || (incomingOffer != null && incomingOffer!!.second.optString("mode") == "video"),
                        status = callStatus, microphoneOn = microphoneOn, cameraOn = cameraOn, speakerOn = speakerOn,
                        remoteTrack = remoteVideoTrack,
                        onSpeaker = {
                            speakerOn = !speakerOn
                            callManagerRef[0]?.setSpeakerEnabled(speakerOn)
                        },
                        onAttachRemoteRenderer = { renderer -> callManagerRef[0]?.attachRemoteRenderer(renderer) },
                        onAttachLocalRenderer = { renderer -> callManagerRef[0]?.attachLocalRenderer(renderer) },
                        onAccept = {
                            NexaAlerts.stopCallTone()
                            callStatus = "Connecting…"
                            val pending = incomingOffer
                            if (pending != null) {
                                val wantsVideo = pending.second.optString("mode") == "video"
                                val required = if (wantsVideo) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
                                    else arrayOf(Manifest.permission.RECORD_AUDIO)
                                val missing = required.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                                if (missing.isNotEmpty()) {
                                    queuedIncomingOffer = pending
                                    callPermissionLauncher.launch(missing.toTypedArray())
                                } else {
                                    activeCall = pending.first
                                    callVideo = wantsVideo
                                    val manager = WebRtcCallManager(context, pending.first.id, wantsVideo,
                                        sendSignal = { type, to, payload -> signaling.sendSignal(type, to, payload) },
                                        onState = { state -> mainHandler.post { callStatus = state; if (state == "Connected") NexaAlerts.stopCallTone() } },
                                        onRemoteVideo = { track -> mainHandler.post { remoteVideoTrack = track } },
                                     iceServers = rtcIceServers)
                                    callManagerRef[0] = manager
                                    speakerOn = wantsVideo
                                    manager.setSpeakerEnabled(wantsVideo)
                                    manager.acceptOffer(pending.second)
                                    incomingOffer = null
                                }
                            }
                        },
                        onMute = {
                            microphoneOn = !microphoneOn
                            callManagerRef[0]?.setMicrophoneEnabled(microphoneOn)
                        },
                        onCamera = {
                            cameraOn = !cameraOn
                            callManagerRef[0]?.setCameraEnabled(cameraOn)
                        },
                        onFlipCamera = { callManagerRef[0]?.switchCamera() },
                        onEnd = {
                            NexaAlerts.stopCallTone()
                            activeCall?.let { signaling.sendSignal("bye", it.id) }
                            incomingOffer?.first?.let { signaling.sendSignal("bye", it.id) }
                            callManagerRef[0]?.close()
                            callManagerRef[0] = null
                            activeCall = null; incomingOffer = null; remoteVideoTrack = null
                        }
                    )
                } else if (selectedContact != null) {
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
                        onVoiceCall = { video ->
                            val required = if (video) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
                                else arrayOf(Manifest.permission.RECORD_AUDIO)
                            val missing = required.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                            if (missing.isNotEmpty()) {
                                queuedCall = selectedContact!! to video
                                callPermissionLauncher.launch(missing.toTypedArray())
                            } else {
                                val peer = selectedContact!!
                                callManagerRef[0]?.close()
                                callVideo = video; activeCall = peer
                                val manager = WebRtcCallManager(context, peer.id, video,
                                    sendSignal = { type, to, payload -> signaling.sendSignal(type, to, payload) },
                                    onState = { state -> mainHandler.post { callStatus = state; if (state == "Connected") NexaAlerts.stopCallTone() } },
                                    onRemoteVideo = { track -> mainHandler.post { remoteVideoTrack = track } },
                                        iceServers = rtcIceServers)
                                callManagerRef[0] = manager
                                speakerOn = video
                                manager.setSpeakerEnabled(video)
                                signaling.sendSignal("call-state", peer.id, JSONObject().put("mode", if (video) "video" else "voice"))
                                NexaAlerts.startRingbackTone(context)
                                manager.createOffer()
                            }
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
                        contacts = contacts, fg = fg, muted = secondary, panel = panel,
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
                        onOnlineChange = { visible ->
                            online = visible
                            LocalProfile.saveDiscoverable(context, visible)
                            Thread {
                                runCatching { NexaAuth.upsertProfile(context, profileName, profileAbout, profileGender, profileAge, profileAvatar, visible) }
                            }.start()
                        },
                        onDarkChange = { dark = it },
                        serverUrl = serverUrl, signalState = signalState,
                        onServerUrlChange = { serverUrl = it; LocalProfile.saveServerUrl(context, it) },
                        onDisconnect = { signaling.close(); signalState = "Offline" },
                        onSave = { name, about, gender, age, avatarUri ->
                            Thread {
                                val result = runCatching {
                                    val avatarUrl = if (avatarUri != null) NexaAuth.uploadAvatar(context, compressAvatar(context, avatarUri)) else profileAvatar
                                    NexaAuth.upsertProfile(context, name, about, gender, age, avatarUrl, online)
                                    LocalProfile.save(context, name, about, gender, age, avatarUrl)
                                    avatarUrl
                                }
                                mainHandler.post {
                                    result.onSuccess { avatarUrl ->
                                        profileName = name; profileAbout = about; profileGender = gender
                                        profileAge = age; profileAvatar = avatarUrl
                                        signaling.updateProfile(name, about)
                                    }
                                }
                            }.start()
                        },
                        padding = padding
                    )
                    else -> ActiveScreen(
                        name = profileName, online = online, fg = fg, muted = secondary,
                        panel = panel, padding = padding, users = activeUsers.toList(),
                        signalState = signalState, genderFilter = genderFilter,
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

@Composable
private fun AvatarView(url: String, name: String, size: Dp, localUri: Uri? = null) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, url, localUri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = if (localUri != null) {
                    context.contentResolver.openInputStream(localUri)?.use { it.readBytes() } ?: byteArrayOf()
                } else if (url.isNotBlank()) URL(url).openStream().use { it.readBytes() } else byteArrayOf()
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }
    }
    Box(Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(Violet, Aqua))), Alignment.Center) {
        if (bitmap != null) Image(bitmap!!.asImageBitmap(), contentDescription = "$name avatar",
            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(name.take(1).uppercase().ifBlank { "N" }, color = Color.White,
            fontSize = (size.value * 0.38f).sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun IntroScreen(page: Int, onContinue: () -> Unit, onSkip: () -> Unit, fg: Color, muted: Color, dark: Boolean) {
    val titles = listOf("Nexa Connect", "Chat Freely", "Call Anyone")
    val subtitles = listOf(
        "Meet new people, make real connections in a secure and private way.",
        "Send text, share images and voice messages instantly.",
        "Enjoy voice and video calls with your connections."
    )
    val details = listOf(
        "Connect • Chat • Call",
        "Text • Images • Voice messages",
        "Private voice • Video calls"
    )
    val icons = listOf(Icons.Default.PeopleAlt, Icons.Default.Forum, Icons.Default.Videocam)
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
private fun ProfileSetupScreen(
    fg: Color, muted: Color, panel: Color, saving: Boolean, onBack: () -> Unit,
    onSave: (String, String, String, Int, Uri?) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var about by remember { mutableStateOf("") }
    var gender by remember { mutableStateOf("Prefer not to say") }
    var ageText by remember { mutableStateOf("") }
    var avatarUri by remember { mutableStateOf<Uri?>(null) }
    var genderExpanded by remember { mutableStateOf(false) }
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { avatarUri = it }
    val genderOptions = listOf("Woman", "Man", "Non-binary", "Prefer not to say")
    Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(24.dp)) {
        TextButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null); Text(" Back") }
        Spacer(Modifier.height(20.dp))
        Text("Create your profile", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
        Text("Choose how people see you in Discover.", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarView("", name.ifBlank { "Nexa" }, 76.dp, avatarUri)
            Spacer(Modifier.width(14.dp))
            Column {
                Text("Your avatar", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("A real photo or an image you choose.", color = Muted, fontSize = 11.sp)
                TextButton(onClick = { avatarPicker.launch("image/*") }) { Text(if (avatarUri == null) "Choose photo" else "Change photo") }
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
        Text("Age", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(value = ageText, onValueChange = { ageText = it.filter(Char::isDigit).take(2) },
            modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Your age") })
        Spacer(Modifier.height(14.dp))
        Text("About (optional)", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(value = about, onValueChange = { about = it.take(100) },
            modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 3, placeholder = { Text("A little about you…") })
        Spacer(Modifier.height(24.dp))
        Button(onClick = {
            val age = ageText.toIntOrNull()
            if (name.isNotBlank() && age != null && age in 13..99) onSave(name.trim(), about.trim(), gender, age, avatarUri)
        }, enabled = name.isNotBlank() && ageText.toIntOrNull()?.let { it in 13..99 } == true && !saving,
            modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)) {
            if (saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
            else Text("Continue to Nexa", fontWeight = FontWeight.Bold)
        }
        if (ageText.isNotBlank() && ageText.toIntOrNull()?.let { it in 13..99 } != true)
            Text("Age must be between 13 and 99.", color = Color(0xFFFF9A9A), fontSize = 11.sp)
    }
}

@Composable
private fun ActiveScreen(
    name: String, online: Boolean, fg: Color, muted: Color, panel: Color,
    padding: PaddingValues, users: List<Contact>, signalState: String,
    genderFilter: String, onGenderFilterChange: (String) -> Unit,
    onConnect: (Contact) -> Unit, onOnlineChange: (Boolean) -> Unit
) {
    var query by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Discover", color = fg, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                    Text("Meet new people. Start a conversation.", color = muted, fontSize = 11.sp)
                }
                Box(Modifier.size(43.dp).clip(RoundedCornerShape(14.dp))
                    .background(Brush.linearGradient(listOf(Violet, Aqua))), Alignment.Center) {
                    Icon(Icons.Default.Explore, null, tint = Ink)
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(19.dp)).background(panel).padding(15.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Your visibility", color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text(if (online) "You appear online by default" else "You are hidden from discovery",
                        color = muted, fontSize = 10.sp)
                }
                Switch(checked = online, onCheckedChange = onOnlineChange)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Everyone", "Women", "Men").forEach { option ->
                    FilterChip(selected = genderFilter == option, onClick = { onGenderFilterChange(option) },
                        label = { Text(option, fontSize = 11.sp) }, leadingIcon = if (genderFilter == option) ({ Icon(Icons.Default.Check, null, modifier = Modifier.size(15.dp)) }) else null)
                }
            }
        }
        item {
            OutlinedTextField(value = query, onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Search people") }, leadingIcon = { Icon(Icons.Default.Search, null) },
                shape = RoundedCornerShape(16.dp))
        }
        if (users.isEmpty()) item {
            EmptyState(if (online) "No one online yet" else "You are offline",
                "People who are online will appear here. Invite someone to Nexa Connect to get started.",
                Icons.Default.Explore, fg, muted)
        }
        items(users.filter { user ->
            user.name.contains(query, ignoreCase = true) && when (genderFilter) {
                "Women" -> user.gender.equals("Woman", true)
                "Men" -> user.gender.equals("Man", true)
                else -> true
            }
        }, key = { it.id }) { user ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(panel).padding(13.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AvatarView(user.avatarUrl, user.name, 54.dp)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(user.name, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
                        Spacer(Modifier.width(7.dp))
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (user.presence == "online") Color(0xFF39D98A) else Color(0xFFE7B85C)))
                        Text(if (user.presence == "online") "Active" else "Away", color = if (user.presence == "online") Color(0xFF39D98A) else Color(0xFFE7B85C), fontSize = 10.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(listOf(user.gender.takeIf { it.isNotBlank() }, user.age.takeIf { it > 0 }?.let { "$it years" }).filterNotNull().joinToString(" • "),
                        color = muted, fontSize = 11.sp)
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
                    Text("Only your selected profile details are public to signed-in users. Chats and calls are not stored.",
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
    Column(Modifier.fillMaxSize().padding(padding).padding(20.dp)) {
        Text("Connections", color = fg, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text("People you have connected with", color = muted, fontSize = 11.sp)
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
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            items(contacts, key = { it.id }) { contact ->
                ContactRow(contact, fg, muted, panel, onOpen) {
                    onRemove(contact)
                }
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
    Column(Modifier.fillMaxSize().padding(padding).padding(20.dp)) {
        Text("Inbox", color = fg, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text("Temporary conversations · messages expire after 12 hours", color = muted, fontSize = 11.sp)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search people or recent messages") }, leadingIcon = { Icon(Icons.Default.Search, null) },
            singleLine = true, shape = RoundedCornerShape(16.dp))
        Spacer(Modifier.height(12.dp))
        if (contacts.isEmpty()) EmptyState("Your inbox is waiting", "People you connect with will appear here. Their names remain on this phone; message history expires from the server after 12 hours.", Icons.Default.ChatBubbleOutline, fg, muted)
        else if (filteredContacts.isEmpty()) EmptyState("No matches", "Try another name or message keyword.", Icons.Default.Search, fg, muted)
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            items(filteredContacts, key = { it.id }) { contact ->
                val conversation = messages[contact.id].orEmpty()
                val lastMessage = conversation.lastOrNull()
                val unreadCount = conversation.count { !it.mine && it.status != "read" }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(panel)
                    .clickable { onOpen(contact) }.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                    AvatarView(contact.avatarUrl, contact.name, 46.dp)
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
    onVoiceCall: (Boolean) -> Unit, onSendFile: (String, String, ByteArray) -> Unit,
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
            IconButton(onClick = { onVoiceCall(false) }) { Icon(Icons.Default.Call, null, tint = Aqua) }
            IconButton(onClick = { onVoiceCall(true) }) { Icon(Icons.Default.Videocam, null, tint = Aqua) }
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
private fun CallScreen(
    contact: Contact, incoming: Boolean, video: Boolean, status: String,
    microphoneOn: Boolean, cameraOn: Boolean, speakerOn: Boolean, remoteTrack: org.webrtc.VideoTrack?,
    onSpeaker: () -> Unit,
    onAttachRemoteRenderer: (org.webrtc.SurfaceViewRenderer) -> Unit,
    onAttachLocalRenderer: (org.webrtc.SurfaceViewRenderer) -> Unit,
    onAccept: () -> Unit, onMute: () -> Unit, onCamera: () -> Unit, onFlipCamera: () -> Unit, onEnd: () -> Unit
) {
    val connected = status.equals("Connected", ignoreCase = true)
    val waiting = status.contains("Connecting", true) || status.contains("Calling", true) || status.contains("Ringing", true)
    val statusLabel = when {
        connected -> "Connected"
        status.contains("failed", true) -> "Connection failed"
        status.contains("reconnect", true) -> "Reconnecting…"
        incoming -> "Incoming call"
        status.contains("Ringing", true) -> "Ringing…"
        status.contains("Calling", true) -> "Calling…"
        else -> "Connecting…"
    }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF101827), Color(0xFF080D17), Color(0xFF03060C))))) {
        if (video && !incoming) {
            AndroidView(factory = { ctx -> org.webrtc.SurfaceViewRenderer(ctx).also { renderer ->
                renderer.setZOrderMediaOverlay(false); onAttachRemoteRenderer(renderer)
            } }, modifier = Modifier.fillMaxSize(), update = { })
            if (remoteTrack == null) {
                Column(Modifier.align(Alignment.Center).padding(bottom = 90.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(112.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF526B91), Color(0xFF263650)))), Alignment.Center) {
                        Text(contact.name.take(1).uppercase(), color = Color.White, fontSize = 46.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(contact.name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Text(statusLabel, color = Color(0xFFD2D9E5), fontSize = 13.sp)
                }
            }
            if (cameraOn) {
                AndroidView(factory = { ctx -> org.webrtc.SurfaceViewRenderer(ctx).also { renderer ->
                    renderer.setZOrderMediaOverlay(true); onAttachLocalRenderer(renderer)
                } }, modifier = Modifier.align(Alignment.TopEnd).padding(top = 54.dp, end = 18.dp).width(104.dp).height(150.dp).clip(RoundedCornerShape(18.dp)), update = { })
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 34.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(142.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF49658A), Color(0xFF24354E)))), Alignment.Center) {
                    Text(contact.name.take(1).uppercase(), color = Color.White, fontSize = 58.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(24.dp))
                Text(contact.name, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(statusLabel, color = Color(0xFFB9C6D8), fontSize = 14.sp)
                if (waiting) { Spacer(Modifier.height(10.dp)); Text("Nexa Connect • Private call", color = Color(0xFF77869B), fontSize = 11.sp) }
            }
        }
        if (video && !incoming) {
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(start = 20.dp, top = 22.dp, end = 138.dp), verticalAlignment = Alignment.CenterVertically) {
                Column { Text(contact.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold); Text(statusLabel, color = Color(0xFFD1D8E3), fontSize = 12.sp) }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE9080D17), Color(0xFF080D17)))).padding(start = 22.dp, end = 22.dp, top = 42.dp, bottom = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (incoming) {
                Text("Incoming " + (if (video) "video " else "") + "call", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(22.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconButton(onClick = onEnd, modifier = Modifier.size(64.dp).background(Color(0xFFE44755), CircleShape)) { Icon(Icons.Default.CallEnd, null, tint = Color.White, modifier = Modifier.size(27.dp)) }
                        Spacer(Modifier.height(7.dp)); Text("Decline", color = Color.White, fontSize = 12.sp)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconButton(onClick = onAccept, modifier = Modifier.size(64.dp).background(Color(0xFF16A765), CircleShape)) { Icon(Icons.Default.Call, null, tint = Color.White, modifier = Modifier.size(27.dp)) }
                        Spacer(Modifier.height(7.dp)); Text("Accept", color = Color.White, fontSize = 12.sp)
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    CallActionButton(if (microphoneOn) Icons.Default.Mic else Icons.Default.MicOff, if (microphoneOn) "Mute" else "Unmute", !microphoneOn, onClick = onMute)
                    Spacer(Modifier.width(18.dp))
                    CallActionButton(if (speakerOn) Icons.Default.VolumeUp else Icons.Default.VolumeDown, if (speakerOn) "Speaker" else "Earpiece", speakerOn, onClick = onSpeaker)
                    if (video) { Spacer(Modifier.width(18.dp)); CallActionButton(if (cameraOn) Icons.Default.Videocam else Icons.Default.VideocamOff, if (cameraOn) "Camera on" else "Camera off", !cameraOn, onClick = onCamera); Spacer(Modifier.width(12.dp)); CallActionButton(Icons.Default.Cached, "Flip", false, onClick = onFlipCamera) }
                    Spacer(Modifier.width(24.dp)); CallActionButton(Icons.Default.CallEnd, "End", true, danger = true, onClick = onEnd)
                }
            }
        }
    }
}

@Composable
private fun CallActionButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean, danger: Boolean = false, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick, modifier = Modifier.size(58.dp).background(when { danger -> Color(0xFFE44755); active -> Color(0xFF52627A); else -> Color(0xFF263449) }, CircleShape)) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.height(7.dp)); Text(label, color = Color.White, fontSize = 11.sp)
    }
}
@Composable
private fun ProfileScreen(
    name: String, about: String, gender: String, age: Int, avatarUrl: String,
    online: Boolean, dark: Boolean, fg: Color, muted: Color, onSignedOut: () -> Unit,
    panel: Color, onOnlineChange: (Boolean) -> Unit, onDarkChange: (Boolean) -> Unit,
    serverUrl: String, signalState: String, onServerUrlChange: (String) -> Unit, onDisconnect: () -> Unit,
    onSave: (String, String, String, Int, Uri?) -> Unit, padding: PaddingValues
) {
    val context = LocalContext.current
    var editName by remember(name) { mutableStateOf(name) }
    var editAbout by remember(about) { mutableStateOf(about) }
    var editGender by remember(gender) { mutableStateOf(gender) }
    var editAge by remember(age) { mutableStateOf(age.toString()) }
    var avatarUri by remember { mutableStateOf<Uri?>(null) }
    var genderExpanded by remember { mutableStateOf(false) }
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { avatarUri = it }
    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("Your profile", color = fg, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text("Verification center", color = fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Spacer(Modifier.height(9.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(panel).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.FactCheck, null, tint = Aqua)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text("Gender", color = fg, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                Text("Self-declared · Not independently verified", color = muted, fontSize = 10.sp)
            }
            Text("Pending", color = muted, fontSize = 10.sp)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(panel).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.LocationOn, null, tint = Aqua)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text("Location", color = fg, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                Text("Location verification is not enabled yet", color = muted, fontSize = 10.sp)
            }
            Text("Pending", color = muted, fontSize = 10.sp)
        }
        Text("Your chosen profile details appear in Discover.", color = muted, fontSize = 11.sp)
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(panel).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            AvatarView(avatarUrl, name, 58.dp, avatarUri)
            Column(Modifier.weight(1f).padding(start = 13.dp)) {
                Text(name, color = fg, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(if (online) "Visible as active" else "Hidden from Discover", color = if (online) Aqua else muted, fontSize = 10.sp)
                TextButton(onClick = { avatarPicker.launch("image/*") }) { Text(if (avatarUri == null) "Change avatar" else "Photo selected") }
            }
            Switch(checked = online, onCheckedChange = onOnlineChange)
        }
        Spacer(Modifier.height(15.dp))
        OutlinedTextField(value = editName, onValueChange = { editName = it.take(32) },
            modifier = Modifier.fillMaxWidth(), label = { Text("Display name") }, singleLine = true)
        Spacer(Modifier.height(10.dp))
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
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(value = editAge, onValueChange = { editAge = it.filter(Char::isDigit).take(2) },
            modifier = Modifier.fillMaxWidth(), label = { Text("Age") }, singleLine = true)
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(value = editAbout, onValueChange = { editAbout = it.take(100) },
            modifier = Modifier.fillMaxWidth(), label = { Text("About") }, maxLines = 3)
        Spacer(Modifier.height(10.dp))
        Button(onClick = {
            val parsedAge = editAge.toIntOrNull()
            if (editName.isNotBlank() && parsedAge != null && parsedAge in 13..99)
                onSave(editName.trim(), editAbout.trim(), editGender, parsedAge, avatarUri)
        }, enabled = editName.isNotBlank() && editAge.toIntOrNull()?.let { it in 13..99 } == true,
            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) { Text("Save profile") }
        Spacer(Modifier.height(12.dp))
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
        val voiceSoundPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) runCatching {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                NexaAlerts.setVoiceCallUri(context, uri); NexaAlerts.ensureChannels(context); NexaAlerts.preview(context, uri)
            }
        }
        val videoSoundPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) runCatching {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                NexaAlerts.setVideoCallUri(context, uri); NexaAlerts.ensureChannels(context); NexaAlerts.preview(context, uri)
            }
        }
        val ringbackSoundPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) runCatching {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                NexaAlerts.setRingbackUri(context, uri); NexaAlerts.preview(context, uri)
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
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Incoming voice call ringtone", color = fg, fontSize = 12.sp)
                Text(if (NexaAlerts.hasCustomVoiceCall(context)) "Custom sound selected" else "Nexa voice ringtone", color = muted, fontSize = 10.sp)
            }
            TextButton(onClick = { voiceSoundPicker.launch(arrayOf("audio/*")) }) { Text("Choose") }
            TextButton(onClick = { NexaAlerts.preview(context, NexaAlerts.voiceCallUri(context)) }) { Text("Preview") }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Incoming video call ringtone", color = fg, fontSize = 12.sp)
                Text(if (NexaAlerts.hasCustomVideoCall(context)) "Custom sound selected" else "Nexa video ringtone", color = muted, fontSize = 10.sp)
            }
            TextButton(onClick = { videoSoundPicker.launch(arrayOf("audio/*")) }) { Text("Choose") }
            TextButton(onClick = { NexaAlerts.preview(context, NexaAlerts.videoCallUri(context)) }) { Text("Preview") }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Outgoing ringback tone", color = fg, fontSize = 12.sp)
                Text(if (NexaAlerts.hasCustomRingback(context)) "Custom sound selected" else "Nexa ringback tone", color = muted, fontSize = 10.sp)
            }
            TextButton(onClick = { ringbackSoundPicker.launch(arrayOf("audio/*")) }) { Text("Choose") }
            TextButton(onClick = { NexaAlerts.preview(context, NexaAlerts.ringbackUri(context)) }) { Text("Preview") }
        }
        Text("Each sound has its own setting. Android may keep an older notification channel preference until the app's notification channel settings are refreshed.", color = muted, fontSize = 10.sp)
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
