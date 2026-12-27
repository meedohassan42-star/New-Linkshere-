package com.example.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.SiteHtmlBuilder
import com.example.model.AiPersona
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

private class SandboxedSiteAiBridge(
    private val webView: WebView,
    private val scope: CoroutineScope,
    private val onAskAi: suspend (String) -> Result<String>
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isBusy = AtomicBoolean(false)

    @JavascriptInterface
    fun askSiteAi(rawQuestion: String?) {
        val question = rawQuestion?.trim()?.take(400).orEmpty()
        if (question.isBlank()) {
            sendReply("Please type a question first.", isError = true)
            return
        }
        if (!isBusy.compareAndSet(false, true)) {
            sendReply("Still answering your previous question...", isError = false)
            return
        }
        scope.launch {
            try {
                val result = onAskAi(question)
                result.fold(
                    onSuccess = { reply -> sendReply(reply, isError = false) },
                    onFailure = { error ->
                        sendReply(
                            error.localizedMessage ?: "AI assistant is unavailable right now.",
                            isError = true
                        )
                    }
                )
            } finally {
                isBusy.set(false)
            }
        }
    }

    private fun sendReply(message: String, isError: Boolean) {
        val quoted = JSONObject.quote(message.take(2000))
        val script = "if (window.__siteForgeAiReply) { window.__siteForgeAiReply($quoted, $isError); }"
        mainHandler.post {
            webView.evaluateJavascript(script, null)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SiteWebPreview(
    siteTitle: String,
    rawHtml: String,
    aiEnabled: Boolean,
    aiPersona: AiPersona,
    aiGreeting: String,
    mobileViewport: Boolean,
    reloadKey: Int,
    onAskAi: suspend (String) -> Result<String>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestAskAi by rememberUpdatedState(onAskAi)

    val preparedHtml = remember(rawHtml, aiEnabled, aiPersona, aiGreeting) {
        SiteHtmlBuilder.prepareSiteHtml(
            rawHtml = rawHtml,
            aiEnabled = aiEnabled,
            persona = aiPersona,
            greeting = aiGreeting
        )
    }

    val webView = remember(context) {
        WebView(context).apply {
            setBackgroundColor(android.graphics.Color.WHITE)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                databaseEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val uri = request?.url ?: return true
                    val scheme = uri.scheme?.lowercase().orEmpty()
                    if (scheme == "https" || scheme == "http") {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri.toString())))
                        }
                    }
                    // Block javascript:, file:, content:, intent:, and custom redirects.
                    return true
                }
            }
        }
    }

    DisposableEffect(webView) {
        val bridge = SandboxedSiteAiBridge(
            webView = webView,
            scope = scope,
            onAskAi = { q -> latestAskAi(q) }
        )
        webView.addJavascriptInterface(bridge, "SiteForgeBridge")
        onDispose {
            webView.removeJavascriptInterface("SiteForgeBridge")
            webView.stopLoading()
            webView.destroy()
        }
    }

    val targetFrameModifier = if (mobileViewport) {
        val frameWidth by animateDpAsState(targetValue = 390.dp, label = "viewport_width")
        Modifier
            .width(frameWidth)
            .fillMaxHeight()
            .padding(vertical = 8.dp)
            .clip(RoundedCornerShape(24.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(24.dp))
    } else {
        Modifier
            .fillMaxSize()
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineSubtle, RoundedCornerShape(14.dp))
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF060912)),
        contentAlignment = Alignment.Center
    ) {
        Box(modifier = targetFrameModifier) {
            AndroidView(
                factory = { webView },
                update = { view ->
                    val signature = "$reloadKey|${preparedHtml.hashCode()}|$siteTitle"
                    if (view.tag != signature) {
                        view.tag = signature
                        view.loadDataWithBaseURL(
                            "https://siteforge.local/",
                            preparedHtml,
                            "text/html",
                            "UTF-8",
                            null
                        )
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

private val androidx.compose.material3.ColorScheme.outlineSubtle: Color
    get() = outlineVariant
