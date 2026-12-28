package com.ozara.plus.activities

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.PopupMenu
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.data.BrowserTabSession
import com.example.data.LocalLinkBrowserStore
import com.example.data.OzaraBrowserAdBlocker
import com.example.data.OzaraBrowserDownloadsStore
import com.example.databinding.ActivityBrowserBinding
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.launch

class BrowserActivity : AppCompatActivity() {

    private lateinit var binding: ActivityBrowserBinding
    private val tabs = mutableListOf<BrowserTabSession>()
    private var activeTabIndex = 0
    private var desktopMode = false
    private var adBlockEnabled = true
    private var blockedAdsCount = 0

    private val openSafStorageDoc = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            OzaraUiUtils.showToast(this, "Selected file: ${uri.lastPathSegment}")
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityBrowserBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val startUrl = intent.getStringExtra(EXTRA_OPEN_URL).orEmpty()
            .ifBlank { LocalLinkBrowserStore.DEFAULT_START_URL }
        tabs.add(BrowserTabSession(title = "Tab 1", url = startUrl, urlInput = startUrl))

        configureWebView()
        setupControls()
        loadUrlInActiveTab(startUrl)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.browserWebView.canGoBack()) {
                    binding.browserWebView.goBack()
                } else {
                    finish()
                }
            }
        })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        val s = binding.browserWebView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE

        binding.browserWebView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                binding.browserProgress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                binding.browserProgress.progress = newProgress
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank() && activeTabIndex in tabs.indices) {
                    tabs[activeTabIndex] = tabs[activeTabIndex].copy(title = title.take(24))
                }
            }
        }

        binding.browserWebView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url?.toString().orEmpty()
                val restricted = com.ozara.plus.moderation.OzaraLinkModeration.checkUrl(url)
                if (restricted != null) {
                    return OzaraBrowserAdBlocker.emptyBlockedResponse()
                }
                if (adBlockEnabled && OzaraBrowserAdBlocker.isAdOrTrackerUrl(url)) {
                    blockedAdsCount++
                    runOnUiThread {
                        binding.chipAdBlock.text = "AdBlock ON • $blockedAdsCount blocked"
                    }
                    return OzaraBrowserAdBlocker.emptyBlockedResponse()
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!url.isNullOrBlank()) {
                    binding.etBrowserUrl.setText(url)
                    if (activeTabIndex in tabs.indices) {
                        tabs[activeTabIndex] = tabs[activeTabIndex].copy(url = url, urlInput = url)
                    }
                }
                if (adBlockEnabled) {
                    view?.evaluateJavascript(OzaraBrowserAdBlocker.cosmeticCleanupJs, null)
                }
            }
        }

        binding.browserWebView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            val res = OzaraBrowserDownloadsStore.enqueueDownload(this, url, userAgent, contentDisposition, mimeType)
            res.onSuccess {
                OzaraUiUtils.showToast(this, "Downloading ${it.fileName}")
            }.onFailure {
                OzaraUiUtils.showToast(this, it.message ?: "Download failed")
            }
        }
    }

    private fun setupControls() {
        binding.btnBrowserBack.setOnClickListener {
            if (binding.browserWebView.canGoBack()) binding.browserWebView.goBack() else finish()
        }

        binding.etBrowserUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                loadUrlInActiveTab(binding.etBrowserUrl.text?.toString().orEmpty())
                true
            } else false
        }

        binding.btnTabsCount.setOnClickListener { showOpenTabsDialog() }
        binding.btnStorageAccess.setOnClickListener { showStorageAccessMenu() }
        binding.chipDesktopMode.setOnClickListener { toggleDesktopMode() }
        binding.chipAdBlock.setOnClickListener {
            adBlockEnabled = !adBlockEnabled
            binding.chipAdBlock.text = if (adBlockEnabled) "AdBlock ON • $blockedAdsCount blocked" else "AdBlock OFF"
            binding.browserWebView.reload()
        }
        binding.btnBrowserMore.setOnClickListener { v ->
            val popup = PopupMenu(this, v)
            popup.menu.add(0, 1, 0, "New Tab")
            popup.menu.add(0, 2, 1, if (desktopMode) "Switch to Mobile Site" else "Desktop Mode")
            popup.menu.add(0, 3, 2, if (adBlockEnabled) "Disable AdBlock" else "Enable AdBlock")
            popup.menu.add(0, 4, 3, "Open Device Storage (SAF)")
            popup.menu.add(0, 5, 4, "Downloads Folder")
            popup.menu.add(0, 6, 5, "Reload")
            popup.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> addNewTab()
                    2 -> toggleDesktopMode()
                    3 -> {
                        adBlockEnabled = !adBlockEnabled
                        binding.chipAdBlock.text = if (adBlockEnabled) "AdBlock ON • $blockedAdsCount blocked" else "AdBlock OFF"
                        binding.browserWebView.reload()
                    }
                    4 -> openSafStorageDoc.launch(arrayOf("*/*"))
                    5 -> OzaraBrowserDownloadsStore.openSystemDownloadsFolder(this)
                    6 -> binding.browserWebView.reload()
                }
                true
            }
            popup.show()
        }
    }

    private fun toggleDesktopMode() {
        desktopMode = !desktopMode
        val s = binding.browserWebView.settings
        s.userAgentString = if (desktopMode) {
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
        } else {
            null
        }
        s.useWideViewPort = true
        binding.chipDesktopMode.text = if (desktopMode) "Desktop Mode ON" else "Mobile Mode"
        binding.browserWebView.reload()
    }

    private fun addNewTab() {
        val next = BrowserTabSession(
            title = "New Tab ${tabs.size + 1}",
            url = LocalLinkBrowserStore.DEFAULT_START_URL,
            urlInput = LocalLinkBrowserStore.DEFAULT_START_URL
        )
        tabs.add(next)
        activeTabIndex = tabs.lastIndex
        binding.btnTabsCount.text = tabs.size.toString()
        loadUrlInActiveTab(next.url)
    }

    private fun showOpenTabsDialog() {
        val names = tabs.mapIndexed { i, t ->
            if (i == activeTabIndex) "● ${t.title} (${t.url})" else "${t.title} (${t.url})"
        }.toTypedArray()
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Open Tabs (${tabs.size})")
            .setItems(names) { _, idx ->
                activeTabIndex = idx
                loadUrlInActiveTab(tabs[idx].url)
            }
            .setPositiveButton("New Tab") { _, _ -> addNewTab() }
            .setNeutralButton("Close Current") { _, _ ->
                if (tabs.size > 1) {
                    tabs.removeAt(activeTabIndex)
                    activeTabIndex = (activeTabIndex - 1).coerceAtLeast(0)
                    binding.btnTabsCount.text = tabs.size.toString()
                    loadUrlInActiveTab(tabs[activeTabIndex].url)
                }
            }
            .show()
    }

    private fun showStorageAccessMenu() {
        val downloads = OzaraBrowserDownloadsStore.loadDownloads(this)
        val summary = if (downloads.isEmpty()) {
            "No browser downloads yet. You can open device files via Android SAF or browse to download."
        } else {
            downloads.take(6).joinToString("\n") { "• ${it.fileName}" }
        }
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Storage Access & Downloads")
            .setMessage(summary)
            .setPositiveButton("Open Device File") { _, _ -> openSafStorageDoc.launch(arrayOf("*/*")) }
            .setNeutralButton("Downloads Folder") { _, _ ->
                OzaraBrowserDownloadsStore.openSystemDownloadsFolder(this)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun loadUrlInActiveTab(raw: String) {
        val clean = LocalLinkBrowserStore.normalizeUrl(raw)
        if (clean.isNotBlank()) {
            val restricted = com.ozara.plus.moderation.OzaraLinkModeration.checkUrl(clean)
            if (restricted != null) {
                lifecycleScope.launch {
                    com.ozara.plus.moderation.OzaraLinkModeration.recordBlockedHit(
                        this@BrowserActivity,
                        clean,
                        "BROWSER",
                        restricted
                    )
                }
                AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
                    .setTitle(
                        if (restricted.status == com.ozara.plus.moderation.LinkModerationStatus.BLOCKED)
                            "Link Blocked"
                        else
                            "Link Suspended"
                    )
                    .setMessage(restricted.reason.ifBlank { "This link is restricted by OZARA+ administrator." })
                    .setPositiveButton("OK", null)
                    .show()
                return
            }
            binding.etBrowserUrl.setText(clean)
            if (activeTabIndex in tabs.indices) {
                tabs[activeTabIndex] = tabs[activeTabIndex].copy(url = clean, urlInput = clean)
            }
            binding.btnTabsCount.text = tabs.size.toString()
            binding.browserWebView.loadUrl(clean)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        binding.browserWebView.destroy()
    }

    companion object {
        const val EXTRA_OPEN_URL = "extra_open_url"
    }
}
