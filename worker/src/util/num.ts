/** First number in a string ("₹1,234.50 Cr" -> 1234.5, "-5 (3%)" -> -5). null when none. */
export function parseNumber(s: unknown): number | null {
  if (typeof s === "number") return Number.isFinite(s) ? s : null;
  if (typeof s !== "string") return null;
  const t = s.replace(/,/g, "").replace(/−/g, "-");
  const m = t.match(/[-+]?\d+(?:\.\d+)?(?:[eE][-+]?\d+)?/);
  if (!m) return null;
  const n = Number(m[0]);
  return Number.isFinite(n) ? n : null;
}

/** All numbers in a string, in order. */
export function allNumbers(s: string): number[] {
  const out: number[] = [];
  for (const m of s.replace(/,/g, "").matchAll(/\d+(?:\.\d+)?/g)) out.push(Number(m[0]));
  return out;
}

/** "Rs.140 to Rs.147", "₹120 - ₹127", "₹127", "140-147" -> {low, high}. */
export function parsePriceBand(s: unknown): { low: number | null; high: number | null } {
  if (typeof s !== "string") return { low: null, high: null };
  const nums = allNumbers(s);
  if (nums.length === 0) return { low: null, high: null };
  if (nums.length === 1) return { low: nums[0], high: nums[0] };
  return { low: Math.min(nums[0], nums[1]), high: Math.max(nums[0], nums[1]) };
}

/** Value in crore only if the text says so ("₹101.35 Cr"). "14.22 Cr Shares" is a share count -> null. */
export function parseCrore(s: unknown): number | null {
  if (typeof s !== "string") return null;
  if (/shares?/i.test(s) && !/aggregating/i.test(s)) return null;
  const m = s.replace(/,/g, "").match(/(\d+(?:\.\d+)?)\s*(?:cr\b|crore)/i);
  return m ? Number(m[1]) : null;
}

/**
 * "37,45,000 shares\n(agg. up to ₹306.72 Cr)" / "₹925.00 Cr" -> crore amount. Placeholders ("₹[.] Cr") and plain share counts -> null.
 * The amount must be explicitly in crore; a bare share count is never turned into money here.
 */
export function parseAggCrore(s: unknown): number | null {
  if (typeof s !== "string") return null;
  const t = s.replace(/,/g, "");
  const agg = t.match(/agg(?:regating|\.)?\s*(?:up\s*to\s*)?₹?\s*(\d+(?:\.\d+)?)\s*(?:cr\b|crore)/i);
  if (agg) return Number(agg[1]);
  if (/shares?/i.test(t)) return null;
  const m = t.match(/₹?\s*(\d+(?:\.\d+)?)\s*(?:cr\b|crore)/i);
  return m ? Number(m[1]) : null;
}

export function round2(n: number): number {
  return Math.round(n * 100) / 100;
}
