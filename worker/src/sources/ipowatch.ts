import { BROWSER_UA } from "../config";
import type { Exchange, SourceRecord, SourceResult } from "../types";
import { getText, type SourceCtx } from "../util/http";
import { parseTables, tableToRecords } from "../util/html";
import { parseDate, parseDateRange, parseIstDateTime } from "../util/dates";
import { cleanDisplayName } from "../util/names";
import { parseNumber } from "../util/num";
import { bandHighOnly, cellText, parseGmp } from "./gmpCommon";

export const IPOWATCH_URL = "https://ipowatch.in/ipo-grey-market-premium-latest-ipo-gmp/";

/**
 * Two tables on the page.
 *  1) GMP table. Headers (real): IPO NAME | IPO GMP | TREND | PRICE BAND | Unlisted Price | DATE | TYPE | STATUS | LAST UPDATED
 *     PRICE BAND is a single price (the upper band): "₹127". TYPE is "Mainboard" | "BSE SME" | "NSE Emerge".
 *     Upcoming issues with no market yet show "₹0" for both GMP and price: that is "unknown", not zero.
 *  2) Listed table. Headers (real): Company | List Date | Issue Price | List Price | List Gain | Returns
 */
export function parseIpowatch(html: string, now: Date, fetchedAt: string): SourceRecord[] {
  const out: SourceRecord[] = [];
  for (const rows of parseTables(html)) {
    const { headers, records } = tableToRecords(rows);
    // (the GMP column disappeared in Dec 2026; the table still lists upcoming issues)
    if (headers.some((h) => /ipo name/.test(h)) && headers.some((h) => /price band/.test(h))) {
      for (const r of records) {
        const raw = cellText(r, /ipo name/);
        if (!raw) continue;
        const { name, sme, exchange } = cleanDisplayName(raw);
        const typeCell = (cellText(r, /^type/) ?? "").toUpperCase();
        const status = (cellText(r, /^status/) ?? "").toLowerCase();
        const isSme = sme || /SME|EMERGE/.test(typeCell);
        const ex: Exchange | null = /BSE\s*SME/.test(typeCell) ? "BSE_SME" : /NSE\s*(SME|EMERGE)/.test(typeCell) ? "NSE_EMERGE" : exchange;
        const band = bandHighOnly(cellText(r, /price band/));
        const priceUnknown = band.high === 0;
        const gmpRaw = parseGmp(cellText(r, /ipo gmp|^gmp/));
        // "₹0" on an issue with no price yet (or not yet open) carries no information.
        const gmp = priceUnknown || (status === "upcoming" && gmpRaw === 0) ? null : gmpRaw;
        const [openDate, closeDate] = parseDateRange(cellText(r, /^date/), now);
        out.push({
          source: "ipowatch", name, fetchedAt,
          fields: {
            type: isSme ? "SME" : typeCell.includes("MAINBOARD") ? "MAINBOARD" : null,
            exchanges: ex ? [ex] : null,
            openDate, closeDate,
            priceBandLow: band.low, priceBandHigh: priceUnknown ? null : band.high,
            gmp,
            gmpUpdatedAt: gmp !== null ? parseIstDateTime(cellText(r, /last updated/), now) : null,
          },
        });
      }
    } else if (headers.includes("company") && headers.includes("list date") && headers.some((h) => /list price/.test(h))) {
      for (const r of records) {
        const raw = cellText(r, /^company/);
        if (!raw) continue;
        const { name, sme, exchange } = cleanDisplayName(raw);
        const listingDate = parseDate(cellText(r, /^list date/), now);
        const issue = parseNumber(cellText(r, /^issue price/));
        const listPrice = parseNumber(cellText(r, /^list price/));
        if (!listingDate || listPrice === null) continue;
        out.push({
          source: "ipowatch", name, fetchedAt,
          fields: {
            logoUrl: r.company?.html.match(/<img\b[^>]*\ssrc="(https:\/\/[^"]+)"/i)?.[1] ?? null,
            type: sme ? "SME" : null, exchanges: exchange ? [exchange] : null,
            listingDate, priceBandHigh: issue, listingPrice: listPrice,
          },
          ref: { listed: "1" },
        });
      }
    }
  }
  return out;
}

export async function runIpowatch(ctx: SourceCtx): Promise<SourceResult> {
  const html = await getText(ctx.fetch, IPOWATCH_URL, { headers: { "User-Agent": BROWSER_UA, Accept: "text/html,*/*" } });
  const records = parseIpowatch(html, ctx.now, ctx.now.toISOString());
  if (!records.length) throw new Error("ipowatch: no IPO rows parsed (layout changed?)");
  return { records, warnings: [] };
}
