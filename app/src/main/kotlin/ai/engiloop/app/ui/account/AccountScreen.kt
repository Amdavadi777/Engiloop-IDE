package ai.engiloop.app.ui.account

import ai.engiloop.app.account.AccountState
import ai.engiloop.app.billing.BillingStatus
import ai.engiloop.app.billing.PlanOffer
import ai.engiloop.app.container
import ai.engiloop.core.billing.Limits
import ai.engiloop.core.billing.Tier
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Account and plan (spec 20). */
@Composable
fun AccountScreen(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val account = context.container.account
    val billing = context.container.billing
    val state by account.state.collectAsState()
    val tier by account.tier.collectAsState()
    val entitlement by account.entitlement.collectAsState()
    val billingStatus by billing.status.collectAsState()
    val offers by billing.offers.collectAsState()
    val billingMessage by billing.message.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun act(block: suspend () -> Unit) {
        busy = true; error = null
        scope.launch { runCatching { block() }.onFailure { error = it.message }; busy = false }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                Text("Account and plan", style = MaterialTheme.typography.headlineSmall)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            billingMessage?.let { m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    TextButton(onClick = billing::clearMessage) { Text("OK") }
                }
            }

            when (val s = state) {
                AccountState.NotConfigured -> {
                    Text("Accounts and subscriptions are not set up in this build, so EngiLoop runs on the Free plan.",
                        style = MaterialTheme.typography.bodyMedium)
                    PlanTable(tier)
                    return@Column
                }
                AccountState.SignedOut -> SignIn(busy, onSend = { email -> act { account.sendCode(email) } }, onVerify = { email, code -> act { account.verifyCode(email, code); billing.restore() } })
                is AccountState.SignedIn -> {
                    Text("Signed in as ${s.email}", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { act { billing.restore(); account.refreshEntitlement() } }, enabled = !busy) { Text("Restore purchases") }
                        TextButton(onClick = { act { account.signOut() } }, enabled = !busy) { Text("Sign out") }
                    }
                }
            }

            Text("Current plan: ${tier.label}", style = MaterialTheme.typography.titleMedium)
            entitlement?.entitlement?.takeIf { it.tier != Tier.FREE }?.let { e ->
                val until = e.expiresAt?.let { DateFormat.getDateInstance().format(Date(it)) }
                Text((if (e.autoRenewing) "Renews" else "Ends") + (until?.let { " on $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { open(context, billing.manageUrl(e.productId)) }) { Text("Manage in Google Play") }
            }
            PlanTable(tier)
            Text("Plans unlock EngiLoop app features. AI model usage is not included: you use your own provider keys or free models, and any usage costs are billed by that provider.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            when (val b = billingStatus) {
                BillingStatus.Connecting -> Text("Connecting to Google Play…", style = MaterialTheme.typography.bodySmall)
                is BillingStatus.Unavailable -> Text(b.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                BillingStatus.NotConfigured -> Unit
                BillingStatus.Ready -> offers.groupBy { it.tier }.forEach { (t, list) -> OfferCard(t, list, current = tier, signedIn = state is AccountState.SignedIn, context) }
            }

            if (state is AccountState.SignedIn) {
                TextButton(onClick = { confirmDelete = true }) { Text("Delete account", color = MaterialTheme.colorScheme.error) }
            }
        }
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete your EngiLoop account?") },
        text = {
            Text("This removes your account and plan record from EngiLoop's server. Projects on this phone are not touched. " +
                "Deleting the account does not cancel a Google Play subscription: cancel it in Google Play first, or it keeps renewing.")
        },
        confirmButton = { TextButton(onClick = { confirmDelete = false; act { account.deleteAccount() } }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

private val Tier.label get() = name.lowercase().replaceFirstChar { it.uppercase() }

@Composable
private fun PlanTable(current: Tier) {
    fun n(v: Int) = if (v == Limits.UNLIMITED) "No limit" else v.toString()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row { Text("", Modifier.weight(1.4f)); Tier.entries.forEach { Text(it.label + if (it == current) " ✓" else "", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge) } }
            listOf<Pair<String, (Limits) -> String>>(
                "Projects" to { n(it.projects) },
                "MCP servers" to { n(it.mcpServers) },
                "Open terminals" to { n(it.terminals) },
                "Plugins" to { if (it.plugins) "Yes" else "No" },
            ).forEach { (label, f) ->
                Row { Text(label, Modifier.weight(1.4f), style = MaterialTheme.typography.bodySmall); Tier.entries.forEach { Text(f(Limits.of(it)), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall) } }
            }
            Text("Agent, editor, terminal, git and the model hub are in every plan.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun OfferCard(tier: Tier, offers: List<PlanOffer>, current: Tier, signedIn: Boolean, context: Context) {
    val billing = context.container.billing
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tier.label, style = MaterialTheme.typography.titleMedium)
            offers.forEach { o ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${o.price} ${periodLabel(o.period)}", Modifier.weight(1f))
                    Button(onClick = { context.findActivity()?.let { billing.buy(it, o) } }, enabled = signedIn && tier != current) {
                        Text(if (tier == current) "Current" else "Choose")
                    }
                }
            }
            if (!signedIn) Text("Sign in above to subscribe.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun periodLabel(iso: String) = when (iso) { "P1M" -> "per month"; "P1Y" -> "per year"; "P1W" -> "per week"; "P3M" -> "every 3 months"; "P6M" -> "every 6 months"; else -> iso }

@Composable
private fun SignIn(busy: Boolean, onSend: (String) -> Unit, onVerify: (String, String) -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var sent by rememberSaveable { mutableStateOf(false) }
    Text("Sign in to subscribe and keep your plan across devices. We email you a 6-digit code; there is no password.",
        style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(email, { email = it; sent = false }, label = { Text("Email") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
    if (!sent) {
        Button(onClick = { onSend(email); sent = true }, enabled = !busy && email.contains('@')) { Text("Email me a code") }
    } else {
        OutlinedTextField(code, { if (it.length <= 10) code = it.filter(Char::isDigit) }, label = { Text("Code") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onVerify(email, code) }, enabled = !busy && code.length >= 6) { Text("Sign in") }
            TextButton(onClick = { onSend(email) }, enabled = !busy) { Text("Send again") }
        }
    }
}

private fun open(context: Context, url: String) {
    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: ActivityNotFoundException) {}
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
