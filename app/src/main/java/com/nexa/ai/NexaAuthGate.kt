package com.nexa.ai

import android.content.Context
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Login
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.concurrent.Executors

@Composable
fun NexaAuthGate(content: @Composable (onSignedOut: () -> Unit) -> Unit) {
    val context = LocalContext.current
    var signedIn by remember { mutableStateOf(NexaAuth.isSignedIn(context)) }
    var email by remember { mutableStateOf(NexaAuth.email(context)) }
    var password by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var forgot by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var success by remember { mutableStateOf(false) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val handler = remember { Handler(Looper.getMainLooper()) }

    LaunchedEffect(Unit) {
        if (!signedIn && NexaAuth.refreshToken(context).isNotBlank()) {
            executor.execute { val restored = NexaAuth.refresh(context); handler.post { signedIn = restored } }
        }
    }
    LaunchedEffect(MainActivity.pendingAuthCallback) {
        val callback = MainActivity.pendingAuthCallback
        if (callback != null) {
            MainActivity.pendingAuthCallback = null
            executor.execute {
                val result = runCatching { NexaAuth.acceptOAuthCallback(context, callback) }
                    .getOrElse { NexaAuthResult(false, it.message ?: "Google sign-in failed") }
                handler.post { message = result.message; signedIn = result.success; success = result.success }
            }
        }
    }
    DisposableEffect(Unit) { onDispose { executor.shutdown() } }
    if (signedIn) {
        content {
            NexaAuth.signOut(context)
            context.getSharedPreferences("nexa_local_profile", Context.MODE_PRIVATE).edit().clear().apply()
            signedIn = false
        }
        return
    }

    val bg = Color(0xFF080D17)
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF17243A), bg, Color(0xFF060910))))) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 25.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(76.dp).background(Brush.linearGradient(listOf(Color(0xFFB45CFF), Color(0xFF742BFF))), RoundedCornerShape(24.dp)), Alignment.Center) {
                Text("N", color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Black)
            }
            Spacer(Modifier.height(22.dp))
            Text("Nexa Connect", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
            Text(if (forgot) "Reset your password" else if (creating) "Create your account" else "Welcome back", color = Color(0xFFAAB7C9), fontSize = 14.sp)
            Spacer(Modifier.height(28.dp))
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF121C2B)), shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(20.dp)) {
                    OutlinedTextField(value = email, onValueChange = { email = it.trim().take(120) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Email address") }, singleLine = true)
                    if (!forgot) {
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(value = password, onValueChange = { password = it.take(72) }, modifier = Modifier.fillMaxWidth(),
                            label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    }
                    Spacer(Modifier.height(18.dp))
                    Button(onClick = {
                        if (email.isBlank() || (!forgot && password.length < 6)) {
                            message = if (email.isBlank()) "Enter your email address" else "Password must be at least 6 characters"
                            success = false
                        } else {
                            busy = true; message = ""
                            executor.execute {
                                val result = runCatching {
                                    when {
                                        forgot -> { NexaAuth.resetPassword(email); NexaAuthResult(true, "Password reset link sent. Check your email.") }
                                        creating -> NexaAuth.signUp(context, email, password)
                                        else -> NexaAuth.signIn(context, email, password)
                                    }
                                }.getOrElse { NexaAuthResult(false, it.message ?: "Something went wrong") }
                                handler.post {
                                    busy = false; message = result.message; success = result.success
                                    if (result.success && result.userId.isNotBlank()) signedIn = true
                                }
                            }
                        }
                    }, modifier = Modifier.fillMaxWidth().height(50.dp), enabled = !busy, shape = RoundedCornerShape(15.dp)) {
                        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                        else {
                            Icon(if (forgot) Icons.Default.MarkEmailRead else if (creating) Icons.Default.PersonAdd else Icons.Default.Login, null)
                            Spacer(Modifier.width(8.dp)); Text(if (forgot) "Send reset link" else if (creating) "Create account" else "Sign in")
                        }
                    }
                    if (!forgot) {
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(NexaAuth.googleAuthorizationUrl())))
                        }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(15.dp)) {
                            Text("Continue with Google", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (message.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text(message, color = if (success) Color(0xFF5BD6A0) else Color(0xFFFF9A9A), fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(14.dp))
                    TextButton(onClick = { forgot = !forgot; creating = false; message = "" }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (forgot) "Back to sign in" else "Forgot password?")
                    }
                    if (!forgot) TextButton(onClick = { creating = !creating; message = "" }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (creating) "Already have an account? Sign in" else "New here? Create account")
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("Your chats and calls are not stored on Nexa servers.", color = Color(0xFF718198), fontSize = 11.sp)
        }
    }
}
