import {
  HISTORY_BASE_REFRESH_HOURS, HISTORY_FIRST_YEAR, HISTORY_MAX_BHAV_PER_TICK, HISTORY_PRICE_REFRESH_HOURS, BROWSER_UA,
} from "./config";
import * as store from "./store";
import type { HistoryIpo, IpoDetail, IpoType } from "./types";
import { addDays, istDate, parseDate } from "./util/dates";
import { getJson, type FetchFn } from "./util/http";
import { canonicalKey, cleanDisplayName, slugify } from "./util/names";
import { parseNumber, parsePriceBand, round2 } from "./util/num";
import { fetchBhavcopy, type BhavRow } from "./sources/bhav";

/**
 * Past-IPO history (contract v2 GET /v1/history), stored as one KV doc per year (`history:YYYY`).
 *
 * Sources (all anonymous, datacenter-reachable):
 *  - NSE  /api/public-past-issues      one call = every NSE mainboard/SME issue since 2012 (name, symbol, open/close,
 *                                      final issue price, listing date). No subscription data.
 *  - chittorgarh performance tracker   report 236 for the CURRENT year only (whole year in one call): listing close,
 *    (webnodejs.chittorgarh.com)       current price, issue size, BSE-only listings. Past years are paged to 5 rows for
 *                                      anonymous visitors by the site, which we deliberately do not work around.
 *  - NSE bhavcopy archive              listing-day open/close and the latest close of every symbol.
 *  - the live pipeline                 IPOs that were LISTED while tracked contribute subscription totals, GMP, lot size,
 *                                      registrar and logo (`fromDetail`), which no free past-year list offers.
 */
export interface HistDoc {
  year: number;
  updatedAt: string;
  baseAt: string | null;     // NSE past-issues list applied
  chAt: string | null;       // chittorgarh report 236 applied (current year)
  priceAt: string | null;    // latest-close refresh
  /** ids whose listing-day bhavcopy was already consulted (avoid re-fetching for BSE-only / delisted symbols) */
  tried: string[];
  ipos: HistoryIpo[];
}

const PAST_URL = "https://www.nseindia.com/api/public-past-issues?index=equities";
const CH_API = "https://webnodejs.chittorgarh.com/cloud/report/data-read";

export function emptyHistoryIpo(name: string, type: IpoType, year: number): HistoryIpo {
  return {
    id: `${slugify(name)}-${year}`, name, type, exchanges: [], symbol: null, logoUrl: null,
    openDate: null, closeDate: null, listingDate: null, issuePrice: null, issueSizeCr: null, lotSize: null,
    subscriptionTotal: null, qib: null, nii: null, retail: null, gmpAtListing: null,
    listingOpen: null, listingClose: null, listingGainPercent: null, currentPrice: null, currentGainPercent: null, registrar: null,
  };
}

const gain = (price: number | null, base: number | null): number | null =>
  price !== null && base !== null && base > 0 ? round2(((price - base) / base) * 100) : null;

/** Recompute derived gains (vs issue price, listing open as the listing price). */
export function derive(h: HistoryIpo): HistoryIpo {
  h.listingGainPercent = gain(h.listingOpen, h.issuePrice) ?? h.listingGainPercent;
  h.currentGainPercent = gain(h.currentPrice, h.issuePrice) ?? h.currentGainPercent;
  return h;
}

// ---- NSE public-past-issues ---------------------------------------------------------------------------------------
const MON: Record<string, string> = { JAN: "01", FEB: "02", MAR: "03", APR: "04", MAY: "05", JUN: "06", JUL: "07", AUG: "08", SEP: "09", OCT: "10", NOV: "11", DEC: "12" };
function nseDate(s: unknown): string | null {
  const m = typeof s === "string" ? s.trim().match(/^(\d{1,2})-([A-Za-z]{3})-(\d{4})$/) : null;
  return m && MON[m[2].toUpperCase()] ? `${m[3]}-${MON[m[2].toUpperCase()]}-${m[1].padStart(2, "0")}` : null;
}

/** NSE past-issues rows -> history entries (equity + SME only; debt/InvIT/REIT are skipped). */
export function parsePastIssues(json: unknown): HistoryIpo[] {
  const rows = Array.isArray(json) ? json : [];
  const out = new Map<string, HistoryIpo>();
  for (const r of rows as Record<string, unknown>[]) {
    const st = String(r.securityType ?? "");
    if (st !== "Equity" && st !== "SME") continue;
    const openDate = nseDate(r.ipoStartDate);
    const raw = String(r.companyName ?? r.company ?? "").trim();
    if (!raw || !openDate) continue;
    const name = cleanDisplayName(raw).name;
    const h = emptyHistoryIpo(name, st === "SME" ? "SME" : "MAINBOARD", Number(openDate.slice(0, 4)));
    h.exchanges = [st === "SME" ? "NSE_EMERGE" : "NSE"];
    h.symbol = typeof r.symbol === "string" && r.symbol ? r.symbol : null;
    h.openDate = openDate;
    h.closeDate = nseDate(r.ipoEndDate);
    h.listingDate = nseDate(r.listingDate);
    const price = parseNumber(r.issuePrice) ?? parsePriceBand(r.priceRange).high;
    h.issuePrice = price !== null && price > 0 ? price : null;
    out.set(h.id, h);
  }
  return [...out.values()];
}

// ---- chittorgarh performance tracker (report 236), current year -----------------------------------------------------
export interface ChPerf {
  name: string; slug: string | null; chId: number | null; symbol: string | null; bseCode: string | null; isin: string | null;
  listingDate: string | null; issuePrice: number | null; issueSizeCr: number | null;
  listingClose: number | null; currentPrice: number | null; listingGainClosePct: number | null;
}
const posNum = (v: unknown): number | null => { const n = parseNumber(v); return n !== null && n > 0 ? n : null; };
export function parseChPerformance(json: unknown): ChPerf[] {
  const rows = (json as { reportTableData?: unknown })?.reportTableData;
  if (!Array.isArray(rows)) return [];
  const out: ChPerf[] = [];
  for (const r of rows as Record<string, unknown>[]) {
    const name = cleanDisplayName(String(r.Company ?? "")).name;
    if (!name) continue;
    out.push({
      name, slug: typeof r["~URLRewrite_Folder_Name"] === "string" ? (r["~URLRewrite_Folder_Name"] as string) : null,
      chId: typeof r["~id"] === "number" ? (r["~id"] as number) : null,
      symbol: String(r["~nse_symbol"] ?? "").trim() || null,
      bseCode: String(r["~bse_script_code"] ?? "").trim() || null,
      isin: String(r["~isin"] ?? "").trim() || null,
      listingDate: parseDate(String(r["~IPO_listing_date"] ?? "").slice(0, 10)),
      issuePrice: posNum(r["Issue Price (Rs.)"]), issueSizeCr: posNum(r["Issue Size (Rs.cr.)"]),
      listingClose: posNum(r["Listing Day Close (Rs.)"]), currentPrice: posNum(r["Current Price (Rs.)"]),
      listingGainClosePct: parseNumber(r["Listing Day Gain (%)"]),
    });
  }
  return out;
}

/** Overlay chittorgarh performance rows onto a year's entries; unknown (BSE-only etc.) rows are appended. */
export function applyChPerformance(ipos: HistoryIpo[], rows: ChPerf[], type: IpoType, year: number, today: string): HistoryIpo[] {
  const out = ipos.slice();
  for (const p of rows) {
    if (!p.listingDate || p.listingDate > today || !p.listingDate.startsWith(String(year))) continue;
    const key = canonicalKey(p.name);
    let h = out.find((x) => (p.symbol && x.symbol === p.symbol) || (x.type === type && canonicalKey(x.name) === key));
    if (!h) {
      h = emptyHistoryIpo(p.name, type, year);
      h.exchanges = [p.symbol ? (type === "SME" ? "NSE_EMERGE" : "NSE") : (type === "SME" ? "BSE_SME" : "BSE")];
      out.push(h);
    }
    h.symbol = h.symbol ?? p.symbol;
    h.listingDate = h.listingDate ?? p.listingDate;
    h.issuePrice = h.issuePrice ?? p.issuePrice;
    h.issueSizeCr = h.issueSizeCr ?? p.issueSizeCr;
    h.listingClose = h.listingClose ?? p.listingClose;
    h.currentPrice = p.currentPrice ?? h.currentPrice;
    // the tracker's "listing day gain" is close vs issue price; our listingGainPercent is open vs issue price, so only
    // fill the open-based figure from bhavcopy. Without an open price the close-based figure is not substituted.
    derive(h);
  }
  return out;
}

// ---- live pipeline -> history -------------------------------------------------------------------------------------
export function fromDetail(d: IpoDetail): HistoryIpo {
  const year = Number((d.openDate ?? d.closeDate ?? d.listingDate ?? "").slice(0, 4)) || new Date().getUTCFullYear();
  const h = emptyHistoryIpo(d.name, d.type, year);
  h.id = d.id;
  Object.assign(h, {
    exchanges: d.exchanges, symbol: d.symbol, logoUrl: d.logoUrl, openDate: d.openDate, closeDate: d.closeDate, listingDate: d.listingDate,
    issuePrice: d.priceBandHigh, issueSizeCr: d.issueSizeCr, lotSize: d.lotSize,
    subscriptionTotal: d.subscription.total ?? d.subscriptionTotal, qib: d.subscription.qib, nii: d.subscription.nii, retail: d.subscription.retail,
    listingOpen: d.listingPrice, currentPrice: d.currentPrice, listingGainPercent: d.listingGainPercent, registrar: d.registrar,
  });
  const lastGmp = [...d.gmpHistory].reverse().find((g) => g.gmp !== null && (!d.listingDate || g.date <= d.listingDate));
  h.gmpAtListing = lastGmp?.gmp ?? null;
  return derive(h);
}

/** Merge `inc` into `base`: fresh non-null values win, nulls never erase known values. */
export function mergeHist(base: HistoryIpo, inc: HistoryIpo): HistoryIpo {
  const out = { ...base };
  for (const k of Object.keys(inc) as (keyof HistoryIpo)[]) {
    const v = inc[k];
    if (v === null || v === undefined || (Array.isArray(v) && !v.length)) continue;
    (out as Record<string, unknown>)[k] = v;
  }
  out.id = base.id;
  return derive(out);
}

/** Add live LISTED IPOs to the per-year docs; returns the touched years. Pure (no I/O). */
export function upsertListed(docs: Map<number, HistDoc>, details: IpoDetail[], now: Date): Set<number> {
  const touched = new Set<number>();
  for (const d of details) {
    if (d.status !== "LISTED") continue;
    const inc = fromDetail(d);
    const year = Number((d.openDate ?? d.closeDate ?? d.listingDate ?? "").slice(0, 4));
    if (!year || year < HISTORY_FIRST_YEAR) continue;
    const doc = docs.get(year) ?? { year, updatedAt: now.toISOString(), baseAt: null, chAt: null, priceAt: null, tried: [], ipos: [] };
    const key = canonicalKey(d.name);
    const ix = doc.ipos.findIndex((x) => x.id === d.id || (x.type === d.type && canonicalKey(x.name) === key) || (!!x.symbol && x.symbol === d.symbol));
    const merged = ix >= 0 ? mergeHist(doc.ipos[ix], inc) : inc;
    if (ix >= 0) { merged.id = d.id; if (JSON.stringify(merged) !== JSON.stringify(doc.ipos[ix])) { doc.ipos[ix] = merged; touched.add(year); } }
    else { doc.ipos.push(merged); touched.add(year); }
    docs.set(year, doc);
  }
  return touched;
}

// ---- KV helpers -----------------------------------------------------------------------------------------------------
export const currentYear = (now: Date): number => Number(istDate(now).slice(0, 4));
export const historyYears = (now: Date): number[] => {
  const out: number[] = [];
  for (let y = HISTORY_FIRST_YEAR; y <= currentYear(now); y++) out.push(y);
  return out;
};
export async function readDocs(kv: KVNamespace, now: Date, onlyYear?: number): Promise<Map<number, HistDoc>> {
  const m = new Map<number, HistDoc>();
  for (const y of historyYears(now)) {
    if (onlyYear && y !== onlyYear) continue; const d = await store.readHistory(kv, y); if (d) m.set(y, d); }
  return m;
}

const hoursSince = (iso: string | null, now: Date): number => (iso ? (now.getTime() - Date.parse(iso)) / 3_600_000 : Infinity);

/** One stage-D tick: at most one "page" of work (see below); every touched year is written once, only if changed. */
export async function runHistoryStage(kv: KVNamespace, f: FetchFn, now: Date): Promise<{ did: string; warnings: string[] }> {
  const warnings: string[] = [];
  const nowIso = now.toISOString();
  const today = istDate(now);
  const years = historyYears(now);
  const docs = await readDocs(kv, now);
  const touched = new Set<number>();
  const doc = (y: number): HistDoc => {
    let d = docs.get(y);
    if (!d) { d = { year: y, updatedAt: nowIso, baseAt: null, chAt: null, priceAt: null, tried: [], ipos: [] }; docs.set(y, d); }
    return d;
  };
  const flush = async () => { for (const y of touched) { const d = docs.get(y)!; d.updatedAt = nowIso; await store.writeHistory(kv, d); } };
  const nseH = { "User-Agent": BROWSER_UA, Accept: "application/json,*/*", Referer: "https://www.nseindia.com/" };

  // 1) NSE list of every past issue (one call fills all years). Re-read weekly.
  const stale = years.some((y) => !docs.get(y)?.baseAt) || years.some((y) => hoursSince(docs.get(y)?.baseAt ?? null, now) > HISTORY_BASE_REFRESH_HOURS);
  if (stale) {
    try {
      const base = parsePastIssues(await getJson(f, PAST_URL, { headers: nseH }, 20_000));
      if (!base.length) throw new Error("NSE past-issues returned no equity/SME rows");
      for (const y of years) {
        const d = doc(y);
        const mine = base.filter((b) => b.openDate!.startsWith(String(y)));
        for (const b of mine) {
          const ix = d.ipos.findIndex((x) => x.id === b.id || (!!x.symbol && x.symbol === b.symbol) || (x.type === b.type && canonicalKey(x.name) === canonicalKey(b.name)));
          if (ix >= 0) d.ipos[ix] = mergeHist(d.ipos[ix], b); else d.ipos.push(derive(b));
        }
        d.baseAt = nowIso; d.ipos.sort((a, b) => (b.openDate ?? "").localeCompare(a.openDate ?? "")); touched.add(y);
      }
      await flush();
      return { did: "base", warnings };
    } catch (e) { warnings.push(`past-issues: ${(e as Error).message}`); }
  }

  // 2) current year: chittorgarh performance tracker (listing close, current price, BSE-only listings), refreshed daily
  const cy = currentYear(now);
  const cd = doc(cy);
  if (hoursSince(cd.chAt, now) > HISTORY_PRICE_REFRESH_HOURS) {
    const m = Number(today.slice(5, 7));
    const fy = m >= 4 ? `${cy}-${String(cy + 1).slice(2)}` : `${cy - 1}-${String(cy).slice(2)}`;
    try {
      for (const type of ["MAINBOARD", "SME"] as IpoType[]) {
        const rows = parseChPerformance(await getJson(f, `${CH_API}/236/1/${m}/${cy}/${fy}/0/${type === "SME" ? "sme" : "mainboard"}?search=&v=1`, { headers: { "User-Agent": BROWSER_UA, Referer: "https://www.chittorgarh.com/" } }, 20_000));
        cd.ipos = applyChPerformance(cd.ipos, rows, type, cy, today);
      }
      cd.chAt = nowIso; touched.add(cy);
    } catch (e) { warnings.push(`chittorgarh 236: ${(e as Error).message}`); }
  }

  // 3) listing-day prices from bhavcopy: newest listing dates first, several files per tick
  const missing = new Map<string, { y: number; h: HistoryIpo }[]>();
  for (const y of [...years].reverse()) for (const h of doc(y).ipos) {
    if (h.symbol && h.listingDate && h.listingDate <= addDays(today, -1) && h.listingOpen === null && !doc(y).tried.includes(h.id))
      missing.set(h.listingDate, [...(missing.get(h.listingDate) ?? []), { y, h }]);
  }
  let files = 0, did = "chart";
  for (const date of [...missing.keys()].sort().reverse()) {
    if (files >= HISTORY_MAX_BHAV_PER_TICK) break;
    files++; did = "listing";
    const targets = missing.get(date)!;
    try {
      const rows = await fetchBhavcopy(f, date, new Set(targets.map((t) => t.h.symbol!.toUpperCase())));
      for (const { y, h } of targets) {
        const r = rows?.get(h.symbol!.toUpperCase());
        if (r) { h.listingOpen = r.open ?? h.listingOpen; h.listingClose = r.close ?? h.listingClose; derive(h); }
        if (rows || date < addDays(today, -7)) doc(y).tried.push(h.id);   // file existed but symbol absent (BSE-only), or no archive file: do not ask again
        touched.add(y);
      }
    } catch (e) { warnings.push((e as Error).message); break; }
  }

  // 4) latest close for every listed symbol, about daily (only when nothing else is left to backfill)
  if (!missing.size || files < HISTORY_MAX_BHAV_PER_TICK) {
    const priceStale = years.some((y) => hoursSince(doc(y).priceAt, now) > HISTORY_PRICE_REFRESH_HOURS);
    if (priceStale && !(missing.size && files)) {
      const syms = new Set<string>();
      for (const y of years) for (const h of doc(y).ipos) if (h.symbol && h.listingDate && h.listingDate <= today) syms.add(h.symbol.toUpperCase());
      let rows: Map<string, BhavRow> | null = null, used = "";
      for (let back = 0; back < 4 && !rows; back++) {
        used = addDays(today, -back);
        try { rows = await fetchBhavcopy(f, used, syms); } catch (e) { warnings.push((e as Error).message); break; }
      }
      if (rows) {
        did = "prices";
        for (const y of years) {
          const d = doc(y);
          for (const h of d.ipos) { const r = h.symbol ? rows.get(h.symbol.toUpperCase()) : undefined; if (r && (r.close ?? r.last) !== null) { h.currentPrice = r.close ?? r.last; derive(h); } }
          d.priceAt = nowIso; touched.add(y);
        }
      }
    }
  }
  await flush();
  return { did, warnings };
}

// ---- API view -------------------------------------------------------------------------------------------------------
export function historyView(docs: Map<number, HistDoc>, now: Date, q: { year?: number; type?: IpoType; q?: string }) {
  const years = historyYears(now).reverse();
  const needle = (q.q ?? "").trim().toLowerCase();
  let ipos: HistoryIpo[] = [];
  for (const y of years) if (!q.year || q.year === y) ipos.push(...(docs.get(y)?.ipos ?? []));
  if (q.type) ipos = ipos.filter((i) => i.type === q.type);
  if (needle) ipos = ipos.filter((i) => i.name.toLowerCase().includes(needle) || (i.symbol ?? "").toLowerCase() === needle);
  ipos.sort((a, b) => (b.listingDate ?? b.openDate ?? "").localeCompare(a.listingDate ?? a.openDate ?? ""));
  const stamps = [...docs.values()].map((d) => d.updatedAt).sort();
  return { updatedAt: stamps.length ? stamps[stamps.length - 1] : now.toISOString(), years, ipos };
}

/** Partial IpoDetail for a history IPO so `/v1/ipos/{id}` can open it. */
export function historyToDetail(h: HistoryIpo, emptyDetail: () => Omit<IpoDetail, "id" | "name" | "status">): IpoDetail {
  const e = emptyDetail();
  const d: IpoDetail = {
    ...e, id: h.id, name: h.name, status: h.listingDate ? "LISTED" : "CLOSED",
    symbol: h.symbol, logoUrl: h.logoUrl, type: h.type, exchanges: h.exchanges as IpoDetail["exchanges"],
    openDate: h.openDate, closeDate: h.closeDate, listingDate: h.listingDate,
    priceBandLow: null, priceBandHigh: h.issuePrice, lotSize: h.lotSize, issueSizeCr: h.issueSizeCr,
    subscriptionTotal: h.subscriptionTotal, listingPrice: h.listingOpen, currentPrice: h.currentPrice,
    listingGainPercent: h.listingGainPercent, registrar: h.registrar,
  };
  d.subscription = { ...e.subscription, total: h.subscriptionTotal, qib: h.qib, nii: h.nii, retail: h.retail };
  return d;
}
