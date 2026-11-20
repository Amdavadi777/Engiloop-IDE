package ai.engiloop.app.account

import ai.engiloop.app.BuildConfig
import ai.engiloop.app.security.SecretStore
import ai.engiloop.core.billing.Entitlement
import ai.engiloop.core.billing.EntitlementPolicy
import ai.engiloop.core.billing.Tier
import ai.engiloop.core.billing.VerifyPurchaseRequest
import ai.engiloop.core.engine.OpenCodeApi
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface AccountState {
    /** This build has no backend settings, so accounts and subscriptions are off. */
    data object NotConfigured : AccountState
    data object SignedOut : AccountState
    data class SignedIn(val email: String) : AccountState
}

@Serializable
private data class Session(
    val access_token: String,
    val refresh_token: String,
    val expires_at: Long? = null,
    val expires_in: Long? = null,
    val user: SessionUser? = null,
)

@Serializable
private data class SessionUser(val id: String, val email: String? = null)

@Serializable
private data class CachedEntitlement(val entitlement: Entitlement, val verifiedAt: Long)

class BackendException(message: String, val code: Int = 0) : IOException(message)

/**
 * Accounts and entitlements (spec 20, 21), against the self-hosted EngiLoop backend
 * (backend/server). Sign-in is a 6-digit email code; tokens are kept in [SecretStore]. The
 * tier is decided by the backend after it verified the purchase with Google, never by the
 * app alone.
 */
class AccountRepository(context: Context, private val scope: CoroutineScope) {
    private val secrets = SecretStore(context)
    private val base = BuildConfig.BACKEND_URL.trimEnd('/')
    val configured = base.startsWith("https://")
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val json = OpenCodeApi.json
    private val jsonType = "application/json".toMediaType()
    private val refreshLock = Mutex()

    private val _state = MutableStateFlow<AccountState>(if (configured) AccountState.SignedOut else AccountState.NotConfigured)
    val state: StateFlow<AccountState> = _state.asStateFlow()
    private val _entitlement = MutableStateFlow<CachedEntitlementView?>(null)
    val entitlement: StateFlow<CachedEntitlementView?> = _entitlement.asStateFlow()
    private val _tier = MutableStateFlow(Tier.FREE)
    /** The plan the app applies right now. */
    val tier: StateFlow<Tier> = _tier.asStateFlow()

    data class CachedEntitlementView(val entitlement: Entitlement, val verifiedAt: Long)

    init {
        if (configured) scope.launch {
            session()?.let { s -> _state.value = AccountState.SignedIn(s.user?.email.orEmpty()) }
            loadCache()
            runCatching { refreshEntitlement() }
        }
    }

    // ---- sign-in -------------------------------------------------------------------------

    suspend fun sendCode(email: String) {
        requireConfigured()
        call("POST", "/v1/auth/code", """{"email":${JsonPrimitive(email.trim())}}""", auth = false)
    }

    suspend fun verifyCode(email: String, code: String) {
        requireConfigured()
        val body = """{"email":${JsonPrimitive(email.trim())},"code":${JsonPrimitive(code.trim())}}"""
        val s = json.decodeFromString(Session.serializer(), call("POST", "/v1/auth/verify", body, auth = false))
        store(s)
        _state.value = AccountState.SignedIn(s.user?.email ?: email.trim())
        runCatching { refreshEntitlement() }
    }

    suspend fun signOut() {
        session()?.let { s -> runCatching { raw("POST", "/v1/auth/logout", """{"refresh_token":${JsonPrimitive(s.refresh_token)}}""", null) } }
        clearLocal()
    }

    /** Deletes the account on the server (and everything tied to it), then signs out here. */
    suspend fun deleteAccount() {
        call("DELETE", "/v1/account", null)
        clearLocal()
    }

    private suspend fun clearLocal() {
        secrets.put(SESSION, null)
        secrets.put(ENTITLEMENT, null)
        _entitlement.value = null
        _tier.value = Tier.FREE
        _state.value = if (configured) AccountState.SignedOut else AccountState.NotConfigured
    }

    // ---- entitlements ----------------------------------------------------------------------

    suspend fun refreshEntitlement() {
        if (session() == null) return
        val e = json.decodeFromString(Entitlement.serializer(), call("GET", "/v1/entitlement", null))
        saveEntitlement(e)
    }

    /** Sends a Play purchase to the backend, which checks it with Google and returns the entitlement. */
    suspend fun verifyPurchase(productId: String, token: String, packageName: String): Entitlement {
        val body = json.encodeToString(VerifyPurchaseRequest.serializer(), VerifyPurchaseRequest(productId, token, packageName))
        val e = json.decodeFromString(Entitlement.serializer(), call("POST", "/v1/purchases/verify", body))
        saveEntitlement(e)
        return e
    }

    private suspend fun saveEntitlement(e: Entitlement) {
        val cached = CachedEntitlement(e, System.currentTimeMillis())
        secrets.put(ENTITLEMENT, json.encodeToString(CachedEntitlement.serializer(), cached))
        apply(cached)
    }

    private suspend fun loadCache() {
        val raw = secrets.get(ENTITLEMENT) ?: return
        runCatching { json.decodeFromString(CachedEntitlement.serializer(), raw) }.getOrNull()?.let(::apply)
    }

    private fun apply(c: CachedEntitlement) {
        _entitlement.value = CachedEntitlementView(c.entitlement, c.verifiedAt)
        _tier.value = EntitlementPolicy.effectiveTier(c.entitlement, c.verifiedAt, System.currentTimeMillis())
    }

    // ---- HTTP ------------------------------------------------------------------------------

    private suspend fun session(): Session? =
        secrets.get(SESSION)?.let { runCatching { json.decodeFromString(Session.serializer(), it) }.getOrNull() }

    private suspend fun store(s: Session) {
        val expiresAt = s.expires_at ?: (System.currentTimeMillis() / 1000 + (s.expires_in ?: 3600))
        secrets.put(SESSION, json.encodeToString(Session.serializer(), s.copy(expires_at = expiresAt)))
    }

    private suspend fun accessToken(): String = refreshLock.withLock {
        val s = session() ?: throw BackendException("Sign in first.", 401)
        val exp = s.expires_at ?: 0
        if (exp - 60 > System.currentTimeMillis() / 1000) return s.access_token
        val fresh = runCatching {
            json.decodeFromString(Session.serializer(),
                raw("POST", "/v1/auth/refresh", """{"refresh_token":${JsonPrimitive(s.refresh_token)}}""", null))
        }.getOrElse { e ->
            if (e is BackendException && e.code in 400..499) { clearLocal(); throw BackendException("Your sign-in expired. Sign in again.", 401) }
            throw e
        }
        store(fresh)
        fresh.access_token
    }

    private suspend fun call(method: String, path: String, body: String?, auth: Boolean = true): String =
        raw(method, path, body, if (auth) accessToken() else null)

    private suspend fun raw(method: String, path: String, body: String?, bearer: String?): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(base + path)
            .apply { if (bearer != null) header("Authorization", "Bearer $bearer") }
            .method(method, body?.toRequestBody(jsonType))
            .build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw BackendException(errorMessage(r.code, text), r.code)
            text
        }
    }

    private fun errorMessage(code: Int, body: String): String {
        val o = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        return when (val error = (o?.get("error") as? JsonPrimitive)?.contentOrNull) {
            "invalid_email" -> "That email address doesn't look right."
            "rate_limited" -> "Too many requests. Wait a minute and try again."
            "email_failed" -> "The server could not send the email. Try again later."
            "invalid_code" -> "That code is wrong."
            "code_expired" -> "That code has expired. Ask for a new one."
            "too_many_attempts" -> "Too many wrong codes. Ask for a new one."
            "token_owned_by_another_account" -> "This purchase is already linked to another EngiLoop account."
            "purchase_not_found" -> "Google did not find this purchase."
            "play_not_configured" -> "The server can't check purchases yet. Try again later."
            "unauthorized", "invalid_refresh_token" -> "Your sign-in expired. Sign in again."
            null -> "Server error $code"
            else -> "Server error: $error"
        }
    }

    private fun requireConfigured() { if (!configured) throw BackendException("Accounts are not set up in this build.") }

    private companion object {
        const val SESSION = "session"
        const val ENTITLEMENT = "entitlement"
    }
}
