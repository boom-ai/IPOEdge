import type { SourceRecord, SourceResult } from "../types";
import type { SourceCtx } from "../util/http";
import { MAX_BHAV_LISTING_DAYS } from "../config";
import { addDays, istDate } from "../util/dates";
import { namesMatch } from "../util/names";
import { fetchBhavcopy } from "./bhav";

/**
 * Listed-price source ("nsequote" keeps its name for stored-data compatibility). NSE's quote-equity API is 403 and
 * /api/historical/cm/equity answers a "not accessible in your region" page from datacenters, so prices come from the
 * public NSE bhavcopy archive: listing-day open/close from the file of the listing date, last price from the most
 * recent trading day's file.
 */
export async function runNseQuote(ctx: SourceCtx): Promise<SourceResult> {
  const fetchedAt = ctx.now.toISOString();
  const today = istDate(ctx.now);
  const listingOf = (r: SourceRecord): string | null =>
    r.fields.listingDate ?? ctx.known.find((k) => k.fields.listingDate && namesMatch(k.name, r.name))?.fields.listingDate ?? null;
  const cands = ctx.known.filter((r) => {
    const ld = listingOf(r);
    return r.source === "nse" && r.ref?.symbol && ld && ld <= today && ld >= addDays(today, -60);
  });
  for (const p of ctx.previous) if (p.ref?.symbol && !cands.some((c) => c.ref?.symbol === p.ref!.symbol)) cands.push({ ...p });
  if (!cands.length) return { records: [], warnings: [] };
  const symbols = new Set(cands.map((c) => c.ref!.symbol.toUpperCase()));
  const warnings: string[] = [];

  // 1) latest trading day (walk back over weekends/holidays)
  let latest: Awaited<ReturnType<typeof fetchBhavcopy>> = null;
  let latestDate = "";
  for (let back = 0; back < 4 && !latest; back++) {
    const d = addDays(today, -back);
    try { latest = await fetchBhavcopy(ctx.fetch, d, symbols); latestDate = d; } catch (e) { warnings.push((e as Error).message); break; }
  }
  // 2) listing days still missing an open price
  const need = new Map<string, string[]>();
  for (const c of cands) {
    const sym = c.ref!.symbol.toUpperCase();
    const prev = ctx.previous.find((p) => p.ref?.symbol === c.ref!.symbol);
    const ld = listingOf(c);
    if (ld && prev?.fields.listingPrice == null) need.set(ld, [...(need.get(ld) ?? []), sym]);
  }
  const listing = new Map<string, NonNullable<Awaited<ReturnType<typeof fetchBhavcopy>>>>();
  for (const date of [...need.keys()].sort().reverse().slice(0, MAX_BHAV_LISTING_DAYS)) {
    try { const m = await fetchBhavcopy(ctx.fetch, date, new Set(need.get(date))); if (m) listing.set(date, m); }
    catch (e) { warnings.push((e as Error).message); }
  }

  const records: SourceRecord[] = [];
  for (const c of cands) {
    const symbol = c.ref!.symbol, sym = symbol.toUpperCase();
    const prev = ctx.previous.find((p) => p.ref?.symbol === symbol);
    const ld = listingOf(c);
    const lrow = ld ? listing.get(ld)?.get(sym) : undefined;
    const last = latest?.get(sym);
    const listingPrice = lrow?.open ?? prev?.fields.listingPrice ?? null;
    const listingClose = lrow?.close ?? prev?.fields.listingClose ?? null;
    const currentPrice = last ? (last.close ?? last.last) : prev?.fields.currentPrice ?? null;
    if (listingPrice === null && currentPrice === null) continue;
    records.push({
      source: "nsequote", name: c.name, fetchedAt,
      fields: { currentPrice, listingPrice, listingClose, listingDate: ld ?? undefined },
      ref: { symbol, series: c.ref!.series ?? "EQ", priceDate: last ? latestDate : prev?.ref?.priceDate ?? "" },
    });
  }
  return { records, warnings };
}
