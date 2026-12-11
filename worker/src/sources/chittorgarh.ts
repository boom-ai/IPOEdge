import { BROWSER_UA, CHITTORGARH_REFRESH_HOURS, MAX_CHITTORGARH_DETAIL } from "../config";
import type { Exchange, FinancialRow, Fields, Kpis, LotRow, ReservationRow, SourceRecord, SourceResult } from "../types";
import { BudgetExceeded, getText, type SourceCtx } from "../util/http";
import { absUrl, attr, parseTables, stripTags, type Row } from "../util/html";
import { parseDate, parseDateRange } from "../util/dates";
import { parseAggCrore, parseCrore, parseNumber, parsePriceBand } from "../util/num";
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
    if (r.length === 2 && r[0].text && r[1].text) {
      const k = r[0].text.toLowerCase().replace(/[:\s]+$/g, "");
      if (!map.has(k)) map.set(k, r[1].text);
    }
  }
  return map;
};
const lv = (m: Map<string, string>, ...res: RegExp[]) => {
  for (const re of res) for (const [k, v] of m) if (re.test(k)) return v;
  return null;
};

/** Split the page into <h2> sections: [{ title, html }]. Real pages use <h2 class="section-title">Title</h2>. */
export function h2Sections(html: string): { title: string; html: string }[] {
  const out: { title: string; html: string }[] = [];
  const re = /<h2\b[^>]*>([\s\S]*?)<\/h2>/gi;
  const hits = [...html.matchAll(re)];
  hits.forEach((m, i) => {
    const start = (m.index ?? 0) + m[0].length;
    const end = i + 1 < hits.length ? hits[i + 1].index ?? html.length : html.length;
    out.push({ title: stripTags(m[1]), html: html.slice(start, end) });
  });
  return out;
}
const sectionOf = (secs: { title: string; html: string }[], re: RegExp) => secs.find((x) => re.test(x.title))?.html ?? null;

function parseLots(tables: Row[][]): LotRow[] {
  const lots: LotRow[] = [];
  for (const rows of tables) for (const r of rows) {
    if (r.length < 4) continue;
    if (!rows[0]?.some((c) => /^lots?$/i.test(c.text)) || !/^application/i.test(rows[0][0]?.text ?? "")) continue;   // the lot table only
    const label = r[0].text;
    let category: LotRow["category"] | null = null;
    if (/^(retail|individual)/i.test(label)) category = "RETAIL";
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

/**
 * Two layouts exist.
 *  Before the price band: "Investor Category | Shares" with prose ("Not less than 35% of the Offer").
 *  After: "Investor Category | Shares | % of Net Issue | % of Total Issue | Max Allottees" with sub-rows ("− Anchor Investor").
 * Percent = % of net issue when given, else % of total issue.
 */
function parseReservation(tables: Row[][]): ReservationRow[] {
  const out: ReservationRow[] = [];
  const pct = (t: string | undefined): number | null => { const m = t?.match(/(\d+(?:\.\d+)?)\s*%/); return m ? Number(m[1]) : null; };
  for (const rows of tables) {
    const head = rows[0]?.map((c) => c.text.toLowerCase()) ?? [];
    if (!/investor category/.test(head[0] ?? "")) continue;
    const net = head.findIndex((h) => /% of net/.test(h)), tot = head.findIndex((h) => /% of total/.test(h));
    for (const r of rows.slice(1)) {
      let cells = r.map((c) => c.text);
      if (cells.length < 2) continue;
      // a malformed row: "sNII 57,07,882 | | 4.98% | 3,545" (label and shares fused, one cell short)
      if (tot >= 0 && cells.length === head.length - 1) { const mm = cells[0].match(/^(.*?)\s+([\d,]{4,})$/); if (mm) cells = [mm[1], mm[2], ...cells.slice(1)]; }
      const category = cells[0].replace(/^[−–—\-\s]+/, "").replace(/\s*shares\s*offered/i, "").trim();
      if (!category || /^total$/i.test(category) || /^preferential/i.test(category)) continue;
      const value = net >= 0 || tot >= 0 ? (pct(cells[net]) ?? pct(cells[tot])) : pct(cells[1]);
      if (value === null) continue;
      out.push({ category, percent: value });
    }
  }
  return out;
}

function parseFinancials(tables: Row[][]): FinancialRow[] {
  for (const rows of tables) {
    const head = rows[0]?.map((c) => c.text.toLowerCase()) ?? [];
    if (!head[0]?.includes("period ended") || head.length < 2) continue;
    const periods = rows[0].slice(1).map((c) => c.text).filter(Boolean);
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

/** First (latest-period) value of each row of a table whose header starts with `head`. */
function firstValues(tables: Row[][], head: RegExp): Map<string, string> {
  const m = new Map<string, string>();
  for (const rows of tables) {
    if (!rows[0] || !head.test(rows[0][0]?.text ?? "")) continue;
    for (const r of rows.slice(1)) if (r.length >= 2 && r[0].text) { const v = r.slice(1).map((c) => c.text).find((t) => /\d/.test(t)); if (v) m.set(r[0].text.toLowerCase(), v); }
  }
  return m;
}

function parseKpis(tables: Row[][]): Partial<Kpis> {
  const k: Partial<Kpis> = {};
  const kp = firstValues(tables, /^kpi$/i);
  const val = firstValues(tables, /^valuation metric/i);
  const g = (m: Map<string, string>, re: RegExp) => { for (const [key, v] of m) if (re.test(key)) return parseNumber(v); return null; };
  const roe = g(kp, /^roe\b/); if (roe !== null) k.roePercent = roe;
  const roce = g(kp, /^roce\b/); if (roce !== null) k.rocePercent = roce;
  const de = g(kp, /debt\s*\/\s*equity|debt to equity/); if (de !== null) k.debtToEquity = de;
  const pm = g(kp, /pat\s*margin/); if (pm !== null) k.patMarginPercent = pm;
  // Valuation table: "P/E (x) | <pre IPO> | <post IPO>" -> post-IPO is the last number.
  for (const rows of tables) {
    if (!/^valuation metric/i.test(rows[0]?.[0]?.text ?? "")) continue;
    const pe = rows.find((r) => /^p\/e/i.test(r[0].text));
    if (pe && pe.length >= 3) { const post = parseNumber(pe[pe.length - 1].text); if (post !== null) k.pePost = post; }
  }
  void val;
  return k;
}

const listItems = (html: string | null): string[] => (html ? [...html.matchAll(/<li[^>]*>([\s\S]*?)<\/li>/gi)].map((x) => stripTags(x[1])).filter(Boolean) : []);

/** The business description: leading prose blocks of #ipoSummary (bullet lists and "strengths" headings excluded). */
function parseAbout(html: string): string | null {
  const i = html.search(/id="ipoSummary"/i);
  if (i < 0) return null;
  let seg = html.slice(i);
  const end = seg.search(/<div[^>]*float-end|id="anchorReadText"/i);
  if (end > 0) seg = seg.slice(0, end);
  seg = seg.replace(/^[^>]*>/, "").replace(/<ul[\s\S]*?<\/ul>/gi, "<hr>").replace(/<ol[\s\S]*?<\/ol>/gi, "<hr>");
  const blocks = seg.split(/<hr>|<\/div>|<\/p>/i).map((b) => stripTags(b)).filter((b) => b.length > 40 && !/:$/.test(b));   // blocks ending in ":" introduce a bullet list we dropped
  const picked: string[] = [];
  let len = 0;
  for (const b of blocks) { if (len + b.length > 1500 && picked.length) break; picked.push(b); len += b.length; }
  return picked.length ? picked.join("\n\n") : null;
}

/** "Company Promoters: A, B and C." -> ["A","B","C"] */
function parsePromoters(html: string): string[] {
  const m = html.match(/<b>\s*Company Promoters:?\s*<\/b>([\s\S]*?)<\/p>/i);
  if (!m) return [];
  const t = stripTags(m[1]).replace(/\.\s*$/, "");
  return t.split(/\s*,\s*|\s+and\s+/i).map((x) => x.trim()).filter(Boolean);
}

/** IPO Timetable list items: <li><span>IPO Open</span><span class="text-end">Thu, Dec 17, 2026</span></li> */
function parseTimetable(sectionHtml: string | null, now: Date): Record<string, string | null> {
  const out: Record<string, string | null> = {};
  if (!sectionHtml) return out;
  for (const li of sectionHtml.matchAll(/<li\b[^>]*>([\s\S]*?)<\/li>/gi)) {
    const spans = [...li[1].matchAll(/<span\b[^>]*>([\s\S]*?)<\/span>/gi)].map((x) => stripTags(x[1]));
    // spans nest (keyword-popup wrapper); label = first non-empty, value = last
    const label = spans.find((x) => x) ?? "";
    const value = spans[spans.length - 1];
    if (label && value && value !== label) out[label.toLowerCase()] = parseDate(value, now);
  }
  return out;
}

/** Parse one chittorgarh IPO page (server-rendered Next.js HTML; structure verified against real captures, see test/fixtures/real). */
export function parseChittorgarhDetail(html: string, pageUrl: string, now: Date): Fields {
  const tables = parseTables(html);
  const m = labelMap(tables);
  const secs = h2Sections(html);
  const f: Fields = {};

  const [open, close] = parseDateRange(lv(m, /^ipo date|^issue date|^ipo open/), now);
  const tt = parseTimetable(sectionOf(secs, /timetable/i), now);
  f.openDate = open ?? tt["ipo open"] ?? null; f.closeDate = close ?? tt["ipo close"] ?? null;
  f.listingDate = tt["listing"] ?? parseDate(lv(m, /^listing date|tentative listing/), now);
  f.allotmentDate = tt["allotment"] ?? parseDate(lv(m, /basis of allotment|tentative allotment/), now);
  f.refundDate = tt["refund"] ?? parseDate(lv(m, /initiation of refunds/), now);
  f.creditDate = tt["credit of shares"] ?? parseDate(lv(m, /credit of shares/), now);
  f.faceValue = parseNumber(lv(m, /^face value/));
  const band = parsePriceBand(lv(m, /^price band|^issue price/));
  f.priceBandLow = band.low; f.priceBandHigh = band.high;
  const lot = lv(m, /^lot size/);
  f.lotSize = lot ? parseNumber(lot) : null;
  const listAt = (lv(m, /^listing at/) ?? "").toUpperCase();
  const sme = /SME|EMERGE/.test(listAt) || /\bSME IPO\b/i.test(stripTags(html.match(/What is the [^?]*\?<\/[^>]+>[\s\S]{0,400}/i)?.[0] ?? ""));
  if (listAt) {
    const ex: Exchange[] = [];
    if (/BSE/.test(listAt)) ex.push(sme ? "BSE_SME" : "BSE");
    if (/NSE/.test(listAt)) ex.push(sme ? "NSE_EMERGE" : "NSE");
    if (ex.length) f.exchanges = ex;
    f.type = sme ? "SME" : "MAINBOARD";
  }
  f.issueSizeCr = parseAggCrore(lv(m, /^total issue size/)) ?? parseAggCrore(lv(m, /^issue size/));
  f.freshIssueCr = parseAggCrore(lv(m, /^fresh issue/));
  f.ofsCr = parseAggCrore(lv(m, /^offer for sale/));
  // header stat card: "Market Cap*  ₹1,225.11 Cr* on Upper Price"
  const mc = html.match(/Market Cap(?:<sup>\*<\/sup>|\*)?<\/p>\s*<div[^>]*>\s*<span>([^<]*)/i);
  f.marketCapCr = parseCrore(mc?.[1] ?? null) ?? parseCrore(lv(m, /market cap/));

  // registrar
  const reg = html.match(/class="registrar-name"[^>]*>([^<]{3,120})</i) ?? html.match(/<a[^>]*class="[^"]*registrar-name[^"]*"[^>]*>([^<]{3,120})</i);
  if (reg) f.registrarName = stripTags(reg[1]);
  else { const r2 = lv(m, /^registrar/); if (r2) f.registrarName = r2; }

  // logo: og:image (the per-IPO logo under /images/ipo/), else the page <img> carrying the IPO logo
  const og = html.match(/<meta[^>]+property="og:image"[^>]+content="([^"]+)"/i)?.[1];
  if (og && /\/images\/ipo\/.+-logo/i.test(og)) f.logoUrl = absUrl(og, BASE);
  else for (const t of html.matchAll(/<img\b[^>]*>/gi)) {
    const src = attr(t[0], "src") ?? attr(t[0], "data-src");
    if (src && /\/images\/ipo\/[^"']+-logo\.(png|jpe?g|webp|svg)/i.test(src) && !/prostocks|small/i.test(src)) { f.logoUrl = absUrl(src, BASE); break; }
  }

  f.lots = parseLots(tables);
  f.reservation = parseReservation(tables);
  f.financials = parseFinancials(tables);
  f.kpis = parseKpis(tables);
  f.leadManagers = listItems(sectionOf(secs, /lead manager/i)?.match(/<ol\b[\s\S]*?<\/ol>/i)?.[0] ?? null);
  const obj = sectionOf(secs, /objects? of the (?:issue|offer)/i);
  if (obj) {
    const objRows = parseTables(obj).flatMap((t) => t.slice(1)).filter((r) => r.length >= 2 && /^\d+$/.test(r[0].text)).map((r) => r[1].text).filter(Boolean);
    f.objectsOfIssue = objRows;
  }
  f.promoters = parsePromoters(html);
  const about = parseAbout(html);
  if (about) f.about = about;

  // company website: the "Visit Website" link inside the Contact Details card
  const contact = sectionOf(secs, /contact details/i);
  const web = contact?.match(/<a\b[^>]*href\s*=\s*["']([^"']+)["'][^>]*class="[^"]*registrar-website|<a\b[^>]*class="[^"]*registrar-website[^"]*"[^>]*href\s*=\s*["']([^"']+)["']/i);
  const webHref = web?.[1] ?? web?.[2];
  if (webHref) f.website = absUrl(webHref, pageUrl);

  // documents
  for (const a of html.matchAll(/<a\b[^>]*href\s*=\s*["']([^"']+)["'][^>]*>([\s\S]*?)<\/a>/gi)) {
    const text = stripTags(a[2]);
    if (/^rhp\b/i.test(text) && !f.rhpUrl) f.rhpUrl = absUrl(a[1], pageUrl);
    else if (/^drhp\b/i.test(text) && !f.drhpUrl) f.drhpUrl = absUrl(a[1], pageUrl);
  }

  // "IPO Anchor Investors" block (shown from the anchor day): Bid Date | Shares Offered | Anchor Portion (₹ Cr.)
  const anchorDate = parseDate(lv(m, /^bid date$/), now) ?? tt["anchor investors bidding"] ?? parseDate(lv(m, /^anchor.*(date|bidding)/), now);
  const anchorAmt = parseNumber(lv(m, /^anchor portion/)) ?? parseAggCrore(lv(m, /anchor.*(size|amount|portion)/));
  if (anchorDate || anchorAmt !== null) f.anchor = { date: anchorDate, amountCr: anchorAmt };

  const refs = parseChittorgarhRefs(html);
  if (refs.nseSymbol) f.symbol = refs.nseSymbol;

  const out: Fields = {};
  for (const [k, v] of Object.entries(f)) {
    if (v === null || v === undefined) continue;
    if (Array.isArray(v) && v.length === 0) continue;
    if (typeof v === "object" && !Array.isArray(v) && Object.keys(v).length === 0) continue;
    (out as Record<string, unknown>)[k] = v;
  }
  return out;
}

/** "BSE Script Code / NSE Symbol | 545049 / TMCINDIA" and "ISIN | INE1EKW01013" (present once the issue has listed). */
export function parseChittorgarhRefs(html: string): { bseCode: string | null; nseSymbol: string | null; isin: string | null } {
  const m = labelMap(parseTables(html));
  const codes = lv(m, /^bse script code/)?.match(/^\s*(\d{5,6})?\s*\/?\s*([A-Z0-9&\-]{2,20})?\s*$/);
  const sym = codes?.[2] ?? null;
  const isin = lv(m, /^isin$/)?.match(/\bIN[A-Z0-9]{10}\b/)?.[0] ?? null;
  return { bseCode: codes?.[1] ?? null, nseSymbol: sym && !/^\d+$/.test(sym) ? sym : null, isin };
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
