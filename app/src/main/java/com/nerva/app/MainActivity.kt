package com.nerva.app

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.net.http.SslError
import android.webkit.*
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

class MainActivity : AppCompatActivity() {

    // View bindings
    private lateinit var webView: WebView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var progressBar: ProgressBar

    // State
    private var lastBackPressTime: Long = 0
    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private var isPageLoaded = false
    private var isShowingErrorPage = false
private var pendingDeepLink: String? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var backPressCallback: OnBackPressedCallback? = null

    // Loading timeout
    private const val LOADING_TIMEOUT_MS = 30000L
    private val loadingTimeoutHandler = Handler(Looper.getMainLooper())
    private val loadingTimeoutRunnable = Runnable { showLoadingTimeout() }

    // File upload launcher (modern replacement for startActivityForResult)
    private val fileUploadLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        fileUploadCallback?.onReceiveValue(
            if (result.resultCode == RESULT_OK) {
                result.data?.data?.let { arrayOf(it) }
            } else null
        )
        fileUploadCallback = null
    }

    // URL from BuildConfig (set via build.gradle.kts)
    private val homeUrl: String get() = BuildConfig.HOME_URL
    private val appVersion: String get() = BuildConfig.APP_VERSION
    private val isDebug: Boolean get() = BuildConfig.IS_DEBUG

    // ─────────────────────────────────────────────────────────────────────────
    // LIFECYCLE
    // ─────────────────────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        // Force dark theme (brand consistency)
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)

        setTheme(R.style.Theme.Nerva) // Remove splash theme
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Edge-to-edge: render behind system bars, handle insets manually
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content)) { v, insets ->
            val bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            val top = insets.getInsets(WindowInsetsCompat.Type.systemBars()).top
            v.setPadding(0, top, 0, bottom)
            insets
        }

        webView = findViewById(R.id.webView)
        swipeRefresh = findViewById(R.id.swipeRefresh)
        progressBar = findViewById(R.id.progressBar)

        // Enable WebView remote debugging for debug builds
        if (isDebug) {
            WebView.setWebContentsDebuggingEnabled(true)
        }

        setupWebView()
        setupSwipeRefresh()
        setupConnectivityListener()
        setupBackHandler()
        handleDeepLink(intent)

        if (isNetworkAvailable()) {
            loadHomeUrl()
        } else {
            showNoConnectionDialog()
        }
    }

override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleDeepLink(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        webView.restoreState(savedInstanceState)
    }

    override fun onDestroy() {
        loadingTimeoutHandler.removeCallbacks(loadingTimeoutRunnable)
        networkCallback?.let {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.unregisterNetworkCallback(it)
        }
        backPressCallback?.remove()
        webView.destroy()
        super.onDestroy()
    }


    // -------------------------------------------------------------------------
    // WEBVIEW SETUP
    // -------------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        isShowingErrorPage = false
        webView.apply {
settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.setSupportZoom(true)
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT

            val defaultUA = settings.userAgentString
            settings.userAgentString = "$defaultUA Nerva/$appVersion (Android ${Build.VERSION.RELEASE})"

CookieManager.getInstance().setAcceptCookie(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                CookieManager.getInstance().acceptThirdPartyCookies(this)
                // Security: Only allow mixed content in debug builds
                settings.mixedContentMode = if (isDebug) {
                    WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                } else {
                    WebSettings.MIXED_CONTENT_NEVER_ALLOW
                }
            }

            setBackgroundColor(android.graphics.Color.parseColor("#1A1A2E"))
    // WebViewClient
    webViewClient = object : WebViewClient() {

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            progressBar.visibility = View.VISIBLE
            progressBar.progress = 0
            isPageLoaded = false
            isShowingErrorPage = false
            loadingTimeoutHandler.removeCallbacks(loadingTimeoutRunnable)
            loadingTimeoutHandler.postDelayed(loadingTimeoutRunnable, LOADING_TIMEOUT_MS)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            progressBar.visibility = View.GONE
            swipeRefresh.isRefreshing = false
            isPageLoaded = true
            loadingTimeoutHandler.removeCallbacks(loadingTimeoutRunnable)
        }

override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?
        ) {
            if (request?.isForMainFrame == true) {
                swipeRefresh.isRefreshing = false
                loadingTimeoutHandler.removeCallbacks(loadingTimeoutRunnable)
                isShowingErrorPage = true
                when (error?.errorCode) {
                    ERROR_HOST_LOOKUP, ERROR_CONNECT, ERROR_TIMEOUT ->
                        showErrorPage(getString(R.string.error_connection_failed), getString(R.string.error_connection_failed_detail))
                    ERROR_FILE_NOT_FOUND ->
                        showErrorPage(getString(R.string.error_page_not_found), getString(R.string.error_page_not_found_detail))
                    else ->
                        showErrorPage(getString(R.string.error_generic), "Kode: " + error?.errorCode + "\n" + (error?.description ?: "Unknown error"))
                }
            }
        }
override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?
                ) {
                    if (request?.isForMainFrame == true) {
                        loadingTimeoutHandler.removeCallbacks(loadingTimeoutRunnable)
                        val statusCode = errorResponse?.statusCode ?: 0
                        when {
                            statusCode == 500 -> showErrorPage(getString(R.string.error_server_error), getString(R.string.error_server_error_detail))
                            statusCode == 404 -> showErrorPage(getString(R.string.error_not_found), getString(R.string.error_not_found_detail))
                            statusCode == 403 -> showErrorPage(getString(R.string.error_forbidden), getString(R.string.error_forbidden_detail))
                            statusCode == 401 -> showErrorPage(getString(R.string.error_unauthorized), getString(R.string.error_unauthorized_detail))
                            statusCode in 500..599 -> showErrorPage(getString(R.string.error_server_error_generic, statusCode), getString(R.string.error_server_error_generic_detail))
                            statusCode in 400..499 -> showErrorPage(getString(R.string.error_client_error, statusCode), getString(R.string.error_client_error_detail))
                        }
                    }
                }

override fun onReceivedSslError(
                    view: WebView?,
                    handler: SslErrorHandler?,
                    error: SslError?
                ) {
                    // Security: Only proceed on SSL errors in debug builds
                    if (isDebug) {
                        handler?.proceed()
                    } else {
                        handler?.cancel()
                    }
                }
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val url = request?.url?.toString() ?: return false
                    return when {
                        url.lowercase().endsWith(".apk") -> {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            true
                        }
                        url.startsWith("tel:") -> {
                            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse(url)))
                            true
                        }
                        url.startsWith("mailto:") -> {
                            startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse(url)))
                            true
                        }
                        url.startsWith("https://wa.me") || url.startsWith("whatsapp://") -> {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            true
                        }
url.startsWith("intent://") -> {
                            try {
                                startActivity(Intent.parseUri(url, Intent.URI_INTENT_SCHEME))
                                true
                            } catch (e: Exception) {
                                // fallback: open in WebView
                                false
                            }
                        }
                        !url.startsWith(homeUrl) && url.startsWith("http") -> {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            true
                        }
                        else -> false
                    }
                }
            }
            // WebChromeClient
            webChromeClient = object : WebChromeClient() {
override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    super.onProgressChanged(view, newProgress)
                    progressBar.progress = newProgress
                    if (newProgress == 100 && isPageLoaded) {
                        progressBar.visibility = View.GONE
                    }
                }
override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    fileUploadCallback = filePathCallback
                    val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf"))
                    }
                    fileUploadLauncher.launch(intent)
                    return true
                }
                override fun onReceivedTitle(view: WebView?, title: String?) {
                    super.onReceivedTitle(view, title)
                }
            }
            addJavascriptInterface(NervaBridge(), "Android")
        }
    }
private fun setupSwipeRefresh() {
        swipeRefresh.apply {
            setColorSchemeResources(
                R.color.nerva_primary,
                R.color.nerva_primary_light,
                R.color.nerva_info
            )
            setProgressBackgroundColorSchemeResource(R.color.nerva_dark_blue)
            setOnRefreshListener {
                if (isShowingErrorPage) {
                    loadHomeUrl()
                } else {
                    webView.reload()
                }
            }
        }
    }
private fun setupConnectivityListener() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            networkCallback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    runOnUiThread {
                        if (isShowingErrorPage) loadHomeUrl()
                        else if (!isPageLoaded) webView.reload()
                    }
                }
                override fun onLost(network: android.net.Network) {
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, R.string.connection_lost_toast, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            cm.registerDefaultNetworkCallback(networkCallback!!)
        }
    }
private fun setupBackHandler() {
        backPressCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    val now = System.currentTimeMillis()
                    if (now - lastBackPressTime < 2000) {
                        finish()
                    } else {
                        lastBackPressTime = now
                        Toast.makeText(this@MainActivity, R.string.double_tap_exit_toast, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, backPressCallback!!)
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
        @Suppress("DEPRECATION")
        return cm.activeNetworkInfo?.isConnected == true
    }
    private fun loadHomeUrl() {
        isShowingErrorPage = false
        val targetUrl = pendingDeepLink.also { pendingDeepLink = null } ?: homeUrl
        webView.loadUrl(targetUrl)
    }

private fun showLoadingTimeout() {
        if (!isPageLoaded) {
            isShowingErrorPage = true
            showErrorPage(getString(R.string.error_timeout_title), getString(R.string.error_timeout_message))
        }
    }

private fun showNoConnectionDialog() {
        progressBar.visibility = View.GONE
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.no_connection_title)
            .setMessage(R.string.no_connection_message)
            .setPositiveButton(R.string.retry_button) { _, _ ->
                // Don't recurse - let connectivity listener handle reconnection
                if (isNetworkAvailable()) loadHomeUrl()
            }
            .setNegativeButton(R.string.close_app_button) { _, _ -> finish() }
            .setCancelable(false)
            .create()
        dialog.show()
    }
private fun showErrorPage(title: String, message: String) {
        val errorHtml = """
            <!DOCTYPE html>
            <html lang="id">
            <head>
                <meta charset="UTF-8">
                <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
                <style>
                    * { margin:0; padding:0; box-sizing:border-box; }
                    body {
                        font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif;
                        background: #1A1A2E;
                        color: #9E9E9E;
                        display: flex;
                        justify-content: center;
                        align-items: center;
                        min-height: 100vh;
                        padding: 24px;
                        text-align: center;
                    }
                    .container { max-width: 360px; }
                    .icon { font-size: 72px; margin-bottom: 16px; }
                    h1 { color: #FF6B35; font-size: 22px; font-weight: bold; margin-bottom: 12px; }
                    p { font-size: 14px; line-height: 1.6; margin-bottom: 24px; color: #9E9E9E; }
                    .btn {
                        display: inline-block;
                        background: #FF6B35;
                        color: #FFFFFF;
                        border: none;
                        padding: 12px 32px;
                        border-radius: 10px;
                        font-size: 14px;
                        font-weight: 600;
                        cursor: pointer;
                        text-decoration: none;
                    }
                    .btn:hover { background: #E55A2B; }
                </style>
            </head>
            <body>
                <div class="container">
                    <div class="icon">\uD83D\uDCE1</div>
                    <h1>""" + title + """</h1>
                    <p>""" + message + """</p>
                    <button class="btn" onclick="Android.retry()">Coba Lagi</button>
                </div>
            </body>
            </html>
        """.trimIndent()
        webView.loadDataWithBaseURL(homeUrl, errorHtml, "text/html", "UTF-8", null)
    }
private fun handleDeepLink(intent: Intent?) {
        val uri = intent?.data ?: return
        // Handle both http and https schemes for nerva.app
        if (uri.host == "nerva.app" && (uri.scheme == "http" || uri.scheme == "https")) {
            pendingDeepLink = uri.toString()
        }
    }

inner class NervaBridge {
        @JavascriptInterface
        fun showToast(message: String) {
            runOnUiThread {
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun closeApp() {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    finish()
                }
            }
        }

        @JavascriptInterface
        fun getAppVersion(): String {
            return appVersion
        }

        @JavascriptInterface
        fun shareText(text: String) {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(shareIntent, getString(R.string.share_chooser_title)))
        }

        @JavascriptInterface
        fun retry() {
            runOnUiThread {
                loadHomeUrl()
            }
        }
    }
}
