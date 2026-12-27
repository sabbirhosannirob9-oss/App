package com.nexa.ai

import android.content.Context
import android.net.Uri
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

data class PublicProfile(val id: String, val name: String, val about: String, val avatarUrl: String, val gender: String, val age: Int, val genderVerified: Boolean = false, val locationVerified: Boolean = false, val countryCode: String = "", val countryName: String = "")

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
        return NexaAuthResult(true, "Account created. Check your email to confirm, then sign in.")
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

    fun uploadAvatar(context: Context, jpegBytes: ByteArray): String {
        val token = accessToken(context)
        val id = userId(context)
        if (token.isBlank() || id.isBlank()) throw IOException("Sign in before uploading an avatar")
        val path = "$id/avatar.jpg"
        val req = Request.Builder().url("$SUPABASE_URL/storage/v1/object/nexa-avatars/$path")
            .addHeader("apikey", SUPABASE_KEY).addHeader("Authorization", "Bearer $token")
            .addHeader("Content-Type", "image/jpeg").addHeader("x-upsert", "true")
            .put(jpegBytes.toRequestBody("image/jpeg".toMediaType())).build()
        client.newCall(req).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Avatar upload failed (" + response.code + ")")
        }
        return "$SUPABASE_URL/storage/v1/object/public/nexa-avatars/$path"
    }

    fun upsertProfile(context: Context, displayName: String, about: String, gender: String, age: Int, avatarUrl: String, discoverable: Boolean = true, countryCode: String = "", countryName: String = "") {
        val token = accessToken(context)
        val id = userId(context)
        if (token.isBlank() || id.isBlank()) throw IOException("Sign in again before saving your profile")
        val row = org.json.JSONArray().put(JSONObject().put("id", id)
            .put("display_name", displayName.take(32)).put("about", about.take(100))
            .put("gender", gender).put("age", age).put("avatar_url", avatarUrl)
             .put("is_discoverable", discoverable).put("country_code", countryCode.uppercase()).put("country_name", countryName))
        val req = Request.Builder().url(SUPABASE_URL + "/rest/v1/profiles?on_conflict=id")
            .addHeader("apikey", SUPABASE_KEY).addHeader("Authorization", "Bearer " + token)
            .addHeader("Content-Type", "application/json").addHeader("Prefer", "resolution=merge-duplicates,return=minimal")
            .post(row.toString().toRequestBody(jsonType)).build()
        client.newCall(req).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Profile sync failed (" + response.code + ")")
        }
    }

    fun discoverProfiles(context: Context, ids: List<String>): List<PublicProfile> {
        val token = accessToken(context)
        if (token.isBlank() || ids.isEmpty()) return emptyList()
        val safeIds = ids.filter { it.matches(Regex("[0-9a-fA-F-]{36}")) }.distinct()
        if (safeIds.isEmpty()) return emptyList()
        val query = "id=in.(" + safeIds.joinToString(",") + ")&is_discoverable=eq.true&age=gte.18&select=id,display_name,about,avatar_url,gender,age,gender_verified,location_verified,country_code,country_name"
        val req = Request.Builder().url("$SUPABASE_URL/rest/v1/profiles?$query")
            .addHeader("apikey", SUPABASE_KEY).addHeader("Authorization", "Bearer $token").get().build()
        client.newCall(req).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("Could not load Discover profiles (" + response.code + ")")
            val rows = JSONArray(raw)
            return (0 until rows.length()).mapNotNull { i ->
                val row = rows.optJSONObject(i) ?: return@mapNotNull null
                PublicProfile(row.optString("id"), row.optString("display_name"), row.optString("about"),
                    row.optString("avatar_url"), row.optString("gender"), row.optInt("age"), row.optBoolean("gender_verified"), row.optBoolean("location_verified"), row.optString("country_code"), row.optString("country_name"))
            }
        }
    }



    fun translateIncoming(context: Context, text: String, targetLanguage: String, signalingUrl: String): String? {
        if (text.isBlank() || targetLanguage.isBlank() || text.length > 3000) return null
        val base = signalingUrl.trim().removeSuffix("/signal")
            .replaceFirst("wss://", "https://").replaceFirst("ws://", "http://")
        if (!base.startsWith("https://")) return null
        val body = JSONObject().put("text", text).put("target", targetLanguage).toString().toRequestBody(jsonType)
        val req = Request.Builder().url("$base/translate")
            .addHeader("Authorization", "Bearer " + accessToken(context))
            .addHeader("Content-Type", "application/json").post(body).build()
        return runCatching {
            client.newCall(req).execute().use { response ->
                if (!response.isSuccessful) return null
                JSONObject(response.body?.string().orEmpty()).optString("translatedText").takeIf { it.isNotBlank() && it != text }
            }
        }.getOrNull()
    }

    fun uploadVerificationEvidence(context: Context, imageBytes: ByteArray, type: String): String {
        val token = accessToken(context)
        val id = userId(context)
        if (token.isBlank() || id.isBlank()) throw IOException("Sign in before verification")
        if (type != "gender" || imageBytes.isEmpty() || imageBytes.size > 5 * 1024 * 1024)
            throw IOException("Invalid verification evidence")
        val path = "$id/$type-" + System.currentTimeMillis() + ".jpg"
        val req = Request.Builder().url("$SUPABASE_URL/storage/v1/object/nexa-verification/$path")
            .addHeader("apikey", SUPABASE_KEY).addHeader("Authorization", "Bearer $token")
            .addHeader("Content-Type", "image/jpeg").put(imageBytes.toRequestBody("image/jpeg".toMediaType())).build()
        client.newCall(req).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Private verification upload failed (" + response.code + ")")
        }
        return path
    }

    fun submitVerificationRequest(context: Context, type: String, evidencePath: String = "", evidence: JSONObject = JSONObject()) {
        val token = accessToken(context)
        val id = userId(context)
        if (token.isBlank() || id.isBlank()) throw IOException("Sign in before verification")
        if (type != "gender" && type != "location") throw IOException("Invalid verification type")
        val row = JSONArray().put(JSONObject()
            .put("user_id", id).put("verification_type", type)
            .put("status", "pending").put("evidence_path", evidencePath)
            .put("evidence", evidence))
        val req = Request.Builder().url("$SUPABASE_URL/rest/v1/profile_verification_requests")
            .addHeader("apikey", SUPABASE_KEY).addHeader("Authorization", "Bearer $token")
            .addHeader("Content-Type", "application/json").addHeader("Prefer", "return=minimal")
            .post(row.toString().toRequestBody(jsonType)).build()
        client.newCall(req).execute().use { response ->
            if (!response.isSuccessful) {
                val detail = response.body?.string().orEmpty()
                if (response.code == 409) throw IOException("A verification request is already pending")
                throw IOException("Verification request failed (" + response.code + "): " + detail.take(180))
            }
        }
    }

    fun saveAutomaticLocationVerification(context: Context, countryCode: String, countryName: String) {
        val token = accessToken(context)
        val id = userId(context)
        if (token.isBlank() || id.isBlank()) throw IOException("Sign in before location verification")
        val body = JSONObject().put("country_code", countryCode.uppercase(Locale.ROOT))
            .put("country_name", countryName).put("location_verified", true)
        val req = Request.Builder().url("$SUPABASE_URL/rest/v1/profiles?id=eq.$id")
            .addHeader("apikey", SUPABASE_KEY).addHeader("Authorization", "Bearer $token")
            .addHeader("Content-Type", "application/json").addHeader("Prefer", "return=minimal")
            .patch(body.toString().toRequestBody(jsonType)).build()
        client.newCall(req).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Could not save GPS verification (" + response.code + "): " + response.body?.string().orEmpty().take(160))
        }
    }

    fun verificationStatuses(context: Context): Map<String, String> {
        val token = accessToken(context)
        val id = userId(context)
        if (token.isBlank() || id.isBlank()) return emptyMap()
        val req = Request.Builder().url("$SUPABASE_URL/rest/v1/profile_verification_requests?select=verification_type,status,created_at&order=created_at.desc&limit=20")
            .addHeader("apikey", SUPABASE_KEY).addHeader("Authorization", "Bearer $token").get().build()
        client.newCall(req).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Could not load verification status (" + response.code + ")")
            val rows = JSONArray(response.body?.string().orEmpty())
            val latest = linkedMapOf<String, String>()
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val type = row.optString("verification_type")
                if (type.isNotBlank() && !latest.containsKey(type)) latest[type] = row.optString("status", "pending")
            }
            val profileReq = Request.Builder().url("$SUPABASE_URL/rest/v1/profiles?id=eq.$id&select=location_verified")
                .addHeader("apikey", SUPABASE_KEY).addHeader("Authorization", "Bearer $token").get().build()
            client.newCall(profileReq).execute().use { profileResponse ->
                if (profileResponse.isSuccessful) {
                    val profileRows = JSONArray(profileResponse.body?.string().orEmpty())
                    if (profileRows.length() > 0 && profileRows.optJSONObject(0)?.optBoolean("location_verified") == true) {
                        latest["location"] = "approved"
                    }
                }
            }
            return latest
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
