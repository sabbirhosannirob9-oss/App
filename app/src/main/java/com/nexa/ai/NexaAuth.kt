package com.nexa.ai

import android.content.Context
import android.net.Uri
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class NexaAuthResult(val success: Boolean, val message: String, val userId: String = "", val accessToken: String = "")

object NexaAuth {
    const val SUPABASE_URL = "https://msiahxrnavuzyshyhlsm.supabase.co"
    const val SUPABASE_KEY = "sb_publishable_90_6IgMgOOZ3XKjgduNyPA_r1L9Eydq"
    const val REDIRECT_URI = "nexa://auth-callback"
    private const val PREFS = "nexa_auth_session"
    private val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun accessToken(context: Context) = prefs(context).getString("access_token", "") ?: ""
    fun refreshToken(context: Context) = prefs(context).getString("refresh_token", "") ?: ""
    fun userId(context: Context) = prefs(context).getString("user_id", "") ?: ""
    fun email(context: Context) = prefs(context).getString("email", "") ?: ""
    fun isSignedIn(context: Context) = accessToken(context).isNotBlank() && userId(context).isNotBlank()

    private fun request(path: String, method: String, body: JSONObject? = null, token: String = ""): JSONObject {
        val builder = Request.Builder().url(SUPABASE_URL + path).addHeader("apikey", SUPABASE_KEY).addHeader("Accept", "application/json")
        if (token.isNotBlank()) builder.addHeader("Authorization", "Bearer " + token)
        val reqBody = body?.toString()?.toRequestBody(jsonType)
        when (method) {
            "POST" -> builder.post(reqBody ?: "{}".toRequestBody(jsonType))
            "PUT" -> builder.put(reqBody ?: "{}".toRequestBody(jsonType))
            "DELETE" -> builder.delete(reqBody)
            else -> builder.get()
        }
        client.newCall(builder.build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            val data = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
            if (!response.isSuccessful) {
                val message = data.optString("msg").ifBlank { data.optString("message") }
                    .ifBlank { data.optString("error_description") }.ifBlank { data.optString("error") }
                    .ifBlank { "Request failed (" + response.code + ")" }
                throw IOException(message)
            }
            return data
        }
    }

    private fun saveSession(context: Context, data: JSONObject): NexaAuthResult {
        val user = data.optJSONObject("user") ?: data.optJSONObject("data")?.optJSONObject("user")
        val id = user?.optString("id").orEmpty()
        val token = data.optString("access_token")
        val refresh = data.optString("refresh_token")
        if (id.isBlank() || token.isBlank()) return NexaAuthResult(false, "Check your email for confirmation, then sign in.", id)
        prefs(context).edit().putString("access_token", token).putString("refresh_token", refresh)
            .putString("user_id", id).putString("email", user?.optString("email").orEmpty()).apply()
        return NexaAuthResult(true, "Signed in", id, token)
    }

    fun signUp(context: Context, email: String, password: String): NexaAuthResult {
        val data = request("/auth/v1/signup", "POST", JSONObject().put("email", email.trim()).put("password", password))
        val result = saveSession(context, data)
        if (result.success) return result
        return NexaAuthResult(false, "Account created. Check your email to confirm, then sign in.")
    }

    fun signIn(context: Context, email: String, password: String) =
        saveSession(context, request("/auth/v1/token?grant_type=password", "POST",
            JSONObject().put("email", email.trim()).put("password", password)))

    fun refresh(context: Context): Boolean {
        val refresh = refreshToken(context)
        if (refresh.isBlank()) return false
        return runCatching { saveSession(context, request("/auth/v1/token?grant_type=refresh_token", "POST",
            JSONObject().put("refresh_token", refresh))).success }.getOrDefault(false)
    }

    fun resetPassword(email: String) {
        request("/auth/v1/recover", "POST", JSONObject().put("email", email.trim()))
    }

    fun acceptOAuthCallback(context: Context, callback: Uri): NexaAuthResult {
        val fragment = callback.fragment.orEmpty().split("&").mapNotNull {
            val p = it.split("=", limit = 2)
            if (p.size == 2) p[0] to Uri.decode(p[1]) else null
        }.toMap()
        val token = fragment["access_token"].orEmpty()
        val refresh = fragment["refresh_token"].orEmpty()
        if (token.isBlank()) return NexaAuthResult(false, fragment["error_description"] ?: "Google sign-in failed")
        val user = request("/auth/v1/user", "GET", token = token)
        val id = user.optString("id")
        if (id.isBlank()) return NexaAuthResult(false, "Could not verify Google account")
        prefs(context).edit().putString("access_token", token).putString("refresh_token", refresh)
            .putString("user_id", id).putString("email", user.optString("email")).apply()
        return NexaAuthResult(true, "Google sign-in successful", id, token)
    }

    fun googleAuthorizationUrl() = SUPABASE_URL + "/auth/v1/authorize?provider=google&redirect_to=" + Uri.encode(REDIRECT_URI)

    fun upsertProfile(context: Context, displayName: String, about: String) {
        val token = accessToken(context)
        val id = userId(context)
        if (token.isBlank() || id.isBlank()) return
        val row = org.json.JSONArray().put(JSONObject().put("id", id)
            .put("display_name", displayName.take(32)).put("about", about.take(100)))
        val request = Request.Builder().url(SUPABASE_URL + "/rest/v1/profiles?on_conflict=id")
            .addHeader("apikey", SUPABASE_KEY).addHeader("Authorization", "Bearer " + token)
            .addHeader("Content-Type", "application/json").addHeader("Prefer", "resolution=merge-duplicates,return=minimal")
            .post(row.toString().toRequestBody(jsonType)).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Profile sync failed (" + response.code + ")")
        }
    }

    fun signOut(context: Context) {
        val token = accessToken(context)
        if (token.isNotBlank()) runCatching { request("/auth/v1/logout", "POST", token = token) }
        prefs(context).edit().clear().apply()
    }

    fun deleteAccount(context: Context) {
        val token = accessToken(context)
        if (token.isBlank()) throw IOException("You are not signed in")
        val req = Request.Builder().url(SUPABASE_URL + "/functions/v1/delete-account")
            .addHeader("apikey", SUPABASE_KEY).addHeader("Authorization", "Bearer " + token)
            .post("{}".toRequestBody(jsonType)).build()
        client.newCall(req).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = runCatching { JSONObject(raw).optString("error") }.getOrDefault("")
                throw IOException(message.ifBlank { "Account deletion failed (" + response.code + "). Deploy delete-account function first." })
            }
        }
        prefs(context).edit().clear().apply()
        context.getSharedPreferences("nexa_local_profile", Context.MODE_PRIVATE).edit().clear().apply()
    }
}
