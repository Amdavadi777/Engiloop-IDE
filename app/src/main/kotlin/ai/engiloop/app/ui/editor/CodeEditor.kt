package ai.engiloop.app.ui.editor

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import org.json.JSONObject

/** Commands the surrounding UI can send to the editor. */
class EditorHandle {
    internal var web: WebView? = null
    fun run(command: String) = js("engiloop.run(${JSONObject.quote(command)})")
    fun save() = js("engiloop.save(true)")
    fun saveIfDirty() = js("engiloop.save(false)")
    internal fun js(code: String) { web?.evaluateJavascript(code, null) }
}

private const val EDITOR_URL = "https://appassets.androidplatform.net/assets/editor/index.html"

/**
 * CodeMirror 6 in a WebView (spec 9). Only the bundled editor page is ever loaded:
 * assets come through [WebViewAssetLoader], every other URL is refused, and file and
 * content access are off, so the JavaScript bridge is never reachable from the web.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CodeEditor(
    doc: EditorDoc,
    dark: Boolean,
    vm: EditorViewModel,
    handle: EditorHandle,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var ready by remember { mutableStateOf(false) }
    val latestVm by rememberUpdatedState(vm)
    val main = remember { Handler(Looper.getMainLooper()) }

    val web = remember {
        createWebView(context).also { w ->
            w.addJavascriptInterface(object {
                @JavascriptInterface fun onReady() { main.post { ready = true } }
                @JavascriptInterface fun onChange(path: String, dirty: Boolean) { main.post { latestVm.setDirty(path, dirty) } }
                @JavascriptInterface fun onCursor(line: Int, col: Int) { main.post { latestVm.setCursor(line, col) } }
                @JavascriptInterface fun onSave(path: String, text: String) {
                    main.post { latestVm.save(path, text) { saved -> handle.js("engiloop.markSaved(${JSONObject.quote(saved)})") } }
                }
            }, "EngiLoopHost")
            w.loadUrl(EDITOR_URL)
            handle.web = w
        }
    }

    // Autosave when the app goes to the background, so nothing is lost if Android kills it.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, web) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) handle.saveIfDirty() }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            handle.saveIfDirty()
            handle.web = null
            // Give a pending save a moment to reach Kotlin before the page goes away.
            main.postDelayed({ web.removeJavascriptInterface("EngiLoopHost"); web.destroy() }, 750)
        }
    }

    LaunchedEffect(ready, doc) {
        if (!ready) return@LaunchedEffect
        when (doc) {
            is EditorDoc.Text -> {
                val opts = JSONObject().put("path", doc.file.path).put("name", doc.file.name).put("dark", dark)
                web.evaluateJavascript("engiloop.open(${JSONObject.quote(doc.text)}, $opts)", null)
            }
            is EditorDoc.Diff -> {
                val opts = JSONObject().put("name", doc.name).put("dark", dark)
                web.evaluateJavascript("engiloop.diff(${JSONObject.quote(doc.original)}, ${JSONObject.quote(doc.modified)}, $opts)", null)
            }
            else -> Unit
        }
    }
    LaunchedEffect(ready, dark) { if (ready) web.evaluateJavascript("engiloop.setOption('dark', $dark)", null) }

    AndroidView(factory = { web }, modifier = modifier)
}

private fun createWebView(context: Context): WebView {
    val loader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .build()
    return WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
        }
        webViewClient = object : WebViewClientCompat() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url) ?: WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), null)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url != Uri.parse(EDITOR_URL)
        }
    }
}
