package ai.engiloop.core

import ai.engiloop.core.billing.Allowance
import ai.engiloop.core.billing.Entitlement
import ai.engiloop.core.billing.EntitlementPolicy
import ai.engiloop.core.billing.Gate
import ai.engiloop.core.billing.Products
import ai.engiloop.core.billing.Tier
import ai.engiloop.core.engine.OpenCodeApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class PlansTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000L

    @Test fun `limits gate counts and name the next plan`() {
        assertEquals(Allowance.Allowed, Gate.count("projects", 2, Tier.FREE) { it.projects })
        val up = assertIs<Allowance.NeedsUpgrade>(Gate.count("projects", 3, Tier.FREE) { it.projects })
        assertEquals(Tier.PRO, up.next)
        assertEquals(Tier.ULTRA, assertIs<Allowance.NeedsUpgrade>(Gate.count("projects", 20, Tier.PRO) { it.projects }).next)
        assertEquals(Allowance.Allowed, Gate.count("projects", 10_000, Tier.ULTRA) { it.projects })
        assertIs<Allowance.NeedsUpgrade>(Gate.plugins(Tier.FREE))
        assertEquals(Allowance.Allowed, Gate.plugins(Tier.PRO))
    }

    @Test fun `effective tier respects state expiry and offline grace`() {
        val pro = Entitlement(Tier.PRO, expiresAt = now + 10 * day, state = "SUBSCRIPTION_STATE_ACTIVE", productId = Products.PRO)
        assertEquals(Tier.PRO, EntitlementPolicy.effectiveTier(pro, verifiedAt = now - day, now = now))
        assertEquals(Tier.FREE, EntitlementPolicy.effectiveTier(pro, verifiedAt = now - 4 * day, now = now), "stale cache")
        assertEquals(Tier.FREE, EntitlementPolicy.effectiveTier(pro.copy(expiresAt = now - 1), now - 1, now), "expired")
        assertEquals(Tier.FREE, EntitlementPolicy.effectiveTier(pro.copy(state = "SUBSCRIPTION_STATE_ON_HOLD"), now, now))
        assertEquals(Tier.PRO, EntitlementPolicy.effectiveTier(pro.copy(state = "SUBSCRIPTION_STATE_CANCELED"), now, now), "canceled keeps access until expiry")
        assertEquals(Tier.FREE, EntitlementPolicy.effectiveTier(null, null, now))
    }

    @Test fun `decodes backend entitlement`() {
        val e = OpenCodeApi.json.decodeFromString(Entitlement.serializer(),
            """{"tier":"ULTRA","expires_at":1800000000000,"state":"SUBSCRIPTION_STATE_ACTIVE","auto_renewing":true,"product_id":"engiloop_ultra","extra":1}""")
        assertEquals(Tier.ULTRA, e.tier)
        assertEquals(Tier.ULTRA, Products.tierOf(e.productId!!))
    }
}
