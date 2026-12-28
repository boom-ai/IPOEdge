#!/usr/bin/env node
// Captures the raw responses every IPOEdge parser consumes. Node >= 20, built-in fetch only, no dependencies.
//   node tools/capture/capture.mjs [outDir]        (default: ./capture-out)
// Writes <outDir>/<name>.<ext> for each URL plus manifest.json (status codes, sizes, errors). Never throws on HTTP errors:
// a blocked source is recorded in the manifest so the failure is itself diagnostic.
import { mkdir, writeFile } from "node:fs/promises";
import { join } from "node:path";

const OUT = process.argv[2] ?? "capture-out";
const UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
const TIMEOUT = 25_000;
const manifest = { capturedAt: new Date().toISOString(), node: process.version, entries: [] };

async function get(name, ext, url, headers = {}, { maxStore = 3_000_000 } = {}) {
  const entry = { name, file: null, url, status: null, bytes: 0, contentType: null, error: null };
  manifest.entries.push(entry);
  try {
    const r = await fetch(url, { headers: { "User-Agent": UA, "Accept-Language": "en-US,en;q=0.9", ...headers }, signal: AbortSignal.timeout(TIMEOUT), redirect: "follow" });
    const body = await r.text();
    entry.status = r.status;
    entry.contentType = r.headers.get("content-type");
    entry.bytes = body.length;
    entry.file = `${name}.${ext}`;
    await writeFile(join(OUT, entry.file), body.length > maxStore ? body.slice(0, maxStore) : body);
    if (body.length > maxStore) entry.truncatedTo = maxStore;
    console.log(`${String(r.status).padEnd(4)} ${String(body.length).padStart(8)}  ${name}  ${url}`);
    return { r, body };
  } catch (e) {
    entry.error = String(e?.message ?? e);
    console.log(`ERR  ${name}  ${url}  ${entry.error}`);
    return null;
  }
}

function istParts(d = new Date()) {
  const ist = new Date(d.getTime() + 330 * 60_000);
  const y = ist.getUTCFullYear(), m = ist.getUTCMonth() + 1;
  const fy = m >= 4 ? y : y - 1;
  return { y, m, fy: `${fy}-${String((fy + 1) % 100).padStart(2, "0")}` };
}

await mkdir(OUT, { recursive: true });

// ---- NSE: cookie handshake first, then the API endpoints
const NSE = "https://www.nseindia.com";
const nseBase = { Accept: "application/json, text/plain, */*", Referer: `${NSE}/market-data/all-upcoming-issues-ipo`, Connection: "keep-alive" };
const home = await get("nse-home", "html", NSE + "/", { Accept: "text/html,application/xhtml+xml,*/*;q=0.8" });
const cookies = home ? (home.r.headers.getSetCookie?.() ?? []).map((c) => c.split(";")[0]).join("; ") : "";
manifest.nseCookieNames = cookies.split("; ").map((c) => c.split("=")[0]).filter(Boolean);
const nseH = { ...nseBase, Cookie: cookies };
const up = await get("nse-upcoming", "json", `${NSE}/api/all-upcoming-issues?category=ipo`, nseH);
const cur = await get("nse-current", "json", `${NSE}/api/ipo-current-issue`, nseH);
// pick symbols from the lists: first EQ issue (primary), a second EQ issue and one SME issue
const picks = [];
const nseRows = [];
for (const x of [cur, up]) {
  if (!x) continue;
  try {
    const j = JSON.parse(x.body);
    for (const r of Array.isArray(j) ? j : j.data ?? []) if (r?.symbol && !/^(DEBT|GS|TB|SG)$/i.test(r.series ?? "") && !nseRows.some((n) => n.symbol === r.symbol)) nseRows.push(r);
  } catch { /* not JSON */ }
}
const first = nseRows.find((r) => (r.series ?? "EQ") === "EQ") ?? nseRows[0];
const second = nseRows.find((r) => (r.series ?? "EQ") === "EQ" && r !== first);
const sme = nseRows.find((r) => r.series === "SME");
for (const r of [first, second, sme]) if (r && !picks.includes(r)) picks.push(r);
let symbol = first?.symbol ?? null, series = first?.series ?? "EQ";
manifest.nseSymbol = symbol;
manifest.nsePicks = picks.map((r) => `${r.symbol}/${r.series}`);
for (const [i, r] of picks.entries()) {
  const q = `symbol=${encodeURIComponent(r.symbol)}&series=${encodeURIComponent(r.series ?? "EQ")}`;
  const suffix = i === 0 ? "" : `-${i + 1}`;
  await get(`nse-detail${suffix}`, "json", `${NSE}/api/ipo-detail?${q}`, nseH);
  await get(`nse-bid-details${suffix}`, "json", `${NSE}/api/ipo-bid-details?${q}`, nseH);
}
// NSE "past issues": one call lists every NSE IPO since 2012 (the start/end params are ignored). Probe ipo-detail on past symbols.
const past = await get("nse-past-issues", "json", `${NSE}/api/public-past-issues?index=equities&start_date=01-01-2020&end_date=31-12-2026`, nseH, { maxStore: 700_000 });
const pastSym = [];
let pastRows = [];
try { pastRows = JSON.parse(past.body); } catch { /* ignore */ }
const yearOf = (r) => Number((r.ipoStartDate ?? "").slice(-4));
const pickPast = (pred) => pastRows.find((r) => r.symbol && r.listingDate && r.listingDate !== "-" && pred(r));
for (const r of [
  pickPast((r) => r.securityType === "Equity" && yearOf(r) === 2026),
  pickPast((r) => r.securityType === "Equity" && yearOf(r) === 2024),
  pickPast((r) => r.securityType === "Equity" && yearOf(r) === 2021),
  pickPast((r) => r.securityType === "SME" && yearOf(r) === 2024),
  pickPast((r) => r.securityType === "SME" && yearOf(r) === 2022),
]) if (r && !pastSym.includes(r)) pastSym.push(r);
manifest.pastPicks = pastSym.map((r) => `${r.symbol}/${r.securityType}/${r.ipoStartDate}/${r.listingDate}`);
for (const [i, r] of pastSym.entries()) {
  await get(`nse-detail-past${i + 1}`, "json", `${NSE}/api/ipo-detail?symbol=${encodeURIComponent(r.symbol)}&series=${r.securityType === "SME" ? "SME" : "EQ"}`, nseH);
}
// bhavcopy of the most recent listing day among the picks (validates listing open/close from the archive)
const lastListed = pastSym[1] ?? pastSym[0];   // an issue that listed long enough ago for its file to exist
if (lastListed) {
  const mon = { JAN: "01", FEB: "02", MAR: "03", APR: "04", MAY: "05", JUN: "06", JUL: "07", AUG: "08", SEP: "09", OCT: "10", NOV: "11", DEC: "12" };
  const [dd, mmm, yyyy] = lastListed.listingDate.split("-");
  const tag = `${dd}${mon[mmm.toUpperCase()]}${yyyy}`;
  const r = await get("nse-bhavcopy-listing", "csv", `https://nsearchives.nseindia.com/products/content/sec_bhavdata_full_${tag}.csv`, { Accept: "text/csv,*/*" }, { maxStore: 1_500_000 });
  if (r && r.r.status === 200) {
    const lines = r.body.split(/\r?\n/);
    await writeFile(join(OUT, "nse-bhavcopy-listing.csv"), [lines[0], ...lines.filter((l) => l.startsWith(lastListed.symbol + ","))].join("\n"));
  }
}

// ---- listed-price candidates (NSE quote/historical are blocked from datacenters; probe the alternatives)
const ddmmyyyy = (t) => `${String(t.getUTCDate()).padStart(2, "0")}-${String(t.getUTCMonth() + 1).padStart(2, "0")}-${t.getUTCFullYear()}`;
const daysAgo = (n) => new Date(Date.now() - n * 86_400_000);
await get("nse-quote", "json", `${NSE}/api/quote-equity?symbol=${symbol && series === "EQ" ? symbol : "RELIANCE"}`, nseH);
await get("nse-historical", "json", `${NSE}/api/historical/cm/equity?symbol=RELIANCE&series=%5B%22EQ%22%5D&from=${ddmmyyyy(daysAgo(10))}&to=${ddmmyyyy(daysAgo(0))}`, nseH);
// Yahoo Finance daily candles (public chart endpoint)
await get("yahoo-chart", "json", "https://query1.finance.yahoo.com/v8/finance/chart/RELIANCE.NS?range=1mo&interval=1d", { Accept: "application/json,*/*" });
await get("yahoo-chart-sm", "json", "https://query1.finance.yahoo.com/v8/finance/chart/AATMAJ.NS?range=max&interval=1d", { Accept: "application/json,*/*" }, { maxStore: 200_000 });
await get("yahoo-chart-bo", "json", "https://query1.finance.yahoo.com/v8/finance/chart/544666.BO?range=max&interval=1d", { Accept: "application/json,*/*" }, { maxStore: 200_000 });
await get("yahoo-chart-ipo", "json", "https://query1.finance.yahoo.com/v8/finance/chart/GKSL.NS?range=max&interval=1d", { Accept: "application/json,*/*" }, { maxStore: 200_000 });
// NSE end-of-day archive: one CSV holds every symbol's open/close/last for a day (all series, incl. SM = Emerge SME)
const keep = new Set(["RELIANCE", ...nseRows.map((r) => r.symbol)]);
for (let n = 0; n < 6; n++) {
  const t = daysAgo(n);
  if ([0, 6].includes(t.getUTCDay())) continue;
  const tag = `${String(t.getUTCDate()).padStart(2, "0")}${String(t.getUTCMonth() + 1).padStart(2, "0")}${t.getUTCFullYear()}`;
  const r = await get("nse-bhavcopy", "csv", `https://nsearchives.nseindia.com/products/content/sec_bhavdata_full_${tag}.csv`, { Accept: "text/csv,*/*" }, { maxStore: 1_500_000 });
  if (r && r.r.status === 200) {
    const lines = r.body.split(/\r?\n/);
    const sm = lines.filter((l) => /,\s*SM\s*,/.test(l)).slice(0, 8);
    const sel = lines.filter((l, i) => i === 0 || keep.has(l.split(",")[0]));
    await writeFile(join(OUT, "nse-bhavcopy.csv"), [...sel, "--- SM series sample ---", ...sm].join("\n"));
    manifest.bhavcopyDate = tag; manifest.bhavcopyLines = lines.length;
    break;
  }
}
for (const tag of ["10062022", "15092020"]) {
  const r = await get(`nse-bhavcopy-${tag}`, "csv", `https://nsearchives.nseindia.com/products/content/sec_bhavdata_full_${tag}.csv`, { Accept: "text/csv,*/*" }, { maxStore: 1_500_000 });
  if (r && r.r.status === 200) { const lines = r.body.split(/\r?\n/); await writeFile(join(OUT, `nse-bhavcopy-${tag}.csv`), lines.slice(0, 12).join("\n")); manifest[`bhavcopy${tag}Lines`] = lines.length; }
}
for (let n = 0; n < 6; n++) {
  const t = daysAgo(n);
  if ([0, 6].includes(t.getUTCDay())) continue;
  const tag = `${t.getUTCFullYear()}${String(t.getUTCMonth() + 1).padStart(2, "0")}${String(t.getUTCDate()).padStart(2, "0")}`;
  const r = await get("bse-bhavcopy", "csv", `https://www.bseindia.com/download/BhavCopy/Equity/BhavCopy_BSE_CM_0_0_0_${tag}_F_0000.CSV`, { Referer: "https://www.bseindia.com/", Accept: "text/csv,*/*" }, { maxStore: 40_000 });
  if (r && r.r.status === 200) break;
}

// ---- BSE: the page is an Angular SPA shell. Record the HTML, then mine its JS bundles for API paths and probe them.
const bse = await get("bse-issues", "html", "https://www.bseindia.com/markets/PublicIssues/IPOIssues_new.aspx?id=1&Type=p", { Referer: "https://www.bseindia.com/", Accept: "text/html,*/*" });
async function mineScripts(label, pageUrl, html, patterns, maxScripts = 40, ctxAfter = 160) {
  const out = [];
  const srcs = [...new Set([...html.matchAll(/<script[^>]+src\s*=\s*["']([^"']+\.js[^"']*)["']/gi)].map((m) => new URL(m[1], pageUrl).toString()))];
  // Next.js chunks referenced from flight data
  for (const m of html.matchAll(/\/_next\/static\/chunks\/[A-Za-z0-9_.\-]+\.js/g)) { const u = new URL(m[0], pageUrl).toString(); if (!srcs.includes(u)) srcs.push(u); }
  manifest[`${label}Scripts`] = srcs.length;
  for (const u of srcs.slice(0, maxScripts)) {
    try {
      const r = await fetch(u, { headers: { "User-Agent": UA, Referer: pageUrl }, signal: AbortSignal.timeout(TIMEOUT) });
      const body = await r.text();
      for (const re of patterns) for (const mm of body.matchAll(re)) {
        const a = Math.max(0, mm.index - 60), b = Math.min(body.length, mm.index + mm[0].length + ctxAfter);
        out.push(`${u.split("/").pop()} :: ${body.slice(a, b).replace(/\s+/g, " ")}`);
        if (out.length > 400) break;
      }
    } catch (e) { out.push(`ERR ${u} ${e?.message}`); }
  }
  await writeFile(join(OUT, `${label}-js-hints.txt`), [...new Set(out)].join("\n"));
  return out;
}
if (bse) await mineScripts("bse", "https://www.bseindia.com/", bse.body, [/\/[A-Za-z_]*(?:Bid|IPO|Ipo|PublicIssue|Issue|Subscr)[A-Za-z_]*\/w\??[^"'`)]{0,140}/g, /get[A-Za-z]*(?:Bid|IPO|Ipo)[A-Za-z]*\s*:\s*[^,;]{0,200}/g], 40, 30);
const BSEAPI = "https://api.bseindia.com/BseIndiaAPI/api";
const bseH = { Referer: "https://www.bseindia.com/", Origin: "https://www.bseindia.com", Accept: "application/json,*/*" };
const bseProbe = [
  ["bse-api-public-issue", `${BSEAPI}/GetPublicIssue_par_updated/w?flag=1`],
  ["bse-api-public-issue-filter", `${BSEAPI}/GetPublicIssue_par_updated/w?flag=1&status=&exchange=&ir_flag=IPO`],
  ["bse-api-tracker-2025", `${BSEAPI}/IPOTrackerN/w?Fromdt=2025`],
  ["bse-api-more-company", `${BSEAPI}/MoreCompanyN/w?Fromdt=2025&company=&flag=1&type=2`],
  ["bse-api-ipoyear", `${BSEAPI}/IPOYear/w`],
];
for (const [n, u] of bseProbe) await get(n, "json", u, bseH, { maxStore: 400_000 });
manifest.bseApiCandidates = bseProbe.map((x) => x[1]);

// ---- GMP sources
const { y, m, fy } = istParts();
const IG = { Accept: "application/json,*/*", Referer: "https://www.investorgain.com/report/live-ipo-gmp/331/" };
await get("investorgain-api", "json", `https://webnodejs.investorgain.com/cloud/report/data-read/331/1/${m}/${y}/${fy}/0/all`, IG);
await get("investorgain-api-v2", "json", `https://webnodejs.investorgain.com/cloud/v2/report/data-read/331/1/${m}/${y}/${fy}/0/all?search=&v=1`, IG);
await get("investorgain-page", "html", "https://www.investorgain.com/report/live-ipo-gmp/331/", { Accept: "text/html,*/*" });
await get("ipowatch-gmp", "html", "https://ipowatch.in/ipo-grey-market-premium-latest-ipo-gmp/", { Accept: "text/html,*/*" });

// ---- independent sites that still publish GMP openly (page + its robots rules)
for (const [name, url] of [
  ["gmpwala", "https://gmpwala.in/"],
  ["ipomaster", "https://ipomaster.net/ipo-gmp"],
  ["mainboardgmp", "https://mainboardgmp.com/"],
  ["alphave", "https://www.alphave.in/ipo"],
]) {
  await get(`gmp-${name}`, "html", url, { Accept: "text/html,*/*" });
  await get(`gmp-${name}-robots`, "txt", new URL("/robots.txt", url).href);
}

// ---- chittorgarh
const CH = "https://www.chittorgarh.com";
const dash = await get("chittorgarh-dashboard", "html", `${CH}/ipo/ipo_dashboard.asp`, { Accept: "text/html,*/*" });
const list82 = await get("chittorgarh-list82", "html", `${CH}/report/ipo-in-india-list-main-board-sme/82/`, { Accept: "text/html,*/*" });
const links = [];
for (const x of [dash, list82]) {
  if (!x) continue;
  for (const mm of x.body.matchAll(/href\s*=\s*["']([^"']*\/ipo\/[a-z0-9-]+-ipo\/\d+\/?)["']/gi)) {
    const u = new URL(mm[1], CH).toString();
    if (!links.includes(u)) links.push(u);
  }
}
manifest.chittorgarhLinksFound = links.length;
// detail pages: 3 discovered + the issues the exchanges list as live (anchor / subscription layout) + 1 recently listed
const slugOf = (name) => name.toLowerCase().replace(/\(.*?\)/g, " ").replace(/\b(limited|ltd|private|pvt|ipo)\b/g, " ").replace(/&/g, " and ").replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "");
const linkFor = (name) => { const sl = slugOf(name); return links.find((u) => { const ls = u.match(/\/ipo\/([a-z0-9-]+)-ipo\//)?.[1] ?? ""; return ls === sl || ls.startsWith(sl) || sl.startsWith(ls); }); };
const wantDetail = [...links.slice(0, 3)];
const liveLinks = [];
for (const r of nseRows.filter((r) => /Active/i.test(r.status ?? "") || true).slice(0, 12)) { const u = linkFor(r.companyName ?? ""); if (u && !liveLinks.includes(u)) liveLinks.push(u); }
for (const u of liveLinks.slice(0, 3)) if (!wantDetail.includes(u)) wantDetail.push(u);
const listedU = links.find((u) => /tmc-transformers|integris-medtech|travelstack|encube|monomark|matangi|swara-baby|a-j-packaging|vishwas/.test(u));
if (listedU && !wantDetail.includes(listedU)) wantDetail.push(listedU);
for (const [i, u] of wantDetail.entries()) await get(`chittorgarh-detail${i + 1}`, "html", u, { Accept: "text/html,*/*" });
manifest.chittorgarhDetailUrls = wantDetail;
// subscription pages (same slug/id under /ipo_subscription/): live issues + a listed one
const smeLink = sme ? linkFor(sme.companyName ?? "") : null;
const subTargets = [...liveLinks.slice(0, 2), ...(smeLink && !liveLinks.slice(0, 2).includes(smeLink) ? [smeLink] : []), ...(listedU ? [listedU] : [])];
for (const [i, u] of subTargets.entries()) await get(`chittorgarh-sub${i + 1}`, "html", u.replace("/ipo/", "/ipo_subscription/"), { Accept: "text/html,*/*" });
manifest.chittorgarhSubUrls = subTargets.map((u) => u.replace("/ipo/", "/ipo_subscription/"));
// an older (2025) listed issue: slug + id come from the performance-tracker API (a few public rows)
try {
  const t = await fetch(`https://webnodejs.chittorgarh.com/cloud/report/data-read/236/1/12/2025/2025-26/0/mainboard?search=&v=1`, { headers: { "User-Agent": UA, Origin: CH, Referer: CH + "/" }, signal: AbortSignal.timeout(TIMEOUT) });
  const row = (await t.json()).reportTableData?.[0];
  if (row) {
    const u = `${CH}/ipo/${row["~URLRewrite_Folder_Name"]}/${row["~id"]}/`;
    await get("chittorgarh-detail-old", "html", u, { Accept: "text/html,*/*" });
    await get("chittorgarh-sub-old", "html", u.replace("/ipo/", "/ipo_subscription/"), { Accept: "text/html,*/*" });
    manifest.chittorgarhOld = u;
  }
} catch (e) { manifest.chittorgarhOldError = String(e?.message ?? e); }

// chittorgarh report JSON API (what the report pages call). The scripts are mined so the real URL shape is on record.
if (list82) await mineScripts("chittorgarh", CH + "/", list82.body, [/data-read[^"'`]{0,120}/g, /webnodejs[^"'`]{0,120}/g, /cloud\/(?:v2\/)?report[^"'`]{0,100}/g, /page_size[^;]{0,200}/g, /fldpage_size[^;]{0,200}/g], 30, 700);
const CHAPI = "https://webnodejs.chittorgarh.com/cloud/report/data-read";
const chH = { Accept: "application/json,*/*", Referer: CH + "/", Origin: CH };
const chProbe = [
  ["ch-list-cur", `${CHAPI}/82/1/${m}/${y}/${fy}/0/all?search=&v=1`],
  ["ch-list-cur-main", `${CHAPI}/82/1/${m}/${y}/${fy}/0/mainboard?search=&v=1`],
  ["ch-list-prevmonth", `${CHAPI}/82/1/${m === 1 ? 12 : m - 1}/${y}/${fy}/0/all?search=&v=1`],
  ["ch-list-2025-main-p1", `${CHAPI}/82/1/12/2025/2025-26/0/mainboard?search=&v=1`],
  ["ch-list-2025-main-p2", `${CHAPI}/82/2/12/2025/2025-26/0/mainboard?search=&v=1`],
  ["ch-list-2025-main-m0", `${CHAPI}/82/1/0/2025/2025-26/0/mainboard?search=&v=1`],
  ["ch-list-2025-main-noq", `${CHAPI}/82/1/12/2025/2025-26/0/mainboard`],
  ["ch-list-2025-main-ref", `${CHAPI}/82/1/12/2025/2025-26/0/mainboard?search=&v=1`, { Referer: `${CH}/report/ipo-in-india-list-main-board-sme/82/mainboard/?year=2025` }],
  ["ch-list-2024-sme-p1", `${CHAPI}/82/1/12/2024/2024-25/0/sme?search=&v=1`],
  ["ch-list-2021-main-p1", `${CHAPI}/82/1/12/2021/2021-22/0/mainboard?search=&v=1`],
  ["ch-rep236-cur-main", `${CHAPI}/236/1/${m}/${y}/${fy}/0/mainboard?search=&v=1`],
  ["ch-rep236-2025-main-p2", `${CHAPI}/236/2/12/2025/2025-26/0/mainboard?search=&v=1`],
  ["ch-rep236-cur-sme", `${CHAPI}/236/1/${m}/${y}/${fy}/0/sme?search=&v=1`],
  ["ch-rep25-all", `${CHAPI}/25/1/${m}/${y}/${fy}/0/all?search=&v=1`],
  ["ch-rep25-0", `${CHAPI}/25/1/${m}/${y}/${fy}/0/0?search=&v=1`],
];
for (const [n, u, hx] of chProbe) await get(n, "json", u, { ...chH, ...(hx ?? {}) }, { maxStore: 600_000 });
// history list pages as a browser requests them
await get("chittorgarh-hist-main-2025", "html", `${CH}/report/ipo-in-india-list-main-board-sme/82/mainboard/?year=2025`, { Accept: "text/html,*/*" });
await get("chittorgarh-hist-sme-2025", "html", `${CH}/report/ipo-in-india-list-main-board-sme/82/sme/?year=2025`, { Accept: "text/html,*/*" });

await writeFile(join(OUT, "manifest.json"), JSON.stringify(manifest, null, 2));
const bad = manifest.entries.filter((e) => e.error || (e.status ?? 0) >= 400);
console.log(`\n${manifest.entries.length - bad.length}/${manifest.entries.length} captured OK; manifest -> ${join(OUT, "manifest.json")}`);
// exit 0 even with blocked sources: the workflow must still upload whatever was captured.
