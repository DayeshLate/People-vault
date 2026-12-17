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

class MahabhulekhJsBridge(
    private val onAutoFillStatus: (String) -> Unit,
    private val onScrapeInspection: (ScrapeInspectionResult) -> Unit,
    private val onCapturedBlobBase64: (base64Data: String, mimeType: String, fileName: String) -> Unit,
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
                    if (!blob || blob.size > 10 * 1024 * 1024) return;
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
                                filename || 'mahabhulekh_extract'
                            );
                        }
                    };
                    reader.readAsDataURL(blob);
                } catch (e) {}
            }

            var origCreateObjectURL = URL.createObjectURL;
            window.__rvBlobRegistry = window.__rvBlobRegistry || {};
            URL.createObjectURL = function(obj) {
                var url = origCreateObjectURL.call(URL, obj);
                try {
                    if (obj && obj instanceof Blob) {
                        window.__rvBlobRegistry[url] = obj;
                        var t = (obj.type || '').toLowerCase();
                        if (t.indexOf('pdf') !== -1) {
                            sendBlob(obj, 'satbara_extract.pdf');
                        }
                    }
                } catch (e) {}
                return url;
            };

            document.addEventListener('click', function(ev) {
                var a = ev.target && ev.target.closest ? ev.target.closest('a[href]') : null;
                if (!a) return;
                var href = a.getAttribute('href') || '';
                if (href.indexOf('blob:') === 0 && window.__rvBlobRegistry[href]) {
                    sendBlob(window.__rvBlobRegistry[href], a.getAttribute('download') || 'extract.pdf');
                }
            }, true);
        })();
    """.trimIndent()

    /**
     * Builds a safe DOM automation script that fills Division (Konkan), District, Taluka, Village,
     * Record Type (7/12 or 8A), Person Name, and Phone Number into Mahabhulekh / Digital Satbara forms.
     */
    fun buildAutoFillScript(person: PersonEntity, targetCategory: String): String {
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

                var locationAliases = {
                    'konkan': ['konkan', 'kokan', 'कोकण'],
                    'thane': ['thane', 'ठाणे'],
                    'murbad': ['murbad', 'मुरबाड'],
                    'kalyan': ['kalyan', 'कल्याण'],
                    'bhiwandi': ['bhiwandi', 'भिवंडी'],
                    'shahapur': ['shahapur', 'shahpur', 'शहापूर'],
                    'ambernath': ['ambernath', 'ambarnath', 'अंबरनाथ'],
                    'ulhasnagar': ['ulhasnagar', 'उल्हासनगर']
                };

                // Simple Devanagari <-> Latin phonetic normalizer for matching Marathi village names
                var devMap = {
                    'अ':'a','आ':'a','इ':'i','ई':'i','उ':'u','ऊ':'u','ए':'e','ऐ':'ai','ओ':'o','औ':'au',
                    'क':'k','ख':'kh','ग':'g','घ':'gh','च':'ch','छ':'chh','ज':'j','झ':'jh',
                    'ट':'t','ठ':'th','ड':'d','ढ':'dh','ण':'n','त':'t','थ':'th','द':'d','ध':'dh','न':'n',
                    'प':'p','फ':'ph','ब':'b','भ':'bh','म':'m','य':'y','र':'r','ल':'l','ळ':'l','व':'v',
                    'श':'sh','ष':'sh','स':'s','ह':'h','क्ष':'ksh','ज्ञ':'dny',
                    'ा':'a','ि':'i','ी':'i','ु':'u','ू':'u','े':'e','ै':'ai','ो':'o','ौ':'au','ं':'n','ः':'h','्':''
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
                        .replace(/w/g, 'v').replace(/[^a-z0-9]/g, '');
                }

                function matchesLocation(optionText, target) {
                    if (!optionText || !target) return false;
                    var optLow = optionText.toLowerCase().trim();
                    var tgtLow = target.toLowerCase().trim();
                    if (optLow.indexOf('निवडा') !== -1 || optLow.indexOf('select') !== -1) return false;
                    if (optLow.indexOf(tgtLow) !== -1 || tgtLow.indexOf(optLow) !== -1) return true;
                    var aliases = locationAliases[tgtLow];
                    if (aliases) {
                        for (var i = 0; i < aliases.length; i++) {
                            if (optLow.indexOf(aliases[i]) !== -1) return true;
                        }
                    }
                    var nOpt = normLatin(optionText);
                    var nTgt = normLatin(target);
                    if (nTgt.length >= 3 && (nOpt.indexOf(nTgt) !== -1 || nTgt.indexOf(nOpt) !== -1)) return true;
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
                    } catch (e) {}
                }

                function selectInDropdown(selectEl, targetText) {
                    if (!selectEl || !targetText) return false;
                    var opts = selectEl.options;
                    for (var i = 0; i < opts.length; i++) {
                        if (matchesLocation(opts[i].text, targetText) || matchesLocation(opts[i].value, targetText)) {
                            if (selectEl.selectedIndex !== i) {
                                selectEl.selectedIndex = i;
                                selectEl.value = opts[i].value;
                                triggerEvents(selectEl);
                            }
                            return opts[i].text.trim();
                        }
                    }
                    return false;
                }

                var statusParts = [];

                function runStep(attempt) {
                    var docs = allDocs();
                    var didDivision = false;
                    var didDistrict = false;
                    var didTaluka = false;
                    var didVillage = false;

                    for (var d = 0; d < docs.length; d++) {
                        var doc = docs[d];
                        var selects = Array.prototype.slice.call(doc.querySelectorAll('select'));

                        for (var s = 0; s < selects.length; s++) {
                            var sel = selects[s];
                            var idName = ((sel.id || '') + ' ' + (sel.name || '')).toLowerCase();
                            var optTextDump = Array.prototype.slice.call(sel.options).slice(0, 6).map(function(o) { return o.text; }).join(' ');

                            // Division dropdown (landing page)
                            if (idName.indexOf('div') !== -1 || idName.indexOf('vibhag') !== -1 || optTextDump.indexOf('कोकण') !== -1 || optTextDump.indexOf('Konkan') !== -1) {
                                var divMatch = selectInDropdown(sel, 'konkan');
                                if (divMatch) {
                                    didDivision = true;
                                    statusParts.push('Division: ' + divMatch);
                                    var goBtn = doc.querySelector('input[type="submit"][value*="Go"], button[id*="Go"], input[id*="Go"], button[type="submit"]');
                                    if (goBtn && sel.options.length > 1) {
                                        setTimeout(function() { try { goBtn.click(); } catch (e) {} }, 350);
                                        return;
                                    }
                                }
                            }

                            // District dropdown
                            if (idName.indexOf('dist') !== -1 || idName.indexOf('jilha') !== -1 || optTextDump.indexOf('ठाणे') !== -1 || optTextDump.indexOf('Thane') !== -1) {
                                var distMatch = selectInDropdown(sel, districtInput || 'Thane');
                                if (distMatch) {
                                    didDistrict = true;
                                    if (statusParts.indexOf('District: ' + distMatch) === -1) statusParts.push('District: ' + distMatch);
                                }
                            }

                            // Taluka dropdown
                            if (talukaInput && (idName.indexOf('tal') !== -1 || idName.indexOf('tahasil') !== -1 || optTextDump.indexOf('मुरबाड') !== -1 || optTextDump.indexOf('Murbad') !== -1)) {
                                var talMatch = selectInDropdown(sel, talukaInput);
                                if (talMatch) {
                                    didTaluka = true;
                                    if (statusParts.indexOf('Taluka: ' + talMatch) === -1) statusParts.push('Taluka: ' + talMatch);
                                }
                            }

                            // Village dropdown
                            if (villageInput && (idName.indexOf('vil') !== -1 || idName.indexOf('gav') !== -1 || idName.indexOf('gaon') !== -1 || selects.indexOf(sel) >= 2)) {
                                var vilMatch = selectInDropdown(sel, villageInput);
                                if (vilMatch) {
                                    didVillage = true;
                                    if (statusParts.indexOf('Village: ' + vilMatch) === -1) statusParts.push('Village: ' + vilMatch);
                                }
                            }
                        }

                        // Select 7/12 or 8A radio / label
                        var radios = doc.querySelectorAll('input[type="radio"], label, a, button');
                        for (var r = 0; r < radios.length; r++) {
                            var el = radios[r];
                            var txt = (el.textContent || el.value || '').trim();
                            var isTarget712 = targetCat === '7/12' && (txt === '7/12' || txt === '७/१२' || txt.indexOf('७/१२') !== -1 || txt.indexOf('7/12') !== -1);
                            var isTarget8A = targetCat === '8A' && (txt === '8A' || txt === '८अ' || txt.indexOf('८अ') !== -1 || txt.indexOf('8A') !== -1);
                            if ((isTarget712 || isTarget8A) && el.tagName === 'INPUT' && !el.checked) {
                                el.checked = true;
                                triggerEvents(el);
                                try { el.click(); } catch (e) {}
                            }
                        }

                        // Select "Search by Name" radio if present
                        var searchRadios = doc.querySelectorAll('input[type="radio"]');
                        for (var sr = 0; sr < searchRadios.length; sr++) {
                            var sEl = searchRadios[sr];
                            var parentTxt = (sEl.parentElement ? sEl.parentElement.textContent : '') || '';
                            if ((parentTxt.indexOf('नाव') !== -1 || parentTxt.toLowerCase().indexOf('name') !== -1) && !sEl.checked) {
                                sEl.checked = true;
                                triggerEvents(sEl);
                                try { sEl.click(); } catch (e) {}
                            }
                        }

                        // Normalize 10-digit Indian mobile number
                        var rawDigits = (phoneInput || '').replace(/[^0-9]/g, '');
                        var cleanPhone = rawDigits.length > 10 ? rawDigits.slice(-10) : rawDigits;

                        function findFieldLabelText(docRef, el) {
                            var txt = '';
                            if (el.id) {
                                var lbl = docRef.querySelector('label[for="' + el.id.replace(/"/g, '') + '"]');
                                if (lbl) txt += ' ' + (lbl.textContent || '');
                            }
                            if (el.parentElement) {
                                txt += ' ' + (el.parentElement.textContent || '').slice(0, 120);
                            }
                            return txt.toLowerCase();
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

                        // Fill mobile and name fields
                        var parts = (fullName || '').trim().split(/\s+/).filter(Boolean);
                        var first = parts[0] || '';
                        var middle = parts.length > 2 ? parts[1] : '';
                        var last = parts.length > 1 ? parts[parts.length - 1] : '';
                        var inputs = doc.querySelectorAll('input[type="text"], input[type="tel"], input[type="number"], input:not([type])');
                        var filledAnyName = false;
                        var filledMobile = false;
                        for (var k = 0; k < inputs.length; k++) {
                            var inp = inputs[k];
                            if (inp.disabled || inp.readOnly) continue;
                            var meta = ((inp.id || '') + ' ' + (inp.name || '') + ' ' + (inp.placeholder || '') + ' ' + (inp.getAttribute('aria-label') || '')).toLowerCase();
                            if (meta.indexOf('captcha') !== -1) continue;
                            var labelTxt = findFieldLabelText(doc, inp);

                            if (cleanPhone && isMobileField(meta, labelTxt, inp)) {
                                if (inp.value !== cleanPhone) {
                                    inp.value = cleanPhone;
                                    triggerEvents(inp);
                                }
                                filledMobile = true;
                            } else if (meta.indexOf('first') !== -1 || meta.indexOf('fname') !== -1) {
                                inp.value = first; triggerEvents(inp); filledAnyName = true;
                            } else if (meta.indexOf('middle') !== -1 || meta.indexOf('mname') !== -1) {
                                inp.value = middle; triggerEvents(inp);
                            } else if (meta.indexOf('last') !== -1 || meta.indexOf('lname') !== -1 || meta.indexOf('surname') !== -1) {
                                inp.value = last; triggerEvents(inp); filledAnyName = true;
                            } else if (meta.indexOf('name') !== -1 || meta.indexOf('khatedar') !== -1 || meta.indexOf('owner') !== -1) {
                                inp.value = fullName; triggerEvents(inp); filledAnyName = true;
                            }
                        }
                        if (filledAnyName && statusParts.indexOf('Name filled') === -1) {
                            statusParts.push('Name filled');
                        }
                        if (filledMobile && statusParts.indexOf('Mobile filled') === -1) {
                            statusParts.push('Mobile filled');
                        }
                    }

                    if (attempt < 7 && (!didTaluka || (villageInput && !didVillage))) {
                        if (window.__rvAutoFillTimer) { clearTimeout(window.__rvAutoFillTimer); }
                        window.__rvAutoFillTimer = setTimeout(function() { runStep(attempt + 1); }, 650);
                    } else {
                        var summary = statusParts.length > 0
                            ? statusParts.join(' • ')
                            : 'Portal ready — select division or solve CAPTCHA';
                        if (window.MahabhulekhBridge) {
                            window.MahabhulekhBridge.reportAutoFillStatus(summary);
                        }
                    }
                }

                // Watch for dynamically opened mobile/7-12 popups inside the page and auto-fill mobile number
                if (!window.__rvMobileObserverInstalled && document.body && window.MutationObserver) {
                    window.__rvMobileObserverInstalled = true;
                    window.__rvLastCleanPhone = (phoneInput || '').replace(/[^0-9]/g, '').slice(-10);
                    var moTimer = null;
                    var mo = new MutationObserver(function() {
                        if (!window.__rvLastCleanPhone) return;
                        if (moTimer) clearTimeout(moTimer);
                        moTimer = setTimeout(function() {
                            var docsList = allDocs();
                            for (var di = 0; di < docsList.length; di++) {
                                var dRef = docsList[di];
                                var mInputs = dRef.querySelectorAll('input[type="text"], input[type="tel"], input[type="number"], input:not([type])');
                                for (var mi = 0; mi < mInputs.length; mi++) {
                                    var mEl = mInputs[mi];
                                    if (mEl.disabled || mEl.readOnly || mEl.value) continue;
                                    var mMeta = ((mEl.id || '') + ' ' + (mEl.name || '') + ' ' + (mEl.placeholder || '')).toLowerCase();
                                    var mParent = (mEl.parentElement ? (mEl.parentElement.textContent || '') : '').toLowerCase().slice(0, 120);
                                    var comb = mMeta + ' ' + mParent;
                                    if (comb.indexOf('captcha') === -1 && comb.indexOf('otp') === -1 &&
                                        ((mEl.type || '').toLowerCase() === 'tel' || comb.indexOf('mob') !== -1 || comb.indexOf('phone') !== -1 || comb.indexOf('मोबाईल') !== -1 || comb.indexOf('मोबाइल') !== -1)) {
                                        mEl.value = window.__rvLastCleanPhone;
                                        triggerEvents(mEl);
                                        if (window.MahabhulekhBridge) {
                                            window.MahabhulekhBridge.reportAutoFillStatus('Mobile number auto-filled');
                                        }
                                    }
                                }
                            }
                        }, 450);
                    });
                    mo.observe(document.body, { childList: true, subtree: true });
                } else {
                    window.__rvLastCleanPhone = (phoneInput || '').replace(/[^0-9]/g, '').slice(-10);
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
}
