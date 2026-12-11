import { describe, expect, it } from "vitest";
import { carryHistory, clusterRecords, mergeAll, mergeCluster, toSummary } from "../src/merge";
import { carryForward } from "../src/pipeline";
import { parseNseBidDetails, parseNseDetail, parseNseIssueList } from "../src/sources/nse";
import { parseInvestorgainHtml } from "../src/sources/investorgain";
import { parseIpowatch } from "../src/sources/ipowatch";
import { parseChittorgarhDetail } from "../src/sources/chittorgarh";
import type { SourceRecord } from "../src/types";
import { fixture, fixtureJson, NOW } from "./helpers";

const T = NOW.toISOString();
function allRecords(): SourceRecord[] {
  const nse = parseNseIssueList(fixtureJson("nse_upcoming.json"), NOW, T);
  nse[0].fields = { ...nse[0].fields, ...parseNseDetail(fixtureJson("nse_ipo_detail.json"), NOW, T), subscription: parseNseBidDetails(fixtureJson("nse_ipo_detail.json"), T)! };
  const chit: SourceRecord = {
    source: "chittorgarh", name: "Atomberg Technologies Ltd", fetchedAt: T,
    fields: parseChittorgarhDetail(fixture("chittorgarh_atomberg.html"), "https://www.chittorgarh.com/ipo/atomberg-technologies-ipo/2701/", NOW),
  };
  return [...parseIpowatch(fixture("ipowatch_gmp.html"), NOW, T), ...parseInvestorgainHtml(fixture("investorgain_report.html"), NOW, T), chit, ...nse];
}

describe("clustering", () => {
  it("joins the same IPO across sources", () => {
    const clusters = clusterRecords(allRecords());
    const atom = clusters.find((c) => c.some((r) => r.name.startsWith("Atomberg")))!;
    expect(atom.map((r) => r.source).sort()).toEqual(["chittorgarh", "investorgain", "ipowatch", "nse"]);
    const gov = clusters.find((c) => c.some((r) => r.name.startsWith("Govindah")))!;
    expect(gov.map((r) => r.source).sort()).toEqual(["investorgain", "ipowatch", "nse"]);
  });
});

describe("merge", () => {
  const atom = () => clusterRecords(allRecords()).find((c) => c.some((r) => r.name.startsWith("Atomberg")))!;
  it("official data beats aggregator, GMP only from aggregators, computed fields", () => {
    const d = mergeCluster(atom(), { now: NOW, idMap: {} });
    expect(d.name).toBe("Atomberg Technologies Limited");        // NSE spelling wins
    expect(d.priceBandLow).toBe(120);                             // aggregators only know the high end
    expect(d.priceBandHigh).toBe(127);
    expect(d.status).toBe("OPEN");
    expect(d.gmp).toBe(40);                                       // investorgain is primary
    expect(d.gmpUpdatedAt).toBe("2026-12-11T04:45:00Z");
    expect(d.estListingPrice).toBe(167);
    expect(d.gmpPercent).toBe(31.5);
    expect(d.subscriptionTotal).toBe(1.5);
    expect(d.subscription).toMatchObject({ qib: 0.3, nii: 2, retail: 3 });
    expect(d.registrar).toEqual({ code: "MUFG", name: "MUFG Intime India Pvt.Ltd." });
    expect(d.logoUrl).toBe("https://www.chittorgarh.net/images/ipo/atomberg-logo.png");
    expect(d.exchanges).toEqual(["NSE", "BSE"]);
    expect(d.symbol).toBe("ATOMBERG");
    expect(d.listingGainPercent).toBeNull();
    expect(d.id).toBe("atomberg-technologies-2026");
    const p = Object.fromEntries(d.sources.map((s) => [s.field, s.source]));
    expect(p).toMatchObject({ priceBandHigh: "nse", gmp: "investorgain", logoUrl: "chittorgarh", registrar: "chittorgarh", subscription: "nse" });
  });
  it("falls back to the secondary GMP source when the primary lacks a value", () => {
    const c = atom().filter((r) => r.source !== "investorgain");
    expect(mergeCluster(c, { now: NOW }).gmp).toBe(40);
    expect(mergeCluster(c, { now: NOW }).sources.find((s) => s.field === "gmp")?.source).toBe("ipowatch");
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
  it("carryHistory upserts one entry per IST day", () => {
    const d = mergeCluster(clusterRecords(allRecords()).find((c) => c.some((r) => r.name.startsWith("Atomberg")))!, { now: NOW });
    const prev = { ...d, gmpHistory: [{ date: "2026-12-10", gmp: 30 }, { date: "2026-12-11", gmp: 35 }], subscription: { ...d.subscription, byDay: [{ date: "2026-12-10", total: 0.2, qib: 0, nii: 0.1, retail: 0.5 }] } };
    const out = carryHistory(prev, d, NOW);
    expect(out.gmpHistory).toEqual([{ date: "2026-12-10", gmp: 30 }, { date: "2026-12-11", gmp: 40 }]);
    expect(out.subscription.byDay.map((x) => x.date)).toEqual(["2026-12-10", "2026-12-11"]);
    expect(out.subscription.byDay[1]).toEqual({ date: "2026-12-11", total: 1.5, qib: 0.3, nii: 2, retail: 3 });
  });
  it("carryForward keeps vanished-but-recent records only", () => {
    const rec = (name: string, listingDate: string): SourceRecord => ({ source: "nse", name, fetchedAt: T, fields: { listingDate } });
    const out = carryForward([rec("Gone Recent", "2026-12-01"), rec("Gone Old", "2026-06-01"), rec("Still Here", "2026-12-01")], [rec("Still Here Ltd", "2026-12-01")], NOW);
    expect(out.map((r) => r.name).sort()).toEqual(["Gone Recent", "Still Here Ltd"]);
  });
});
