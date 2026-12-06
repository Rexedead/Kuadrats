package com.example.squadratskaroo

import android.annotation.SuppressLint
import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.util.Log
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Opens the Squadrats login page and captures the Bearer token the web app sends
 * to its API. The WebView keeps cookies/storage, so re-opening it after the token
 * expires usually re-captures a fresh token without typing the password again.
 */
class LoginActivity : Activity() {
    private lateinit var web: WebView
    private val captured = AtomicBoolean(false)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        web = WebView(this)
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(web, true)
        }
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.addJavascriptInterface(Bridge(), "SquadratsBridge")

        val documentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (documentStart) {
            WebViewCompat.addDocumentStartJavaScript(
                web, HOOK_JS, setOf("https://squadrats.com", "https://*.squadrats.com")
            )
        }

        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                // Fallback for old WebView: may miss requests fired very early.
                if (!documentStart) view.evaluateJavascript(HOOK_JS, null)
            }

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                request.requestHeaders.entries
                    .firstOrNull { it.key.equals("Authorization", ignoreCase = true) }
                    ?.let { onAuthHeader(it.value, request.url.toString()) }
                return null
            }
        }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(TextView(this).apply {
            text = "Log in to Squadrats. This screen closes automatically once the token is captured."
            textSize = 13f
            val p = (8 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        })
        root.addView(web, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)

        web.loadUrl(LOGIN_URL)
    }

    private inner class Bridge {
        @JavascriptInterface
        fun onAuth(header: String?, url: String?) {
            if (header != null) onAuthHeader(header, url.orEmpty())
        }
    }

    /** May be called from WebView background threads. */
    private fun onAuthHeader(header: String, url: String) {
        val bearer = header.trim().removePrefix("Bearer").removePrefix("bearer").trim()
        if (bearer.isEmpty() || !isSquadratsRequest(url)) return

        val claims = jwtClaims(bearer)
        val userId = UID_IN_URL.find(url)?.groupValues?.get(1)
            ?: claims?.optString("user_id")?.takeIf { it.isNotEmpty() }
            ?: claims?.optString("sub")?.takeIf { it.isNotEmpty() }
            ?: return
        val expiresAtMs = (claims?.optLong("exp", 0L) ?: 0L) * 1000L

        if (!captured.compareAndSet(false, true)) return
        Log.d(TAG, "Captured token for $userId from $url")
        SettingsStore.saveAuth(this, bearer, userId, expiresAtMs)
        runOnUiThread {
            setResult(RESULT_OK)
            finish()
        }
    }

    private fun isSquadratsRequest(url: String): Boolean {
        val host = runCatching { Uri.parse(url).host }.getOrNull()
            ?: return url.startsWith("/") // relative URL from a squadrats page
        return host == "squadrats.com" || host.endsWith(".squadrats.com")
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SquadratsLogin"
        private const val LOGIN_URL = "https://squadrats.com/login"
        private val UID_IN_URL = Regex("/squadrants/([A-Za-z0-9_-]{10,})")

        fun jwtClaims(jwt: String): JSONObject? = runCatching {
            val payload = jwt.split('.')[1]
            val json = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            JSONObject(String(json, Charsets.UTF_8))
        }.getOrNull()

        /** Reports every Authorization header set via fetch() or XMLHttpRequest. */
        private val HOOK_JS = """
            (function () {
              if (window.__sqHooked) return;
              window.__sqHooked = true;
              function report(url, value) {
                try {
                  if (value && /^Bearer\s+/i.test(String(value)))
                    SquadratsBridge.onAuth(String(value), String(url || ''));
                } catch (e) {}
              }
              function fromHeaders(url, h) {
                if (!h) return;
                try {
                  if (typeof Headers !== 'undefined' && h instanceof Headers) {
                    report(url, h.get('authorization'));
                  } else if (Array.isArray(h)) {
                    h.forEach(function (p) {
                      if (String(p[0]).toLowerCase() === 'authorization') report(url, p[1]);
                    });
                  } else {
                    Object.keys(h).forEach(function (k) {
                      if (k.toLowerCase() === 'authorization') report(url, h[k]);
                    });
                  }
                } catch (e) {}
              }
              var origFetch = window.fetch;
              if (origFetch) {
                window.fetch = function (input, init) {
                  try {
                    var url = typeof input === 'string' ? input : (input && input.url);
                    if (init && init.headers) fromHeaders(url, init.headers);
                    if (input && typeof input !== 'string' && input.headers) fromHeaders(url, input.headers);
                  } catch (e) {}
                  return origFetch.apply(this, arguments);
                };
              }
              var origOpen = XMLHttpRequest.prototype.open;
              var origSet = XMLHttpRequest.prototype.setRequestHeader;
              XMLHttpRequest.prototype.open = function (m, u) {
                this.__sqUrl = u;
                return origOpen.apply(this, arguments);
              };
              XMLHttpRequest.prototype.setRequestHeader = function (k, v) {
                if (String(k).toLowerCase() === 'authorization') report(this.__sqUrl, v);
                return origSet.apply(this, arguments);
              };
            })();
        """.trimIndent()
    }
}
