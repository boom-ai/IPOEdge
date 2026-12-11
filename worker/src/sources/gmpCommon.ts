import type { Cell } from "../util/html";
import { parseNumber } from "../util/num";

export function cellText(rec: Record<string, Cell>, ...needles: RegExp[]): string | null {
  for (const re of needles) for (const [k, v] of Object.entries(rec)) if (re.test(k) && v.text) return v.text;
  return null;
}

/** "350", "+₹40", "-5", "₹0.6", "-" -> number | null. A bare dash / "NA" is unknown. */
export function parseGmp(s: string | null): number | null {
  if (!s) return null;
  const t = s.replace(/−/g, "-").trim();
  if (/^[-–—]+$/.test(t) || /^(na|n\/a|--|tbd)$/i.test(t)) return null;
  return parseNumber(t);
}

/** Aggregators usually show only the upper band; a lone number is the high end, low stays unknown. */
export function bandHighOnly(s: string | null | undefined): { low: number | null; high: number | null } {
  if (!s) return { low: null, high: null };
  const nums = s.replace(/,/g, "").match(/\d+(?:\.\d+)?/g)?.map(Number) ?? [];
  if (nums.length === 0) return { low: null, high: null };
  if (nums.length === 1) return { low: null, high: nums[0] };
  return { low: Math.min(nums[0], nums[1]), high: Math.max(nums[0], nums[1]) };
}
