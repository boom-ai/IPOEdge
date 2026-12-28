import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import { mergeAll } from "../src/merge";
import { parseBseJson } from "../src/sources/bse";
import { parseGmpwala, parseIpomaster } from "../src/sources/gmpOpen";
import { parseIpowatch } from "../src/sources/ipowatch";
import type { SourceRecord } from "../src/types";

const real = (n: string) => readFileSync(fileURLToPath(new URL(`./fixtures/real/${n}`, import.meta.url).href), "utf8");
const NOW = new Date("2026-12-28T13:10:00Z"), T = NOW.toISOString();
const of = (r: SourceRecord[], n: string) => r.find((x) => x.name === n)?.fields.gmp;

describe("open GMP sources (captured 2026-12-28)", () => {
  const wala = parseGmpwala(real("gmp-gmpwala.html"), NOW, T), master = parseIpomaster(real("gmp-ipomaster.html"), NOW, T);
  it("reads the GMP and its time, and leaves unquoted issues out", () => {
    expect(of(wala, "Conceptia Technologies")).toBe(45);
    expect(of(wala, "Transline Technologies")).toBe(6);
    expect(of(wala, "Neptune Holidays")).toBeUndefined();
    expect(wala[0].fields.gmpUpdatedAt).toBe("2026-12-28T12:32:00Z");
    expect(of(master, "Conceptia Technologies")).toBe(50);
    expect(of(master, "Transline Technologies")).toBe(14.25);
    expect(of(master, "Shriram Food Industry")).toBeUndefined();
  });
  it("adds a GMP and a range to a known IPO, never creates one, and expires old quotes", () => {
    const base: SourceRecord = { source: "nse", name: "Conceptia Technologies Limited", fetchedAt: T, fields: { openDate: "2026-12-28", closeDate: "2026-12-30", priceBandHigh: 81 } };
    const out = mergeAll([base, ...wala, ...master], { now: NOW });
    expect(out).toHaveLength(1);
    expect(out[0]).toMatchObject({ gmp: 45, gmpLow: 45, gmpHigh: 50, estListingPrice: 126, gmpPercent: 55.56 });
    const later = mergeAll([{ ...base, fetchedAt: "2027-01-05T00:00:00Z" }, ...wala], { now: new Date("2027-01-05T00:00:00Z") });
    expect(later[0].gmp).toBeNull();
  });
});
it("ipowatch still yields upcoming issues without its GMP column", () => {
  const r = parseIpowatch(real("ipowatch-2026-12-28.html"), NOW, T);
  expect(r.map((x) => x.name)).toContain("Hindustan Coca Cola");
  expect(r.every((x) => x.fields.gmp == null)).toBe(true);
  expect(r.find((x) => x.name === "Anjali Labtech")!.fields.logoUrl).toMatch(/^https:.*anjali/);
});
it("BSE feed keeps only IPOs", () => {
  const r = parseBseJson(JSON.parse(real("bse-api-public-issue.json")), NOW, T);
  expect(r.map((x) => x.name)).toEqual(["Oswal Cables Limited", "Shriram Food Industry Limited", "Transline Technologies Limited"]);
  expect(r[0].fields).toMatchObject({ openDate: "2026-12-28", closeDate: "2026-12-30", priceBandLow: 100, priceBandHigh: 106, type: "MAINBOARD" });
});
