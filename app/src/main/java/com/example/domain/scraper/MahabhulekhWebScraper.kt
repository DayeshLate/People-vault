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
                    } catch (e) {}
                }

                function cleanOwnLabelText(el) {
                    if (!el) return '';
                    var tag = (el.tagName || '').toUpperCase();
                    if (tag === 'SELECT' || tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SCRIPT' || tag === 'STYLE') return '';
                    if (el.querySelector && el.querySelector('select, input, textarea')) return '';
                    return (el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 80);
                }

                function findFieldLabelText(docRef, el) {
                    var txt = '';
                    if (el.id) {
                        var lbl = docRef.querySelector('label[for="' + el.id.replace(/"/g, '') + '"]');
                        if (lbl) txt += ' ' + (lbl.textContent || '');
                    }
                    if (el.getAttribute && el.getAttribute('aria-label')) {
                        txt += ' ' + el.getAttribute('aria-label');
                    }
                    txt += ' ' + cleanOwnLabelText(el.previousElementSibling);
                    var parent = el.parentElement;
                    if (parent) {
                        // Only check parent text if it does NOT wrap multiple inputs/selects (avoids bleeding District/Taluka/Village labels together)
                        var controlsInParent = parent.querySelectorAll ? parent.querySelectorAll('select, input:not([type="hidden"])').length : 99;
                        if (controlsInParent <= 1) {
                            var ownNodes = '';
                            for (var c = 0; c < parent.childNodes.length; c++) {
                                var node = parent.childNodes[c];
                                if (node.nodeType === 3) {
                                    ownNodes += ' ' + (node.textContent || '');
                                } else if (node !== el) {
                                    ownNodes += ' ' + cleanOwnLabelText(node);
                                }
                            }
                            txt += ' ' + ownNodes.slice(0, 80);
                            // Handles table layouts like <td>जिल्हा निवडा</td><td><select/></td>
                            txt += ' ' + cleanOwnLabelText(parent.previousElementSibling);
                        }
                    }
                    return txt.replace(/\s+/g, ' ').toLowerCase().trim();
                }

                function getOptionTexts(sel, limit) {
                    var arr = [];
                    var max = Math.min(sel.options.length, limit);
                    for (var i = 0; i < max; i++) {
                        arr.push((sel.options[i].text || '').toLowerCase().trim());
                    }
                    return arr.join(' | ');
                }

                function classifySelectRole(docRef, sel) {
                    var idName = ((sel.id || '') + ' ' + (sel.name || '')).toLowerCase();
                    var label = findFieldLabelText(docRef, sel);
                    var placeholder = (sel.options && sel.options.length > 0 ? (sel.options[0].text || '') : '').toLowerCase().trim();
                    var strictMeta = idName + ' ' + label + ' ' + placeholder;

                    // Ignore survey/gat/khata/year/crop dropdowns
                    if (idName.indexOf('survey') !== -1 || idName.indexOf('gat') !== -1 || idName.indexOf('khata') !== -1 || idName.indexOf('sno') !== -1 || idName.indexOf('year') !== -1) {
                        return 'other';
                    }

                    // 1. Explicit ID / name checks (most reliable on Mahabhulekh & Digital Satbara ASP.NET pages)
                    // Avoid bare substrings like 'tal' which match words such as 'digital', 'portal', or 'total'.
                    if (/(ddlvil|vilid|vilname|vil_id|vil_name|village|vcode|ccode|gaon|gav\b)/.test(idName)) {
                        return 'village';
                    }
                    if (/(ddltal|talid|talname|tal_id|tal_name|taluka|tehsil|tahasil|tcode|txttal)/.test(idName)) {
                        return 'taluka';
                    }
                    if (/(ddldist|distid|distname|dist_id|dist_name|district|jilha|dcode|txtdist)/.test(idName)) {
                        return 'district';
                    }
                    if (/(ddldiv|divid|divname|div_id|div_name|division|vibhag)/.test(idName)) {
                        return 'division';
                    }

                    // 2. Explicit label / first-option placeholder checks (check exact selection prompts first)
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

                    // 3. Disambiguated multi-option content signature (prevents Thane taluka inside Thane district from matching District!)
                    var optsDump = getOptionTexts(sel, 20);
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
                                selectEl.selectedIndex = i;
                                selectEl.value = opts[i].value;
                                triggerEvents(selectEl);
                            }
                            return { matched: true, changed: changed, label: opts[i].text.trim() };
                        }
                    }
                    return { matched: false, changed: false, label: '' };
                }

                var statusParts = [];

                function runStep(attempt) {
                    var docs = allDocs();
                    var didDivision = false;
                    var didDistrict = false;
                    var didTaluka = false;
                    var didVillage = false;
                    var pendingPostback = false;

                    for (var d = 0; d < docs.length; d++) {
                        var doc = docs[d];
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

                        // Positional fallbacks only if explicit role wasn't found and adjacent select is unknown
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

                        // 1. Division dropdown (landing page)
                        if (divSel) {
                            var divRes = selectInDropdown(divSel, 'konkan');
                            if (divRes.matched) {
                                didDivision = true;
                                if (statusParts.indexOf('Division: ' + divRes.label) === -1) statusParts.push('Division: ' + divRes.label);
                                var goBtn = doc.querySelector('input[type="submit"][value*="Go"], button[id*="Go"], input[id*="Go"], button[type="submit"]');
                                if (goBtn && divSel.options.length > 1 && !distSel) {
                                    setTimeout(function() { try { goBtn.click(); } catch (e) {} }, 350);
                                    return;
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

                        // Fill mobile and name fields (First Name gets ONLY first token)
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
                            var combinedMeta = meta + ' ' + labelTxt;

                            if (cleanPhone && isMobileField(meta, labelTxt, inp)) {
                                if (inp.value !== cleanPhone) {
                                    inp.value = cleanPhone;
                                    triggerEvents(inp);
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
                                if (inp.value !== first) {
                                    inp.value = first;
                                    triggerEvents(inp);
                                }
                                filledAnyName = true;
                            } else if (
                                combinedMeta.indexOf('middle') !== -1 ||
                                combinedMeta.indexOf('mname') !== -1 ||
                                combinedMeta.indexOf('m_name') !== -1 ||
                                combinedMeta.indexOf('मधले') !== -1 ||
                                combinedMeta.indexOf('वडिलांचे') !== -1 ||
                                combinedMeta.indexOf('पतीचे') !== -1 ||
                                combinedMeta.indexOf('father') !== -1
                            ) {
                                if (inp.value !== middle) {
                                    inp.value = middle;
                                    triggerEvents(inp);
                                }
                            } else if (
                                combinedMeta.indexOf('last') !== -1 ||
                                combinedMeta.indexOf('lname') !== -1 ||
                                combinedMeta.indexOf('l_name') !== -1 ||
                                combinedMeta.indexOf('surname') !== -1 ||
                                combinedMeta.indexOf('आडनाव') !== -1
                            ) {
                                if (inp.value !== last) {
                                    inp.value = last;
                                    triggerEvents(inp);
                                }
                                filledAnyName = true;
                            } else if (
                                meta.indexOf('full name') !== -1 ||
                                meta.indexOf('fullname') !== -1
                            ) {
                                if (inp.value !== fullName) {
                                    inp.value = fullName;
                                    triggerEvents(inp);
                                }
                                filledAnyName = true;
                            } else if (
                                meta.indexOf('name') !== -1 ||
                                meta.indexOf('khatedar') !== -1 ||
                                meta.indexOf('owner') !== -1 ||
                                labelTxt.indexOf('खातेदार') !== -1 ||
                                labelTxt.indexOf('नाव') !== -1 ||
                                labelTxt.indexOf('नांव') !== -1
                            ) {
                                // Mahabhulekh search-by-name / first-name box expects ONLY first name
                                if (inp.value !== first) {
                                    inp.value = first;
                                    triggerEvents(inp);
                                }
                                filledAnyName = true;
                            }
                        }
                        if (filledAnyName && statusParts.indexOf('First name filled') === -1) {
                            statusParts.push('First name filled');
                        }
                        if (filledMobile && statusParts.indexOf('Mobile filled') === -1) {
                            statusParts.push('Mobile filled');
                        }
                    }

                    var needMore = pendingPostback || !didTaluka || (villageInput && !didVillage);
                    if (attempt < 16 && needMore) {
                        if (window.__rvAutoFillTimer) { clearTimeout(window.__rvAutoFillTimer); }
                        window.__rvAutoFillTimer = setTimeout(function() { runStep(attempt + 1); }, 700);
                    } else {
                        var summary = statusParts.length > 0
                            ? statusParts.join(' • ')
                            : 'Portal ready — select division or solve CAPTCHA';
                        if (window.MahabhulekhBridge) {
                            window.MahabhulekhBridge.reportAutoFillStatus(summary);
                        }
                    }
                }

                // Store latest fill context so MutationObserver re-applies after dynamic AJAX/popup updates
                window.__rvLatestFillCfg = {
                    district: districtInput,
                    taluka: talukaInput,
                    village: villageInput,
                    fullName: fullName,
                    cleanPhone: (phoneInput || '').replace(/[^0-9]/g, '').slice(-10)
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
                                // Auto-fill newly loaded Taluka / Village dropdowns if still on placeholder
                                var sels = dRef.querySelectorAll('select');
                                for (var si = 0; si < sels.length; si++) {
                                    var sEl = sels[si];
                                    var curTxt = sEl.options[sEl.selectedIndex] ? (sEl.options[sEl.selectedIndex].text || '').toLowerCase() : '';
                                    var isUnselected = !curTxt || curTxt.indexOf('निवडा') !== -1 || curTxt.indexOf('select') !== -1 || curTxt === '---' || curTxt === '--';
                                    if (!isUnselected) continue;
                                    var sRole = classifySelectRole(dRef, sEl);
                                    if (sRole === 'taluka' && cfg.taluka) {
                                        var tRes = selectInDropdown(sEl, cfg.taluka);
                                        if (tRes.matched && window.MahabhulekhBridge) {
                                            window.MahabhulekhBridge.reportAutoFillStatus('Taluka selected: ' + tRes.label);
                                        }
                                    } else if (sRole === 'village' && cfg.village) {
                                        var vRes = selectInDropdown(sEl, cfg.village);
                                        if (vRes.matched && window.MahabhulekhBridge) {
                                            window.MahabhulekhBridge.reportAutoFillStatus('Village selected: ' + vRes.label);
                                        }
                                    }
                                }
                                // Auto-fill mobile inputs inside newly opened popups
                                if (cfg.cleanPhone) {
                                    var mInputs = dRef.querySelectorAll('input[type="text"], input[type="tel"], input[type="number"], input:not([type])');
                                    for (var mi = 0; mi < mInputs.length; mi++) {
                                        var mEl = mInputs[mi];
                                        if (mEl.disabled || mEl.readOnly || mEl.value) continue;
                                        var mMeta = ((mEl.id || '') + ' ' + (mEl.name || '') + ' ' + (mEl.placeholder || '')).toLowerCase();
                                        var mParent = findFieldLabelText(dRef, mEl);
                                        var comb = mMeta + ' ' + mParent;
                                        if (comb.indexOf('captcha') === -1 && comb.indexOf('otp') === -1 &&
                                            ((mEl.type || '').toLowerCase() === 'tel' || comb.indexOf('mob') !== -1 || comb.indexOf('phone') !== -1 || comb.indexOf('मोबाईल') !== -1 || comb.indexOf('मोबाइल') !== -1)) {
                                            mEl.value = cfg.cleanPhone;
                                            triggerEvents(mEl);
                                            if (window.MahabhulekhBridge) {
                                                window.MahabhulekhBridge.reportAutoFillStatus('Mobile number auto-filled');
                                            }
                                        }
                                    }
                                }
                            }
                        }, 450);
                    });
                    mo.observe(document.body, { childList: true, subtree: true });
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
