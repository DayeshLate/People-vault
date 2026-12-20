package com.example.domain.scraper

import android.net.Uri
import android.webkit.JavascriptInterface
import com.example.data.local.PersonDocumentEntity
import com.example.data.local.PersonEntity
import org.json.JSONArray
import org.json.JSONObject

enum class PortalTarget(val title: String, val homeUrl: String, val konkanUrl: String) {
    MAHABHULEKH(
        title = "Mahabhulekh",
        homeUrl = "https://bhulekh.mahabhumi.gov.in/",
        konkanUrl = "https://bhulekh.mahabhumi.gov.in/Konkan/Home.aspx",
    ),
    DIGITAL_SATBARA(
        title = "Digital Satbara",
        homeUrl = "https://digitalsatbara.mahabhumi.gov.in/dslr",
        konkanUrl = "https://digitalsatbara.mahabhumi.gov.in/dslr",
    ),
}

data class ScrapeInspectionResult(
    val hasExtract: Boolean = false,
    val detectedCategory: String = PersonDocumentEntity.CATEGORY_7_12,
    val referenceNumber: String = "",
    val statusMessage: String = "",
    val scrapedMatches: List<ScrapedMatchItem> = emptyList(),
)

data class ScrapedMatchItem(
    val label: String,
    val value: String,
    val elementHint: String,
)

data class CaptureReadyPayload(
    val mode: String = "html", // "pdf" or "html"
    val detectedCategory: String = PersonDocumentEntity.CATEGORY_7_12,
    val referenceNumber: String = "",
    val contentWidth: Int = 0,
    val contentHeight: Int = 0,
    val preferLandscape: Boolean = false,
)

class MahabhulekhJsBridge(
    private val onAutoFillStatus: (String) -> Unit,
    private val onScrapeInspection: (ScrapeInspectionResult) -> Unit,
    private val onCapturedBlobBase64: (base64Data: String, mimeType: String, fileName: String) -> Unit,
    private val onCaptureReadyCallback: (CaptureReadyPayload) -> Unit = {},
) {
    @JavascriptInterface
    fun reportAutoFillStatus(message: String?) {
        val clean = message?.trim().orEmpty().take(180)
        if (clean.isNotEmpty()) {
            onAutoFillStatus(clean)
        }
    }

    @JavascriptInterface
    fun reportScrapeResult(jsonPayload: String?) {
        if (jsonPayload.isNullOrBlank() || jsonPayload.length > 100_000) return
        runCatching {
            val obj = JSONObject(jsonPayload)
            val hasExtract = obj.optBoolean("hasExtract", false)
            val rawCategory = obj.optString("detectedCategory", PersonDocumentEntity.CATEGORY_7_12)
            val category = if (rawCategory == PersonDocumentEntity.CATEGORY_8_A) {
                PersonDocumentEntity.CATEGORY_8_A
            } else {
                PersonDocumentEntity.CATEGORY_7_12
            }
            val refNo = obj.optString("referenceNumber", "").trim().take(60)
            val status = obj.optString("statusMessage", "").trim().take(180)
            val matchesArray = obj.optJSONArray("matches") ?: JSONArray()
            val matches = buildList {
                for (i in 0 until matchesArray.length().coerceAtMost(40)) {
                    val item = matchesArray.optJSONObject(i) ?: continue
                    val label = item.optString("label", "").trim().take(120)
                    val value = item.optString("value", "").trim().take(120)
                    val hint = item.optString("hint", "").trim().take(60)
                    if (label.isNotBlank()) {
                        add(ScrapedMatchItem(label = label, value = value, elementHint = hint))
                    }
                }
            }
            onScrapeInspection(
                ScrapeInspectionResult(
                    hasExtract = hasExtract,
                    detectedCategory = category,
                    referenceNumber = refNo,
                    statusMessage = status,
                    scrapedMatches = matches,
                )
            )
        }
    }

    @JavascriptInterface
    fun receiveBlobData(base64Payload: String?, mimeType: String?, fileName: String?) {
        if (base64Payload.isNullOrBlank()) return
        // Cap base64 payload (~15MB decoded max) to protect memory
        if (base64Payload.length > 21_000_000) return
        val cleanMime = (mimeType ?: "application/pdf")
            .substringBefore(';')
            .trim()
            .lowercase()
        val allowedMime = cleanMime == "application/pdf" || cleanMime.startsWith("image/")
        if (!allowedMime) return
        val cleanName = (fileName ?: "extract").replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80)
        onCapturedBlobBase64(base64Payload, cleanMime, cleanName)
    }

    @JavascriptInterface
    fun onCaptureReady(jsonPayload: String?) {
        if (jsonPayload.isNullOrBlank() || jsonPayload.length > 20_000) return
        runCatching {
            val obj = JSONObject(jsonPayload)
            val mode = obj.optString("mode", "html").lowercase()
            val rawCat = obj.optString("detectedCategory", PersonDocumentEntity.CATEGORY_7_12)
            val cat = if (rawCat == PersonDocumentEntity.CATEGORY_8_A) {
                PersonDocumentEntity.CATEGORY_8_A
            } else {
                PersonDocumentEntity.CATEGORY_7_12
            }
            val refNo = obj.optString("referenceNumber", "").trim().take(60)
            val width = obj.optInt("contentWidth", 0).coerceIn(0, 4000)
            val height = obj.optInt("contentHeight", 0).coerceIn(0, 12000)
            val landscape = obj.optBoolean("preferLandscape", false)
            onCaptureReadyCallback(
                CaptureReadyPayload(
                    mode = mode,
                    detectedCategory = cat,
                    referenceNumber = refNo,
                    contentWidth = width,
                    contentHeight = height,
                    preferLandscape = landscape,
                )
            )
        }
    }
}

object MahabhulekhWebScraper {

    private val allowedHostSuffixes = listOf(
        "bhulekh.mahabhumi.gov.in",
        "digitalsatbara.mahabhumi.gov.in",
        "mahabhumi.gov.in",
        "maharashtra.gov.in",
    )

    fun isAllowedPortalUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "https") return false
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
        return allowedHostSuffixes.any { allowed ->
            host == allowed || host.endsWith(".$allowed")
        }
    }

    /**
     * Installs hooks on fetch/XHR/a[download] blob URLs so generated PDFs inside the portal
     * are captured directly by the Android app without losing session state.
     */
    fun buildBlobCaptureHookScript(): String = """
        (function() {
            if (window.__rvBlobHookInstalled) return;
            window.__rvBlobHookInstalled = true;

            function sendBlob(blob, filename) {
                try {
                    if (!blob || blob.size > 15 * 1024 * 1024) return;
                    var mime = (blob.type || 'application/pdf').toLowerCase();
                    if (mime.indexOf('pdf') === -1 && mime.indexOf('image/') !== 0) return;
                    var reader = new FileReader();
                    reader.onloadend = function() {
                        var res = reader.result || '';
                        var comma = res.indexOf(',');
                        if (comma > -1 && window.MahabhulekhBridge) {
                            window.MahabhulekhBridge.receiveBlobData(
                                res.substring(comma + 1),
                                mime,
                                filename || 'mahabhulekh_extract.pdf'
                            );
                        }
                    };
                    reader.readAsDataURL(blob);
                } catch (e) {}
            }

            window.__rvBlobRegistry = window.__rvBlobRegistry || {};
            window.__rvLastPdfBlob = window.__rvLastPdfBlob || null;
            window.__rvLastPdfDataUrl = window.__rvLastPdfDataUrl || null;

            function rememberPdfBlob(blob) {
                if (!blob || blob.size <= 500) return;
                window.__rvLastPdfBlob = blob;
            }

            var origCreateObjectURL = URL.createObjectURL;
            URL.createObjectURL = function(obj) {
                var url = origCreateObjectURL.call(URL, obj);
                try {
                    if (obj && obj instanceof Blob) {
                        window.__rvBlobRegistry[url] = obj;
                        var t = (obj.type || '').toLowerCase();
                        if (t.indexOf('pdf') !== -1) {
                            rememberPdfBlob(obj);
                        }
                    }
                } catch (e) {}
                return url;
            };

            // Intercept fetch() PDF responses
            if (window.fetch) {
                var origFetch = window.fetch;
                window.fetch = function() {
                    return origFetch.apply(this, arguments).then(function(resp) {
                        try {
                            var ct = (resp.headers && resp.headers.get('content-type') || '').toLowerCase();
                            if (ct.indexOf('application/pdf') !== -1) {
                                resp.clone().blob().then(function(b) {
                                    rememberPdfBlob(b);
                                }).catch(function() {});
                            }
                        } catch (e) {}
                        return resp;
                    });
                };
            }

            // Intercept XHR PDF / base64 PDF responses
            try {
                var origOpen = XMLHttpRequest.prototype.open;
                var origSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open = function(method, url) {
                    this.__rvUrl = url || '';
                    return origOpen.apply(this, arguments);
                };
                XMLHttpRequest.prototype.send = function() {
                    var xhr = this;
                    xhr.addEventListener('load', function() {
                        try {
                            var ct = (xhr.getResponseHeader('content-type') || '').toLowerCase();
                            if (ct.indexOf('application/pdf') !== -1 && xhr.response instanceof Blob) {
                                rememberPdfBlob(xhr.response);
                            } else if (xhr.responseType === '' || xhr.responseType === 'text') {
                                var txt = xhr.responseText || '';
                                if (txt.indexOf('data:application/pdf;base64,') !== -1) {
                                    var m = txt.match(/data:application\/pdf;base64,[A-Za-z0-9+\/=]+/);
                                    if (m && m[0]) window.__rvLastPdfDataUrl = m[0];
                                }
                            }
                        } catch (e) {}
                    });
                    return origSend.apply(this, arguments);
                };
            } catch (e) {}

            // Keep popup extracts inside the same WebView instead of dropping them
            var origWinOpen = window.open;
            window.open = function(url) {
                try {
                    if (url && typeof url === 'string') {
                        if (url.indexOf('blob:') === 0 && window.__rvBlobRegistry[url]) {
                            rememberPdfBlob(window.__rvBlobRegistry[url]);
                            sendBlob(window.__rvBlobRegistry[url], 'mahabhulekh_extract.pdf');
                            return null;
                        }
                        if (url.indexOf('data:application/pdf;base64,') === 0) {
                            window.__rvLastPdfDataUrl = url;
                            var b64 = url.substring(url.indexOf(',') + 1);
                            if (window.MahabhulekhBridge) {
                                window.MahabhulekhBridge.receiveBlobData(b64, 'application/pdf', 'mahabhulekh_extract.pdf');
                            }
                            return null;
                        }
                        if (url.indexOf('https://') === 0 && url.indexOf('mahabhumi.gov.in') !== -1) {
                            window.location.href = url;
                            return window;
                        }
                    }
                } catch (e) {}
                return origWinOpen ? origWinOpen.apply(this, arguments) : null;
            };

            document.addEventListener('click', function(ev) {
                var a = ev.target && ev.target.closest ? ev.target.closest('a[href]') : null;
                if (!a) return;
                var href = a.getAttribute('href') || '';
                if (href.indexOf('blob:') === 0 && window.__rvBlobRegistry[href]) {
                    sendBlob(window.__rvBlobRegistry[href], a.getAttribute('download') || 'extract.pdf');
                } else if (href.indexOf('data:application/pdf;base64,') === 0) {
                    var b64 = href.substring(href.indexOf(',') + 1);
                    if (window.MahabhulekhBridge) {
                        window.MahabhulekhBridge.receiveBlobData(b64, 'application/pdf', a.getAttribute('download') || 'extract.pdf');
                    }
                }
            }, true);

            // Auto-expand thin/clipped 7/12 & 8A result modals/iframes into a clean full-screen readable view
            function ensureExtractStyle() {
                if (document.getElementById('__rv_extract_style')) return;
                var style = document.createElement('style');
                style.id = '__rv_extract_style';
                style.textContent = [
                    '.rv-expanded-extract {',
                    '  position: fixed !important;',
                    '  top: 0 !important; left: 0 !important; right: 0 !important; bottom: 0 !important;',
                    '  width: 100vw !important; height: 100vh !important;',
                    '  max-width: none !important; max-height: none !important;',
                    '  min-height: 100vh !important;',
                    '  margin: 0 !important; padding: 12px 10px 48px 10px !important;',
                    '  background: #ffffff !important;',
                    '  overflow: auto !important;',
                    '  -webkit-overflow-scrolling: touch !important;',
                    '  z-index: 2147483640 !important;',
                    '  box-sizing: border-box !important;',
                    '  transform: none !important;',
                    '  border: none !important;',
                    '  border-radius: 0 !important;',
                    '}',
                    '.rv-expanded-extract iframe, .rv-expanded-extract embed, .rv-expanded-extract object {',
                    '  width: 100% !important;',
                    '  min-height: 92vh !important;',
                    '  height: 92vh !important;',
                    '  border: none !important;',
                    '}',
                    '.rv-expanded-extract table {',
                    '  max-width: none !important;',
                    '  overflow: visible !important;',
                    '}',
                    '.rv-expanded-iframe {',
                    '  position: fixed !important;',
                    '  top: 0 !important; left: 0 !important;',
                    '  width: 100vw !important; height: 100vh !important;',
                    '  max-width: none !important; max-height: none !important;',
                    '  z-index: 2147483640 !important;',
                    '  background: #ffffff !important;',
                    '  border: none !important;',
                    '}',
                    '#__rv_close_extract_btn {',
                    '  position: fixed;',
                    '  top: 10px; right: 10px;',
                    '  z-index: 2147483647;',
                    '  width: 48px; height: 48px;',
                    '  border-radius: 24px;',
                    '  border: none;',
                    '  background: rgba(25, 28, 30, 0.88);',
                    '  color: #ffffff;',
                    '  font-size: 26px;',
                    '  line-height: 48px;',
                    '  text-align: center;',
                    '  box-shadow: 0 2px 10px rgba(0,0,0,0.32);',
                    '}'
                ].join('\n');
                (document.head || document.documentElement).appendChild(style);
            }

            function looksLikeExtractText(txt) {
                if (!txt || txt.length < 60) return false;
                var markers = ['VIEW ONLY', 'NOT FOR LEGAL PURPOSE', 'गाव नमुना ७', 'गाव नमुना ८', 'भोगवटादार', 'हे.आर.चौ.मी', 'हे.आर', 'खरीप', 'रब्बी', 'निर्भेळ', 'कुळ आणि खंड', 'इतर अधिकार', 'पिकाखालील क्षेत्र', '७/१२', '८अ', '7/12'];
                var hits = 0;
                for (var i = 0; i < markers.length; i++) {
                    if (txt.indexOf(markers[i]) !== -1) hits++;
                }
                return hits >= 2;
            }

            function findExtractOverlayTarget() {
                // 1. Check iframes / embeds / objects holding a rendered extract or PDF
                var frames = document.querySelectorAll('iframe, embed, object');
                for (var f = 0; f < frames.length; f++) {
                    var fr = frames[f];
                    var src = (fr.getAttribute('src') || fr.getAttribute('data') || '').toLowerCase();
                    if (src.indexOf('captcha') !== -1 || src.indexOf('recaptcha') !== -1) continue;
                    var rect = fr.getBoundingClientRect ? fr.getBoundingClientRect() : null;
                    if (!rect || rect.width < 120) continue;
                    var isPdfOrExtractEmbed = src.indexOf('.pdf') !== -1 ||
                        src.indexOf('blob:') === 0 ||
                        src.indexOf('data:application/pdf') === 0 ||
                        src.indexOf('viewpdf') !== -1 ||
                        src.indexOf('satbara') !== -1 ||
                        src.indexOf('show712') !== -1 ||
                        src.indexOf('show8a') !== -1 ||
                        src.indexOf('extract') !== -1 ||
                        src.indexOf('report') !== -1;
                    var innerHasExtract = false;
                    try {
                        if (fr.contentDocument && fr.contentDocument.body) {
                            innerHasExtract = looksLikeExtractText(fr.contentDocument.body.innerText || '');
                        }
                    } catch (e) {}
                    if ((isPdfOrExtractEmbed || innerHasExtract) && rect.height < window.innerHeight * 0.78) {
                        return { el: fr, isFrame: true };
                    }
                }

                // 2. Check modal/dialog/floating/clipped containers showing 7/12 or 8A tables
                var candidates = document.querySelectorAll('div, section, article, main');
                var best = null;
                var bestScore = 0;
                for (var i = 0; i < candidates.length; i++) {
                    var el = candidates[i];
                    if (el.id === '__rv_capture_root' || el.id === '__rv_close_extract_btn') continue;
                    if (el.classList && el.classList.contains('rv-expanded-extract')) return null;
                    var cs = window.getComputedStyle ? window.getComputedStyle(el) : null;
                    if (!cs || cs.display === 'none' || cs.visibility === 'hidden') continue;
                    var r = el.getBoundingClientRect();
                    if (r.width < 180 || r.height < 24 || r.height >= window.innerHeight * 0.85) continue;
                    var hasTable = el.querySelector && el.querySelector('table');
                    if (!hasTable) continue;
                    var txt = el.innerText || '';
                    if (txt.indexOf('Enter Captcha') !== -1 || txt.indexOf('सांकेतिक क्रमांक') !== -1) continue;
                    if (!looksLikeExtractText(txt)) continue;

                    var roleAttr = (el.getAttribute('role') || '').toLowerCase();
                    var clsAttr = (el.className && typeof el.className === 'string' ? el.className : '').toLowerCase();
                    var isDialogHint = roleAttr === 'dialog' || clsAttr.indexOf('modal') !== -1 || clsAttr.indexOf('popup') !== -1 || clsAttr.indexOf('dialog') !== -1;
                    var isClipped = isDialogHint ||
                        cs.overflow === 'auto' || cs.overflow === 'scroll' || cs.overflow === 'hidden' ||
                        cs.overflowY === 'auto' || cs.overflowY === 'scroll' || cs.overflowY === 'hidden' ||
                        cs.position === 'fixed' || cs.position === 'absolute';
                    var isShortStrip = (r.height < 380) || (el.scrollHeight > r.height + 30);
                    if (isClipped && isShortStrip) {
                        var score = (cs.position === 'fixed' || cs.position === 'absolute' || isDialogHint ? 120 : 0) +
                            Math.min(500, Math.max(0, el.scrollHeight - r.height)) +
                            (txt.indexOf('VIEW ONLY') !== -1 ? 200 : 0) +
                            (r.height < 240 ? 80 : 0);
                        if (score > bestScore) {
                            bestScore = score;
                            best = { el: el, isFrame: false };
                        }
                    }
                }
                return best;
            }

            window.__rvCloseExpandedExtract = function() {
                var expanded = document.querySelectorAll('.rv-expanded-extract, .rv-expanded-iframe');
                for (var i = 0; i < expanded.length; i++) {
                    expanded[i].classList.remove('rv-expanded-extract');
                    expanded[i].classList.remove('rv-expanded-iframe');
                    expanded[i].setAttribute('data-rv-dismissed', '1');
                }
                var btn = document.getElementById('__rv_close_extract_btn');
                if (btn && btn.parentNode) btn.parentNode.removeChild(btn);
                window.__rvLastPdfBlob = null;
                window.__rvLastPdfDataUrl = null;
            };

            function showCloseBtn() {
                if (document.getElementById('__rv_close_extract_btn')) return;
                var btn = document.createElement('button');
                btn.id = '__rv_close_extract_btn';
                btn.type = 'button';
                btn.textContent = '×';
                btn.setAttribute('aria-label', 'Close');
                btn.addEventListener('click', function(ev) {
                    ev.preventDefault();
                    ev.stopPropagation();
                    window.__rvCloseExpandedExtract();
                });
                (document.body || document.documentElement).appendChild(btn);
            }

            function maybeExpandThinExtract() {
                try {
                    if (document.getElementById('__rv_capture_root')) return;
                    if (document.querySelector('.rv-expanded-extract, .rv-expanded-iframe')) return;
                    var hit = findExtractOverlayTarget();
                    if (!hit || !hit.el || hit.el.getAttribute('data-rv-dismissed') === '1') return;
                    ensureExtractStyle();
                    if (hit.isFrame) {
                        hit.el.classList.add('rv-expanded-iframe');
                    } else {
                        hit.el.classList.add('rv-expanded-extract');
                    }
                    showCloseBtn();
                    if (window.MahabhulekhBridge) {
                        window.MahabhulekhBridge.reportAutoFillStatus('7/12 / 8A ready — tap Scrape & Save');
                    }
                } catch (e) {}
            }

            if (!window.__rvExtractObserverInstalled && document.body && window.MutationObserver) {
                window.__rvExtractObserverInstalled = true;
                var exTimer = null;
                var exMo = new MutationObserver(function() {
                    if (exTimer) clearTimeout(exTimer);
                    exTimer = setTimeout(maybeExpandThinExtract, 350);
                });
                exMo.observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['style', 'class', 'src'] });
                setTimeout(maybeExpandThinExtract, 900);
            }

            if (!window.__rvFocusScrollInstalled) {
                window.__rvFocusScrollInstalled = true;
                document.addEventListener('focusin', function(ev) {
                    var target = ev.target;
                    if (!target || !target.tagName) return;
                    var tag = target.tagName.toUpperCase();
                    if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') {
                        setTimeout(function() {
                            try {
                                target.scrollIntoView({ behavior: 'smooth', block: 'center', inline: 'nearest' });
                            } catch (e) {}
                        }, 280);
                    }
                }, true);
            }
        })();
    """.trimIndent()

    /**
     * Builds a safe DOM automation script that fills Division (Konkan), District, Taluka, Village,
     * Record Type (7/12 or 8A), Person Name, and Phone Number into Mahabhulekh / Digital Satbara forms.
     */
    fun buildAutoFillScript(
        person: PersonEntity,
        targetCategory: String,
        resetState: Boolean = false,
    ): String {
        val qDistrict = JSONObject.quote(person.district.ifBlank { "Thane" })
        val qTaluka = JSONObject.quote(person.taluka)
        val qVillage = JSONObject.quote(person.village)
        val qName = JSONObject.quote(person.name)
        val qPhone = JSONObject.quote(person.phoneNumber)
        val qCategory = JSONObject.quote(targetCategory)

        return """
            (function() {
                var districtInput = $qDistrict;
                var talukaInput = $qTaluka;
                var villageInput = $qVillage;
                var fullName = $qName;
                var phoneInput = $qPhone;
                var targetCat = $qCategory;
                var shouldResetState = $resetState;

                var locationAliases = {
                    'konkan': ['konkan', 'kokan', 'कोकण'],
                    'thane': ['thane', 'ठाणे'],
                    'palghar': ['palghar', 'पालघर'],
                    'raigad': ['raigad', 'रायगड'],
                    'ratnagiri': ['ratnagiri', 'रत्नागिरी'],
                    'sindhudurg': ['sindhudurg', 'सिंधुदुर्ग'],
                    'mumbai city': ['mumbai city', 'मुंबई शहर'],
                    'mumbai suburban': ['mumbai suburban', 'मुंबई उपनगर'],
                    'mumbai': ['mumbai', 'मुंबई'],
                    'pune': ['pune', 'पुणे'],
                    'nashik': ['nashik', 'नाशिक'],
                    'satara': ['satara', 'सातारा'],
                    'sangli': ['sangli', 'सांगली'],
                    'kolhapur': ['kolhapur', 'कोल्हापूर'],
                    'solapur': ['solapur', 'सोलापूर'],
                    'chhatrapati sambhajinagar': ['sambhajinagar', 'aurangabad', 'छत्रपती संभाजीनगर', 'संभाजीनगर', 'औरंगाबाद'],
                    'aurangabad': ['aurangabad', 'sambhajinagar', 'औरंगाबाद', 'संभाजीनगर'],
                    'murbad': ['murbad', 'मुरबाड'],
                    'kalyan': ['kalyan', 'कल्याण'],
                    'bhiwandi': ['bhiwandi', 'भिवंडी'],
                    'shahapur': ['shahapur', 'shahpur', 'शहापूर'],
                    'ambernath': ['ambernath', 'ambarnath', 'अंबरनाथ'],
                    'ulhasnagar': ['ulhasnagar', 'उल्हासनगर'],
                    'vasai': ['vasai', 'वसई'],
                    'dahanu': ['dahanu', 'डहाणू'],
                    'wada': ['wada', 'वाडा'],
                    'panvel': ['panvel', 'पनवेल'],
                    'karjat': ['karjat', 'कर्जत'],
                    'alibag': ['alibag', 'alibaug', 'अलिबाग'],
                    'pen': ['pen', 'पेण'],
                    'roha': ['roha', 'रोहा'],
                    'mahad': ['mahad', 'महाड'],
                    'mangaon': ['mangaon', 'माणगाव']
                };

                // Simple Devanagari <-> Latin phonetic normalizer for matching Marathi village names
                var devMap = {
                    'अ':'a','आ':'a','इ':'i','ई':'i','उ':'u','ऊ':'u','ए':'e','ऐ':'ai','ओ':'o','औ':'au','ऋ':'ri',
                    'क':'k','ख':'kh','ग':'g','घ':'gh','च':'ch','छ':'chh','ज':'j','झ':'jh',
                    'ट':'t','ठ':'th','ड':'d','ढ':'dh','ण':'n','त':'t','थ':'th','द':'d','ध':'dh','न':'n',
                    'प':'p','फ':'ph','ब':'b','भ':'bh','म':'m','य':'y','र':'r','ल':'l','ळ':'l','व':'v',
                    'श':'sh','ष':'sh','स':'s','ह':'h','क्ष':'ksh','ज्ञ':'dny',
                    'ा':'a','ि':'i','ी':'i','ु':'u','ू':'u','े':'e','ै':'ai','ो':'o','ौ':'au','ृ':'ri',
                    'ॅ':'e','ॉ':'o','ं':'n','ः':'h','ँ':'n','्':''
                };

                function normLatin(s) {
                    if (!s) return '';
                    var out = '';
                    for (var i = 0; i < s.length; i++) {
                        var ch = s[i];
                        if (devMap[ch] !== undefined) {
                            out += devMap[ch];
                        } else {
                            out += ch;
                        }
                    }
                    return out.toLowerCase()
                        .replace(/aa/g, 'a').replace(/ee/g, 'i').replace(/oo/g, 'u')
                        .replace(/gaon|gaw|gav|ganv/g, 'gv')
                        .replace(/ph/g, 'f').replace(/w/g, 'v').replace(/z/g, 'j')
                        .replace(/[^a-z0-9]/g, '');
                }

                function cleanVillageSuffix(s) {
                    return (s || '')
                        .replace(/\(([^)]*)\)/g, ' ')
                        .replace(/\b(bk|kh|budruk|khurd|gramin|rural)\b/gi, ' ')
                        .replace(/(बु\.?|खु\.?|ग्रामीण)/g, ' ')
                        .trim();
                }

                // Devanagari omits inherent 'a'; stripping 'a' and aspirated 'h' makes "सरळगाव" match "Saralgaon"
                function phoneticSkeleton(s) {
                    return normLatin(s)
                        .replace(/a/g, '')
                        .replace(/([kgcjtdpb])h/g, '$1')
                        .replace(/sh/g, 's');
                }

                function matchesLocation(optionText, target) {
                    if (!optionText || !target) return false;
                    var optLow = optionText.toLowerCase().trim();
                    var tgtLow = target.toLowerCase().trim();
                    if (!optLow || !tgtLow) return false;
                    if (optLow.indexOf('निवडा') !== -1 || optLow.indexOf('select') !== -1 || optLow === '---' || optLow === '--' || optLow === '-') return false;
                    if (optLow === tgtLow) return true;
                    // Avoid short/numeric options falsely matching longer target strings
                    var optIsNumeric = /^\d+$/.test(optLow);
                    if (optIsNumeric && optLow !== tgtLow) return false;
                    if (optLow.indexOf(tgtLow) !== -1 || (optLow.length >= 2 && tgtLow.indexOf(optLow) !== -1)) return true;
                    var aliases = locationAliases[tgtLow];
                    if (aliases) {
                        for (var i = 0; i < aliases.length; i++) {
                            if (optLow.indexOf(aliases[i]) !== -1) return true;
                        }
                    }
                    var optClean = cleanVillageSuffix(optionText).replace(/^\d+\s*[\-\.:]\s*/, '').trim();
                    var tgtClean = cleanVillageSuffix(target);
                    var nOpt = normLatin(optClean);
                    var nTgt = normLatin(tgtClean);
                    if (nTgt.length >= 3 && nOpt.length >= 2 && (nOpt === nTgt || nOpt.indexOf(nTgt) !== -1 || (nOpt.length >= 3 && nTgt.indexOf(nOpt) !== -1))) return true;
                    var sOpt = phoneticSkeleton(optClean);
                    var sTgt = phoneticSkeleton(tgtClean);
                    if (sTgt.length >= 3 && sOpt.length >= 3 && (sOpt === sTgt || sOpt.indexOf(sTgt) !== -1 || sTgt.indexOf(sOpt) !== -1)) return true;
                    return false;
                }

                function allDocs() {
                    var docs = [document];
                    var frames = document.querySelectorAll('iframe');
                    for (var i = 0; i < frames.length; i++) {
                        try {
                            if (frames[i].contentDocument) docs.push(frames[i].contentDocument);
                        } catch (e) {}
                    }
                    return docs;
                }

                function triggerEvents(el) {
                    try {
                        el.dispatchEvent(new Event('input', { bubbles: true }));
                        el.dispatchEvent(new Event('change', { bubbles: true }));
                        el.dispatchEvent(new Event('blur', { bubbles: true }));
                    } catch (e) {}
                }

                function setNativeInputValue(inp, value) {
                    try {
                        var win = (inp.ownerDocument && inp.ownerDocument.defaultView) || window;
                        var proto = win.HTMLInputElement && win.HTMLInputElement.prototype;
                        var desc = proto ? Object.getOwnPropertyDescriptor(proto, 'value') : null;
                        if (desc && desc.set) {
                            desc.set.call(inp, value);
                        } else {
                            inp.value = value;
                        }
                    } catch (e) {
                        inp.value = value;
                    }
                    triggerEvents(inp);
                }

                function setNativeSelectValue(sel, idx, value) {
                    try {
                        sel.selectedIndex = idx;
                        var win = (sel.ownerDocument && sel.ownerDocument.defaultView) || window;
                        var proto = win.HTMLSelectElement && win.HTMLSelectElement.prototype;
                        var desc = proto ? Object.getOwnPropertyDescriptor(proto, 'value') : null;
                        if (desc && desc.set) {
                            desc.set.call(sel, value);
                        } else {
                            sel.value = value;
                        }
                        if (sel.selectedIndex !== idx) {
                            sel.selectedIndex = idx;
                        }
                    } catch (e) {
                        sel.selectedIndex = idx;
                        sel.value = value;
                    }
                    triggerEvents(sel);
                    // Sync Select2 visible widget if attached without double-firing native change
                    try {
                        var winJq = (sel.ownerDocument && sel.ownerDocument.defaultView) || window;
                        if (winJq.jQuery && sel.classList && sel.classList.contains('select2-hidden-accessible')) {
                            winJq.jQuery(sel).trigger('change.select2');
                        }
                    } catch (e) {}
                }

                function cleanOwnLabelText(el) {
                    if (!el) return '';
                    if (el.nodeType === 3) {
                        return (el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 80);
                    }
                    var tag = (el.tagName || '').toUpperCase();
                    if (tag === 'SELECT' || tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SCRIPT' || tag === 'STYLE' || tag === 'OPTION') return '';
                    if (el.querySelector && el.querySelector('select, input:not([type="hidden"]), textarea')) return '';
                    return (el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 80);
                }

                function isControlNode(node) {
                    if (!node || node.nodeType !== 1) return false;
                    var tag = (node.tagName || '').toUpperCase();
                    if (tag === 'SELECT' || tag === 'TEXTAREA') return true;
                    if (tag === 'INPUT' && (node.type || '').toLowerCase() !== 'hidden') return true;
                    if (node.querySelector && node.querySelector('select, input:not([type="hidden"]), textarea')) return true;
                    return false;
                }

                function collectPrecedingText(node) {
                    var parts = [];
                    var cur = node ? node.previousSibling : null;
                    var steps = 0;
                    while (cur && steps < 6) {
                        steps++;
                        if (isControlNode(cur)) break;
                        var t = cleanOwnLabelText(cur);
                        if (t) parts.unshift(t);
                        cur = cur.previousSibling;
                    }
                    return parts.join(' ').trim().slice(0, 100);
                }

                function findFieldLabelText(docRef, el) {
                    var parts = [];
                    if (el.id) {
                        var safeId = el.id.replace(/\\/g, '\\\\').replace(/"/g, '\\"');
                        try {
                            var lbl = docRef.querySelector('label[for="' + safeId + '"]');
                            if (lbl) parts.push((lbl.textContent || '').trim());
                        } catch (e) {}
                    }
                    if (el.getAttribute) {
                        var aria = el.getAttribute('aria-label');
                        if (aria) parts.push(aria);
                        var titleAttr = el.getAttribute('title');
                        if (titleAttr) parts.push(titleAttr);
                    }
                    var prevTxt = collectPrecedingText(el);
                    if (prevTxt) parts.push(prevTxt);

                    var ancestor = el.parentElement;
                    var depth = 0;
                    while (ancestor && depth < 3) {
                        depth++;
                        var aTag = (ancestor.tagName || '').toUpperCase();
                        if (aTag === 'FORM' || aTag === 'BODY' || aTag === 'HTML') break;
                        var controlsInAnc = ancestor.querySelectorAll ? ancestor.querySelectorAll('select, input:not([type="hidden"]), textarea').length : 99;
                        if (controlsInAnc <= 1 || aTag === 'TD' || aTag === 'TH' || aTag === 'DD') {
                            var aPrev = collectPrecedingText(ancestor);
                            if (aPrev) parts.push(aPrev);
                            if (controlsInAnc <= 1) {
                                var aLabels = ancestor.querySelectorAll ? ancestor.querySelectorAll('label, span[id*="lbl" i], span[id*="Label" i], th, dt, h5, h6, p') : [];
                                for (var al = 0; al < aLabels.length && al < 2; al++) {
                                    var alt = cleanOwnLabelText(aLabels[al]);
                                    if (alt) parts.push(alt);
                                }
                                for (var c = 0; c < ancestor.childNodes.length; c++) {
                                    var node = ancestor.childNodes[c];
                                    if (node !== el) {
                                        var nt = cleanOwnLabelText(node);
                                        if (nt) parts.push(nt);
                                    }
                                }
                            }
                            ancestor = ancestor.parentElement;
                        } else {
                            break;
                        }
                    }
                    return parts.join(' ').replace(/\s+/g, ' ').toLowerCase().trim();
                }

                function getOptionTexts(sel, limit) {
                    var arr = [];
                    var max = Math.min(sel.options.length, limit);
                    for (var i = 0; i < max; i++) {
                        arr.push((sel.options[i].text || '').toLowerCase().trim());
                    }
                    return arr.join(' | ');
                }

                function isPlaceholderText(txt) {
                    var t = (txt || '').toLowerCase().trim();
                    return !t ||
                        t.indexOf('निवडा') !== -1 ||
                        t.indexOf('select') !== -1 ||
                        t === '---' ||
                        t === '--' ||
                        t === '-';
                }

                function isVisibleSelect(sel) {
                    try {
                        if (sel.classList && sel.classList.contains('select2-hidden-accessible')) return true;
                        var win = (sel.ownerDocument && sel.ownerDocument.defaultView) || window;
                        var cs = win.getComputedStyle ? win.getComputedStyle(sel) : null;
                        if (cs && (cs.display === 'none' || cs.visibility === 'hidden')) return false;
                        return true;
                    } catch (e) {
                        return true;
                    }
                }

                function classifySelectRole(docRef, sel) {
                    var attrs = [
                        sel.id || '',
                        sel.name || '',
                        sel.getAttribute ? (sel.getAttribute('formcontrolname') || '') : '',
                        sel.getAttribute ? (sel.getAttribute('ng-reflect-name') || '') : '',
                        sel.getAttribute ? (sel.getAttribute('data-name') || '') : '',
                        sel.getAttribute ? (sel.getAttribute('data-field') || '') : '',
                        sel.getAttribute ? (sel.getAttribute('data-testid') || '') : '',
                        sel.getAttribute ? (sel.getAttribute('placeholder') || '') : '',
                        sel.getAttribute ? (sel.getAttribute('aria-label') || '') : '',
                        sel.getAttribute ? (sel.getAttribute('title') || '') : ''
                    ];
                    var idName = attrs.join(' ').toLowerCase();
                    var label = findFieldLabelText(docRef, sel);
                    var placeholder = (sel.options && sel.options.length > 0 ? (sel.options[0].text || '') : '').toLowerCase().trim();
                    var strictMeta = idName + ' ' + label + ' ' + placeholder;

                    // Ignore language/survey/gat/khata/year/crop dropdowns
                    if (/(?:^|[^a-z])(survey|gat|khata|sno|year|fasal|pik|crop|hissa|lang|language|bhasha)(?:$|[^a-z])|भाषा निवडा|select language/.test(strictMeta)) {
                        return 'other';
                    }

                    // 1. Explicit ID / name / formcontrolname checks
                    if (/(?:^|[^a-z])(vill?|village|vcode|ccode|gaon|gav|vname)(?:$|[^a-z])|(ddl|drp|dd|cmb|cbo|sel|lst|btn|txt)_?vill?|vill?_?(id|name|code|ddl|drp|select|list|box)/.test(idName)) {
                        return 'village';
                    }
                    if (/(?:^|[^a-z])(tal|taluka|tehsil|tahasil|tcode|tname)(?:$|[^a-z])|(ddl|drp|dd|cmb|cbo|sel|lst|btn|txt)_?tal(?:uka)?|tal(?:uka)?_?(id|name|code|ddl|drp|select|list|box)/.test(idName)) {
                        return 'taluka';
                    }
                    if (/(?:^|[^a-z])(dist|district|jilha|dcode|dname)(?:$|[^a-z])|(ddl|drp|dd|cmb|cbo|sel|lst|btn|txt)_?dist(?:rict)?|dist(?:rict)?_?(id|name|code|ddl|drp|select|list|box)/.test(idName)) {
                        return 'district';
                    }
                    if (/(?:^|[^a-z])(div|division|vibhag)(?:$|[^a-z])|(ddl|drp|dd|cmb|cbo|sel|lst|btn|txt)_?div(?:ision)?|div(?:ision)?_?(id|name|code|ddl|drp|select|list|box)/.test(idName)) {
                        return 'division';
                    }

                    // 2. Explicit label / first-option placeholder checks
                    if (strictMeta.indexOf('गाव निवडा') !== -1 || strictMeta.indexOf('select village') !== -1 || strictMeta.indexOf('village') !== -1 || strictMeta.indexOf('गाव') !== -1 || strictMeta.indexOf('गांव') !== -1) {
                        return 'village';
                    }
                    if (strictMeta.indexOf('तालुका निवडा') !== -1 || strictMeta.indexOf('select taluka') !== -1 || strictMeta.indexOf('taluka') !== -1 || strictMeta.indexOf('tehsil') !== -1 || strictMeta.indexOf('तालुका') !== -1) {
                        return 'taluka';
                    }
                    if (strictMeta.indexOf('जिल्हा निवडा') !== -1 || strictMeta.indexOf('select district') !== -1 || strictMeta.indexOf('district') !== -1 || strictMeta.indexOf('जिल्हा') !== -1) {
                        return 'district';
                    }
                    if (strictMeta.indexOf('विभाग निवडा') !== -1 || strictMeta.indexOf('select division') !== -1 || strictMeta.indexOf('division') !== -1 || strictMeta.indexOf('विभाग') !== -1) {
                        return 'division';
                    }

                    // 3. Disambiguated multi-option content signature (scan up to 150 options)
                    var optsDump = getOptionTexts(sel, 150);
                    var hasKonkan = optsDump.indexOf('कोकण') !== -1 || optsDump.indexOf('konkan') !== -1;
                    var hasOtherDiv = optsDump.indexOf('पुणे') !== -1 || optsDump.indexOf('pune') !== -1 || optsDump.indexOf('नाशिक') !== -1 || optsDump.indexOf('nashik') !== -1 || optsDump.indexOf('नागपूर') !== -1 || optsDump.indexOf('nagpur') !== -1 || optsDump.indexOf('अमरावती') !== -1;
                    if (hasKonkan && hasOtherDiv) {
                        return 'division';
                    }

                    var hasThane = optsDump.indexOf('ठाणे') !== -1 || optsDump.indexOf('thane') !== -1;
                    var hasOtherDist = optsDump.indexOf('पालघर') !== -1 || optsDump.indexOf('palghar') !== -1 || optsDump.indexOf('रायगड') !== -1 || optsDump.indexOf('raigad') !== -1 || optsDump.indexOf('रत्नागिरी') !== -1 || optsDump.indexOf('सिंधुदुर्ग') !== -1 || optsDump.indexOf('मुंबई शहर') !== -1;
                    if (hasThane && hasOtherDist) {
                        return 'district';
                    }

                    var talukaPeerGroups = [
                        ['मुरबाड', 'murbad'],
                        ['भिवंडी', 'bhiwandi'],
                        ['शहापूर', 'shahapur'],
                        ['कल्याण', 'kalyan'],
                        ['अंबरनाथ', 'ambernath'],
                        ['उल्हासनगर', 'ulhasnagar']
                    ];
                    var matchedTalukaPeers = 0;
                    for (var tg = 0; tg < talukaPeerGroups.length; tg++) {
                        if (optsDump.indexOf(talukaPeerGroups[tg][0]) !== -1 || optsDump.indexOf(talukaPeerGroups[tg][1]) !== -1) {
                            matchedTalukaPeers++;
                        }
                    }
                    if (matchedTalukaPeers >= 2) {
                        return 'taluka';
                    }

                    return 'unknown';
                }

                function selectInDropdown(selectEl, targetText) {
                    if (!selectEl || !targetText) return { matched: false, changed: false, label: '' };
                    var opts = selectEl.options;
                    for (var i = 0; i < opts.length; i++) {
                        if (matchesLocation(opts[i].text, targetText) || matchesLocation(opts[i].value, targetText)) {
                            var changed = (selectEl.selectedIndex !== i);
                            if (changed) {
                                setNativeSelectValue(selectEl, i, opts[i].value);
                            }
                            return { matched: true, changed: changed, label: opts[i].text.trim() };
                        }
                    }
                    return { matched: false, changed: false, label: '' };
                }

                function isMobileField(meta, labelTxt, inp) {
                    var combined = meta + ' ' + labelTxt;
                    if (combined.indexOf('captcha') !== -1 || combined.indexOf('otp') !== -1) return false;
                    if ((inp.type || '').toLowerCase() === 'tel') return true;
                    return combined.indexOf('mob') !== -1 ||
                        combined.indexOf('phone') !== -1 ||
                        combined.indexOf('cell') !== -1 ||
                        combined.indexOf('contact') !== -1 ||
                        combined.indexOf('मोबाईल') !== -1 ||
                        combined.indexOf('मोबाइल') !== -1 ||
                        combined.indexOf('भ्रमणध्वनी') !== -1 ||
                        combined.indexOf('दूरध्वनी') !== -1;
                }

                function fillNameAndMobileFields(docRef, nameVal, phoneVal, onlyIfEmpty) {
                    var rawDigits = (phoneVal || '').replace(/[^0-9]/g, '');
                    var cleanPhone = rawDigits.length > 10 ? rawDigits.slice(-10) : rawDigits;
                    var parts = (nameVal || '').trim().split(/\s+/).filter(Boolean);
                    var first = parts[0] || '';
                    var middle = parts.length > 2 ? parts[1] : '';
                    var last = parts.length > 1 ? parts[parts.length - 1] : '';

                    var inputs = docRef.querySelectorAll('input[type="text"], input[type="search"], input[type="tel"], input[type="number"], input:not([type])');
                    var filledAnyName = false;
                    var filledMobile = false;

                    for (var k = 0; k < inputs.length; k++) {
                        var inp = inputs[k];
                        if (inp.disabled || inp.readOnly) continue;
                        if (onlyIfEmpty && inp.value && inp.value.trim().length > 0) continue;
                        var meta = ((inp.id || '') + ' ' + (inp.name || '') + ' ' + (inp.placeholder || '') + ' ' + (inp.getAttribute('aria-label') || '')).toLowerCase();
                        var labelTxt = findFieldLabelText(docRef, inp);
                        var combinedMeta = meta + ' ' + labelTxt;
                        if (combinedMeta.indexOf('captcha') !== -1 || combinedMeta.indexOf('otp') !== -1 || combinedMeta.indexOf('कॅप्चा') !== -1) continue;

                        if (cleanPhone && isMobileField(meta, labelTxt, inp)) {
                            if (inp.value !== cleanPhone) {
                                setNativeInputValue(inp, cleanPhone);
                            }
                            filledMobile = true;
                        } else if (
                            combinedMeta.indexOf('first') !== -1 ||
                            combinedMeta.indexOf('fname') !== -1 ||
                            combinedMeta.indexOf('f_name') !== -1 ||
                            combinedMeta.indexOf('पहिले') !== -1 ||
                            combinedMeta.indexOf('प्रथम') !== -1 ||
                            combinedMeta.indexOf('पहिलं') !== -1
                        ) {
                            if (first && inp.value !== first) {
                                setNativeInputValue(inp, first);
                            }
                            filledAnyName = !!first;
                        } else if (
                            combinedMeta.indexOf('middle') !== -1 ||
                            combinedMeta.indexOf('mname') !== -1 ||
                            combinedMeta.indexOf('m_name') !== -1 ||
                            combinedMeta.indexOf('मधले') !== -1 ||
                            combinedMeta.indexOf('वडिलांचे') !== -1 ||
                            combinedMeta.indexOf('पतीचे') !== -1 ||
                            combinedMeta.indexOf('father') !== -1
                        ) {
                            if (middle && inp.value !== middle) {
                                setNativeInputValue(inp, middle);
                            }
                        } else if (
                            combinedMeta.indexOf('last') !== -1 ||
                            combinedMeta.indexOf('lname') !== -1 ||
                            combinedMeta.indexOf('l_name') !== -1 ||
                            combinedMeta.indexOf('surname') !== -1 ||
                            combinedMeta.indexOf('आडनाव') !== -1
                        ) {
                            if (last && inp.value !== last) {
                                setNativeInputValue(inp, last);
                            }
                            filledAnyName = !!last;
                        } else if (
                            combinedMeta.indexOf('full name') !== -1 ||
                            combinedMeta.indexOf('fullname') !== -1 ||
                            combinedMeta.indexOf('पूर्ण नाव') !== -1
                        ) {
                            if (nameVal && inp.value !== nameVal) {
                                setNativeInputValue(inp, nameVal);
                            }
                            filledAnyName = !!nameVal;
                        } else if (
                            meta.indexOf('name') !== -1 ||
                            meta.indexOf('khatedar') !== -1 ||
                            meta.indexOf('owner') !== -1 ||
                            labelTxt.indexOf('खातेदार') !== -1 ||
                            labelTxt.indexOf('नाव') !== -1 ||
                            labelTxt.indexOf('नांव') !== -1
                        ) {
                            // Mahabhulekh search-by-name expects ONLY the first name token
                            if (first && inp.value !== first) {
                                setNativeInputValue(inp, first);
                            }
                            filledAnyName = !!first;
                        }
                    }
                    return { filledAnyName: filledAnyName, filledMobile: filledMobile };
                }

                function resolveRoleSelects(doc) {
                    var allSelects = Array.prototype.slice.call(doc.querySelectorAll('select'));
                    var visibleSelects = allSelects.filter(isVisibleSelect);
                    var selects = visibleSelects.length > 0 ? visibleSelects : allSelects;
                    var divSel = null;
                    var distSel = null;
                    var talSel = null;
                    var vilSel = null;
                    var distIdx = -1;
                    var talIdx = -1;

                    for (var s = 0; s < selects.length; s++) {
                        var sel = selects[s];
                        var role = classifySelectRole(doc, sel);
                        if (role === 'division' && !divSel) {
                            divSel = sel;
                        } else if (role === 'district' && !distSel) {
                            distSel = sel;
                            distIdx = s;
                        } else if (role === 'taluka' && !talSel) {
                            talSel = sel;
                            talIdx = s;
                        } else if (role === 'village' && !vilSel) {
                            vilSel = sel;
                        }
                    }

                    // Ordered positional fallback only for unknown adjacent selects
                    if (distSel && !talSel && distIdx + 1 < selects.length) {
                        var nextAfterDist = selects[distIdx + 1];
                        if (classifySelectRole(doc, nextAfterDist) === 'unknown') {
                            talSel = nextAfterDist;
                            talIdx = distIdx + 1;
                        }
                    }
                    if (talSel && !vilSel && talIdx + 1 < selects.length) {
                        var nextAfterTal = selects[talIdx + 1];
                        if (classifySelectRole(doc, nextAfterTal) === 'unknown' && nextAfterTal.options.length > 1) {
                            vilSel = nextAfterTal;
                        }
                    }

                    return { divSel: divSel, distSel: distSel, talSel: talSel, vilSel: vilSel };
                }

                function findRadioLabel(docRef, radioEl) {
                    if (!radioEl) return '';
                    var parts = [];
                    if (radioEl.value) parts.push(radioEl.value);
                    if (radioEl.id) {
                        var safeId = radioEl.id.replace(/\\/g, '\\\\').replace(/"/g, '\\"');
                        try {
                            var lbl = docRef.querySelector('label[for="' + safeId + '"]');
                            if (lbl) parts.push((lbl.textContent || '').trim());
                        } catch (e) {}
                    }
                    var next = radioEl.nextSibling;
                    var steps = 0;
                    while (next && steps < 3) {
                        steps++;
                        if (next.nodeType === 1 && ((next.tagName || '').toUpperCase() === 'INPUT')) break;
                        var t = (next.textContent || '').replace(/\s+/g, ' ').trim();
                        if (t) parts.push(t);
                        next = next.nextSibling;
                    }
                    var parent = radioEl.parentElement;
                    if (parent && parent.querySelectorAll && parent.querySelectorAll('input[type="radio"]').length === 1) {
                        parts.push((parent.textContent || '').replace(/\s+/g, ' ').trim());
                    }
                    return parts.join(' ').toLowerCase().trim();
                }

                if (!window.__rvUserChangeListenerInstalled) {
                    window.__rvUserChangeListenerInstalled = true;
                    document.addEventListener('change', function(ev) {
                        if (ev && ev.isTrusted && ev.target && ev.target.tagName === 'SELECT') {
                            try { ev.target.setAttribute('data-rv-user-picked', '1'); } catch (e) {}
                        }
                    }, true);
                }

                var statusParts = [];

                function runStep(attempt) {
                    var docs = allDocs();
                    var didDistrict = false;
                    var didTaluka = false;
                    var didVillage = false;
                    var didName = false;
                    var pendingPostback = false;
                    var clickedSearchRadio = false;

                    for (var d = 0; d < docs.length; d++) {
                        var doc = docs[d];
                        var roles = resolveRoleSelects(doc);
                        var divSel = roles.divSel;
                        var distSel = roles.distSel;
                        var talSel = roles.talSel;
                        var vilSel = roles.vilSel;

                        // 1. Division dropdown (landing page)
                        if (divSel && !divSel.getAttribute('data-rv-user-picked')) {
                            var divRes = selectInDropdown(divSel, 'konkan');
                            if (divRes.matched) {
                                if (statusParts.indexOf('Division: ' + divRes.label) === -1) statusParts.push('Division: ' + divRes.label);
                                if (!distSel && divSel.options.length > 1) {
                                    var goBtn = doc.querySelector('input[type="submit"][value*="Go" i], input[type="button"][value*="Go" i], button[id*="Go" i], input[id*="Go" i], button[type="submit"], input[type="submit"]');
                                    if (!goBtn) {
                                        var btns = doc.querySelectorAll('a, button');
                                        for (var bi = 0; bi < btns.length; bi++) {
                                            var bt = (btns[bi].textContent || '').trim().toLowerCase();
                                            if (bt === 'go' || bt === 'जा' || bt === 'पुढे जा' || bt === 'निवडा') {
                                                goBtn = btns[bi];
                                                break;
                                            }
                                        }
                                    }
                                    if (goBtn && window.__rvGoClickedUrl !== window.location.href) {
                                        window.__rvGoClickedUrl = window.location.href;
                                        setTimeout(function() { try { goBtn.click(); } catch (e) {} }, 350);
                                        return;
                                    }
                                }
                            }
                        }

                        // 2. District dropdown
                        var districtJustChanged = false;
                        if (distSel && !distSel.getAttribute('data-rv-user-picked')) {
                            var distRes = selectInDropdown(distSel, districtInput || 'Thane');
                            if (distRes.matched) {
                                didDistrict = true;
                                if (distRes.changed) {
                                    pendingPostback = true;
                                    districtJustChanged = true;
                                }
                                if (statusParts.indexOf('District: ' + distRes.label) === -1) statusParts.push('District: ' + distRes.label);
                            }
                        }

                        // 3. Taluka dropdown (wait for District postback before selecting Taluka)
                        var talukaJustChanged = false;
                        if (talSel && talukaInput && !districtJustChanged && !talSel.getAttribute('data-rv-user-picked')) {
                            var talRes = selectInDropdown(talSel, talukaInput);
                            if (talRes.matched) {
                                didTaluka = true;
                                if (talRes.changed) {
                                    pendingPostback = true;
                                    talukaJustChanged = true;
                                }
                                if (statusParts.indexOf('Taluka: ' + talRes.label) === -1) statusParts.push('Taluka: ' + talRes.label);
                            }
                        }

                        // 4. Village dropdown (wait for Taluka postback before selecting Village)
                        var villageJustChanged = false;
                        if (vilSel && villageInput && !districtJustChanged && !talukaJustChanged && !vilSel.getAttribute('data-rv-user-picked')) {
                            var vilRes = selectInDropdown(vilSel, villageInput);
                            if (vilRes.matched) {
                                didVillage = true;
                                if (vilRes.changed) {
                                    pendingPostback = true;
                                    villageJustChanged = true;
                                }
                                if (statusParts.indexOf('Village: ' + vilRes.label) === -1) statusParts.push('Village: ' + vilRes.label);
                            }
                        }

                        // Never click postback radios in the same tick as a dropdown change (avoids aborting ASP.NET postbacks)
                        if (!districtJustChanged && !talukaJustChanged && !villageJustChanged) {
                            var radios = doc.querySelectorAll('input[type="radio"]');
                            for (var r = 0; r < radios.length; r++) {
                                var el = radios[r];
                                var rLbl = findRadioLabel(doc, el);
                                var isTarget712 = targetCat === '7/12' && (rLbl.indexOf('७/१२') !== -1 || rLbl.indexOf('7/12') !== -1);
                                var isTarget8A = targetCat === '8A' && (rLbl.indexOf('८अ') !== -1 || rLbl.indexOf('8a') !== -1 || rLbl.indexOf('8-अ') !== -1);
                                if ((isTarget712 || isTarget8A) && !el.checked) {
                                    el.checked = true;
                                    triggerEvents(el);
                                    try { el.click(); } catch (e) {}
                                    pendingPostback = true;
                                    break;
                                }
                            }

                            if (!pendingPostback) {
                                for (var sr = 0; sr < radios.length; sr++) {
                                    var sEl = radios[sr];
                                    var sLbl = findRadioLabel(doc, sEl);
                                    if (sLbl.indexOf('नाव') !== -1 || sLbl.indexOf('नांव') !== -1 || sLbl.indexOf('first name') !== -1 || sLbl.indexOf('by name') !== -1 || sLbl.indexOf('khatedar') !== -1) {
                                        if (!sEl.checked) {
                                            sEl.checked = true;
                                            triggerEvents(sEl);
                                            try { sEl.click(); } catch (e) {}
                                            clickedSearchRadio = true;
                                            pendingPostback = true;
                                        }
                                        break;
                                    }
                                }
                            }
                        }

                        // Fill mobile and name fields (First Name gets ONLY first token)
                        var fillRes = fillNameAndMobileFields(doc, fullName, phoneInput, false);
                        if (fillRes.filledAnyName) {
                            didName = true;
                            if (statusParts.indexOf('Name filled') === -1) statusParts.push('Name filled');
                        }
                        if (fillRes.filledMobile && statusParts.indexOf('Mobile filled') === -1) {
                            statusParts.push('Mobile filled');
                        }
                    }

                    var needMore = pendingPostback || clickedSearchRadio || !didDistrict || !didTaluka || (villageInput && !didVillage) || (fullName && !didName);
                    if (attempt < 28 && needMore) {
                        if (window.__rvAutoFillTimer) { clearTimeout(window.__rvAutoFillTimer); }
                        window.__rvAutoFillTimer = setTimeout(function() { runStep(attempt + 1); }, 600);
                    }
                    if (window.MahabhulekhBridge && statusParts.length > 0) {
                        window.MahabhulekhBridge.reportAutoFillStatus(statusParts.join(' • '));
                    } else if (window.MahabhulekhBridge && attempt >= 4) {
                        window.MahabhulekhBridge.reportAutoFillStatus('Ready');
                    }
                }

                // Store latest fill context so MutationObserver re-applies after dynamic AJAX/popup updates
                window.__rvLatestFillCfg = {
                    district: districtInput,
                    taluka: talukaInput,
                    village: villageInput,
                    fullName: fullName,
                    phoneInput: phoneInput
                };

                if (!window.__rvDomObserverInstalled && document.body && window.MutationObserver) {
                    window.__rvDomObserverInstalled = true;
                    var moTimer = null;
                    var mo = new MutationObserver(function() {
                        if (moTimer) clearTimeout(moTimer);
                        moTimer = setTimeout(function() {
                            var cfg = window.__rvLatestFillCfg;
                            if (!cfg) return;
                            var docsList = allDocs();
                            for (var di = 0; di < docsList.length; di++) {
                                var dRef = docsList[di];
                                var roles = resolveRoleSelects(dRef);
                                var changedDist = false;
                                var changedTal = false;

                                if (roles.distSel && cfg.district && !roles.distSel.getAttribute('data-rv-user-picked')) {
                                    var dCur = roles.distSel.options[roles.distSel.selectedIndex];
                                    if (!dCur || isPlaceholderText(dCur.text) || !matchesLocation(dCur.text, cfg.district)) {
                                        var dRes = selectInDropdown(roles.distSel, cfg.district);
                                        if (dRes.matched && dRes.changed) {
                                            changedDist = true;
                                            if (window.MahabhulekhBridge) window.MahabhulekhBridge.reportAutoFillStatus('District: ' + dRes.label);
                                        }
                                    }
                                }
                                if (roles.talSel && cfg.taluka && !changedDist && !roles.talSel.getAttribute('data-rv-user-picked')) {
                                    var tCur = roles.talSel.options[roles.talSel.selectedIndex];
                                    if (!tCur || isPlaceholderText(tCur.text) || !matchesLocation(tCur.text, cfg.taluka)) {
                                        var tRes = selectInDropdown(roles.talSel, cfg.taluka);
                                        if (tRes.matched && tRes.changed) {
                                            changedTal = true;
                                            if (window.MahabhulekhBridge) window.MahabhulekhBridge.reportAutoFillStatus('Taluka: ' + tRes.label);
                                        }
                                    }
                                }
                                if (roles.vilSel && cfg.village && !changedDist && !changedTal && !roles.vilSel.getAttribute('data-rv-user-picked')) {
                                    var vCur = roles.vilSel.options[roles.vilSel.selectedIndex];
                                    if (!vCur || isPlaceholderText(vCur.text) || !matchesLocation(vCur.text, cfg.village)) {
                                        var vRes = selectInDropdown(roles.vilSel, cfg.village);
                                        if (vRes.matched && vRes.changed && window.MahabhulekhBridge) {
                                            window.MahabhulekhBridge.reportAutoFillStatus('Village: ' + vRes.label);
                                        }
                                    }
                                }
                                // Fill empty Name & Mobile inputs that appear dynamically after postbacks/popups
                                var mRes = fillNameAndMobileFields(dRef, cfg.fullName, cfg.phoneInput, true);
                                if (mRes.filledAnyName && window.MahabhulekhBridge) {
                                    window.MahabhulekhBridge.reportAutoFillStatus('Name filled');
                                } else if (mRes.filledMobile && window.MahabhulekhBridge) {
                                    window.MahabhulekhBridge.reportAutoFillStatus('Mobile filled');
                                }
                            }
                        }, 450);
                    });
                    mo.observe(document.body, { childList: true, subtree: true });
                }

                if (shouldResetState) {
                    window.__rvGoClickedUrl = null;
                    try {
                        var resetDocs = allDocs();
                        for (var rdi = 0; rdi < resetDocs.length; rdi++) {
                            var picked = resetDocs[rdi].querySelectorAll('select[data-rv-user-picked]');
                            for (var pi = 0; pi < picked.length; pi++) {
                                picked[pi].removeAttribute('data-rv-user-picked');
                            }
                        }
                    } catch (e) {}
                }

                if (window.__rvAutoFillTimer) { clearTimeout(window.__rvAutoFillTimer); }
                runStep(0);
            })();
        """.trimIndent()
    }

    /**
     * Scrapes the active Mahabhulekh/Digital Satbara DOM & iframes to detect rendered 7/12 or 8A extracts,
     * Survey/Gat/Khata numbers, and any list of matching village records.
     */
    fun buildScrapeInspectionScript(): String = """
        (function() {
            function collectDocs() {
                var docs = [document];
                var frames = document.querySelectorAll('iframe');
                for (var i = 0; i < frames.length; i++) {
                    try {
                        if (frames[i].contentDocument) docs.push(frames[i].contentDocument);
                    } catch (e) {}
                }
                return docs;
            }

            var docs = collectDocs();
            var fullText = '';
            var matches = [];

            for (var d = 0; d < docs.length; d++) {
                var doc = docs[d];
                if (doc.body) {
                    fullText += '\n' + (doc.body.innerText || '');
                }
                // Scrape survey/khata select options or result table rows
                var selects = doc.querySelectorAll('select');
                for (var s = 0; s < selects.length; s++) {
                    var sel = selects[s];
                    var meta = ((sel.id || '') + ' ' + (sel.name || '')).toLowerCase();
                    if (meta.indexOf('survey') !== -1 || meta.indexOf('gat') !== -1 || meta.indexOf('khata') !== -1) {
                        for (var o = 0; o < sel.options.length && matches.length < 30; o++) {
                            var opt = sel.options[o];
                            var t = (opt.text || '').trim();
                            if (t && t.indexOf('निवडा') === -1 && t.indexOf('Select') === -1) {
                                matches.push({ label: t, value: opt.value || t, hint: sel.id || sel.name || 'select' });
                            }
                        }
                    }
                }

                var rows = doc.querySelectorAll('table tr');
                for (var r = 0; r < rows.length && matches.length < 30; r++) {
                    var row = rows[r];
                    var link = row.querySelector('a, input[type="radio"], button');
                    var rowText = (row.innerText || '').replace(/\s+/g, ' ').trim();
                    if (link && rowText.length > 3 && rowText.length < 140) {
                        if (rowText.indexOf('नाव') === -1 && rowText.indexOf('गट') === -1) {
                            matches.push({ label: rowText, value: rowText, hint: 'row_' + r });
                        }
                    }
                }
            }

            var is8A = fullText.indexOf('८अ') !== -1 || fullText.indexOf('8A') !== -1 || fullText.indexOf('गाव नमुना ८') !== -1 || fullText.indexOf('खाते क्रमांक') !== -1;
            var is712 = fullText.indexOf('७/१२') !== -1 || fullText.indexOf('7/12') !== -1 || fullText.indexOf('गाव नमुना ७') !== -1 || fullText.indexOf('भोगवटादार') !== -1;
            var hasExtract = (is712 || is8A) && fullText.length > 350;

            var refMatch = fullText.match(/(?:गट\s*(?:क्र|नं)\.?|Survey\s*No\.?|Gat\s*No\.?|खाते\s*(?:क्र|नं)\.?|Khata\s*No\.?)[\s:\-]*([0-9\/अ-हa-zA-Z\-]+)/i);
            var refNo = refMatch && refMatch[1] ? refMatch[1].trim() : '';

            var cat = is8A && !is712 ? '8A' : '7/12';
            var status = hasExtract
                ? ('Detected ' + cat + ' extract' + (refNo ? (' (' + refNo + ')') : '') + ' — tap Scrape & Save')
                : (matches.length > 0 ? ('Found ' + matches.length + ' matching portal entries') : 'Navigate to 7/12 or 8A view to scrape');

            var payload = JSON.stringify({
                hasExtract: hasExtract,
                detectedCategory: cat,
                referenceNumber: refNo,
                statusMessage: status,
                matches: matches
            });
            if (window.MahabhulekhBridge) {
                window.MahabhulekhBridge.reportScrapeResult(payload);
            }
        })();
    """.trimIndent()

    /**
     * Prepares the active 7/12 or 8A extract for crisp, full-page capture:
     * 1. If a real PDF blob/data URI is available, sends the exact PDF bytes directly.
     * 2. Otherwise isolates the actual extract table/modal/iframe into a clean unclipped white root
     *    without the background search/CAPTCHA form so the saved PDF is full-size and readable.
     */
    fun buildPrepareExtractForCaptureScript(fallbackCategory: String): String {
        val qCat = JSONObject.quote(fallbackCategory)
        return """
            (function() {
                var fallbackCat = $qCat;

                function sendPdfBlob(blob, cat, refNo) {
                    try {
                        var r = new FileReader();
                        r.onloadend = function() {
                            var res = r.result || '';
                            var idx = res.indexOf(',');
                            if (idx > -1 && window.MahabhulekhBridge) {
                                window.MahabhulekhBridge.receiveBlobData(
                                    res.substring(idx + 1),
                                    'application/pdf',
                                    (cat === '8A' ? 'khate_8a.pdf' : 'satbara_7_12.pdf')
                                );
                                window.MahabhulekhBridge.onCaptureReady(JSON.stringify({
                                    mode: 'pdf',
                                    detectedCategory: cat,
                                    referenceNumber: refNo || ''
                                }));
                            }
                        };
                        r.readAsDataURL(blob);
                        return true;
                    } catch (e) {
                        return false;
                    }
                }

                function collectTextAndMeta() {
                    var fullText = (document.body ? document.body.innerText : '') || '';
                    var frames = document.querySelectorAll('iframe');
                    for (var i = 0; i < frames.length; i++) {
                        try {
                            if (frames[i].contentDocument && frames[i].contentDocument.body) {
                                fullText += '\n' + (frames[i].contentDocument.body.innerText || '');
                            }
                        } catch (e) {}
                    }
                    var is8A = fullText.indexOf('८अ') !== -1 || fullText.indexOf('8A') !== -1 || fullText.indexOf('गाव नमुना ८') !== -1;
                    var is712 = fullText.indexOf('७/१२') !== -1 || fullText.indexOf('7/12') !== -1 || fullText.indexOf('गाव नमुना ७') !== -1 || fullText.indexOf('भोगवटादार') !== -1;
                    var cat = (is8A && !is712) ? '8A' : (is712 ? '7/12' : fallbackCat);
                    var refMatch = fullText.match(/(?:गट\s*(?:क्र|नं)\.?|Survey\s*No\.?|Gat\s*No\.?|खाते\s*(?:क्र|नं)\.?|Khata\s*No\.?)[\s:\-]*([0-9\/अ-हa-zA-Z\-]+)/i);
                    var refNo = refMatch && refMatch[1] ? refMatch[1].trim() : '';
                    return { cat: cat, refNo: refNo, fullText: fullText };
                }

                var meta = collectTextAndMeta();

                // 1. Direct PDF bytes if captured via fetch / XHR / createObjectURL / data URL
                if (window.__rvLastPdfBlob) {
                    if (sendPdfBlob(window.__rvLastPdfBlob, meta.cat, meta.refNo)) return;
                }
                if (window.__rvLastPdfDataUrl && window.__rvLastPdfDataUrl.indexOf(',') > -1) {
                    var b64Direct = window.__rvLastPdfDataUrl.substring(window.__rvLastPdfDataUrl.indexOf(',') + 1);
                    if (window.MahabhulekhBridge) {
                        window.MahabhulekhBridge.receiveBlobData(b64Direct, 'application/pdf', meta.cat === '8A' ? 'khate_8a.pdf' : 'satbara_7_12.pdf');
                        window.MahabhulekhBridge.onCaptureReady(JSON.stringify({ mode: 'pdf', detectedCategory: meta.cat, referenceNumber: meta.refNo }));
                    }
                    return;
                }
                var pdfNodes = document.querySelectorAll('iframe[src], embed[src], object[data]');
                for (var p = 0; p < pdfNodes.length; p++) {
                    var pn = pdfNodes[p];
                    var pSrc = pn.getAttribute('src') || pn.getAttribute('data') || '';
                    if (pSrc.indexOf('data:application/pdf;base64,') === 0) {
                        var b64Node = pSrc.substring(pSrc.indexOf(',') + 1);
                        if (window.MahabhulekhBridge) {
                            window.MahabhulekhBridge.receiveBlobData(b64Node, 'application/pdf', meta.cat === '8A' ? 'khate_8a.pdf' : 'satbara_7_12.pdf');
                            window.MahabhulekhBridge.onCaptureReady(JSON.stringify({ mode: 'pdf', detectedCategory: meta.cat, referenceNumber: meta.refNo }));
                        }
                        return;
                    }
                    if (pSrc.indexOf('blob:') === 0 && window.__rvBlobRegistry && window.__rvBlobRegistry[pSrc]) {
                        if (sendPdfBlob(window.__rvBlobRegistry[pSrc], meta.cat, meta.refNo)) return;
                    }
                }

                // 2. Otherwise isolate ONLY the rendered 7/12 or 8A HTML extract cleanly into a full-size white sheet
                function looksLikeExtract(txt) {
                    if (!txt || txt.length < 80) return 0;
                    var markers = ['VIEW ONLY', 'NOT FOR LEGAL PURPOSE', 'गाव नमुना ७', 'गाव नमुना ८', 'भोगवटादार', 'हे.आर.चौ.मी', 'हे.आर', 'खरीप', 'रब्बी', 'निर्भेळ', 'कुळ आणि खंड', 'इतर अधिकार', 'पिकाखालील क्षेत्र', '७/१२', '८अ'];
                    var score = 0;
                    for (var i = 0; i < markers.length; i++) {
                        if (txt.indexOf(markers[i]) !== -1) score += 10;
                    }
                    return score;
                }

                var bestNode = null;
                var bestDoc = document;
                var bestScore = 0;

                // First prefer already-expanded extract overlay if present
                var expanded = document.querySelector('.rv-expanded-extract');
                if (expanded) {
                    bestNode = expanded;
                    bestScore = 999;
                }

                // Check same-origin iframes (Mahabhulekh often renders full 7/12 inside an iframe)
                var iframes = document.querySelectorAll('iframe');
                for (var fi = 0; fi < iframes.length; fi++) {
                    try {
                        var idoc = iframes[fi].contentDocument;
                        if (idoc && idoc.body) {
                            var sc = looksLikeExtract(idoc.body.innerText || '');
                            if (sc >= 20 && sc + 100 > bestScore) {
                                bestScore = sc + 100;
                                bestNode = idoc.body;
                                bestDoc = idoc;
                            }
                        }
                    } catch (e) {}
                }

                // Search main DOM for tightest container holding the entire extract without the search form
                if (!bestNode) {
                    var blocks = document.querySelectorAll('div, section, article, table');
                    for (var bi = 0; bi < blocks.length; bi++) {
                        var el = blocks[bi];
                        if (el.id === '__rv_close_extract_btn' || el.id === '__rv_capture_root') continue;
                        var cs = window.getComputedStyle(el);
                        if (cs.display === 'none' || cs.visibility === 'hidden') continue;
                        var txt = el.innerText || '';
                        if (txt.indexOf('Enter Captcha') !== -1 || txt.indexOf('सांकेतिक क्रमांक') !== -1) continue;
                        var s = looksLikeExtract(txt);
                        if (s >= 20) {
                            // Prefer larger marker score, and among ties prefer the container holding a table
                            var bonus = el.querySelector && el.querySelector('table') ? 15 : 0;
                            var lenPenalty = txt.length > 15000 ? -20 : 0;
                            var total = s + bonus + lenPenalty;
                            if (total > bestScore) {
                                bestScore = total;
                                bestNode = el;
                                bestDoc = document;
                            }
                        }
                    }
                }

                // Remove any prior capture wrapper
                var prevRoot = document.getElementById('__rv_capture_root');
                if (prevRoot && prevRoot.parentNode) prevRoot.parentNode.removeChild(prevRoot);

                var closeBtn = document.getElementById('__rv_close_extract_btn');
                if (closeBtn) closeBtn.style.visibility = 'hidden';

                var origScrollX = window.scrollX || 0;
                var origScrollY = window.scrollY || 0;
                window.__rvOrigScroll = { x: origScrollX, y: origScrollY };

                if (bestNode) {
                    var clone = bestNode.cloneNode(true);
                    // Copy pixel data for any <canvas> elements (e.g., pdf.js rendered extracts)
                    try {
                        var srcCanvases = bestNode.querySelectorAll('canvas');
                        var dstCanvases = clone.querySelectorAll('canvas');
                        for (var cv = 0; cv < srcCanvases.length && cv < dstCanvases.length; cv++) {
                            var dCtx = dstCanvases[cv].getContext('2d');
                            if (dCtx) {
                                dstCanvases[cv].width = srcCanvases[cv].width;
                                dstCanvases[cv].height = srcCanvases[cv].height;
                                dCtx.drawImage(srcCanvases[cv], 0, 0);
                            }
                        }
                    } catch (e) {}

                    // Remove close buttons / scripts from clone
                    var junk = clone.querySelectorAll('script, button[id="__rv_close_extract_btn"], #__rv_close_extract_btn');
                    for (var j = 0; j < junk.length; j++) {
                        if (junk[j].parentNode) junk[j].parentNode.removeChild(junk[j]);
                    }

                    // Expand all nested clipped boxes inside clone
                    var allCloned = clone.querySelectorAll('*');
                    for (var ac = 0; ac < allCloned.length; ac++) {
                        var ce = allCloned[ac];
                        if (ce.style) {
                            ce.style.maxHeight = 'none';
                            ce.style.overflow = 'visible';
                        }
                    }
                    if (clone.style) {
                        clone.style.position = 'static';
                        clone.style.width = '100%';
                        clone.style.height = 'auto';
                        clone.style.maxWidth = 'none';
                        clone.style.maxHeight = 'none';
                        clone.style.overflow = 'visible';
                        clone.style.background = '#ffffff';
                        clone.style.color = '#000000';
                        clone.style.margin = '0';
                        clone.style.padding = '8px';
                        clone.style.boxSizing = 'border-box';
                        clone.style.transform = 'none';
                    }
                    if (clone.classList) clone.classList.remove('rv-expanded-extract');

                    window.__rvOrigDocOverflow = {
                        htmlOverflow: document.documentElement.style.overflow || '',
                        htmlHeight: document.documentElement.style.height || '',
                        bodyOverflow: document.body.style.overflow || '',
                        bodyHeight: document.body.style.height || '',
                        bodyMargin: document.body.style.margin || '',
                        bodyPadding: document.body.style.padding || ''
                    };
                    document.documentElement.style.overflow = 'visible';
                    document.documentElement.style.height = 'auto';
                    document.body.style.overflow = 'visible';
                    document.body.style.height = 'auto';
                    document.body.style.margin = '0';
                    document.body.style.padding = '0';

                    var hiddenNodes = [];
                    var bodyKids = document.body.children;
                    for (var hk = 0; hk < bodyKids.length; hk++) {
                        var kid = bodyKids[hk];
                        if (kid.tagName === 'SCRIPT' || kid.tagName === 'STYLE') continue;
                        hiddenNodes.push({ el: kid, prevDisplay: kid.style.display });
                        kid.style.display = 'none';
                    }
                    window.__rvHiddenBeforeCapture = hiddenNodes;

                    var root = document.createElement('div');
                    root.id = '__rv_capture_root';
                    root.style.cssText = 'position:relative;top:0;left:0;width:100%;background:#ffffff;color:#000000;padding:8px;box-sizing:border-box;overflow:visible;z-index:2147483646;';
                    var innerWrap = document.createElement('div');
                    innerWrap.style.cssText = 'width:920px;min-width:920px;background:#ffffff;color:#000000;overflow:visible;';
                    innerWrap.appendChild(clone);
                    root.appendChild(innerWrap);

                    // Carry over same-origin iframe styles so table borders stay crisp
                    if (bestDoc !== document) {
                        var ist = bestDoc.querySelectorAll('style, link[rel="stylesheet"]');
                        for (var si = 0; si < ist.length; si++) {
                            root.appendChild(ist[si].cloneNode(true));
                        }
                    }

                    document.body.appendChild(root);
                    window.scrollTo(0, 0);

                    var unzoomedW = Math.max(innerWrap.scrollWidth || 0, clone.scrollWidth || 0, 920);
                    var unzoomedH = Math.max(innerWrap.scrollHeight || 0, clone.scrollHeight || 0, 400);
                    var viewportW = Math.max(document.documentElement.clientWidth || 0, window.innerWidth || 0, 320);

                    // Fit full extract width cleanly inside WebView viewport so right columns are never clipped
                    var fitZoom = 1.0;
                    if (unzoomedW > viewportW - 16) {
                        fitZoom = Math.max(0.3, (viewportW - 16) / unzoomedW);
                        innerWrap.style.zoom = String(fitZoom);
                    }
                    var renderedW = Math.ceil(unzoomedW * fitZoom) + 16;
                    var renderedH = Math.ceil(Math.max(root.scrollHeight || 0, unzoomedH * fitZoom) + 24);

                    if (window.MahabhulekhBridge) {
                        window.MahabhulekhBridge.onCaptureReady(JSON.stringify({
                            mode: 'html',
                            detectedCategory: meta.cat,
                            referenceNumber: meta.refNo,
                            contentWidth: Math.min(renderedW, 2400),
                            contentHeight: Math.min(renderedH, 10000),
                            preferLandscape: unzoomedW > 700 || unzoomedW >= unzoomedH * 0.85
                        }));
                    }
                } else {
                    if (window.MahabhulekhBridge) {
                        window.MahabhulekhBridge.onCaptureReady(JSON.stringify({
                            mode: 'html',
                            detectedCategory: meta.cat,
                            referenceNumber: meta.refNo,
                            contentWidth: document.documentElement.scrollWidth || 0,
                            contentHeight: document.documentElement.scrollHeight || 0,
                            preferLandscape: false
                        }));
                    }
                }
            })();
        """.trimIndent()
    }

    /**
     * Restores the portal page after isolated full-page capture completes.
     */
    fun buildRestoreAfterCaptureScript(): String = """
        (function() {
            var root = document.getElementById('__rv_capture_root');
            if (root && root.parentNode) root.parentNode.removeChild(root);
            var hidden = window.__rvHiddenBeforeCapture || [];
            for (var i = 0; i < hidden.length; i++) {
                try {
                    hidden[i].el.style.display = hidden[i].prevDisplay || '';
                } catch (e) {}
            }
            window.__rvHiddenBeforeCapture = null;
            if (window.__rvOrigDocOverflow) {
                var o = window.__rvOrigDocOverflow;
                document.documentElement.style.overflow = o.htmlOverflow;
                document.documentElement.style.height = o.htmlHeight;
                document.body.style.overflow = o.bodyOverflow;
                document.body.style.height = o.bodyHeight;
                document.body.style.margin = o.bodyMargin;
                document.body.style.padding = o.bodyPadding;
                window.__rvOrigDocOverflow = null;
            }
            var closeBtn = document.getElementById('__rv_close_extract_btn');
            if (closeBtn) closeBtn.style.visibility = 'visible';
            if (window.__rvOrigScroll) {
                try { window.scrollTo(window.__rvOrigScroll.x || 0, window.__rvOrigScroll.y || 0); } catch (e) {}
                window.__rvOrigScroll = null;
            }
        })();
    """.trimIndent()
}
