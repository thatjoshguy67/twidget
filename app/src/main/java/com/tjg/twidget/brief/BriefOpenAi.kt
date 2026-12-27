package com.tjg.twidget.brief

import android.content.Context
import android.util.Base64
import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.core.ReportOperation
import com.tjg.twidget.data.SecureCredentialStore
import org.json.JSONArray
import org.json.JSONObject

/** Both connection methods use the public Responses API. Credentials never go through the bridge. */
internal object BriefOpenAi {
    const val KEY = "openai_api_key"
    const val ACCOUNTS = "chatgpt_accounts"
    private val refreshLock = Any()
    private data class Bearer(val token: String, val client: String? = null, val subject: String? = null)

    fun prefs(context: Context) = context.getSharedPreferences("brief_openai", Context.MODE_PRIVATE)
    fun method(context: Context) = prefs(context).getString("method", "gemini") ?: "gemini"
    private fun editRoute(context: Context) = prefs(context).let {
        it.edit().putLong("provider_revision", it.getLong("provider_revision", 0L) + 1L)
    }

    @Synchronized fun select(context: Context, method: String) {
        if (method != this.method(context)) editRoute(context).putString("method", method).apply()
    }

    @Synchronized fun saveKey(context: Context, method: String, key: String, select: Boolean = true, original: String? = null) {
        val name = when (method) {
            "gemini" -> SecureCredentialStore.GEMINI_API_KEY
            "key" -> KEY
            else -> error("Invalid API key provider")
        }
        // A transient read failure can leave a populated field looking empty. Do
        // not erase a recovered key or overwrite a change made in another editor.
        val previous = SecureCredentialStore.readForUpdate(context, name)
        if (original != null) check(previous == original) { "Credential changed while editing" }
        if (previous == key.trim()) {
            if (select) this.select(context, method)
            return
        }
        SecureCredentialStore.write(context, mapOf(name to key))
        editRoute(context).apply { if (select) putString("method", method) }.apply()
    }
    private fun refreshToken(account: JSONObject?): String? =
        account?.nonNullString("refresh_token")?.takeIf { it.isNotBlank() && it != "null" }

    internal fun hasSession(account: JSONObject?): Boolean = refreshToken(account) != null
    fun signedIn(context: Context): Boolean = hasSession(active(context))
    private fun accounts(context: Context, forUpdate: Boolean): JSONArray {
        val raw = if (forUpdate) SecureCredentialStore.readForUpdate(context, ACCOUNTS)
            else SecureCredentialStore.read(context, ACCOUNTS)
        return if (raw.isBlank()) JSONArray() else JSONArray(raw)
    }

    fun active(context: Context): JSONObject? = runCatching { active(context, false) }.getOrNull()

    private fun active(context: Context, forUpdate: Boolean): JSONObject? {
        val id = prefs(context).getString("account", null) ?: return null
        val all = accounts(context, forUpdate)
        return (0 until all.length()).map { all.getJSONObject(it) }.firstOrNull { it.optString("client_id") == id }
    }
    @Synchronized fun save(context: Context, account: JSONObject, activate: Boolean = false) {
        val all = accounts(context, forUpdate = true)
        val updated = JSONArray()
        var replaced = false
        for (i in 0 until all.length()) {
            val old = all.getJSONObject(i)
            if (old.getString("client_id") == account.getString("client_id")) {
                if (hasSession(old)) check(old.getString("subject") == account.getString("subject"))
                updated.put(account); replaced = true
            } else updated.put(old)
        }
        if (!replaced) updated.put(account)
        SecureCredentialStore.write(context, mapOf(ACCOUNTS to updated.toString()))
        if (activate) editRoute(context).putString("account", account.getString("client_id"))
            .putString("method", "chatgpt").remove("last_sign_in_error").apply()
    }

    // The caller holds the account lock while reading and removing the selected session.
    private fun removeActive(context: Context, account: JSONObject?) {
        val settings = prefs(context)
        val id = settings.getString("account", null)
        if (account != null) {
            val all = accounts(context, forUpdate = true)
            val remaining = JSONArray()
            for (i in 0 until all.length()) {
                val entry = all.getJSONObject(i)
                if (entry.optString("client_id") != id) remaining.put(entry)
            }
            SecureCredentialStore.write(context, mapOf(ACCOUNTS to remaining.toString()))
        }
        editRoute(context).remove("account").apply()
    }

    fun signOut(context: Context): Boolean {
        val account = synchronized(this) {
            active(context, forUpdate = true).also { removeActive(context, it) }
        } ?: return true
        val refreshToken = refreshToken(account) ?: return true
        var revoked = false
        try {
            val discovery = JSONObject(HttpTransport.requireSuccess(HttpTransport.get(ReportOperation.OPENAI_AUTH, "https://auth.openai.com/.well-known/openid-configuration"), "OpenAI discovery"))
            val endpoint = discovery.getString("revocation_endpoint")
            check(endpoint.startsWith("https://auth.openai.com/"))
            repeat(2) { attempt ->
                if (!revoked) {
                    val response = HttpTransport.post(ReportOperation.OPENAI_AUTH, endpoint, form(mapOf("token" to refreshToken, "token_type_hint" to "refresh_token", "client_id" to account.getString("client_id"))), mapOf("Content-Type" to "application/x-www-form-urlencoded"))
                    revoked = response.code == 200
                    if (!revoked && response.code >= 500 && attempt == 0) Thread.sleep(500)
                }
            }
        } catch (_: Exception) { /* Clear locally even if remote revocation is unavailable. */ }
        return revoked
    }
    fun form(values: Map<String, String>) = values.entries.joinToString("&") {
        java.net.URLEncoder.encode(it.key, "UTF-8") + "=" + java.net.URLEncoder.encode(it.value, "UTF-8")
    }
    fun token(values: Map<String, String>, beforeSend: () -> Unit = {}): JSONObject = BriefOAuthNetwork.resolveAndRequest {
        beforeSend()
        val response = HttpTransport.post(ReportOperation.OPENAI_AUTH, "https://auth.openai.com/api/accounts/oauth/token", form(values),
            mapOf("Content-Type" to "application/x-www-form-urlencoded"))
        if (values["grant_type"] == "refresh_token" && rejectedRefresh(response)) {
            throw BriefReviewException(BriefReviewFailure.AUTHENTICATION)
        }
        JSONObject(HttpTransport.requireSuccess(response, "OpenAI authentication"))
    }

    internal fun rejectedRefresh(response: HttpTransport.Response): Boolean = response.code == 401 ||
        (response.code == 400 && runCatching {
            JSONObject(response.body).let { root ->
                (root.optJSONObject("error")?.nonNullString("code") ?: root.nonNullString("error")) == "invalid_grant"
            }
        }.getOrDefault(false))

    private fun bearer(context: Context, method: String = method(context), rejected: Bearer? = null, route: BriefProviderConfig? = null): Bearer {
        if (method == "key") return Bearer(SecureCredentialStore.read(context, KEY))
        if (method != "chatgpt") throw BriefReviewException(BriefReviewFailure.MISSING_KEY)
        // Serialize refresh-token rotation without blocking account saves or local sign-out.
        return synchronized(refreshLock) {
            val account = synchronized(this) {
                if (method(context) != method) throw BriefReviewException(BriefReviewFailure.AUTHENTICATION)
                active(context)
            } ?: throw BriefReviewException(BriefReviewFailure.MISSING_KEY)
            val refresh = refreshToken(account) ?: throw BriefReviewException(BriefReviewFailure.MISSING_KEY)
            val client = account.getString("client_id")
            val subject = account.getString("subject")
            if (rejected != null && (rejected.client != client || rejected.subject != subject)) {
                throw BriefReviewException(BriefReviewFailure.AUTHENTICATION)
            }
            val access = account.nonNullString("access_token")?.takeIf { it.isNotBlank() && it != "null" }
            if (access != null && access != rejected?.token && account.optLong("expires_at") >= System.currentTimeMillis() + 60_000) {
                return@synchronized Bearer(access, client, subject)
            }
            fun stillActive() = active(context)?.toString() == account.toString()
            val fresh = try {
                token(mapOf("grant_type" to "refresh_token", "client_id" to client,
                    "refresh_token" to refresh, "resource" to "https://api.openai.com/v1")) { route?.requireCloud(context) }
            } catch (error: BriefReviewException) {
                if (error.reason == BriefReviewFailure.AUTHENTICATION) synchronized(this) {
                    if (stillActive() && route?.isCurrent(context) != false) removeActive(context, account)
                }
                throw error
            }
            val newAccess = fresh.nonNullString("access_token")?.takeIf { it.isNotBlank() }
                ?: throw BriefReviewException(BriefReviewFailure.INVALID_RESPONSE)
            val scope = fresh.nonNullString("scope")
            if (scope != null) check("chatgpt.tokens.use.direct" in scope.split(' '))
            synchronized(this) {
                if (!stillActive()) throw BriefReviewException(BriefReviewFailure.AUTHENTICATION)
                val updated = JSONObject(account.toString()).put("access_token", newAccess)
                    .put("expires_at", System.currentTimeMillis() + fresh.getLong("expires_in") * 1000)
                refreshToken(fresh)?.let { updated.put("refresh_token", it) }
                scope?.let { updated.put("scope", it) }
                save(context, updated)
            }
            if (method(context) != method) throw BriefReviewException(BriefReviewFailure.AUTHENTICATION)
            Bearer(newAccess, client, subject)
        }
    }
    fun models(context: Context): List<Pair<String, String>> {
        val root = JSONObject(HttpTransport.requireSuccess(HttpTransport.get(ReportOperation.OPENAI_MODELS, "https://api.openai.com/v1/models",
            mapOf("Authorization" to "Bearer ${bearer(context).token}")), "OpenAI"))
        val items = root.optJSONArray("models") ?: root.getJSONArray("data")
        return (0 until items.length()).map { items.getJSONObject(it) }.filter {
            !it.has("visibility") || it.optString("visibility") == "list"
        }.map {
            val slug = it.nonNullString("slug").orEmpty().ifBlank { it.getString("id") }
            val name = it.nonNullString("display_name").orEmpty().ifBlank { it.optString("id") }
            slug to name
        }
    }
    fun modelKey(context: Context, review: Boolean): String = BriefModelPolicy.modelKey(
        method(context), prefs(context).getString("account", "").orEmpty(), review)
    fun selectedModel(context: Context, review: Boolean): String =
        if (com.tjg.twidget.data.TwidgetStore.debugMenuUnlocked(context))
            prefs(context).getString(modelKey(context, review), null) ?: BriefModelPolicy.openAiModel(review)
        else BriefModelPolicy.openAiModel(review)
    fun request(context: Context, route: BriefProviderConfig, prompt: String, instructions: String, images: List<BriefCoachImage> = emptyList()): String {
        check(route.method == "key" || route.method == "chatgpt")
        val review = route.review
        route.requireCloud(context)
        val content = JSONArray().put(JSONObject().put("type", "input_text").put("text", prompt))
        images.forEach { item ->
            content.put(JSONObject().put("type", "input_text").put("text", "Attachment ${item.id}"))
            val bytes = java.io.ByteArrayOutputStream().use { output ->
                check(item.bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, output)); output.toByteArray()
            }
            content.put(JSONObject().put("type", "input_image").put("image_url", "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)))
        }
        val model = route.model
        val body = JSONObject().put("model", model).put("instructions", instructions)
            .put("input", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            .put("store", false).put("stream", true)
        if (model.startsWith("gpt-6") || model.startsWith("gpt-5")) {
            body.put("reasoning", JSONObject().put("effort", BriefModelPolicy.reasoning(review)))
                .put("text", JSONObject().put("verbosity", "low"))
        }
        val method = route.method
        val payload = body.toString()
        fun post(bearer: Bearer): HttpTransport.Response {
            route.requireCloud(context)
            if (bearer.token.isBlank()) throw BriefReviewException(BriefReviewFailure.MISSING_KEY)
            return HttpTransport.post(ReportOperation.OPENAI_GENERATE, "https://api.openai.com/v1/responses", payload,
                mapOf("Content-Type" to "application/json", "Authorization" to "Bearer ${bearer.token}"), readTimeoutMs = 75_000)
        }
        val access = bearer(context, method, route = route)
        val first = post(access)
        val response = if (first.code == 401 && method == "chatgpt" && method(context) == method)
            post(bearer(context, method, rejected = access, route = route)) else first
        route.requireCloud(context)
        return parseStream(HttpTransport.requireSuccess(response, "OpenAI"))
    }

    internal fun parseStream(raw: String): String {
        val text = StringBuilder()
        val finalText = StringBuilder()
        var completed = false
        for (event in raw.replace("\r\n", "\n").split("\n\n")) {
            val data = event.lineSequence().filter { it.startsWith("data:") }.joinToString("\n") { it.removePrefix("data:").trimStart() }
            if (data.isBlank() || data == "[DONE]") continue
            val value = JSONObject(data)
            val type = value.optString("type")
            when (type) {
                "response.output_text.delta" -> text.append(value.nonNullString("delta").orEmpty())
                "response.output_text.done" -> finalText.append(value.nonNullString("text").orEmpty())
                "response.completed" -> completed = true
                "response.failed", "response.incomplete", "error" -> {
                    val response = value.optJSONObject("response")
                    val code = (response?.optJSONObject("error")?.nonNullString("code")?.takeIf { it.isNotBlank() }
                        ?: value.optJSONObject("error")?.nonNullString("code")?.takeIf { it.isNotBlank() }
                        ?: value.nonNullString("code")).orEmpty()
                    val details = response?.optJSONObject("incomplete_details") ?: value.optJSONObject("incomplete_details")
                    val reason = details?.nonNullString("reason") ?: value.nonNullString("reason")
                    throw BriefReviewException(when {
                        type == "response.incomplete" && reason == "content_filter" -> BriefReviewFailure.BLOCKED
                        code.contains("usage_unavailable") -> BriefReviewFailure.SERVICE
                        code.contains("usage_limit") || code.contains("rate_limit") || code == "insufficient_quota" -> BriefReviewFailure.QUOTA
                        code.contains("invalid_user") || code.contains("authentication") -> BriefReviewFailure.AUTHENTICATION
                        type == "response.incomplete" -> BriefReviewFailure.OUTPUT_LIMIT
                        else -> BriefReviewFailure.SERVICE
                    })
                }
            }
        }
        val result = text.toString().ifBlank { finalText.toString() }
        if (!completed || result.isBlank()) throw BriefReviewException(BriefReviewFailure.INVALID_RESPONSE)
        return result
    }
}
