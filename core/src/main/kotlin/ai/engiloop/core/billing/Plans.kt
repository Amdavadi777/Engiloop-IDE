package ai.engiloop.core.billing

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** EngiLoop plans (spec 20). Plans unlock app features only; AI usage is billed by the user's own provider. */
enum class Tier { FREE, PRO, ULTRA }

/**
 * App limits per plan. All coding features (agent, editor, terminal, git, model hub) are
 * in every plan; plans differ in how many of some things can exist at once.
 * [UNLIMITED] means no cap.
 */
data class Limits(
    val projects: Int,
    val mcpServers: Int,
    val terminals: Int,
    val plugins: Boolean,
) {
    companion object {
        const val UNLIMITED = Int.MAX_VALUE
        fun of(tier: Tier): Limits = when (tier) {
            Tier.FREE -> Limits(projects = 3, mcpServers = 2, terminals = 2, plugins = false)
            Tier.PRO -> Limits(projects = 20, mcpServers = 10, terminals = 6, plugins = true)
            Tier.ULTRA -> Limits(projects = UNLIMITED, mcpServers = UNLIMITED, terminals = UNLIMITED, plugins = true)
        }
    }
}

/** What a limit check tells the UI. */
sealed interface Allowance {
    data object Allowed : Allowance
    data class NeedsUpgrade(val what: String, val limit: Int, val next: Tier) : Allowance
}

object Gate {
    fun count(what: String, current: Int, tier: Tier, pick: (Limits) -> Int): Allowance {
        val limit = pick(Limits.of(tier))
        if (current < limit) return Allowance.Allowed
        val next = Tier.entries.firstOrNull { it > tier && pick(Limits.of(it)) > current } ?: return Allowance.NeedsUpgrade(what, limit, tier)
        return Allowance.NeedsUpgrade(what, limit, next)
    }

    fun plugins(tier: Tier): Allowance =
        if (Limits.of(tier).plugins) Allowance.Allowed else Allowance.NeedsUpgrade("plugins", 0, Tier.PRO)
}

/** Play Console product ids. One subscription per paid plan, each with monthly and yearly base plans. */
object Products {
    const val PRO = "engiloop_pro"
    const val ULTRA = "engiloop_ultra"
    const val MONTHLY = "monthly"
    const val YEARLY = "yearly"
    val all = listOf(PRO, ULTRA)
    fun tierOf(productId: String): Tier? = when (productId) { PRO -> Tier.PRO; ULTRA -> Tier.ULTRA; else -> null }
}

/** Entitlement as returned by the EngiLoop backend after it verified the purchase with Google. */
@Serializable
data class Entitlement(
    val tier: Tier = Tier.FREE,
    /** Epoch millis when access ends (or should be re-checked). Null for FREE. */
    @SerialName("expires_at") val expiresAt: Long? = null,
    /** Google's subscription state, e.g. SUBSCRIPTION_STATE_ACTIVE, ..._IN_GRACE_PERIOD, ..._ON_HOLD. */
    val state: String? = null,
    @SerialName("auto_renewing") val autoRenewing: Boolean = false,
    @SerialName("product_id") val productId: String? = null,
)

@Serializable
data class VerifyPurchaseRequest(
    @SerialName("product_id") val productId: String,
    @SerialName("purchase_token") val purchaseToken: String,
    @SerialName("package_name") val packageName: String,
)

object EntitlementPolicy {
    /**
     * Offline grace: a cached paid entitlement keeps working for this long past the last
     * time the server confirmed it, so a phone without signal does not lose features.
     */
    const val OFFLINE_GRACE_MS = 3L * 24 * 60 * 60 * 1000

    private val ACTIVE_STATES = setOf("SUBSCRIPTION_STATE_ACTIVE", "SUBSCRIPTION_STATE_IN_GRACE_PERIOD", "SUBSCRIPTION_STATE_CANCELED")

    /** The tier the app should apply now, given the cached entitlement and when it was last verified. */
    fun effectiveTier(e: Entitlement?, verifiedAt: Long?, now: Long): Tier {
        if (e == null || e.tier == Tier.FREE) return Tier.FREE
        if (e.state != null && e.state !in ACTIVE_STATES) return Tier.FREE // on hold, paused, expired, revoked
        val expires = e.expiresAt ?: return Tier.FREE
        if (now > expires) return Tier.FREE
        if (verifiedAt == null || now - verifiedAt > OFFLINE_GRACE_MS) return Tier.FREE
        return e.tier
    }
}
