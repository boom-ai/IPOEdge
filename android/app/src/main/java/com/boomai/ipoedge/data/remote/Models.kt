package com.boomai.ipoedge.data.remote

import kotlinx.serialization.Serializable

/** UNKNOWN is only ever produced locally when the Worker sends a value this app version does not know. */
@Serializable
enum class IpoStatus { UPCOMING, OPEN, CLOSED, ALLOTTED, LISTED, UNKNOWN }

@Serializable
enum class IpoType { MAINBOARD, SME, UNKNOWN }

@Serializable
data class RegistrarRef(
    val code: String? = null,
    val name: String? = null,
)

/** GET /v1/ipos -> IpoSummary[] item. Mirrors CONTRACT.md. */
@Serializable
data class IpoSummary(
    val id: String,
    val name: String,
    val symbol: String? = null,
    val logoUrl: String? = null,
    val type: IpoType = IpoType.UNKNOWN,
    val exchanges: List<String> = emptyList(),
    val status: IpoStatus = IpoStatus.UNKNOWN,
    val openDate: String? = null,
    val closeDate: String? = null,
    val allotmentDate: String? = null,
    val refundDate: String? = null,
    val creditDate: String? = null,
    val listingDate: String? = null,
    val priceBandLow: Double? = null,
    val priceBandHigh: Double? = null,
    val lotSize: Int? = null,
    val issueSizeCr: Double? = null,
    val gmp: Double? = null,
    val gmpUpdatedAt: String? = null,
    /** Lowest / highest current quote across the GMP sites (equal when they agree). */
    val gmpLow: Double? = null,
    val gmpHigh: Double? = null,
    val estListingPrice: Double? = null,
    val gmpPercent: Double? = null,
    val subscriptionTotal: Double? = null,
    val subscriptionUpdatedAt: String? = null,
    val listingPrice: Double? = null,
    val currentPrice: Double? = null,
    val listingGainPercent: Double? = null,
    val registrar: RegistrarRef? = null,
    /** Change against the previous recorded day, null until two days are recorded. */
    val gmpChange: Double? = null,
    /** Recent recorded GMPs, oldest first. */
    val gmpTrend: List<GmpPoint> = emptyList(),
)

@Serializable
data class IpoListResponse(
    val updatedAt: String? = null,
    val ipos: List<IpoSummary> = emptyList(),
)

@Serializable
data class LotRow(
    val category: String? = null,
    val minLots: Int? = null,
    val maxLots: Int? = null,
    val shares: Int? = null,
    val amount: Double? = null,
)

@Serializable
data class Reservation(
    val category: String? = null,
    val percent: Double? = null,
)

@Serializable
data class SubscriptionDay(
    val date: String? = null,
    val total: Double? = null,
    val qib: Double? = null,
    val nii: Double? = null,
    val bnii: Double? = null,
    val snii: Double? = null,
    val retail: Double? = null,
    val employee: Double? = null,
    val shareholder: Double? = null,
)

/** One row of the full subscription breakdown (Contract v2). [category] is the raw contract string, e.g. "QIB_EX_ANCHOR". */
@Serializable
data class SubscriptionCategory(
    val category: String? = null,
    val times: Double? = null,
    val sharesOffered: Double? = null,
    val sharesBid: Double? = null,
    val applications: Double? = null,
    val amountCr: Double? = null,
)

@Serializable
data class Subscription(
    val updatedAt: String? = null,
    val total: Double? = null,
    val qib: Double? = null,
    val nii: Double? = null,
    val bnii: Double? = null,
    val snii: Double? = null,
    val retail: Double? = null,
    val employee: Double? = null,
    val shareholder: Double? = null,
    val policyholder: Double? = null,
    val categories: List<SubscriptionCategory> = emptyList(),
    val byDay: List<SubscriptionDay> = emptyList(),
    val applications: Double? = null,
    /** "NSE" | "BSE" | "COMBINED" | "AGGREGATOR" | null */
    val source: String? = null,
)

@Serializable
data class GmpPoint(
    val date: String? = null,
    val gmp: Double? = null,
)

@Serializable
data class FinancialRow(
    val period: String? = null,
    val revenueCr: Double? = null,
    val patCr: Double? = null,
    val assetsCr: Double? = null,
    val netWorthCr: Double? = null,
    val borrowingCr: Double? = null,
)

@Serializable
data class Kpis(
    val roePercent: Double? = null,
    val rocePercent: Double? = null,
    val debtToEquity: Double? = null,
    val pePost: Double? = null,
    val patMarginPercent: Double? = null,
)

@Serializable
data class Anchor(
    val date: String? = null,
    val amountCr: Double? = null,
)

@Serializable
data class SourceRef(
    val field: String? = null,
    val source: String? = null,
    val fetchedAt: String? = null,
)

/** The extra fields of IpoDetail (IpoDetail = IpoSummary & extras). Decoded from the same JSON body as the summary. */
@Serializable
data class IpoExtras(
    val about: String? = null,
    val faceValue: Double? = null,
    val freshIssueCr: Double? = null,
    val ofsCr: Double? = null,
    val marketCapCr: Double? = null,
    val lots: List<LotRow> = emptyList(),
    val reservation: List<Reservation> = emptyList(),
    val subscription: Subscription? = null,
    val gmpHistory: List<GmpPoint> = emptyList(),
    val financials: List<FinancialRow> = emptyList(),
    val kpis: Kpis? = null,
    val anchor: Anchor? = null,
    val leadManagers: List<String> = emptyList(),
    val promoters: List<String> = emptyList(),
    val objectsOfIssue: List<String> = emptyList(),
    val website: String? = null,
    val rhpUrl: String? = null,
    val drhpUrl: String? = null,
    val sources: List<SourceRef> = emptyList(),
)

/** GET /v1/history item (Contract v2). Everything but id/name is optional. */
@Serializable
data class HistoryIpo(
    val id: String,
    val name: String,
    val type: IpoType = IpoType.UNKNOWN,
    val exchanges: List<String> = emptyList(),
    val symbol: String? = null,
    val logoUrl: String? = null,
    val openDate: String? = null,
    val closeDate: String? = null,
    val listingDate: String? = null,
    val issuePrice: Double? = null,
    val issueSizeCr: Double? = null,
    val lotSize: Int? = null,
    val subscriptionTotal: Double? = null,
    val qib: Double? = null,
    val nii: Double? = null,
    val retail: Double? = null,
    val gmpAtListing: Double? = null,
    val listingOpen: Double? = null,
    val listingClose: Double? = null,
    val listingGainPercent: Double? = null,
    val currentPrice: Double? = null,
    val currentGainPercent: Double? = null,
    val registrar: RegistrarRef? = null,
)

@Serializable
data class HistoryResponse(
    val updatedAt: String? = null,
    val years: List<Int> = emptyList(),
    val ipos: List<HistoryIpo> = emptyList(),
)

data class IpoDetail(
    val summary: IpoSummary,
    val extras: IpoExtras,
)
