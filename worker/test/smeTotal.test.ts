import { expect, it } from "vitest";
import { mergeCluster } from "../src/merge";
import type { SourceRecord, SubscriptionCategory } from "../src/types";

const at = "2026-12-28T13:00:00Z";
const cat = (category: SubscriptionCategory["category"], times: number | null, sharesBid: number): SubscriptionCategory => ({ category, times, sharesOffered: 1_734_400, sharesBid, applications: null, amountCr: null });
const recs = (type: "SME" | "MAINBOARD"): SourceRecord[] => [
  { source: "nse", name: "Conceptia", fetchedAt: at, fields: { type, openDate: "2026-12-28", closeDate: "2026-12-30", subscription: { total: 34.46, source: "NSE", categories: [cat("TOTAL", 34.46, 21_320_000)] } } },
  { source: "chsub", name: "Conceptia", fetchedAt: at, fields: { subscription: { total: 37.55, source: "AGGREGATOR", categories: [cat("RETAIL", 50.42, 43_728_000), cat("TOTAL", 37.55, 65_120_000)] } } },
];
it("SME totals come from the complete table, mainboard totals from the exchange", () => {
  const sme = mergeCluster(recs("SME"), { now: new Date(at) });
  expect(sme.subscriptionTotal).toBe(37.55);
  expect(sme.subscription.source).toBe("AGGREGATOR");
  expect(sme.subscription.categories.find((c) => c.category === "TOTAL")!.sharesBid).toBe(65_120_000);
  expect(mergeCluster(recs("MAINBOARD"), { now: new Date(at) }).subscriptionTotal).toBe(34.46);
});
