import { BROWSER_UA } from "../config";
import type { FetchFn } from "../util/http";
import { fetchWithTimeout } from "../util/http";
import { parseNumber } from "../util/num";

/**
 * NSE daily security-wise bhavcopy (public archive host, reachable from datacenters, unlike nseindia.com quote APIs):
 *   https://nsearchives.nseindia.com/products/content/sec_bhavdata_full_DDMMYYYY.csv
 * Columns: SYMBOL, SERIES, DATE1, PREV_CLOSE, OPEN_PRICE, HIGH_PRICE, LOW_PRICE, LAST_PRICE, CLOSE_PRICE, ...
 * One file holds every EQ/BE/SM/ST symbol of the day, so one call yields listing-day prices of all IPOs that listed then.
 */
export const bhavUrl = (date: string): string => {
  const [y, m, d] = date.split("-");
  return `https://nsearchives.nseindia.com/products/content/sec_bhavdata_full_${d}${m}${y}.csv`;
};

export interface BhavRow { symbol: string; series: string; open: number | null; close: number | null; last: number | null }
const SERIES_RANK: Record<string, number> = { EQ: 0, SM: 0, BE: 1, BZ: 1, ST: 1, SZ: 1 };

/** Parse a bhavcopy CSV, keeping only `symbols` (upper-case) when given. Cheap line scan (no full-file split into objects). */
export function parseBhavcopy(csv: string, symbols?: Set<string>): Map<string, BhavRow> {
  const out = new Map<string, BhavRow>();
  const lines = csv.split(/\r?\n/);
  const head = (lines[0] ?? "").split(",").map((h) => h.trim().toUpperCase());
  const ix = (n: string) => head.indexOf(n);
  const [iS, iSer, iO, iL, iC] = [ix("SYMBOL"), ix("SERIES"), ix("OPEN_PRICE"), ix("LAST_PRICE"), ix("CLOSE_PRICE")];
  if (iS < 0 || iSer < 0 || iC < 0) return out;
  for (let i = 1; i < lines.length; i++) {
    const line = lines[i];
    if (!line || line.startsWith("---")) continue;
    const c = line.split(",");
    const symbol = (c[iS] ?? "").trim().toUpperCase();
    if (!symbol || (symbols && !symbols.has(symbol))) continue;
    const series = (c[iSer] ?? "").trim().toUpperCase();
    const rank = SERIES_RANK[series];
    if (rank === undefined) continue;
    const prev = out.get(symbol);
    if (prev && (SERIES_RANK[prev.series] ?? 9) <= rank) continue;
    out.set(symbol, { symbol, series, open: parseNumber(c[iO]), close: parseNumber(c[iC]), last: parseNumber(c[iL]) });
  }
  return out;
}

/** Fetch one day's bhavcopy; null when the archive has no file for that date (weekend, holiday, not yet published). */
export async function fetchBhavcopy(f: FetchFn, date: string, symbols?: Set<string>): Promise<Map<string, BhavRow> | null> {
  const r = await fetchWithTimeout(f, bhavUrl(date), { headers: { "User-Agent": BROWSER_UA, Accept: "text/csv,*/*" } }, 20_000);
  if (r.status === 404 || r.status === 403) return null;
  if (!r.ok) throw new Error(`HTTP ${r.status} for bhavcopy ${date}`);
  const txt = await r.text();
  const rows = parseBhavcopy(txt, symbols);
  return txt.startsWith("SYMBOL") || txt.includes("SERIES") ? rows : null;
}
