import type { Registrar, RegistrarCode } from "../types";

const RULES: [RegExp, RegistrarCode][] = [
  [/mufg|link\s*intime|intime/i, "MUFG"],
  [/kfin|karvy|kfintech/i, "KFINTECH"],
  [/bigshare/i, "BIGSHARE"],
  [/cameo/i, "CAMEO"],
  [/skyline/i, "SKYLINE"],
  [/purva/i, "PURVA"],
  [/maashitla|mashitla/i, "MAASHITLA"],
  [/integrated\s+registry|integrated\s+reg/i, "INTEGRATED"],
  [/beetal/i, "BEETAL"],
  [/alankit/i, "ALANKIT"],
  [/maheshwari/i, "MAHESHWARI"],
  [/\bcil\b|central\s+depository.*services.*india|cdsl\s+ventures/i, "CIL"],
];

export function normalizeRegistrar(name: string | null | undefined): Registrar | null {
  if (!name) return null;
  const n = name.replace(/\s+/g, " ").trim();
  if (!n) return null;
  for (const [re, code] of RULES) if (re.test(n)) return { code, name: n };
  return { code: "OTHER", name: n };
}
