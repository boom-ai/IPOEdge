package com.boomai.ipoedge.data.allotment

/**
 * Registrars for which no native endpoint is known (SPA / captcha / unknown). check() always returns
 * NEEDS_CAPTCHA with a prefilled WebView. No issue list is fetched: the engine synthesizes an issue from the
 * IPO name and the injected JS picks the closest dropdown option.
 */
internal class WebOnlyClient(
    override val code: String,
    private val pageUrl: String,
    private val spec: PrefillJs.Spec = PrefillJs.Spec(
        selectSelectors = listOf("select"),
        panSelectors = listOf("input[name*=pan i]", "input[id*=pan i]", "input[placeholder*=PAN i]")
    )
) : RegistrarClient, SynthesizesIssue {

    override suspend fun listIssues(): List<RegistrarIssue> = emptyList()

    override suspend fun check(issue: RegistrarIssue, pan: String): AllotmentResult =
        if (!PanUtil.isValid(pan)) Parse.error(code, pan, "Invalid PAN format")
        else Parse.result(code, pan, AllotmentState.NEEDS_CAPTCHA, message = "$code is checked on the registrar page")

    override fun webFallback(issue: RegistrarIssue, pan: String) = WebFallback(pageUrl, PrefillJs.build(spec, issue, pan))
}
