package com.boomai.ipoedge.ui.allotment

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.boomai.ipoedge.ui.components.SoftDivider

/**
 * Full-screen registrar page. The IPO and PAN are pre-filled by [CaptchaSession.prefillJs] when the page finishes
 * loading; the user only types the captcha themselves (the app never solves or reads captchas).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CaptchaSheet(session: CaptchaSession, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.systemBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(session.title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        Text(
                            "Your details are filled in. Just type the captcha and submit.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close") }
                }
                SoftDivider()
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    // Inject now, and again shortly after for pages that build their form late (SPA / ASP.NET postbacks).
                                    val web = view ?: return
                                    web.evaluateJavascript(session.prefillJs, null)
                                    web.postDelayed({ web.evaluateJavascript(session.prefillJs, null) }, 1500)
                                }
                            }
                            loadUrl(session.url)
                        }
                    },
                    onRelease = { web ->
                        // The page held a PAN: drop cookies / storage / form data when the sheet closes.
                        web.stopLoading()
                        web.clearFormData()
                        web.clearHistory()
                        CookieManager.getInstance().removeAllCookies(null)
                        WebStorage.getInstance().deleteAllData()
                        web.destroy()
                    },
                )
            }
        }
    }
}
