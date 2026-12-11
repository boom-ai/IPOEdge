package com.boomai.ipoedge.data.allotment

/** Small regex-based HTML helpers (pure, JVM-testable). */
internal object HtmlUtil {
    private val OPTS = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)

    /** Registrars retire IPOs by commenting their <option> out of the dropdown. */
    fun stripComments(s: String): String = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL).replace(s, "")

    fun decode(s: String): String {
        var out = Regex("&#x([0-9a-fA-F]+);").replace(s) { m ->
            m.groupValues[1].toInt(16).let { String(Character.toChars(it)) }
        }
        out = Regex("&#(\\d+);").replace(out) { m -> String(Character.toChars(m.groupValues[1].toInt())) }
        return out.replace("&nbsp;", " ").replace("&quot;", "\"").replace("&apos;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim()
    }

    fun stripTags(s: String): String =
        decode(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE).replace(s, " ")
            .let { Regex("<[^>]+>").replace(it, " ") }
            .let { Regex("\\s+").replace(it, " ") })

    /** (value, text) of every <option> inside the first <select> whose tag matches [selectTagRegex]. */
    fun options(html: String, selectTagRegex: Regex): List<Pair<String, String>> {
        val clean = stripComments(html)
        val open = selectTagRegex.find(clean) ?: return emptyList()
        val rest = clean.substring(open.range.last + 1)
        val end = Regex("</select>", RegexOption.IGNORE_CASE).find(rest)
        val body = if (end != null) rest.substring(0, end.range.first) else rest
        val optRe = Regex("<option([^>]*)>(.*?)</option>", OPTS)
        val valRe = Regex("value\\s*=\\s*[\"']?([^\"'\\s>]*)[\"']?", RegexOption.IGNORE_CASE)
        return optRe.findAll(body).mapNotNull { m ->
            val v = valRe.find(m.groupValues[1])?.groupValues?.get(1)?.trim() ?: return@mapNotNull null
            val t = stripTags(m.groupValues[2])
            if (t.isEmpty()) null else v to t
        }.toList()
    }

    fun selectTag(idOrName: String): Regex =
        Regex("<select[^>]*(?:id|name)\\s*=\\s*[\"']$idOrName[\"'][^>]*>", RegexOption.IGNORE_CASE)

    /** Label/value pairs from header-row tables and vertical label|value tables. */
    fun tableFields(html: String): List<Pair<String, String>> {
        val fields = ArrayList<Pair<String, String>>()
        val tableRe = Regex("<table.*?</table>", OPTS)
        val rowRe = Regex("<tr.*?</tr>", OPTS)
        val cellRe = Regex("<t[hd][^>]*>.*?</t[hd]>", OPTS)
        for (table in tableRe.findAll(html).map { it.value }) {
            val rows = rowRe.findAll(table).map { tr -> cellRe.findAll(tr.value).map { stripTags(it.value) }.toList() }.toList()
            if (rows.isEmpty()) continue
            val header = if (Regex("<th", RegexOption.IGNORE_CASE).containsMatchIn(table)) rows.firstOrNull { it.size > 1 } else null
            if (header != null && rows.size > 1) {
                for (row in rows) {
                    if (row === header) continue
                    row.forEachIndexed { i, v -> if (i < header.size && header[i].isNotEmpty()) fields.add(header[i] to v) }
                }
            }
            for (row in rows) {
                var i = 0
                while (i + 1 < row.size) { fields.add(row[i] to row[i + 1]); i += 2 }
            }
        }
        return fields
    }

    fun pickField(fields: List<Pair<String, String>>, vararg patterns: Regex): String? {
        for (p in patterns) {
            val hit = fields.firstOrNull { (label, value) -> p.containsMatchIn(label) && value.isNotBlank() && !p.containsMatchIn(value) }
            if (hit != null) return hit.second
        }
        return null
    }

    /** Quantity cell: digits -> Int; explicit "NIL/NON/NOT ALLOTTED/-" -> 0; anything else -> null (unknown). */
    fun quantity(raw: String?): Int? {
        val s = raw?.trim()?.uppercase() ?: return null
        if (s.isEmpty()) return null
        if (s == "-" || s == "NIL" || s.startsWith("NON") || s.startsWith("NOT ")) return 0
        val digits = s.replace(",", "")
        return if (Regex("^\\d+(\\.0+)?$").matches(digits)) digits.substringBefore('.').toIntOrNull() else null
    }
}
