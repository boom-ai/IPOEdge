import { BROWSER_UA, MAX_NSE_DETAIL } from "../config";
import { addDays, istDate, parseDate, parseDateRange, parseIstDateTime } from "../util/dates";
import type { Exchange, Fields, SourceRecord, SourceResult, SubCategoryCode, Subscription, SubscriptionCategory, SubscriptionSource } from "../types";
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
    // The current-issue feed also lists debt issues (NCDs: series DEBT / segment Debt); they are not IPOs.
    if (/^(DEBT|GS|TB|SG)$/.test(series) || /^debt$/i.test(str(first(o, "segment")) ?? "")) continue;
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
      // "issueSize" is a share count (NOT crore); parseCrore refuses it, so this stays null unless NSE adds a Cr figure.
      issueSizeCr: parseCrore(str(first(o, "issueSize"))),
    };
    // Total row. "...cons" keys are the consolidated (NSE + BSE) figures; plain keys are NSE-only.
    const consTimes = parseNumber(first(o, "noOfTotalMeantcons"));
    const nseTimes = parseNumber(first(o, "noOfTime", "noOfTimes", "subscriptionTimes"));
    const times = consTimes ?? nseTimes;
    if (times !== null) {
      const cons = consTimes !== null;
      const offered = parseNumber(first(o, cons ? "noOfShareOfferedcons" : "noOfSharesOffered", "noOfSharesOffered"));
      const bid = parseNumber(first(o, cons ? "noOfSharesBidcons" : "noOfsharesBid", "noOfsharesBid"));
      fields.subscription = {
        total: round2(times), updatedAt: fetchedAt, source: cons ? "COMBINED" : "NSE",
        categories: [{ category: "TOTAL", times: round2(times), sharesOffered: offered, sharesBid: bid, applications: null, amountCr: null }],
      };
    }
    out.push({ source: "nse", name, fetchedAt, fields, ref: { ...(symbol ? { symbol } : {}), series: series || (isSme ? "SME" : "EQ") } });
  }
  return out;
}

const LEGAL_SUFFIX = "(?:Limited|Ltd\\.?|LLP|Pvt\\.?\\s*Ltd\\.?|Private\\s+Limited|Inc\\.?)";
/** "A Limited, B Private Limited and C Limited" -> ["A Limited","B Private Limited","C Limited"] (names may contain "and"). */
export function splitCompanyList(text: string | null): string[] {
  if (!text) return [];
  const t = text.replace(/\s+/g, " ").trim();
  const parts = t.split(new RegExp(`(?<=${LEGAL_SUFFIX})\\s*(?:,\\s*(?:and\\s+)?|\\s+and\\s+)`, "i"));
  return parts.map((p) => p.trim().replace(/[.,;]+$/g, "")).filter(Boolean);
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

const UNIT_TO_CR: Record<string, number> = { crore: 1, cr: 1, million: 0.1, billion: 100, lakh: 0.01, lakhs: 0.01 };
function amountCr(text: string, re: RegExp): number | null {
  const m = text.match(re);
  if (!m) return null;
  const n = parseNumber(m[1]);
  const unit = UNIT_TO_CR[m[2].toLowerCase()];
  return n !== null && unit !== undefined ? round2(n * unit) : null;
}
const sharesOf = (text: string, re: RegExp): number | null => { const m = text.match(re); return m ? parseNumber(m[1]) : null; };

/**
 * NSE's "Issue Size" label is prose ("Fresh issue aggregating up to Rs. 7,500 million and Offer for Sale of up to
 * 57,234,563 Equity Shares ... Anchor Investor Portion of 3,42,47,291 Equity Shares"). Amounts in Rs. are converted exactly;
 * a share count is converted at the UPPER price-band price (a derived figure, flagged in docs/DATA_SOURCES.md).
 */
export function parseNseIssueSize(text: string | null, priceHigh: number | null): { freshIssueCr: number | null; ofsCr: number | null; issueSizeCr: number | null; anchorShares: number | null } {
  const none = { freshIssueCr: null, ofsCr: null, issueSizeCr: null, anchorShares: null };
  if (!text) return none;
  const AMT = "Rs\\.?\\s*([\\d,]+(?:\\.\\d+)?)\\s*(million|crore|cr|lakhs?|billion)";
  let fresh = amountCr(text, new RegExp(`fresh\\s+issue[^.]*?${AMT}`, "i"));
  if (fresh === null) {
    const n = sharesOf(text, /fresh\s+issue\s+of\s+(?:up\s*to\s+)?([\d,]+)\s+equity\s+shares/i);
    if (n !== null && priceHigh) fresh = round2((n * priceHigh) / 1e7);
  }
  // OFS: prefer the share count adjacent to the phrase; a Rs. amount only when it directly follows it
  // (a later "Eligible Employee Reservation ... Rs. 100 million" must not be mistaken for the OFS size).
  let ofs: number | null = null;
  const ofsShares = sharesOf(text, /offer\s+for\s+sale\s+of\s+(?:up\s*to\s+)?([\d,]+)\s+equity\s+shares/i);
  if (ofsShares !== null && priceHigh) ofs = round2((ofsShares * priceHigh) / 1e7);
  if (ofs === null) ofs = amountCr(text, new RegExp(`offer\\s+for\\s+sale\\s+(?:of\\s+)?(?:aggregating\\s+)?(?:up\\s*to\\s+)?${AMT}`, "i"));
  const anchorShares = sharesOf(text, /anchor\s+investor\s+portion\s+of\s+([\d,]+)\s+equity\s+shares/i);
  const total = fresh !== null || ofs !== null ? round2((fresh ?? 0) + (ofs ?? 0)) : null;
  return { freshIssueCr: fresh, ofsCr: ofs, issueSizeCr: total, anchorShares };
}

/** The label/value rows of ipo-detail (issueInfo.dataList); falls back to a generic walk for unknown shapes. */
function detailLabels(json: unknown): Map<string, string> {
  const list = isObj(json) && isObj(json.issueInfo) && Array.isArray(json.issueInfo.dataList) ? json.issueInfo.dataList : null;
  if (!list) return collectLabelValues(json);
  const m = new Map<string, string>();
  for (const row of list) {
    if (!isObj(row)) continue;
    const t = str(row.title), v = str(row.value);
    if (t && v !== null) m.set(t.toLowerCase(), v.replace(/^"|"$/g, "").trim());
  }
  return m;
}

/** ipo-detail?symbol=X&series=Y */
export function parseNseDetail(json: unknown, now: Date, fetchedAt: string): Fields {
  const m = detailLabels(json);
  const f: Fields = {};
  const [pOpen, pClose] = parseDateRange(lv(m, /^issue\s*period/), now);
  f.openDate = pOpen ?? parseDate(lv(m, /^(issue\s*)?(start|open)/), now);
  f.closeDate = pClose ?? parseDate(lv(m, /^(issue\s*)?(end|close)/), now);
  const band = parsePriceBand(lv(m, /^price\s*(band|range)|^issue\s*price$/));
  f.priceBandLow = band.low; f.priceBandHigh = band.high;
  f.lotSize = parseNumber(lv(m, /^bid\s*lot|^market\s*lot|^lot\s*size|^minimum\s*order\s*quantity/));
  f.faceValue = parseNumber(lv(m, /^face\s*value/));
  f.allotmentDate = parseDate(lv(m, /^(date of )?(basis of )?allotment/), now);
  f.refundDate = parseDate(lv(m, /^(date of )?(initiation of )?refund/), now);
  f.creditDate = parseDate(lv(m, /^(date of )?credit/), now);
  f.listingDate = parseDate(lv(m, /^listing\s*date|^listing$|^date\s*of\s*listing/), now);
  const size = parseNseIssueSize(lv(m, /^issue\s*size/), band.high);
  f.issueSizeCr = parseCrore(lv(m, /^issue\s*size/)) ?? size.issueSizeCr;
  f.freshIssueCr = size.freshIssueCr; f.ofsCr = size.ofsCr;
  const symbol = lv(m, /^symbol$/);
  if (symbol) f.symbol = symbol;
  const reg = lv(m, /^name of the registrar/);
  if (reg) f.registrarName = reg;
  const lms = splitCompanyList(lv(m, /^book running lead managers?|^lead managers?/));
  if (lms.length) f.leadManagers = lms;
  const rhp = lv(m, /^red herring prospectus$/);
  if (rhp && /^https?:\/\//i.test(rhp)) f.rhpUrl = rhp;
  const drhp = lv(m, /^draft red herring prospectus$/);
  if (drhp && /^https?:\/\//i.test(drhp)) f.drhpUrl = drhp;
  return stripUndefinedNull(f);
}

function stripUndefinedNull(f: Fields): Fields {
  const out: Fields = {};
  for (const [k, v] of Object.entries(f)) if (v !== null && v !== undefined) (out as Record<string, unknown>)[k] = v;
  return out;
}

// ---------------------------------------------------------------------------
// Subscription by category (ipo-detail.activeCat / ipo-detail.bidDetails / ipo-bid-details)
// ---------------------------------------------------------------------------
type ScalarKey = "total" | "qib" | "nii" | "bnii" | "snii" | "retail" | "employee" | "shareholder" | "policyholder";
const CAT_SCALAR: Partial<Record<SubCategoryCode, ScalarKey>> = {
  TOTAL: "total", QIB: "qib", NII: "nii", BNII: "bnii", SNII: "snii", RETAIL: "retail",
  EMPLOYEE: "employee", SHAREHOLDER: "shareholder", POLICYHOLDER: "policyholder",
};

/** Maps an NSE category label to the contract category. Rows that are sub-splits (FII, cut-off, corporates, ...) -> null. */
export function nseCategory(label: string, srNo: string | null): SubCategoryCode | null {
  const sr = (srNo ?? "").trim();
  if (sr && !/^\d+(\.\d+)?$/.test(sr)) return null;           // "1(a)", "2.1(b)", "3(a)" are sub-splits
  const l = label.toLowerCase();
  if (/^total\b/.test(l)) return "TOTAL";
  if (/anchor/.test(l)) return "ANCHOR";
  if (/qualified|\bqibs?\b/.test(l)) return "QIB";
  if (/non[\s-]*institutional/.test(l)) {
    if (/more than ten lakh|above\s*(rs\.?|₹)?\s*10\s*l|>\s*10\s*l/.test(l)) return "BNII";
    if (/two lakh|2\s*lakh|upto ten lakh|up to ten lakh/.test(l)) return "SNII";
    return "NII";
  }
  if (/retail|\brii/.test(l)) return "RETAIL";
  if (/employee/.test(l)) return "EMPLOYEE";
  if (/shareholder/.test(l)) return "SHAREHOLDER";
  if (/policy\s*holder/.test(l)) return "POLICYHOLDER";
  return null;
}

function rowsToSubscription(rows: Obj[], fetchedAt: string, updatedAt: string | null, source: SubscriptionSource): Partial<Subscription> | null {
  const sub: Partial<Subscription> = {};
  const cats: SubscriptionCategory[] = [];
  for (const r of rows) {
    const label = str(first(r, "category", "investorCategory", "clientCategory"));
    if (!label || label === "Category") continue;
    const code = nseCategory(label, str(first(r, "srNo")));
    if (!code || cats.some((c) => c.category === code)) continue;
    let offered = parseNumber(first(r, "noOfSharesOffered", "noOfShareOffered", "noOfShareOfferedcons", "sharesOffered"));
    if (offered !== null && offered <= 0) offered = null;    // SME issues publish "0" here: the quota is unknown, not zero
    const bid = parseNumber(first(r, "noOfsharesBid", "noOfSharesBid", "noOfshareBid", "sharesBid"));
    let times = parseNumber(first(r, "noOfTime", "noOfTimes", "noOfTotalMeant", "subscriptionTimes", "times"));
    if (times === 0 && offered === null) times = null;       // "0.00" placeholder without a quota
    if (times === null && offered && offered > 0 && bid !== null) times = bid / offered;
    const apps = parseNumber(first(r, "noOfApplications", "applications", "noOfApplication", "noofapplication", "noOfapplication"));
    if (times === null && offered === null && bid === null) continue;
    const cat: SubscriptionCategory = {
      category: code, times: times === null ? null : round2(times), sharesOffered: offered, sharesBid: bid, applications: apps, amountCr: null,
    };
    cats.push(cat);
    const k = CAT_SCALAR[code];
    if (k && cat.times !== null) sub[k] = cat.times;
    if (code === "TOTAL" && apps !== null) sub.applications = apps;
  }
  if (!cats.length) return null;
  sub.categories = cats;
  sub.updatedAt = updatedAt ?? fetchedAt;
  sub.source = source;
  return sub;
}

/** "Updated as on 11-Dec-2026 15:08:05 hrs" -> UTC instant (IST wall clock). */
function nseUpdateTime(v: unknown, now: Date): string | null {
  return typeof v === "string" ? parseIstDateTime(v.replace(/^updated as on\s*/i, ""), now) : null;
}

/**
 * Subscription by category. Accepts the whole ipo-detail JSON (uses `activeCat` = NSE+BSE consolidated, else `bidDetails` =
 * NSE only) or the ipo-bid-details JSON ({data:[...], updateTime}; NSE only).
 */
export function parseNseBidDetails(json: unknown, fetchedAt: string): Partial<Subscription> | null {
  if (!isObj(json)) return null;
  const now = new Date(fetchedAt);
  const rowsOf = (v: unknown): Obj[] => (Array.isArray(v) ? v.filter(isObj) : []);
  const ac = isObj(json.activeCat) ? json.activeCat : null;
  if (ac) {
    const s = rowsToSubscription(rowsOf(ac.dataList), fetchedAt, nseUpdateTime(ac.updateTime, now), "COMBINED");
    if (s) return s;
  }
  const nseRows = rowsOf(json.bidDetails).length ? rowsOf(json.bidDetails) : rowsOf(json.data);
  if (nseRows.length) {
    const s = rowsToSubscription(nseRows, fetchedAt, nseUpdateTime(json.updateTime, now), "NSE");
    if (s) return s;
  }
  // legacy / unknown layouts: find any array of {category,...} rows
  const rows: Obj[] = [];
  const visit = (x: unknown) => {
    if (Array.isArray(x)) {
      if (x.length && x.every(isObj) && x.some((r) => first(r as Obj, "category", "investorCategory", "clientCategory") !== undefined)) rows.push(...(x as Obj[]));
      else x.forEach(visit);
    } else if (isObj(x)) Object.values(x).forEach(visit);
  };
  visit(json);
  return rows.length ? rowsToSubscription(rows, fetchedAt, null, "NSE") : null;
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
  // The home page often answers 403 without cookies from cloud servers while the JSON endpoints work, so cookies are optional.
  let cookies: string[] = [];
  try {
    cookies = setCookies(await fetchWithTimeout(ctx.fetch, BASE + "/", {
      headers: { ...NSE_HEADERS, Accept: "text/html,application/xhtml+xml,*/*;q=0.8" },
    }));
  } catch (e) { if (e instanceof BudgetExceeded) throw e; }
  return cookies.length ? { ...NSE_HEADERS, Cookie: cookies.join("; ") } : { ...NSE_HEADERS };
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
