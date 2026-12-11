import { BROWSER_UA, CHITTORGARH_REFRESH_HOURS, MAX_CHITTORGARH_DETAIL } from "../config";
import type { Exchange, FinancialRow, Fields, Kpis, LotRow, ReservationRow, SourceRecord, SourceResult } from "../types";
import { BudgetExceeded, getText, type SourceCtx } from "../util/http";
import { absUrl, attr, parseTables, stripTags, type Row } from "../util/html";
import { parseDate, parseDateRange } from "../util/dates";
import { parseCrore, parseNumber, parsePriceBand } from "../util/num";
import { cleanDisplayName, namesMatch } from "../util/names";

const BASE = "https://www.chittorgarh.com";
export const DISCOVERY_URLS = [
  `${BASE}/ipo/ipo_dashboard.asp`,
  `${BASE}/report/ipo-in-india-list-main-board-sme/82/`,
];

export interface Discovered { name: string; url: string; chittorgarhId: string; dateText: string | null }

/** Extract IPO page links: /ipo/<slug>-ipo/<id>/ . Name = anchor title/text. */
export function parseChittorgarhList(html: string): Discovered[] {
  const out: Discovered[] = [];
  const seen = new Set<string>();
  for (const m of html.matchAll(/<a\b[^>]*href\s*=\s*["']([^"']*\/ipo\/[a-z0-9\-]+-ipo\/(\d+)\/?)["'][^>]*>([\s\S]*?)<\/a>/gi)) {
    const id = m[2];
    if (seen.has(id)) continue;
    const tag = m[0].slice(0, m[0].indexOf(">") + 1);
    const name = stripTags(attr(tag, "title") ?? m[3]);
    if (!name) continue;
    seen.add(id);
    // The date range is typically in the next <td>.
    const after = html.slice((m.index ?? 0) + m[0].length, (m.index ?? 0) + m[0].length + 400);
    const dm = after.match(/<td[^>]*>([\s\S]*?)<\/td>/i);
    out.push({ name: cleanDisplayName(name).name, url: absUrl(m[1], BASE)!, chittorgarhId: id, dateText: dm ? stripTags(dm[1]) || null : null });
  }
  return out;
}

const labelMap = (tables: Row[][]): Map<string, string> => {
  const map = new Map<string, string>();
  for (const rows of tables) for (const r of rows) {
    if (r.length === 2 && r[0].text && r[1].text) map.set(r[0].text.toLowerCase().replace(/[:\s]+$/g, ""), r[1].text);
  }
  return map;
};
const lv = (m: Map<string, string>, ...res: RegExp[]) => {
  for (const re of res) for (const [k, v] of m) if (re.test(k)) return v;
  return null;
};

function parseLots(tables: Row[][]): LotRow[] {
  const lots: LotRow[] = [];
  for (const rows of tables) for (const r of rows) {
    if (r.length < 4) continue;
    const label = r[0].text;
    let category: LotRow["category"] | null = null;
    if (/^retail/i.test(label)) category = "RETAIL";
    else if (/^s-?hni|small\s*hni/i.test(label)) category = "S_HNI";
    else if (/^b-?hni|big\s*hni/i.test(label)) category = "B_HNI";
    if (!category) continue;
    const nums = r.slice(1).map((c) => parseNumber(c.text));
    if (nums.slice(0, 3).some((n) => n === null)) continue;
    const [lotsN, shares, amount] = nums as number[];
    const existing = lots.find((l) => l.category === category);
    if (existing) { existing.maxLots = lotsN; continue; }   // "(Max)" row
    lots.push({ category, minLots: lotsN, maxLots: lotsN, shares, amount });
  }
  return lots;
}

function parseReservation(tables: Row[][]): ReservationRow[] {
  const out: ReservationRow[] = [];
  for (const rows of tables) {
    const head = rows[0]?.map((c) => c.text.toLowerCase()).join("|") ?? "";
    if (!/investor category|shares offered/.test(head)) continue;
    for (const r of rows.slice(1)) {
      if (r.length < 2) continue;
      const pct = r[1].text.match(/(\d+(?:\.\d+)?)\s*%/);
      if (!pct) continue;
      const category = r[0].text.replace(/\s*shares\s*offered/i, "").trim();
      if (/^total$/i.test(category)) continue;
      out.push({ category, percent: Number(pct[1]) });
    }
  }
  return out;
}

function parseFinancials(tables: Row[][]): FinancialRow[] {
  for (const rows of tables) {
    const head = rows[0]?.map((c) => c.text.toLowerCase()) ?? [];
    if (!head[0]?.includes("period ended") || head.length < 2) continue;
    const periods = rows[0].slice(1).map((c) => c.text);
    const byLabel = (re: RegExp) => rows.find((r) => re.test(r[0].text));
    const get = (re: RegExp, i: number): number | null => {
      const row = byLabel(re);
      return row && row[i + 1] ? parseNumber(row[i + 1].text) : null;
    };
    return periods.map((period, i) => ({
      period,
      revenueCr: get(/^(total income|revenue)/i, i),
      patCr: get(/^profit after tax|^pat\b/i, i),
      assetsCr: get(/^assets/i, i),
      netWorthCr: get(/^net\s*worth/i, i),
      borrowingCr: get(/^total borrowing|^borrowings?/i, i),
    }));
  }
  return [];
}

function parseKpis(m: Map<string, string>): Partial<Kpis> {
  const k: Partial<Kpis> = {};
  const roe = lv(m, /^roe\b/); if (roe) k.roePercent = parseNumber(roe);
  const roce = lv(m, /^roce\b/); if (roce) k.rocePercent = parseNumber(roce);
  const de = lv(m, /debt\s*\/\s*equity|debt to equity/); if (de) k.debtToEquity = parseNumber(de);
  const pe = lv(m, /p\/e.*post|pe.*post/); if (pe) k.pePost = parseNumber(pe);
  const pm = lv(m, /pat\s*margin/); if (pm) k.patMarginPercent = parseNumber(pm);
  return k;
}

function listAfterHeading(html: string, headingRe: RegExp): string[] {
  const m = html.match(new RegExp(`<h[1-6][^>]*>[^<]*${headingRe.source}[^<]*<\\/h[1-6]>([\\s\\S]{0,4000}?)(?=<h[1-6]|<table)`, "i"));
  if (!m) return [];
  const items = [...m[1].matchAll(/<li[^>]*>([\s\S]*?)<\/li>/gi)].map((x) => stripTags(x[1])).filter(Boolean);
  return items;
}

/** Parse one chittorgarh IPO page (labels observed in the real page: IPO Date, Listing Date, Face Value, Price Band, Lot Size, ...). */
export function parseChittorgarhDetail(html: string, pageUrl: string, now: Date): Fields {
  const tables = parseTables(html);
  const m = labelMap(tables);
  const f: Fields = {};

  const [open, close] = parseDateRange(lv(m, /^ipo date|^issue date|^ipo open/), now);
  f.openDate = open; f.closeDate = close;
  f.listingDate = parseDate(lv(m, /^listing date|tentative listing/), now);
  f.allotmentDate = parseDate(lv(m, /basis of allotment|tentative allotment/), now);
  f.refundDate = parseDate(lv(m, /initiation of refunds/), now);
  f.creditDate = parseDate(lv(m, /credit of shares/), now);
  f.faceValue = parseNumber(lv(m, /^face value/));
  const band = parsePriceBand(lv(m, /^price band|^issue price/));
  f.priceBandLow = band.low; f.priceBandHigh = band.high;
  const lot = lv(m, /^lot size/);
  f.lotSize = lot ? parseNumber(lot) : null;
  const listAt = (lv(m, /^listing at/) ?? "").toUpperCase();
  const sme = /SME|EMERGE/.test(listAt);
  if (listAt) {
    const ex: Exchange[] = [];
    if (/BSE/.test(listAt)) ex.push(sme ? "BSE_SME" : "BSE");
    if (/NSE/.test(listAt)) ex.push(sme ? "NSE_EMERGE" : "NSE");
    if (ex.length) f.exchanges = ex;
    f.type = sme ? "SME" : "MAINBOARD";
  }
  f.issueSizeCr = parseCrore(lv(m, /^total issue size/));
  f.freshIssueCr = parseCrore(lv(m, /^fresh issue/));
  f.ofsCr = parseCrore(lv(m, /^offer for sale/));
  f.marketCapCr = parseCrore(lv(m, /market cap/));

  // registrar: "Registrar" heading followed by name, or a 2-col label row
  const regRow = lv(m, /^registrar/);
  if (regRow) f.registrarName = regRow;
  else {
    const rm = html.match(/Registrar[\s\S]{0,300}?<(?:strong|b|a)[^>]*>([^<]{3,80})<\/(?:strong|b|a)>/i);
    if (rm) f.registrarName = stripTags(rm[1]);
  }

  // logo: image under /images/ipo/ (or whose alt mentions the company)
  for (const t of html.matchAll(/<img\b[^>]*>/gi)) {
    const src = attr(t[0], "src") ?? attr(t[0], "data-src");
    if (src && /\/images\/ipo\/[^"']+\.(png|jpe?g|webp|svg)/i.test(src)) { f.logoUrl = absUrl(src, BASE); break; }
  }

  f.lots = parseLots(tables);
  f.reservation = parseReservation(tables);
  f.financials = parseFinancials(tables);
  f.kpis = parseKpis(labelMap(tables));
  f.leadManagers = listAfterHeading(html, /lead manager/);
  f.objectsOfIssue = listAfterHeading(html, /objects? of the (?:issue|offer)/);
  f.promoters = listAfterHeading(html, /promoters?\b/);

  const about = html.match(/<h[1-6][^>]*>\s*About[^<]*<\/h[1-6]>\s*<p[^>]*>([\s\S]*?)<\/p>/i);
  if (about) f.about = stripTags(about[1]);

  // documents
  for (const a of html.matchAll(/<a\b[^>]*href\s*=\s*["']([^"']+)["'][^>]*>([\s\S]*?)<\/a>/gi)) {
    const text = stripTags(a[2]);
    if (/^rhp\b/i.test(text) && !f.rhpUrl) f.rhpUrl = absUrl(a[1], pageUrl);
    else if (/^drhp\b/i.test(text) && !f.drhpUrl) f.drhpUrl = absUrl(a[1], pageUrl);
    else if (/^(visit\s+)?(company\s+)?website/i.test(text) && !f.website && !/chittorgarh/i.test(a[1])) f.website = absUrl(a[1], pageUrl);
  }

  const anchorDate = parseDate(lv(m, /^anchor.*(date|bidding)/), now);
  const anchorAmt = parseCrore(lv(m, /anchor.*(size|amount|portion)/));
  if (anchorDate || anchorAmt !== null) f.anchor = { date: anchorDate, amountCr: anchorAmt };

  const out: Fields = {};
  for (const [k, v] of Object.entries(f)) {
    if (v === null || v === undefined) continue;
    if (Array.isArray(v) && v.length === 0) continue;
    if (typeof v === "object" && !Array.isArray(v) && Object.keys(v).length === 0) continue;
    (out as Record<string, unknown>)[k] = v;
  }
  return out;
}

export async function runChittorgarh(ctx: SourceCtx): Promise<SourceResult> {
  const fetchedAt = ctx.now.toISOString();
  const headers = { "User-Agent": BROWSER_UA, Accept: "text/html,*/*" };
  const warnings: string[] = [];
  const discovered: Discovered[] = [];
  for (const url of DISCOVERY_URLS) {
    try { discovered.push(...parseChittorgarhList(await getText(ctx.fetch, url, { headers }))); }
    catch (e) { warnings.push((e as Error).message); }
  }
  if (!discovered.length) throw new Error(`chittorgarh discovery failed: ${warnings.join("; ") || "no IPO links found"}`);

  // Only IPOs another source already knows. Round-robin: least-recently-polled first, skip anything polled < N hours ago.
  const wanted = discovered.filter((d, i) => discovered.findIndex((x) => x.chittorgarhId === d.chittorgarhId) === i).filter((d) => ctx.known.some((k) => namesMatch(k.name, d.name)));
  const prevOf = (d: Discovered) => ctx.previous.find((p) => p.ref?.chittorgarhId === d.chittorgarhId);
  const polledAt = (p?: SourceRecord) => p?.ref?.polledAt ?? p?.fetchedAt ?? "";
  const nowMs = ctx.now.getTime();
  const isFresh = (p?: SourceRecord) => !!p && nowMs - Date.parse(polledAt(p)) < CHITTORGARH_REFRESH_HOURS * 3_600_000;
  const queue = wanted.filter((d) => !isFresh(prevOf(d))).sort((a, b) => polledAt(prevOf(a)).localeCompare(polledAt(prevOf(b))));
  const toFetch = new Set(queue.slice(0, MAX_CHITTORGARH_DETAIL).map((d) => d.chittorgarhId));
  const records: SourceRecord[] = [];
  for (const d of wanted) {
    const prev = prevOf(d);
    if (!toFetch.has(d.chittorgarhId)) { if (prev) records.push(prev); continue; }
    try {
      const html = await getText(ctx.fetch, d.url, { headers });
      records.push({ source: "chittorgarh", name: d.name, fetchedAt, fields: parseChittorgarhDetail(html, d.url, ctx.now), ref: { chittorgarhId: d.chittorgarhId, url: d.url, polledAt: fetchedAt } });
    } catch (e) {
      warnings.push(`${d.name}: ${(e as Error).message}`);
      if (prev) records.push(prev);
      if (e instanceof BudgetExceeded) break;
    }
  }
  return { records, warnings };
}
