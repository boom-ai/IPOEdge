import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { expect, it } from "vitest";
import { runChsub } from "../src/sources/chsub";
import type { SourceRecord } from "../src/types";

it("finds open issues by another source's dates and reads SME category ratios", async () => {
  const html = readFileSync(fileURLToPath(new URL("./fixtures/real/chittorgarh-sub-sme-2026-12-28.html", import.meta.url).href), "utf8");
  const at = "2026-12-28T13:00:00Z", urls: string[] = [];
  const known: SourceRecord[] = [
    { source: "chittorgarh", name: "Conceptia Technologies", fetchedAt: at, fields: {}, ref: { url: "https://www.chittorgarh.com/ipo/conceptia-technologies-ipo/3330/" } },
    { source: "chittorgarh", name: "Old Co", fetchedAt: at, fields: {}, ref: { url: "https://www.chittorgarh.com/ipo/old-co-ipo/1/" } },
    { source: "investorgain", name: "Conceptia Technologies", fetchedAt: at, fields: { openDate: "2026-12-28", closeDate: "2026-12-30" } },
  ];
  const r = await runChsub({ now: new Date(at), previous: [], known, fetch: async (u) => { urls.push(u); return new Response(html); } });
  expect(urls).toEqual(["https://www.chittorgarh.com/ipo_subscription/conceptia-technologies-ipo/3330/"]);
  const cats = r.records[0].fields.subscription!.categories!;
  for (const c of ["QIB_EX_ANCHOR", "NII", "BNII", "SNII", "RETAIL", "TOTAL"]) expect(cats.find((x) => x.category === c)?.times, c).toBeGreaterThan(0);
});
