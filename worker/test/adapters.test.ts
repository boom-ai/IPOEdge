import { describe, expect, it } from "vitest";
import { pickDetailTargets, runNseDetails, runNseLists } from "../src/sources/nse";
import { runChittorgarh } from "../src/sources/chittorgarh";
import type { SourceRecord } from "../src/types";
import { runIpowatch } from "../src/sources/ipowatch";
import { fetchWithTimeout, type FetchFn } from "../src/util/http";
import { fixture, NOW } from "./helpers";

function fakeFetch(routes: Record<string, () => Response>, log: { url: string; cookie: string | null }[] = []): FetchFn {
  return async (url, init) => {
    const h = new Headers(init?.headers);
    log.push({ url, cookie: h.get("cookie") });
    for (const [k, v] of Object.entries(routes)) if (url.includes(k)) return v();
    return new Response("not found", { status: 404 });
  };
}

describe("NSE adapter (mock fetch)", () => {
  it("does the cookie handshake first and reuses cookies on API calls", async () => {
    const log: { url: string; cookie: string | null }[] = [];
    const home = () => { const h = new Headers(); h.append("set-cookie", "nsit=abc; Path=/; HttpOnly"); h.append("set-cookie", "nseappid=xyz; Path=/"); return new Response("<html/>", { headers: h }); };
    const js = (body: string) => () => new Response(body, { headers: { "content-type": "application/json" } });
    const f = fakeFetch({
      "/api/all-upcoming-issues": js(fixture("nse_upcoming.json")),
      "/api/ipo-current-issue": js(fixture("nse_current.json")),
      "nseindia.com/": home,
    }, log);
    // order matters: specific API routes are checked first because they appear first in the object
    const res = await runNseLists({ fetch: f, now: NOW, previous: [], known: [] });
    expect(log[0].url).toBe("https://www.nseindia.com/");
    expect(log[0].cookie).toBeNull();
    for (const l of log.slice(1)) expect(l.cookie).toBe("nsit=abc; nseappid=xyz");
    expect(log).toHaveLength(3);                                   // handshake + 2 lists, nothing else
    const a = res.records.find((r) => r.ref?.symbol === "ATOMBERG")!;
    expect(a.fields).toMatchObject({ openDate: "2026-12-11", subscription: { total: 1.5 } });
    expect(res.records).toHaveLength(3);
  });
  it("still reads the lists when the home page is refused", async () => {
    const f = fakeFetch({
      "/api/all-upcoming-issues": () => new Response(fixture("nse_upcoming.json")),
      "/api/ipo-current-issue": () => new Response(fixture("nse_current.json")),
      "nseindia.com/": () => new Response("denied", { status: 403 }),
    });
    expect((await runNseLists({ fetch: f, now: NOW, previous: [], known: [] })).records).toHaveLength(3);
  });
  it("throws when both lists fail", async () => {
    const f = fakeFetch({ "/api/": () => new Response("x", { status: 401 }), "nseindia.com/": () => new Response("", { headers: { "set-cookie": "a=b" } }) });
    await expect(runNseLists({ fetch: f, now: NOW, previous: [], known: [] })).rejects.toThrow(/lists failed/);
  });
});

describe("other adapters + timeout", () => {
  it("ipowatch adapter", async () => {
    const f = fakeFetch({ "ipowatch.in": () => new Response(fixture("ipowatch_gmp.html")) });
    expect((await runIpowatch({ fetch: f, now: NOW, previous: [], known: [] })).records).toHaveLength(4);
  });
  it("ipowatch layout change -> error (so stale data is kept)", async () => {
    const f = fakeFetch({ "ipowatch.in": () => new Response("<html>redesign</html>") });
    await expect(runIpowatch({ fetch: f, now: NOW, previous: [], known: [] })).rejects.toThrow(/no GMP rows/);
  });
  it("fetchWithTimeout aborts", async () => {
    const hang: FetchFn = (_u, init) => new Promise((_res, rej) => init?.signal?.addEventListener("abort", () => rej(new Error("aborted"))));
    await expect(fetchWithTimeout(hang, "https://x.test/", {}, 20)).rejects.toThrow(/timeout after 20ms/);
  });
});

describe("NSE detail stage + chittorgarh round-robin", () => {
  const nseRec = (symbol: string, open: string, close: string): SourceRecord => ({ source: "nse", name: symbol + " Ltd", fetchedAt: "x", fields: { openDate: open, closeDate: close }, ref: { symbol, series: "EQ" } });
  it("picks OPEN first, then just-closed, then soon-opening; ignores the rest; honours cap", () => {
    const known = [nseRec("UP", "2026-12-15", "2026-12-17"), nseRec("FAR", "2027-02-01", "2027-02-03"), nseRec("CLS", "2026-12-04", "2026-12-08"), nseRec("OLD", "2026-11-01", "2026-11-03"), nseRec("OPN", "2026-12-10", "2026-12-12")];
    expect(pickDetailTargets(known, [], NOW, 10).map((r) => r.ref!.symbol)).toEqual(["OPN", "CLS", "UP"]);
  });
  it("detail stage fetches only targets and emits nsedetail records", async () => {
    const log: { url: string; cookie: string | null }[] = [];
    const f = fakeFetch({
      "/api/ipo-detail": () => new Response(fixture("nse_ipo_detail.json")),
      "nseindia.com/": () => new Response("", { headers: { "set-cookie": "a=b" } }),
    }, log);
    const known = [nseRec("OPN", "2026-12-10", "2026-12-12"), nseRec("FAR", "2027-02-01", "2027-02-03")];
    const res = await runNseDetails({ fetch: f, now: NOW, previous: [], known });
    expect(log).toHaveLength(2);
    expect(res.records[0]).toMatchObject({ source: "nsedetail", name: "OPN Ltd", fields: { lotSize: 118, subscription: { total: 1.5 } } });
    expect((await runNseDetails({ fetch: f, now: NOW, previous: [], known: [nseRec("FAR", "2027-02-01", "2027-02-03")] })).records).toEqual([]);
    expect(log).toHaveLength(2);                                     // no targets -> zero network calls, not even a handshake
  });
  it("chittorgarh polls least-recently-polled first and skips pages polled < 6h ago", async () => {
    const urls: string[] = [];
    const f: FetchFn = async (u) => { urls.push(u); return new Response(u.includes("dashboard") || u.includes("report") ? fixture("chittorgarh_dashboard.html") : fixture("chittorgarh_atomberg.html")); };
    const known: SourceRecord[] = [{ source: "nse", name: "Atomberg Technologies Limited", fetchedAt: "x", fields: {} }, { source: "nse", name: "Govindah Nutrition Limited", fetchedAt: "x", fields: {} }];
    const recent = new Date(NOW.getTime() - 2 * 3_600_000).toISOString();
    const previous: SourceRecord[] = [{ source: "chittorgarh", name: "Atomberg Technologies Ltd", fetchedAt: recent, fields: {}, ref: { chittorgarhId: "2701", polledAt: recent } }];
    await runChittorgarh({ fetch: f, now: NOW, previous, known });
    expect(urls.filter((u) => /\/ipo\/.*-ipo\/\d+/.test(u))).toEqual(["https://www.chittorgarh.com/ipo/govindah-nutrition-ipo/2702/"]);
  });
});
