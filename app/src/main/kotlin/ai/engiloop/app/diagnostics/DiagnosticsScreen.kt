package ai.engiloop.app.diagnostics

import ai.engiloop.app.container
import ai.engiloop.app.ui.theme.CodeTextStyle
import ai.engiloop.core.diagnostics.CheckResult
import ai.engiloop.core.diagnostics.CheckStatus
import ai.engiloop.core.diagnostics.DiagnosticReport
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Runs the phase 3 device checks and shares the report as Markdown. */
@Composable
fun DiagnosticsScreen(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val diagnostics = remember { DeviceDiagnostics(context, context.container) }
    val results = remember { mutableStateListOf<CheckResult>() }
    var report by remember { mutableStateOf<DiagnosticReport?>(null) }
    var running by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Device diagnostics", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Runs real checks on this device: the launcher, the Ubuntu userland, git, ripgrep, the OpenCode binary and " +
                    "the engine API. Share the report so this device can be added to the compatibility list.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(enabled = !running, onClick = {
                    results.clear(); report = null; running = true
                    scope.launch {
                        report = diagnostics.run { results += it }
                        running = false
                    }
                }) { Text(if (running) "Running…" else "Run checks") }
                OutlinedButton(enabled = report != null, onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "EngiLoop device test report")
                        .putExtra(Intent.EXTRA_TEXT, ai.engiloop.core.security.Redactor.redact(report!!.toMarkdown()))
                    context.startActivity(Intent.createChooser(send, "Share report"))
                }) { Text("Share report") }
                OutlinedButton(onClick = onClose) { Text("Close") }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(results) { r ->
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(r.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                r.status.name + (r.durationMs?.let { " · $it ms" } ?: ""),
                                color = when (r.status) {
                                    CheckStatus.PASS -> MaterialTheme.colorScheme.primary
                                    CheckStatus.FAIL -> MaterialTheme.colorScheme.error
                                    CheckStatus.SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        if (r.detail.isNotBlank()) Text(r.detail, style = CodeTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
