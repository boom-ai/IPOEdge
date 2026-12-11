// Runs every parser against real captures (default ../capture-out, override with CAPTURE_DIR) and prints row counts and
// null-field ratios, so layout drift / wrong guesses are obvious. Usage: npm run verify-captures
import { existsSync, readFileSync } from "node:fs";
import { join, resolve } from "node:path";
import { parseNseBidDetails, parseNseDetail, parseNseIssueList } from "../src/sources/nse";
import { parseBseIssues } from "../src/sources/bse";
import { parseInvestorgain } from "../src/sources/investorgain";
import { parseIpowatch } from "../src/sources/ipowatch";
import { parseChittorgarhDetail, parseChittorgarhList } from "../src/sources/chittorgarh";
import { parseListingOpen, parseQuote } from "../src/sources/nsequote";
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
if (quote) line(`\n== NSE quote: ${JSON.stringify(parseQuote(jsonOf(quote)))}`);
const hist = read("nse-historical.json");
if (hist) line(`\n== NSE historical earliest session: ${JSON.stringify(parseListingOpen(jsonOf(hist)))}`);
run("BSE issues", "bse-issues.html", (t) => parseBseIssues(t, now, T));
run("investorgain (JSON api)", "investorgain-api.json", (t) => parseInvestorgain(t, now, T));
run("investorgain (HTML page)", "investorgain-page.html", (t) => parseInvestorgain(t, now, T));
run("ipowatch", "ipowatch-gmp.html", (t) => parseIpowatch(t, now, T));
for (const f of ["chittorgarh-dashboard.html", "chittorgarh-list82.html"]) {
  const t = read(f);
  if (t !== null) { const l = parseChittorgarhList(t); line(`\n== ${f}: ${l.length} IPO links${l[0] ? ` (e.g. ${l[0].name} -> ${l[0].url})` : ""}`); if (!l.length) problems++; }
}
for (const n of [1, 2, 3]) {
  const t = read(`chittorgarh-detail${n}.html`);
  if (t === null) continue;
  const f = parseChittorgarhDetail(t, "https://www.chittorgarh.com/", now);
  const want = ["openDate", "closeDate", "priceBandHigh", "lotSize", "registrarName", "logoUrl", "leadManagers", "lots", "reservation", "financials", "kpis", "about", "objectsOfIssue", "promoters", "rhpUrl", "website"];
  const missing = want.filter((k) => !(k in f));
  line(`\n== chittorgarh detail ${n}: ${Object.keys(f).length} fields; MISSING: ${missing.join(", ") || "none"}`);
  if (Object.keys(f).length < 5) problems++;
}
line(`\n${problems ? `${problems} problem(s) found` : "all present captures parsed"}`);
// Always exit 0: this is a diagnostic report; the workflow publishes it either way.
