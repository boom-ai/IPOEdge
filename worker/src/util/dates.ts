import type { IpoStatus } from "../types";

const MONTHS: Record<string, number> = {
  jan: 1, feb: 2, mar: 3, apr: 4, may: 5, jun: 6, jul: 7, aug: 8, sep: 9, sept: 9, oct: 10, nov: 11, dec: 12,
};
const IST_OFFSET_MS = 330 * 60_000;

const pad = (n: number) => String(n).padStart(2, "0");
const ymd = (y: number, m: number, d: number) => `${y}-${pad(m)}-${pad(d)}`;

function valid(y: number, m: number, d: number): boolean {
  if (m < 1 || m > 12 || d < 1 || d > 31) return false;
  const dt = new Date(Date.UTC(y, m - 1, d));
  return dt.getUTCMonth() === m - 1 && dt.getUTCDate() === d;
}

/** Today's calendar date in IST as yyyy-MM-dd. */
export function istDate(now: Date): string {
  return new Date(now.getTime() + IST_OFFSET_MS).toISOString().slice(0, 10);
}

export function addDays(date: string, days: number): string {
  const [y, m, d] = date.split("-").map(Number);
  return new Date(Date.UTC(y, m - 1, d + days)).toISOString().slice(0, 10);
}

export function daysBetween(a: string, b: string): number {
  const f = (s: string) => { const [y, m, d] = s.split("-").map(Number); return Date.UTC(y, m - 1, d); };
  return Math.round((f(b) - f(a)) / 86_400_000);
}

/** Year choice for year-less dates ("8-Oct"): the year that puts the date closest to `now`. */
function inferYear(m: number, d: number, now: Date): number {
  const cy = Number(istDate(now).slice(0, 4));
  const today = istDate(now);
  let best = cy, bestDist = Infinity;
  for (const y of [cy - 1, cy, cy + 1]) {
    if (!valid(y, m, d)) continue;
    const dist = Math.abs(daysBetween(today, ymd(y, m, d)));
    if (dist < bestDist) { best = y; bestDist = dist; }
  }
  return best;
}

/**
 * Tolerant date parser. Accepts: 2026-12-11, 2026-12-11T10:00:00, 11-Dec-2026, 11 Dec 2026, 11 Dec, 8-Oct,
 * Dec 11, 2026, 11/12/2026, 11-12-2026 (day-first). Year-less dates need `now`.
 */
export function parseDate(input: unknown, now?: Date): string | null {
  if (typeof input !== "string") return null;
  const s = input.trim();
  if (!s) return null;
  let m = s.match(/^(\d{4})-(\d{2})-(\d{2})(?:$|[T\s])/);
  if (m) return valid(+m[1], +m[2], +m[3]) ? ymd(+m[1], +m[2], +m[3]) : null;
  m = s.match(/(\d{1,2})(?:st|nd|rd|th)?[\s\-\/,]+([A-Za-z]{3,9})\.?[\s\-\/,]+(\d{4})/);
  if (m && MONTHS[m[2].slice(0, 3).toLowerCase()]) {
    const mo = MONTHS[m[2].slice(0, 3).toLowerCase()];
    return valid(+m[3], mo, +m[1]) ? ymd(+m[3], mo, +m[1]) : null;
  }
  m = s.match(/([A-Za-z]{3,9})\.?\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{4})/);
  if (m && MONTHS[m[1].slice(0, 3).toLowerCase()]) {
    const mo = MONTHS[m[1].slice(0, 3).toLowerCase()];
    return valid(+m[3], mo, +m[2]) ? ymd(+m[3], mo, +m[2]) : null;
  }
  m = s.match(/^(\d{1,2})[\/\-](\d{1,2})[\/\-](\d{4})/);
  if (m) return valid(+m[3], +m[2], +m[1]) ? ymd(+m[3], +m[2], +m[1]) : null;
  m = s.match(/^(\d{1,2})(?:st|nd|rd|th)?[\s\-\/]+([A-Za-z]{3,9})\b/);
  if (m && now && MONTHS[m[2].slice(0, 3).toLowerCase()]) {
    const mo = MONTHS[m[2].slice(0, 3).toLowerCase()];
    const y = inferYear(mo, +m[1], now);
    return valid(y, mo, +m[1]) ? ymd(y, mo, +m[1]) : null;
  }
  return null;
}

/** "11 Dec - 15 Dec", "11 Dec 2026 to 15 Dec 2026", "11 Dec - 15 Dec 2026" -> [open, close]. */
export function parseDateRange(input: unknown, now: Date): [string | null, string | null] {
  if (typeof input !== "string") return [null, null];
  const parts = input.split(/\s+(?:to|–|—|-)\s+|\s*[–—]\s*|\s+-\s+/i).map((p) => p.trim()).filter(Boolean);
  if (parts.length < 2) {
    const one = parseDate(input, now);
    return [one, null];
  }
  // "17 to 21 Dec, 2026": the open day has neither month nor year; borrow them from the close part.
  if (/^\d{1,2}(?:st|nd|rd|th)?$/.test(parts[0])) {
    const close = parseDate(parts[1], now);
    if (!close) return [null, null];
    const [y, m] = close.split("-").map(Number);
    const day = parseInt(parts[0], 10);
    let open = valid(y, m, day) ? ymd(y, m, day) : null;
    if (open && open > close) {                                   // range crosses a month boundary
      const py = m === 1 ? y - 1 : y, pm = m === 1 ? 12 : m - 1;
      open = valid(py, pm, day) ? ymd(py, pm, day) : null;
    }
    return [open, close];
  }
  const closeYear = parts[1].match(/\d{4}/)?.[0];
  // "11 Dec - 15 Dec 2026": open inherits the close year (and rolls back one year if it would be after close).
  let open = parseDate(parts[0], now);
  let close = parseDate(parts[1], now);
  if (closeYear && !/\d{4}/.test(parts[0]) && close) {
    const o = parseDate(`${parts[0]} ${closeYear}`);
    if (o) open = o <= close ? o : parseDate(`${parts[0]} ${+closeYear - 1}`);
  } else if (!closeYear && open && close && close < open) {
    // year-less range crossing New Year handled by inference; ensure close >= open
    close = parseDate(`${parts[1]} ${+open.slice(0, 4) + 1}`) ?? close;
  }
  return [open, close];
}

/** "3-Oct 14:54" / "11 Dec 2026 09:30" (IST wall clock) -> UTC ISO instant. */
export function parseIstDateTime(input: unknown, now: Date): string | null {
  if (typeof input !== "string") return null;
  const date = parseDate(input, now);
  if (!date) return null;
  const t = input.match(/(\d{1,2}):(\d{2})(?::(\d{2}))?/);
  const [y, mo, d] = date.split("-").map(Number);
  const h = t ? +t[1] : 0, mi = t ? +t[2] : 0, se = t?.[3] ? +t[3] : 0;
  return new Date(Date.UTC(y, mo - 1, d, h, mi, se) - IST_OFFSET_MS).toISOString().replace(".000Z", "Z");
}

export interface StatusInput {
  openDate: string | null; closeDate: string | null;
  allotmentDate: string | null; listingDate: string | null;
  hasListingPrice?: boolean;
}

/**
 * Status from IST calendar dates. The issue stays OPEN for the whole close date (bidding ends 17:00 IST,
 * we flip at IST midnight), is ALLOTTED from the basis-of-allotment date, LISTED from the listing date.
 */
export function deriveStatus(i: StatusInput, now: Date): IpoStatus {
  const today = istDate(now);
  if (i.listingDate && today >= i.listingDate) return "LISTED";
  if (i.hasListingPrice) return "LISTED";
  if (i.allotmentDate && today >= i.allotmentDate && (!i.closeDate || today > i.closeDate)) return "ALLOTTED";
  if (i.closeDate && today > i.closeDate) return "CLOSED";
  if (i.openDate && today >= i.openDate) return "OPEN";
  return "UPCOMING";
}
