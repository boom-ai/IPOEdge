import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { fileKv } from "../scripts/fileKv";
import { gmpTrend } from "../scripts/gmpTrend";

describe("fileKv", () => {
  it("round-trips, returns null when missing and deletes", async () => {
    const kv = fileKv(mkdtempSync(join(tmpdir(), "kv-")));
    expect(await kv.get("ipo:a/b", "json")).toBeNull();
    await kv.put("ipo:a/b", JSON.stringify({ x: 1 }));
    expect(await kv.get("ipo:a/b", "json")).toEqual({ x: 1 });
    await kv.delete("ipo:a/b");
    expect(await kv.get("ipo:a/b", "json")).toBeNull();
  });
});
describe("gmpTrend", () => {
  it("ignores unknown days and compares the last two known ones", () => {
    expect(gmpTrend([{ date: "2026-12-03", gmp: 30 }, { date: "2026-12-01", gmp: 20 }, { date: "2026-12-02", gmp: null }]).gmpChange).toBe(10);
    expect(gmpTrend([{ date: "2026-12-01", gmp: 20 }]).gmpChange).toBeNull();
    expect(gmpTrend([])).toEqual({ gmpTrend: [], gmpChange: null });
  });
});
