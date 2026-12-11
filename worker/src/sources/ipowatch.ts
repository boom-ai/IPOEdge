import { BROWSER_UA } from "../config";
import type { Exchange, SourceRecord, SourceResult } from "../types";
import { getText, type SourceCtx } from "../util/http";
import { parseTables, tableToRecords } from "../util/html";
import { parseDateRange, parseIstDateTime } from "../util/dates";
import { cleanDisplayName } from "../util/names";
import { bandHighOnly, cellText, parseGmp } from "./gmpCommon";

export const IPOWATCH_URL = "https://ipowatch.in/ipo-grey-market-premium-latest-ipo-gmp/";

/** Headers (real, observed): IPO NAME | IPO GMP | TREND | PRICE BAND | Unlisted Price | DATE | TYPE | STATUS | LAST UPDATED */
export function parseIpowatch(html: string, now: Date, fetchedAt: string): SourceRecord[] {
  const out: SourceRecord[] = [];
  for (const rows of parseTables(html)) {
    const { headers, records } = tableToRecords(rows);
    if (!headers.some((h) => /ipo name/.test(h)) || !headers.some((h) => /gmp/.test(h))) continue;
    for (const r of records) {
      const raw = cellText(r, /ipo name/);
      if (!raw) continue;
      const { name, sme, exchange } = cleanDisplayName(raw);
      const typeCell = (cellText(r, /^type/) ?? "").toUpperCase();
      const isSme = sme || /SME/.test(typeCell);
      const ex: Exchange | null = /BSE\s*SME/.test(typeCell) ? "BSE_SME" : /NSE\s*SME/.test(typeCell) ? "NSE_EMERGE" : exchange;
      const gmp = parseGmp(cellText(r, /ipo gmp|^gmp/));
      const band = bandHighOnly(cellText(r, /price band/));
      const [openDate, closeDate] = parseDateRange(cellText(r, /^date/), now);
      out.push({
        source: "ipowatch", name, fetchedAt,
        fields: {
          type: isSme ? "SME" : typeCell.includes("MAINBOARD") ? "MAINBOARD" : null,
          exchanges: ex ? [ex] : null,
          openDate, closeDate,
          priceBandLow: band.low, priceBandHigh: band.high,
          gmp,
          gmpUpdatedAt: gmp !== null ? parseIstDateTime(cellText(r, /last updated/), now) : null,
        },
      });
    }
  }
  return out;
}

export async function runIpowatch(ctx: SourceCtx): Promise<SourceResult> {
  const html = await getText(ctx.fetch, IPOWATCH_URL, { headers: { "User-Agent": BROWSER_UA, Accept: "text/html,*/*" } });
  const records = parseIpowatch(html, ctx.now, ctx.now.toISOString());
  if (!records.length) throw new Error("ipowatch: no GMP rows parsed (layout changed?)");
  return { records, warnings: [] };
}
