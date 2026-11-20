package ai.engiloop.app.ui.onboarding

import ai.engiloop.app.container
import ai.engiloop.app.device.AndroidDeviceProbe
import ai.engiloop.core.compat.CompatibilityEvaluator
import ai.engiloop.core.compat.CompatibilityReport
import ai.engiloop.core.compat.DeviceSnapshot
import ai.engiloop.core.compat.DeviceTier
import ai.engiloop.core.compat.Severity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun CompatibilityScreen(onReport: (CompatibilityReport) -> Unit, onContinue: () -> Unit) {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf<DeviceSnapshot?>(null) }
    var report by remember { mutableStateOf<CompatibilityReport?>(null) }

    LaunchedEffect(Unit) {
        val s = withContext(Dispatchers.IO) { AndroidDeviceProbe.snapshot(context, context.container.paths) }
        snapshot = s
        report = CompatibilityEvaluator.evaluate(s).also(onReport)
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 620.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Device compatibility", style = MaterialTheme.typography.headlineMedium)
            val s = snapshot
            val r = report
            if (s == null || r == null) {
                Text("Checking…")
                return@Column
            }
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Fact("Device", "${s.manufacturer} ${s.model}")
                    Fact("Android", "API ${s.sdkInt}")
                    Fact("CPU ABIs", s.supportedAbis.joinToString())
                    Fact("RAM", "%.1f GB total, %.1f GB free".format(s.totalRamBytes / GB, s.availableRamBytes / GB))
                    Fact("Free storage", "%.1f GB".format(s.freeStorageBytes / GB))
                    Fact("Memory page size", "${s.pageSizeBytes / 1024} KB")
                    Fact("Runtime launcher", if (s.prootLauncherPresent) "Present" else "Missing from this build")
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Fact("Tier", tierLabel(r.tier), bold = true)
                    Fact("Suggested mode", r.recommendedMode?.name?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "None")
                }
            }
            r.issues.forEach { issue ->
                Row(verticalAlignment = Alignment.Top) {
                    val (icon, tint) = when (issue.severity) {
                        Severity.BLOCKER -> Icons.Default.Block to MaterialTheme.colorScheme.error
                        Severity.WARNING -> Icons.Default.WarningAmber to MaterialTheme.colorScheme.tertiary
                        Severity.INFO -> Icons.Default.Info to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.size(10.dp))
                    Text(issue.message, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Text(
                "These tiers are targets. EngiLoop has not yet been verified on physical hardware, so even a " +
                    "supported tier may not run the engine until device testing is done.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = onContinue, enabled = r.canInstallRuntime) { Text("Continue to runtime setup") }
            if (!r.canInstallRuntime) {
                Text("Setup is blocked on this device for the reasons above.", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

private const val GB = 1024.0 * 1024 * 1024

private fun tierLabel(t: DeviceTier) = when (t) {
    DeviceTier.UNSUPPORTED -> "Not supported"
    DeviceTier.MINIMUM -> "Minimum"
    DeviceTier.RECOMMENDED -> "Recommended"
    DeviceTier.PREMIUM -> "Premium"
}

@Composable
private fun Fact(label: String, value: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
    }
}
