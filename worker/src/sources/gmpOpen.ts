import { BROWSER_UA } from "../config";
import type { SourceName, SourceRecord, SourceResult } from "../types";
import { getText, type SourceCtx } from "../util/http";
import { parseTables, tableToRecords } from "../util/html";
import { parseIstDateTime } from "../util/dates";
import { cleanDisplayName } from "../util/names";
import { cellText, parseGmp } from "./gmpCommon";

/**
 * Independent sites that publish GMP openly and allow automated reading in robots.txt. InvestorGain and IPO Watch withdrew their
 * GMP figures after SEBI's advisory of 16 Dec 2026; we respect that and do not read leftovers from their pages.
 * These records only ever contribute a GMP: they never create an IPO or supply dates/prices.
 */
export const GMPWALA_URL = "https://gmpwala.in/";
export const IPOMASTER_URL = "https://ipomaster.net/ipo-gmp";

function rows(html: string, source: SourceName, fetchedAt: string, stamp: string | null, zeroIsUnknown: boolean): SourceRecord[] {
  const out: SourceRecord[] = [];
  for (const t of parseTables(html)) {
    const { headers, records } = tableToRecords(t);
    // the "Last GMP / Listed at" table and the explanation tables have no plain "gmp" column next to an "ipo" one
    if (!headers.includes("ipo") || !headers.includes("gmp")) continue;
    for (const r of records) {
      const link = r.ipo?.html.match(/<a\b[^>]*>([\s\S]*?)<\/a>/i)?.[1];
      const { name } = cleanDisplayName((link ?? r.ipo?.text ?? "").replace(/<[^>]+>/g, " ").replace(/&amp;/g, "&").trim());
      const gmp = parseGmp((cellText(r, /^gmp$/) ?? "").replace(/\(.*$/, ""));
      if (!name || gmp === null || (zeroIsUnknown && gmp === 0)) continue;
      out.push({ source, name, fetchedAt, fields: { gmp, gmpUpdatedAt: stamp } });
    }
  }
  return out;
}

/** IPO | Type | Status | Price | GMP "₹45 (+55.56%)" (a dash when nobody quotes one) | ... ; one page-wide "GMP updated 28 Dec, 18:02 IST". */
export function parseGmpwala(html: string, now: Date, fetchedAt: string): SourceRecord[] {
  const m = html.match(/GMP updated\s+(\d{1,2} [A-Za-z]{3}),?\s+(\d{1,2}:\d{2})\s*IST/i);
  return rows(html, "gmpwala", fetchedAt, m ? parseIstDateTime(`${m[1].replace(" ", "-")} ${m[2]}`, now) : null, false);
}

/** IPO | GMP "₹50" | GMP % | ... ; shows ₹0 both for "no premium" and "not quoted", so zero is treated as unknown. No time is given. */
export function parseIpomaster(html: string, _now: Date, fetchedAt: string): SourceRecord[] {
  return rows(html, "ipomaster", fetchedAt, null, true);
}

const run = (url: string, parse: (h: string, now: Date, at: string) => SourceRecord[]) => async (ctx: SourceCtx): Promise<SourceResult> => {
  const html = await getText(ctx.fetch, url, { headers: { "User-Agent": BROWSER_UA, Accept: "text/html,*/*", "Accept-Language": "en-US,en;q=0.9" } });
  const records = parse(html, ctx.now, ctx.now.toISOString());
  if (!records.length) throw new Error(`no GMP rows parsed from ${url} (${html.length} chars, ${(html.match(/<table/gi) ?? []).length} tables, title "${html.match(/<title[^>]*>([^<]*)/i)?.[1] ?? ""}")`);
  return { records, warnings: [] };
};
export const runGmpwala = run(GMPWALA_URL, parseGmpwala);
export const runIpomaster = run(IPOMASTER_URL, parseIpomaster);
