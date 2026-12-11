# IPOEdge — Engineering Contract (owned by Lead; do not change without Lead)

Android app (Kotlin, Jetpack Compose) for Indian IPOs + a Cloudflare Worker that serves market data.
Owner GitHub: `boom-ai/IPOEdge`. APK is built by GitHub Actions (no local Android SDK).

## Non-negotiable rules (every department)
1. **Never fabricate data.** Unknown value → `null`, UI shows "—". No placeholder numbers in production code paths.
2. **PAN privacy.** PANs live only on the device (EncryptedSharedPreferences / DataStore + Android Keystore). Allotment requests go
   **directly from the phone to the registrar**. PANs are never sent to the Worker, never logged, never in analytics/crash text.
3. **No captcha solving, no OCR of captchas.** If a registrar's server enforces a captcha, the app uses the in-app WebView fallback
   (registrar page opened, IPO + PAN auto-filled by JS injection, user types only the captcha). Endpoints that answer without a captcha
   are called natively.
4. PAN validation regex: `^[A-Z]{5}[0-9]{4}[A-Z]$` (uppercase input).
5. All network code: timeouts (connect 10s, read 20s), 2 retries with backoff, typed errors. One registrar failing must never crash
   or block the others.
6. Times: store ISO-8601 dates (`yyyy-MM-dd`) and instants (UTC `...Z`); display in IST.
7. Money in ₹ as numbers (Double), crores as `...Cr` fields. Subscription in "times" (Double).

## Layout
```
IPOEdge/
  CONTRACT.md
  worker/                      # Data dept — Cloudflare Worker (TypeScript, wrangler, vitest)
  android/                     # App dept — Gradle KTS project, applicationId com.boomai.ipoedge, minSdk 26, targetSdk 35
    app/src/main/java/com/boomai/ipoedge/
      data/remote/             # Worker API client (App dept)
      data/allotment/          # Registrar clients (Registrar dept ONLY)
      ...
  .github/workflows/           # DevOps dept
  docs/
```
Android stack: Kotlin 2.0.x, AGP 8.5+, Compose BOM, Material3, Navigation-Compose, OkHttp 4, kotlinx.serialization, Coil (logos),
Room (watchlist/cache), DataStore, androidx.security-crypto, WorkManager (alerts), Hilt is NOT used (manual DI via `AppContainer`).
Gradle 8.9 wrapper.

## Worker HTTP API (base URL configured in app `BuildConfig.API_BASE`)
All responses JSON, `Cache-Control: public, max-age=60`, CORS `*`. Errors: `{ "error": "message" }` with proper status.

### GET /v1/ipos?status=&type=
`{ "updatedAt": "2026-12-11T09:00:00Z", "ipos": IpoSummary[] }`

```ts
type IpoStatus = "UPCOMING" | "OPEN" | "CLOSED" | "ALLOTTED" | "LISTED";
type IpoType = "MAINBOARD" | "SME";
type RegistrarCode = "KFINTECH" | "MUFG" | "BIGSHARE" | "CAMEO" | "SKYLINE" | "PURVA" | "MAASHITLA"
  | "INTEGRATED" | "BEETAL" | "ALANKIT" | "MAHESHWARI" | "CIL" | "OTHER";

interface IpoSummary {
  id: string;                 // stable slug, e.g. "acme-industries-2026"
  name: string;
  symbol: string | null;      // NSE/BSE symbol when known
  logoUrl: string | null;
  type: IpoType;
  exchanges: ("NSE" | "BSE" | "NSE_EMERGE" | "BSE_SME")[];
  status: IpoStatus;          // derived from dates in IST by the Worker
  openDate: string | null; closeDate: string | null;
  allotmentDate: string | null; refundDate: string | null;
  creditDate: string | null;  listingDate: string | null;
  priceBandLow: number | null; priceBandHigh: number | null;
  lotSize: number | null;
  issueSizeCr: number | null;
  gmp: number | null;               // ₹ per share, grey market (unofficial)
  gmpUpdatedAt: string | null;
  estListingPrice: number | null;   // priceBandHigh + gmp
  gmpPercent: number | null;        // gmp / priceBandHigh * 100
  subscriptionTotal: number | null; // times
  subscriptionUpdatedAt: string | null;
  listingPrice: number | null;      // listing-day open, LISTED only
  currentPrice: number | null;      // last traded, LISTED only
  listingGainPercent: number | null;
  registrar: { code: RegistrarCode; name: string } | null;
}
```

### GET /v1/ipos/{id}
`IpoDetail = IpoSummary & {`
```ts
  about: string | null;
  faceValue: number | null;
  freshIssueCr: number | null; ofsCr: number | null;
  marketCapCr: number | null;
  lots: { category: "RETAIL" | "S_HNI" | "B_HNI"; minLots: number; maxLots: number; shares: number; amount: number }[];
  reservation: { category: string; percent: number }[];
  subscription: {
    updatedAt: string | null;
    total: number | null; qib: number | null; nii: number | null; bnii: number | null; snii: number | null;
    retail: number | null; employee: number | null; shareholder: number | null;
    byDay: { date: string; total: number | null; qib: number | null; nii: number | null; retail: number | null }[];
    applications: number | null;
  };
  gmpHistory: { date: string; gmp: number | null }[];
  financials: { period: string; revenueCr: number | null; patCr: number | null; assetsCr: number | null;
                netWorthCr: number | null; borrowingCr: number | null }[];
  kpis: { roePercent: number | null; rocePercent: number | null; debtToEquity: number | null; pePost: number | null;
          patMarginPercent: number | null };
  anchor: { date: string | null; amountCr: number | null } | null;
  leadManagers: string[];
  promoters: string[];
  objectsOfIssue: string[];
  website: string | null; rhpUrl: string | null; drhpUrl: string | null;
  sources: { field: string; source: string; fetchedAt: string }[];   // provenance
}`

### GET /v1/health → `{ ok: true, sources: { name, lastSuccessAt, lastError }[] }`

## Allotment (device-side, Registrar dept)
```kotlin
package com.boomai.ipoedge.data.allotment

enum class AllotmentState { ALLOTTED, NOT_ALLOTTED, NOT_APPLIED, NOT_YET_PUBLISHED, NEEDS_CAPTCHA, ERROR }
data class AllotmentResult(
  val pan: String, val state: AllotmentState,
  val sharesApplied: Int? = null, val sharesAllotted: Int? = null,
  val applicantName: String? = null, val category: String? = null,
  val refundAmount: Double? = null, val message: String? = null, val registrar: String
)
data class RegistrarIssue(val registrarCode: String, val issueId: String, val issueName: String)

interface RegistrarClient {
  val code: String                                   // RegistrarCode string
  suspend fun listIssues(): List<RegistrarIssue>     // registrar's own dropdown list
  suspend fun check(issue: RegistrarIssue, pan: String): AllotmentResult
  fun webFallback(issue: RegistrarIssue, pan: String): WebFallback?   // URL + JS to prefill
}
data class WebFallback(val url: String, val prefillJs: String)

object AllotmentEngine {   // fan-out over all saved PANs, concurrency 3 per registrar, never throws
  suspend fun checkAll(ipoName: String, registrarCode: String?, pans: List<String>): List<AllotmentResult>
}
```
Issue matching: map IPO name → registrar issue via normalized fuzzy match (lowercase, strip "limited/ltd/ipo/sme/-/./&", token overlap ≥ 0.8);
if `registrarCode` is null, search all registrars' issue lists.

## App features (App dept)
- Home: tabs **Open · Upcoming · Allotment (closed/allotted) · Listed**, filter Mainboard/SME, search.
  Tile: logo (Coil, fallback = colored initials), name, type chip, price band, **GMP ₹ + %**, **est. listing**, **subscription x**,
  **current/market price (listed)**, key date line, status chip.
- Detail (tap name): all IpoDetail fields; subscription category table + day-wise; GMP trend chart (Canvas); financials table;
  lot table; timeline stepper; documents links; "Check allotment" button; Watch (★) toggle; share.
- My PANs: add/edit/delete with nickname, validation, masked display (ABCDE****F), encrypted storage.
- Allotment: pick IPO (default: ones in ALLOTTED/CLOSED) → checks all saved PANs → list with ✅/❌/⏳ per PAN, shares, refresh,
  captcha fallback sheet per PAN when needed.
- Extras: watchlist; notifications via WorkManager (IPO opens, allotment out for watched/applied IPOs, listing day);
  "Applied" marker per IPO; listing-gain calculator; dark/light; pull-to-refresh; offline cache (Room) with "updated x min ago".
