import { describe, expect, it } from "vitest";
import { runNseQuote } from "../src/sources/nsequote";
import { stageFor } from "../src/pipeline";
import type { SourceRecord } from "../src/types";
import { NOW } from "./helpers";

const csv = (d: string) => `SYMBOL, SERIES, DATE1, PREV_CLOSE, OPEN_PRICE, HIGH_PRICE, LOW_PRICE, LAST_PRICE, CLOSE_PRICE\nINDOFARM, EQ, ${d}, 200.00, 215.00, 230.00, 210.00, 226.00, 225.00\n`;

describe("listed prices from the NSE bhavcopy archive", () => {
  const known: SourceRecord[] = [{ source: "nse", name: "Indo Farm Equipment Limited", fetchedAt: NOW.toISOString(), fields: { listingDate: "2026-12-09" }, ref: { symbol: "INDOFARM", series: "EQ" } }];
  it("listing open/close from the listing-day file, current price from the latest trading day", async () => {
    const urls: string[] = [];
    const f = async (u: string) => { urls.push(u); return new Response(csv(u.includes("09122026") ? "09-Dec-2026" : "11-Dec-2026")); };
    const { records } = await runNseQuote({ fetch: f as never, now: NOW, previous: [], known });
    expect(urls).toHaveLength(2);
    expect(urls[0]).toContain("sec_bhavdata_full_11122026.csv");
    expect(records).toHaveLength(1);
    expect(records[0].fields).toMatchObject({ listingPrice: 215, listingClose: 225, currentPrice: 225, listingDate: "2026-12-09" });
    expect(records[0].ref).toMatchObject({ symbol: "INDOFARM", priceDate: "2026-12-11" });
  });
  it("walks back over a missing (holiday/weekend/unpublished) day and keeps a known listing price", async () => {
    const f = async (u: string) => (u.includes("11122026") ? new Response("no", { status: 404 }) : new Response(csv("10-Dec-2026")));
    const prev: SourceRecord = { source: "nsequote", name: "Indo Farm Equipment Limited", fetchedAt: "x", fields: { listingPrice: 215, listingClose: 225 }, ref: { symbol: "INDOFARM", priceDate: "2026-12-10" } };
    const { records } = await runNseQuote({ fetch: f as never, now: NOW, previous: [prev], known });
    expect(records[0].fields).toMatchObject({ listingPrice: 215, currentPrice: 225 });
    expect(records[0].ref!.priceDate).toBe("2026-12-10");
  });
  it("no candidates -> no calls", async () => {
    let n = 0;
    await runNseQuote({ fetch: (async () => { n++; return new Response(""); }) as never, now: NOW, previous: [], known: [] });
    expect(n).toBe(0);
  });
});

describe("stage rotation", () => {
  it("history (D) runs once per six 10-minute slots; live stages A and C twice", () => {
    const seen: string[] = [];
    for (let i = 0; i < 6; i++) seen.push(stageFor(new Date(Date.UTC(2026, 11, 11, 0, i * 10)), "*/10 * * * *"));
    expect(seen.sort()).toEqual(["A", "A", "B", "C", "C", "D"]);
  });
});
