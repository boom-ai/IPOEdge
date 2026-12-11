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

async function get(name, ext, url, headers = {}) {
  const entry = { name, file: null, url, status: null, bytes: 0, contentType: null, error: null };
  manifest.entries.push(entry);
  try {
    const r = await fetch(url, { headers: { "User-Agent": UA, "Accept-Language": "en-US,en;q=0.9", ...headers }, signal: AbortSignal.timeout(TIMEOUT), redirect: "follow" });
    const body = await r.text();
    entry.status = r.status;
    entry.contentType = r.headers.get("content-type");
    entry.bytes = body.length;
    entry.file = `${name}.${ext}`;
    await writeFile(join(OUT, entry.file), body);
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
// pick a symbol from whichever list has one
let symbol = null, series = "EQ";
for (const x of [cur, up]) {
  if (symbol || !x) continue;
  try {
    const j = JSON.parse(x.body);
    const arr = Array.isArray(j) ? j : j.data ?? [];
    if (arr[0]?.symbol) { symbol = arr[0].symbol; series = arr[0].series ?? "EQ"; }
  } catch { /* not JSON */ }
}
manifest.nseSymbol = symbol;
if (symbol) {
  const q = `symbol=${encodeURIComponent(symbol)}&series=${encodeURIComponent(series)}`;
  await get("nse-detail", "json", `${NSE}/api/ipo-detail?${q}`, nseH);
  await get("nse-bid-details", "json", `${NSE}/api/ipo-bid-details?${q}`, nseH);
}
// a well-known liquid symbol exercises the quote + historical parsers regardless of IPO activity
const d = (n) => { const t = new Date(Date.now() - n * 86_400_000); return `${String(t.getUTCDate()).padStart(2, "0")}-${String(t.getUTCMonth() + 1).padStart(2, "0")}-${t.getUTCFullYear()}`; };
await get("nse-quote", "json", `${NSE}/api/quote-equity?symbol=${symbol && series === "EQ" ? symbol : "RELIANCE"}`, nseH);
await get("nse-historical", "json", `${NSE}/api/historical/cm/equity?symbol=RELIANCE&series=%5B%22EQ%22%5D&from=${d(10)}&to=${d(0)}`, nseH);

// ---- BSE
await get("bse-issues", "html", "https://www.bseindia.com/markets/PublicIssues/IPOIssues_new.aspx?id=1&Type=p", { Referer: "https://www.bseindia.com/", Accept: "text/html,*/*" });

// ---- GMP sources
const { y, m, fy } = istParts();
await get("investorgain-api", "json", `https://webnodejs.investorgain.com/cloud/report/data-read/331/1/${m}/${y}/${fy}/0/all`, { Accept: "application/json,*/*", Referer: "https://www.investorgain.com/report/live-ipo-gmp/331/" });
await get("investorgain-page", "html", "https://www.investorgain.com/report/live-ipo-gmp/331/", { Accept: "text/html,*/*" });
await get("ipowatch-gmp", "html", "https://ipowatch.in/ipo-grey-market-premium-latest-ipo-gmp/", { Accept: "text/html,*/*" });

// ---- chittorgarh: two list pages + 3 detail pages
const dash = await get("chittorgarh-dashboard", "html", "https://www.chittorgarh.com/ipo/ipo_dashboard.asp", { Accept: "text/html,*/*" });
const list82 = await get("chittorgarh-list82", "html", "https://www.chittorgarh.com/report/ipo-in-india-list-main-board-sme/82/", { Accept: "text/html,*/*" });
const links = [];
for (const x of [dash, list82]) {
  if (!x) continue;
  for (const mm of x.body.matchAll(/href\s*=\s*["']([^"']*\/ipo\/[a-z0-9-]+-ipo\/\d+\/?)["']/gi)) {
    const u = new URL(mm[1], "https://www.chittorgarh.com").toString();
    if (!links.includes(u)) links.push(u);
  }
}
manifest.chittorgarhLinksFound = links.length;
for (const [i, u] of links.slice(0, 3).entries()) await get(`chittorgarh-detail${i + 1}`, "html", u, { Accept: "text/html,*/*" });

await writeFile(join(OUT, "manifest.json"), JSON.stringify(manifest, null, 2));
const bad = manifest.entries.filter((e) => e.error || (e.status ?? 0) >= 400);
console.log(`\n${manifest.entries.length - bad.length}/${manifest.entries.length} captured OK; manifest -> ${join(OUT, "manifest.json")}`);
// exit 0 even with blocked sources: the workflow must still upload whatever was captured.
