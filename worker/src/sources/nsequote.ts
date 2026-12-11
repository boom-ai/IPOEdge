import type { SourceRecord, SourceResult } from "../types";
import { getJson, type SourceCtx } from "../util/http";
import { MAX_QUOTES } from "../config";
import { addDays, istDate, parseDate } from "../util/dates";
import { parseNumber } from "../util/num";
import { nseSession } from "./nse";
import { namesMatch } from "../util/names";

const BASE = "https://www.nseindia.com";
type Obj = Record<string, unknown>;
const obj = (x: unknown): Obj => (typeof x === "object" && x !== null ? (x as Obj) : {});

/** /api/quote-equity?symbol=X -> last traded price (+ listing date when NSE provides it). */
export function parseQuote(json: unknown): { lastPrice: number | null; listingDate: string | null } {
  const j = obj(json);
  const price = obj(j.priceInfo);
  return {
    lastPrice: parseNumber(price.lastPrice),
    listingDate: parseDate(typeof obj(j.metadata).listingDate === "string" ? (obj(j.metadata).listingDate as string) : null),
  };
}

/** /api/historical/cm/equity -> open price of the earliest session returned = listing-day open. */
export function parseListingOpen(json: unknown): { date: string; open: number } | null {
  const data = obj(json).data;
  if (!Array.isArray(data) || !data.length) return null;
  let best: { date: string; open: number } | null = null;
  for (const row of data) {
    const r = obj(row);
    const date = parseDate(typeof r.CH_TIMESTAMP === "string" ? r.CH_TIMESTAMP : typeof r.mTIMESTAMP === "string" ? r.mTIMESTAMP : null);
    const open = parseNumber(r.CH_OPENING_PRICE);
    if (!date || open === null) continue;
    if (!best || date < best.date) best = { date, open };
  }
  return best;
}

const ddmmyyyy = (d: string) => d.split("-").reverse().join("-");

export async function runNseQuote(ctx: SourceCtx): Promise<SourceResult> {
  const fetchedAt = ctx.now.toISOString();
  const today = istDate(ctx.now);
  // Candidates: NSE-known IPOs whose listing date passed within the last 60 days (listing date from any source).
  const listingOf = (r: SourceRecord): string | null =>
    r.fields.listingDate ?? ctx.known.find((k) => k.fields.listingDate && namesMatch(k.name, r.name))?.fields.listingDate ?? null;
  const cands = ctx.known.filter((r) => {
    const ld = listingOf(r);
    return r.source === "nse" && r.ref?.symbol && ld && ld <= today && ld >= addDays(today, -60);
  });
  // also: symbols we already have quote records for
  for (const p of ctx.previous) if (p.ref?.symbol && !cands.some((c) => c.ref?.symbol === p.ref!.symbol)) cands.push({ ...p });
  if (!cands.length) return { records: [], warnings: [] };
  const headers = await nseSession(ctx);
  const warnings: string[] = [];
  const records: SourceRecord[] = [];
  for (const c of cands.slice(0, MAX_QUOTES)) {
    const symbol = c.ref!.symbol, series = c.ref!.series ?? "EQ";
    const prev = ctx.previous.find((p) => p.ref?.symbol === symbol);
    try {
      const q = parseQuote(await getJson(ctx.fetch, `${BASE}/api/quote-equity?symbol=${encodeURIComponent(symbol)}`, { headers }));
      let listingPrice = prev?.fields.listingPrice ?? null;
      const listingDate = listingOf(c) ?? q.listingDate;
      if (listingPrice === null && listingDate) {
        try {
          const ser = encodeURIComponent(JSON.stringify([series === "SME" ? "SM" : series]));
          const hist = await getJson(ctx.fetch, `${BASE}/api/historical/cm/equity?symbol=${encodeURIComponent(symbol)}&series=${ser}&from=${ddmmyyyy(listingDate)}&to=${ddmmyyyy(addDays(listingDate, 4))}`, { headers });
          const lo = parseListingOpen(hist);
          if (lo && lo.date === listingDate) listingPrice = lo.open;
        } catch (e) { warnings.push(`listing open ${symbol}: ${(e as Error).message}`); }
      }
      records.push({
        source: "nsequote", name: c.name, fetchedAt,
        fields: { currentPrice: q.lastPrice, listingPrice, listingDate: q.listingDate ?? undefined },
        ref: { symbol, series },
      });
    } catch (e) {
      warnings.push(`quote ${symbol}: ${(e as Error).message}`);
      if (prev) records.push(prev);
    }
  }
  return { records, warnings };
}
