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
// ---- listed-price candidates (NSE quote/historical are blocked from datacenters; probe the alternatives)
const ddmmyyyy = (t) => `${String(t.getUTCDate()).padStart(2, "0")}-${String(t.getUTCMonth() + 1).padStart(2, "0")}-${t.getUTCFullYear()}`;
const daysAgo = (n) => new Date(Date.now() - n * 86_400_000);
await get("nse-quote", "json", `${NSE}/api/quote-equity?symbol=${symbol && series === "EQ" ? symbol : "RELIANCE"}`, nseH);
await get("nse-historical", "json", `${NSE}/api/historical/cm/equity?symbol=RELIANCE&series=%5B%22EQ%22%5D&from=${ddmmyyyy(daysAgo(10))}&to=${ddmmyyyy(daysAgo(0))}`, nseH);
// Yahoo Finance daily candles (public chart endpoint)
await get("yahoo-chart", "json", "https://query1.finance.yahoo.com/v8/finance/chart/RELIANCE.NS?range=1mo&interval=1d", { Accept: "application/json,*/*" });
await get("yahoo-chart-sme", "json", `https://query1.finance.yahoo.com/v8/finance/chart/${encodeURIComponent((sme?.symbol ?? "RELIANCE") + ".NS")}?range=1mo&interval=1d`, { Accept: "application/json,*/*" });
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
for (let n = 0; n < 6; n++) {
  const t = daysAgo(n);
  if ([0, 6].includes(t.getUTCDay())) continue;
  const tag = `${t.getUTCFullYear()}${String(t.getUTCMonth() + 1).padStart(2, "0")}${String(t.getUTCDate()).padStart(2, "0")}`;
  const r = await get("bse-bhavcopy", "csv", `https://www.bseindia.com/download/BhavCopy/Equity/BhavCopy_BSE_CM_0_0_0_${tag}_F_0000.CSV`, { Referer: "https://www.bseindia.com/", Accept: "text/csv,*/*" }, { maxStore: 40_000 });
  if (r && r.r.status === 200) break;
}

// ---- BSE: the page is an Angular SPA shell. Record the HTML, then mine its JS bundles for API paths and probe them.
const bse = await get("bse-issues", "html", "https://www.bseindia.com/markets/PublicIssues/IPOIssues_new.aspx?id=1&Type=p", { Referer: "https://www.bseindia.com/", Accept: "text/html,*/*" });
async function mineScripts(label, pageUrl, html, patterns, maxScripts = 40) {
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
        const a = Math.max(0, mm.index - 90), b = Math.min(body.length, mm.index + mm[0].length + 160);
        out.push(`${u.split("/").pop()} :: ${body.slice(a, b).replace(/\s+/g, " ")}`);
        if (out.length > 400) break;
      }
    } catch (e) { out.push(`ERR ${u} ${e?.message}`); }
  }
  await writeFile(join(OUT, `${label}-js-hints.txt`), [...new Set(out)].join("\n"));
  return out;
}
let bseHints = [];
if (bse) bseHints = await mineScripts("bse", "https://www.bseindia.com/", bse.body, [/BseIndiaAPI\/api\/[A-Za-z0-9_\/\-?=&.{}$]*/g, /["'`][A-Za-z]*(?:IPO|Ipo|PublicIssue|publicIssue|PublicIssues)[A-Za-z]*(?:\/w)?[?"'`][^"'`]{0,60}/g]);
const bseApis = [...new Set(bseHints.map((h) => h.match(/BseIndiaAPI\/api\/([A-Za-z0-9_\-]+(?:\/w)?)/)?.[1]).filter((x) => x && /ipo|issue|public|bid|subscr/i.test(x)))].slice(0, 8);
manifest.bseApiCandidates = bseApis;
for (const [i, a] of bseApis.entries()) await get(`bse-api-${i + 1}`, "json", `https://api.bseindia.com/BseIndiaAPI/api/${a}`, { Referer: "https://www.bseindia.com/", Origin: "https://www.bseindia.com", Accept: "application/json,*/*" }, { maxStore: 400_000 });

// ---- GMP sources
const { y, m, fy } = istParts();
const IG = { Accept: "application/json,*/*", Referer: "https://www.investorgain.com/report/live-ipo-gmp/331/" };
await get("investorgain-api", "json", `https://webnodejs.investorgain.com/cloud/report/data-read/331/1/${m}/${y}/${fy}/0/all`, IG);
await get("investorgain-api-v2", "json", `https://webnodejs.investorgain.com/cloud/v2/report/data-read/331/1/${m}/${y}/${fy}/0/all?search=&v=1`, IG);
await get("investorgain-page", "html", "https://www.investorgain.com/report/live-ipo-gmp/331/", { Accept: "text/html,*/*" });
await get("ipowatch-gmp", "html", "https://ipowatch.in/ipo-grey-market-premium-latest-ipo-gmp/", { Accept: "text/html,*/*" });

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
const subTargets = [...liveLinks.slice(0, 2), ...(listedU ? [listedU] : [])];
for (const [i, u] of subTargets.entries()) await get(`chittorgarh-sub${i + 1}`, "html", u.replace("/ipo/", "/ipo_subscription/"), { Accept: "text/html,*/*" });
manifest.chittorgarhSubUrls = subTargets.map((u) => u.replace("/ipo/", "/ipo_subscription/"));

// chittorgarh report JSON API (what the report pages call). The scripts are mined so the real URL shape is on record.
if (list82) await mineScripts("chittorgarh", CH + "/", list82.body, [/data-read[^"'`]{0,120}/g, /webnodejs[^"'`]{0,120}/g, /cloud\/(?:v2\/)?report[^"'`]{0,100}/g, /ipo_subscription[^"'`]{0,80}/g], 30);
const CHAPI = "https://webnodejs.chittorgarh.com/cloud/report/data-read";
const chH = { Accept: "application/json,*/*", Referer: CH + "/", Origin: CH };
const chProbe = [
  ["ch-list-cur", `${CHAPI}/82/1/${m}/${y}/${fy}/0/all?search=&v=1`],
  ["ch-list-2025-all", `${CHAPI}/82/1/12/2025/2025-26/0/all?search=&v=1`],
  ["ch-list-2025-m1", `${CHAPI}/82/1/1/2025/2024-25/0/all?search=&v=1`],
  ["ch-list-2025-main", `${CHAPI}/82/1/12/2025/2025-26/0/mainboard?search=&v=1`],
  ["ch-list-2025-sme", `${CHAPI}/82/1/12/2025/2025-26/0/sme?search=&v=1`],
  ["ch-list-2023-sme-p2", `${CHAPI}/82/2/12/2023/2023-24/0/sme?search=&v=1`],
  ["ch-rep25-2025-main", `${CHAPI}/25/1/12/2025/2025-26/0/mainboard?search=&v=1`],
  ["ch-rep236-2025-main", `${CHAPI}/236/1/12/2025/2025-26/0/mainboard?search=&v=1`],
  ["ch-rep21-cur", `${CHAPI}/21/1/${m}/${y}/${fy}/0/all?search=&v=1`],
];
for (const [n, u] of chProbe) await get(n, "json", u, chH, { maxStore: 600_000 });

await writeFile(join(OUT, "manifest.json"), JSON.stringify(manifest, null, 2));
const bad = manifest.entries.filter((e) => e.error || (e.status ?? 0) >= 400);
console.log(`\n${manifest.entries.length - bad.length}/${manifest.entries.length} captured OK; manifest -> ${join(OUT, "manifest.json")}`);
// exit 0 even with blocked sources: the workflow must still upload whatever was captured.
