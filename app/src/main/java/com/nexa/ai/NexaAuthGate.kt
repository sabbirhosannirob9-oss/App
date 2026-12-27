package com.nexa.ai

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
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.concurrent.Executors

@Composable
fun NexaAuthGate(content: @Composable (onSignedOut: () -> Unit) -> Unit) {
    val context = LocalContext.current
    var signedIn by remember { mutableStateOf(NexaAuth.isSignedIn(context)) }
    var welcome by remember { mutableStateOf(!NexaAuth.isSignedIn(context)) }
    var email by remember { mutableStateOf(NexaAuth.email(context)) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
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
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF09051B), Color(0xFF10052A), Color(0xFF050713))))) {
        if (welcome) {
            Column(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 30.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(142.dp).background(Brush.linearGradient(listOf(Color(0xFFB000FF), Color(0xFF4B16FF), Color(0xFF172DFF))), RoundedCornerShape(42.dp)), Alignment.Center) {
                    Text("N", color = Color.White, fontSize = 92.sp, fontWeight = FontWeight.Black)
                }
                Spacer(Modifier.height(34.dp))
                Text("Nexa Connect", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Text("Meet - Chat - Connect", color = Color(0xFFD7C7FF), fontSize = 15.sp)
                Spacer(Modifier.height(52.dp))
                Button(onClick = { creating = true; welcome = false; message = "" }, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7515F5))) { Text("Get Started", color = Color.White, fontWeight = FontWeight.Bold) }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { creating = false; welcome = false; message = "" }, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp)) { Text("Login", color = Color.White, fontWeight = FontWeight.SemiBold) }
                Spacer(Modifier.height(38.dp))
                Text("New People. New Stories.", color = Color(0xFFB9A9D8), fontSize = 12.sp)
            }
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 25.dp, vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(48.dp).background(Brush.linearGradient(listOf(Color(0xFFB45CFF), Color(0xFF742BFF))), RoundedCornerShape(15.dp)), Alignment.Center) {
                Text("N", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
            }
            Spacer(Modifier.height(22.dp))
            Text("Nexa Connect", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
            Text(if (forgot) "Reset your password" else if (creating) "Create your account" else "Welcome back", color = Color(0xFFAAB7C9), fontSize = 14.sp)
            Spacer(Modifier.height(28.dp))
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF121C2B)), shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(20.dp)) {
                    OutlinedTextField(
                        value = email, onValueChange = { email = it.trim().take(120) },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Email address") },
                        singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                            focusedLabelColor = Color(0xFFB98AFF), unfocusedLabelColor = Color(0xFFB8C2D2),
                            focusedBorderColor = Color(0xFF9B5CFF), unfocusedBorderColor = Color(0xFF526078),
                            cursorColor = Color(0xFFB98AFF), focusedContainerColor = Color(0xFF0C1422),
                            unfocusedContainerColor = Color(0xFF0C1422)
                        ))
                    if (!forgot) {
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = password, onValueChange = { password = it.take(72) },
                            modifier = Modifier.fillMaxWidth(), label = { Text("Password") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White),
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (passwordVisible) "Hide password" else "Show password",
                                        tint = Color(0xFFB8C2D2)
                                    )
                                }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                                focusedLabelColor = Color(0xFFB98AFF), unfocusedLabelColor = Color(0xFFB8C2D2),
                                focusedBorderColor = Color(0xFF9B5CFF), unfocusedBorderColor = Color(0xFF526078),
                                cursorColor = Color(0xFFB98AFF), focusedContainerColor = Color(0xFF0C1422),
                                unfocusedContainerColor = Color(0xFF0C1422)
                            ))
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
            Text("Private chats - Voice messages - Auto-delete after 12 hours", color = Color(0xFF718198), fontSize = 11.sp)
            TextButton(onClick = { welcome = true; forgot = false; creating = false; message = "" }) { Text("Back to welcome screen", color = Color(0xFFB9A9D8)) }
        }
    }
}
