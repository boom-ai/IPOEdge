import { describe, expect, it } from "vitest";
import { parseNseBidDetails, parseNseDetail, parseNseIssueList } from "../src/sources/nse";
import { BSE_API, parseBseIssues, parseBseJson } from "../src/sources/bse";
import { parseInvestorgain, parseInvestorgainJson } from "../src/sources/investorgain";
import { parseIpowatch } from "../src/sources/ipowatch";
import { parseChittorgarhDetail, parseChittorgarhList, parseChittorgarhRefs } from "../src/sources/chittorgarh";
import { parseChittorgarhSubscription } from "../src/sources/chsub";
import { parseBhavcopy } from "../src/sources/bhav";
import { NOW, real, realJson } from "./helpers";

const T = NOW.toISOString();
const U = "https://www.chittorgarh.com/ipo/x/1/";

describe("NSE (real captures 2026-12-11)", () => {
  it("upcoming issues (SME only that day)", () => {
    const recs = parseNseIssueList(realJson("nse-upcoming.json"), NOW, T);
    expect(recs.map((r) => r.name)).toEqual(["Alps Digital Devices Limited", "Dasra Healthcare Limited"]);
    expect(recs[0].ref).toEqual({ symbol: "ADD", series: "SME" });
    expect(recs[0].fields).toMatchObject({ type: "SME", exchanges: ["NSE_EMERGE"], openDate: "2026-12-15", priceBandHigh: 118 });
    expect(recs[0].fields.issueSizeCr).toBeNull();   // NSE gives a share count here, not rupees: never guessed
  });
  it("current issues: debt rows skipped, consolidated NSE+BSE subscription preferred", () => {
    const recs = parseNseIssueList(realJson("nse-current.json"), NOW, T);
    expect(recs.map((r) => r.ref!.symbol)).toEqual(["INCRDFIN", "VERITASFIN", "ACOL", "FIBE", "LALBABA", "ATOMBERG", "PRISMOYO"]);
    const inc = recs[0];
    expect(inc.fields).toMatchObject({ openDate: "2026-12-09", closeDate: "2026-12-11", priceBandLow: 123, priceBandHigh: 130, type: "MAINBOARD" });
    expect(inc.fields.subscription).toMatchObject({ total: 2.66, source: "COMBINED" });
    expect(recs[2].fields).toMatchObject({ type: "SME", exchanges: ["NSE_EMERGE"] });
    expect(recs[2].fields.subscription).toMatchObject({ total: 1.23, source: "NSE" });
    expect(recs[6].name).toBe("Oravel Stays Limited");
  });
  it("ipo-detail: every label NSE publishes", () => {
    expect(parseNseDetail(realJson("nse-detail.json"), NOW, T)).toEqual({
      openDate: "2026-12-09", closeDate: "2026-12-11", priceBandLow: 123, priceBandHigh: 130, lotSize: 115, faceValue: 10,
      issueSizeCr: 1494.05, freshIssueCr: 750, ofsCr: 744.05, symbol: "INCRDFIN", registrarName: "MUFG Intime India Private Limited",
      leadManagers: ["IIFL Capital Services Limited", "InCred Capital Financial Services Limited", "Kotak Mahindra Capital Company Limited", "Nomura Financial Advisory and Securities (India) Private Limited", "UBS Securities India Private Limited"],
      rhpUrl: "https://nsearchives.nseindia.com/content/ipo/RHP_INCRDFIN.zip",
    });
    expect(parseNseDetail(realJson("nse-detail-3.json"), NOW, T)).toMatchObject({ symbol: "ACOL", lotSize: 1200, issueSizeCr: 55.08, freshIssueCr: 55.08, registrarName: "Integrated Registry Management Services Private Limited" });
    expect(parseNseDetail(realJson("nse-detail-2.json"), NOW, T)).toMatchObject({ issueSizeCr: 1183.57, ofsCr: 283.57, lotSize: 42 });
  });
  it("subscription: ipo-detail is consolidated NSE+BSE, ipo-bid-details is NSE only", () => {
    const comb = parseNseBidDetails(realJson("nse-detail.json"), T)!;
    expect(comb).toMatchObject({ source: "COMBINED", total: 2.66, qib: 8.55, nii: 0.66, bnii: 0.63, snii: 0.71, retail: 0.32, employee: 0.78, updatedAt: "2026-12-11T09:36:00Z" });
    expect(comb.categories!.map((c) => c.category)).toEqual(["QIB", "NII", "BNII", "SNII", "RETAIL", "EMPLOYEE", "TOTAL"]);
    expect(comb.categories![0]).toMatchObject({ times: 8.55, sharesOffered: 22502257, sharesBid: 192352335 });
    const nse = parseNseBidDetails(realJson("nse-bid-details.json"), T)!;
    expect(nse).toMatchObject({ source: "NSE", total: 1.14, qib: 3.3, retail: 0.18, updatedAt: "2026-12-11T09:38:05Z" });
    expect(nse.categories!.find((c) => c.category === "TOTAL")).toMatchObject({ sharesOffered: 82101740, sharesBid: 93754325 });
    const sme = parseNseBidDetails(realJson("nse-bid-details-2.json"), T)!;
    expect(sme).toMatchObject({ qib: 1.4, nii: 0.39, bnii: 0.51, snii: 0.14, retail: 0.08, total: 0.52 });
    expect(sme.employee ?? null).toBeNull();           // no employee quota in that issue: absent, not zero
  });
  it("tolerates garbage", () => {
    expect(parseNseIssueList({ message: "blocked" }, NOW, T)).toEqual([]);
    expect(parseNseDetail(null, NOW, T)).toEqual({});
    expect(parseNseBidDetails({ foo: 1 }, T)).toBeNull();
  });
});

describe("BSE", () => {
  it("the real bseindia.com page is an SPA shell: the HTML parser yields nothing (never invents rows)", () => {
    expect(parseBseIssues(real("bse-issues.html"), NOW, T)).toEqual([]);
  });
  it("API path is the one mined from the site bundle; tolerant JSON parser", () => {
    expect(BSE_API).toContain("api.bseindia.com/BseIndiaAPI/api/GetPublicIssue_par_updated");
    const rows = parseBseJson({ Table: [{ Security_Name: "Demo SME Ltd", Start_Dt: "15 Dec 2026", End_Dt: "17 Dec 2026", Offer_Price: "Rs. 90 - 95", Exchange_Platform: "BSE SME" }] }, NOW, T);
    expect(rows).toHaveLength(1);
    expect(rows[0].fields).toMatchObject({ type: "SME", exchanges: ["BSE_SME"], openDate: "2026-12-15", closeDate: "2026-12-17", priceBandLow: 90, priceBandHigh: 95 });
    expect(parseBseJson({ error: "Access Denied" }, NOW, T)).toEqual([]);
  });
});

describe("Investorgain (real page + real JSON API)", () => {
  const page = parseInvestorgain(real("investorgain-page.html"), NOW, T);
  it("page embeds the report table in Next.js flight data", () => {
    expect(page).toHaveLength(39);            // 40 rows minus an InvIT trust
    expect(page.some((r) => /invit/i.test(r.name))).toBe(false);
    const gov = page.find((r) => r.name === "Govindah Nutrition")!;
    expect(gov.fields).toMatchObject({ type: "SME", exchanges: ["BSE_SME"], gmp: 10, priceBandHigh: 178, lotSize: 800, issueSizeCr: 72.08 });
    expect(gov.fields.subscription?.total).toBe(0.29);
    const appl = page.find((r) => r.name === "Appl Containers")!;
    expect(appl.fields).toMatchObject({ priceBandHigh: 819, lotSize: 18, issueSizeCr: 306.72, openDate: "2026-12-17", closeDate: "2026-12-21", allotmentDate: "2026-12-22", listingDate: "2026-12-24", gmp: null });
  });
  it("listed rows carry the listing price (name badge) and GMP at listing", () => {
    const tmc = page.find((r) => r.name === "Tmc Transformers (India)")!;
    expect(tmc.fields).toMatchObject({ listingPrice: 700, gmpAtListing: 14 });
  });
  it("JSON API v2 has the same row shape; upcoming rows stay null", () => {
    const api = parseInvestorgainJson(realJson("investorgain-api-v2.json"), NOW, T);
    expect(api).toHaveLength(39);   // one InvIT trust skipped
    expect(api[0]).toMatchObject({ name: "Hotel Polo Towers", fields: { gmp: null, priceBandHigh: null, openDate: null } });
    expect(parseInvestorgain(real("investorgain-api-v2.json"), NOW, T)).toHaveLength(39);
  });
});

describe("Ipowatch (real page: GMP table + listed table)", () => {
  const recs = parseIpowatch(real("ipowatch-gmp.html"), NOW, T);
  it("rows", () => {
    expect(recs).toHaveLength(30);
    expect(recs.find((r) => r.name === "Atomberg Technologies")).toMatchObject({ fields: { gmp: 40, priceBandHigh: 127, priceBandLow: null, openDate: "2026-12-11", closeDate: "2026-12-15", type: "MAINBOARD", gmpUpdatedAt: "2026-12-10T18:30:00Z" } });
  });
  it("listed table gives list date, issue price and list price", () => {
    const l = recs.find((r) => r.name === "Integris Medtech")!;
    expect(l.fields).toMatchObject({ listingDate: "2026-12-11", priceBandHigh: 473, listingPrice: 480 });
    expect(l.ref).toEqual({ listed: "1" });
  });
  it("rupee-zero placeholders are unknown, not zero", () => {
    expect(recs.filter((r) => !r.ref?.listed).every((r) => r.fields.priceBandHigh === null || r.fields.priceBandHigh! > 0)).toBe(true);
  });
});

describe("Chittorgarh (real pages)", () => {
  it("discovery list", () => {
    const l = parseChittorgarhList(real("chittorgarh-dashboard.html"));
    expect(l).toHaveLength(19);
    expect(l[0]).toMatchObject({ name: "Hotel Polo Towers", url: "https://www.chittorgarh.com/ipo/hotel-polo-towers-ipo/2649/", chittorgarhId: "2649" });
  });
  const inc = parseChittorgarhDetail(real("chittorgarh-detail4-incred.html"), U, NOW);
  it("open mainboard issue (InCred): dates, band, lots, reservation, financials, KPIs, anchor, people", () => {
    expect(inc).toMatchObject({
      openDate: "2026-12-09", closeDate: "2026-12-11", allotmentDate: "2026-12-14", refundDate: "2026-12-15", creditDate: "2026-12-15", listingDate: "2026-12-16",
      faceValue: 10, priceBandLow: 123, priceBandHigh: 130, lotSize: 115, exchanges: ["BSE", "NSE"], type: "MAINBOARD",
      issueSizeCr: 1494.05, freshIssueCr: 750, ofsCr: 744.05, marketCapCr: 9473.79,
      registrarName: "MUFG Intime India Pvt.Ltd.", logoUrl: "https://www.chittorgarh.net/images/ipo/incred-logo.png",
      website: "https://www.incredholdings.com/", rhpUrl: "https://nsearchives.nseindia.com/content/ipo/RHP_INCRDFIN.zip",
      anchor: { date: "2026-12-08", amountCr: 445.21 }, promoters: ["Bhupinder Singh", "B Singh Holdings Ltd."],
    });
    expect(inc.lots).toEqual([
      { category: "RETAIL", minLots: 1, maxLots: 13, shares: 115, amount: 14950 },
      { category: "S_HNI", minLots: 14, maxLots: 66, shares: 1610, amount: 209300 },
      { category: "B_HNI", minLots: 67, maxLots: 67, shares: 7705, amount: 1001650 },
    ]);
    expect(inc.reservation![0]).toEqual({ category: "QIB", percent: 49.86 });
    expect(inc.reservation!.map((r) => r.category)).toContain("Anchor Investor");
    expect(inc.financials).toHaveLength(4);
    expect(inc.financials![1]).toEqual({ period: "31 Mar 2026", revenueCr: 2572.72, patCr: 415.73, assetsCr: 15720.14, netWorthCr: 4348.98, borrowingCr: 10768.13 });
    expect(inc.kpis).toMatchObject({ roePercent: 14.16, rocePercent: 5.33, debtToEquity: 3, pePost: 14.77 });
    expect(inc.leadManagers).toHaveLength(5);
    expect(inc.objectsOfIssue).toHaveLength(1);
    expect(inc.about).toMatch(/^Incorporated in January/);
  });
  it("listed issue (TMC): anchor block, symbol, refs", () => {
    const f = parseChittorgarhDetail(real("chittorgarh-detail7-tmc-listed.html"), U, NOW);
    expect(f).toMatchObject({ listingDate: "2026-12-11", priceBandHigh: 642, lotSize: 23, symbol: "TMCINDIA", anchor: { date: "2026-12-03", amountCr: 246.6 }, issueSizeCr: 550 });
    expect(f.objectsOfIssue).toHaveLength(4);
    expect(f.kpis).toMatchObject({ roePercent: 75.21, patMarginPercent: -4.22 });
    expect(parseChittorgarhRefs(real("chittorgarh-detail7-tmc-listed.html"))).toEqual({ bseCode: "545049", nseSymbol: "TMCINDIA", isin: "INE1EKW01013" });
  });
  it("SME issue: 'Individual investors' lot row is the retail row; Market Maker reservation", () => {
    const f = parseChittorgarhDetail(real("chittorgarh-detail6-sme.html"), U, NOW);
    expect(f).toMatchObject({ type: "SME", exchanges: ["NSE_EMERGE"], lotSize: 1200 });
    expect(f.lots![0]).toEqual({ category: "RETAIL", minLots: 2, maxLots: 2, shares: 2400, amount: 254400 });
    expect(f.reservation!.map((r) => r.category)).toContain("Market Maker");
  });
  it("pre-pricing pages (DRHP stage) keep unknowns null instead of inventing", () => {
    const f = parseChittorgarhDetail(real("chittorgarh-detail1.html"), U, NOW);
    expect(f.priceBandHigh ?? null).toBeNull();
    expect(f.lotSize ?? null).toBeNull();
    expect(f.drhpUrl ?? null).not.toBeNull();
  });
  it("Appl Containers (priced, not yet open)", () => {
    const f = parseChittorgarhDetail(real("chittorgarh-detail3.html"), U, NOW);
    expect(f).toMatchObject({ priceBandLow: 774, priceBandHigh: 819, lotSize: 18, marketCapCr: expect.any(Number) });
    expect(f.lots![0]).toMatchObject({ category: "RETAIL", minLots: 1, shares: 18 });
  });
  it("older listed issue (Gujarat Kidney, listed 2025-12-30)", () => {
    const f = parseChittorgarhDetail(real("chittorgarh-detail-old-gksl.html"), U, NOW);
    expect(f).toMatchObject({ listingDate: "2025-12-30", priceBandHigh: 114, symbol: "GKSL", issueSizeCr: 250.8 });
    expect(f.anchor).toMatchObject({ date: "2025-12-19", amountCr: 100.01 });
    expect(parseChittorgarhRefs(real("chittorgarh-detail-old-gksl.html"))).toMatchObject({ nseSymbol: "GKSL", bseCode: "544666", isin: "INE0V0W01025" });
  });
  it("empty page yields no fields", () => expect(parseChittorgarhDetail("<html></html>", U, NOW)).toEqual({}));
});

describe("Chittorgarh subscription page (aggregator)", () => {
  it("live table + day-wise table (InCred, day 3)", () => {
    const s = parseChittorgarhSubscription(real("chittorgarh-sub-incred.html"), NOW)!;
    expect(s).toMatchObject({ source: "AGGREGATOR", total: 1.15, qib: 3.4, nii: 0.34, bnii: 0.35, snii: 0.33, retail: 0.24, employee: 0.61, updatedAt: "2026-12-11T07:24:08Z" });
    const by = Object.fromEntries(s.categories!.map((c) => [c.category, c]));
    expect(by.ANCHOR).toMatchObject({ times: 1, sharesOffered: 34247291, amountCr: 445.215 });
    expect(by.QIB_EX_ANCHOR).toMatchObject({ times: 3.4, sharesOffered: 22502257, sharesBid: 76576085, amountCr: 995.489 });
    expect(by.TOTAL).toMatchObject({ times: 1.15, sharesBid: 92510945 });
    expect(s.byDay!.map((d) => d.date)).toEqual(["2026-12-09", "2026-12-10", "2026-12-11"]);
    expect(s.byDay![0]).toMatchObject({ total: 0.36, qib: 1.71, employee: 0.14 });
  });
  it("final basis-of-allotment table of a listed issue carries applications (TMC)", () => {
    const s = parseChittorgarhSubscription(real("chittorgarh-sub-tmc-listed.html"), NOW)!;
    const by = Object.fromEntries(s.categories!.map((c) => [c.category, c]));
    expect(by.TOTAL).toMatchObject({ times: 2.37, applications: 167892, amountCr: 1306.15 });
    expect(by.RETAIL).toMatchObject({ times: 5.18, applications: 158735 });
    expect(by.QIB_EX_ANCHOR).toMatchObject({ times: 1.97, applications: 26 });
    expect(s.applications).toBe(167892);
  });
  it("older listed issue: the site shows only a preview (paywall) - totals are read, blank rows are dropped, nothing invented", () => {
    const s = parseChittorgarhSubscription(real("chittorgarh-sub-gated-old.html"), NOW)!;
    expect(s.total).toBe(3.42);
    expect(s.applications).toBe(249303);
    expect(s.categories!.map((c) => c.category)).toEqual(["TOTAL"]);
    expect(s.qib ?? null).toBeNull();
  });
  it("garbage -> null", () => expect(parseChittorgarhSubscription("<html></html>", NOW)).toBeNull());
});

describe("NSE bhavcopy (listed prices)", () => {
  const csv = real("nse-bhavcopy.csv");
  it("reads open/close/last of EQ and SM series, honours the symbol filter", () => {
    const all = parseBhavcopy(csv);
    expect(all.get("RELIANCE")).toMatchObject({ series: "EQ", open: 1320.6, close: 1278.8, last: 1278.8 });
    expect(all.get("ABH")).toMatchObject({ series: "SM", open: 30.7, close: 29.85, last: 29.75 });
    expect([...parseBhavcopy(csv, new Set(["AATMAJ"])).keys()]).toEqual(["AATMAJ"]);
  });
  it("garbage -> empty", () => expect(parseBhavcopy("<html>Access Denied</html>").size).toBe(0));
});
