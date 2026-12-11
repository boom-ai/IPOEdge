import overridesJson from "../overrides.json";

export interface Overrides { aliases: Record<string, string>; symbols: Record<string, string> }
export const OVERRIDES: Overrides = overridesJson as Overrides;

const STOP = new Set([
  "limited", "ltd", "ipo", "sme", "pvt", "private", "the", "nse", "bse", "emerge", "mainboard", "fpo", "issue",
  "and", "of",
]);

/** lowercase, drop (…) notes, punctuation, filler words ("limited", "ipo", "sme", "ltd" ...). */
export function normalizeName(name: string): string {
  return tokens(name).join(" ");
}

export function tokens(name: string): string[] {
  return name
    .toLowerCase()
    .replace(/\([^)]*\)/g, " ")
    .replace(/&/g, " ")
    .replace(/[^a-z0-9\s]/g, " ")
    .split(/\s+/)
    .filter((t) => t && !STOP.has(t));
}

/** Normalized name after applying the alias override map. */
export function canonicalKey(name: string, ov: Overrides = OVERRIDES): string {
  const n = normalizeName(name);
  return ov.aliases[n] ? normalizeName(ov.aliases[n]) : n;
}

export function namesMatch(a: string, b: string, ov: Overrides = OVERRIDES): boolean {
  const ka = canonicalKey(a, ov), kb = canonicalKey(b, ov);
  if (!ka || !kb) return false;
  if (ka === kb) return true;
  const ta = new Set(ka.split(" ")), tb = new Set(kb.split(" "));
  let common = 0;
  for (const t of ta) if (tb.has(t)) common++;
  const min = Math.min(ta.size, tb.size);
  const jaccard = common / (ta.size + tb.size - common);
  if (jaccard >= 0.66) return true;
  return min >= 3 && common / min >= 0.8;
}

export function slugify(name: string): string {
  return name
    .toLowerCase()
    .replace(/&/g, " and ")
    .replace(/\([^)]*\)/g, " ")
    .replace(/\b(limited|ltd|ipo)\b/g, " ")
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "");
}

/** Strip aggregator decorations: "Foo Ltd IPO", "Foo BSE SME", "Foo NSE SME". Returns clean name + hints. */
export function cleanDisplayName(raw: string): { name: string; sme: boolean; exchange: "NSE_EMERGE" | "BSE_SME" | null } {
  let name = raw.replace(/\s+/g, " ").trim();
  let exchange: "NSE_EMERGE" | "BSE_SME" | null = null;
  let sme = false;
  const m = name.match(/\s+(BSE|NSE)\s+SME\s*$/i);
  if (m) { sme = true; exchange = m[1].toUpperCase() === "BSE" ? "BSE_SME" : "NSE_EMERGE"; name = name.slice(0, m.index); }
  else if (/\s+SME\s*$/i.test(name)) { sme = true; name = name.replace(/\s+SME\s*$/i, ""); }
  name = name
    .replace(/\s*\((Upcoming|Open|Closed|Listed|Live)\)\s*$/i, "")
    .replace(/\s+IPO\s*$/i, "")
    .replace(/\s+(Upcoming|Open|Closed|Listed)\s*$/i, "")
    .trim();
  return { name, sme, exchange };
}
