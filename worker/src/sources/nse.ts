import { BROWSER_UA, MAX_NSE_DETAIL } from "../config";
import { addDays, istDate, parseDate, parseDateRange } from "../util/dates";
import type { Exchange, Fields, SourceRecord, SourceResult, Subscription } from "../types";
import { BudgetExceeded, getJson, fetchWithTimeout, setCookies, type SourceCtx } from "../util/http";
import { parseCrore, parseNumber, parsePriceBand, round2 } from "../util/num";
import { cleanDisplayName } from "../util/names";

const BASE = "https://www.nseindia.com";

// ---------------------------------------------------------------------------
// Pure parsers (reconstructed from memory of the NSE JSON; see docs/DATA_SOURCES.md for fragility notes)
// ---------------------------------------------------------------------------
type Obj = Record<string, unknown>;
const isObj = (x: unknown): x is Obj => typeof x === "object" && x !== null && !Array.isArray(x);
const str = (v: unknown): string | null => (typeof v === "string" ? v.trim() || null : typeof v === "number" ? String(v) : null);
function first(o: Obj, ...keys: string[]): unknown {
  for (const k of keys) if (o[k] !== undefined && o[k] !== null && o[k] !== "") return o[k];
  return undefined;
}

function listFrom(json: unknown): Obj[] {
  if (Array.isArray(json)) return json.filter(isObj);
  if (isObj(json)) {
    for (const k of ["data", "issues", "records", "result"]) {
      const v = json[k];
      if (Array.isArray(v)) return v.filter(isObj);
    }
  }
  return [];
}

/** Shared by all-upcoming-issues and ipo-current-issue. */
export function parseNseIssueList(json: unknown, now: Date, fetchedAt: string): SourceRecord[] {
  const out: SourceRecord[] = [];
  for (const o of listFrom(json)) {
    const rawName = str(first(o, "companyName", "company", "name", "issuerName"));
    if (!rawName) continue;
    const series = (str(first(o, "series")) ?? "").toUpperCase();
    const symbol = str(first(o, "symbol"));
    const isSme = series === "SME" || series === "SM" || /\bsme\b/i.test(str(first(o, "issueType", "category")) ?? "") || /\bsme\b/i.test(rawName);
    const { name } = cleanDisplayName(rawName);
    let openDate = parseDate(str(first(o, "issueStartDate", "startDate", "openDate")), now);
    let closeDate = parseDate(str(first(o, "issueEndDate", "endDate", "closeDate")), now);
    if (!openDate && !closeDate) {
      const [a, b] = parseDateRange(str(first(o, "issuePeriod")), now); openDate = a; closeDate = b;
    }
    const band = parsePriceBand(str(first(o, "issuePrice", "priceBand")));
    const lot = parseNumber(first(o, "lotSize", "marketLot", "minOrderQty"));
    const fields: Fields = {
      symbol,
      type: isSme ? "SME" : "MAINBOARD",
      exchanges: [(isSme ? "NSE_EMERGE" : "NSE") as Exchange],
      openDate, closeDate,
      priceBandLow: band.low, priceBandHigh: band.high,
      lotSize: lot,
      issueSizeCr: parseCrore(str(first(o, "issueSize"))),
    };
    const times = parseNumber(first(o, "noOfTime", "noOfTimes", "subscriptionTimes"));
    if (times !== null) fields.subscription = { total: round2(times), updatedAt: fetchedAt };
    out.push({ source: "nse", name, fetchedAt, fields, ref: { ...(symbol ? { symbol } : {}), series: series || (isSme ? "SME" : "EQ") } });
  }
  return out;
}

/** Walk any JSON and collect {label -> value} for {title|label|name|key|heading: ..., value|data: ...} pairs. */
export function collectLabelValues(json: unknown, into: Map<string, string> = new Map()): Map<string, string> {
  const visit = (x: unknown) => {
    if (Array.isArray(x)) { x.forEach(visit); return; }
    if (!isObj(x)) return;
    const label = str(first(x, "title", "label", "heading", "key", "fieldName", "name"));
    const value = str(first(x, "value", "data", "val"));
    if (label && value !== null && typeof first(x, "value", "data", "val") !== "object") into.set(label.toLowerCase(), value);
    for (const [k, v] of Object.entries(x)) {
      if (typeof v === "string" || typeof v === "number") into.set(k.toLowerCase(), String(v));
      else visit(v);
    }
  };
  visit(json);
  return into;
}

function lv(m: Map<string, string>, ...needles: RegExp[]): string | null {
  for (const re of needles) for (const [k, v] of m) if (re.test(k)) return v;
  return null;
}

/** ipo-detail?symbol=X&series=Y */
export function parseNseDetail(json: unknown, now: Date, fetchedAt: string): Fields {
  const m = collectLabelValues(json);
  const f: Fields = {};
  const [pOpen, pClose] = parseDateRange(lv(m, /issue\s*period/), now);
  f.openDate = pOpen ?? parseDate(lv(m, /^(issue\s*)?(start|open)/), now);
  f.closeDate = pClose ?? parseDate(lv(m, /^(issue\s*)?(end|close)/), now);
  const band = parsePriceBand(lv(m, /price\s*band|issue\s*price/));
  f.priceBandLow = band.low; f.priceBandHigh = band.high;
  f.lotSize = parseNumber(lv(m, /market\s*lot|lot\s*size|minimum\s*order\s*quantity|min.*order.*qty/));
  f.faceValue = parseNumber(lv(m, /face\s*value/));
  f.allotmentDate = parseDate(lv(m, /(basis\s*of\s*)?allotment/), now);
  f.refundDate = parseDate(lv(m, /refund/), now);
  f.creditDate = parseDate(lv(m, /credit/), now);
  f.listingDate = parseDate(lv(m, /listing\s*date|^listing$|date\s*of\s*listing/), now);
  const size = lv(m, /issue\s*size/);
  f.issueSizeCr = parseCrore(size);
  return stripUndefinedNull(f);
}

function stripUndefinedNull(f: Fields): Fields {
  const out: Fields = {};
  for (const [k, v] of Object.entries(f)) if (v !== null && v !== undefined) (out as Record<string, unknown>)[k] = v;
  return out;
}

const BID_CATEGORIES: [RegExp, keyof Subscription][] = [
  [/qualified|\bqib\b/i, "qib"],
  [/retail|\brii\b/i, "retail"],
  [/employee/i, "employee"],
  [/shareholder/i, "shareholder"],
  [/(above|more than|>)\s*(rs\.?|₹)?\s*10\s*(lakh|l)|b-?nii|bnii/i, "bnii"],
  [/(up\s*to|below|<)\s*(rs\.?|₹)?\s*10\s*(lakh|l)|s-?nii|snii/i, "snii"],
  [/non[\s-]*institutional|\bnii\b/i, "nii"],
  [/^total|total$|\btotal\b/i, "total"],
];

/** Bid details (rows with category / shares offered / shares bid / times). */
export function parseNseBidDetails(json: unknown, fetchedAt: string): Partial<Subscription> | null {
  const rows: Obj[] = [];
  const visit = (x: unknown) => {
    if (Array.isArray(x)) {
      if (x.length && x.every(isObj) && x.some((r) => first(r as Obj, "category", "investorCategory", "clientCategory") !== undefined)) rows.push(...(x as Obj[]));
      else x.forEach(visit);
    } else if (isObj(x)) Object.values(x).forEach(visit);
  };
  visit(json);
  if (!rows.length) return null;
  const sub: Partial<Subscription> = {};
  for (const r of rows) {
    const cat = str(first(r, "category", "investorCategory", "clientCategory"));
    if (!cat) continue;
    const key = BID_CATEGORIES.find(([re]) => re.test(cat))?.[1];
    if (!key || key === "byDay" || key === "updatedAt" || key === "applications") continue;
    let times = parseNumber(first(r, "noOfTimes", "noOfTime", "subscriptionTimes", "times"));
    if (times === null) {
      const offered = parseNumber(first(r, "noOfShareOffered", "noOfSharesOffered", "sharesOffered"));
      const bid = parseNumber(first(r, "noOfSharesBid", "noOfsharesBid", "sharesBid"));
      if (offered && offered > 0 && bid !== null) times = bid / offered;
    }
    if (times !== null) (sub as Record<string, unknown>)[key] = round2(times);
    const apps = parseNumber(first(r, "noOfApplications", "applications", "noOfApplication"));
    if (apps !== null && key === "total") sub.applications = apps;
  }
  if (Object.keys(sub).length === 0) return null;
  sub.updatedAt = fetchedAt;
  return sub;
}

// ---------------------------------------------------------------------------
// Fetching
// ---------------------------------------------------------------------------
export const NSE_HEADERS: Record<string, string> = {
  "User-Agent": BROWSER_UA,
  Accept: "application/json, text/plain, */*",
  "Accept-Language": "en-US,en;q=0.9",
  Referer: `${BASE}/market-data/all-upcoming-issues-ipo`,
  Connection: "keep-alive",
};

export async function nseSession(ctx: Pick<SourceCtx, "fetch">): Promise<Record<string, string>> {
  const r = await fetchWithTimeout(ctx.fetch, BASE + "/", {
    headers: { ...NSE_HEADERS, Accept: "text/html,application/xhtml+xml,*/*;q=0.8" },
  });
  const cookies = setCookies(r);
  if (!cookies.length) throw new Error(`NSE handshake returned no cookies (HTTP ${r.status})`);
  return { ...NSE_HEADERS, Cookie: cookies.join("; ") };
}

/** Stage A: the two list endpoints (handshake + 2 calls). */
export async function runNseLists(ctx: SourceCtx): Promise<SourceResult> {
  const fetchedAt = ctx.now.toISOString();
  const headers = await nseSession(ctx);
  const warnings: string[] = [];
  const get = (path: string) => getJson(ctx.fetch, BASE + path, { headers });

  const [upcoming, current] = await Promise.allSettled([
    get("/api/all-upcoming-issues?category=ipo"),
    get("/api/ipo-current-issue"),
  ]);
  if (upcoming.status === "rejected" && current.status === "rejected") throw new Error(`NSE lists failed: ${upcoming.reason}`);
  const records: SourceRecord[] = [];
  const merge = (list: SourceRecord[]) => {
    for (const r of list) {
      const prev = records.find((x) => x.name === r.name);
      if (prev) prev.fields = { ...prev.fields, ...Object.fromEntries(Object.entries(r.fields).filter(([, v]) => v != null)) };
      else records.push(r);
    }
  };
  if (upcoming.status === "fulfilled") merge(parseNseIssueList(upcoming.value, ctx.now, fetchedAt)); else warnings.push(`upcoming: ${upcoming.reason}`);
  if (current.status === "fulfilled") merge(parseNseIssueList(current.value, ctx.now, fetchedAt)); else warnings.push(`current: ${current.reason}`);
  return { records, warnings };
}

/**
 * Which NSE issues deserve a detail/bid lookup this tick: OPEN first, then closed within 3 days (final numbers,
 * allotment dates), then opening within 7 days. Oldest-fetched first inside each group.
 */
export function pickDetailTargets(known: SourceRecord[], previous: SourceRecord[], now: Date, cap: number): SourceRecord[] {
  const today = istDate(now);
  const lastFetch = (r: SourceRecord) => previous.find((p) => p.ref?.symbol === r.ref?.symbol)?.fetchedAt ?? "";
  const scored: { r: SourceRecord; g: number }[] = [];
  for (const r of known) {
    if (r.source !== "nse" || !r.ref?.symbol) continue;
    const { openDate: o, closeDate: c } = r.fields;
    let g = -1;
    if (o && c && o <= today && today <= c) g = 0;
    else if (c && c < today && c >= addDays(today, -3)) g = 1;
    else if (o && o > today && o <= addDays(today, 7)) g = 2;
    if (g >= 0) scored.push({ r, g });
  }
  scored.sort((a, b) => a.g - b.g || lastFetch(a.r).localeCompare(lastFetch(b.r)));
  return scored.slice(0, cap).map((x) => x.r);
}

/** Stage C (part 1): ipo-detail (+ bid details) for selected issues. */
export async function runNseDetails(ctx: SourceCtx): Promise<SourceResult> {
  const fetchedAt = ctx.now.toISOString();
  const targets = pickDetailTargets(ctx.known, ctx.previous, ctx.now, MAX_NSE_DETAIL);
  if (!targets.length) return { records: [], warnings: [] };
  const headers = await nseSession(ctx);
  const get = (path: string) => getJson(ctx.fetch, BASE + path, { headers });
  const warnings: string[] = [];
  const records: SourceRecord[] = [];
  for (const t of targets) {
    const symbol = t.ref!.symbol, series = t.ref!.series ?? "EQ";
    const q = `symbol=${encodeURIComponent(symbol)}&series=${encodeURIComponent(series)}`;
    try {
      const detail = await get(`/api/ipo-detail?${q}`);
      const fields = parseNseDetail(detail, ctx.now, fetchedAt);
      let bids = parseNseBidDetails(detail, fetchedAt);
      if (!bids) {
        try { bids = parseNseBidDetails(await get(`/api/ipo-bid-details?${q}`), fetchedAt); }
        catch (e) { if (e instanceof BudgetExceeded) throw e; /* optional endpoint */ }
      }
      if (bids) fields.subscription = bids;
      records.push({ source: "nsedetail", name: t.name, fetchedAt, fields, ref: { symbol, series } });
    } catch (e) {
      warnings.push(`detail ${symbol}: ${(e as Error).message}`);
      if (e instanceof BudgetExceeded) break;
    }
  }
  if (!records.length && warnings.length) throw new Error(warnings.join("; "));
  return { records, warnings };
}
