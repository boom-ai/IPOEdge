# IPOEdge data sources

All sources are scraped by the Worker's cron pipeline (`worker/src/pipeline.ts`) and merged into KV. Request handlers only read KV.
Each source is a module under `worker/src/sources/` with pure `parse*` functions (text/JSON -> `SourceRecord[]`) and a thin `run*` that fetches.

**Verification status (important).** The build environment could not reach any of these sites (blocked) and WebFetch returns
rendered text, not raw HTML/JSON. So endpoint URLs and field names below are "best knowledge", not captured traffic.
Parsers are deliberately tolerant (label-based, multiple aliases) and fail loudly (source error in `/v1/health`, stale data kept)
instead of guessing. **First action after deploy: run `POST /v1/admin/refresh`, read `/v1/health`, and replace fixtures with real captures.**

## Pipeline, cadence, resilience
- Cron: every 10 min on weekdays 03:00-12:50 UTC (08:30-18:20 IST); hourly at all other times (3 cron entries in `wrangler.toml`).
- Stages rotate per cron tick (10-min crons: per 10-min slot; hourly crons: per hour), so each source refreshes every ~30 min in market hours:
  **A** NSE lists (handshake + 2 calls) + BSE + investorgain + ipowatch (<= ~7 calls); **B** chittorgarh discovery (2) + <= 15 detail pages,
  least-recently-polled first, skipping pages polled < 6 h ago; **C** NSE ipo-detail/bid for <= 8 issues (OPEN first, then closed <= 3 days,
  then opening <= 7 days) + quotes for <= 6 recently listed. Every stage re-merges everything stored in KV.
- Free plan guarantees: per-invocation subrequest counter in `util/http.ts` (`budgeted`) hard-stops at 40 (< 50; redirect hops count); KV is
  internal and not counted. KV free plan allows 1000 writes/day, so `store.putIfChanged` skips writes when only timestamps changed
  (index/health still re-stamped every 30 min). Consequence: per-source `fetchedAt` in provenance means "last changed", not "last polled".
- Admin: `POST /v1/admin/refresh?stage=A|B|C|all` (default A; `all` shares one 40-call budget, so seed with A, B, C separately).
- Each source runs in try/catch with a 12 s per-request timeout. On failure the source's last good records stay in KV (`src:<name>`),
  and `/v1/health` shows `lastError` while `lastSuccessAt` keeps the last good time. Partial failures are reported as `partial: ...`.
- List sources drop old issues from their lists, so vanished-but-recent records (<= 60 days) are carried forward.
- Never wipes the index if every source failed on an empty store.
- Per-run subrequests are bounded by the stage caps in `src/config.ts`.
- Merge precedence: NSE > BSE > NSE quote > chittorgarh > investorgain > ipowatch for general fields; GMP: investorgain > ipowatch;
  listing/current price: NSE quote; logo/registrar/financials/lots/etc.: chittorgarh. A source not in a field's order cannot set that field.
- Derived: `status` (IST dates, see below), `estListingPrice = priceBandHigh + gmp`, `gmpPercent = gmp / priceBandHigh * 100`,
  `listingGainPercent = (listingPrice - priceBandHigh) / priceBandHigh * 100` (listing-day open vs issue price; LISTED only). Rounded to 2 dp.
- Status (IST calendar): LISTED from listing date (or if a listing price is known); ALLOTTED from allotment date; CLOSED after the close date
  (IPOs stay OPEN for the whole close date, flip at IST midnight); OPEN from open date; else UPCOMING.
- Retention: IPOs whose latest date (listing > allotment > close > open) is within 60 days of today, or in the future; undated upcoming kept.
- History accumulated by the Worker itself (no source provides it): `gmpHistory` (one value per IST day, only real observations) and
  `subscription.byDay`.
- Name matching: lowercase, drop `(...)`, punctuation, `limited/ltd/ipo/sme/pvt/private/nse/bse/...`; match if equal, Jaccard >= 0.66, or
  token overlap >= 0.8 when the shorter name has >= 3 tokens. Stubborn cases: `worker/src/overrides.json` (`aliases`).
- IDs: `slug(name)-<open year>`, pinned in KV (`idmap`) so they never change once issued.

## 1. NSE official (`sources/nse.ts`, `sources/nsequote.ts`) - authoritative
| Endpoint | Gives |
| --- | --- |
| `GET https://www.nseindia.com/` | cookie handshake (nsit, nseappid, ...) - must be done first, cookies reused |
| `/api/all-upcoming-issues?category=ipo` | symbol, company, series (EQ/SME), start/end date, price band, issue size |
| `/api/ipo-current-issue` | as above + `noOfSharesOffered`, `noOfsharesBid`, `noOfTime` (subscription total) |
| `/api/ipo-detail?symbol=X&series=Y` | label/value lists: issue period, price band, face value, lot, activity dates (allotment, refund, credit, listing); possibly `bidDetails` |
| `/api/ipo-bid-details?symbol=X&series=Y` (fallback; name unverified) | category-wise subscription (QIB/NII/bNII/sNII/Retail/Employee/Total) |
| `/api/quote-equity?symbol=X` | `priceInfo.lastPrice` -> `currentPrice` (LISTED, last 60 days) |
| `/api/historical/cm/equity?symbol&series&from&to` | earliest session's `CH_OPENING_PRICE` -> `listingPrice` (cached once found) |

Fields owned: dates, price band, lot size, subscription, symbol, series/type, exchanges, listing/current price.
Refresh: every cron run (10 min in market hours). Detail lookups capped at 12 issues per run.
**Fragility: HIGH.** NSE aggressively blocks datacenter IPs/ASNs (Cloudflare egress included), rotates cookies, and has changed JSON keys before.
The `ipo-detail` and bid-detail response shapes were not verified; `collectLabelValues` walks any JSON for title/value pairs to cope.
If NSE blocks the Worker, dates/band still arrive from BSE/aggregators, but subscription numbers and listed prices will go missing.
Mitigation if blocked: relay NSE calls through a small proxy/VPS and point `BASE` to it.

## 2. BSE official (`sources/bse.ts`)
- `https://www.bseindia.com/markets/PublicIssues/IPOIssues_new.aspx?id=1&Type=p` (server-rendered table: Security Name, Exchange Platform,
  Start/End Date, Offer Price, Face Value, Type of Issue, Issue Status). URL and columns **unverified**.
- Fields: name, BSE vs BSE SME, open/close dates, price band. Covers BSE-only/SME issues.
- Refresh: every run. **Fragility: HIGH** (BSE moved to an SPA with an `api.bseindia.com/BseIndiaAPI/api/...` JSON backend that needs `Origin/Referer`
  headers; if the HTML page stops working, find the JSON call in browser dev tools and add a parser next to `parseBseIssues`).

## 3. GMP (unofficial; `gmpUpdatedAt` always stored)
- **investorgain** `https://www.investorgain.com/report/live-ipo-gmp/331/` (primary). Observed columns: IPO, Price, GMP(₹), Est Listing, Fire Rating,
  IPO Size, Lot, Open, Close, BoA Dt, Listing, GMP Updated. Dates are year-less (year inferred nearest to today); "GMP Updated" is IST.
  The page hydrates from `webnodejs.investorgain.com/cloud/report/data-read/331/1/{month}/{year}/{fy}/0/all` (JSON `reportTableData`) - tried first,
  HTML page second; both parsed. "Price" is the upper band only (low stays null). "Cr Shares" sizes and "TBD" lots are treated as unknown.
- **ipowatch** `https://ipowatch.in/ipo-grey-market-premium-latest-ipo-gmp/` (secondary). Columns: IPO NAME, IPO GMP, TREND, PRICE BAND, Unlisted Price, DATE,
  TYPE (Mainboard / BSE SME / NSE SME), STATUS, LAST UPDATED (date only).
- Fields: gmp, gmpUpdatedAt, plus fallback dates/band/size/lot/type. Refresh: every run. Fragility: MEDIUM (HTML tables; headers matched by name).
  A bare "-" GMP is unknown (null), never 0. GMP is rumour-grade data; the app should label it unofficial.

## 4. Details / financials / registrar / lead managers / logo - chittorgarh (`sources/chittorgarh.ts`)
- Discovery: `/ipo/ipo_dashboard.asp` and `/report/ipo-in-india-list-main-board-sme/82/` -> links `/ipo/<slug>-ipo/<id>/`.
  Only IPOs already known from another source are fetched (<= 10 pages/run); each page is re-fetched at most every 12 h.
- Page labels (observed): IPO Date, Listing Date, Face Value, Price Band, Lot Size, Sale Type, Issue Type, Listing At, Total Issue Size, Fresh Issue,
  Offer for Sale; Registrar; Lead Managers; financial table "Period Ended" with Assets / Total Income / Profit After Tax / EBITDA / NET Worth / Reserves /
  Total Borrowing. Logo = `<img src=".../images/ipo/<name>-logo.png">`.
- Fields: logoUrl, registrar (-> RegistrarCode), leadManagers, about, lots, reservation, financials, kpis, objectsOfIssue, promoters, rhp/drhp/website,
  faceValue, fresh/OFS size, anchor, plus allotment/refund/credit/listing dates when the page shows them.
- **Fragility: MEDIUM-HIGH** (scraped HTML, may add bot protection; selectors are label-based, not class-based). Lots/KPI/promoter/objects/anchor/about
  parsing has not been verified against the real markup. `ipocentral` fallback is **not implemented**.
- SME discovery: the two list pages may not include SME issues; SME details then just lack chittorgarh data (null, not invented).

## Registrar normalization (`util/registrar.ts`)
MUFG/Link Intime/Intime -> `MUFG`; KFin/Karvy -> `KFINTECH`; Bigshare -> `BIGSHARE`; Cameo -> `CAMEO`; Skyline -> `SKYLINE`; Purva -> `PURVA`;
Maashitla -> `MAASHITLA`; Integrated Registry -> `INTEGRATED`; Beetal, Alankit, Maheshwari, CIL; anything else -> `OTHER` (name kept).

## Capturing real samples
`node tools/capture/capture.mjs [outDir]` (Node 20, no deps) saves raw bodies + `manifest.json`; GitHub Action `capture-sources` (workflow_dispatch) runs it and `npm run verify-captures` (in `worker/`, `CAPTURE_DIR` override) and uploads `capture-out/`.

## Ops
- Health: `GET /v1/health`. Force refresh: `POST /v1/admin/refresh` with `Authorization: Bearer $ADMIN_TOKEN`.
- Add real fixtures from a machine with access (`curl` with browser headers; NSE needs the cookie dance) into `worker/test/fixtures/` and run `npm test`.
