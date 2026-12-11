import { BROWSER_UA } from "../config";
import type { Exchange, Fields, SourceRecord, SourceResult } from "../types";
import { getText, type SourceCtx } from "../util/http";
import { parseTables, tableToRecords, stripTags } from "../util/html";
import { parseDate, parseIstDateTime } from "../util/dates";
import { parseCrore, parseNumber } from "../util/num";
import { cleanDisplayName } from "../util/names";
import { bandHighOnly, parseGmp } from "./gmpCommon";

export const INVESTORGAIN_PAGE = "https://www.investorgain.com/report/live-ipo-gmp/331/";
// The page hydrates its table from this JSON endpoint (reportTableData). Unverified from this shell; the parser
// accepts either this JSON or the server-rendered table, and the page URL is the fallback.
export const INVESTORGAIN_API = "https://webnodejs.investorgain.com/cloud/report/data-read/331/1/{month}/{year}/{fy}/0/all";

type Obj = Record<string, unknown>;

function rowToRecord(rec: Record<string, string>, nameHtml: string | null, now: Date, fetchedAt: string): SourceRecord | null {
  let raw = rec["ipo"] ?? rec["name"] ?? rec["ipo name"];
  // The name cell also carries status badges / icons: prefer the anchor text when there is one.
  const anchor = nameHtml?.match(/<a\b[^>]*>([\s\S]*?)<\/a>/i);
  if (anchor) raw = stripTags(anchor[1]);
  if (!raw) return null;
  const { name, sme, exchange } = cleanDisplayName(raw);
  if (!name) return null;
  const band = bandHighOnly(rec["price"] ?? rec["price (₹)"] ?? rec["price band"]);
  const gmp = parseGmp(rec["gmp(₹)"] ?? rec["gmp"] ?? rec["gmp (₹)"] ?? null);
  const lotRaw = rec["lot"];
  const fields: Fields = {
    type: sme ? "SME" : null,
    exchanges: exchange ? [exchange as Exchange] : null,
    openDate: parseDate(rec["open"], now), closeDate: parseDate(rec["close"], now),
    allotmentDate: parseDate(rec["boa dt"] ?? rec["boa"], now),
    listingDate: parseDate(rec["listing"], now),
    priceBandLow: band.low, priceBandHigh: band.high,
    lotSize: lotRaw && /^\D*\d/.test(lotRaw) ? parseNumber(lotRaw) : null,
    issueSizeCr: parseCrore(rec["ipo size"] ?? null),
    gmp,
    gmpUpdatedAt: gmp !== null ? parseIstDateTime(rec["gmp updated"], now) : null,
  };
  return { source: "investorgain", name, fetchedAt, fields };
}

/** Parse the HTML table variant of the report page. Headers (real, observed): IPO, Price, GMP(₹), Est Listing, Fire Rating, IPO Size, Lot, Open, Close, BoA Dt, Listing, GMP Updated */
export function parseInvestorgainHtml(html: string, now: Date, fetchedAt: string): SourceRecord[] {
  const out: SourceRecord[] = [];
  for (const rows of parseTables(html)) {
    const { headers, records } = tableToRecords(rows);
    if (!headers.includes("ipo") && !headers.some((h) => h.startsWith("gmp"))) continue;
    for (const r of records) {
      const flat: Record<string, string> = {};
      for (const [k, v] of Object.entries(r)) flat[k] = v.text;
      const rec = rowToRecord(flat, r["ipo"]?.html ?? null, now, fetchedAt);
      if (rec) out.push(rec);
    }
  }
  return out;
}

/** Parse the JSON variant: { reportTableData: [ { "Name": "<a..>", "Price": "...", "GMP": ... } ] } */
export function parseInvestorgainJson(json: unknown, now: Date, fetchedAt: string): SourceRecord[] {
  const rows = (json as { reportTableData?: unknown })?.reportTableData;
  if (!Array.isArray(rows)) return [];
  const out: SourceRecord[] = [];
  for (const o of rows as Obj[]) {
    if (typeof o !== "object" || !o) continue;
    const flat: Record<string, string> = {};
    for (const [k, v] of Object.entries(o)) {
      if (k.startsWith("~")) continue;
      flat[k.toLowerCase().replace(/\s+/g, " ")] = stripTags(String(v ?? ""));
    }
    // aliases of the observed header names
    flat["ipo"] ??= flat["name"] ?? flat["ipo name"];
    flat["price"] ??= flat["price (₹)"];
    flat["gmp(₹)"] ??= flat["gmp"];
    const rec = rowToRecord(flat, null, now, fetchedAt);
    if (rec) out.push(rec);
  }
  return out;
}

export function parseInvestorgain(text: string, now: Date, fetchedAt: string): SourceRecord[] {
  const t = text.trim();
  if (t.startsWith("{") || t.startsWith("[")) {
    try { return parseInvestorgainJson(JSON.parse(t), now, fetchedAt); } catch { /* fall through */ }
  }
  return parseInvestorgainHtml(text, now, fetchedAt);
}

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
  for (const url of [investorgainApiUrl(ctx.now), INVESTORGAIN_PAGE]) {
    try {
      const records = parseInvestorgain(await getText(ctx.fetch, url, { headers }), ctx.now, fetchedAt);
      if (records.length) return { records, warnings };
      warnings.push(`no rows parsed from ${url}`);
    } catch (e) { warnings.push((e as Error).message); }
  }
  throw new Error(warnings.join("; "));
}

