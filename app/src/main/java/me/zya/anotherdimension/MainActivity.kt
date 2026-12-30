package me.zya.anotherdimension

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

class MainActivity : AppCompatActivity() {

    companion object {
        private const val SITE_HOST = "anotherdimension.zya.me"
        private const val URL_HOME = "https://anotherdimension.zya.me/"
        private const val URL_BLOG = "https://anotherdimension.zya.me/blog/"
        private const val URL_ABOUT = "https://anotherdimension.zya.me/about/"
        private const val URL_CONTACT = "https://anotherdimension.zya.me/contact/"
    }

    private lateinit var webView: WebView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var splashOverlay: LinearLayout
    private lateinit var offlineView: LinearLayout

    private lateinit var iconHome: ImageView
    private lateinit var iconBlog: ImageView
    private lateinit var iconAbout: ImageView
    private lateinit var iconContact: ImageView
    private lateinit var iconShare: ImageView

    private lateinit var labelHome: TextView
    private lateinit var labelBlog: TextView
    private lateinit var labelAbout: TextView
    private lateinit var labelContact: TextView
    private lateinit var labelShare: TextView

    private var splashDismissed = false
    private var lastBackPressedMs = 0L
    private var lastLoadedUrl = URL_HOME
    private lateinit var appUpdater: AppUpdater
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        val callback = filePathCallback
        filePathCallback = null
        if (callback != null) {
            callback.onReceiveValue(if (uri != null) arrayOf(uri) else null)
        }
    }

    private inner class AndroidAppBridge {
        @JavascriptInterface
        fun checkForUpdate() {
            runOnUiThread {
                appUpdater.checkForUpdates(userInitiated = true)
            }
        }

        @JavascriptInterface
        fun getAppVersion(): String {
            return appUpdater.getCurrentVersionName()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        appUpdater = AppUpdater(this)

        configureSystemBars()
        bindViews()
        setupWebView()
        setupBottomNavigation()
        setupBackNavigation()

        val initialUrl = intent?.data?.toString()?.takeIf { isInternalUrl(it) } ?: URL_HOME
        loadUrlSafely(initialUrl)

        // Automatically check GitHub Releases for newer app updates shortly after launch
        webView.postDelayed({
            if (isOnline()) {
                appUpdater.checkForUpdates(userInitiated = false)
            }
        }, 2200L)
    }

    override fun onResume() {
        super.onResume()
        appUpdater.resumePendingInstallIfPermitted()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val deepLink = intent.data?.toString()
        if (!deepLink.isNullOrBlank() && isInternalUrl(deepLink)) {
            loadUrlSafely(deepLink)
        }
    }

    private fun configureSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false

        val root = findViewById<View>(R.id.rootContainer)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun bindViews() {
        webView = findViewById(R.id.webView)
        swipeRefresh = findViewById(R.id.swipeRefresh)
        progressBar = findViewById(R.id.topProgressBar)
        splashOverlay = findViewById(R.id.splashOverlay)
        offlineView = findViewById(R.id.offlineView)

        iconHome = findViewById(R.id.iconHome)
        iconBlog = findViewById(R.id.iconBlog)
        iconAbout = findViewById(R.id.iconAbout)
        iconContact = findViewById(R.id.iconContact)
        iconShare = findViewById(R.id.iconShare)

        labelHome = findViewById(R.id.labelHome)
        labelBlog = findViewById(R.id.labelBlog)
        labelAbout = findViewById(R.id.labelAbout)
        labelContact = findViewById(R.id.labelContact)
        labelShare = findViewById(R.id.labelShare)

        swipeRefresh.setColorSchemeColors(
            ContextCompat.getColor(this, R.color.ad_cyan),
            ContextCompat.getColor(this, R.color.ad_violet)
        )
        swipeRefresh.setProgressBackgroundColorSchemeColor(
            ContextCompat.getColor(this, R.color.ad_surface)
        )
        swipeRefresh.setOnChildScrollUpCallback { _, _ -> webView.scrollY > 0 }
        swipeRefresh.setOnRefreshListener {
            if (isOnline()) {
                offlineView.visibility = View.GONE
                webView.reload()
            } else {
                swipeRefresh.isRefreshing = false
                showOfflineScreen()
            }
        }

        findViewById<Button>(R.id.retryButton).setOnClickListener {
            if (isOnline()) {
                offlineView.visibility = View.GONE
                webView.settings.cacheMode = WebSettings.LOAD_DEFAULT
                webView.loadUrl(lastLoadedUrl)
            } else {
                Toast.makeText(this, "Still offline. Please check internet.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.setBackgroundColor(ContextCompat.getColor(this, R.color.ad_void_bg))
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        val appVer = appUpdater.getCurrentVersionName()

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(false)
            allowFileAccess = false
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = if (isOnline()) WebSettings.LOAD_DEFAULT else WebSettings.LOAD_CACHE_ELSE_NETWORK
            userAgentString = "$userAgentString AnotherDimensionApp/$appVer"
        }

        webView.addJavascriptInterface(AndroidAppBridge(), "AndroidApp")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress in 1..99) {
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = newProgress
                } else {
                    progressBar.visibility = View.GONE
                    if (newProgress >= 90) {
                        dismissSplash()
                    }
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                return try {
                    val mime = fileChooserParams?.acceptTypes?.firstOrNull { it.isNotBlank() } ?: "image/*"
                    filePickerLauncher.launch(mime)
                    true
                } catch (_: Exception) {
                    filePathCallback = null
                    false
                }
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                if (url.startsWith("mailto:") || url.startsWith("tel:") || url.startsWith("whatsapp:")) {
                    openExternal(url)
                    return true
                }
                if (isInternalUrl(url)) {
                    return false
                }
                openExternal(url)
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (!url.isNullOrBlank() && isInternalUrl(url)) {
                    lastLoadedUrl = url
                    highlightTabForUrl(url)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                swipeRefresh.isRefreshing = false
                CookieManager.getInstance().flush()
                if (!url.isNullOrBlank() && isInternalUrl(url)) {
                    lastLoadedUrl = url
                    highlightTabForUrl(url)
                    injectAppEnhancements(view)
                }
                dismissSplash()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    swipeRefresh.isRefreshing = false
                    dismissSplash()
                    showOfflineScreen()
                }
            }
        }

        // Safety fallback so splash never stays stuck on slow networks
        splashOverlay.postDelayed({ dismissSplash() }, 5500L)
    }

    private fun setupBottomNavigation() {
        findViewById<View>(R.id.tabHome).setOnClickListener { loadUrlSafely(URL_HOME) }
        findViewById<View>(R.id.tabBlog).setOnClickListener { loadUrlSafely(URL_BLOG) }
        findViewById<View>(R.id.tabAbout).setOnClickListener { loadUrlSafely(URL_ABOUT) }
        findViewById<View>(R.id.tabContact).setOnClickListener { loadUrlSafely(URL_CONTACT) }
        findViewById<View>(R.id.tabShare).setOnClickListener { shareCurrentPage() }
        highlightTabForUrl(URL_HOME)
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                    return
                }
                val now = System.currentTimeMillis()
                if (now - lastBackPressedMs < 2000L) {
                    finish()
                } else {
                    lastBackPressedMs = now
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.press_back_exit),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        })
    }

    private fun loadUrlSafely(url: String) {
        lastLoadedUrl = url
        highlightTabForUrl(url)
        if (isOnline()) {
            offlineView.visibility = View.GONE
            webView.settings.cacheMode = WebSettings.LOAD_DEFAULT
            webView.loadUrl(url)
        } else {
            webView.settings.cacheMode = WebSettings.LOAD_CACHE_ELSE_NETWORK
            showOfflineScreen()
        }
    }

    private fun highlightTabForUrl(url: String) {
        val path = Uri.parse(url).path?.lowercase() ?: "/"
        val activeTab = when {
            path == "/" || path.isEmpty() -> "home"
            path.startsWith("/about") -> "about"
            path.startsWith("/contact") -> "contact"
            else -> "blog"
        }

        val activeColor = ContextCompat.getColor(this, R.color.ad_cyan)
        val idleColor = ContextCompat.getColor(this, R.color.ad_text_muted)

        fun style(icon: ImageView, label: TextView, active: Boolean) {
            val tint = if (active) activeColor else idleColor
            icon.setColorFilter(tint)
            label.setTextColor(tint)
        }

        style(iconHome, labelHome, activeTab == "home")
        style(iconBlog, labelBlog, activeTab == "blog")
        style(iconAbout, labelAbout, activeTab == "about")
        style(iconContact, labelContact, activeTab == "contact")
        style(iconShare, labelShare, false)
    }

    private fun shareCurrentPage() {
        val currentUrl = webView.url?.takeIf { it.startsWith("http") } ?: URL_HOME
        val title = webView.title?.takeIf { it.isNotBlank() } ?: getString(R.string.app_name)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, "$title\n$currentUrl")
        }
        startActivity(Intent.createChooser(intent, getString(R.string.share_chooser_title)))
    }

    private fun openExternal(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "No app found to open this link.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun isInternalUrl(url: String): Boolean {
        val host = Uri.parse(url).host?.lowercase() ?: return false
        return host == SITE_HOST || host.endsWith(".$SITE_HOST")
    }

    private fun isOnline(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun showOfflineScreen() {
        offlineView.visibility = View.VISIBLE
    }

    private fun dismissSplash() {
        if (splashDismissed) return
        splashDismissed = true
        splashOverlay.animate()
            .alpha(0f)
            .setDuration(260L)
            .withEndAction { splashOverlay.visibility = View.GONE }
            .start()
    }

    private fun injectAppEnhancements(view: WebView?) {
        val ver = appUpdater.getCurrentVersionName()
        val js = """
            (function(){
              try {
                document.documentElement.classList.add('dim-in-app');
                var fm = document.querySelectorAll('.dim-footer-meta, .ad-footer-meta, .dim-app-download-cta, .ad-app-download-cta');
                for (var i = 0; i < fm.length; i++) { fm[i].style.display = 'none'; }
                var navList = document.querySelector('#dim-primary-nav .dim-nav-list, #ad-primary-nav .ad-nav-list');
                if (navList && !document.getElementById('dim-app-check-update-li')) {
                  var li = document.createElement('li');
                  li.id = 'dim-app-check-update-li';
                  li.className = 'menu-item';
                  var a = document.createElement('a');
                  a.href = '#check-update';
                  a.textContent = 'Check for Update (v$ver)';
                  a.addEventListener('click', function(ev){
                    ev.preventDefault();
                    var nav = document.getElementById('dim-primary-nav') || document.getElementById('ad-primary-nav');
                    if (nav) nav.classList.remove('is-open');
                    if (window.AndroidApp && window.AndroidApp.checkForUpdate) {
                      window.AndroidApp.checkForUpdate();
                    }
                  });
                  li.appendChild(a);
                  navList.appendChild(li);
                }
              } catch(e){}
            })();
        """.trimIndent()
        view?.evaluateJavascript(js, null)
    }

    override fun onDestroy() {
        appUpdater.shutdown()
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        webView.stopLoading()
        webView.destroy()
        super.onDestroy()
    }
}
