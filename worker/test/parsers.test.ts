import { describe, expect, it } from "vitest";
import { parseNseBidDetails, parseNseDetail, parseNseIssueList } from "../src/sources/nse";
import { parseBseIssues } from "../src/sources/bse";
import { parseInvestorgain, parseInvestorgainHtml, parseInvestorgainJson } from "../src/sources/investorgain";
import { parseIpowatch } from "../src/sources/ipowatch";
import { parseChittorgarhDetail, parseChittorgarhList } from "../src/sources/chittorgarh";
import { parseListingOpen, parseQuote } from "../src/sources/nsequote";
import { fixture, fixtureJson, NOW } from "./helpers";

const T = NOW.toISOString();

describe("NSE parsers (reconstructed fixtures)", () => {
  it("upcoming issues", () => {
    const recs = parseNseIssueList(fixtureJson("nse_upcoming.json"), NOW, T);
    expect(recs).toHaveLength(3);
    const a = recs[0];
    expect(a.name).toBe("Atomberg Technologies Limited");
    expect(a.ref).toEqual({ symbol: "ATOMBERG", series: "EQ" });
    expect(a.fields).toMatchObject({ type: "MAINBOARD", exchanges: ["NSE"], openDate: "2026-12-11", closeDate: "2026-12-15", priceBandLow: 120, priceBandHigh: 127, issueSizeCr: 1200 });
    const sme = recs[1];
    expect(sme.fields).toMatchObject({ type: "SME", exchanges: ["NSE_EMERGE"], openDate: "2026-12-11" });
    expect(sme.fields.issueSizeCr).toBeNull();            // share count, not Cr -> unknown
    expect(recs[2].fields.priceBandHigh).toBeNull();      // empty price -> null, never invented
  });
  it("current issue carries subscription times", () => {
    const [a] = parseNseIssueList(fixtureJson("nse_current.json"), NOW, T);
    expect(a.fields.subscription).toEqual({ total: 1.5, updatedAt: T });
  });
  it("ipo-detail labels", () => {
    const f = parseNseDetail(fixtureJson("nse_ipo_detail.json"), NOW, T);
    expect(f).toMatchObject({
      openDate: "2026-12-11", closeDate: "2026-12-15", priceBandLow: 120, priceBandHigh: 127, lotSize: 118, faceValue: 10,
      allotmentDate: "2026-12-16", refundDate: "2026-12-17", creditDate: "2026-12-17", listingDate: "2026-12-18", issueSizeCr: 1200,
    });
  });
  it("bid details", () => {
    const s = parseNseBidDetails(fixtureJson("nse_ipo_detail.json"), T)!;
    expect(s).toMatchObject({ qib: 0.3, nii: 2, retail: 3, total: 1.5, updatedAt: T });
    expect(parseNseBidDetails({ foo: 1 }, T)).toBeNull();
  });
  it("tolerates garbage", () => {
    expect(parseNseIssueList({ message: "blocked" }, NOW, T)).toEqual([]);
    expect(parseNseDetail(null, NOW, T)).toEqual({});
  });
});

describe("NSE quote parsers (reconstructed)", () => {
  it("quote", () => expect(parseQuote(fixtureJson("nse_quote.json"))).toEqual({ lastPrice: 412.35, listingDate: "2026-12-02" }));
  it("listing-day open = earliest session", () => expect(parseListingOpen(fixtureJson("nse_historical.json"))).toEqual({ date: "2026-12-02", open: 395.5 }));
  it("empty", () => { expect(parseListingOpen({ data: [] })).toBeNull(); expect(parseQuote({})).toEqual({ lastPrice: null, listingDate: null }); });
});

describe("BSE parser (reconstructed)", () => {
  it("parses SME + mainboard rows", () => {
    const recs = parseBseIssues(fixture("bse_issues.html"), NOW, T);
    expect(recs).toHaveLength(2);
    expect(recs[0]).toMatchObject({ name: "Bharat Widgets Limited", fields: { type: "SME", exchanges: ["BSE_SME"], openDate: "2026-12-10", closeDate: "2026-12-14", priceBandLow: 85, priceBandHigh: 90 } });
    expect(recs[1].fields).toMatchObject({ type: "MAINBOARD", exchanges: ["BSE"], openDate: "2026-12-16", priceBandHigh: 315 });
  });
  it("no table -> empty", () => expect(parseBseIssues("<html></html>", NOW, T)).toEqual([]));
});

describe("Investorgain parser (semi-real fixture)", () => {
  const recs = parseInvestorgainHtml(fixture("investorgain_report.html"), NOW, T);
  it("rows", () => {
    expect(recs.map((r) => r.name)).toEqual(["Atomberg Technologies", "Govindah Nutrition", "Mystery Motors"]);
    expect(recs[0].fields).toMatchObject({ priceBandHigh: 127, priceBandLow: null, gmp: 40, lotSize: 118, issueSizeCr: 1200, openDate: "2026-12-11", closeDate: "2026-12-15", allotmentDate: "2026-12-16", listingDate: "2026-12-18", gmpUpdatedAt: "2026-12-11T04:45:00Z" });
    expect(recs[1].fields).toMatchObject({ type: "SME", exchanges: ["BSE_SME"], issueSizeCr: 61.3 });
  });
  it("unknowns stay null", () => {
    expect(recs[2].fields).toMatchObject({ priceBandHigh: null, lotSize: null, issueSizeCr: null, openDate: null, gmp: 350 });
  });
  it("JSON variant and auto-detect", () => {
    const j = parseInvestorgainJson(fixtureJson("investorgain_api.json"), NOW, T);
    expect(j).toHaveLength(1);
    expect(j[0].fields).toMatchObject({ gmp: 40, priceBandHigh: 127, openDate: "2026-12-11" });
    expect(parseInvestorgain(fixture("investorgain_api.json"), NOW, T)).toHaveLength(1);
    expect(parseInvestorgain(fixture("investorgain_report.html"), NOW, T)).toHaveLength(3);
  });
});

describe("Ipowatch parser (semi-real fixture)", () => {
  const recs = parseIpowatch(fixture("ipowatch_gmp.html"), NOW, T);
  it("rows", () => {
    expect(recs).toHaveLength(4);
    expect(recs[0]).toMatchObject({ name: "Atomberg Technologies", fields: { gmp: 40, priceBandHigh: 127, openDate: "2026-12-11", closeDate: "2026-12-15", type: "MAINBOARD", gmpUpdatedAt: "2026-12-10T18:30:00Z" } });
    expect(recs[1].fields.gmp).toBe(0.6);
    expect(recs[2].fields).toMatchObject({ type: "SME", exchanges: ["BSE_SME"] });
    expect(recs[3].fields).toMatchObject({ type: "SME", exchanges: ["NSE_EMERGE"], gmp: null, gmpUpdatedAt: null });
  });
});

describe("Chittorgarh parsers (semi-real fixtures)", () => {
  it("discovery list", () => {
    const l = parseChittorgarhList(fixture("chittorgarh_dashboard.html"));
    expect(l.map((x) => x.chittorgarhId)).toEqual(["2701", "2702", "2650"]);
    expect(l[0]).toMatchObject({ name: "Atomberg Technologies Ltd", url: "https://www.chittorgarh.com/ipo/atomberg-technologies-ipo/2701/", dateText: "11 Dec - 15 Dec" });
    expect(l[1].url).toBe("https://www.chittorgarh.com/ipo/govindah-nutrition-ipo/2702/");
  });
  const f = parseChittorgarhDetail(fixture("chittorgarh_atomberg.html"), "https://www.chittorgarh.com/ipo/atomberg-technologies-ipo/2701/", NOW);
  it("key facts", () => {
    expect(f).toMatchObject({
      openDate: "2026-12-11", closeDate: "2026-12-15", listingDate: "2026-12-18", faceValue: 2, priceBandLow: 120, priceBandHigh: 127,
      lotSize: 118, type: "MAINBOARD", exchanges: ["BSE", "NSE"], issueSizeCr: 1200, freshIssueCr: 750, ofsCr: 450,
      registrarName: "MUFG Intime India Pvt.Ltd.", logoUrl: "https://www.chittorgarh.net/images/ipo/atomberg-logo.png",
      leadManagers: ["ICICI Securities Ltd.", "Avendus Capital Pvt.Ltd.", "IIFL Capital Services Ltd."],
      objectsOfIssue: ["Repayment of borrowings", "General corporate purposes"],
      about: "Atomberg makes energy-efficient BLDC fans & appliances.",
      rhpUrl: "https://www.chittorgarh.net/ipo/atomberg_rhp.pdf", drhpUrl: "https://www.chittorgarh.com/docs/atomberg_drhp.pdf", website: "https://www.atomberg.com/",
    });
  });
  it("lots / reservation / financials / kpis", () => {
    expect(f.lots).toEqual([
      { category: "RETAIL", minLots: 1, maxLots: 13, shares: 118, amount: 14986 },
      { category: "S_HNI", minLots: 14, maxLots: 67, shares: 1652, amount: 209804 },
      { category: "B_HNI", minLots: 68, maxLots: 68, shares: 8024, amount: 1019048 },
    ]);
    expect(f.reservation).toEqual([{ category: "QIB", percent: 50 }, { category: "Retail", percent: 35 }, { category: "NII (HNI)", percent: 15 }]);
    expect(f.financials).toHaveLength(3);
    expect(f.financials![0]).toEqual({ period: "31 Mar 2026", revenueCr: 1980.5, patCr: 120.3, assetsCr: 1034.2, netWorthCr: 500, borrowingCr: 150 });
    expect(f.financials![2].patCr).toBe(-12);
    expect(f.kpis).toMatchObject({ roePercent: 24.06, rocePercent: 30.1, debtToEquity: 0.3, patMarginPercent: 6.07 });
  });
  it("empty page yields no fields", () => expect(parseChittorgarhDetail("<html></html>", "https://x/", NOW)).toEqual({}));
});
