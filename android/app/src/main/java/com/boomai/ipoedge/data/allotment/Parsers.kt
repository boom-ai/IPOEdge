package com.boomai.ipoedge.data.allotment

/*
 * Pure response parsers: (pan, body) -> AllotmentResult. No I/O, no Android APIs.
 *
 * Golden rule: anything we cannot positively read becomes ERROR (never NOT_ALLOTTED / NOT_APPLIED).
 * NOT_APPLIED is returned only when the registrar explicitly says "no record" or returns an empty result set.
 */

internal object Parse {
    val NO_RECORD = Regex(
        "no\\s+records?\\s+(found|available)|records?\\s+not\\s+found|could\\s+not\\s+find\\s+any\\s+application|" +
            "no\\s+data\\s+found|no\\s+application\\s+found|no\\s+bids?\\s+found|not\\s+applied",
        RegexOption.IGNORE_CASE
    )

    fun result(
        registrar: String, pan: String, state: AllotmentState,
        applied: Int? = null, allotted: Int? = null, name: String? = null,
        category: String? = null, message: String? = null
    ) = AllotmentResult(
        pan = pan, state = state, sharesApplied = applied, sharesAllotted = allotted,
        applicantName = name?.takeIf { it.isNotBlank() }, category = category?.takeIf { it.isNotBlank() },
        message = message?.let { PanUtil.redact(it, pan) }, registrar = registrar
    )

    fun error(registrar: String, pan: String, message: String) =
        result(registrar, pan, AllotmentState.ERROR, message = message)

    fun notApplied(registrar: String, pan: String, message: String = "No application found for this PAN") =
        result(registrar, pan, AllotmentState.NOT_APPLIED, message = message)

    /** Aggregate several application rows for one PAN. [allotted] null in any row => unknown => ERROR. */
    fun aggregate(
        registrar: String, pan: String, rows: List<Triple<Int?, Int?, String?>>, name: String?, category: String? = null
    ): AllotmentResult {
        if (rows.isEmpty()) return notApplied(registrar, pan)
        if (rows.any { it.second == null }) return error(registrar, pan, "Allotted quantity missing in response")
        val allotted = rows.sumOf { it.second!!.toLong() }
        if (allotted > Int.MAX_VALUE) return error(registrar, pan, "Quantity out of range")
        val applied = if (rows.all { it.first != null }) rows.sumOf { it.first!!.toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else null
        return result(
            registrar, pan,
            if (allotted > 0) AllotmentState.ALLOTTED else AllotmentState.NOT_ALLOTTED,
            applied = applied, allotted = allotted.toInt(), name = name, category = category
        )
    }

    fun qty(v: Any?): Int? = when (v) {
        null -> null
        is Number -> {
            val d = v.toDouble()
            if (d >= 0 && d == Math.floor(d) && d <= Int.MAX_VALUE) d.toInt() else null
        }
        is String -> HtmlUtil.quantity(v)
        else -> null
    }

    fun snippet(text: String, max: Int = 80): String = text.replace(Regex("\\s+"), " ").trim().take(max)
}

/* ------------------------------------------------------------------ KFINTECH */

object KfintechParser {
    const val CODE = "KFINTECH"
    private val NOT_FOUND_ERR = Regex("record\\s*not\\s*found|not\\s*found|no\\s*record|bad\\s*req", RegexOption.IGNORE_CASE)

    /**
     * Body of GET .../prod/api/query?type=pan (PAN in `reqparam` header, issue in `client_id` header).
     * Shape: {"data":[{"Company","Name","Appln_No","App_Shares","All_Shares","Pan_No","DP_CLID","Consumer"}]}
     * or {"error":"Record Not Found"}.
     */
    fun parse(pan: String, body: String, issueName: String? = null, httpStatus: Int = 200): AllotmentResult {
        val json = MiniJson.parseOrNull(body)
        val root = MiniJson.obj(json)
        if (root != null) {
            val err = MiniJson.str(MiniJson.get(root, "error"))
            if (err != null) {
                return if (NOT_FOUND_ERR.containsMatchIn(err)) Parse.notApplied(CODE, pan)
                else Parse.error(CODE, pan, "KFintech: ${Parse.snippet(err)}")
            }
        }
        if (json == null) {
            return if (httpStatus == 404) Parse.notApplied(CODE, pan)
            else Parse.error(CODE, pan, "Unreadable KFintech response")
        }
        val data: Any? = if (root != null) MiniJson.get(root, "data", "records") else json
        val list: List<Map<String, Any?>> = when (data) {
            is List<*> -> data.mapNotNull { MiniJson.obj(it) }
            is Map<*, *> -> listOfNotNull(MiniJson.obj(data))
            else -> return Parse.error(CODE, pan, "KFintech payload has no records")
        }
        if (list.isEmpty()) return Parse.notApplied(CODE, pan)

        // Drop sentinel rows ("NO RECORD FOUND").
        val real = list.filterNot { row ->
            val n = MiniJson.str(MiniJson.get(row, "Name")).orEmpty()
            Parse.NO_RECORD.containsMatchIn(n) || Regex("no\\s*record", RegexOption.IGNORE_CASE).containsMatchIn(n)
        }
        if (real.isEmpty()) return Parse.notApplied(CODE, pan)

        // If the response spans several companies, keep only the requested issue.
        var rows = real
        val companies = real.mapNotNull { MiniJson.str(MiniJson.get(it, "Company", "company")) }
        if (issueName != null && companies.map { IssueMatcher.normalize(it) }.distinct().size > 1) {
            rows = real.filter { r ->
                val c = MiniJson.str(MiniJson.get(r, "Company", "company"))
                c != null && IssueMatcher.isMatch(c, issueName)
            }
            if (rows.isEmpty()) return Parse.notApplied(CODE, pan)
        }

        val triples = rows.map {
            Triple(
                Parse.qty(MiniJson.get(it, "App_Shares", "Applied_Shares")),
                Parse.qty(MiniJson.get(it, "All_Shares", "Alloted_Shares", "Allotted_Shares")),
                MiniJson.str(MiniJson.get(it, "Appln_No"))
            )
        }
        val name = rows.firstNotNullOfOrNull { MiniJson.str(MiniJson.get(it, "Name"))?.takeIf { n -> n.isNotBlank() } }
        val category = rows.firstNotNullOfOrNull { MiniJson.str(MiniJson.get(it, "Consumer", "Category"))?.takeIf { n -> n.isNotBlank() } }
        return Parse.aggregate(CODE, pan, triples, name, category)
    }

    fun findBundlePath(indexHtml: String): String? =
        Regex("src=[\"']([^\"']*main[^\"']*\\.js)[\"']", RegexOption.IGNORE_CASE).find(indexHtml)?.groupValues?.get(1)

    /** The issue master list is compiled into the SPA bundle as a JSON literal of {clientId, name}. */
    fun parseIssuesFromBundle(js: String): List<RegistrarIssue> {
        val direct = scanBundle(js)
        if (direct.isNotEmpty() || !js.contains("\\\"")) return direct
        // The literal sits inside a JS string: quotes are backslash-escaped.
        return scanBundle(js.replace("\\\"", "\""))
    }

    private fun scanBundle(js: String): List<RegistrarIssue> {
        var idx = js.indexOf("clientId")
        while (idx != -1) {
            val start = js.lastIndexOf('[', idx)
            if (start != -1) {
                val raw = balancedArray(js, start)
                if (raw != null) {
                    val parsed = MiniJson.arr(MiniJson.parseOrNull(raw))
                        ?: MiniJson.arr(MiniJson.parseOrNull(raw.replace("\\\"", "\"").replace("\\'", "'")))
                    val issues = parsed?.mapNotNull { MiniJson.obj(it) }?.mapNotNull { o ->
                        val id = MiniJson.str(MiniJson.get(o, "clientId"))?.trim().orEmpty()
                        val name = MiniJson.str(MiniJson.get(o, "name"))?.trim().orEmpty()
                        if (id.isNotEmpty() && name.isNotEmpty()) RegistrarIssue(CODE, id, name) else null
                    }.orEmpty()
                    if (issues.isNotEmpty()) return issues
                }
            }
            idx = js.indexOf("clientId", idx + 1)
        }
        return emptyList()
    }

    private fun balancedArray(s: String, start: Int): String? {
        var depth = 0
        var inStr = false
        var esc = false
        var i = start
        while (i < s.length) {
            val c = s[i]
            if (inStr) {
                if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
            } else when (c) {
                '"' -> inStr = true
                '[' -> depth++
                ']' -> { depth--; if (depth == 0) return s.substring(start, i + 1) }
            }
            i++
        }
        return null
    }
}

/* ------------------------------------------------------------------ MUFG Intime / Link Intime */

object MufgParser {
    const val CODE = "MUFG"
    private val TABLE = Regex("<Table>(.*?)</Table>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val FIELD = Regex("<([A-Za-z0-9_]+)>(.*?)</\\1>", RegexOption.DOT_MATCHES_ALL)

    internal fun rows(xml: String): List<Map<String, String>> =
        TABLE.findAll(xml).map { m ->
            FIELD.findAll(m.groupValues[1]).associate { f -> f.groupValues[1].uppercase() to HtmlUtil.decode(f.groupValues[2]) }
        }.toList()

    private fun payload(json: String): String? {
        val o = MiniJson.obj(MiniJson.parseOrNull(json)) ?: return null
        return MiniJson.str(MiniJson.get(o, "d"))
    }

    /** True when the server answered through its error channel (<Table1><Msg>), e.g. bad/expired token. */
    fun isTokenRejected(json: String): Boolean = payload(json)?.contains("<Table1>", ignoreCase = true) == true

    /** Body of POST IPO.aspx/GetDetails: {"d":"<NewDataSet><Table><company_id/><companyname/>..."} */
    fun parseIssues(json: String): List<RegistrarIssue> {
        val xml = payload(json) ?: throw RegistrarException("Unreadable MUFG issue list")
        return rows(xml).mapNotNull { r ->
            val id = r["COMPANY_ID"]?.trim().orEmpty()
            val name = r["COMPANYNAME"]?.trim().orEmpty()
            if (id.isNotEmpty() && name.isNotEmpty()) RegistrarIssue(CODE, id, name) else null
        }
    }

    /** Body of POST IPO.aspx/SearchOnPan. Empty <NewDataSet /> == no application. */
    fun parseSearch(pan: String, json: String): AllotmentResult {
        val xml = payload(json) ?: return Parse.error(CODE, pan, "Unreadable MUFG response")
        if (xml.isBlank()) return Parse.error(CODE, pan, "Empty MUFG response")
        if (xml.contains("<Table1>", ignoreCase = true)) {
            val msg = FIELD.findAll(xml).firstOrNull { it.groupValues[1].equals("Msg", true) }?.groupValues?.get(2).orEmpty()
            return Parse.error(CODE, pan, "MUFG rejected the request: ${Parse.snippet(HtmlUtil.decode(msg))}")
        }
        if (!xml.contains("NewDataSet", ignoreCase = true)) return Parse.error(CODE, pan, "Unexpected MUFG response")

        val triples = ArrayList<Triple<Int?, Int?, String?>>()
        var name: String? = null
        for (r in rows(xml)) {
            val msg = (r["MSG"] ?: r["MESSAGE"]).orEmpty()
            if (msg.isNotBlank()) {
                if (Parse.NO_RECORD.containsMatchIn(msg)) continue
                return Parse.error(CODE, pan, "MUFG: ${Parse.snippet(msg)}")
            }
            if (r.keys.none { it == "ALLOT" || it == "SHARES" }) {
                // A row without any quantity fields: unfamiliar schema, do not guess.
                return Parse.error(CODE, pan, "Unrecognised MUFG row (fields: ${r.keys.joinToString(",")})")
            }
            triples.add(Triple(Parse.qty(r["SHARES"]), Parse.qty(r["ALLOT"]), r["PEMNDG"]))
            if (name == null) name = r["NAME1"]
        }
        return Parse.aggregate(CODE, pan, triples, name)
    }
}

/* ------------------------------------------------------------------ BIGSHARE */

object BigshareParser {
    const val CODE = "BIGSHARE"

    /** Dropdown on /ipo_status.html: <select id="ddlCompany"><option value="1234">NAME</option>... (retired ones commented out). */
    fun parseIssues(html: String): List<RegistrarIssue> =
        HtmlUtil.options(html, HtmlUtil.selectTag("ddlCompany"))
            .filter { (v, _) -> v.isNotEmpty() && v.all { it.isDigit() } && v != "0" }
            .map { (v, t) -> RegistrarIssue(CODE, v, t) }

    private fun qty(v: Any?): Int? {
        val s = MiniJson.str(v)?.trim()?.uppercase() ?: return null
        if (s.isEmpty()) return null
        if (s.contains("NON")) return 0
        return Parse.qty(s)
    }

    /**
     * Body of POST Data.aspx/FetchIpodetails -> {"d":{Status, APPLICATION_NO, DPID, Name, APPLIED, ALLOTED, Records?}}.
     * Status values seen in the wild: OK | NOTFOUND | CAPTCHA | RATELIMIT | WARMING.
     */
    fun parse(pan: String, json: String): AllotmentResult {
        val root = MiniJson.obj(MiniJson.parseOrNull(json)) ?: return Parse.error(CODE, pan, "Unreadable Bigshare response")
        val d = MiniJson.obj(MiniJson.get(root, "d")) ?: return Parse.error(CODE, pan, "Bigshare response missing data")
        val status = MiniJson.str(MiniJson.get(d, "Status"))?.trim()?.uppercase().orEmpty()
        val message = MiniJson.str(MiniJson.get(d, "Message")).orEmpty()
        when (status) {
            "CAPTCHA" -> return Parse.result(CODE, pan, AllotmentState.NEEDS_CAPTCHA, message = "Bigshare requires a captcha")
            "RATELIMIT" -> return Parse.error(CODE, pan, "Bigshare is rate-limiting requests, retry shortly")
            "WARMING" -> return Parse.result(CODE, pan, AllotmentState.NOT_YET_PUBLISHED,
                message = message.ifBlank { "Allotment data is still loading on Bigshare" })
            "NOTFOUND", "NO_RECORD", "NO_DATA", "NODATA" -> return Parse.notApplied(CODE, pan)
            "", "OK" -> Unit
            else -> return Parse.error(CODE, pan, "Bigshare: ${Parse.snippet(message.ifBlank { status })}")
        }

        val dpid = MiniJson.str(MiniJson.get(d, "DPID")).orEmpty().trim()
        if (Regex("^please\\s+enter\\s+valid", RegexOption.IGNORE_CASE).containsMatchIn(dpid)) {
            return Parse.error(CODE, pan, "Bigshare rejected the details: ${Parse.snippet(dpid)}")
        }
        if (Parse.NO_RECORD.containsMatchIn(dpid)) return Parse.notApplied(CODE, pan)

        val records = MiniJson.arr(MiniJson.get(d, "Records"))?.mapNotNull { MiniJson.obj(it) }.orEmpty()
        val flatHasData = dpid.isNotEmpty() || MiniJson.str(MiniJson.get(d, "APPLICATION_NO")).orEmpty().isNotBlank()
        val rows: List<Map<String, Any?>> = when {
            records.isNotEmpty() && !flatHasData -> records
            else -> listOf(d)
        }

        // Schema-shift guard: none of the expected fields at all.
        val hasAnyField = rows.any { r -> listOf("DPID", "ALLOTED", "APPLIED", "APPLICATION_NO").any { r.containsKey(it) } }
        if (!hasAnyField) return Parse.error(CODE, pan, "Unrecognised Bigshare response")

        val first = rows.first()
        val nothing = rows.all { r ->
            listOf("DPID", "ALLOTED", "APPLIED", "APPLICATION_NO", "Name").all { MiniJson.str(MiniJson.get(r, it)).orEmpty().isBlank() }
        }
        if (nothing) return Parse.notApplied(CODE, pan)

        val triples = rows.map { Triple(qty(MiniJson.get(it, "APPLIED")), qty(MiniJson.get(it, "ALLOTED")), MiniJson.str(MiniJson.get(it, "APPLICATION_NO"))) }
        return Parse.aggregate(CODE, pan, triples, MiniJson.str(MiniJson.get(first, "Name"))?.trim())
    }
}

/* ------------------------------------------------------------------ MAASHITLA */

object MaashitlaParser {
    const val CODE = "MAASHITLA"

    /** GET /api/public-issue/companies -> [{"company_id":"<uuid>","company_name":"..."}] (also accepts {"companies":[...]}). */
    fun parseIssues(json: String): List<RegistrarIssue> {
        val v = MiniJson.parseOrNull(json) ?: throw RegistrarException("Unreadable Maashitla issue list")
        val arr = MiniJson.arr(v) ?: MiniJson.arr(MiniJson.obj(v)?.let { MiniJson.get(it, "companies", "data") })
            ?: throw RegistrarException("Unexpected Maashitla issue list")
        return arr.mapNotNull { MiniJson.obj(it) }.mapNotNull { o ->
            val id = MiniJson.str(MiniJson.get(o, "company_id", "company_slug", "id"))?.trim().orEmpty()
            val name = MiniJson.str(MiniJson.get(o, "company_name", "name"))?.trim().orEmpty()
            if (id.isNotEmpty() && name.isNotEmpty()) RegistrarIssue(CODE, id, name) else null
        }
    }

    /**
     * GET /api/public-issue/search?company_name=&pan= ->
     * 200 {"company_name","pan","application_no","dpid_client_id","name","shares_applied","shares_alloted"}; 404 = no record.
     */
    fun parse(pan: String, body: String, httpStatus: Int = 200): AllotmentResult {
        if (httpStatus == 404) return Parse.notApplied(CODE, pan)
        if (httpStatus !in 200..299) return Parse.error(CODE, pan, "Maashitla HTTP $httpStatus")
        val v = MiniJson.parseOrNull(body) ?: return Parse.error(CODE, pan, "Unreadable Maashitla response")
        val rows: List<Map<String, Any?>> = when (v) {
            is List<*> -> v.mapNotNull { MiniJson.obj(it) }
            is Map<*, *> -> {
                val o = MiniJson.obj(v)!!
                val nested = MiniJson.arr(MiniJson.get(o, "data", "records"))
                if (nested != null) nested.mapNotNull { MiniJson.obj(it) } else listOf(o)
            }
            else -> return Parse.error(CODE, pan, "Unexpected Maashitla response")
        }
        if (rows.isEmpty()) return Parse.notApplied(CODE, pan)
        val known = listOf("shares_alloted", "shares_allotted", "shares_applied", "application_no")
        if (rows.none { r -> known.any { r.containsKey(it) } }) return Parse.error(CODE, pan, "Unrecognised Maashitla response")
        val triples = rows.map {
            Triple(Parse.qty(MiniJson.get(it, "shares_applied")), Parse.qty(MiniJson.get(it, "shares_alloted", "shares_allotted")),
                MiniJson.str(MiniJson.get(it, "application_no")))
        }
        return Parse.aggregate(CODE, pan, triples, MiniJson.str(MiniJson.get(rows.first(), "name")))
    }
}

/* ------------------------------------------------------------------ HTML-table registrars */

/** Generic reader for registrars whose result is an HTML table (Skyline, Purva, Integrated, Cameo). */
object HtmlResultParser {
    private val ALLOTTED = arrayOf(
        Regex("shares?\\s*allot|allot(t)?ed\\s*(shares|qty|quantity)|allotment\\s*(shares|qty|quantity)", RegexOption.IGNORE_CASE),
        Regex("^allot(t)?ed$", RegexOption.IGNORE_CASE),
        Regex("allot", RegexOption.IGNORE_CASE)
    )
    private val APPLIED = arrayOf(
        Regex("appl(ied|ication)\\s*(shares|qty|quantity)|shares?\\s*(applied|bid)|bid\\s*(qty|quantity)", RegexOption.IGNORE_CASE),
        Regex("^applied$", RegexOption.IGNORE_CASE)
    )
    private val NAME = arrayOf(Regex("^(applicant\\s*|investor\\s*|holder\\s*|first\\s*)?name|name\\s*of\\s*(the\\s*)?(applicant|investor|holder)", RegexOption.IGNORE_CASE))

    fun parse(code: String, pan: String, html: String): AllotmentResult {
        val fields = HtmlUtil.tableFields(html)
        val allottedRaw = HtmlUtil.pickField(fields, *ALLOTTED)
        if (allottedRaw != null) {
            val allotted = HtmlUtil.quantity(allottedRaw)
            val applied = HtmlUtil.quantity(HtmlUtil.pickField(fields, *APPLIED))
            val name = HtmlUtil.pickField(fields, *NAME)
            if (allotted != null) {
                return Parse.result(
                    code, pan, if (allotted > 0) AllotmentState.ALLOTTED else AllotmentState.NOT_ALLOTTED,
                    applied = applied, allotted = allotted, name = name
                )
            }
            return Parse.error(code, pan, "Could not read allotted quantity")
        }
        if (Parse.NO_RECORD.containsMatchIn(HtmlUtil.stripTags(html))) return Parse.notApplied(code, pan)
        return Parse.error(code, pan, "Unrecognised response page")
    }
}

object SkylineParser {
    const val CODE = "SKYLINE"
    private val COMPANY = Regex("<select[^>]*name\\s*=\\s*[\"']company[\"'][^>]*>", RegexOption.IGNORE_CASE)

    /** ipo.php: <select name="company"><option value="123">NAME</option> ; retired ones end with "(Inactive)". */
    fun parseIssues(html: String): List<RegistrarIssue> =
        HtmlUtil.options(html, COMPANY)
            .filter { (v, _) -> v.isNotEmpty() && v.all { it.isDigit() } && v != "0" }
            .map { (v, t) -> RegistrarIssue(CODE, v, t.replace(Regex("\\s*\\(Inactive\\)\\s*$", RegexOption.IGNORE_CASE), "")) }

    fun csrfToken(html: String): String? =
        Regex("name\\s*=\\s*[\"']csrf_token[\"'][^>]*value\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)

    fun parse(pan: String, html: String): AllotmentResult {
        if (Regex("session\\s+has\\s+expired", RegexOption.IGNORE_CASE).containsMatchIn(html)) {
            return Parse.error(CODE, pan, "Skyline session expired")
        }
        val resultPart = Regex("class=\"[^\"]*resultsec.*", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(html)?.value ?: html
        return HtmlResultParser.parse(CODE, pan, resultPart)
    }
}

object PurvaParser {
    const val CODE = "PURVA"
    private val COMPANY = Regex("<select[^>]*name\\s*=\\s*[\"']company_id[\"'][^>]*>", RegexOption.IGNORE_CASE)

    fun parseIssues(html: String): List<RegistrarIssue> =
        HtmlUtil.options(html, COMPANY)
            .filter { (v, _) -> v.isNotEmpty() && v.all { it.isDigit() } && v != "0" }
            .map { (v, t) -> RegistrarIssue(CODE, v, t) }

    /** True when the page carries the IPO query form (company select + CSRF field), even if the select has no issues. */
    fun isQueryForm(html: String): Boolean = COMPANY.containsMatchIn(HtmlUtil.stripComments(html)) && csrfToken(html) != null

    fun csrfToken(html: String): String? =
        Regex("name\\s*=\\s*[\"']csrfmiddlewaretoken[\"']\\s*value\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)

    /** A 200 result page. */
    fun parse(pan: String, html: String): AllotmentResult {
        val part = Regex("results-table.*", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(html)?.value ?: html
        return HtmlResultParser.parse(CODE, pan, part)
    }

    /** A 302 whose Django flash message (decoded `messages` cookie) explains the outcome. */
    fun parseFlash(pan: String, flashText: String): AllotmentResult =
        if (Parse.NO_RECORD.containsMatchIn(flashText) || Regex("no\\s+record", RegexOption.IGNORE_CASE).containsMatchIn(flashText)) Parse.notApplied(CODE, pan)
        else Parse.error(CODE, pan, if (flashText.isBlank()) "Purva redirected without a result" else "Purva: ${Parse.snippet(flashText)}")
}

object IntegratedParser {
    const val CODE = "INTEGRATED"

    /** RegistrarsToAjax.aspx (Req=1&Comp=IPO) returns <option value='ID'>NAME</option> fragments. */
    fun parseIssues(body: String): List<RegistrarIssue> =
        Regex("<option\\s+value\\s*=\\s*'?([^'\\s>]+)'?\\s*>([^<]+)", RegexOption.IGNORE_CASE)
            .findAll(HtmlUtil.stripComments(body))
            .map { it.groupValues[1] to HtmlUtil.decode(it.groupValues[2]) }
            .filter { (v, t) -> v != "0" && v.isNotEmpty() && t.isNotEmpty() && !t.startsWith("--") }
            .map { (v, t) -> RegistrarIssue(CODE, v, t) }.toList()

    /** NCDAllotmentDetailsdataLaodNew.aspx: "...@@@@<html table>" or "Records Not Found". */
    fun parse(pan: String, text: String): AllotmentResult {
        val html = if (text.contains("@@@@")) text.substringAfter("@@@@") else text
        return HtmlResultParser.parse(CODE, pan, html)
    }
}

object CameoParser {
    const val CODE = "CAMEO"

    /** Landing page (ipostatus1.cameoindia.com) <select id="drpCompany">. */
    fun parseIssues(html: String): List<RegistrarIssue> =
        HtmlUtil.options(html, HtmlUtil.selectTag("drpCompany"))
            .filter { (v, t) -> v.isNotEmpty() && v != "0" && !t.startsWith("--") && !t.startsWith("Select", ignoreCase = true) }
            .map { (v, t) -> RegistrarIssue(CODE, v, t) }

    /** Result page after the user solved the captcha in the WebView (used by tests / future auto-read). */
    fun parseResultPage(pan: String, html: String): AllotmentResult = HtmlResultParser.parse(CODE, pan, html)
}

object AlankitParser {
    const val CODE = "ALANKIT"

    /** GET /Query/companylist -> JSON array of objects; key names not confirmed, so read defensively. */
    fun parseIssues(json: String): List<RegistrarIssue> {
        val arr = MiniJson.arr(MiniJson.parseOrNull(json)) ?: throw RegistrarException("Unreadable Alankit issue list")
        return arr.mapNotNull { MiniJson.obj(it) }.mapNotNull { o ->
            val idKey = o.keys.firstOrNull { it.contains("code", true) || it.equals("id", true) || it.endsWith("Id", true) }
            val nameKey = o.keys.firstOrNull { it.contains("name", true) } ?: o.keys.firstOrNull { it != idKey && o[it] is String }
            val id = idKey?.let { MiniJson.str(o[it]) }?.trim().orEmpty()
            val name = nameKey?.let { MiniJson.str(o[it]) }?.trim().orEmpty()
            if (id.isNotEmpty() && name.isNotEmpty() && !name.startsWith("PLEASE SELECT", true)) RegistrarIssue(CODE, id, name) else null
        }
    }

    /** POST /Query/GetQueryResult -> [] (no record) | [{"CLID","PANNO","APPLNO","NAME","APPLIED","ALLOTED"}]. */
    fun parse(pan: String, json: String): AllotmentResult {
        val arr = MiniJson.arr(MiniJson.parseOrNull(json)) ?: return Parse.error(CODE, pan, "Unreadable Alankit response")
        if (arr.isEmpty()) return Parse.notApplied(CODE, pan)
        val rows = arr.mapNotNull { MiniJson.obj(it) }
        if (rows.size != arr.size || rows.none { it.containsKey("ALLOTED") || it.containsKey("ALLOTTED") }) {
            return Parse.error(CODE, pan, "Unrecognised Alankit response")
        }
        val triples = rows.map { Triple(Parse.qty(MiniJson.get(it, "APPLIED")), Parse.qty(MiniJson.get(it, "ALLOTED", "ALLOTTED")), MiniJson.str(MiniJson.get(it, "APPLNO"))) }
        return Parse.aggregate(CODE, pan, triples, MiniJson.str(MiniJson.get(rows.first(), "NAME")))
    }
}
