import { describe, expect, it } from "vitest";
import { BudgetExceeded, budgeted, createBudget } from "../src/util/http";
import { runRefresh, stageFor, ADAPTERS } from "../src/pipeline";
import { SUBREQUEST_LIMIT } from "../src/config";
import * as store from "../src/store";
import type { SourceRecord } from "../src/types";
import { fixture, mockEnv, NOW } from "./helpers";

describe("subrequest budget", () => {
  it("hard-stops without touching the network", async () => {
    let calls = 0;
    const f = budgeted(async () => { calls++; return new Response("ok"); }, createBudget(3));
    for (let i = 0; i < 3; i++) await f("https://x.test/");
    await expect(f("https://x.test/")).rejects.toBeInstanceOf(BudgetExceeded);
    expect(calls).toBe(3);
  });
  it("limit is safely under 45", () => expect(SUBREQUEST_LIMIT).toBeLessThan(45));

  it("a stage with a flood of work never exceeds the limit (stage C, 60 open IPOs)", async () => {
    const env = mockEnv();
    const nse: SourceRecord[] = Array.from({ length: 60 }, (_, i) => ({
      source: "nse", name: `Co${i} Ltd`, fetchedAt: NOW.toISOString(),
      fields: { openDate: "2026-12-10", closeDate: "2026-12-12", priceBandHigh: 100 }, ref: { symbol: `C${i}`, series: "EQ" },
    }));
    await store.writeSrc(env.IPO_KV, "nse", { fetchedAt: NOW.toISOString(), records: nse });
    let net = 0, b: { used: number } | undefined;
    const fetchFn = async (u: string) => {
      net++;
      if (u === "https://www.nseindia.com/") return new Response("", { headers: { "set-cookie": "a=b" } });
      return new Response(fixture("nse_ipo_detail.json").replace(/"bidDetails"/, '"x"'));   // no bids -> second call per issue
    };
    const res = await runRefresh(env, { adapters: ADAPTERS, stage: "C", fetch: fetchFn, now: NOW, onBudget: (x) => (b = x) });
    expect(net).toBeLessThanOrEqual(SUBREQUEST_LIMIT);
    expect(b!.used).toBe(net);
    expect(res.subrequests).toBeLessThan(45);
  });

  it("budget is per invocation (fresh counter each run)", async () => {
    const env = mockEnv();
    const seen: { used: number }[] = [];
    for (let i = 0; i < 2; i++) await runRefresh(env, { adapters: [], stage: "A", fetch: async () => new Response(""), now: NOW, onBudget: (x) => seen.push(x) });
    expect(seen[0]).not.toBe(seen[1]);
  });
});

describe("stage rotation", () => {
  it("rotates A,B,C on 10-minute ticks and per hour for hourly crons", () => {
    const t = (iso: string) => new Date(iso);
    const seq = ["2026-12-11T04:00:00Z", "2026-12-11T04:10:00Z", "2026-12-11T04:20:00Z", "2026-12-11T04:30:00Z"].map((i) => stageFor(t(i), "*/10 3-12 * * 1-5"));
    expect(new Set(seq.slice(0, 3)).size).toBe(3);
    expect(seq[3]).toBe(seq[0]);
    const h = ["2026-12-11T20:00:00Z", "2026-12-11T21:00:00Z", "2026-12-11T22:00:00Z"].map((i) => stageFor(t(i), "0 * * * 0,6"));
    expect(new Set(h).size).toBe(3);
  });
  it("stage runs only its own adapters", async () => {
    const env = mockEnv();
    const ran: string[] = [];
    const mk = (name: "nse" | "chittorgarh", stage: "A" | "B") => ({ name, stage, run: async () => { ran.push(name); return { records: [], warnings: [] }; } });
    await runRefresh(env, { adapters: [mk("nse", "A"), mk("chittorgarh", "B")], stage: "B", now: NOW });
    expect(ran).toEqual(["chittorgarh"]);
  });
});

describe("KV write minimisation (free plan: 1000 writes/day)", () => {
  it("skips writes when only timestamps change", async () => {
    const env = mockEnv();
    expect(await store.putIfChanged(env.IPO_KV, "k", { a: 1, fetchedAt: "t1" })).toBe(true);
    expect(await store.putIfChanged(env.IPO_KV, "k", { a: 1, fetchedAt: "t2" })).toBe(false);
    expect(await store.putIfChanged(env.IPO_KV, "k", { a: 2, fetchedAt: "t2" })).toBe(true);
  });
  it("refreshes the stamp after refreshMs", async () => {
    const env = mockEnv();
    const t0 = new Date("2026-12-11T06:00:00Z");
    await store.putIfChanged(env.IPO_KV, "k", { a: 1, updatedAt: t0.toISOString() }, 1_800_000, t0);
    const t1 = new Date(t0.getTime() + 10 * 60_000), t2 = new Date(t0.getTime() + 31 * 60_000);
    expect(await store.putIfChanged(env.IPO_KV, "k", { a: 1, updatedAt: t1.toISOString() }, 1_800_000, t1)).toBe(false);
    expect(await store.putIfChanged(env.IPO_KV, "k", { a: 1, updatedAt: t2.toISOString() }, 1_800_000, t2)).toBe(true);
  });
  it("a repeat refresh with identical data writes (almost) nothing", async () => {
    const env = mockEnv();
    const kv = env.IPO_KV as unknown as { put: (k: string, v: string) => Promise<void> };
    let puts = 0; const orig = kv.put.bind(kv); kv.put = async (k, v) => { puts++; return orig(k, v); };
    const adapter = { name: "ipowatch" as const, stage: "A" as const, run: async () => ({ records: [{ source: "ipowatch" as const, name: "A Ltd", fetchedAt: "x", fields: { gmp: 5, priceBandHigh: 100, openDate: "2026-12-11", closeDate: "2026-12-15" } }], warnings: [] }) };
    await runRefresh(env, { adapters: [adapter], now: NOW });
    const first = puts; puts = 0;
    await runRefresh(env, { adapters: [adapter], now: new Date(NOW.getTime() + 600_000) });
    expect(first).toBeGreaterThan(3);
    expect(puts).toBe(0);
  });
});
