import { BROWSER_UA } from "../config";
import type { Exchange, SourceRecord, SourceResult } from "../types";
import { getText, type SourceCtx } from "../util/http";
import { parseTables, tableToRecords } from "../util/html";
import { parseDate, parseDateRange } from "../util/dates";
import { parsePriceBand } from "../util/num";
import { cleanDisplayName } from "../util/names";

// BSE "Public Issues" listing pages (HTML table). id=1 -> equity IPO/FPO, Type=p -> present/current + upcoming.
// The JSON API behind the SPA could not be verified from this environment, so we parse the server-rendered table.
export const BSE_URLS = [
  "https://www.bseindia.com/markets/PublicIssues/IPOIssues_new.aspx?id=1&Type=p",
];

const col = (rec: Record<string, { text: string }>, ...needles: RegExp[]): string | null => {
  for (const re of needles) for (const [k, v] of Object.entries(rec)) if (re.test(k) && v.text) return v.text;
  return null;
};

/** Parse the BSE issue table: Security Name | Exchange Platform | Start Date | End Date | Offer Price | Face Value | Type of Issue | Issue Status */
export function parseBseIssues(html: string, now: Date, fetchedAt: string): SourceRecord[] {
  const out: SourceRecord[] = [];
  for (const rows of parseTables(html)) {
    const { headers, records } = tableToRecords(rows);
    if (!headers.some((h) => /security name|issue name|company/.test(h))) continue;
    for (const rec of records) {
      const raw = col(rec, /security name|issue name|company/);
      if (!raw) continue;
      const { name } = cleanDisplayName(raw);
      const platform = (col(rec, /exchange platform|platform|exchange/) ?? "").toUpperCase();
      const type = col(rec, /type of issue|issue type|category/) ?? "";
      const isSme = /sme/i.test(platform) || /sme/i.test(type) || /\bsme\b/i.test(raw);
      let openDate = parseDate(col(rec, /start date|open/), now);
      let closeDate = parseDate(col(rec, /end date|close/), now);
      if (!openDate && !closeDate) [openDate, closeDate] = parseDateRange(col(rec, /issue period|date/), now);
      const band = parsePriceBand(col(rec, /offer price|price band|issue price/));
      const exchanges: Exchange[] = isSme ? ["BSE_SME"] : ["BSE"];
      out.push({
        source: "bse", name, fetchedAt,
        fields: {
          type: isSme ? "SME" : "MAINBOARD", exchanges, openDate, closeDate,
          priceBandLow: band.low, priceBandHigh: band.high,
        },
      });
    }
  }
  return out;
}

export async function runBse(ctx: SourceCtx): Promise<SourceResult> {
  const fetchedAt = ctx.now.toISOString();
  const warnings: string[] = [];
  const records: SourceRecord[] = [];
  for (const url of BSE_URLS) {
    try {
      const html = await getText(ctx.fetch, url, {
        headers: { "User-Agent": BROWSER_UA, Accept: "text/html,*/*", Referer: "https://www.bseindia.com/" },
      });
      records.push(...parseBseIssues(html, ctx.now, fetchedAt));
    } catch (e) { warnings.push((e as Error).message); }
  }
  if (!records.length && warnings.length) throw new Error(warnings.join("; "));
  return { records, warnings };
}
