import { RETENTION_DAYS } from "./config";
import type {
  Exchange, Fields, FieldKey, IpoDetail, IpoSummary, IpoType, Kpis, Provenance, SourceName, SourceRecord, Subscription,
  SubscriptionByDay, SubscriptionCategory,
} from "./types";
import { addDays, deriveStatus, istDate } from "./util/dates";
import { canonicalKey, namesMatch, slugify, OVERRIDES, type Overrides } from "./util/names";
import { normalizeRegistrar } from "./util/registrar";
import { round2 } from "./util/num";

/** Official exchange data first, then aggregators. */
const DEFAULT_ORDER: SourceName[] = ["nse", "nsedetail", "bse", "nsequote", "chittorgarh", "chsub", "investorgain", "ipowatch", "gmpwala", "ipomaster"];
/** Sources that only know a GMP; they enrich an IPO but never create one. */
const GMP_ONLY: SourceName[] = ["gmpwala", "ipomaster"];
const GMP_MAX_AGE_MS = 3 * 86_400_000;
const FIELD_ORDER: Partial<Record<FieldKey, SourceName[]>> = {
  gmp: ["gmpwala", "ipomaster", "investorgain", "ipowatch"],
  gmpUpdatedAt: ["gmpwala", "ipomaster", "investorgain", "ipowatch"],
  listingPrice: ["nsequote", "nse", "investorgain", "ipowatch", "chittorgarh"],
  currentPrice: ["nsequote", "nse"],
  logoUrl: ["chittorgarh", "ipowatch"],
  registrarName: ["chittorgarh", "nse", "bse"],
  type: ["nse", "nsedetail", "bse", "chittorgarh", "investorgain", "ipowatch"],
};

export const orderFor = (key: FieldKey): SourceName[] => FIELD_ORDER[key] ?? DEFAULT_ORDER;

const present = (v: unknown): boolean =>
  v !== null && v !== undefined && !(Array.isArray(v) && v.length === 0) && !(typeof v === "string" && v === "");

/** Group records of different sources describing the same IPO. Earlier in DEFAULT_ORDER seeds clusters. */
export function clusterRecords(records: SourceRecord[], ov: Overrides = OVERRIDES): SourceRecord[][] {
  const sorted = [...records].sort((a, b) => DEFAULT_ORDER.indexOf(a.source) - DEFAULT_ORDER.indexOf(b.source));
  const clusters: SourceRecord[][] = [];
  for (const r of sorted) {
    const sym = r.fields.symbol ?? r.ref?.symbol;
    let target = clusters.find((c) => c.some((x) => x.source === r.source && canonicalKey(x.name, ov) === canonicalKey(r.name, ov)));
    if (!target) target = clusters.find((c) => c.some((x) => (sym && (x.fields.symbol ?? x.ref?.symbol) === sym) || namesMatch(x.name, r.name, ov)));
    if (target) target.push(r); else clusters.push([r]);
  }
  return clusters;
}

function pick<K extends FieldKey>(cluster: SourceRecord[], key: K): { value: NonNullable<Fields[K]>; rec: SourceRecord } | null {
  const order = orderFor(key);
  const cands = cluster.filter((r) => present(r.fields[key]));
  cands.sort((a, b) => {
    const ia = order.indexOf(a.source), ib = order.indexOf(b.source);
    return (ia < 0 ? 99 : ia) - (ib < 0 ? 99 : ib) || b.fetchedAt.localeCompare(a.fetchedAt);
  });
  // a source not listed in the per-field order is not allowed to supply that field
  const c = cands.find((r) => order.includes(r.source));
  return c ? { value: c.fields[key] as NonNullable<Fields[K]>, rec: c } : null;
}

export function emptySubscription(): Subscription {
  return {
    updatedAt: null, total: null, qib: null, nii: null, bnii: null, snii: null, retail: null, employee: null,
    shareholder: null, policyholder: null, categories: [], byDay: [], applications: null, source: null,
  };
}

export function emptyDetail(): Omit<IpoDetail, "id" | "name" | "status"> {
  return {
    symbol: null, logoUrl: null, type: "MAINBOARD", exchanges: [],
    openDate: null, closeDate: null, allotmentDate: null, refundDate: null, creditDate: null, listingDate: null,
    priceBandLow: null, priceBandHigh: null, lotSize: null, issueSizeCr: null,
    gmp: null, gmpUpdatedAt: null, gmpLow: null, gmpHigh: null, estListingPrice: null, gmpPercent: null,
    subscriptionTotal: null, subscriptionUpdatedAt: null,
    listingPrice: null, currentPrice: null, listingGainPercent: null, registrar: null,
    about: null, faceValue: null, freshIssueCr: null, ofsCr: null, marketCapCr: null,
    lots: [], reservation: [],
    subscription: emptySubscription(),
    gmpHistory: [], financials: [],
    kpis: { roePercent: null, rocePercent: null, debtToEquity: null, pePost: null, patMarginPercent: null },
    anchor: null, leadManagers: [], promoters: [], objectsOfIssue: [],
    website: null, rhpUrl: null, drhpUrl: null, sources: [],
  };
}

const SCALARS = [
  "symbol", "logoUrl", "openDate", "closeDate", "allotmentDate", "refundDate", "creditDate", "listingDate",
  "priceBandLow", "priceBandHigh", "lotSize", "issueSizeCr", "gmp", "gmpUpdatedAt", "listingPrice", "currentPrice",
  "about", "faceValue", "freshIssueCr", "ofsCr", "marketCapCr", "website", "rhpUrl", "drhpUrl",
] as const;
const ARRAYS = ["lots", "reservation", "financials", "leadManagers", "promoters", "objectsOfIssue"] as const;
const SUB_KEYS = ["updatedAt", "total", "qib", "nii", "bnii", "snii", "retail", "employee", "shareholder", "policyholder", "applications"] as const;
const CAT_FILL = ["times", "sharesOffered", "sharesBid", "applications", "amountCr"] as const;
const KPI_KEYS: (keyof Kpis)[] = ["roePercent", "rocePercent", "debtToEquity", "pePost", "patMarginPercent"];

export interface MergeOptions {
  now: Date;
  overrides?: Overrides;
  /** normalized-canonical-name -> id, kept in KV so ids stay stable. */
  idMap?: Record<string, string>;
}

export function mergeCluster(cluster: SourceRecord[], opts: MergeOptions): IpoDetail {
  const { now } = opts;
  const ov = opts.overrides ?? OVERRIDES;
  const d = emptyDetail() as IpoDetail;
  const prov: Provenance[] = [];
  const note = (field: string, rec: SourceRecord) => prov.push({ field, source: rec.source, fetchedAt: rec.fetchedAt });

  // name: highest-priority source's spelling
  const named = [...cluster].sort((a, b) => DEFAULT_ORDER.indexOf(a.source) - DEFAULT_ORDER.indexOf(b.source));
  d.name = named[0].name;

  for (const k of SCALARS) {
    const p = pick(cluster, k);
    if (p) { (d as unknown as Record<string, unknown>)[k] = p.value; note(k, p.rec); }
  }
  for (const k of ARRAYS) {
    const p = pick(cluster, k);
    if (p) { (d as unknown as Record<string, unknown>)[k] = p.value; note(k, p.rec); }
  }
  // GMP value and its timestamp must come from the same record.
  // A source that has been failing for days must not keep showing its last number.
  const quoted = cluster.filter((r) => r.fields.gmp != null && !(now.getTime() - Date.parse(r.fetchedAt) > GMP_MAX_AGE_MS));
  const g = pick(quoted, "gmp");
  const quotes = quoted.map((r) => r.fields.gmp as number);
  d.gmpLow = quotes.length ? Math.min(...quotes) : null;
  d.gmpHigh = quotes.length ? Math.max(...quotes) : null;
  if (g) { d.gmp = g.value as number; d.gmpUpdatedAt = g.rec.fields.gmpUpdatedAt ?? null; }
  else { d.gmp = null; d.gmpUpdatedAt = null; }
  // Price band low/high are a pair: take both from the record that has high.
  const hi = pick(cluster, "priceBandHigh");
  if (hi) {
    d.priceBandHigh = hi.value as number;
    const lowSame = hi.rec.fields.priceBandLow;
    if (lowSame != null) d.priceBandLow = lowSame;
    else { const lo = pick(cluster, "priceBandLow"); d.priceBandLow = lo && lo.value <= (d.priceBandHigh ?? Infinity) ? (lo.value as number) : null; }
  }

  // exchanges / type
  const ex: Exchange[] = [];
  for (const r of named) for (const e of r.fields.exchanges ?? []) if (!ex.includes(e)) ex.push(e);
  d.exchanges = ex;
  const t = pick(cluster, "type");
  if (t) { d.type = t.value as IpoType; note("type", t.rec); }
  else d.type = ex.some((e) => e.endsWith("SME") || e === "NSE_EMERGE") ? "SME" : "MAINBOARD";

  // registrar
  const rn = pick(cluster, "registrarName");
  if (rn) { d.registrar = normalizeRegistrar(rn.value as string); note("registrar", rn.rec); }

  // subscription: official sources first (the freshest NSE snapshot wins), aggregators only fill what is missing
  const sub = { ...d.subscription } as Subscription;
  // NSE's SME feed has no category ratios and its "total" bids omit individual investors, so for SME issues the complete
  // chittorgarh table goes first. Mixing the two gave totals smaller than one of their own parts.
  const smeTable = (r: SourceRecord) => d.type === "SME" && r.source === "chsub" && !!r.fields.subscription?.categories?.some((c) => c.category === "TOTAL" && c.times !== null);
  const grp = (r: SourceRecord) => (r.source === "nse" || r.source === "nsedetail" ? 0 : r.source === "bse" ? 1 : 2);
  const subOrder = cluster.filter((r) => r.fields.subscription).sort((a, b) =>
    Number(smeTable(b)) - Number(smeTable(a)) || grp(a) - grp(b) || (grp(a) <= 1 ? b.fetchedAt.localeCompare(a.fetchedAt) : 0) || DEFAULT_ORDER.indexOf(a.source) - DEFAULT_ORDER.indexOf(b.source));
  for (const key of SUB_KEYS) {
    for (const r of subOrder) {
      const v = r.fields.subscription?.[key];
      if (v !== null && v !== undefined) { (sub as unknown as Record<string, unknown>)[key] = v; break; }
    }
  }
  // categories: the best source's rows; lower-priority sources add missing categories / missing cells (e.g. applications)
  const cats: SubscriptionCategory[] = [];
  // Exchange "QIB" rows never include the anchor portion, so once anchor data exists anywhere they are the QIB_EX_ANCHOR row.
  const anchorKnown = cluster.some((r) => r.fields.anchor || r.fields.subscription?.categories?.some((c) => c.category === "ANCHOR" || c.category === "QIB_EX_ANCHOR"));
  for (const r of subOrder) {
    for (const c0 of r.fields.subscription?.categories ?? []) {
      const c = anchorKnown && grp(r) < 2 && c0.category === "QIB" ? { ...c0, category: "QIB_EX_ANCHOR" as const } : c0;
      const have = cats.find((x) => x.category === c.category);
      if (!have) { cats.push({ ...c }); continue; }
      for (const k of CAT_FILL) if (have[k] === null && c[k] !== null) have[k] = c[k];
    }
  }
  sub.categories = cats;
  const top = subOrder.find((r) => r.fields.subscription?.categories?.length) ?? subOrder[0];
  sub.source = top ? (top.fields.subscription?.source ?? (grp(top) === 2 ? "AGGREGATOR" : top.source === "bse" ? "BSE" : "NSE")) : null;
  // day-wise rows: the aggregator history is the base, exchange snapshots taken by us override same-day rows
  const days = new Map<string, SubscriptionByDay>();
  for (const r of [...subOrder].reverse()) for (const x of r.fields.subscription?.byDay ?? []) days.set(x.date, { ...(days.get(x.date) ?? {}), ...x } as SubscriptionByDay);
  sub.byDay = [...days.values()].sort((a, b) => a.date.localeCompare(b.date));
  d.subscription = sub;
  d.subscriptionTotal = sub.total;
  d.subscriptionUpdatedAt = sub.updatedAt;
  if (subOrder[0]) note("subscription", subOrder[0]);

  // kpis
  for (const key of KPI_KEYS) {
    for (const r of named) {
      const v = r.fields.kpis?.[key];
      if (v !== null && v !== undefined) { d.kpis[key] = v; break; }
    }
  }
  if (cluster.some((r) => r.fields.kpis)) { const r = cluster.find((x) => x.fields.kpis)!; note("kpis", r); }
  const an = pick(cluster, "anchor");
  if (an) { d.anchor = an.value as IpoDetail["anchor"]; note("anchor", an.rec); }

  // derived
  d.status = deriveStatus({ ...d, hasListingPrice: d.listingPrice !== null }, now);
  if (d.gmp !== null && d.priceBandHigh !== null) {
    d.estListingPrice = round2(d.priceBandHigh + d.gmp);
    d.gmpPercent = d.priceBandHigh > 0 ? round2((d.gmp / d.priceBandHigh) * 100) : null;
  }
  if (d.status === "LISTED" && d.listingPrice !== null && d.priceBandHigh && d.priceBandHigh > 0) {
    d.listingGainPercent = round2(((d.listingPrice - d.priceBandHigh) / d.priceBandHigh) * 100);
  }

  // id (stable through idMap)
  const key = canonicalKey(d.name, ov);
  const year = (d.openDate ?? d.closeDate ?? d.listingDate ?? istDate(now)).slice(0, 4);
  d.id = opts.idMap?.[key] ?? `${slugify(d.name)}-${year}`;
  if (opts.idMap) opts.idMap[key] = d.id;
  d.sources = prov;
  return d;
}

/** Last meaningful date of an IPO, used for the 60-day retention window. */
export function referenceDate(d: Pick<IpoDetail, "openDate" | "closeDate" | "allotmentDate" | "listingDate">): string | null {
  return d.listingDate ?? d.allotmentDate ?? d.closeDate ?? d.openDate;
}

export function withinRetention(d: IpoDetail, now: Date): boolean {
  const today = istDate(now);
  const ref = referenceDate(d);
  if (!ref) return d.status === "UPCOMING";     // undated upcoming issue: keep
  return ref >= addDays(today, -RETENTION_DAYS);
}

export function mergeAll(records: SourceRecord[], opts: MergeOptions): IpoDetail[] {
  const ov = opts.overrides ?? OVERRIDES;
  const clusters = clusterRecords(records, ov);
  const used = new Set<string>();
  const out: IpoDetail[] = [];
  for (const c of clusters) {
    const d = mergeCluster(c, opts);
    // a record without any date/price/gmp is noise
    if (!c.some((r) => r.source !== "nsequote" && !GMP_ONLY.includes(r.source))) continue;
    if (/\b(invit|reit)\b/i.test(d.name)) continue;   // trusts are not IPOs in the contract sense
    if (!withinRetention(d, opts.now)) continue;
    let id = d.id, n = 2;
    while (used.has(id)) id = `${d.id}-${n++}`;
    d.id = id;
    used.add(id);
    out.push(d);
  }
  const rank: Record<string, number> = { OPEN: 0, UPCOMING: 1, CLOSED: 2, ALLOTTED: 3, LISTED: 4 };
  out.sort((a, b) => rank[a.status] - rank[b.status] || (a.openDate ?? "9999").localeCompare(b.openDate ?? "9999"));
  return out;
}

const SUMMARY_KEYS: (keyof IpoSummary)[] = [
  "id", "name", "symbol", "logoUrl", "type", "exchanges", "status", "openDate", "closeDate", "allotmentDate", "refundDate",
  "creditDate", "listingDate", "priceBandLow", "priceBandHigh", "lotSize", "issueSizeCr", "gmp", "gmpUpdatedAt", "gmpLow", "gmpHigh",
  "estListingPrice", "gmpPercent", "subscriptionTotal", "subscriptionUpdatedAt", "listingPrice", "currentPrice",
  "listingGainPercent", "registrar",
];
export function toSummary(d: IpoDetail): IpoSummary {
  const s: Record<string, unknown> = {};
  for (const k of SUMMARY_KEYS) s[k] = d[k];
  return s as unknown as IpoSummary;
}

/**
 * Carry accumulated history forward: day-wise subscription snapshots and GMP-per-day (one entry per IST day,
 * latest value of the day wins). Only real observed values are stored.
 */
export function carryHistory(prev: IpoDetail | null, next: IpoDetail, now: Date): IpoDetail {
  const today = istDate(now);
  const byDay = new Map<string, SubscriptionByDay>();
  for (const x of prev?.subscription.byDay ?? []) byDay.set(x.date, x);
  for (const x of next.subscription.byDay) byDay.set(x.date, { ...(byDay.get(x.date) ?? {}), ...x });
  const s = next.subscription;
  // Only snapshot the live numbers while the issue is actually taking bids (an old total must not be filed under today).
  if (next.status === "OPEN" && (s.total !== null || s.qib !== null || s.retail !== null)) {
    byDay.set(today, {
      date: today, total: s.total, qib: s.qib, nii: s.nii, bnii: s.bnii, snii: s.snii,
      retail: s.retail, employee: s.employee, shareholder: s.shareholder,
    });
  }
  const gmpHistory = [...(prev?.gmpHistory ?? [])];
  if (next.gmp !== null && next.status !== "LISTED") {
    const i = gmpHistory.findIndex((x) => x.date === today);
    if (i >= 0) gmpHistory[i] = { date: today, gmp: next.gmp }; else gmpHistory.push({ date: today, gmp: next.gmp });
  }
  const days = [...byDay.values()].sort((a, b) => a.date.localeCompare(b.date));
  gmpHistory.sort((a, b) => a.date.localeCompare(b.date));
  return { ...next, subscription: { ...next.subscription, byDay: days.slice(-30) }, gmpHistory: gmpHistory.slice(-60) };
}
