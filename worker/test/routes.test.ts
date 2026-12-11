import { describe, expect, it } from "vitest";
import { handleRequest } from "../src/routes";
import { runRefresh, type SourceAdapter } from "../src/pipeline";
import * as store from "../src/store";
import type { IpoDetail, SourceRecord } from "../src/types";
import { mergeCluster } from "../src/merge";
import { mockEnv, NOW } from "./helpers";

const rec = (name: string, fields: SourceRecord["fields"]): SourceRecord => ({ source: "nse", name, fetchedAt: NOW.toISOString(), fields });
const get = (path: string, env = mockEnv()) => handleRequest(new Request("https://w.test" + path), env);

async function seeded() {
  const env = mockEnv({ ADMIN_TOKEN: "s3cret" });
  const a = mergeCluster([rec("Alpha Ltd", { openDate: "2026-12-11", closeDate: "2026-12-15", priceBandHigh: 100, type: "MAINBOARD" })], { now: NOW });
  const b = mergeCluster([rec("Beta Ltd", { openDate: "2026-12-20", closeDate: "2026-12-22", priceBandHigh: 50, type: "SME" })], { now: NOW });
  for (const d of [a, b]) await store.writeIpo(env.IPO_KV, d);
  await store.writeIndex(env.IPO_KV, { updatedAt: "2026-12-11T06:30:00Z", ipos: [a, b].map((d) => ({ ...d })) as IpoDetail[] });
  await store.writeHealth(env.IPO_KV, [{ name: "nse", lastSuccessAt: "2026-12-11T06:30:00Z", lastError: null }]);
  return { env, a, b };
}

describe("routes", () => {
  it("503 before first refresh, with error body", async () => {
    const r = await get("/v1/ipos");
    expect(r.status).toBe(503);
    expect(await r.json()).toEqual({ error: "data not ready yet" });
  });
  it("lists with filters, contract headers", async () => {
    const { env } = await seeded();
    const r = await get("/v1/ipos", env);
    expect(r.status).toBe(200);
    expect(r.headers.get("Cache-Control")).toBe("public, max-age=60");
    expect(r.headers.get("Access-Control-Allow-Origin")).toBe("*");
    const j = (await r.json()) as { updatedAt: string; ipos: { id: string }[] };
    expect(j.updatedAt).toBe("2026-12-11T06:30:00Z");
    expect(j.ipos.map((i) => i.id)).toEqual(["alpha-2026", "beta-2026"]);
    expect(((await (await get("/v1/ipos?status=OPEN", env)).json()) as { ipos: unknown[] }).ipos).toHaveLength(1);
    expect(((await (await get("/v1/ipos?type=sme", env)).json()) as { ipos: { id: string }[] }).ipos[0].id).toBe("beta-2026");
    expect(((await (await get("/v1/ipos?status=LISTED", env)).json()) as { ipos: unknown[] }).ipos).toEqual([]);
  });
  it("400 on bad filters", async () => {
    const { env } = await seeded();
    const r = await get("/v1/ipos?status=NOPE", env);
    expect(r.status).toBe(400);
    expect(((await r.json()) as { error: string }).error).toMatch(/invalid status/);
    expect((await get("/v1/ipos?type=X", env)).status).toBe(400);
  });
  it("detail + 404", async () => {
    const { env } = await seeded();
    const r = await get("/v1/ipos/alpha-2026", env);
    expect(r.status).toBe(200);
    const d = (await r.json()) as IpoDetail;
    expect(d.id).toBe("alpha-2026");
    expect(d.lots).toEqual([]);
    expect(d.subscription.byDay).toEqual([]);
    expect(d.sources.length).toBeGreaterThan(0);
    const nf = await get("/v1/ipos/zzz", env);
    expect(nf.status).toBe(404);
    expect(await nf.json()).toEqual({ error: "ipo not found" });
  });
  it("health shape", async () => {
    const { env } = await seeded();
    expect(await (await get("/v1/health", env)).json()).toEqual({ ok: true, sources: [{ name: "nse", lastSuccessAt: "2026-12-11T06:30:00Z", lastError: null }] });
    expect(await (await get("/v1/health")).json()).toEqual({ ok: true, sources: [] });
  });
  it("CORS preflight and unknown routes", async () => {
    expect((await handleRequest(new Request("https://w.test/v1/ipos", { method: "OPTIONS" }), mockEnv())).status).toBe(204);
    expect((await get("/nope")).status).toBe(404);
    expect((await handleRequest(new Request("https://w.test/v1/ipos", { method: "DELETE" }), mockEnv())).status).toBe(405);
  });
});

describe("admin refresh + pipeline resilience", () => {
  const ok: SourceAdapter = { name: "nse", stage: "A", run: async () => ({ records: [rec("Alpha Ltd", { openDate: "2026-12-11", closeDate: "2026-12-15", priceBandHigh: 100, priceBandLow: 95 })], warnings: [] }) };
  const post = (env: ReturnType<typeof mockEnv>, token?: string) =>
    handleRequest(new Request("https://w.test/v1/admin/refresh", { method: "POST", headers: token ? { Authorization: `Bearer ${token}` } : {} }), env, { adapters: [ok], now: NOW });

  it("auth required", async () => {
    const env = mockEnv({ ADMIN_TOKEN: "s3cret" });
    expect((await post(env)).status).toBe(401);
    expect((await post(env, "wrong")).status).toBe(401);
    expect((await post(mockEnv(), "x")).status).toBe(503);
    expect((await handleRequest(new Request("https://w.test/v1/admin/refresh"), env)).status).toBe(405);
  });
  it("refresh writes KV; handlers then serve it", async () => {
    const env = mockEnv({ ADMIN_TOKEN: "s3cret" });
    const r = await post(env, "s3cret");
    expect(r.status).toBe(200);
    expect(((await r.json()) as { ipos: number }).ipos).toBe(1);
    const list = (await (await get("/v1/ipos", env)).json()) as { ipos: { id: string; status: string; priceBandLow: number }[] };
    expect(list.ipos[0]).toMatchObject({ id: "alpha-2026", status: "OPEN", priceBandLow: 95 });
    const h = (await (await get("/v1/health", env)).json()) as { sources: { name: string; lastSuccessAt: string; lastError: null }[] };
    expect(h.sources[0]).toMatchObject({ name: "nse", lastSuccessAt: "2026-12-11T06:30:00.000Z", lastError: null });
  });
  it("failed source keeps last good data and records the error", async () => {
    const env = mockEnv();
    await runRefresh(env, { adapters: [ok], now: NOW });
    const failing: SourceAdapter = { name: "nse", stage: "A", run: async () => { throw new Error("HTTP 403 for nse"); } };
    const later = new Date(NOW.getTime() + 3_600_000);
    const res = await runRefresh(env, { adapters: [failing], now: later });
    expect(res.ipos).toBe(1);
    expect((await store.readIpo(env.IPO_KV, "alpha-2026"))?.priceBandHigh).toBe(100);
    const h = (await store.readHealth(env.IPO_KV))[0];
    expect(h.lastError).toBe("HTTP 403 for nse");
    expect(h.lastSuccessAt).toBe(NOW.toISOString());
  });
  it("one failing source does not block the others; hanging adapters are the adapter's timeout job", async () => {
    const env = mockEnv();
    const bad: SourceAdapter = { name: "ipowatch", stage: "A", run: async () => { throw new Error("boom"); } };
    const res = await runRefresh(env, { adapters: [bad, ok], now: NOW });
    expect(res.ipos).toBe(1);
    const hs = await store.readHealth(env.IPO_KV);
    expect(hs.find((h) => h.name === "ipowatch")?.lastError).toBe("boom");
    expect(hs.find((h) => h.name === "nse")?.lastError).toBeNull();
  });
  it("all sources failing on an empty store never writes an index", async () => {
    const env = mockEnv();
    const bad: SourceAdapter = { name: "nse", stage: "A", run: async () => { throw new Error("down"); } };
    const res = await runRefresh(env, { adapters: [bad], now: NOW });
    expect(res.ipos).toBe(0);
    expect(await store.readIndex(env.IPO_KV)).toBeNull();
  });
  it("accumulates GMP history across refreshes and drops IPOs outside retention", async () => {
    const env = mockEnv();
    const withGmp = (g: number): SourceAdapter => ({ name: "investorgain", stage: "A", run: async () => ({ records: [{ source: "investorgain", name: "Alpha Ltd", fetchedAt: NOW.toISOString(), fields: { gmp: g, priceBandHigh: 100, openDate: "2026-12-11", closeDate: "2026-12-15" } }], warnings: [] }) });
    await runRefresh(env, { adapters: [withGmp(10)], now: NOW });
    await runRefresh(env, { adapters: [withGmp(12)], now: new Date(NOW.getTime() + 86_400_000) });
    const d = (await store.readIpo(env.IPO_KV, "alpha-2026"))!;
    expect(d.gmpHistory).toEqual([{ date: "2026-12-11", gmp: 10 }, { date: "2026-12-12", gmp: 12 }]);
    // 200 days later, the (carried) record is out of retention and its detail key is deleted
    const empty: SourceAdapter = { name: "investorgain", stage: "A", run: async () => ({ records: [{ source: "investorgain", name: "Zed Ltd", fetchedAt: "x", fields: { openDate: "2027-07-01", closeDate: "2027-07-03" } }], warnings: [] }) };
    await runRefresh(env, { adapters: [empty], now: new Date("2027-06-28T00:00:00Z") });
    expect(await store.readIpo(env.IPO_KV, "alpha-2026")).toBeNull();
  });
});
