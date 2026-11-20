package ai.engiloop.app.billing

import ai.engiloop.app.account.AccountRepository
import ai.engiloop.app.account.AccountState
import ai.engiloop.core.billing.Products
import ai.engiloop.core.billing.Tier
import android.app.Activity
import android.content.Context
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** A purchasable plan option with the price Google returned for this user's country. */
data class PlanOffer(
    val tier: Tier,
    val productId: String,
    val basePlanId: String,
    val price: String,
    val period: String,
    val offerToken: String,
    val details: ProductDetails,
)

sealed interface BillingStatus {
    data object NotConfigured : BillingStatus
    data object Connecting : BillingStatus
    data object Ready : BillingStatus
    data class Unavailable(val message: String) : BillingStatus
}

/**
 * Google Play Billing (spec 20). Prices and plans come from Play; purchases are sent to the
 * EngiLoop backend, which verifies them with Google and acknowledges them. The app never
 * grants a plan from a purchase it has not had verified.
 */
class BillingRepository(private val context: Context, private val account: AccountRepository, private val scope: CoroutineScope) {
    private val _status = MutableStateFlow<BillingStatus>(if (account.configured) BillingStatus.Connecting else BillingStatus.NotConfigured)
    val status: StateFlow<BillingStatus> = _status.asStateFlow()
    private val _offers = MutableStateFlow<List<PlanOffer>>(emptyList())
    val offers: StateFlow<List<PlanOffer>> = _offers.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val listener = PurchasesUpdatedListener { result, purchases ->
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> purchases.orEmpty().forEach { handle(it) }
            BillingClient.BillingResponseCode.USER_CANCELED -> Unit
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> scope.launch { restore() }
            else -> _message.value = "Purchase failed: ${result.debugMessage.ifBlank { "code ${result.responseCode}" }}"
        }
    }

    private val client: BillingClient = BillingClient.newBuilder(context)
        .setListener(listener)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    fun start() {
        if (!account.configured || client.isReady) return
        _status.value = BillingStatus.Connecting
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    _status.value = BillingStatus.Ready
                    scope.launch { loadOffers(); restore() }
                } else {
                    _status.value = BillingStatus.Unavailable("Google Play Billing is not available on this device (${result.debugMessage.ifBlank { "code ${result.responseCode}" }}).")
                }
            }
            override fun onBillingServiceDisconnected() { /* auto reconnection is enabled */ }
        })
    }

    private suspend fun loadOffers() {
        val params = QueryProductDetailsParams.newBuilder().setProductList(
            Products.all.map { QueryProductDetailsParams.Product.newBuilder().setProductId(it).setProductType(BillingClient.ProductType.SUBS).build() },
        ).build()
        val list = suspendCancellableCoroutine { cont ->
            client.queryProductDetailsAsync(params) { result, details ->
                cont.resume(if (result.responseCode == BillingClient.BillingResponseCode.OK) details.productDetailsList else emptyList())
            }
        }
        _offers.value = list.flatMap { d ->
            val tier = Products.tierOf(d.productId) ?: return@flatMap emptyList()
            d.subscriptionOfferDetails.orEmpty()
                .filter { it.offerId == null } // base plans only; promotional offers need their own UI and terms
                .mapNotNull { o ->
                    val phase = o.pricingPhases.pricingPhaseList.lastOrNull() ?: return@mapNotNull null
                    PlanOffer(tier, d.productId, o.basePlanId, phase.formattedPrice, phase.billingPeriod, o.offerToken, d)
                }
        }.sortedWith(compareBy({ it.tier }, { it.period != "P1M" }))
        if (list.isEmpty()) _message.value = "No plans are available from Google Play yet."
    }

    fun buy(activity: Activity, offer: PlanOffer) {
        if (account.state.value !is AccountState.SignedIn) { _message.value = "Sign in first, so your plan is tied to your account."; return }
        val params = BillingFlowParams.newBuilder().setProductDetailsParamsList(
            listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(offer.details).setOfferToken(offer.offerToken).build()),
        ).build()
        val r = client.launchBillingFlow(activity, params)
        if (r.responseCode != BillingClient.BillingResponseCode.OK) _message.value = "Could not open Google Play: ${r.debugMessage}"
    }

    /** Re-sends owned subscriptions to the backend, e.g. after reinstalling or signing in. */
    suspend fun restore() {
        if (!client.isReady || account.state.value !is AccountState.SignedIn) return
        val purchases = suspendCancellableCoroutine { cont ->
            client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()) { _, list -> cont.resume(list) }
        }
        purchases.forEach { handle(it) }
        if (purchases.isEmpty()) runCatching { account.refreshEntitlement() }
    }

    private fun handle(p: Purchase) {
        if (p.purchaseState != Purchase.PurchaseState.PURCHASED) {
            if (p.purchaseState == Purchase.PurchaseState.PENDING) _message.value = "Your payment is pending. The plan starts when Google confirms it."
            return
        }
        val productId = p.products.firstOrNull { Products.tierOf(it) != null } ?: return
        scope.launch {
            runCatching { account.verifyPurchase(productId, p.purchaseToken, context.packageName) }
                .onSuccess { e -> _message.value = if (e.tier == Tier.FREE) "Google reports this subscription is not active." else "${e.tier.name.lowercase().replaceFirstChar { it.uppercase() }} is active." }
                .onFailure { e -> _message.value = "Could not verify the purchase: ${e.message}. It will be retried." }
        }
    }

    fun clearMessage() { _message.value = null }

    /** Google Play's own subscription management page for this app. */
    fun manageUrl(productId: String?): String =
        "https://play.google.com/store/account/subscriptions?package=${context.packageName}" + (productId?.let { "&sku=$it" } ?: "")
}
