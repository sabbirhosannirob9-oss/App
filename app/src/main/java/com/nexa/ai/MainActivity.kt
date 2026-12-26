package com.nexa.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Ink = Color(0xFF080D17)
private val Panel = Color(0xFF121C2B)
private val Panel2 = Color(0xFF1B2A3E)
private val Aqua = Color(0xFF63E6D0)
private val Violet = Color(0xFF9B8CFF)
private val Muted = Color(0xFF91A0B5)

private data class ChatMessage(val body: String, val mine: Boolean)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MessengerApp() }
    }
}

@Composable
private fun MessengerApp() {
    var tab by remember { mutableStateOf("Home") }
    var dark by remember { mutableStateOf(true) }
    var activeChat by remember { mutableStateOf(false) }
    var activeCall by remember { mutableStateOf(false) }
    val messages = remember { mutableStateListOf<ChatMessage>() }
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
        Scaffold(
            containerColor = bg,
            bottomBar = {
                if (!activeChat && !activeCall) NavigationBar(containerColor = panel) {
                    listOf(
                        Triple("Home", Icons.Default.Home, "Home"),
                        Triple("Chats", Icons.Default.ChatBubble, "Chats"),
                        Triple("Calls", Icons.Default.Call, "Calls"),
                        Triple("Profile", Icons.Default.Person, "Profile")
                    ).forEach { item ->
                        NavigationBarItem(
                            selected = tab == item.first,
                            onClick = { tab = item.first },
                            icon = { Icon(item.second, contentDescription = item.third) },
                            label = { Text(item.first, fontSize = 10.sp) }
                        )
                    }
                }
            }
        ) { padding ->
            when {
                activeCall -> CallScreen(
                    fg, secondary, onEnd = { activeCall = false },
                    video = true
                )
                activeChat -> ChatScreen(
                    messages = messages, fg = fg, muted = secondary, panel = panel,
                    onBack = { activeChat = false },
                    onVoiceCall = { activeCall = true },
                    onVideoCall = { activeCall = true }
                )
                else -> when (tab) {
                    "Chats" -> EmptyListScreen("Your chats", "Start a private conversation. Messages will only live in this app session.", Icons.Default.ChatBubble, fg, secondary, padding) {
                        activeChat = true
                    }
                    "Calls" -> EmptyListScreen("Calls", "Your call activity is not saved. Start a peer-to-peer call from a chat.", Icons.Default.Call, fg, secondary, padding) {
                        activeChat = true
                    }
                    "Profile" -> ProfileScreen(dark, { dark = it }, fg, secondary, panel, padding)
                    else -> HomeScreen(fg, secondary, panel, dark, padding,
                        onStart = { activeChat = true },
                        onCalls = { tab = "Calls" })
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    fg: Color, muted: Color, panel: Color, dark: Boolean, padding: PaddingValues,
    onStart: () -> Unit, onCalls: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("NEXA CHAT", color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("Private conversations. Direct connections.", color = muted, fontSize = 11.sp)
                }
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(15.dp))
                    .background(Brush.linearGradient(listOf(Aqua, Violet))), Alignment.Center) {
                    Icon(Icons.Default.Forum, null, tint = Ink)
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF173D48), Color(0xFF302858), Color(0xFF172236))))
                .padding(22.dp)) {
                Text("REAL-TIME • PEER TO PEER", color = Aqua, fontSize = 10.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                Spacer(Modifier.height(12.dp))
                Text("Talk. See. Share.\nDirectly.", color = Color.White, fontSize = 30.sp,
                    lineHeight = 35.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(9.dp))
                Text("Voice calls, video calls, photos and voice messages — without a message archive.",
                    color = Color(0xFFD0D8E7), fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(18.dp))
                Button(onClick = onStart, shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Aqua, contentColor = Ink)) {
                    Text("Start chatting", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.Default.ArrowForward, null)
                }
            }
        }
        item {
            Text("Your communication tools", color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FeatureTile("Voice call", "Clear audio", Icons.Default.Call, fg, muted, panel, Modifier.weight(1f), onCalls)
                FeatureTile("Video call", "Face to face", Icons.Default.Videocam, fg, muted, panel, Modifier.weight(1f), onStart)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FeatureTile("Voice message", "Speak instead of typing", Icons.Default.Mic, fg, muted, panel, Modifier.weight(1f), onStart)
                FeatureTile("Photo sharing", "Send in a chat", Icons.Default.Image, fg, muted, panel, Modifier.weight(1f), onStart)
            }
        }
        item {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(panel).padding(15.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Lock, null, tint = Violet)
                Spacer(Modifier.width(11.dp))
                Column {
                    Text("No permanent message storage", color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text("This preview keeps messages in memory only.", color = muted, fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun FeatureTile(
    title: String, detail: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    fg: Color, muted: Color, panel: Color, modifier: Modifier, onClick: () -> Unit
) {
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(panel).clickable(onClick = onClick).padding(15.dp)) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(Panel2), Alignment.Center) {
            Icon(icon, null, tint = Aqua)
        }
        Spacer(Modifier.height(12.dp))
        Text(title, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Spacer(Modifier.height(4.dp))
        Text(detail, color = muted, fontSize = 10.sp)
    }
}

@Composable
private fun EmptyListScreen(
    title: String, description: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    fg: Color, muted: Color, padding: PaddingValues, onStart: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(padding).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(76.dp).clip(RoundedCornerShape(25.dp)).background(Panel2), Alignment.Center) {
            Icon(icon, null, tint = Aqua, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text(title, color = fg, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(7.dp))
        Text(description, color = muted, fontSize = 12.sp, lineHeight = 18.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Button(onClick = onStart, shape = RoundedCornerShape(14.dp)) { Text("Start now") }
    }
}

@Composable
private fun ChatScreen(
    messages: MutableList<ChatMessage>, fg: Color, muted: Color, panel: Color,
    onBack: () -> Unit, onVoiceCall: () -> Unit, onVideoCall: () -> Unit
) {
    var draft by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().background(Ink)) {
        Row(Modifier.fillMaxWidth().background(Panel).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null, tint = fg) }
            Box(Modifier.size(38.dp).clip(CircleShape).background(Panel2), Alignment.Center) {
                Icon(Icons.Default.Person, null, tint = Aqua)
            }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text("New conversation", color = fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text("Not connected", color = muted, fontSize = 10.sp)
            }
            IconButton(onClick = onVoiceCall) { Icon(Icons.Default.Call, null, tint = Aqua) }
            IconButton(onClick = onVideoCall) { Icon(Icons.Default.Videocam, null, tint = Aqua) }
        }
        if (messages.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Icon(Icons.Default.Lock, null, tint = Violet, modifier = Modifier.size(32.dp))
                Spacer(Modifier.height(12.dp))
                Text("A temporary conversation", color = fg, fontWeight = FontWeight.Bold)
                Text("Messages disappear when this session ends.", color = muted, fontSize = 11.sp)
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp),
                contentPadding = PaddingValues(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(messages) { message ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.mine) Arrangement.End else Arrangement.Start) {
                        Text(message.body, Modifier.widthIn(max = 290.dp).clip(RoundedCornerShape(17.dp))
                            .background(if (message.mine) Color(0xFF20514F) else panel).padding(13.dp),
                            color = fg, fontSize = 13.sp)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(Panel).padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { }) { Icon(Icons.Default.Add, null, tint = muted) }
            BasicTextField(value = draft, onValueChange = { draft = it }, modifier = Modifier.weight(1f)
                .clip(RoundedCornerShape(18.dp)).background(Panel2).padding(horizontal = 14.dp, vertical = 12.dp),
                textStyle = androidx.compose.ui.text.TextStyle(color = fg, fontSize = 13.sp),
                decorationBox = { inner ->
                    if (draft.isEmpty()) Text("Write a message…", color = muted, fontSize = 12.sp)
                    inner()
                })
            IconButton(onClick = {
                val value = draft.trim()
                if (value.isNotEmpty()) {
                    messages.add(ChatMessage(value, true))
                    draft = ""
                }
            }) { Icon(Icons.Default.Send, null, tint = Aqua) }
        }
    }
}

@Composable
private fun CallScreen(fg: Color, muted: Color, onEnd: () -> Unit, video: Boolean) {
    Column(Modifier.fillMaxSize().background(Color(0xFF080D17)).padding(26.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (video) "Video call" else "Voice call", color = fg, fontSize = 13.sp)
            Spacer(Modifier.height(54.dp))
            Box(Modifier.size(112.dp).clip(CircleShape)
                .background(Brush.linearGradient(listOf(Aqua, Violet))), Alignment.Center) {
                Icon(Icons.Default.Person, null, tint = Ink, modifier = Modifier.size(56.dp))
            }
            Spacer(Modifier.height(20.dp))
            Text("Waiting for peer", color = fg, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("Signaling and WebRTC connection are not connected yet.", color = muted,
                fontSize = 11.sp, textAlign = TextAlign.Center)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledIconButton(onClick = { }, colors = IconButtonDefaults.filledIconButtonColors(containerColor = Panel2)) {
                Icon(Icons.Default.MicOff, null)
            }
            FilledIconButton(onClick = onEnd,
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFFE54858)),
                modifier = Modifier.size(64.dp)) {
                Icon(Icons.Default.CallEnd, null)
            }
            FilledIconButton(onClick = { }, colors = IconButtonDefaults.filledIconButtonColors(containerColor = Panel2)) {
                Icon(Icons.Default.Videocam, null)
            }
        }
    }
}

@Composable
private fun ProfileScreen(
    dark: Boolean, setDark: (Boolean) -> Unit, fg: Color, muted: Color, panel: Color, padding: PaddingValues
) {
    Column(Modifier.fillMaxSize().padding(padding).padding(20.dp)) {
        Text("Profile & privacy", color = fg, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text("Control your app experience.", color = muted, fontSize = 12.sp)
        Spacer(Modifier.height(22.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(panel).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(CircleShape).background(Panel2), Alignment.Center) {
                Icon(Icons.Default.Person, null, tint = Aqua, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.width(13.dp))
            Column {
                Text("Guest profile", color = fg, fontWeight = FontWeight.SemiBold)
                Text("Account setup will be added with peer identity.", color = muted, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(panel).padding(15.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.DarkMode, null, tint = Violet)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Dark appearance", color = fg, fontWeight = FontWeight.SemiBold)
                Text("Switch dark and light theme", color = muted, fontSize = 10.sp)
            }
            Switch(checked = dark, onCheckedChange = setDark)
        }
        Spacer(Modifier.height(18.dp))
        Text("Privacy mode", color = fg, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("No database, no message archive and no call history. Session content stays in RAM and is cleared when the app process ends.",
            color = muted, fontSize = 12.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(18.dp))
        Text("Nexa Chat • Preview 2.0.0", color = muted, fontSize = 10.sp)
    }
}
