// Runs every parser against real captures (default ../capture-out, override with CAPTURE_DIR) and prints row counts and
// null-field ratios, so layout drift / wrong guesses are obvious. Usage: npm run verify-captures
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { join, resolve } from "node:path";
import { parseNseBidDetails, parseNseDetail, parseNseIssueList } from "../src/sources/nse";
import { parseBseIssues, parseBseJson } from "../src/sources/bse";
import { parseInvestorgain } from "../src/sources/investorgain";
import { parseIpowatch } from "../src/sources/ipowatch";
import { parseChittorgarhDetail, parseChittorgarhList } from "../src/sources/chittorgarh";
import { parseChittorgarhSubscription } from "../src/sources/chsub";
import { parseBhavcopy } from "../src/sources/bhav";
import { applyChPerformance, parseChPerformance, parsePastIssues } from "../src/history";
import type { Fields, SourceRecord } from "../src/types";

const dir = resolve(process.env.CAPTURE_DIR ?? join(process.cwd(), "..", "capture-out"));
const now = new Date();
const T = now.toISOString();
const read = (f: string): string | null => (existsSync(join(dir, f)) ? readFileSync(join(dir, f), "utf8") : null);
const jsonOf = (t: string): unknown => { try { return JSON.parse(t); } catch { return null; } };

let problems = 0;
const line = (s: string) => console.log(s);

function report(label: string, recs: SourceRecord[]): void {
  line(`\n== ${label}: ${recs.length} rows`);
  if (!recs.length) { problems++; line("   !! zero rows parsed"); return; }
  const keys = new Set<string>();
  for (const r of recs) for (const k of Object.keys(r.fields)) keys.add(k);
  const base: (keyof Fields)[] = ["openDate", "closeDate", "priceBandHigh", "lotSize", "gmp", "issueSizeCr", "symbol"];
  for (const k of base) keys.add(k);
  const rows = [...keys].sort().map((k) => {
    const filled = recs.filter((r) => { const v = (r.fields as Record<string, unknown>)[k]; return v !== null && v !== undefined && !(Array.isArray(v) && !v.length); }).length;
    return `   ${k.padEnd(18)} ${String(filled).padStart(3)}/${recs.length}  null ${(100 * (1 - filled / recs.length)).toFixed(0).padStart(3)}%`;
  });
  line(rows.join("\n"));
  line(`   sample: ${recs.slice(0, 3).map((r) => r.name).join(" | ")}`);
}

line(`captures: ${dir}`);
if (!existsSync(dir)) { line("no capture directory; nothing to verify"); process.exit(0); }
const manifest = read("manifest.json");
if (manifest) for (const e of (jsonOf(manifest) as { entries: { name: string; status: number | null; error: string | null; bytes: number }[] }).entries) line(`   ${String(e.status ?? "ERR").padEnd(4)} ${String(e.bytes).padStart(8)}  ${e.name}${e.error ? "  " + e.error : ""}`);

const run = (label: string, file: string, fn: (text: string) => SourceRecord[]) => {
  const t = read(file);
  if (t === null) { line(`\n-- ${label}: ${file} not present, skipped`); return; }
  try { report(label, fn(t)); } catch (e) { problems++; line(`\n== ${label}: PARSER THREW ${(e as Error).message}`); }
};

run("NSE upcoming", "nse-upcoming.json", (t) => parseNseIssueList(jsonOf(t), now, T));
run("NSE current", "nse-current.json", (t) => parseNseIssueList(jsonOf(t), now, T));
for (const sfx of ["", "-2", "-3"]) {
  const detail = read(`nse-detail${sfx}.json`);
  if (detail) {
    const f = parseNseDetail(jsonOf(detail), now, T);
    line(`\n== NSE ipo-detail${sfx}: fields found = ${Object.keys(f).join(", ") || "NONE"}`);
    if (!Object.keys(f).length) problems++;
    const sub = parseNseBidDetails(jsonOf(detail), T);
    line(`   subscription (inside detail): source=${sub?.source} total=${sub?.total} categories=${sub?.categories?.map((c) => `${c.category}:${c.times}`).join(" ")}`);
  }
  const bid = read(`nse-bid-details${sfx}.json`);
  if (bid) { const sub = parseNseBidDetails(jsonOf(bid), T); line(`== NSE bid-details${sfx} endpoint: source=${sub?.source} total=${sub?.total} categories=${sub?.categories?.map((c) => `${c.category}:${c.times}`).join(" ")}`); }
}
const quote = read("nse-quote.json");
if (quote) line(`\n== NSE quote-equity (no longer used; 403 from datacenters): ${quote.slice(0, 80).replace(/\s+/g, " ")}`);
const hist = read("nse-historical.json");
if (hist) line(`== NSE historical (no longer used): ${jsonOf(hist) ? "JSON" : "NOT JSON (" + hist.slice(0, 60).replace(/\s+/g, " ") + ")"}`);
run("BSE page (SPA shell expected)", "bse-issues.html", (t) => parseBseIssues(t, now, T));
for (const f of ["bse-api-public-issue.json", "bse-api-public-issue-filter.json", "bse-api-tracker-2025.json", "bse-api-ipoyear.json", "bse-api-more-company.json"]) {
  const t = read(f);
  if (t !== null) { const j = jsonOf(t); if (j === null) line(`\n== ${f}: not JSON (${t.slice(0, 50).replace(/\s+/g, " ")})`); else report(`BSE API ${f}`, parseBseJson(j, now, T)); }
}
run("investorgain (JSON api v1, 404 expected)", "investorgain-api.json", (t) => parseInvestorgain(t, now, T));
run("investorgain (JSON api v2)", "investorgain-api-v2.json", (t) => parseInvestorgain(t, now, T));
run("investorgain (HTML page)", "investorgain-page.html", (t) => parseInvestorgain(t, now, T));
run("ipowatch", "ipowatch-gmp.html", (t) => parseIpowatch(t, now, T));
for (const f of ["chittorgarh-dashboard.html", "chittorgarh-list82.html"]) {
  const t = read(f);
  if (t !== null) { const l = parseChittorgarhList(t); line(`\n== ${f}: ${l.length} IPO links${l[0] ? ` (e.g. ${l[0].name} -> ${l[0].url})` : ""}`); if (!l.length) problems++; }
}
const files = readdirSync(dir);
const want = ["openDate", "closeDate", "priceBandHigh", "lotSize", "registrarName", "logoUrl", "leadManagers", "lots", "reservation", "financials", "kpis", "about", "objectsOfIssue", "promoters", "rhpUrl", "website", "anchor", "symbol"];
const details = files.filter((f) => /^chittorgarh-detail.*\.html$/.test(f)).sort();
const detailRecs: SourceRecord[] = [];
for (const f of details) {
  const t = read(f)!;
  const fields = parseChittorgarhDetail(t, "https://www.chittorgarh.com/", now);
  const missing = want.filter((k) => !((fields as Record<string, unknown>)[k] != null && !(Array.isArray((fields as Record<string, unknown>)[k]) && !((fields as Record<string, unknown>)[k] as unknown[]).length)));
  line(`\n== ${f}: ${Object.keys(fields).length} fields; not found: ${missing.join(", ") || "none"}`);
  if (Object.keys(fields).length < 5) problems++;
  detailRecs.push({ source: "chittorgarh", name: f, fetchedAt: T, fields });
}
if (detailRecs.length) report("chittorgarh detail pages (aggregate null ratios; DRHP-stage pages legitimately lack band/dates/lots)", detailRecs);
for (const f of files.filter((x) => /^chittorgarh-sub.*\.html$/.test(x)).sort()) {
  const sub = parseChittorgarhSubscription(read(f)!, now);
  line(`\n== ${f}: ${sub ? `total=${sub.total} categories=${sub.categories?.map((c) => `${c.category}:${c.times}${c.applications != null ? "/apps" + c.applications : ""}`).join(" ")} byDay=${sub.byDay?.length ?? 0} updatedAt=${sub.updatedAt}` : "NOT PARSED"}`);
  if (!sub) problems++;
}
// ---- history sources
const pastText = read("nse-past-issues-equities.json");
if (pastText) {
  const past = parsePastIssues(jsonOf(pastText));
  const byYear: Record<string, number> = {};
  for (const h of past) byYear[h.openDate!.slice(0, 4)] = (byYear[h.openDate!.slice(0, 4)] ?? 0) + 1;
  line(`\n== NSE past-issues: ${past.length} equity+SME issues; per year ${JSON.stringify(byYear)}`);
  const n = (k: keyof (typeof past)[number]) => `${k}: ${past.filter((h) => h[k] !== null).length}/${past.length}`;
  line(`   filled: ${(["symbol", "openDate", "closeDate", "listingDate", "issuePrice"] as const).map(n).join("  ")}`);
  if (!past.length) problems++;
}
for (const [f, type] of [["ch-rep236-cur-main.json", "MAINBOARD"], ["ch-rep236-cur-sme.json", "SME"]] as const) {
  const t = read(f);
  if (!t) continue;
  const rows = parseChPerformance(jsonOf(t));
  const hist2 = applyChPerformance([], rows, type, now.getUTCFullYear(), T.slice(0, 10));
  const n = (k: keyof (typeof hist2)[number]) => `${k}: ${hist2.filter((h) => h[k] !== null).length}/${hist2.length}`;
  line(`\n== chittorgarh report 236 (${type}, current year): ${rows.length} rows -> ${hist2.length} listed; filled ${(["symbol", "listingDate", "issuePrice", "issueSizeCr", "listingClose", "currentPrice", "currentGainPercent"] as const).map(n).join("  ")}`);
  if (!rows.length) problems++;
}
for (const f of files.filter((x) => /^nse-bhavcopy.*\.csv$/.test(x))) {
  const m = parseBhavcopy(read(f)!);
  line(`\n== ${f}: ${m.size} symbols with EQ/SM/BE rows; sample ${[...m.values()].slice(0, 2).map((r) => `${r.symbol}/${r.series} o=${r.open} c=${r.close}`).join(", ")}`);
  if (!m.size) problems++;
}
for (const f of files.filter((x) => /^yahoo-chart.*\.json$/.test(x))) {
  const j = jsonOf(read(f)!) as { chart?: { result?: { timestamp?: number[]; meta?: { symbol?: string } }[] | null } } | null;
  const r = j?.chart?.result?.[0];
  line(`== ${f}: ${r ? `${r.meta?.symbol} ${r.timestamp?.length} sessions` : "no chart result"}`);
}
line(`\n${problems ? `${problems} problem(s) found` : "all present captures parsed"}`);
// Always exit 0: this is a diagnostic report; the workflow publishes it either way.
