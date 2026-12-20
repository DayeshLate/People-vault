package com.example.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.data.local.PersonDocumentEntity
import com.example.data.local.PersonWithDocuments
import com.example.domain.scraper.MahabhulekhJsBridge
import com.example.domain.scraper.MahabhulekhWebScraper
import com.example.domain.scraper.PortalTarget
import com.example.domain.scraper.ScrapeInspectionResult
import com.example.ui.viewmodel.VaultViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun MahabhulekhPortalView(
    record: PersonWithDocuments,
    initialPortal: PortalTarget,
    viewModel: VaultViewModel,
    onSavedExtract: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentRecord by rememberUpdatedState(record)

    var activePortal by remember(initialPortal) { mutableStateOf(initialPortal) }
    var targetCategory by remember { mutableStateOf(PersonDocumentEntity.CATEGORY_7_12) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var currentUrl by remember(initialPortal) { mutableStateOf(initialPortal.homeUrl) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var statusBanner by remember {
        mutableStateOf(context.getString(R.string.portal_loading, initialPortal.title))
    }
    var scrapeInspection by remember { mutableStateOf(ScrapeInspectionResult()) }
    val autoFillOnLoad by remember { mutableStateOf(true) }
    var isCapturing by remember { mutableStateOf(false) }

    var webViewInstanceKey by remember { mutableIntStateOf(0) }
    var useSoftwareLayer by remember { mutableStateOf(false) }
    var rendererCrashCount by remember { mutableIntStateOf(0) }
    var rendererFailedState by remember { mutableStateOf(false) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val latestCategory by rememberUpdatedState(targetCategory)
    val latestInspection by rememberUpdatedState(scrapeInspection)
    val latestAutoFill by rememberUpdatedState(autoFillOnLoad)
    val latestIsCapturing by rememberUpdatedState(isCapturing)
    val latestPortal by rememberUpdatedState(activePortal)
    val latestOnSavedExtract by rememberUpdatedState(onSavedExtract)

    val jsBridge: MahabhulekhJsBridge = remember {
        MahabhulekhJsBridge(
            onAutoFillStatus = { msg ->
                scope.launch {
                    statusBanner = msg
                }
            },
            onScrapeInspection = { result ->
                scope.launch {
                    scrapeInspection = result
                    if (result.statusMessage.isNotBlank()) {
                        statusBanner = result.statusMessage
                    }
                }
            },
            onCapturedBlobBase64 = { base64, mime, fileName ->
                scope.launch {
                    val rec = currentRecord
                    val navigateAfter = latestIsCapturing
                    val cat = if (fileName.contains("8a", ignoreCase = true)) {
                        PersonDocumentEntity.CATEGORY_8_A
                    } else if (latestInspection.hasExtract) {
                        latestInspection.detectedCategory
                    } else {
                        latestCategory
                    }
                    viewModel.saveCapturedPortalBlob(
                        record = rec,
                        base64Data = base64,
                        mimeType = mime,
                        suggestedFileName = fileName,
                        category = cat,
                        referenceNumber = latestInspection.referenceNumber,
                        onSaved = {
                            if (navigateAfter) {
                                isCapturing = false
                                latestOnSavedExtract()
                            }
                        },
                    )
                    statusBanner = context.getString(R.string.portal_saved_pdf)
                }
            },
            onCaptureReadyCallback = { payload ->
                scope.launch {
                    if (payload.mode == "pdf") {
                        scrapeInspection = scrapeInspection.copy(
                            hasExtract = true,
                            detectedCategory = payload.detectedCategory,
                            referenceNumber = payload.referenceNumber.ifBlank { scrapeInspection.referenceNumber },
                        )
                        statusBanner = context.getString(R.string.portal_saving_pdf)
                        return@launch
                    }

                    val web = webViewRef
                    if (web == null) {
                        isCapturing = false
                        return@launch
                    }

                    val resolvedCat = payload.detectedCategory
                    val resolvedRef = payload.referenceNumber.ifBlank { latestInspection.referenceNumber }
                    scrapeInspection = scrapeInspection.copy(
                        hasExtract = true,
                        detectedCategory = resolvedCat,
                        referenceNumber = resolvedRef,
                    )

                    web.postDelayed({
                        val bitmap = runCatching {
                            captureWebViewContentBitmap(
                                webView = web,
                                cssWidthHint = payload.contentWidth,
                                cssHeightHint = payload.contentHeight,
                            )
                        }.getOrNull()
                        runCatching {
                            web.evaluateJavascript(MahabhulekhWebScraper.buildRestoreAfterCaptureScript(), null)
                        }
                        isCapturing = false
                        if (bitmap != null) {
                            viewModel.saveScrapedWebExtractBitmapAsPdf(
                                record = currentRecord,
                                bitmap = bitmap,
                                category = resolvedCat,
                                referenceNumber = resolvedRef,
                                sourcePortalName = latestPortal.title,
                                preferLandscape = payload.preferLandscape,
                                onSaved = { latestOnSavedExtract() },
                            )
                        } else {
                            statusBanner = context.getString(R.string.portal_capture_error)
                        }
                    }, 340L)
                }
            },
        )
    }

    // Safety fallback if capture callback never returns (e.g., blocked cross-origin frame)
    LaunchedEffect(isCapturing) {
        if (!isCapturing) return@LaunchedEffect
        delay(5500L)
        if (!isCapturing) return@LaunchedEffect
        val web = webViewRef
        if (web != null) {
            val bitmap = runCatching { captureWebViewContentBitmap(web) }.getOrNull()
            runCatching {
                web.evaluateJavascript(MahabhulekhWebScraper.buildRestoreAfterCaptureScript(), null)
            }
            isCapturing = false
            if (bitmap != null) {
                val resolvedCat = if (latestInspection.hasExtract) latestInspection.detectedCategory else latestCategory
                viewModel.saveScrapedWebExtractBitmapAsPdf(
                    record = currentRecord,
                    bitmap = bitmap,
                    category = resolvedCat,
                    referenceNumber = latestInspection.referenceNumber,
                    sourcePortalName = latestPortal.title,
                    preferLandscape = false,
                    onSaved = { latestOnSavedExtract() },
                )
            } else {
                statusBanner = context.getString(R.string.portal_still_loading)
            }
        } else {
            isCapturing = false
        }
    }

    BackHandler(enabled = canGoBack && !rendererFailedState) {
        webViewRef?.goBack()
    }

    DisposableEffect(webViewInstanceKey) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                removeJavascriptInterface("MahabhulekhBridge")
                destroy()
            }
            webViewRef = null
        }
    }

    LaunchedEffect(activePortal) {
        val web = webViewRef ?: return@LaunchedEffect
        val targetUrl = activePortal.homeUrl
        if (currentUrl != targetUrl && web.url != targetUrl) {
            currentUrl = targetUrl
            statusBanner = context.getString(R.string.portal_loading, activePortal.title)
            web.loadUrl(targetUrl)
        }
    }

    LaunchedEffect(
        webViewRef,
        targetCategory,
        currentRecord.person.id,
        currentRecord.person.district,
        currentRecord.person.taluka,
        currentRecord.person.village,
        currentRecord.person.name,
        currentRecord.person.phoneNumber,
    ) {
        val web = webViewRef ?: return@LaunchedEffect
        if (latestAutoFill) {
            web.evaluateJavascript(
                MahabhulekhWebScraper.buildAutoFillScript(
                    person = currentRecord.person,
                    targetCategory = targetCategory,
                    resetState = true,
                ),
                null,
            )
        }
    }

    val isKeyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    Column(modifier = modifier.fillMaxSize()) {
        // Portal & Scrape Controls Header (auto-compacts while keyboard is open so CAPTCHA stays visible)
        if (!isKeyboardOpen) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                // Row 1: Portal Switcher + 7/12 vs 8A mode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = activePortal == PortalTarget.MAHABHULEKH,
                        onClick = {
                            rendererFailedState = false
                            activePortal = PortalTarget.MAHABHULEKH
                            currentUrl = PortalTarget.MAHABHULEKH.homeUrl
                            statusBanner = context.getString(R.string.portal_loading_mahabhulekh)
                            webViewRef?.apply {
                                evaluateJavascript(
                                    MahabhulekhWebScraper.buildAutoFillScript(currentRecord.person, latestCategory, resetState = true),
                                    null,
                                )
                                loadUrl(PortalTarget.MAHABHULEKH.homeUrl)
                            }
                        },
                        leadingIcon = {
                            Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(stringResource(R.string.land_portal_mahabhulekh)) },
                        modifier = Modifier.testTag("portal_tab_mahabhulekh"),
                    )
                    FilterChip(
                        selected = activePortal == PortalTarget.DIGITAL_SATBARA,
                        onClick = {
                            rendererFailedState = false
                            activePortal = PortalTarget.DIGITAL_SATBARA
                            currentUrl = PortalTarget.DIGITAL_SATBARA.homeUrl
                            statusBanner = context.getString(R.string.portal_loading_digital_satbara)
                            webViewRef?.apply {
                                evaluateJavascript(
                                    MahabhulekhWebScraper.buildAutoFillScript(currentRecord.person, latestCategory, resetState = true),
                                    null,
                                )
                                loadUrl(PortalTarget.DIGITAL_SATBARA.homeUrl)
                            }
                        },
                        leadingIcon = {
                            Icon(Icons.Default.TravelExplore, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(stringResource(R.string.land_portal_digital_satbara)) },
                        modifier = Modifier.testTag("portal_tab_digital_satbara"),
                    )
                    FilterChip(
                        selected = targetCategory == PersonDocumentEntity.CATEGORY_7_12,
                        onClick = {
                            targetCategory = PersonDocumentEntity.CATEGORY_7_12
                            webViewRef?.evaluateJavascript(
                                MahabhulekhWebScraper.buildAutoFillScript(currentRecord.person, PersonDocumentEntity.CATEGORY_7_12, resetState = true),
                                null,
                            )
                        },
                        label = { Text(stringResource(R.string.common_712)) },
                        modifier = Modifier.testTag("scraper_mode_712"),
                    )
                    FilterChip(
                        selected = targetCategory == PersonDocumentEntity.CATEGORY_8_A,
                        onClick = {
                            targetCategory = PersonDocumentEntity.CATEGORY_8_A
                            webViewRef?.evaluateJavascript(
                                MahabhulekhWebScraper.buildAutoFillScript(currentRecord.person, PersonDocumentEntity.CATEGORY_8_A, resetState = true),
                                null,
                            )
                        },
                        label = { Text(stringResource(R.string.common_8a)) },
                        modifier = Modifier.testTag("scraper_mode_8a"),
                    )
                }

                // Row 2: Scrape & Save + Browser Nav
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            val web = webViewRef ?: return@Button
                            if (isCapturing) return@Button
                            isCapturing = true
                            statusBanner = context.getString(R.string.portal_preparing_extract)
                            web.evaluateJavascript(
                                MahabhulekhWebScraper.buildPrepareExtractForCaptureScript(targetCategory),
                                null,
                            )
                        },
                        enabled = !rendererFailedState && !isCapturing,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("scraper_capture_save_btn"),
                    ) {
                        Icon(Icons.Default.DownloadDone, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (isCapturing) stringResource(R.string.portal_saving)
                            else stringResource(R.string.portal_scrape_and_save),
                            maxLines = 1,
                        )
                    }

                    IconButton(
                        onClick = { webViewRef?.goBack() },
                        enabled = canGoBack && !rendererFailedState,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.portal_back_cd))
                    }
                    IconButton(
                        onClick = { webViewRef?.goForward() },
                        enabled = canGoForward && !rendererFailedState,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = stringResource(R.string.portal_forward_cd))
                    }
                    IconButton(
                        onClick = {
                            if (rendererFailedState) {
                                rendererFailedState = false
                                rendererCrashCount = 0
                                webViewInstanceKey++
                            } else if (activePortal == PortalTarget.MAHABHULEKH) {
                                currentUrl = PortalTarget.MAHABHULEKH.konkanUrl
                                statusBanner = context.getString(R.string.portal_loading_mahabhulekh)
                                webViewRef?.apply {
                                    evaluateJavascript(
                                        MahabhulekhWebScraper.buildAutoFillScript(currentRecord.person, latestCategory, resetState = true),
                                        null,
                                    )
                                    loadUrl(PortalTarget.MAHABHULEKH.konkanUrl)
                                }
                            } else {
                                statusBanner = context.getString(R.string.portal_reloading)
                                webViewRef?.reload()
                            }
                        },
                    ) {
                        Icon(
                            if (activePortal == PortalTarget.MAHABHULEKH && !rendererFailedState) Icons.Default.Home else Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.portal_home_reload_cd),
                        )
                    }
                }

                // Live Scraper Status Banner
                Surface(
                    color = if (scrapeInspection.hasExtract) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLowest
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = statusBanner,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (scrapeInspection.hasExtract) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // Scraped Village Results Quick Picker
                if (scrapeInspection.scrapedMatches.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        scrapeInspection.scrapedMatches.forEach { item ->
                            AssistChip(
                                onClick = {
                                    val qHint = JSONObject.quote(item.elementHint)
                                    val qVal = JSONObject.quote(item.value)
                                    val selectJs = """
                                        (function() {
                                            var hint = $qHint;
                                            var val = $qVal;
                                            if (hint.indexOf('row_') === 0) {
                                                var idx = parseInt(hint.substring(4), 10);
                                                var rows = document.querySelectorAll('table tr');
                                                var row = rows[idx];
                                                if (row) {
                                                    var clickEl = row.querySelector('a, input[type="radio"], button');
                                                    if (clickEl) { clickEl.click(); }
                                                }
                                            } else {
                                                var sel = document.getElementById(hint) || document.getElementsByName(hint)[0];
                                                if (sel) {
                                                    sel.value = val;
                                                    sel.dispatchEvent(new Event('change', { bubbles: true }));
                                                }
                                            }
                                        })();
                                    """.trimIndent()
                                    webViewRef?.evaluateJavascript(selectJs, null)
                                },
                                label = { Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                }
            }
            }
        }

        if (loadProgress in 1..99 && !rendererFailedState) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp),
            )
        }

        // Embedded Hardened Portal WebView with Renderer Crash Recovery
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (rendererFailedState) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                Icons.Default.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(40.dp),
                            )
                            Text(
                                text = stringResource(R.string.portal_reset),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Button(
                                onClick = {
                                    rendererFailedState = false
                                    rendererCrashCount = 0
                                    useSoftwareLayer = true
                                    webViewInstanceKey++
                                },
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.portal_reload))
                            }
                        }
                    }
                }
            } else {
                key(webViewInstanceKey) {
                    val startUrl = remember(webViewInstanceKey) {
                        if (MahabhulekhWebScraper.isAllowedPortalUri(Uri.parse(currentUrl))) {
                            currentUrl
                        } else {
                            activePortal.homeUrl
                        }
                    }
                    AndroidView(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("mahabhulekh_webview"),
                        factory = { ctx ->
                            runCatching { WebView.enableSlowWholeDocumentDraw() }
                            WebView(ctx).apply {
                                isFocusable = true
                                isFocusableInTouchMode = true
                                isNestedScrollingEnabled = true
                                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                                if (useSoftwareLayer) {
                                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                }
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
                                }

                                val cookieManager = CookieManager.getInstance()
                                cookieManager.setAcceptCookie(true)
                                cookieManager.setAcceptThirdPartyCookies(this, false)

                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    @Suppress("DEPRECATION")
                                    allowFileAccessFromFileURLs = false
                                    @Suppress("DEPRECATION")
                                    allowUniversalAccessFromFileURLs = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        // Avoid unseeded Chromium SafeBrowsing/Variations checks on emulators
                                        safeBrowsingEnabled = false
                                    }
                                    loadWithOverviewMode = true
                                    useWideViewPort = true
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                    setSupportMultipleWindows(false)
                                    javaScriptCanOpenWindowsAutomatically = true
                                }

                                addJavascriptInterface(jsBridge, "MahabhulekhBridge")

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
                                    }
                                }

                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): Boolean {
                                        val uri = request?.url
                                        if (!MahabhulekhWebScraper.isAllowedPortalUri(uri)) {
                                            statusBanner = context.getString(R.string.portal_blocked_nav)
                                            return true
                                        }
                                        return false
                                    }

                                    override fun onPageCommitVisible(view: WebView?, url: String?) {
                                        super.onPageCommitVisible(view, url)
                                        val web = view ?: return
                                        if (latestAutoFill) {
                                            web.evaluateJavascript(
                                                MahabhulekhWebScraper.buildAutoFillScript(
                                                    person = currentRecord.person,
                                                    targetCategory = latestCategory,
                                                    resetState = true,
                                                ),
                                                null,
                                            )
                                        }
                                    }

                                    override fun doUpdateVisitedHistory(
                                        view: WebView?,
                                        url: String?,
                                        isReload: Boolean,
                                    ) {
                                        super.doUpdateVisitedHistory(view, url, isReload)
                                        val web = view ?: return
                                        if (!url.isNullOrBlank() && (isReload || url != currentUrl)) {
                                            currentUrl = url
                                            canGoBack = web.canGoBack()
                                            canGoForward = web.canGoForward()
                                            if (latestAutoFill) {
                                                web.postDelayed({
                                                    if (latestAutoFill) {
                                                        web.evaluateJavascript(
                                                            MahabhulekhWebScraper.buildAutoFillScript(
                                                                person = currentRecord.person,
                                                                targetCategory = latestCategory,
                                                                resetState = true,
                                                            ),
                                                            null,
                                                        )
                                                    }
                                                }, 450L)
                                            }
                                        }
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        val web = view ?: return
                                        currentUrl = url ?: currentUrl
                                        canGoBack = web.canGoBack()
                                        canGoForward = web.canGoForward()

                                        web.evaluateJavascript(MahabhulekhWebScraper.buildBlobCaptureHookScript(), null)
                                        if (latestAutoFill) {
                                            web.evaluateJavascript(
                                                MahabhulekhWebScraper.buildAutoFillScript(
                                                    person = currentRecord.person,
                                                    targetCategory = latestCategory,
                                                    resetState = true,
                                                ),
                                                null,
                                            )
                                            // Second pass shortly after for client-side/redirected portals
                                            web.postDelayed({
                                                if (latestAutoFill) {
                                                    web.evaluateJavascript(
                                                        MahabhulekhWebScraper.buildAutoFillScript(
                                                            person = currentRecord.person,
                                                            targetCategory = latestCategory,
                                                            resetState = false,
                                                        ),
                                                        null,
                                                    )
                                                }
                                            }, 1200L)
                                        }
                                        web.evaluateJavascript(MahabhulekhWebScraper.buildScrapeInspectionScript(), null)
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?,
                                    ) {
                                        super.onReceivedError(view, request, error)
                                        if (request?.isForMainFrame == true) {
                                            val desc = error?.description?.toString().orEmpty()
                                            statusBanner = if (desc.isNotBlank()) {
                                                context.getString(R.string.portal_load_error, desc)
                                            } else {
                                                context.getString(R.string.portal_unreachable, activePortal.title)
                                            }
                                        }
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?,
                                    ): Boolean {
                                        // Cleanly destroy the crashed renderer WebView and recover automatically
                                        webViewRef = null
                                        runCatching {
                                            view?.stopLoading()
                                            view?.removeJavascriptInterface("MahabhulekhBridge")
                                            view?.destroy()
                                        }
                                        scope.launch {
                                            val nextCrashes = rendererCrashCount + 1
                                            rendererCrashCount = nextCrashes
                                            if (nextCrashes <= 2) {
                                                useSoftwareLayer = true
                                                statusBanner = context.getString(R.string.portal_recovering)
                                                webViewInstanceKey++
                                            } else {
                                                rendererFailedState = true
                                                statusBanner = context.getString(R.string.portal_renderer_stopped)
                                            }
                                        }
                                        return true
                                    }
                                }

                                setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                                    if (url.startsWith("blob:", ignoreCase = true)) {
                                        val qBlob = JSONObject.quote(url)
                                        evaluateJavascript(
                                            """
                                            (function() {
                                                var b = window.__rvBlobRegistry && window.__rvBlobRegistry[$qBlob];
                                                if (b) {
                                                    var r = new FileReader();
                                                    r.onloadend = function() {
                                                        var res = r.result || '';
                                                        var idx = res.indexOf(',');
                                                        if (idx > -1 && window.MahabhulekhBridge) {
                                                            window.MahabhulekhBridge.receiveBlobData(res.substring(idx + 1), b.type || 'application/pdf', 'portal_extract.pdf');
                                                        }
                                                    };
                                                    r.readAsDataURL(b);
                                                }
                                            })();
                                            """.trimIndent(),
                                            null,
                                        )
                                    } else if (MahabhulekhWebScraper.isAllowedPortalUri(Uri.parse(url))) {
                                        viewModel.downloadPortalUrlToPersonDocuments(
                                            record = currentRecord,
                                            urlString = url,
                                            userAgent = userAgent,
                                            contentDisposition = contentDisposition,
                                            mimeTypeHint = mimeType,
                                            category = latestCategory,
                                            referenceNumber = latestInspection.referenceNumber,
                                        )
                                    } else {
                                        statusBanner = context.getString(R.string.portal_blocked_download)
                                    }
                                }

                                loadUrl(startUrl)
                                webViewRef = this
                            }
                        },
                    )
                }
            }
        }
    }
}

private fun captureWebViewContentBitmap(
    webView: WebView,
    cssWidthHint: Int = 0,
    cssHeightHint: Int = 0,
): Bitmap? {
    val widthPx = webView.width
    val viewHeightPx = webView.height
    if (widthPx <= 0 || viewHeightPx <= 0) return null

    @Suppress("DEPRECATION")
    val currentScale = webView.scale.takeIf { it > 0.1f } ?: webView.resources.displayMetrics.density
    val density = webView.resources.displayMetrics.density.coerceAtLeast(1f)

    @Suppress("DEPRECATION")
    val domHeightPx = (webView.contentHeight * currentScale).toInt()
    val hintHeightPx = if (cssHeightHint > 0) (cssHeightHint * density).toInt() else 0
    val rawContentHeight = maxOf(domHeightPx, hintHeightPx, viewHeightPx)

    val maxTotalWidth = 1600f
    val downScale = (maxTotalWidth / widthPx.toFloat()).coerceAtMost(1f)
    val maxBitmapHeight = 8000
    val safeContentHeight = rawContentHeight.coerceIn(
        viewHeightPx,
        (maxBitmapHeight / downScale).toInt().coerceAtLeast(viewHeightPx),
    )

    val outWidth = (widthPx * downScale).toInt().coerceAtLeast(320)
    val outHeight = (safeContentHeight * downScale).toInt().coerceIn(240, maxBitmapHeight)

    val origScrollX = webView.scrollX
    val origScrollY = webView.scrollY

    return runCatching {
        val bitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.RGB_565)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val maxScrollY = (safeContentHeight - viewHeightPx).coerceAtLeast(0)
        var y = 0
        while (true) {
            val targetY = y.coerceAtMost(maxScrollY)
            webView.scrollTo(0, targetY)
            canvas.save()
            canvas.scale(downScale, downScale)
            canvas.clipRect(0f, targetY.toFloat(), widthPx.toFloat(), (targetY + viewHeightPx).toFloat())
            canvas.translate(0f, targetY.toFloat())
            webView.draw(canvas)
            canvas.restore()
            if (targetY >= maxScrollY) break
            y += viewHeightPx
        }
        webView.scrollTo(origScrollX, origScrollY)
        bitmap
    }.onFailure {
        webView.scrollTo(origScrollX, origScrollY)
    }.getOrNull()
}
