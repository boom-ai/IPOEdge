import { BROWSER_UA } from "../config";
import type { Exchange, Fields, SourceRecord, SourceResult } from "../types";
import { getText, type SourceCtx } from "../util/http";
import { parseTables, tableToRecords, stripTags } from "../util/html";
import { parseDate, parseIstDateTime } from "../util/dates";
import { parseCrore, parseNumber } from "../util/num";
import { cleanDisplayName } from "../util/names";
import { bandHighOnly, parseGmp } from "./gmpCommon";

export const INVESTORGAIN_PAGE = "https://www.investorgain.com/report/live-ipo-gmp/331/";
/** The JSON the page itself loads (same row shape as the data embedded in the page). {fy} like 2026-27. */
export const INVESTORGAIN_API = "https://webnodejs.investorgain.com/cloud/v2/report/data-read/331/1/{month}/{year}/{fy}/0/all?search=&v=1";

type Obj = Record<string, unknown>;

// ---------------------------------------------------------------------------
// Row mapping. Real row keys (observed): Name (html), GMP (html), Sub ("1.43x"), Price (₹), IPO Size ("₹1329.57 Cr"), Lot,
// Open/Close/Listing (html with "<br>GMP: x" history), Updated-On (html), ~ipo_name, ~ipo_category1 (IPO|SME), ~ipo_status1
// (U upcoming, O open, CT closing today, C closed, LP/LN listed with +/- gain), ~Srt_Open, ~Srt_Close, ~Srt_BoA_Dt,
// ~Str_Listing (ISO dates), ~gmp_percent_calc, ~P/E, ~id.
// ---------------------------------------------------------------------------
const cell = (o: Obj, k: string): string => (typeof o[k] === "string" ? (o[k] as string) : typeof o[k] === "number" ? String(o[k]) : "");
const text = (html: string): string => stripTags(html);

/** "<b>39</b>" inside the GMP cell is the rupee GMP; "<b>--</b>" means no GMP quoted. */
export function igGmp(gmpHtml: string): number | null {
  const m = gmpHtml.match(/<b>\s*([^<]*?)\s*<\/b>/i);
  return m ? parseGmp(m[1]) : null;
}
/** GMP quoted on a milestone date inside Open/Close/Listing cells: "11-Dec<br><small><b>GMP: 39</b></small>". */
export function igCellGmp(html: string): number | null {
  const m = html.match(/GMP:\s*([-\d.,]+)/i);
  return m ? parseNumber(m[1]) : null;
}
/** "L@700.00 (9.03%)" / "L@173.90 (-0.63%)" badge on listed issues -> listing price. */
export function igListingPrice(nameHtml: string): number | null {
  const m = text(nameHtml).match(/L\s*@\s*([\d,.]+)/);
  return m ? parseNumber(m[1]) : null;
}

export function mapInvestorgainRow(o: Obj, now: Date, fetchedAt: string): SourceRecord | null {
  const nameHtml = cell(o, "Name");
  const rawName = cell(o, "~ipo_name") || (nameHtml.match(/<a\b[^>]*>([\s\S]*?)<\/a>/i)?.[1] ?? "");
  const { name, sme: smeFromName, exchange } = cleanDisplayName(text(rawName));
  if (!name || /\b(invit|reit)\b/i.test(name)) return null;   // trusts are not IPOs in the contract sense
  const badge = text(nameHtml.match(/<span class="badge[^>]*bg-secondary[^>]*>([\s\S]*?)<\/span>/i)?.[1] ?? "").toUpperCase();
  const category = cell(o, "~ipo_category1").toUpperCase() || cell(o, "~IPO_Category").toUpperCase();
  const sme = category === "SME" || /SME/.test(badge) || smeFromName;
  const ex: Exchange | null = /BSE\s*SME/.test(badge) ? "BSE_SME" : /NSE\s*SME|EMERGE/.test(badge) ? "NSE_EMERGE" : exchange;
  const band = bandHighOnly(cell(o, "Price (₹)"));
  const gmp = igGmp(cell(o, "GMP"));
  const lot = cell(o, "Lot");
  const status = cell(o, "~ipo_status1");
  const subTimes = /^\s*[\d.]+x/i.test(cell(o, "Sub")) ? parseNumber(cell(o, "Sub")) : null;
  const iso = (k: string, fallback: string): string | null => parseDate(cell(o, k), now) ?? parseDate(text(cell(o, fallback)).split(/\s/)[0], now);
  const fields: Fields = {
    type: sme ? "SME" : category === "IPO" ? "MAINBOARD" : null,
    exchanges: ex ? [ex] : null,
    openDate: iso("~Srt_Open", "Open"), closeDate: iso("~Srt_Close", "Close"),
    allotmentDate: iso("~Srt_BoA_Dt", "BoA Dt"), listingDate: iso("~Str_Listing", "Listing"),
    priceBandLow: band.low, priceBandHigh: band.high,
    lotSize: /^\s*\d/.test(lot) ? parseNumber(lot) : null,
    issueSizeCr: parseCrore(text(cell(o, "IPO Size"))),
    gmp,
    gmpUpdatedAt: gmp !== null ? parseIstDateTime(text(cell(o, "Updated-On")), now) : null,
  };
  if (/^L[PN]/.test(status) || /L\s*@/.test(text(nameHtml))) {
    const lp = igListingPrice(nameHtml);
    if (lp !== null) fields.listingPrice = lp;
    const g = igCellGmp(cell(o, "Listing"));
    if (g !== null) fields.gmpAtListing = g;
  }
  if (subTimes !== null) fields.subscription = { total: subTimes, updatedAt: parseIstDateTime(text(cell(o, "Updated-On")), now) ?? fetchedAt, source: "AGGREGATOR" };
  const idMatch = (cell(o, "~urlrewrite_folder_name") || nameHtml.match(/href="([^"]+)"/)?.[1] || "").match(/\/(\d+)\/?$/);
  return { source: "investorgain", name, fetchedAt, fields, ref: idMatch ? { igId: idMatch[1], status } : { status } };
}

/** Rows from the JSON the report page loads: { msg, reportTableData: [...] }. */
export function parseInvestorgainJson(json: unknown, now: Date, fetchedAt: string): SourceRecord[] {
  const rows = (json as { reportTableData?: unknown })?.reportTableData;
  if (!Array.isArray(rows)) return [];
  const out: SourceRecord[] = [];
  for (const o of rows) {
    if (typeof o !== "object" || !o) continue;
    const rec = mapInvestorgainRow(o as Obj, now, fetchedAt);
    if (rec) out.push(rec);
  }
  return out;
}

/**
 * The page is a Next.js app that embeds the same JSON as `self.__next_f.push([1,"..."])` string chunks. Join the chunks,
 * locate `"reportTableData":[` and decode the array.
 */
export function extractInvestorgainEmbedded(html: string): unknown | null {
  let joined = "";
  for (const m of html.matchAll(/self\.__next_f\.push\(\[1,("(?:[^"\\]|\\.)*")\]\)/g)) {
    try { joined += JSON.parse(m[1]) as string; } catch { /* skip chunk */ }
  }
  const at = joined.indexOf('"reportTableData":[');
  if (at < 0) return null;
  // find the matching closing bracket of the array (strings may contain brackets)
  const start = at + '"reportTableData":'.length;
  let depth = 0, inStr = false, esc = false;
  for (let i = start; i < joined.length; i++) {
    const c = joined[i];
    if (inStr) { if (esc) esc = false; else if (c === "\\") esc = true; else if (c === '"') inStr = false; continue; }
    if (c === '"') inStr = true;
    else if (c === "[") depth++;
    else if (c === "]" && --depth === 0) {
      try { return { reportTableData: JSON.parse(joined.slice(start, i + 1)) }; } catch { return null; }
    }
  }
  return null;
}

/** Fallback: the rendered <table id="reportTable">. Headers are "Name ▲ ▼", "GMP", "Price (₹)", ... */
export function parseInvestorgainHtmlTable(html: string, now: Date, fetchedAt: string): SourceRecord[] {
  const out: SourceRecord[] = [];
  for (const rows of parseTables(html)) {
    const { headers, records } = tableToRecords(rows);
    const norm = (h: string) => h.replace(/[▲▼]/g, "").trim();
    if (!headers.some((h) => norm(h) === "name") || !headers.some((h) => norm(h) === "gmp")) continue;
    for (const r of records) {
      const o: Obj = {};
      for (const [k, v] of Object.entries(r)) o[({ name: "Name", gmp: "GMP", sub: "Sub", "price (₹)": "Price (₹)", "ipo size": "IPO Size", lot: "Lot", open: "Open", close: "Close", "boa dt": "BoA Dt", listing: "Listing", "updated-on": "Updated-On" } as Record<string, string>)[norm(k)] ?? norm(k)] = v.html;
      const rec = mapInvestorgainRow(o, now, fetchedAt);
      if (rec) out.push(rec);
    }
  }
  return out;
}

export function parseInvestorgain(text: string, now: Date, fetchedAt: string): SourceRecord[] {
  const t = text.trim();
  if (t.startsWith("{") || t.startsWith("[")) {
    try { return parseInvestorgainJson(JSON.parse(t), now, fetchedAt); } catch { /* fall through */ }
  }
  const embedded = extractInvestorgainEmbedded(text);
  if (embedded) { const r = parseInvestorgainJson(embedded, now, fetchedAt); if (r.length) return r; }
  return parseInvestorgainHtmlTable(text, now, fetchedAt);
}
/** back-compat alias used by tests / verify script */
export const parseInvestorgainHtml = parseInvestorgain;

export function investorgainApiUrl(now: Date): string {
  const ist = new Date(now.getTime() + 330 * 60_000);
  const y = ist.getUTCFullYear(), m = ist.getUTCMonth() + 1;
  const fyStart = m >= 4 ? y : y - 1;
  return INVESTORGAIN_API.replace("{month}", String(m)).replace("{year}", String(y)).replace("{fy}", `${fyStart}-${String((fyStart + 1) % 100).padStart(2, "0")}`);
}

export async function runInvestorgain(ctx: SourceCtx): Promise<SourceResult> {
  const fetchedAt = ctx.now.toISOString();
  const headers = { "User-Agent": BROWSER_UA, Accept: "application/json,text/html,*/*", Referer: INVESTORGAIN_PAGE };
  const warnings: string[] = [];
  // The report page embeds the table; the JSON API is a fallback (it is one extra call only when the page fails).
  for (const url of [INVESTORGAIN_PAGE, investorgainApiUrl(ctx.now)]) {
    try {
      const records = parseInvestorgain(await getText(ctx.fetch, url, { headers }), ctx.now, fetchedAt);
      if (records.length) return { records, warnings };
      warnings.push(`no rows parsed from ${url}`);
    } catch (e) { warnings.push((e as Error).message); }
  }
  throw new Error(warnings.join("; "));
}
