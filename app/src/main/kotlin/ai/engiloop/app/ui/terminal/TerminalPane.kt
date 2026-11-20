package ai.engiloop.app.ui.terminal

import ai.engiloop.app.ui.projects.ProjectsViewModel
import ai.engiloop.core.engine.EngineLaunchSpec
import ai.engiloop.core.runtime.EngineState
import ai.engiloop.core.terminal.TerminalKey
import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import org.json.JSONObject

private const val TERMINAL_URL = "https://appassets.androidplatform.net/assets/terminal/index.html"

/** Terminal tabs with a phone key row (Esc, Tab, Ctrl, Alt, arrows…). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalPane(modifier: Modifier = Modifier, vm: TerminalViewModel = viewModel(), projects: ProjectsViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val engine by vm.engineState.collectAsState()
    val project by projects.current.collectAsState()
    val dir = project?.let(projects::guestPathOf) ?: EngineLaunchSpec.GUEST_WORKSPACE
    val title = project?.name ?: "workspace"

    Column(modifier.fillMaxSize()) {
        if (engine !is EngineState.Running) {
            Text("The terminal runs inside the engine's Linux environment. Start the engine from the Agent panel first.",
                Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state.sessions.isNotEmpty()) {
                PrimaryScrollableTabRow(selectedTabIndex = state.active, edgePadding = 0.dp, modifier = Modifier.weight(1f)) {
                    state.sessions.forEachIndexed { i, s ->
                        Tab(selected = i == state.active, onClick = { vm.select(i) }, text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(s.title, maxLines = 1)
                                IconButton(onClick = { vm.close(s) }, modifier = Modifier.size(24.dp)) { Icon(Icons.Outlined.Close, "Close terminal", Modifier.size(14.dp)) }
                            }
                        })
                    }
                }
            } else Box(Modifier.weight(1f))
            IconButton(onClick = { vm.open(dir, title) }) { Icon(Icons.Outlined.Add, "New terminal") }
        }
        state.error?.let { e ->
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(e, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = vm::dismissError) { Text("OK") }
            }
        }
        val session = state.sessions.getOrNull(state.active)
        if (session == null) {
            TextButton(onClick = { vm.open(dir, title) }, modifier = Modifier.padding(12.dp)) { Text("Open a terminal in $title") }
            return@Column
        }
        val status by session.status.collectAsState()
        if (status == TermStatus.RECONNECTING) Text("Reconnecting…", Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelSmall)
        val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
        val handle = remember(session) { TermHandle() }
        Box(Modifier.weight(1f).fillMaxWidth()) { TerminalView(session, dark, handle) }
        KeyRow(handle, session)
    }
}

class TermHandle {
    internal var web: WebView? = null
    var ctrl by mutableStateOf(false)
    var alt by mutableStateOf(false)
    fun modifier(name: String) {
        web?.evaluateJavascript("engiloopTerm.modifier(${JSONObject.quote(name)})", null)
        if (name == "ctrl") ctrl = !ctrl else alt = !alt
    }
    fun focus() = web?.evaluateJavascript("engiloopTerm.focus()", null)
}

@Composable
private fun KeyRow(handle: TermHandle, session: TerminalSession) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TerminalKey.entries.forEach { k ->
            when (k) {
                TerminalKey.CTRL -> FilterChip(handle.ctrl, { handle.modifier("ctrl") }, label = { Text(k.label) })
                TerminalKey.ALT -> FilterChip(handle.alt, { handle.modifier("alt") }, label = { Text(k.label) })
                else -> TextButton(onClick = { session.send(k.bytes!!); handle.ctrl = false; handle.alt = false; handle.focus() }) { Text(k.label) }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun TerminalView(session: TerminalSession, dark: Boolean, handle: TermHandle) {
    val context = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }
    val web = remember(session) {
        createTerminalWebView(context).also { w ->
            w.addJavascriptInterface(object {
                @JavascriptInterface fun onInput(data: String) {
                    session.send(data)
                    main.post { handle.ctrl = false; handle.alt = false }
                }
                @JavascriptInterface fun onResize(cols: Int, rows: Int) { session.resize(cols, rows) }
                @JavascriptInterface fun onReady() {
                    main.post {
                        w.evaluateJavascript("engiloopTerm.setDark($dark)", null)
                        session.onReset = { w.evaluateJavascript("engiloopTerm.reset()", null) }
                        session.sink = { text -> if (text.isNotEmpty()) w.evaluateJavascript("engiloopTerm.write(${JSONObject.quote(text)})", null) }
                        w.evaluateJavascript("engiloopTerm.focus()", null)
                    }
                }
            }, "EngiLoopTerm")
            w.loadUrl(TERMINAL_URL)
            handle.web = w
        }
    }
    DisposableEffect(web) {
        onDispose {
            session.sink = null
            session.onReset = null
            handle.web = null
            web.removeJavascriptInterface("EngiLoopTerm")
            web.destroy()
        }
    }
    AndroidView(factory = { web }, modifier = Modifier.fillMaxSize())
}

/** Same lockdown as the editor: only bundled assets, no file or content access, no navigation. */
private fun createTerminalWebView(context: Context): WebView {
    val loader = WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context)).build()
    return WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            setGeolocationEnabled(false)
        }
        webViewClient = object : WebViewClientCompat() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url) ?: WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), null)
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.url != Uri.parse(TERMINAL_URL)
        }
    }
}
