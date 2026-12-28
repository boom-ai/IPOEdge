import { BROWSER_UA } from "../config";
import type { Exchange, SourceRecord, SourceResult } from "../types";
import { getJson, getText, type SourceCtx } from "../util/http";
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

/**
 * BSE's own Angular app reads https://api.bseindia.com/BseIndiaAPI/api/GetPublicIssue_par_updated/w?flag=1 (path mined from the
 * site bundle). It is refused from some cloud IPs and answers from others. Shape observed 2026-12-28: { Table: [{ Scrip_Name, Start_Dt,
 * End_Dt, Price_Band "100.00 - 106.00", IR_flag, eXCHANGE_PLATFORM }] }.
 */
export const BSE_API = "https://api.bseindia.com/BseIndiaAPI/api/GetPublicIssue_par_updated/w?flag=1";

const keyed = (o: Record<string, unknown>, re: RegExp): unknown => {
  for (const [k, v] of Object.entries(o)) if (re.test(k) && v !== null && v !== "" && v !== undefined) return v;
  return null;
};
export function parseBseJson(json: unknown, now: Date, fetchedAt: string): SourceRecord[] {
  const root = json as Record<string, unknown> | unknown[] | null;
  const rows: Record<string, unknown>[] = Array.isArray(root) ? (root as Record<string, unknown>[])
    : (Object.values(root ?? {}).find((v) => Array.isArray(v) && v.length && typeof v[0] === "object") as Record<string, unknown>[] | undefined) ?? [];
  const out: SourceRecord[] = [];
  for (const r of rows) {
    // The feed mixes in rights issues, buybacks, takeovers and debt: IR_flag tells them apart.
    if (typeof r.IR_flag === "string" && r.IR_flag !== "IPO") continue;
    const raw = keyed(r, /^(security_?name|scrip_?name|issue_?name|company|name)/i);
    if (typeof raw !== "string") continue;
    const { name } = cleanDisplayName(raw);
    const plat = String(keyed(r, /platform|exchange/i) ?? "") + " " + String(keyed(r, /type|category/i) ?? "") + " " + raw;
    const isSme = /sme/i.test(plat);
    const band = parsePriceBand(String(keyed(r, /price|band/i) ?? ""));
    out.push({
      source: "bse", name, fetchedAt,
      fields: {
        type: isSme ? "SME" : "MAINBOARD", exchanges: [isSme ? "BSE_SME" : "BSE"],
        openDate: parseDate(keyed(r, /start|open/i), now), closeDate: parseDate(keyed(r, /end|close/i), now),
        priceBandLow: band.low, priceBandHigh: band.high,
      },
    });
  }
  return out;
}

export async function runBse(ctx: SourceCtx): Promise<SourceResult> {
  const fetchedAt = ctx.now.toISOString();
  const warnings: string[] = [];
  const records: SourceRecord[] = [];
  const headers = { "User-Agent": BROWSER_UA, Accept: "application/json, text/plain, */*", Origin: "https://www.bseindia.com", Referer: "https://www.bseindia.com/" };
  try { records.push(...parseBseJson(await getJson(ctx.fetch, BSE_API, { headers }), ctx.now, fetchedAt)); }
  catch (e) { warnings.push((e as Error).message); }
  if (!records.length) {
    // legacy server-rendered table (kept in case BSE serves it again)
    for (const url of BSE_URLS) {
      try { records.push(...parseBseIssues(await getText(ctx.fetch, url, { headers: { ...headers, Accept: "text/html,*/*" } }), ctx.now, fetchedAt)); }
      catch (e) { warnings.push((e as Error).message); }
    }
  }
  if (!records.length && warnings.length) throw new Error(warnings.join("; "));
  return { records, warnings };
}
