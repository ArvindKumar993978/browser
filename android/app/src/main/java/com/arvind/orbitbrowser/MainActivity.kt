package com.arvind.orbitbrowser

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var storage: OrbitStorage
    private val adblocker = AdBlocker()
    private val handler = Handler(Looper.getMainLooper())

    private val tabs = mutableListOf<TabItem>()
    private val closedTabs = mutableListOf<ClosedTabEntry>()
    private var activeWorkspaceId = "personal"
    private var activeTabId: String? = null
    private var splitPair: Pair<String, String>? = null
    private var privateMode = false

    // UI references
    private lateinit var rootLayout: LinearLayout
    private lateinit var topHeader: LinearLayout
    private lateinit var workspaceStrip: LinearLayout
    private lateinit var tabScroll: HorizontalScrollView
    private lateinit var tabStrip: LinearLayout
    private lateinit var navBar: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var addressInput: EditText
    private lateinit var securityBadge: TextView
    private lateinit var shieldPill: TextView
    private lateinit var bookmarkStar: TextView
    private lateinit var btnBack: TextView
    private lateinit var btnForward: TextView
    private lateinit var btnReload: TextView
    private lateinit var updateBadge: TextView
    private lateinit var btnSplit: TextView
    private lateinit var btnPrivate: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var suggestionsBox: LinearLayout
    private lateinit var findBar: LinearLayout
    private lateinit var findInput: EditText
    private lateinit var findCountText: TextView
    private lateinit var permissionBar: LinearLayout
    private lateinit var permissionText: TextView
    private lateinit var contentContainer: FrameLayout
    private lateinit var webSplitContainer: LinearLayout
    private lateinit var errorOverlay: LinearLayout
    private lateinit var errorTitle: TextView
    private lateinit var errorUrl: TextView
    private lateinit var errorDetail: TextView
    private lateinit var errorBackBtn: Button
    private lateinit var errorReloadBtn: Button
    private lateinit var errorHttpBtn: Button
    private lateinit var fullscreenContainer: FrameLayout

    private var customFullscreenView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var pendingPermAction: ((Boolean, Boolean) -> Unit)? = null
    private var latestReleaseInfo: AppReleaseInfo? = null
    private val shieldUpdatePending = AtomicBoolean(false)

    private val sleepChecker = object : Runnable {
        override fun run() {
            sleepTimedOutTabs()
            handler.postDelayed(this, 30_000L)
        }
    }

    private val stopPlaybackReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == MediaPlaybackService.ACTION_PAUSE_ALL_TABS) {
                pauseAllTabMedia()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        storage = OrbitStorage(this)
        adblocker.initializeAsync(this)

        ContextCompat.registerReceiver(
            this,
            stopPlaybackReceiver,
            IntentFilter(MediaPlaybackService.ACTION_PAUSE_ALL_TABS),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        buildLayout()
        handleBackPress()
        initializeTabs(intent?.dataString)

        handler.postDelayed(sleepChecker, 30_000L)
        handler.postDelayed({ checkForAppUpdates() }, 4_000L)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val url = intent.dataString
        if (UrlUtils.isAllowedWebUrl(url)) {
            createTab(url, activate = true)
        }
    }

    override fun onPause() {
        super.onPause()
        persistSession(async = true)
        syncBackgroundMediaService()
    }

    override fun onDestroy() {
        handler.removeCallbacks(sleepChecker)
        try {
            unregisterReceiver(stopPlaybackReceiver)
        } catch (_: Exception) {}
        persistSession()
        tabs.forEach { destroyTabView(it) }
        stopService(Intent(this, MediaPlaybackService::class.java))
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateSplitOrientation()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_MODERATE || level == TRIM_MEMORY_RUNNING_LOW) {
            sleepInactiveTabs()
        }
    }

    private fun checkForAppUpdates() {
        AppUpdater.checkLatestRelease(this) { info ->
            if (isFinishing || isDestroyed || info == null) return@checkLatestRelease
            latestReleaseInfo = info
            if (info.updateAvailable) {
                updateBadge.text = "⬇ v${info.latestVersion}"
                updateBadge.visibility = View.VISIBLE
            } else {
                updateBadge.visibility = View.GONE
            }
        }
    }

    private fun buildLayout() {
        val d = BrowserDialogs
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0f1117"))
        }

        topHeader = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0f1117"))
        }

        // Row 1: Dedicated Workspace Strip (readable on phones without crowding tabs)
        val wsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(d.dp(this@MainActivity, 10), d.dp(this@MainActivity, 6), d.dp(this@MainActivity, 10), d.dp(this@MainActivity, 4))
        }
        workspaceStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        wsScroll.addView(workspaceStrip)
        topHeader.addView(wsScroll)

        // Row 2: Dedicated Full-Width Tab Strip with crisp touch targets
        tabScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(d.dp(this@MainActivity, 10), d.dp(this@MainActivity, 2), d.dp(this@MainActivity, 10), d.dp(this@MainActivity, 6))
        }
        tabStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabScroll.addView(tabStrip)
        topHeader.addView(tabScroll)

        // Row 3: Wide Omnibox + Reload + Menu (thumb actions sit cleanly in bottomBar)
        navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1a1e29"))
            setPadding(d.dp(this@MainActivity, 8), d.dp(this@MainActivity, 6), d.dp(this@MainActivity, 8), d.dp(this@MainActivity, 6))
        }

        val omnibox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = d.roundedBg("#0f1117", 22f, this@MainActivity, "#334155")
            setPadding(d.dp(this@MainActivity, 12), d.dp(this@MainActivity, 4), d.dp(this@MainActivity, 8), d.dp(this@MainActivity, 4))
            layoutParams = LinearLayout.LayoutParams(0, d.dp(this@MainActivity, 42), 1f).apply {
                marginEnd = d.dp(this@MainActivity, 6)
            }
        }

        securityBadge = TextView(this).apply {
            text = "🔒"
            textSize = 14f
            setPadding(0, 0, d.dp(this@MainActivity, 6), 0)
        }
        addressInput = EditText(this).apply {
            hint = "Search Orbit or enter URL..."
            setHintTextColor(Color.parseColor("#64748b"))
            setTextColor(Color.parseColor("#f1f5f9"))
            textSize = 14.5f
            ellipsize = TextUtils.TruncateAt.END
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            setSelectAllOnFocus(true)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER) {
                    commitAddress(text.toString())
                    true
                } else false
            }
            setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) {
                    handler.postDelayed({ suggestionsBox.visibility = View.GONE }, 150)
                }
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (hasFocus()) updateSuggestions(s?.toString() ?: "")
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        shieldPill = TextView(this).apply {
            text = "🛡"
            textSize = 12.5f
            setTextColor(Color.parseColor("#7dd3fc"))
            background = d.roundedBg("#1e293b", 12f, this@MainActivity)
            setPadding(d.dp(this@MainActivity, 8), d.dp(this@MainActivity, 4), d.dp(this@MainActivity, 8), d.dp(this@MainActivity, 4))
            setOnClickListener { toggleActiveSiteShield() }
        }
        bookmarkStar = TextView(this).apply {
            text = "☆"
            textSize = 18f
            setTextColor(Color.parseColor("#94a3b8"))
            setPadding(d.dp(this@MainActivity, 8), d.dp(this@MainActivity, 4), d.dp(this@MainActivity, 4), d.dp(this@MainActivity, 4))
            setOnClickListener { toggleActiveBookmark() }
        }
        omnibox.addView(securityBadge)
        omnibox.addView(addressInput)
        omnibox.addView(shieldPill)
        omnibox.addView(bookmarkStar)
        navBar.addView(omnibox)

        btnReload = navIcon("↻") { reloadOrStopActive() }
        updateBadge = TextView(this).apply {
            text = "⬇ Update"
            textSize = 12.5f
            setTextColor(Color.parseColor("#6ee7b7"))
            background = d.roundedBg("#065f46", 12f, this@MainActivity, "#10b981")
            setPadding(d.dp(this@MainActivity, 9), d.dp(this@MainActivity, 5), d.dp(this@MainActivity, 9), d.dp(this@MainActivity, 5))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = d.dp(this@MainActivity, 4)
            }
            setOnClickListener {
                latestReleaseInfo?.let { BrowserDialogs.showUpdateDialog(this@MainActivity, it) }
            }
        }
        val btnMenu = navIcon("☰") { openSidePanel("privacy") }
        navBar.addView(btnReload)
        navBar.addView(updateBadge)
        navBar.addView(btnMenu)
        topHeader.addView(navBar)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d.dp(this@MainActivity, 2))
        }
        topHeader.addView(progressBar)

        // Omnibox Suggestions
        suggestionsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#141824"))
            visibility = View.GONE
            setPadding(d.dp(this@MainActivity, 10), d.dp(this@MainActivity, 6), d.dp(this@MainActivity, 10), d.dp(this@MainActivity, 8))
        }
        topHeader.addView(suggestionsBox)

        // Find in page bar
        findBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#141824"))
            visibility = View.GONE
            setPadding(d.dp(this@MainActivity, 10), d.dp(this@MainActivity, 6), d.dp(this@MainActivity, 10), d.dp(this@MainActivity, 6))
        }
        findInput = EditText(this).apply {
            hint = "Find in page..."
            setHintTextColor(Color.parseColor("#64748b"))
            setTextColor(Color.parseColor("#f1f5f9"))
            textSize = 14.5f
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    activeTab()?.webView?.findAllAsync(s?.toString() ?: "")
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        findCountText = TextView(this).apply {
            setTextColor(Color.parseColor("#94a3b8"))
            textSize = 12.5f
            setPadding(d.dp(this@MainActivity, 6), 0, d.dp(this@MainActivity, 6), 0)
        }
        findBar.addView(findInput)
        findBar.addView(findCountText)
        findBar.addView(navIcon("▲") { activeTab()?.webView?.findNext(false) })
        findBar.addView(navIcon("▼") { activeTab()?.webView?.findNext(true) })
        findBar.addView(navIcon("✕") {
            findBar.visibility = View.GONE
            activeTab()?.webView?.clearMatches()
        })
        topHeader.addView(findBar)

        // Permission Prompt bar
        permissionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1a2234"))
            visibility = View.GONE
            setPadding(d.dp(this@MainActivity, 10), d.dp(this@MainActivity, 8), d.dp(this@MainActivity, 10), d.dp(this@MainActivity, 8))
        }
        permissionText = TextView(this).apply {
            setTextColor(Color.parseColor("#e2e8f0"))
            textSize = 13.5f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val bOnce = smallActionBtn("Allow", "#334155") { resolvePermission(true, false) }
        val bAlways = smallActionBtn("Always", "#0284c7") { resolvePermission(true, true) }
        val bDeny = smallActionBtn("Block", "#e11d48") { resolvePermission(false, !privateMode) }
        permissionBar.addView(permissionText)
        permissionBar.addView(bOnce)
        permissionBar.addView(bAlways)
        permissionBar.addView(bDeny)
        topHeader.addView(permissionBar)

        rootLayout.addView(topHeader)

        // Content container: Split View + Error Overlay + Fullscreen Video
        contentContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        webSplitContainer = LinearLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(Color.parseColor("#0f1117"))
        }
        updateSplitOrientation()
        contentContainer.addView(webSplitContainer)

        errorOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0d1017"))
            visibility = View.GONE
            setPadding(d.dp(this@MainActivity, 24), d.dp(this@MainActivity, 24), d.dp(this@MainActivity, 24), d.dp(this@MainActivity, 24))
        }
        errorTitle = TextView(this).apply {
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#f1f5f9"))
            gravity = Gravity.CENTER
        }
        errorUrl = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#94a3b8"))
            gravity = Gravity.CENTER
            setPadding(0, d.dp(this@MainActivity, 8), 0, d.dp(this@MainActivity, 8))
        }
        errorDetail = TextView(this).apply {
            textSize = 12.5f
            setTextColor(Color.parseColor("#cbd5e1"))
            background = d.roundedBg("#151923", 10f, this@MainActivity, "#334155")
            setPadding(d.dp(this@MainActivity, 14), d.dp(this@MainActivity, 12), d.dp(this@MainActivity, 14), d.dp(this@MainActivity, 12))
        }
        val errBtns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, d.dp(this@MainActivity, 16), 0, 0)
        }
        errorBackBtn = Button(this).apply { text = "Go Back" }
        errorReloadBtn = Button(this).apply { text = "Reload" }
        errorHttpBtn = Button(this).apply { text = "Continue HTTP" }
        errBtns.addView(errorBackBtn)
        errBtns.addView(errorReloadBtn)
        errBtns.addView(errorHttpBtn)
        errorOverlay.addView(errorTitle)
        errorOverlay.addView(errorUrl)
        errorOverlay.addView(errorDetail)
        errorOverlay.addView(errBtns)
        contentContainer.addView(errorOverlay)

        fullscreenContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        contentContainer.addView(fullscreenContainer)

        rootLayout.addView(contentContainer)

        // Sleek bottom thumb navigation & tools bar
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0f1117"))
            setPadding(d.dp(this@MainActivity, 4), d.dp(this@MainActivity, 4), d.dp(this@MainActivity, 4), d.dp(this@MainActivity, 4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d.dp(this@MainActivity, 48))
        }
        btnBack = bottomNavIcon("←") { activeTab()?.let { if (it.webView?.canGoBack() == true) it.webView?.goBack() } }
        btnForward = bottomNavIcon("→") { activeTab()?.let { if (it.webView?.canGoForward() == true) it.webView?.goForward() } }
        val btnReader = bottomNavIcon("📖") { openReaderMode() }
        btnSplit = bottomNavIcon("▥") { toggleSplitView() }
        val btnCmd = bottomNavIcon("⌘") { openCommandPalette() }
        btnPrivate = bottomNavIcon("🕶") { togglePrivateNewTab() }
        listOf(btnBack, btnForward, btnReader, btnSplit, btnCmd, btnPrivate).forEach {
            bottomBar.addView(it)
        }
        rootLayout.addView(bottomBar)

        setContentView(rootLayout)

        val insetsCtrl = WindowInsetsControllerCompat(window, rootLayout)
        insetsCtrl.isAppearanceLightStatusBars = false
        insetsCtrl.isAppearanceLightNavigationBars = false

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, insets ->
            if (customFullscreenView != null) {
                v.setPadding(0, 0, 0, 0)
            } else {
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime()
                )
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            }
            insets
        }
    }

    private fun bottomNavIcon(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 18f
            setTextColor(Color.parseColor("#e2e8f0"))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener { onClick() }
        }
    }

    private fun updateSplitOrientation() {
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        webSplitContainer.orientation = if (isLandscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
    }

    private fun navIcon(label: String, onClick: () -> Unit): TextView {
        val d = BrowserDialogs
        return TextView(this).apply {
            text = label
            textSize = 17f
            setTextColor(Color.parseColor("#e2e8f0"))
            gravity = Gravity.CENTER
            setPadding(d.dp(this@MainActivity, 9), d.dp(this@MainActivity, 7), d.dp(this@MainActivity, 9), d.dp(this@MainActivity, 7))
            setOnClickListener { onClick() }
        }
    }

    private fun smallActionBtn(label: String, bgHex: String, onClick: () -> Unit): TextView {
        val d = BrowserDialogs
        return TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(Color.WHITE)
            background = d.roundedBg(bgHex, 6f, this@MainActivity)
            setPadding(d.dp(this@MainActivity, 11), d.dp(this@MainActivity, 7), d.dp(this@MainActivity, 11), d.dp(this@MainActivity, 7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = d.dp(this@MainActivity, 6) }
            setOnClickListener { onClick() }
        }
    }

    private fun initializeTabs(launchUrl: String?) {
        val workspaces = storage.getWorkspaces()
        activeWorkspaceId = workspaces.firstOrNull()?.id ?: "personal"

        val saved = storage.loadSessionTabs()
        if (saved.isNotEmpty()) {
            var activeId: String? = null
            saved.forEach { s ->
                val wsId = if (workspaces.any { it.id == s.workspaceId }) s.workspaceId else activeWorkspaceId
                val id = createTab(s.url, activate = false, title = s.title, workspaceId = wsId, privateTab = false)
                if (s.isActive) activeId = id
            }
            if (UrlUtils.isAllowedWebUrl(launchUrl)) {
                createTab(launchUrl, activate = true)
            } else {
                switchTab(activeId ?: tabs.first().id)
            }
            return
        }

        val defaults = listOf(OrbitHomePage.ORBIT_HOME_URL)
        defaults.forEach { url ->
            createTab(url, activate = false, title = "Orbit Search", workspaceId = activeWorkspaceId, privateTab = false)
        }
        if (UrlUtils.isAllowedWebUrl(launchUrl)) {
            createTab(launchUrl, activate = true)
        } else if (tabs.isNotEmpty()) {
            switchTab(tabs.first().id)
        }
    }

    private fun activeTab(): TabItem? = tabs.firstOrNull { it.id == activeTabId }

    private fun createTab(
        rawUrl: String? = null,
        activate: Boolean = true,
        title: String = "New Tab",
        workspaceId: String = activeWorkspaceId,
        privateTab: Boolean = privateMode,
        mountImmediately: Boolean = activate
    ): String {
        val settings = storage.getSettings()
        val url = if (rawUrl.isNullOrBlank()) OrbitHomePage.ORBIT_HOME_URL else UrlUtils.normalizeAddressInput(rawUrl, settings.httpsFirst)
        val resolvedTitle = if (title == "New Tab" && OrbitHomePage.isOrbitHomeUrl(url)) "Orbit Search" else title
        val id = UUID.randomUUID().toString()
        val tab = TabItem(
            id = id,
            workspaceId = workspaceId,
            isPrivate = privateTab,
            title = resolvedTitle,
            url = url,
            isLoading = mountImmediately,
            isSleeping = !mountImmediately,
            isSecure = url.startsWith("https://")
        )
        tabs.add(tab)
        if (mountImmediately) {
            mountWebView(tab)
        }
        if (activate) {
            activeWorkspaceId = workspaceId
            privateMode = privateTab
            switchTab(id)
        } else {
            refreshChrome()
        }
        return id
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun mountWebView(tab: TabItem) {
        val wv = OrbitWebView(this)
        tab.webView = wv
        tab.isSleeping = false
        tab.isLoading = true
        tab.lastError = null
        tab.certError = null
        tab.canContinueOverHttp = false

        wv.addJavascriptInterface(OrbitMediaBridge(tab), "__orbitMediaBridge")

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = !tab.isPrivate
            databaseEnabled = !tab.isPrivate
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            layoutAlgorithm = WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
            minimumFontSize = 10
            mediaPlaybackRequiresUserGesture = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                offscreenPreRaster = true
            }
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            userAgentString = userAgentString.replace("; wv)", ")")
        }

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, !tab.isPrivate)

        wv.setOnTouchListener { _, _ ->
            if (splitPair != null && activeTabId != tab.id && (splitPair?.first == tab.id || splitPair?.second == tab.id)) {
                activeTabId = tab.id
                refreshChrome()
            }
            false
        }

        wv.setFindListener { activeMatchOrdinal, numberOfMatches, isDoneCounting ->
            if (isDoneCounting && tab.id == activeTabId) {
                findCountText.text = if (numberOfMatches > 0) "${activeMatchOrdinal + 1}/$numberOfMatches" else "0/0"
            }
        }

        wv.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            if (!UrlUtils.isAllowedWebUrl(url)) return@setDownloadListener
            val filename = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val req = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(filename)
                setDescription("Orbit Browser Download")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
            }
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(req)
            storage.addDownload(DownloadRecord(UUID.randomUUID().toString(), url, filename, System.currentTimeMillis()))
            Toast.makeText(this, "Downloading $filename", Toast.LENGTH_SHORT).show()
        }

        wv.setOnLongClickListener {
            val hit = wv.hitTestResult
            val extra = hit.extra
            if (extra != null && UrlUtils.isAllowedWebUrl(extra)) {
                val items = mutableListOf("Open in New Tab", "Open in Split View", "Copy Link")
                if (hit.type == WebView.HitTestResult.IMAGE_TYPE || hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                    items.add("Save Image")
                }
                AlertDialog.Builder(this)
                    .setItems(items.toTypedArray()) { _, which ->
                        when (items[which]) {
                            "Open in New Tab" -> createTab(extra, activate = true, workspaceId = tab.workspaceId, privateTab = tab.isPrivate)
                            "Open in Split View" -> {
                                val newId = createTab(extra, activate = false, workspaceId = tab.workspaceId, privateTab = tab.isPrivate)
                                splitPair = tab.id to newId
                                renderWebPanes()
                                refreshChrome()
                            }
                            "Copy Link" -> {
                                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("URL", extra))
                                Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
                            }
                            "Save Image" -> {
                                val fn = URLUtil.guessFileName(extra, null, "image/*")
                                val req = DownloadManager.Request(Uri.parse(extra)).apply {
                                    setTitle(fn)
                                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                    setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fn)
                                }
                                (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                            }
                        }
                    }.show()
                true
            } else false
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val targetUrl = request?.url?.toString() ?: return false
                if (OrbitHomePage.isOrbitHomeUrl(targetUrl)) return false
                if (!UrlUtils.isAllowedWebUrl(targetUrl)) return true

                val settings = storage.getSettings()
                val pageHost = UrlUtils.extractHostname(tab.url)
                if (settings.adBlockGlobal && (pageHost.isEmpty() || !storage.isAdblockDisabledForHost(pageHost))) {
                    if (adblocker.shouldBlockRequest(targetUrl, pageHost)) {
                        tab.blockedCount += 1
                        if (tab.id == activeTabId) scheduleShieldBadgeUpdate()
                        return true
                    }
                }

                val host = UrlUtils.extractHostname(targetUrl)
                if (settings.httpsFirst && targetUrl.startsWith("http://") && !UrlUtils.isPrivateOrLocalHost(host) && !adblocker.isHttpFallbackAllowed(host)) {
                    val upgraded = targetUrl.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
                    view?.loadUrl(upgraded)
                    return true
                }
                return false
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val reqUrl = request?.url?.toString() ?: return null
                if (OrbitHomePage.isOrbitHomeUrl(reqUrl)) {
                    return WebResourceResponse(
                        "text/html",
                        "utf-8",
                        ByteArrayInputStream(OrbitHomePage.HTML_BYTES)
                    )
                }
                if (request.isForMainFrame) return null
                val settings = storage.getSettings()
                if (!settings.adBlockGlobal) return null
                val pageHost = UrlUtils.extractHostname(tab.url)
                if (pageHost.isNotEmpty() && storage.isAdblockDisabledForHost(pageHost)) return null

                if (adblocker.shouldBlockRequest(reqUrl, pageHost)) {
                    tab.blockedCount += 1
                    if (tab.id == activeTabId) {
                        scheduleShieldBadgeUpdate()
                    }
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                tab.isLoading = true
                tab.lastError = null
                tab.certError = null
                tab.canContinueOverHttp = false
                if (!url.isNullOrBlank()) {
                    tab.url = url
                    tab.isSecure = url.startsWith("https://")
                    tab.blockedCount = 0
                }
                if (!OrbitHomePage.isOrbitHomeUrl(tab.url)) {
                    view?.evaluateJavascript(BACKGROUND_MEDIA_SCRIPT, null)
                    val settings = storage.getSettings()
                    val pageHost = UrlUtils.extractHostname(tab.url)
                    if (settings.adBlockGlobal && (pageHost.isEmpty() || !storage.isAdblockDisabledForHost(pageHost))) {
                        view?.evaluateJavascript(adblocker.buildCosmeticScript(tab.url), null)
                    }
                }
                if (tab.id == activeTabId) updateNavStateOnly()
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (!url.isNullOrBlank()) {
                    tab.url = url
                    tab.isSecure = url.startsWith("https://")
                    if (!OrbitHomePage.isOrbitHomeUrl(url)) {
                        view?.evaluateJavascript(BACKGROUND_MEDIA_SCRIPT, null)
                        val settings = storage.getSettings()
                        val pageHost = UrlUtils.extractHostname(url)
                        if (settings.adBlockGlobal && (pageHost.isEmpty() || !storage.isAdblockDisabledForHost(pageHost))) {
                            view?.evaluateJavascript(adblocker.buildCosmeticScript(url), null)
                        }
                    }
                    if (tab.id == activeTabId) updateNavStateOnly()
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                tab.isLoading = false
                if (!url.isNullOrBlank()) {
                    tab.url = url
                    tab.isSecure = url.startsWith("https://")
                }
                tab.title = OrbitHomePage.sanitizeTabTitle(view?.title, tab.url)
                tab.canGoBack = view?.canGoBack() ?: false
                tab.canGoForward = view?.canGoForward() ?: false
                if (!OrbitHomePage.isOrbitHomeUrl(tab.url)) {
                    view?.evaluateJavascript(BACKGROUND_MEDIA_SCRIPT, null)
                    val settings = storage.getSettings()
                    val pageHost = UrlUtils.extractHostname(tab.url)
                    if (settings.adBlockGlobal && (pageHost.isEmpty() || !storage.isAdblockDisabledForHost(pageHost))) {
                        view?.evaluateJavascript(adblocker.buildCosmeticScript(tab.url), null)
                    }
                    if (!tab.isPrivate && tab.lastError == null && tab.certError == null) {
                        storage.addHistoryAsync(tab.url, tab.title)
                    }
                }
                if (tab.id == activeTabId) {
                    renderErrorOverlayIfNeeded()
                    updateNavStateOnly()
                    refreshTabsOnly()
                }
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame != true) return
                tab.isLoading = false
                val failedUrl = request.url?.toString() ?: tab.url
                tab.url = failedUrl
                tab.lastError = "${error?.description ?: "Failed to load"} (${error?.errorCode ?: -1})"
                val host = UrlUtils.extractHostname(failedUrl)
                tab.canContinueOverHttp = failedUrl.startsWith("https://") && host.isNotEmpty() && !UrlUtils.isPrivateOrLocalHost(host)
                if (tab.id == activeTabId) {
                    renderErrorOverlayIfNeeded()
                    refreshChrome()
                }
            }

            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                // Never bypass untrusted certificates silently
                handler?.cancel()
                tab.isLoading = false
                tab.isSecure = false
                tab.canContinueOverHttp = false
                tab.certError = "Untrusted TLS certificate (error ${error?.primaryError ?: -1})"
                if (tab.id == activeTabId) {
                    renderErrorOverlayIfNeeded()
                    refreshChrome()
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (tab.id == activeTabId) {
                    progressBar.progress = newProgress
                    progressBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) {
                    tab.title = OrbitHomePage.sanitizeTabTitle(title, tab.url)
                    refreshTabsOnly()
                }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val origin = UrlUtils.extractOrigin(request.origin?.toString() ?: tab.url)
                if (origin.isEmpty()) {
                    request.deny()
                    return
                }
                val res = request.resources ?: emptyArray()
                val hasCam = PermissionRequest.RESOURCE_VIDEO_CAPTURE in res
                val hasMic = PermissionRequest.RESOURCE_AUDIO_CAPTURE in res
                val kind = when {
                    hasCam && hasMic -> "camera and microphone"
                    hasCam -> "camera"
                    hasMic -> "microphone"
                    else -> {
                        request.deny()
                        return
                    }
                }

                if (!tab.isPrivate) {
                    val saved = storage.getPermission(origin, kind)
                    if (saved == "allow") { request.grant(res); return }
                    if (saved == "deny") { request.deny(); return }
                }

                handler.post {
                    showPermissionPrompt(origin, kind) { allow, remember ->
                        if (!tab.isPrivate && remember) {
                            storage.setPermission(origin, kind, if (allow) "allow" else "deny")
                        }
                        if (allow) request.grant(res) else request.deny()
                    }
                }
            }

            override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
                if (origin.isNullOrBlank() || callback == null) return
                val cleanOrigin = UrlUtils.extractOrigin(origin)
                if (!tab.isPrivate) {
                    val saved = storage.getPermission(cleanOrigin, "location")
                    if (saved == "allow") { callback.invoke(origin, true, false); return }
                    if (saved == "deny") { callback.invoke(origin, false, false); return }
                }
                handler.post {
                    showPermissionPrompt(cleanOrigin.ifEmpty { origin }, "location") { allow, remember ->
                        if (!tab.isPrivate && remember && cleanOrigin.isNotEmpty()) {
                            storage.setPermission(cleanOrigin, "location", if (allow) "allow" else "deny")
                        }
                        callback.invoke(origin, allow, false)
                    }
                }
            }

            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val popupDialog = AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar).create()
                val popupWeb = WebView(this@MainActivity).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = !tab.isPrivate
                    settings.databaseEnabled = !tab.isPrivate
                    settings.setSupportMultipleWindows(true)
                    settings.javaScriptCanOpenWindowsAutomatically = true
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.allowFileAccess = false
                    settings.userAgentString = settings.userAgentString.replace("; wv)", ")")
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, !tab.isPrivate)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                            val u = req?.url?.toString() ?: return true
                            if (!UrlUtils.isAllowedWebUrl(u)) return true
                            val settings = storage.getSettings()
                            val parentHost = UrlUtils.extractHostname(tab.url)
                            if (settings.adBlockGlobal && (parentHost.isEmpty() || !storage.isAdblockDisabledForHost(parentHost))) {
                                if (adblocker.shouldBlockRequest(u, parentHost)) {
                                    tab.blockedCount += 1
                                    if (tab.id == activeTabId) handler.post { updateShieldBadge() }
                                    popupDialog.dismiss()
                                    return true
                                }
                            }
                            return false
                        }

                        override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                            val u = url ?: return
                            val settings = storage.getSettings()
                            val parentHost = UrlUtils.extractHostname(tab.url)
                            if (settings.adBlockGlobal && (parentHost.isEmpty() || !storage.isAdblockDisabledForHost(parentHost))) {
                                if (adblocker.shouldBlockRequest(u, parentHost)) {
                                    tab.blockedCount += 1
                                    if (tab.id == activeTabId) handler.post { updateShieldBadge() }
                                    popupDialog.dismiss()
                                }
                            }
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onCloseWindow(window: WebView?) {
                            popupDialog.dismiss()
                        }
                    }
                }
                popupDialog.setView(popupWeb)
                popupDialog.setOnDismissListener { popupWeb.destroy() }
                popupDialog.show()
                transport.webView = popupWeb
                resultMsg.sendToTarget()
                return true
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                customFullscreenView = view
                customViewCallback = callback
                topHeader.visibility = View.GONE
                bottomBar.visibility = View.GONE
                rootLayout.setPadding(0, 0, 0, 0)
                fullscreenContainer.removeAllViews()
                fullscreenContainer.addView(view)
                fullscreenContainer.visibility = View.VISIBLE
            }

            override fun onHideCustomView() {
                exitHtmlFullscreen()
            }
        }

        wv.loadUrl(tab.url)
    }

    private fun exitHtmlFullscreen() {
        fullscreenContainer.visibility = View.GONE
        fullscreenContainer.removeAllViews()
        customFullscreenView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        topHeader.visibility = View.VISIBLE
        bottomBar.visibility = View.VISIBLE
        ViewCompat.requestApplyInsets(rootLayout)
    }

    private fun switchTab(tabId: String) {
        val target = tabs.firstOrNull { it.id == tabId } ?: return
        activeTab()?.lastActiveAt = System.currentTimeMillis()
        if (target.workspaceId != activeWorkspaceId) {
            activeWorkspaceId = target.workspaceId
            splitPair = null
        } else if (splitPair != null && splitPair?.first != tabId && splitPair?.second != tabId) {
            splitPair = null
        }
        activeTabId = tabId
        privateMode = target.isPrivate
        target.lastActiveAt = System.currentTimeMillis()
        if (target.isSleeping || target.webView == null) {
            mountWebView(target)
        }
        renderWebPanes()
        renderErrorOverlayIfNeeded()
        refreshChrome()
    }

    private fun closeTab(tabId: String) {
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx == -1) return
        val removed = tabs.removeAt(idx)
        if (!removed.isPrivate && UrlUtils.isAllowedWebUrl(removed.url)) {
            closedTabs.add(ClosedTabEntry(removed.url, removed.title, removed.workspaceId))
            if (closedTabs.size > 20) closedTabs.removeAt(0)
        }
        if (splitPair?.first == tabId || splitPair?.second == tabId) {
            splitPair = null
        }
        destroyTabView(removed)
        syncBackgroundMediaService()

        val wsTabs = tabs.filter { it.workspaceId == activeWorkspaceId }
        if (wsTabs.isEmpty()) {
            activeTabId = null
            if (!privateMode) {
                persistSession()
            }
            stopService(Intent(this, MediaPlaybackService::class.java))
            finish()
            return
        }
        if (activeTabId == tabId) {
            switchTab(wsTabs.last().id)
        } else {
            renderWebPanes()
            refreshChrome()
        }
    }

    private fun restoreClosedTab() {
        if (closedTabs.isEmpty()) return
        val last = closedTabs.removeAt(closedTabs.size - 1)
        createTab(last.url, activate = true, title = last.title, workspaceId = last.workspaceId, privateTab = false)
    }

    private fun renderWebPanes() {
        webSplitContainer.removeAllViews()
        val pair = splitPair
        val splitValid = pair != null &&
            pair.first != pair.second &&
            tabs.any { it.id == pair.first } &&
            tabs.any { it.id == pair.second } &&
            (activeTabId == pair.first || activeTabId == pair.second)

        if (splitValid && pair != null) {
            val left = tabs.first { it.id == pair.first }
            val right = tabs.first { it.id == pair.second }
            if (left.webView == null) mountWebView(left)
            if (right.webView == null) mountWebView(right)
            attachPane(left.webView)
            webSplitContainer.addView(View(this).apply {
                setBackgroundColor(Color.parseColor("#0f1117"))
                layoutParams = LinearLayout.LayoutParams(BrowserDialogs.dp(this@MainActivity, 4), BrowserDialogs.dp(this@MainActivity, 4))
            })
            attachPane(right.webView)
        } else {
            val active = activeTab() ?: return
            if (active.webView == null) mountWebView(active)
            attachPane(active.webView)
        }
    }

    private fun attachPane(wv: WebView?) {
        if (wv == null) return
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        webSplitContainer.addView(wv)
    }

    private fun renderErrorOverlayIfNeeded() {
        val tab = activeTab()
        val hasErr = tab != null && (tab.lastError != null || tab.certError != null)
        if (!hasErr || tab == null) {
            errorOverlay.visibility = View.GONE
            return
        }
        val isCert = tab.certError != null
        errorTitle.text = if (isCert) "Your connection is not private" else "This site can't be reached"
        errorUrl.text = tab.url
        errorDetail.text = tab.certError ?: tab.lastError ?: ""
        errorBackBtn.visibility = if (tab.canGoBack) View.VISIBLE else View.GONE
        errorReloadBtn.visibility = if (isCert) View.GONE else View.VISIBLE
        errorHttpBtn.visibility = if (tab.canContinueOverHttp) View.VISIBLE else View.GONE

        errorBackBtn.setOnClickListener {
            tab.lastError = null
            tab.certError = null
            tab.webView?.goBack()
            renderErrorOverlayIfNeeded()
        }
        errorReloadBtn.setOnClickListener {
            tab.lastError = null
            tab.webView?.reload()
            renderErrorOverlayIfNeeded()
        }
        errorHttpBtn.setOnClickListener {
            val host = UrlUtils.extractHostname(tab.url)
            adblocker.allowHttpFallbackForHost(host)
            val httpUrl = tab.url.replaceFirst(Regex("^https://", RegexOption.IGNORE_CASE), "http://")
            tab.lastError = null
            tab.canContinueOverHttp = false
            tab.url = httpUrl
            tab.isSecure = false
            tab.webView?.loadUrl(httpUrl)
            renderErrorOverlayIfNeeded()
            refreshChrome()
        }
        errorOverlay.visibility = View.VISIBLE
    }

    private fun refreshChrome() {
        val d = BrowserDialogs
        val bgBase = if (privateMode) "#120f1d" else "#0f1117"
        val bgBar = if (privateMode) "#1d1730" else "#1a1e29"
        rootLayout.setBackgroundColor(Color.parseColor(bgBase))
        topHeader.setBackgroundColor(Color.parseColor(bgBase))
        navBar.setBackgroundColor(Color.parseColor(bgBar))
        bottomBar.setBackgroundColor(Color.parseColor(bgBase))
        window.statusBarColor = Color.parseColor(bgBase)
        window.navigationBarColor = Color.parseColor(bgBase)

        workspaceStrip.removeAllViews()
        if (privateMode) {
            workspaceStrip.addView(TextView(this).apply {
                text = "Private"
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#e9d5ff"))
                background = d.roundedBg("#4c1d95", 8f, this@MainActivity)
                setPadding(d.dp(this@MainActivity, 11), d.dp(this@MainActivity, 6), d.dp(this@MainActivity, 11), d.dp(this@MainActivity, 6))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = d.dp(this@MainActivity, 6)
                }
            })
        }

        storage.getWorkspaces().forEach { ws ->
            val selected = ws.id == activeWorkspaceId
            workspaceStrip.addView(TextView(this).apply {
                text = ws.name
                textSize = 12.5f
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(Color.parseColor(if (selected) "#ffffff" else "#cbd5e1"))
                background = d.roundedBg(if (selected) "#334155" else "#161922", 8f, this@MainActivity, if (selected) "#475569" else null)
                setPadding(d.dp(this@MainActivity, 12), d.dp(this@MainActivity, 6), d.dp(this@MainActivity, 12), d.dp(this@MainActivity, 6))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = d.dp(this@MainActivity, 6)
                }
                setOnClickListener { switchWorkspace(ws.id) }
            })
        }

        refreshTabsOnly()
        updateNavStateOnly()
    }

    private fun updateNavStateOnly() {
        val active = activeTab()
        if (active != null && !addressInput.hasFocus()) {
            addressInput.setText(if (OrbitHomePage.isOrbitHomeUrl(active.url)) "" else active.url)
        }
        securityBadge.text = if (active?.isSecure == true) "🔒" else "🔓"
        btnBack.alpha = if (active?.canGoBack == true) 1f else 0.35f
        btnForward.alpha = if (active?.canGoForward == true) 1f else 0.35f
        btnReload.text = if (active?.isLoading == true) "✕" else "↻"
        btnSplit.setTextColor(Color.parseColor(if (splitPair != null) "#34d399" else "#e2e8f0"))
        btnPrivate.setTextColor(Color.parseColor(if (privateMode) "#c084fc" else "#e2e8f0"))

        val bookmarked = active != null && storage.isBookmarked(active.url)
        bookmarkStar.text = if (bookmarked) "★" else "☆"
        bookmarkStar.setTextColor(Color.parseColor(if (bookmarked) "#fbbf24" else "#94a3b8"))
        updateShieldBadge()
    }

    private fun refreshTabsOnly() {
        val d = BrowserDialogs
        tabStrip.removeAllViews()
        var activePillView: View? = null
        val wsTabs = tabs.filter { it.workspaceId == activeWorkspaceId }
        wsTabs.forEach { tab ->
            val isActive = tab.id == activeTabId
            val isSplit = splitPair?.first == tab.id || splitPair?.second == tab.id
            val pillBg = when {
                isActive -> if (tab.isPrivate) "#281f42" else "#1f2737"
                isSplit -> "#0c4a6e"
                else -> "#141824"
            }
            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = d.roundedBg(pillBg, 10f, this@MainActivity, if (isActive) "#38bdf8" else "#232a3a")
                alpha = if (tab.isSleeping) 0.72f else 1f
                setPadding(d.dp(this@MainActivity, 12), d.dp(this@MainActivity, 6), d.dp(this@MainActivity, 4), d.dp(this@MainActivity, 6))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = d.dp(this@MainActivity, 6)
                }
                setOnClickListener { switchTab(tab.id) }
            }
            val labelPrefix = if (tab.isSleeping) "☾ " else ""
            pill.addView(TextView(this).apply {
                text = "$labelPrefix${tab.title}"
                textSize = 13f
                setTypeface(null, if (isActive) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(Color.parseColor(if (isActive) "#ffffff" else "#e2e8f0"))
                maxLines = 1
                maxWidth = d.dp(this@MainActivity, 170)
                ellipsize = TextUtils.TruncateAt.END
            })
            pill.addView(TextView(this).apply {
                text = "✕"
                textSize = 13f
                setTextColor(Color.parseColor("#94a3b8"))
                gravity = Gravity.CENTER
                setPadding(d.dp(this@MainActivity, 10), d.dp(this@MainActivity, 4), d.dp(this@MainActivity, 8), d.dp(this@MainActivity, 4))
                setOnClickListener { closeTab(tab.id) }
            })
            if (isActive) activePillView = pill
            tabStrip.addView(pill)
        }

        tabStrip.addView(TextView(this).apply {
            text = "+ New"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#38bdf8"))
            background = d.roundedBg("#1a202e", 10f, this@MainActivity, "#283247")
            setPadding(d.dp(this@MainActivity, 12), d.dp(this@MainActivity, 7), d.dp(this@MainActivity, 12), d.dp(this@MainActivity, 7))
            setOnClickListener { createTab(OrbitHomePage.ORBIT_HOME_URL, activate = true, title = "Orbit Search", workspaceId = activeWorkspaceId, privateTab = privateMode) }
        })

        if (closedTabs.isNotEmpty()) {
            tabStrip.addView(TextView(this).apply {
                text = "↺"
                textSize = 15f
                setTextColor(Color.parseColor("#cbd5e1"))
                background = d.roundedBg("#1a202e", 10f, this@MainActivity, "#283247")
                setPadding(d.dp(this@MainActivity, 11), d.dp(this@MainActivity, 6), d.dp(this@MainActivity, 11), d.dp(this@MainActivity, 6))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = d.dp(this@MainActivity, 6)
                }
                setOnClickListener { restoreClosedTab() }
            })
        }

        activePillView?.let { targetView ->
            tabScroll.post {
                val scrollX = (targetView.left - d.dp(this, 16)).coerceAtLeast(0)
                tabScroll.smoothScrollTo(scrollX, 0)
            }
        }
    }

    private fun scheduleShieldBadgeUpdate() {
        if (shieldUpdatePending.compareAndSet(false, true)) {
            handler.postDelayed({
                shieldUpdatePending.set(false)
                if (!isFinishing && !isDestroyed) {
                    updateShieldBadge()
                }
            }, 250L)
        }
    }

    private fun updateShieldBadge() {
        val active = activeTab() ?: return
        val host = UrlUtils.extractHostname(active.url)
        val off = host.isNotEmpty() && storage.isAdblockDisabledForHost(host)
        shieldPill.text = if (off) "🛡 Off" else if (active.blockedCount > 0) "🛡 ${active.blockedCount}" else "🛡"
        shieldPill.setTextColor(Color.parseColor(if (off) "#94a3b8" else "#7dd3fc"))
    }

    private fun commitAddress(raw: String) {
        val active = activeTab() ?: return
        suggestionsBox.visibility = View.GONE
        addressInput.clearFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(addressInput.windowToken, 0)

        val settings = storage.getSettings()
        val candidateHost = UrlUtils.extractHostname(raw.trim())
        val useHttps = settings.httpsFirst && !adblocker.isHttpFallbackAllowed(candidateHost)
        val url = UrlUtils.normalizeAddressInput(raw, useHttps)
        active.url = url
        active.isSecure = url.startsWith("https://")
        active.lastError = null
        active.certError = null
        active.canContinueOverHttp = false
        active.blockedCount = 0
        if (active.webView == null) mountWebView(active) else active.webView?.loadUrl(url)
        renderErrorOverlayIfNeeded()
        refreshChrome()
    }

    private fun updateSuggestions(query: String) {
        val items = storage.getSuggestions(query)
        suggestionsBox.removeAllViews()
        if (items.isEmpty()) {
            suggestionsBox.visibility = View.GONE
            return
        }
        suggestionsBox.visibility = View.VISIBLE
        items.forEach { s ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(BrowserDialogs.dp(this@MainActivity, 10), BrowserDialogs.dp(this@MainActivity, 10), BrowserDialogs.dp(this@MainActivity, 10), BrowserDialogs.dp(this@MainActivity, 10))
                setOnClickListener { commitAddress(s.url) }
            }
            row.addView(TextView(this).apply {
                text = (if (s.source == "bookmark") "★ " else "🕒 ") + s.title
                setTextColor(Color.parseColor("#f1f5f9"))
                textSize = 14f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(TextView(this).apply {
                text = s.url
                setTextColor(Color.parseColor("#94a3b8"))
                textSize = 12.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            suggestionsBox.addView(row)
        }
    }

    private fun reloadOrStopActive() {
        val active = activeTab() ?: return
        if (active.isLoading) {
            active.webView?.stopLoading()
        } else {
            active.lastError = null
            active.certError = null
            active.canContinueOverHttp = false
            active.blockedCount = 0
            if (active.webView == null) mountWebView(active) else active.webView?.reload()
            renderErrorOverlayIfNeeded()
        }
    }

    private fun toggleActiveSiteShield() {
        val active = activeTab() ?: return
        val host = UrlUtils.extractHostname(active.url)
        if (host.isEmpty()) return
        storage.toggleAdblockForHost(host)
        active.webView?.reload()
        refreshChrome()
    }

    private fun toggleActiveBookmark() {
        val active = activeTab() ?: return
        if (active.isPrivate) {
            Toast.makeText(this, "Bookmarks are disabled in Private tabs", Toast.LENGTH_SHORT).show()
            return
        }
        storage.toggleBookmark(active.url, active.title)
        refreshChrome()
    }

    private fun toggleSplitView() {
        val active = activeTab() ?: return
        if (splitPair != null) {
            splitPair = null
            renderWebPanes()
            refreshChrome()
            return
        }
        val other = tabs.firstOrNull { it.workspaceId == activeWorkspaceId && it.id != active.id }
        val partnerId = other?.id ?: createTab(OrbitHomePage.ORBIT_HOME_URL, activate = false, title = "Orbit Search", workspaceId = activeWorkspaceId, privateTab = privateMode, mountImmediately = true)
        splitPair = active.id to partnerId
        renderWebPanes()
        refreshChrome()
    }

    private fun togglePrivateNewTab() {
        createTab(OrbitHomePage.ORBIT_HOME_URL, activate = true, title = "Private Tab", workspaceId = activeWorkspaceId, privateTab = !privateMode)
    }

    private fun switchWorkspace(workspaceId: String) {
        activeWorkspaceId = workspaceId
        splitPair = null
        val wsTabs = tabs.filter { it.workspaceId == workspaceId }
        if (wsTabs.isNotEmpty()) {
            switchTab(wsTabs.maxByOrNull { it.lastActiveAt }!!.id)
        } else {
            createTab(OrbitHomePage.ORBIT_HOME_URL, activate = true, title = "Orbit Search", workspaceId = workspaceId, privateTab = false)
        }
    }

    private fun openCommandPalette() {
        BrowserDialogs.showCommandPalette(
            context = this,
            tabs = tabs,
            workspaces = storage.getWorkspaces(),
            isSplitActive = splitPair != null,
            onSwitchTab = { switchTab(it) },
            onAction = { cmd ->
                when (cmd) {
                    "new_tab" -> createTab(OrbitHomePage.ORBIT_HOME_URL, activate = true, title = "Orbit Search")
                    "private_tab" -> createTab(OrbitHomePage.ORBIT_HOME_URL, activate = true, title = "Private Tab", privateTab = true)
                    "split" -> toggleSplitView()
                    "reader" -> openReaderMode()
                    "find" -> {
                        findBar.visibility = View.VISIBLE
                        findInput.requestFocus()
                    }
                    "sleep" -> {
                        val c = sleepInactiveTabs()
                        Toast.makeText(this, "Put $c tab(s) to sleep.", Toast.LENGTH_SHORT).show()
                    }
                    "bookmarks", "history", "downloads", "privacy", "policy" -> openSidePanel(cmd)
                }
            }
        )
    }

    private fun openSidePanel(mode: String) {
        val active = activeTab()
        val host = active?.let { UrlUtils.extractHostname(it.url) } ?: ""
        BrowserDialogs.showPanelDialog(
            context = this,
            initialMode = mode,
            storage = storage,
            activeHost = host,
            activeTabBlockedCount = active?.blockedCount ?: 0,
            activeTabWebView = active?.webView,
            onOpenUrl = { url -> createTab(url, activate = true) },
            onSleepInactive = { sleepInactiveTabs() },
            onSettingsChanged = { refreshChrome() }
        )
    }

    private fun openReaderMode() {
        val wv = activeTab()?.webView ?: return
        val script = """
            (() => {
              const root = document.querySelector('article') || document.querySelector('main') || document.body;
              if (!root) return null;
              const title = (document.querySelector('h1')?.textContent || document.title || '').trim().slice(0, 240);
              const byline = (document.querySelector('meta[name="author"]')?.getAttribute('content') || '').trim().slice(0, 120);
              const siteName = (document.querySelector('meta[property="og:site_name"]')?.getAttribute('content') || location.hostname).trim();
              const blocks = [];
              root.querySelectorAll('h1, h2, h3, p, blockquote, li').forEach(el => {
                if (blocks.length >= 200) return;
                if (el.closest('nav, header, footer, aside')) return;
                const text = (el.textContent || '').replace(/\s+/g, ' ').trim();
                if (!text || (el.tagName === 'P' && text.length < 20)) return;
                const tag = el.tagName.toLowerCase();
                const type = tag === 'h1' ? 'h1' : (tag === 'h2' || tag === 'h3') ? 'h2' : tag === 'blockquote' ? 'quote' : tag === 'li' ? 'li' : 'p';
                blocks.push({ type, text: text.slice(0, 4000) });
              });
              return JSON.stringify({ title, byline, siteName, url: location.href, blocks });
            })()
        """.trimIndent()

        wv.evaluateJavascript(script) { raw ->
            try {
                if (raw == null || raw == "null") return@evaluateJavascript
                val unquoted = JSONObject("{\"v\":$raw}").getString("v")
                val obj = JSONObject(unquoted)
                val arr = obj.getJSONArray("blocks")
                val blocks = mutableListOf<ReaderBlock>()
                for (i in 0 until arr.length()) {
                    val b = arr.getJSONObject(i)
                    blocks.add(ReaderBlock(b.getString("type"), b.getString("text")))
                }
                val article = ReaderArticle(
                    title = obj.optString("title", "Reader Mode"),
                    byline = obj.optString("byline", ""),
                    siteName = obj.optString("siteName", ""),
                    url = obj.optString("url", ""),
                    blocks = blocks
                )
                BrowserDialogs.showReaderDialog(this, article)
            } catch (_: Exception) {
                Toast.makeText(this, "Could not extract article text.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showPermissionPrompt(origin: String, kind: String, callback: (Boolean, Boolean) -> Unit) {
        pendingPermAction?.invoke(false, false)
        pendingPermAction = callback
        permissionText.text = "$origin wants $kind access"
        permissionBar.visibility = View.VISIBLE
    }

    private fun resolvePermission(allow: Boolean, remember: Boolean) {
        permissionBar.visibility = View.GONE
        pendingPermAction?.invoke(allow, remember)
        pendingPermAction = null
    }

    private fun sleepInactiveTabs(): Int {
        var slept = 0
        tabs.forEach { tab ->
            if (tab.id != activeTabId && tab.id != splitPair?.first && tab.id != splitPair?.second && !tab.isSleeping && !tab.isPlayingAudio && tab.webView != null && !tab.isLoading) {
                destroyTabView(tab)
                tab.isSleeping = true
                slept += 1
            }
        }
        if (slept > 0) refreshTabsOnly()
        return slept
    }

    private fun sleepTimedOutTabs() {
        val mins = storage.getSettings().sleepAfterMinutes
        if (mins <= 0) return
        val cutoff = System.currentTimeMillis() - mins * 60_000L
        var slept = 0
        tabs.forEach { tab ->
            if (tab.id != activeTabId && tab.id != splitPair?.first && tab.id != splitPair?.second && !tab.isSleeping && !tab.isPlayingAudio && tab.webView != null && !tab.isLoading && tab.lastActiveAt <= cutoff) {
                destroyTabView(tab)
                tab.isSleeping = true
                slept += 1
            }
        }
        if (slept > 0) refreshTabsOnly()
    }

    private inner class OrbitMediaBridge(private val tab: TabItem) {
        @JavascriptInterface
        fun setPlaying(playing: Boolean) {
            handler.post {
                if (tab.isPlayingAudio != playing) {
                    tab.isPlayingAudio = playing
                    syncBackgroundMediaService()
                }
            }
        }
    }

    private fun destroyTabView(tab: TabItem) {
        tab.isPlayingAudio = false
        val wv = tab.webView ?: return
        wv.keepAliveInBackground = false
        try {
            wv.evaluateJavascript("document.querySelectorAll('video,audio').forEach(m=>{try{m.pause();m.src='';}catch(e){}});", null)
            wv.stopLoading()
            wv.loadUrl("about:blank")
            wv.destroy()
        } catch (_: Exception) {}
        tab.webView = null
    }

    private fun pauseAllTabMedia() {
        tabs.forEach { tab ->
            tab.isPlayingAudio = false
            tab.webView?.evaluateJavascript(
                "document.querySelectorAll('video,audio').forEach(m=>{try{m.pause();}catch(e){}});",
                null
            )
        }
        syncBackgroundMediaService()
    }

    private fun syncBackgroundMediaService() {
        val playingTab = tabs.firstOrNull { it.isPlayingAudio && it.webView != null }
        val serviceIntent = Intent(this, MediaPlaybackService::class.java)
        if (playingTab != null && !isFinishing && !isDestroyed) {
            serviceIntent.putExtra(MediaPlaybackService.EXTRA_TITLE, playingTab.title)
            try {
                ContextCompat.startForegroundService(this, serviceIntent)
            } catch (_: Exception) {}
        } else {
            stopService(serviceIntent)
        }
    }

    companion object {
        private val BACKGROUND_MEDIA_SCRIPT = """
            (() => {
              if (window.__orbitBgMediaGuard) return;
              window.__orbitBgMediaGuard = true;
              const isYoutube = /(?:^|\.)youtube\.com$/.test(location.hostname);
              const isAnyMediaPlaying = () => {
                try {
                  return Array.from(document.querySelectorAll('video, audio')).some(
                    (m) => !m.paused && !m.ended
                  );
                } catch (e) {
                  return false;
                }
              };
              const shouldKeepVisible = () => isYoutube || isAnyMediaPlaying();
              const origHiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'hidden') || Object.getOwnPropertyDescriptor(document, 'hidden');
              const origVisDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState') || Object.getOwnPropertyDescriptor(document, 'visibilityState');
              try {
                Object.defineProperty(document, 'hidden', {
                  get: () => (shouldKeepVisible() ? false : (origHiddenDesc?.get ? origHiddenDesc.get.call(document) : false)),
                  configurable: true
                });
                Object.defineProperty(document, 'visibilityState', {
                  get: () => (shouldKeepVisible() ? 'visible' : (origVisDesc?.get ? origVisDesc.get.call(document) : 'visible')),
                  configurable: true
                });
                Object.defineProperty(document, 'webkitHidden', {
                  get: () => (shouldKeepVisible() ? false : (origHiddenDesc?.get ? origHiddenDesc.get.call(document) : false)),
                  configurable: true
                });
                Object.defineProperty(document, 'webkitVisibilityState', {
                  get: () => (shouldKeepVisible() ? 'visible' : (origVisDesc?.get ? origVisDesc.get.call(document) : 'visible')),
                  configurable: true
                });
              } catch (e) {}
              const blockVis = (e) => {
                if (shouldKeepVisible()) {
                  e.stopImmediatePropagation();
                }
              };
              document.addEventListener('visibilitychange', blockVis, true);
              document.addEventListener('webkitvisibilitychange', blockVis, true);
              const syncState = () => {
                try {
                  if (window.__orbitMediaBridge) {
                    window.__orbitMediaBridge.setPlaying(isAnyMediaPlaying());
                  }
                } catch (e) {}
              };
              ['play', 'playing', 'pause', 'ended', 'emptied'].forEach((evt) => {
                document.addEventListener(evt, () => setTimeout(syncState, 50), true);
              });
              let intervalId = null;
              const ensurePoll = () => {
                if (intervalId !== null) return;
                if (isYoutube || document.querySelector('video, audio')) {
                  intervalId = setInterval(syncState, 2500);
                }
              };
              document.addEventListener('play', ensurePoll, true);
              ensurePoll();
            })();
        """.trimIndent()
    }

    private fun persistSession(async: Boolean = false) {
        val normalTabs = tabs.filter { !it.isPrivate && UrlUtils.isAllowedWebUrl(it.url) }.map {
            SavedSessionTab(it.url, it.title, it.workspaceId, it.id == activeTabId)
        }
        if (async) {
            storage.saveSessionTabsAsync(normalTabs)
        } else {
            storage.saveSessionTabs(normalTabs)
        }
    }

    private fun handleBackPress() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customFullscreenView != null) {
                    exitHtmlFullscreen()
                    return
                }
                if (findBar.visibility == View.VISIBLE) {
                    findBar.visibility = View.GONE
                    activeTab()?.webView?.clearMatches()
                    return
                }
                val wv = activeTab()?.webView
                if (wv != null && wv.canGoBack()) {
                    wv.goBack()
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
    }
}
