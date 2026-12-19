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
                    'palghar': ['palghar', 'पालघर'],
                    'raigad': ['raigad', 'रायगड'],
                    'murbad': ['murbad', 'मुरबाड'],
                    'kalyan': ['kalyan', 'कल्याण'],
                    'bhiwandi': ['bhiwandi', 'भिवंडी'],
                    'shahapur': ['shahapur', 'shahpur', 'शहापूर'],
                    'ambernath': ['ambernath', 'ambarnath', 'अंबरनाथ'],
                    'ulhasnagar': ['ulhasnagar', 'उल्हासनगर'],
                    'vasai': ['vasai', 'वसई'],
                    'panvel': ['panvel', 'पनवेल'],
                    'karjat': ['karjat', 'कर्जत']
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
                    if (optLow.indexOf('निवडा') !== -1 || optLow.indexOf('select') !== -1 || optLow === '---' || optLow === '--') return false;
                    if (optLow === tgtLow || optLow.indexOf(tgtLow) !== -1 || tgtLow.indexOf(optLow) !== -1) return true;
                    var aliases = locationAliases[tgtLow];
                    if (aliases) {
                        for (var i = 0; i < aliases.length; i++) {
                            if (optLow.indexOf(aliases[i]) !== -1) return true;
                        }
                    }
                    var optClean = cleanVillageSuffix(optionText);
                    var tgtClean = cleanVillageSuffix(target);
                    var nOpt = normLatin(optClean);
                    var nTgt = normLatin(tgtClean);
                    if (nTgt.length >= 3 && (nOpt === nTgt || nOpt.indexOf(nTgt) !== -1 || nTgt.indexOf(nOpt) !== -1)) return true;
                    var sOpt = phoneticSkeleton(optClean);
                    var sTgt = phoneticSkeleton(tgtClean);
                    if (sTgt.length >= 3 && (sOpt === sTgt || sOpt.indexOf(sTgt) !== -1 || sTgt.indexOf(sOpt) !== -1)) return true;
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
                        var proto = window.HTMLInputElement && window.HTMLInputElement.prototype;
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
                        var proto = window.HTMLSelectElement && window.HTMLSelectElement.prototype;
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

                    var parent = el.parentElement;
                    if (parent) {
                        var pTag = (parent.tagName || '').toUpperCase();
                        var controlsInParent = parent.querySelectorAll ? parent.querySelectorAll('select, input:not([type="hidden"]), textarea').length : 99;
                        if (controlsInParent <= 1 || pTag === 'TD' || pTag === 'TH' || pTag === 'DD') {
                            // Collect parent's own label/text excluding child controls
                            var pPrev = collectPrecedingText(parent);
                            if (pPrev) parts.push(pPrev);
                            if (parent.closest) {
                                var fieldWrapper = parent.closest('.form-group, .input-group, .field, .col, [class*="col-"]');
                                if (fieldWrapper && fieldWrapper.querySelectorAll('select, input:not([type="hidden"]), textarea').length <= 1) {
                                    var wLabels = fieldWrapper.querySelectorAll('label, span[id*="lbl" i], span[id*="Label" i], th');
                                    for (var wl = 0; wl < wLabels.length && wl < 2; wl++) {
                                        var lt = cleanOwnLabelText(wLabels[wl]);
                                        if (lt) parts.push(lt);
                                    }
                                }
                            }
                        }
                        if (controlsInParent <= 1) {
                            for (var c = 0; c < parent.childNodes.length; c++) {
                                var node = parent.childNodes[c];
                                if (node !== el) {
                                    var nt = cleanOwnLabelText(node);
                                    if (nt) parts.push(nt);
                                }
                            }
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

                function classifySelectRole(docRef, sel) {
                    var idName = ((sel.id || '') + ' ' + (sel.name || '')).toLowerCase();
                    var label = findFieldLabelText(docRef, sel);
                    var placeholder = (sel.options && sel.options.length > 0 ? (sel.options[0].text || '') : '').toLowerCase().trim();
                    var strictMeta = idName + ' ' + label + ' ' + placeholder;

                    // Ignore survey/gat/khata/year/crop dropdowns
                    if (/survey|gat|khata|sno|year|fasal|pik|crop|hissa|subdiv/.test(idName)) {
                        return 'other';
                    }

                    // 1. Explicit ID / name checks (avoid bare 'tal' matching 'digital'/'portal'/'total')
                    if (/(?:^|[^a-z])(vill?|village|vcode|ccode|gaon|gav)(?:$|[^a-z])|(ddl|drp|dd|cmb|cbo|sel|lst|btn|txt)_?vill?|vill?_?(id|name|code|ddl|drp|select|list|box)/.test(idName)) {
                        return 'village';
                    }
                    if (/(?:^|[^a-z])(tal|taluka|tehsil|tahasil|tcode)(?:$|[^a-z])|(ddl|drp|dd|cmb|cbo|sel|lst|btn|txt)_?tal(?:uka)?|tal(?:uka)?_?(id|name|code|ddl|drp|select|list|box)/.test(idName)) {
                        return 'taluka';
                    }
                    if (/(?:^|[^a-z])(dist|district|jilha|dcode)(?:$|[^a-z])|(ddl|drp|dd|cmb|cbo|sel|lst|btn|txt)_?dist(?:rict)?|dist(?:rict)?_?(id|name|code|ddl|drp|select|list|box)/.test(idName)) {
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

                    // 3. Disambiguated multi-option content signature (scan up to 150 options so Thane near end of 36 districts matches!)
                    var optsDump = getOptionTexts(sel, 150);
                    var hasKonkan = optsDump.indexOf('कोकण') !== -1 || optsDump.indexOf('konkan') !== -1;
                    var hasOtherDiv = optsDump.indexOf('पुणे') !== -1 || optsDump.indexOf('pune') !== -1 || optsDump.indexOf('नाशिक') !== -1 || optsDump.indexOf('nashik') !== -1 || optsDump.indexOf('नागपूर') !== -1 || optsDump.indexOf('nagpur') !== -1 || optsDump.indexOf('अमरावती') !== -1;
                    if (hasKonkan && hasOtherDiv) {
                        return 'division';
                    }

                    var hasThane = optsDump.indexOf('ठाणे') !== -1 || optsDump.indexOf('thane') !== -1;
                    var hasOtherDist = optsDump.indexOf('पालघर') !== -1 || optsDump.indexOf('palghar') !== -1 || optsDump.indexOf('रायगड') !== -1 || optsDump.indexOf('raigad') !== -1 || optsDump.indexOf('रत्नागिरी') !== -1 || optsDump.indexOf('सिंधुदुर्ग') !== -1;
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
                    var selects = Array.prototype.slice.call(doc.querySelectorAll('select'));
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
                        if (divSel) {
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
                                    if (goBtn && !window.__rvGoClicked) {
                                        window.__rvGoClicked = true;
                                        setTimeout(function() { try { goBtn.click(); } catch (e) {} }, 350);
                                        return;
                                    }
                                }
                            }
                        }

                        // 2. District dropdown
                        var districtJustChanged = false;
                        if (distSel) {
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
                        if (talSel && talukaInput && !districtJustChanged) {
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
                        if (vilSel && villageInput && !districtJustChanged && !talukaJustChanged) {
                            var vilRes = selectInDropdown(vilSel, villageInput);
                            if (vilRes.matched) {
                                didVillage = true;
                                if (statusParts.indexOf('Village: ' + vilRes.label) === -1) statusParts.push('Village: ' + vilRes.label);
                            }
                        }

                        // Select 7/12 or 8A radio / label
                        var radios = doc.querySelectorAll('input[type="radio"]');
                        for (var r = 0; r < radios.length; r++) {
                            var el = radios[r];
                            var rLbl = ((el.value || '') + ' ' + findFieldLabelText(doc, el) + ' ' + (el.parentElement ? (el.parentElement.textContent || '') : '')).trim();
                            var isTarget712 = targetCat === '7/12' && (rLbl.indexOf('७/१२') !== -1 || rLbl.indexOf('7/12') !== -1);
                            var isTarget8A = targetCat === '8A' && (rLbl.indexOf('८अ') !== -1 || rLbl.toLowerCase().indexOf('8a') !== -1 || rLbl.indexOf('8-अ') !== -1);
                            if ((isTarget712 || isTarget8A) && !el.checked) {
                                el.checked = true;
                                triggerEvents(el);
                                try { el.click(); } catch (e) {}
                                pendingPostback = true;
                            }
                        }

                        // Select "Search by Name" radio if present
                        for (var sr = 0; sr < radios.length; sr++) {
                            var sEl = radios[sr];
                            var sLbl = (findFieldLabelText(doc, sEl) + ' ' + ((sEl.parentElement ? sEl.parentElement.textContent : '') || '')).toLowerCase();
                            if ((sLbl.indexOf('नाव') !== -1 || sLbl.indexOf('नांव') !== -1 || sLbl.indexOf('first name') !== -1 || sLbl.indexOf('by name') !== -1 || sLbl.indexOf('khatedar') !== -1) && !sEl.checked) {
                                sEl.checked = true;
                                triggerEvents(sEl);
                                try { sEl.click(); } catch (e) {}
                                clickedSearchRadio = true;
                                pendingPostback = true;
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
                    if (attempt < 20 && needMore) {
                        if (window.__rvAutoFillTimer) { clearTimeout(window.__rvAutoFillTimer); }
                        window.__rvAutoFillTimer = setTimeout(function() { runStep(attempt + 1); }, 650);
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

                                if (roles.distSel && cfg.district) {
                                    var dCur = roles.distSel.options[roles.distSel.selectedIndex];
                                    if (!dCur || isPlaceholderText(dCur.text)) {
                                        var dRes = selectInDropdown(roles.distSel, cfg.district);
                                        if (dRes.matched && dRes.changed) {
                                            changedDist = true;
                                            if (window.MahabhulekhBridge) window.MahabhulekhBridge.reportAutoFillStatus('District: ' + dRes.label);
                                        }
                                    }
                                }
                                if (roles.talSel && cfg.taluka && !changedDist) {
                                    var tCur = roles.talSel.options[roles.talSel.selectedIndex];
                                    if (!tCur || isPlaceholderText(tCur.text)) {
                                        var tRes = selectInDropdown(roles.talSel, cfg.taluka);
                                        if (tRes.matched && tRes.changed) {
                                            changedTal = true;
                                            if (window.MahabhulekhBridge) window.MahabhulekhBridge.reportAutoFillStatus('Taluka: ' + tRes.label);
                                        }
                                    }
                                }
                                if (roles.vilSel && cfg.village && !changedDist && !changedTal) {
                                    var vCur = roles.vilSel.options[roles.vilSel.selectedIndex];
                                    if (!vCur || isPlaceholderText(vCur.text)) {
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

                window.__rvGoClicked = false;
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
