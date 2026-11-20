package ai.engiloop.app.ui.about

import ai.engiloop.app.BuildConfig
import ai.engiloop.app.container
import ai.engiloop.app.ui.theme.CodeTextStyle
import ai.engiloop.core.runtime.EngineState
import android.content.ActivityNotFoundException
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Version, privacy policy and open-source notices (required for GPL/LGPL components). */
@Composable
fun AboutScreen(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val c = context.container
    val engine by c.engine.state.collectAsState()
    val notices = remember { runCatching { context.assets.open("third_party_notices.txt").bufferedReader().use { it.readText() } }.getOrDefault("") }
    val privacyUrl = context.getString(ai.engiloop.app.R.string.privacy_policy_url)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                Text("About EngiLoop AI", style = MaterialTheme.typography.headlineSmall)
            }
            Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            Text("Engine: " + ((engine as? EngineState.Running)?.let { "OpenCode ${it.version}" } ?: "not running"))
            val versions = remember { listOf("rootfs" to "Ubuntu", "opencode" to "Engine package").map { (id, label) -> "$label: ${c.installer.installedVersion(id) ?: "not installed"}" } }
            versions.forEach { Text(it) }
            if (privacyUrl.startsWith("https://")) TextButton(onClick = {
                try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(privacyUrl))) } catch (_: ActivityNotFoundException) {}
            }) { Text("Privacy policy") }
            Text("Open-source notices", style = MaterialTheme.typography.titleMedium)
            Text(notices, style = CodeTextStyle)
        }
    }
}
