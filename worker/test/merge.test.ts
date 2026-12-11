import { describe, expect, it } from "vitest";
import { carryHistory, clusterRecords, mergeAll, mergeCluster, toSummary } from "../src/merge";
import { carryForward } from "../src/pipeline";
import { parseNseBidDetails, parseNseDetail, parseNseIssueList } from "../src/sources/nse";
import { parseInvestorgain } from "../src/sources/investorgain";
import { parseIpowatch } from "../src/sources/ipowatch";
import { parseChittorgarhDetail } from "../src/sources/chittorgarh";
import { parseChittorgarhSubscription } from "../src/sources/chsub";
import type { SourceRecord } from "../src/types";
import { NOW, real, realJson } from "./helpers";

const T = NOW.toISOString();
/** Real captures of 2026-12-11: NSE current issues (+ InCred detail/bid), chittorgarh detail + subscription page, ipowatch, investorgain. */
function allRecords(): SourceRecord[] {
  const cur = parseNseIssueList(realJson("nse-current.json"), NOW, T);
  const inc = cur.find((r) => r.ref?.symbol === "INCRDFIN")!;
  inc.fields = { ...inc.fields, ...parseNseDetail(realJson("nse-detail.json"), NOW, T), subscription: parseNseBidDetails(realJson("nse-bid-details.json"), T)! };
  return [
    ...cur,
    { source: "chittorgarh", name: "InCred Holdings Ltd", fetchedAt: T, fields: parseChittorgarhDetail(real("chittorgarh-detail4-incred.html"), "https://www.chittorgarh.com/ipo/incred-holdings-ipo/3000/", NOW) },
    { source: "chsub", name: "InCred Holdings Ltd", fetchedAt: T, fields: { subscription: parseChittorgarhSubscription(real("chittorgarh-sub-incred.html"), NOW)! } },
    ...parseIpowatch(real("ipowatch-gmp.html"), NOW, T),
    ...parseInvestorgain(real("investorgain-page.html"), NOW, T),
  ];
}

describe("clustering", () => {
  it("joins the same IPO across sources", () => {
    const clusters = clusterRecords(allRecords());
    const inc = clusters.find((c) => c.some((r) => r.name.startsWith("InCred")))!;
    expect(inc.map((r) => r.source).sort()).toEqual(["chittorgarh", "chsub", "investorgain", "ipowatch", "nse"]);
    const atom = clusters.find((c) => c.some((r) => r.name.startsWith("Atomberg")))!;
    expect(atom.map((r) => r.source).sort()).toEqual(["investorgain", "ipowatch", "nse"]);
  });
  it("the OYO alias joins NSE 'Oravel Stays' with the aggregators' 'OYO'", () => {
    const oyo = clusterRecords(allRecords()).find((c) => c.some((r) => r.name.startsWith("Oravel")))!;
    expect(oyo.map((r) => r.source)).toContain("nse");
    expect(oyo.length).toBeGreaterThan(1);
  });
});

describe("merge (real InCred Holdings cluster)", () => {
  const cluster = () => clusterRecords(allRecords()).find((c) => c.some((r) => r.name.startsWith("InCred")))!;
  it("official data beats aggregators, derived fields, provenance", () => {
    const d = mergeCluster(cluster(), { now: NOW, idMap: {} });
    expect(d).toMatchObject({
      name: "InCred Holdings Limited", symbol: "INCRDFIN", status: "OPEN", type: "MAINBOARD", id: "incred-holdings-2026",
      openDate: "2026-12-09", closeDate: "2026-12-11", allotmentDate: "2026-12-14", refundDate: "2026-12-15", listingDate: "2026-12-16",
      priceBandLow: 123, priceBandHigh: 130, lotSize: 115, issueSizeCr: 1494.05, freshIssueCr: 750, ofsCr: 744.05, faceValue: 10,
      logoUrl: "https://www.chittorgarh.net/images/ipo/incred-logo.png", marketCapCr: 9473.79, listingGainPercent: null,
      registrar: { code: "MUFG", name: "MUFG Intime India Pvt.Ltd." },
      anchor: { date: "2026-12-08", amountCr: 445.21 },
    });
    expect(d.exchanges).toEqual(["NSE", "BSE"]);
    expect(d.gmp).toBe(1.25);
    expect(d.estListingPrice).toBe(131.25);
    expect(d.gmpPercent).toBe(0.96);
    expect(d.lots).toHaveLength(3);
    expect(d.financials).toHaveLength(4);
    expect(d.kpis).toMatchObject({ roePercent: 14.16, pePost: 14.77 });
    expect(d.promoters).toEqual(["Bhupinder Singh", "B Singh Holdings Ltd."]);
    const p = Object.fromEntries(d.sources.map((s) => [s.field, s.source]));
    expect(p).toMatchObject({ priceBandHigh: "nse", gmp: "ipowatch", logoUrl: "chittorgarh", registrar: "chittorgarh", subscription: "nse", lotSize: "nse" });
  });
  it("subscription: exchange rows first, aggregator fills anchor + day-wise; QIB becomes QIB_EX_ANCHOR once the anchor is known", () => {
    const s = mergeCluster(cluster(), { now: NOW }).subscription;
    expect(s).toMatchObject({ total: 1.14, qib: 3.3, nii: 0.65, bnii: 0.66, snii: 0.65, retail: 0.18, employee: 0.4, source: "NSE", updatedAt: "2026-12-11T09:38:05Z" });
    const by = Object.fromEntries(s.categories.map((c) => [c.category, c]));
    expect(Object.keys(by).sort()).toEqual(["ANCHOR", "BNII", "EMPLOYEE", "NII", "QIB_EX_ANCHOR", "RETAIL", "SNII", "TOTAL"]);
    expect(by.QIB_EX_ANCHOR).toMatchObject({ times: 3.3, sharesOffered: 22502257, sharesBid: 74327490 });
    expect(by.ANCHOR).toMatchObject({ times: 1, sharesBid: 34247291 });
    expect(s.byDay.map((x) => x.date)).toEqual(["2026-12-09", "2026-12-10", "2026-12-11"]);
    expect(s.byDay[2]).toMatchObject({ total: 1.15, qib: 3.4, bnii: 0.35, snii: 0.33, retail: 0.24, employee: 0.61 });
  });
  it("falls back to the secondary GMP source when the primary lacks a value", () => {
    const c = cluster().filter((r) => r.source !== "ipowatch");
    const d = mergeCluster(c, { now: NOW });
    expect(d.sources.find((s) => s.field === "gmp")?.source ?? null).not.toBe("ipowatch");
  });
  it("never invents: no GMP/band => null derived fields", () => {
    const c: SourceRecord[] = [{ source: "ipowatch", name: "Quiet Co", fetchedAt: T, fields: { gmp: null, priceBandHigh: 100, openDate: "2026-12-20", closeDate: "2026-12-24" } }];
    const d = mergeCluster(c, { now: NOW });
    expect(d).toMatchObject({ gmp: null, gmpUpdatedAt: null, estListingPrice: null, gmpPercent: null, subscriptionTotal: null, registrar: null, logoUrl: null, status: "UPCOMING" });
    expect(d.lots).toEqual([]);
    expect(d.kpis.roePercent).toBeNull();
  });
  it("negative GMP", () => {
    const d = mergeCluster([{ source: "ipowatch", name: "Bad Co", fetchedAt: T, fields: { gmp: -5, priceBandHigh: 100, openDate: "2026-12-11", closeDate: "2026-12-15" } }], { now: NOW });
    expect(d).toMatchObject({ estListingPrice: 95, gmpPercent: -5 });
  });
  it("listed IPO: listing gain from listing price, status LISTED", () => {
    const recs: SourceRecord[] = [
      { source: "nse", name: "Listed Co", fetchedAt: T, fields: { symbol: "LISTEDCO", openDate: "2026-11-25", closeDate: "2026-11-27", allotmentDate: "2026-11-30", listingDate: "2026-12-02", priceBandHigh: 380, priceBandLow: 360 }, ref: { symbol: "LISTEDCO" } },
      { source: "nsequote", name: "Listed Co", fetchedAt: T, fields: { listingPrice: 395.5, currentPrice: 412.35 }, ref: { symbol: "LISTEDCO" } },
    ];
    const [d] = mergeAll(recs, { now: NOW });
    expect(d).toMatchObject({ status: "LISTED", listingPrice: 395.5, currentPrice: 412.35, listingGainPercent: 4.08 });
    expect(toSummary(d)).not.toHaveProperty("about");
  });
  it("nsequote alone does not create an IPO; retention drops old issues, keeps upcoming", () => {
    const recs: SourceRecord[] = [
      { source: "nsequote", name: "Ghost", fetchedAt: T, fields: { currentPrice: 1 } },
      { source: "nse", name: "Old Co", fetchedAt: T, fields: { openDate: "2026-08-01", closeDate: "2026-08-05", listingDate: "2026-08-10" } },
      { source: "nse", name: "Edge Co", fetchedAt: T, fields: { listingDate: "2026-10-12" } },   // exactly 60 days before 12-11
      { source: "nse", name: "Far Future", fetchedAt: T, fields: { openDate: "2027-01-20", closeDate: "2027-01-22" } },
      { source: "ipowatch", name: "Undated Co", fetchedAt: T, fields: { gmp: 5 } },
    ];
    expect(mergeAll(recs, { now: NOW }).map((d) => d.name).sort()).toEqual(["Edge Co", "Far Future", "Undated Co"]);
  });
  it("ids are stable via idMap and unique on collision", () => {
    const idMap = { "atomberg technologies": "atomberg-legacy" };
    const [d] = mergeAll(allRecords().filter((r) => r.name.startsWith("Atomberg")), { now: NOW, idMap });
    expect(d.id).toBe("atomberg-legacy");
    const two: SourceRecord[] = [
      { source: "nse", name: "Twin Co", fetchedAt: T, fields: { openDate: "2026-12-20", type: "MAINBOARD" } },
      { source: "bse", name: "Twin Co", fetchedAt: T, fields: { openDate: "2026-12-20" } },
    ];
    expect(mergeAll(two, { now: NOW })).toHaveLength(1);
  });
  it("sorts OPEN first, LISTED last", () => {
    const out = mergeAll(allRecords(), { now: NOW });
    expect(out.map((d) => d.status)).toEqual([...out.map((d) => d.status)].sort((a, b) => ["OPEN", "UPCOMING", "CLOSED", "ALLOTTED", "LISTED"].indexOf(a) - ["OPEN", "UPCOMING", "CLOSED", "ALLOTTED", "LISTED"].indexOf(b)));
  });
});

describe("history + carry-forward", () => {
  it("carryHistory upserts one entry per IST day and snapshots all categories while OPEN", () => {
    const d = mergeCluster(clusterRecords(allRecords()).find((c) => c.some((r) => r.name.startsWith("Atomberg")))!, { now: NOW });
    expect(d.status).toBe("OPEN");
    const day = (date: string, total: number) => ({ date, total, qib: null, nii: null, bnii: null, snii: null, retail: null, employee: null, shareholder: null });
    const prev = { ...d, gmpHistory: [{ date: "2026-12-10", gmp: 30 }, { date: "2026-12-11", gmp: 35 }], subscription: { ...d.subscription, byDay: [day("2026-12-10", 0.2)] } };
    const out = carryHistory(prev, d, NOW);
    expect(out.gmpHistory.map((g) => g.date)).toEqual(["2026-12-10", "2026-12-11"]);
    expect(out.gmpHistory[1].gmp).toBe(d.gmp);
    expect(out.subscription.byDay.map((x) => x.date)).toEqual(["2026-12-10", "2026-12-11"]);
    expect(out.subscription.byDay[1].total).toBe(d.subscription.total);
  });
  it("carryForward keeps vanished-but-recent records only", () => {
    const rec = (name: string, listingDate: string): SourceRecord => ({ source: "nse", name, fetchedAt: T, fields: { listingDate } });
    const out = carryForward([rec("Gone Recent", "2026-12-01"), rec("Gone Old", "2026-06-01"), rec("Still Here", "2026-12-01")], [rec("Still Here Ltd", "2026-12-01")], NOW);
    expect(out.map((r) => r.name).sort()).toEqual(["Gone Recent", "Still Here Ltd"]);
  });
});
