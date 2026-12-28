# Registrar endpoints (device-side allotment check)

`verified` means **confirmed live by us** (tools/probe from an Indian-reachable runner). Only MUFG is `verified` so far; several issue lists are `listVerified`, see "CI probe status" below. The dev shell cannot reach registrar sites.
Evidence column lists the open-source projects whose code/tests document the endpoint (read via GitHub, not executed).
Until `verified` flips to `true` (the `verified` flag in each `*Client.kt`), an unreadable response degrades to NEEDS_CAPTCHA (WebView); transport failures stay ERROR.

Sources: A = deba608/IPO_Desk (src/registrars), B = shahnavazpathan/Qasid (lib/registrars), C = stackeducationorg/nirantara-ipo (server/src/registrars),
D = Axemoth/Axewatch-app (IpoAllotmentService.kt, Kotlin), E = BhavyaBulani/IPO-Allotment-Checker (live/alankit.py), F = Dragoon4002/peek (registrar/*.go).
All at https://github.com/<owner>/<repo>.

| Registrar (code) | Endpoint(s) | Method | Captcha enforced | verified | Mode | Notes |
|---|---|---|---|---|---|---|
| KFINTECH | List: GET `https://ipostatus.kfintech.com/` -> `static/js/main.<hash>.js`, JSON literal `[{clientId,name}]` inside bundle. Check: `https://0uz601ms56.execute-api.ap-south-1.amazonaws.com/prod/api/query?type=pan` with headers `reqparam=<PAN>`, `client_id=<clientId>`, Origin/Referer ipostatus.kfintech.com | GET | no (per A,B,C,D) | false (A,B,C,D agree) | native | Response `{data:[{Company,Name,Appln_No,App_Shares,All_Shares,Pan_No,DP_CLID,Consumer}]}` or `{error:"Record Not Found"}`. D sends empty client_id (all IPOs) and filters by Company; we send the issue's clientId and filter if several companies come back. Bundle scraping is fragile; AWS host is the site's own API Gateway. CI 2026-12-11: list PASS (4 issues) from `JSON.parse('[{"clientId":...}]')` in `main.0a2196b1.js`. Flaky from some runners: CloudFront answered every path (bundle, manifest.json) with index.html + `x-cache: Error from cloudfront`; the client now detects HTML-instead-of-JS and retries with a cache-buster, then fails the list (-> WebView via `WebFallbackOnListFailure`). |
| MUFG (Intime) | List `POST in.mpms.mufg.com/Initial_Offer/IPO.aspx/GetDetails`; `generateToken`; check `SearchOnPan` {clientid, PAN, IFSC, CHKVAL:1, token=AES(token)} | POST (JSON) | no: the page shows a captcha box but its script has the check commented out and never sends it | **true** (28 Dec 2026: live list, token and "no record" answer; positive row fields read from the page script) | The /Investor/PublicIssues site of early Dec 2026 is gone (404) |  |
| BIGSHARE | List: GET `https://ipo{,1,2}.bigshareonline.com/ipo_status.html`, `<select id=ddlCompany>`. Check: POST `/Data.aspx/FetchIpodetails` `{Applicationno:"",Company,SelectionType:"PN",PanNo,txtcsdl,txtDPID,txtClId,ddlType:"0",lang:"en",CaptchaToken:"",CaptchaAnswer:"",ResultToken:""}` | POST JSON `{"d":{...}}` | unknown/intermittent: page shows a captcha box; server answered without one (A issue #7, B, C "verified live") but can reply `Status:"CAPTCHA"` | false | native, NEEDS_CAPTCHA on `Status=CAPTCHA` | Status: OK/NOTFOUND/CAPTCHA/RATELIMIT/WARMING (WARMING -> NOT_YET_PUBLISHED). Fields APPLICATION_NO, DPID, Name, APPLIED, ALLOTED, optional Records[]. Three mirrors; "no record" only after all reachable mirrors say so (new data lands on mirrors at different times). "Please Enter Valid ..." in DPID is treated as ERROR (A treats as not found, C as error). CI 2026-12-11: list PASS (3 live options; retired ones sit in one big HTML comment, which the parser strips). From some runner IPs every mirror answers `403` from `awselb/2.0` (fixed ALB response, not a parser problem); list failure falls back to the WebView. |
| MAASHITLA | List: GET `https://api.maashitla.com/api/public-issue/companies`. Check: GET `.../public-issue/search?company_name=<name>&pan=<PAN>` | GET JSON | no (A: checked against api.maashitla.com/openapi.json) | false (A, D) | native | 200 `{company_name,pan,application_no,dpid_client_id,name,shares_applied,shares_alloted}`; 404 = no record. B uses a different AWS endpoint (`company-directory` + execute-api `/check/<slug>`); not used. PAN in query string: no logging interceptor is installed. |
| SKYLINE | List: GET `https://www.skylinerta.com/ipo.php` `<select name=company>`. Check: POST `display_application.php` `company=<id>` (yields `csrf_token`, session cookie) then POST same URL `{client_id:"",application_no:"",pan,csrf_token,company,action:"search"}` | POST form, HTML result | no (A "no CAPTCHA", B, C) | false | native | "No record found" text = not applied. Real result markup never captured, parsed with the generic table reader (reconstructed). |
| PURVA | List: GET `https://www.purvashare.com/investor-service/ipo-query` `<select name=company_id>`. Check: POST same URL form `{csrfmiddlewaretoken,company_id,applicationNumber:"",panNumber}` + session cookie, redirects off | POST form | no (A, B) | false | native | "Not found" = HTTP 302 with Django flash cookie `messages=` (zlib/base64url). 200 page with `results-table` is parsed by the generic table reader (reconstructed). A 302 without a "no record" message is ERROR, not NOT_APPLIED. CI 2026-12-11: page 200 with the Django form (`csrfmiddlewaretoken`, `company_id`, `applicationNumber`, `panNumber`) but an **empty** `<select>` (no active issues): an empty list is valid, not a failure. Some runner IPs get `403` from `awselb/2.0` on every path (IP-based, nothing to fix client-side); list failure falls back to the WebView. |
| INTEGRATED | List: POST `https://ipostatus.integratedregistry.in/RegistrarsToAjax.aspx` `Req=1&Comp=IPO`. Lookup (B only): POST `NCDAllotmentDetailsdataLaodNew.aspx` `Req=2&Comp&AppNum=&Choice=3&PANNO&DPClit=&TYPE=IPO&Captcha=undefined` | POST form | unknown (B says captcha is client-side only) | false (single source) | list native, **check = WebView** | We do not send a placeholder captcha value. Native lookup stays disabled until the probe shows an answer without any captcha input; flip is a small change in `IntegratedClient`. A documents an alternative IRMS_V2/IPO.aspx flow, unverified. |
| CAMEO | List: GET `https://ipostatus1.cameoindia.com/` `<select id=drpCompany>`. Form: `drpCompany, ddlUserTypes="PAN NO", txtfolio, txt_phy_captcha, btngenerate` + `__VIEWSTATE` | POST WebForms | **yes** (server-verified image, session-bound; C) | false | **WebView** | ipo.cameoindia.com is only a router/SPA (A found no API). F posts a garbage captcha; not done here. |
| ALANKIT | List: GET `https://ipo.alankit.com/Query/companylist`. Check: POST `/Query/GetQueryResult` `{CompCode,SearchParam:"PANNO",SearchValue,ASBAType:""}` | JSON | no: "captcha" is an arithmetic puzzle checked only in the browser, request has no captcha field (E, "validated 2026-08-26") | false (single source) | native, WebView on any unreadable answer | `[]` = no record; rows `{CLID,PANNO,APPLNO,NAME,APPLIED,ALLOTED}`. companylist JSON keys not confirmed: parsed defensively. |
| BEETAL | `https://beetal.in/investor-services/` (SPA, API unknown; A found none) | - | unknown | false | **WebView** | Page URL unverified. No issue list: IPO name is matched in the injected JS. |
| MAHESHWARI | `https://www.mdpl.in/` (linked from ipoplatform.com) | - | unknown | false | **WebView** | URL unverified. |
| CIL | `https://www.cilsecurities.com/` | - | unknown | false | **WebView** | URL is a guess, **needs confirming**. |

Not covered: MAS Services (masserv.com), Satellite, Accurate; B has native clients for them if wanted later.

## CI probe status (2026-12-11, `reg-fix` runs; tools/probe, PROBE_DUMP=1 dumps raw list/page/bundle bodies to `ci-results:probe-<branch>/probe-dump/`)

`listVerified` = the issue-list request was parsed in CI. It says nothing about the PAN check; `verified` (the flag in each client, which drives the NOT_APPLIED/ERROR -> NEEDS_CAPTCHA degrade in `BaseClient`) stays `false` for every registrar until a real check response has been parsed in CI with a `PROBE_PAN`.

| Registrar | listVerified | Check path in the app | Notes |
|---|---|---|---|
| KFINTECH | yes (flaky per runner/edge) | native, degrades to WebView | CloudFront edge errors, see table |
| MUFG | yes | native | live 28 Dec 2026 |
| BIGSHARE | yes (flaky per runner IP) | native, degrades to WebView | awselb 403 from some IPs |
| PURVA | yes, list currently empty | native, degrades to WebView | awselb 403 from some IPs |
| MAASHITLA, SKYLINE, INTEGRATED, CAMEO, ALANKIT | yes | as in the table | ALANKIT's list currently holds a single NCD |
| BEETAL, MAHESHWARI, CIL | page reachable only | WebView | |

Real excerpts of the KFIN bundle, the Bigshare dropdown, the Purva form and the MUFG form are used as REAL-FIXTURE in the unit tests.

## Response samples
Unit-test fixtures are labelled REAL-FIXTURE (copied from an OSS project's tests), REAL-SHAPE (field names documented by OSS code, values invented) or RECONSTRUCTED. No live response was captured by us.

## Verification
`PROBE_PAN=<your PAN> node tools/probe/probe.mjs` (Node 20) from an Indian-reachable runner. Prints a pass/fail table (PAN masked, bodies never printed) and writes `probe-results.json`. After a registrar passes, set its `verified = true`.
`PROBE_DUMP=1` additionally saves raw list/page/bundle responses (never PAN checks) under `probe-dump/`.
