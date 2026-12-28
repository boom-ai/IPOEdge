# IPOEdge data sources

All sources are scraped by the Worker's cron pipeline (`worker/src/pipeline.ts`) and merged into KV. Request handlers only read KV.
Each source is a module under `worker/src/sources/` with pure `parse*` functions (text/JSON -> `SourceRecord[]`) and a thin `run*` that fetches.

**Verification status.** Since the first real captures (GitHub runner, `ci-results/capture-*`), the NSE, investorgain, ipowatch and chittorgarh
parsers are written against the real payloads, and the tests assert values taken from those files (`worker/test/fixtures/real/`).
**BSE is the exception**: bseindia.com is an Angular SPA (no data in the HTML) and its JSON API (`api.bseindia.com`) answers `403 Access Denied`
(Akamai) to datacenter IPs, so BSE parsing is unverified and BSE contributes 0 rows from the Worker/runner. NSE covers all NSE-listed issues
(and the consolidated NSE+BSE subscription totals); BSE-only SME issues are the gap (investorgain/ipowatch/chittorgarh cover them partially).

## Pipeline, cadence, resilience
- Cron: every 10 min on weekdays 03:00-12:50 UTC (08:30-18:20 IST); hourly at all other times (3 cron entries in `wrangler.toml`).
- Stages rotate per cron tick (10-min crons: per 10-min slot; hourly crons: per hour), so each source refreshes every ~30 min in market hours:
  **A** NSE lists + BSE + investorgain + ipowatch (<= ~7 calls); **B** chittorgarh discovery (2) + <= 15 detail pages,
  least-recently-polled first, skipping pages polled < 6 h ago; **C** NSE ipo-detail/bid for <= 8 issues (OPEN first, then closed <= 3 days,
  then opening <= 7 days) + bhavcopy prices (<= 4 latest-day probes + <= 3 listing-day files) + chittorgarh subscription pages (<= 10);
  **D** past-IPO history backfill (see section 5; <= ~12 calls, no merge). Rotation is weighted `[A, C, B, A, C, D]` per 10-minute slot
  (hourly crons rotate per hour), so live stages A/C run every ~30 min and D every 60 min. Stages A-C re-merge everything stored in KV.
- Free plan guarantees: per-invocation subrequest counter in `util/http.ts` (`budgeted`) hard-stops at 40 (< 50; redirect hops count); KV is
  internal and not counted. KV free plan allows 1000 writes/day, so `store.putIfChanged` skips writes when only timestamps changed
  (index/health still re-stamped every 30 min). Consequence: per-source `fetchedAt` in provenance means "last changed", not "last polled".
- Admin: `POST /v1/admin/refresh?stage=A|B|C|D|all` (default A; `all` shares one 40-call budget, so seed with A, B, C separately).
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

## 1. NSE official (`sources/nse.ts`, `sources/nsequote.ts`, `sources/bhav.ts`) - authoritative
All verified on real captures. **No cookie handshake is needed** for these APIs from the GitHub runner (the home page itself is 403); the code
still tries a handshake and proceeds without cookies if it fails.
| Endpoint | Gives |
| --- | --- |
| `/api/all-upcoming-issues?category=ipo` | symbol, company, series (EQ/SME), start/end date, price band. `issueSize` is a **share count**, so issue size in Cr is left null here |
| `/api/ipo-current-issue` | as above + `noOfTime` (NSE-only total) and consolidated NSE+BSE `noOfTotalMeantcons`, `noOfShareOfferedcons`, `noOfSharesBidcons`. Debt/NCD rows (series/segment DEBT) are skipped |
| `/api/ipo-detail?symbol=X&series=Y` | `issueInfo.dataList` label/value pairs: Issue Period, Price Range, Face Value, Bid Lot, Issue Size (prose with fresh/OFS share counts, converted with the upper band), Book Running Lead Managers, Registrar, RHP (zip) URL; `activeCat.dataList` = consolidated NSE+BSE category rows (`COMBINED`); `bidDetails` = NSE-only rows |
| `/api/ipo-bid-details?symbol=X&series=Y` | `{data:[...], updateTime}` NSE-only category rows (QIB, NII, bNII, sNII, Retail, Employee, Total; sub-rows such as `1(a)` skipped) |
| `/api/public-past-issues?index=equities` | every NSE issue since 2012 in one ~470 KB response (company, symbol, start/end, final issue price, listing date, Equity/SME/DEBT/InvIT/REIT); date params are ignored; no subscription data |
| bhavcopy `https://nsearchives.nseindia.com/products/content/sec_bhavdata_full_DDMMYYYY.csv` | open/close/last of every EQ/BE/SM/ST symbol for one trading day; reachable from datacenters, history back to at least 2020; 404 on non-trading days |

**Dead ends (verified on the runner):** `/api/quote-equity` -> 403; `/api/historical/cm/equity` -> HTTP 200 but an HTML "not accessible in your
region" page (so it is not usable despite being a 200). Listed prices therefore come from the bhavcopy archive: listing-day **open** (`listingPrice`,
the base of `listingGainPercent`) and close from the file of the listing date, `currentPrice` from the latest trading day's close. `SourceName`
`nsequote` is kept for stored-data compatibility. Yahoo `query1.finance.yahoo.com/v8/finance/chart/SYM.NS` also works from the runner and is a possible
fallback (not wired).
Subscription notes: NSE's "QIB" row excludes the anchor portion (relabelled `QIB_EX_ANCHOR` once anchor data exists); SME issues publish `0` shares offered /
`0.00` times in the consolidated block - treated as unknown, not zero; SME `ipo-bid-details` only carry shares bid and applications.

## 2. BSE official (`sources/bse.ts`) - UNVERIFIED
- `bseindia.com/markets/PublicIssues/IPOIssues_new.aspx` and `bse-issues.html` are SPA shells (0 rows). The JSON API paths found in the site bundle are
  `https://api.bseindia.com/BseIndiaAPI/api/GetPublicIssue_par_updated/w?flag=1`, `IPOTrackerN/w?Fromdt=YEAR`, `MoreCompanyN/w`, `IPOYear/w`,
  `IPO_HomePageDetail/w`, and bid details via `getBidDetBookBuilding` (Scripcode, ir_flag, CType). **All return 403 (Akamai) from the GitHub runner.**
- `parseBseJson` sniffs keys by name (shape never observed); the old HTML parser is kept as a fallback. If BSE is needed, relay through a non-datacenter
  egress and capture a real response first. Until then BSE rows are absent and `/v1/health` shows the 403.

## 3. GMP (unofficial; `gmpUpdatedAt` always stored)
- **investorgain** `https://www.investorgain.com/report/live-ipo-gmp/331/` (primary). Observed columns: IPO, Price, GMP(₹), Est Listing, Fire Rating,
  IPO Size, Lot, Open, Close, BoA Dt, Listing, GMP Updated. Dates are year-less (year inferred nearest to today); "GMP Updated" is IST.
  The page hydrates from `webnodejs.investorgain.com/cloud/report/data-read/331/1/{month}/{year}/{fy}/0/all` (JSON `reportTableData`) - tried first,
  HTML page second; both parsed. "Price" is the upper band only (low stays null). "Cr Shares" sizes and "TBD" lots are treated as unknown.
- **ipowatch** `https://ipowatch.in/ipo-grey-market-premium-latest-ipo-gmp/` (secondary). Columns: IPO NAME, IPO GMP, TREND, PRICE BAND, Unlisted Price, DATE,
  TYPE (Mainboard / BSE SME / NSE SME), STATUS, LAST UPDATED (date only).
- Fields: gmp, gmpUpdatedAt, plus fallback dates/band/size/lot/type. Refresh: every run. Fragility: MEDIUM (HTML tables; headers matched by name).
  A bare "-" GMP is unknown (null), never 0. GMP is rumour-grade data; the app should label it unofficial.

## 4. Details / financials / registrar / lead managers / logo - chittorgarh (`sources/chittorgarh.ts`, `sources/chsub.ts`) - verified
- Discovery: `/ipo/ipo_dashboard.asp` and report 82 page -> links `/ipo/<slug>-ipo/<id>/`. Only IPOs known from another source are fetched.
- Detail pages are server-rendered (Next.js): `h2.section-title` sections; "IPO Details" label rows; timetable `<li>` rows; reservation table in two
  layouts (prose before pricing; numeric with sub-rows after, incl. one malformed `sNII` row); lot table (`Application | Lots | Shares | Amount`;
  SME uses "Individual investors (IND)" for retail); `#ObjectiveIssue`; KPI and valuation tables (P/E post); financials by "Period Ended"; lead managers
  from the `<ol>`; promoters paragraph; about (`#ipoSummary`); logo (`og:image`); RHP/DRHP anchors; anchor block (Bid Date, Anchor Portion Cr) on listed
  issues; `BSE Script Code / NSE Symbol`, ISIN. "Recently Listed IPOs in <sector>" tables belong to other issues and are ignored.
- DRHP-stage pages legitimately have no dates/band/lots (null).
- **Subscription fallback** `/ipo_subscription/<slug>/<id>/` (`chsub`, source `AGGREGATOR`): live table (Anchor, QIB ex-anchor, NII, bNII, sNII, Retail,
  Employees, Total with times, shares offered, shares bid, amount Cr), day-wise table (all categories), and for allotted/listed issues the final
  "Basis of Allotment" table with applications per category. Used after NSE (exchange rows win; it fills ANCHOR, applications and byDay).

## 5. Past IPO history - `GET /v1/history` (`worker/src/history.ts`, cron stage D)
Stored per year in KV `history:YYYY` (2020 -> current year). One `putIfChanged` write per changed year; a settled state costs 0 writes.
Each stage-D tick does one unit of work, in priority order:
1. **Base list** (NSE `public-past-issues`, 1 call, re-read weekly): all years in one response -> one doc per year (name, symbol, open/close, issue price, listing date).
2. **Current year** (chittorgarh report 236, 2 calls, daily): `https://webnodejs.chittorgarh.com/cloud/report/data-read/236/1/{m}/{y}/{fy}/0/{mainboard|sme}?search=&v=1` returns the whole
   current year (issue price, size, listing-day close, current price, symbol/ISIN/BSE code) and adds BSE-only listings NSE does not know.
3. **Listing-day prices**: bhavcopy of each listing date still missing (newest first, <= 8 files per tick; symbols absent from the file are remembered in `tried`).
4. **Current price**: latest trading day's bhavcopy (<= 4 probes), about daily.
Additionally the live pipeline upserts every LISTED issue (`upsertListed`, no fetches) so history gets subscription totals (total/QIB/NII/retail), GMP at listing,
lot size, registrar and logo for the issues it tracked.
`GET /v1/history?year=&type=MAINBOARD|SME&q=` -> `{updatedAt, years (newest first, 2020..today), ipos}`; `/v1/ipos/{id}` falls back to the history doc of the year
in the id suffix and returns a partial `IpoDetail` (status LISTED, empty lots/financials). Gains are vs the issue price (open for listing, latest close for current).
**Coverage limits (honest):** past-year `subscriptionTotal/qib/nii/retail`, `lotSize`, `registrar`, `logoUrl`, `gmpAtListing` are null unless the issue passed through the live
pipeline - no anonymous, datacenter-reachable source lists them per past year. chittorgarh's report API serves anonymous clients only 5 rows per page for past years
(deliberate gating in the site's JS); it is **not** paged around. BSE-only past listings (and, for past years, those NSE never listed) are missing for the same reason as section 2.
CPU: `public-past-issues` is ~470 KB of JSON; the weekly parse may exceed the free plan's 10 ms CPU limit (paid plan: 30 s). If it does, the call fails, health shows the error
and the rest keeps serving; upgrade the plan or move the base read to a capture job.

## Registrar normalization (`util/registrar.ts`)
MUFG/Link Intime/Intime -> `MUFG`; KFin/Karvy -> `KFINTECH`; Bigshare -> `BIGSHARE`; Cameo -> `CAMEO`; Skyline -> `SKYLINE`; Purva -> `PURVA`;
Maashitla -> `MAASHITLA`; Integrated Registry -> `INTEGRATED`; Beetal, Alankit, Maheshwari, CIL; anything else -> `OTHER` (name kept).

## Capturing real samples
`node tools/capture/capture.mjs [outDir]` (Node 20, no deps) saves raw bodies + `manifest.json` (NSE lists + 3 details/bid-details, past-issues + past-issue details, bhavcopy, Yahoo chart,
BSE page/API probes, investorgain page/API, ipowatch, chittorgarh dashboard/detail/subscription pages and report APIs 82/236); GitHub Action `capture-sources` (workflow_dispatch) runs it and
`npm run verify-captures` (in `worker/`, `CAPTURE_DIR` override; prints row counts and null ratios per source) and publishes `capture-<branch>/` to the `ci-results` branch.

## Ops
- Health: `GET /v1/health`. Force refresh: `POST /v1/admin/refresh` with `Authorization: Bearer $ADMIN_TOKEN`.
- Real fixtures live in `worker/test/fixtures/real/` (copied from capture runs); refresh them from `ci-results` when a source changes layout.

## GMP (updated 28 Dec 2026)
SEBI's advisory of 16 Dec 2026 told exchanges, registered intermediaries and other regulated entities to stop publishing GMP. InvestorGain
and IPO Watch withdrew their figures. GMP now comes from gmpwala.in and ipomaster.net, which publish it openly and allow automated reading in
robots.txt (`worker/src/sources/gmpOpen.ts`). When they disagree the app shows gmpwala's figure plus the range. Quotes older than 3 days are dropped.
