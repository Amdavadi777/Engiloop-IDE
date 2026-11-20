package ai.engiloop.app.billing

import ai.engiloop.core.billing.Allowance
import ai.engiloop.core.billing.Gate
import ai.engiloop.core.billing.Limits
import ai.engiloop.core.billing.Tier

/** Thrown when an action needs a higher plan; the message says which and where to get it. */
class UpgradeRequired(message: String) : IllegalStateException(message)

/** Plan limits applied to actions (spec 20). */
object PlanGate {
    private fun name(t: Tier) = t.name.lowercase().replaceFirstChar { it.uppercase() }

    private fun check(a: Allowance, tier: Tier) {
        if (a is Allowance.NeedsUpgrade) {
            val limit = if (a.limit == 0) "does not include ${a.what}" else "allows up to ${a.limit} ${a.what}"
            throw UpgradeRequired("The ${name(tier)} plan $limit. ${name(a.next)} raises this; see More > Account and plan.")
        }
    }

    fun projects(current: Int, tier: Tier) = check(Gate.count("projects", current, tier) { it.projects }, tier)
    fun mcpServers(current: Int, tier: Tier) = check(Gate.count("MCP servers", current, tier) { it.mcpServers }, tier)
    fun terminals(current: Int, tier: Tier) = check(Gate.count("open terminals", current, tier) { it.terminals }, tier)
    fun plugins(tier: Tier) = check(Gate.plugins(tier), tier)
    fun limits(tier: Tier) = Limits.of(tier)
}
