package com.nexa.ai

import android.os.Bundle
import android.util.Base64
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Midnight = Color(0xFF080B14)
private val SurfaceDark = Color(0xFF111827)
private val SurfaceRaised = Color(0xFF1B2940)
private val Mint = Color(0xFF65E4D3)
private val Lavender = Color(0xFF9B8CFF)
private val SecondaryText = Color(0xFF9AA8BC)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NexaRoot() }
    }
}

@Composable
private fun NexaRoot() {
    val context = LocalContext.current
    val preferences = remember { context.getSharedPreferences("nexa_preferences", android.content.Context.MODE_PRIVATE) }
    var dark by remember { mutableStateOf(preferences.getBoolean("dark_mode", true)) }
    var selected by remember { mutableStateOf("Home") }
    var prompt by remember { mutableStateOf("") }
    var messages by remember {
        mutableStateOf(
            preferences.getString("chat_messages", null)
                ?.lineSequence()
                ?.filter { it.isNotBlank() }
                ?.mapNotNull { row ->
                    runCatching {
                        val parts = row.split("|", limit = 2)
                        Base64.decode(parts[1], Base64.NO_WRAP).toString(Charsets.UTF_8) to (parts[0] == "1")
                    }.getOrNull()
                }?.toList() ?: emptyList()
        )
    }
    LaunchedEffect(dark) { preferences.edit().putBoolean("dark_mode", dark).apply() }
    LaunchedEffect(messages) {
        val encoded = messages.joinToString("\n") { (message, isUser) ->
            (if (isUser) "1" else "0") + "|" + Base64.encodeToString(message.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }
        preferences.edit().putString("chat_messages", encoded).apply()
    }
    val background = if (dark) Midnight else Color(0xFFF3F5FA)
    val surface = if (dark) SurfaceDark else Color.White
    val foreground = if (dark) Color(0xFFF4F7FC) else Color(0xFF172033)
    val muted = if (dark) SecondaryText else Color(0xFF68758A)

    MaterialTheme(colorScheme = if (dark) darkColorScheme(
        background = background, surface = surface, onBackground = foreground,
        onSurface = foreground, primary = Mint, secondary = Lavender
    ) else lightColorScheme(
        background = background, surface = surface, onBackground = foreground,
        onSurface = foreground, primary = Color(0xFF087F78), secondary = Color(0xFF6554C0)
    )) {
        Scaffold(
            containerColor = background,
            bottomBar = {
                NavigationBar(containerColor = surface) {
                    listOf("Home", "Chat", "History", "Settings").forEach { item ->
                        NavigationBarItem(
                            selected = selected == item,
                            onClick = { selected = item },
                            icon = {
                                Icon(when (item) {
                                    "Home" -> Icons.Default.Home
                                    "Chat" -> Icons.Default.AutoAwesome
                                    "History" -> Icons.Default.History
                                    else -> Icons.Default.Settings
                                }, contentDescription = item)
                            },
                            label = { Text(item, fontSize = 11.sp) }
                        )
                    }
                }
            }
        ) { inset ->
            when (selected) {
                "Chat" -> ChatPage(messages, { messages = it }, prompt, { prompt = it }, foreground, muted, surface, inset)
                "History" -> HistoryPage(messages, { messages = emptyList() }, foreground, muted, surface, inset)
                "Settings" -> SettingsPage(dark, { dark = it }, foreground, muted, surface, inset)
                else -> HomePage(foreground, muted, surface, dark, inset, onChat = { selected = "Chat" }, onTool = {
                    prompt = when (it) {
                        "Write" -> "Help me write: "
                        "Study" -> "Teach me this topic step by step: "
                        "Translate" -> "Translate this into English: "
                        "Image insight" -> "I want to understand an image. Help me describe what to upload."
                        "Brainstorm" -> "Help me brainstorm ideas for: "
                        else -> ""
                    }
                    selected = "Chat"
                })
            }
        }
    }
}

@Composable
private fun HomePage(
    fg: Color, muted: Color, surface: Color, dark: Boolean, inset: PaddingValues,
    onChat: () -> Unit, onTool: (String) -> Unit
) {
    val tools = listOf(
        Triple("AI Chat", "Ask anything, explore ideas", Icons.Default.Forum),
        Triple("Write", "Create clear, polished content", Icons.Default.EditNote),
        Triple("Study", "Learn smarter, step by step", Icons.Default.School),
        Triple("Translate", "Move naturally between languages", Icons.Default.Translate),
        Triple("Image insight", "Understand images with AI", Icons.Default.ImageSearch),
        Triple("Brainstorm", "Turn rough thoughts into plans", Icons.Default.Lightbulb)
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(inset),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(17.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("NEXA AI", color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("Your ideas, amplified.", color = muted, fontSize = 12.sp)
                }
                Box(Modifier.size(44.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(Mint, Lavender))), Alignment.Center) {
                    Icon(Icons.Default.AutoAwesome, null, tint = Midnight)
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF203D50), Color(0xFF33265D), Color(0xFF171E32))))
                .padding(22.dp)) {
                Text("YOUR CREATIVE SPACE", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
                Spacer(Modifier.height(10.dp))
                Text("What can we\ncreate today?", color = Color.White, fontSize = 29.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(9.dp))
                Text("One intelligent space for your everyday ideas.", color = Color(0xFFD0D8E7), fontSize = 12.sp)
                Spacer(Modifier.height(18.dp))
                Button(onClick = onChat, shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Midnight)) {
                    Text("Start a conversation", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.Default.ArrowForward, null)
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Explore tools", color = fg, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text("6 tools", color = muted, fontSize = 11.sp)
            }
        }
        items(tools.chunked(2)) { rowTools ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                rowTools.forEach { tool ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(21.dp))
                        .background(surface).clickable { onTool(tool.first) }.padding(15.dp)) {
                        Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (dark) SurfaceRaised else Color(0xFFEAF3F5)), Alignment.Center) {
                            Icon(tool.third, null, tint = if (dark) Mint else Color(0xFF087F78))
                        }
                        Spacer(Modifier.height(13.dp))
                        Text(tool.first, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(tool.second, color = muted, fontSize = 11.sp, lineHeight = 15.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(19.dp)).background(surface).padding(15.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Shield, null, tint = Lavender)
                Spacer(Modifier.width(11.dp))
                Column {
                    Text("Your space, your control", color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text("AI provider connection is configured separately.", color = muted, fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun ChatPage(
    messages: List<Pair<String, Boolean>>, update: (List<Pair<String, Boolean>>) -> Unit,
    prompt: String, setPrompt: (String) -> Unit, fg: Color, muted: Color, surface: Color, inset: PaddingValues
) {
    Column(Modifier.fillMaxSize().padding(inset).padding(horizontal = 16.dp)) {
        Text("AI Conversation", color = fg, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 18.dp, bottom = 3.dp))
        Text("A calm space for your next big idea.", color = muted, fontSize = 12.sp)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp)) {
            if (messages.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top = 68.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(62.dp).clip(RoundedCornerShape(21.dp))
                        .background(Brush.linearGradient(listOf(Mint, Lavender))), Alignment.Center) {
                        Icon(Icons.Default.AutoAwesome, null, tint = Midnight, modifier = Modifier.size(29.dp))
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("Start with a thought.", color = fg, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text("Ask a question or tell Nexa what you need.", color = muted, fontSize = 11.sp)
                }
            }
            items(messages) { message ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.second) Arrangement.End else Arrangement.Start) {
                    Text(message.first, Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(19.dp))
                        .background(if (message.second) Color(0xFF254D57) else surface).padding(14.dp),
                        color = fg, fontSize = 13.sp, lineHeight = 19.sp)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 13.dp).clip(RoundedCornerShape(21.dp))
            .background(surface).padding(start = 14.dp, end = 5.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(value = prompt, onValueChange = setPrompt, modifier = Modifier.weight(1f),
                textStyle = androidx.compose.ui.text.TextStyle(color = fg, fontSize = 14.sp),
                decorationBox = { inner ->
                    if (prompt.isEmpty()) Text("Message Nexa...", color = muted, fontSize = 13.sp)
                    inner()
                })
            IconButton(onClick = {
                val question = prompt.trim()
                if (question.isNotEmpty()) {
                    update(messages + (question to true) +
                        ("Nexa preview: the interface is ready. Connect a secure AI backend to enable live answers." to false))
                    setPrompt("")
                }
            }) { Icon(Icons.Default.Send, null, tint = Mint) }
        }
    }
}

@Composable
private fun HistoryPage(messages: List<Pair<String, Boolean>>, clearHistory: () -> Unit, fg: Color, muted: Color, surface: Color, inset: PaddingValues) {
    Column(Modifier.fillMaxSize().padding(inset).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Recent activity", color = fg, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text("Saved on this device.", color = muted, fontSize = 12.sp)
            }
            if (messages.isNotEmpty()) {
                TextButton(onClick = clearHistory) { Text("Clear", color = Color(0xFFFF8A8A)) }
            }
        }
        Spacer(Modifier.height(18.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(surface).padding(18.dp)) {
            Icon(Icons.Default.History, null, tint = Lavender, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(9.dp))
            Text(if (messages.isEmpty()) "No conversations yet" else "${messages.count { it.second }} messages in this session",
                color = fg, fontWeight = FontWeight.SemiBold)
            Text("Your conversation is stored locally on this device.", color = muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun SettingsPage(dark: Boolean, setDark: (Boolean) -> Unit, fg: Color, muted: Color, surface: Color, inset: PaddingValues) {
    Column(Modifier.fillMaxSize().padding(inset).padding(20.dp)) {
        Text("Settings", color = fg, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("Make Nexa feel like yours.", color = muted, fontSize = 12.sp)
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(19.dp)).background(surface).padding(15.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.DarkMode, null, tint = Lavender)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Dark appearance", color = fg, fontWeight = FontWeight.SemiBold)
                Text("Switch between dark and light themes", color = muted, fontSize = 10.sp)
            }
            Switch(checked = dark, onCheckedChange = setDark)
        }
        Spacer(Modifier.height(14.dp))
        listOf("AI provider", "Language", "Privacy", "About Nexa AI").forEach { label ->
            Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = fg, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                Icon(Icons.Default.ChevronRight, null, tint = muted)
            }
            HorizontalDivider(color = muted.copy(alpha = .18f))
        }
        Spacer(Modifier.height(18.dp))
        Text("Version 1.0.0 • Preview build", color = muted, fontSize = 10.sp)
    }
}
