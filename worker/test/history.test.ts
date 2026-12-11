import { describe, expect, it } from "vitest";
import { applyChPerformance, fromDetail, historyView, parseChPerformance, parsePastIssues, runHistoryStage, upsertListed, type HistDoc } from "../src/history";
import { emptyDetail } from "../src/merge";
import { handleRequest } from "../src/routes";
import { runRefresh } from "../src/pipeline";
import * as store from "../src/store";
import type { IpoDetail } from "../src/types";
import { MockKV, mockEnv, NOW, real, realJson } from "./helpers";

const past = () => parsePastIssues(realJson("nse-past-issues-trimmed.json"));
const BHAV = (date: string) => `SYMBOL, SERIES, DATE1, PREV_CLOSE, OPEN_PRICE, HIGH_PRICE, LOW_PRICE, LAST_PRICE, CLOSE_PRICE\nINDOFARM, EQ, ${date}, 200.00, 215.00, 230.00, 210.00, 226.00, 225.00\nANYA, SM, ${date}, 14.00, 15.00, 16.00, 14.50, 15.50, 15.75\nAWHCL, EQ, ${date}, 300.00, 330.00, 335.00, 320.00, 321.00, 322.50\n`;

function mockFetch(log: string[] = []) {
  return async (url: string): Promise<Response> => {
    log.push(url);
    if (url.includes("public-past-issues")) return new Response(real("nse-past-issues-trimmed.json"));
    if (url.includes("/236/1/") && url.endsWith("mainboard?search=&v=1")) return new Response(real("ch-rep236-cur-main-trimmed.json"));
    if (url.includes("/236/1/")) return new Response(real("ch-rep236-cur-sme-trimmed.json"));
    const m = url.match(/sec_bhavdata_full_(\d{2})(\d{2})(\d{4})\.csv/);
    if (m) {
      const d = new Date(`${m[3]}-${m[2]}-${m[1]}T00:00:00Z`).getUTCDay();
      if (d === 0 || d === 6) return new Response("not found", { status: 404 });
      return new Response(BHAV(`${m[1]}-Dec-${m[3]}`));
    }
    return new Response("nope", { status: 404 });
  };
}

describe("history parsers", () => {
  it("NSE past issues: equity + SME only, ids, dates, issue price", () => {
    const h = past();
    expect(h).toHaveLength(7);                                   // the DEBT row is dropped
    const by = Object.fromEntries(h.map((x) => [x.symbol, x]));
    expect(by.INDOFARM).toMatchObject({ name: "Indo Farm Equipment Limited", type: "MAINBOARD", exchanges: ["NSE"], openDate: "2024-12-31", closeDate: expect.any(String), listingDate: "2025-01-07", issuePrice: 215, id: "indo-farm-equipment-2024" });
    expect(by.ANYA).toMatchObject({ type: "SME", exchanges: ["NSE_EMERGE"], listingDate: "2025-01-02", issuePrice: 14 });
    expect(by.SFABTECH).toMatchObject({ listingDate: null, issuePrice: 70 });      // no final price yet -> upper band, not invented
    expect(by.TRAVELPLUS.openDate).toBe("2026-12-04");
    expect(by.INDOFARM.listingOpen).toBeNull();
  });
  it("chittorgarh performance tracker rows (current year)", () => {
    const rows = parseChPerformance(realJson("ch-rep236-cur-main-trimmed.json"));
    expect(rows[1]).toMatchObject({ name: "Monomark Engineering (India) Ltd.", symbol: "MONOMARK", issuePrice: 65, listingClose: 84.62, currentPrice: 77.59, listingDate: "2026-12-09" });
    expect(rows[0].symbol).toBeNull();                                           // BSE-only listing has no NSE symbol
    expect(rows[4]).toMatchObject({ issuePrice: null, listingClose: null, currentPrice: null });
  });
  it("tracker rows are appended when NSE does not know them (BSE-only listings)", () => {
    const out = applyChPerformance([], parseChPerformance(realJson("ch-rep236-cur-main-trimmed.json")), "MAINBOARD", 2026, "2026-12-11");
    expect(out.map((x) => x.name)).toEqual(["Encube Ethicals Ltd.", "Monomark Engineering (India) Ltd.", "Swara Baby Products Ltd.", "Matangi Rubber Ltd.", "Integris Medtech Ltd."]);
    const enc = out.find((x) => x.name.startsWith("Encube"))!;
    expect(enc).toMatchObject({ exchanges: ["BSE"], issuePrice: 657, listingClose: 996.15, currentPrice: 996.75, currentGainPercent: 51.71 });
  });
});

describe("history stage D", () => {
  it("tick 1 reads the NSE list for all years (one call), later ticks backfill prices; no-op ticks write nothing", async () => {
    const env = mockEnv();
    const kv = env.IPO_KV as unknown as MockKV;
    let puts = 0;
    const origPut = kv.put.bind(kv);
    kv.put = async (k: string, v: string) => { puts++; return origPut(k, v); };
    const log: string[] = [];
    const f = mockFetch(log);

    const r1 = await runHistoryStage(env.IPO_KV, f as never, NOW);
    expect(r1.did).toBe("base");
    expect(log).toHaveLength(1);
    expect(puts).toBe(7);                                            // 2020..2026, one write per year
    const d2024 = (await store.readHistory(env.IPO_KV, 2024))!;
    expect(d2024.ipos.map((x) => x.symbol).sort()).toEqual(["ANYA", "INDOFARM"]);

    log.length = 0;
    const r2 = await runHistoryStage(env.IPO_KV, f as never, NOW);
    expect(r2.did).toBe("listing");
    expect(log.some((u) => u.includes("/236/1/"))).toBe(true);       // current-year tracker (2 calls)
    expect(log.filter((u) => u.includes("sec_bhavdata")).length).toBeGreaterThan(0);
    expect(log.length).toBeLessThanOrEqual(12);
    const d = (await store.readHistory(env.IPO_KV, 2024))!;
    const indo = d.ipos.find((x) => x.symbol === "INDOFARM")!;
    expect(indo).toMatchObject({ listingOpen: 215, listingClose: 225, listingGainPercent: 0 });
    expect(d.ipos.find((x) => x.symbol === "ANYA")).toMatchObject({ listingOpen: 15, listingClose: 15.75, listingGainPercent: 7.14 });
    expect((await store.readHistory(env.IPO_KV, 2021))!.ipos[0]).toMatchObject({ symbol: "CMSINFO", listingOpen: null });   // not in that day's file
    const cy = (await store.readHistory(env.IPO_KV, 2026))!;
    expect(cy.ipos.find((x) => x.name.startsWith("Matangi"))).toMatchObject({ listingClose: 181.6, currentPrice: 180.15 });

    // keep ticking: everything gets resolved, bounded work per tick
    for (let i = 0; i < 6; i++) { log.length = 0; await runHistoryStage(env.IPO_KV, f as never, NOW); expect(log.length).toBeLessThanOrEqual(12); }
    const after = (await store.readHistory(env.IPO_KV, 2024))!;
    expect(after.ipos.find((x) => x.symbol === "INDOFARM")).toMatchObject({ currentPrice: 225, currentGainPercent: 4.65 });
    // a settled state costs no KV writes
    puts = 0; log.length = 0;
    await runHistoryStage(env.IPO_KV, f as never, new Date(NOW.getTime() + 3_600_000));
    expect(puts).toBe(0);
  });
  it("a failing source never wipes stored data", async () => {
    const env = mockEnv();
    await runHistoryStage(env.IPO_KV, mockFetch() as never, NOW);
    const before = (await store.readHistory(env.IPO_KV, 2024))!;
    const res = await runHistoryStage(env.IPO_KV, (async () => new Response("down", { status: 503 })) as never, new Date(NOW.getTime() + 8 * 86_400_000));
    expect(res.warnings.length).toBeGreaterThan(0);
    expect((await store.readHistory(env.IPO_KV, 2024))!.ipos).toEqual(before.ipos);
  });
  it("runRefresh stage D is wired in and stays within the subrequest budget", async () => {
    const env = mockEnv();
    let used = 0;
    const res = await runRefresh(env, { stage: "D", now: NOW, fetch: mockFetch() as never, onBudget: (b) => { used = b.limit; } });
    expect(res.stage).toBe("D");
    expect(res.subrequests).toBeLessThanOrEqual(used);
    expect((await store.readHealth(env.IPO_KV)).find((h) => h.name === "history")?.lastError).toBeNull();
  });
});

describe("live LISTED issues feed history", () => {
  const listed = (): IpoDetail => ({
    ...emptyDetail(), id: "tmc-transformers-india-2026", name: "TMC Transformers (India) Limited", status: "LISTED", symbol: "TMCINDIA", type: "MAINBOARD",
    exchanges: ["NSE", "BSE"], openDate: "2026-12-04", closeDate: "2026-12-08", listingDate: "2026-12-11", priceBandLow: 611, priceBandHigh: 642, lotSize: 23,
    issueSizeCr: 550, listingPrice: 700, listingGainPercent: 9.03, currentPrice: 705, registrar: { code: "MUFG", name: "MUFG Intime" },
    subscription: { ...emptyDetail().subscription, total: 2.37, qib: 1.97, nii: 5.27, retail: 5.18 }, gmpHistory: [{ date: "2026-12-10", gmp: 12 }, { date: "2026-12-11", gmp: 14 }],
  });
  it("fromDetail keeps subscription totals, GMP at listing and prices", () => {
    expect(fromDetail(listed())).toMatchObject({ subscriptionTotal: 2.37, qib: 1.97, nii: 5.27, retail: 5.18, gmpAtListing: 14, listingOpen: 700, listingGainPercent: 9.03, currentGainPercent: 9.81, lotSize: 23, issuePrice: 642 });
  });
  it("upsertListed merges into an existing NSE-sourced row without erasing its fields", () => {
    const base = past().find((x) => x.symbol === "TRAVELPLUS")!;
    const doc: HistDoc = { year: 2026, updatedAt: "x", baseAt: "x", chAt: null, priceAt: null, tried: [], ipos: [base] };
    const docs = new Map([[2026, doc]]);
    expect(upsertListed(docs, [listed()], NOW).size).toBe(1);
    expect(doc.ipos).toHaveLength(2);                              // different issue -> new row
    expect(upsertListed(docs, [listed()], NOW).size).toBe(0);      // idempotent -> no write
    expect(doc.ipos.find((x) => x.symbol === "TMCINDIA")!.id).toBe("tmc-transformers-india-2026");
  });
});

describe("GET /v1/history and history fallback of /v1/ipos/{id}", () => {
  async function seeded() {
    const env = mockEnv();
    const f = mockFetch();
    for (let i = 0; i < 4; i++) await runHistoryStage(env.IPO_KV, f as never, NOW);
    return env;
  }
  const get = (env: ReturnType<typeof mockEnv>, path: string) => handleRequest(new Request(`https://x${path}`), env, { now: NOW });
  it("lists years 2020..today, filters by year/type/q", async () => {
    const env = await seeded();
    const all = (await (await get(env, "/v1/history")).json()) as { years: number[]; ipos: { name: string; type: string; symbol: string }[]; updatedAt: string };
    expect(all.years).toEqual([2026, 2025, 2024, 2023, 2022, 2021, 2020]);
    expect(all.updatedAt).toBeTruthy();
    expect(all.ipos.length).toBeGreaterThanOrEqual(10);
    const sme24 = (await (await get(env, "/v1/history?year=2024&type=SME")).json()) as { ipos: { symbol: string }[] };
    expect(sme24.ipos.map((x) => x.symbol)).toEqual(["ANYA"]);
    const q = (await (await get(env, "/v1/history?q=cms%20info")).json()) as { ipos: { symbol: string }[] };
    expect(q.ipos.map((x) => x.symbol)).toEqual(["CMSINFO"]);
    expect((await get(env, "/v1/history?year=abc")).status).toBe(400);
    expect((await get(env, "/v1/history?type=FOO")).status).toBe(400);
  });
  it("a history id opens as a partial IpoDetail", async () => {
    const env = await seeded();
    const r = await get(env, "/v1/ipos/indo-farm-equipment-2024");
    expect(r.status).toBe(200);
    const d = (await r.json()) as IpoDetail;
    expect(d).toMatchObject({ id: "indo-farm-equipment-2024", status: "LISTED", symbol: "INDOFARM", priceBandHigh: 215, listingPrice: 215, listingDate: "2025-01-07", lots: [], leadManagers: [] });
    expect(d.subscription.categories).toEqual([]);
    expect((await get(env, "/v1/ipos/nonexistent-2024")).status).toBe(404);
  });
  it("historyView on an empty store still answers with the year list", () => {
    expect(historyView(new Map(), NOW, {}).years).toHaveLength(7);
  });
});
