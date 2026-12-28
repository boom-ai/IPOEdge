import { BROWSER_UA } from "../config";
import type { Fields, SourceRecord, SourceResult, SubCategoryCode, Subscription, SubscriptionByDay, SubscriptionCategory } from "../types";
import { BudgetExceeded, getText, type SourceCtx } from "../util/http";
import { parseTables, stripTags, type Row } from "../util/html";
import { parseDate } from "../util/dates";
import { parseNumber, round2 } from "../util/num";
import { addDays, istDate } from "../util/dates";
import { namesMatch } from "../util/names";

/**
 * chittorgarh subscription page: https://www.chittorgarh.com/ipo_subscription/<slug>/<id>/
 * Three tables (layouts verified against test/fixtures/real/chittorgarh-sub-*.html):
 *  1. live  : Category | Subscription (x) | Shares Offered* | Shares bid for | Total Amt* (₹ Cr.)     (open + just-closed issues)
 *  2. daily : Date | QIB (Ex Anchor) | NII | NII (> ₹10L) | NII (< ₹10L) | Retail | EMP | Total        (times, one row per day)
 *  3. final : "Basis of Allotment (Final Subscription)" two-row header (group row + leaf row), rows keyed by
 *             "No. of applications", "No. of shares applied", "Amount collected", "No. of times subscribed", ...
 */
const SCALAR: Partial<Record<SubCategoryCode, keyof Subscription>> = {
  TOTAL: "total", QIB: "qib", NII: "nii", BNII: "bnii", SNII: "snii", RETAIL: "retail",
  EMPLOYEE: "employee", SHAREHOLDER: "shareholder", POLICYHOLDER: "policyholder",
};

export function chCategory(label: string): SubCategoryCode | null {
  const l = label.replace(/\s+/g, " ").trim().toLowerCase();
  if (!l) return null;
  if (/^anchor/.test(l)) return "ANCHOR";
  if (/^total qib/.test(l)) return "QIB";
  if (/qib/.test(l) && /(ex\.?\s*anchor)/.test(l)) return "QIB_EX_ANCHOR";
  if (/^ex\.?\s*anchor/.test(l)) return "QIB_EX_ANCHOR";
  if (/^qib|qualified/.test(l)) return "QIB";
  if (/bnii|(nii|hni).*(>|above|more than)|^above/.test(l)) return "BNII";
  if (/snii|(nii|hni).*(<|below|less than)|^below/.test(l)) return "SNII";
  if (/^total nii|^nii|non[\s-]*inst|^hni/.test(l)) return "NII";
  if (/retail|^rii|^individual/.test(l)) return "RETAIL";   // SME issues call the retail bucket "Individual Investors"
  if (/^emp/.test(l)) return "EMPLOYEE";
  if (/share\s*holder/.test(l)) return "SHAREHOLDER";
  if (/polic/.test(l)) return "POLICYHOLDER";
  if (/^total/.test(l)) return "TOTAL";
  return null;
}

const MONTHS = ["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"];
const dateTexts = (text: string): string[] =>
  [...text.matchAll(/\b(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\.?\s+(\d{1,2}),?\s+(\d{4})/g)].map((m) => parseDate(`${m[1]} ${m[2]}, ${m[3]}`) ?? "").filter(Boolean);

/** "December 11, 2026 12:54:08 PM" (IST) -> UTC instant. */
export function parseIstAmPm(text: string): string | null {
  const m = text.match(/\b([A-Z][a-z]+)\s+(\d{1,2}),\s+(\d{4})\s+(\d{1,2}):(\d{2})(?::(\d{2}))?\s*([AP]M)/i);
  if (!m) return null;
  const mo = MONTHS.indexOf(m[1].slice(0, 3).toLowerCase());
  if (mo < 0) return null;
  let h = Number(m[4]) % 12;
  if (/pm/i.test(m[7])) h += 12;
  return new Date(Date.UTC(Number(m[3]), mo, Number(m[2]), h, Number(m[5]), Number(m[6] ?? 0)) - 330 * 60_000).toISOString().replace(".000Z", "Z");
}

/** Day label "Dec 9 (Day 1)" -> ISO date, with the year taken from the issue window printed at the top of the page. */
export function dayLabelDate(label: string, window: string[]): string | null {
  const m = label.match(/\b(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\.?\s+(\d{1,2})\b/i);
  if (!m || !window.length) return null;
  const years = [...new Set(window.map((d) => d.slice(0, 4)))];
  const lo = window[0], hi = window[window.length - 1];
  for (const y of years) {
    const d = parseDate(`${m[1]} ${m[2]}, ${y}`);
    if (d && d >= addDays(lo, -1) && d <= addDays(hi, 1)) return d;
  }
  return null;
}

const num = (t: string | undefined): number | null => (t === undefined || t === "" || /^[-–—]+$/.test(t) ? null : parseNumber(t));

function parseLive(rows: Row[]): SubscriptionCategory[] {
  const out: SubscriptionCategory[] = [];
  for (const r of rows.slice(1)) {
    const code = chCategory(r[0]?.text ?? "");
    if (!code || r.length < 4 || out.some((c) => c.category === code)) continue;
    out.push({ category: code, times: num(r[1]?.text), sharesOffered: num(r[2]?.text), sharesBid: num(r[3]?.text), applications: null, amountCr: num(r[4]?.text) });
  }
  return out;
}

function parseDaily(rows: Row[], window: string[]): SubscriptionByDay[] {
  const head = rows[0].map((c) => c.text.toLowerCase());
  const keyOf = (h: string): keyof SubscriptionByDay | null => {
    const c = chCategory(h);
    return c === "QIB" || c === "QIB_EX_ANCHOR" ? "qib" : c === "NII" ? "nii" : c === "BNII" ? "bnii" : c === "SNII" ? "snii" : c === "RETAIL" ? "retail"
      : c === "EMPLOYEE" ? "employee" : c === "SHAREHOLDER" ? "shareholder" : c === "TOTAL" ? "total" : null;
  };
  const cols = head.map(keyOf);
  const out: SubscriptionByDay[] = [];
  for (const r of rows.slice(1)) {
    const date = dayLabelDate(r[0].text, window);
    if (!date) continue;
    const row: SubscriptionByDay = { date, total: null, qib: null, nii: null, bnii: null, snii: null, retail: null, employee: null, shareholder: null };
    cols.forEach((k, i) => { if (k && k !== "date" && i > 0) (row as unknown as Record<string, number | null>)[k] = num(r[i]?.text); });
    out.push(row);
  }
  return out;
}

/** Two-row grouped header -> leaf labels (colspan-aware), then value rows keyed by their first cell. */
function parseFinal(tableHtml: string): SubscriptionCategory[] {
  const trs = [...tableHtml.matchAll(/<tr[\s\S]*?<\/tr>/gi)].map((t) => t[0]);
  const cellsOf = (tr: string) => [...tr.matchAll(/<t([dh])\b([^>]*)>([\s\S]*?)<\/t\1>/gi)].map((c) => ({ th: c[1].toLowerCase() === "h", span: Number(c[2].match(/colspan\s*=\s*["']?(\d+)/i)?.[1] ?? 1), text: stripTags(c[3]) }));
  const heads = trs.map(cellsOf).filter((cs) => cs.length && cs.every((c) => c.th || false) || (cs.length && cs[0].th));
  const headRows = heads.slice(0, 2);
  if (!headRows.length) return [];
  const [top, sub] = headRows.length === 2 ? headRows : [headRows[0], []];
  const leaves: string[] = [];
  let si = 0;
  for (const c of top.slice(1)) {                       // skip the "Category" cell
    if (c.span > 1 && sub.length) { for (let k = 0; k < c.span; k++) leaves.push(sub[si++]?.text ?? ""); }
    else leaves.push(c.text);
  }
  const cats = leaves.map((l) => chCategory(l));
  const byCat = new Map<SubCategoryCode, SubscriptionCategory>();
  const cell = (code: SubCategoryCode) => {
    let c = byCat.get(code);
    if (!c) { c = { category: code, times: null, sharesOffered: null, sharesBid: null, applications: null, amountCr: null }; byCat.set(code, c); }
    return c;
  };
  for (const tr of trs) {
    const cs = cellsOf(tr);
    if (!cs.length || cs[0].th) continue;
    const label = cs[0].text.toLowerCase();
    const vals = cs.slice(1).map((c) => c.text);
    const field: keyof SubscriptionCategory | null =
      /^no\. of applications/.test(label) ? "applications" : /^no\. of shares applied/.test(label) ? "sharesBid"
        : /^amount collected/.test(label) ? "amountCr" : /^no\. of times/.test(label) ? "times" : /^allocation/.test(label) ? "sharesOffered" : null;
    if (!field) continue;
    vals.forEach((v, i) => { const code = cats[i]; if (code) (cell(code) as unknown as Record<string, number | null>)[field] = num(v); });
  }
  return [...byCat.values()];
}

export function parseChittorgarhSubscription(html: string, now: Date): Partial<Subscription> | null {
  const top = stripTags(html.slice(Math.max(0, html.search(/<h1/i)), Math.max(0, html.search(/<h1/i)) + 6000));
  const window = dateTexts(top.slice(0, 600)).slice(0, 2);
  const tables = parseTables(html);
  const tableHtmls = [...html.matchAll(/<table[\s\S]*?<\/table>/gi)].map((t) => t[0]);

  let live: SubscriptionCategory[] = [];
  let daily: SubscriptionByDay[] = [];
  for (const rows of tables) {
    const h0 = rows[0]?.map((c) => c.text.toLowerCase()) ?? [];
    if (!live.length && h0[0] === "category" && h0.some((h) => /subscription \(x\)/.test(h))) live = parseLive(rows);
    else if (!daily.length && h0[0] === "date" && h0.length > 3) daily = parseDaily(rows, window);
  }
  let final: SubscriptionCategory[] = [];
  const fi = tableHtmls.findIndex((t) => /no\. of applications/i.test(t) && /no\. of times subscribed/i.test(t));
  if (fi >= 0) final = parseFinal(tableHtmls[fi]);

  // final (basis of allotment) numbers are authoritative and carry applications; live rows fill any category they lack
  const empty = (c: SubscriptionCategory) => c.times === null && c.sharesOffered === null && c.sharesBid === null && c.applications === null && c.amountCr === null;
  const cats: SubscriptionCategory[] = final.filter((c) => !empty(c));   // gated/preview tables leave blank cells
  for (const c of live) if (!cats.some((x) => x.category === c.category)) cats.push(c);
  if (!cats.length && !daily.length) return null;

  const sub: Partial<Subscription> = { categories: cats, byDay: daily, source: "AGGREGATOR" };
  for (const c of cats) {
    const k = SCALAR[c.category];
    if (k && c.times !== null) (sub as Record<string, unknown>)[k] = round2(c.times);
  }
  // exchange convention: "QIB" = the non-anchor portion
  const qx = cats.find((c) => c.category === "QIB_EX_ANCHOR");
  if (qx?.times != null) sub.qib = round2(qx.times);
  const totalApps = cats.find((c) => c.category === "TOTAL")?.applications;
  if (totalApps != null) sub.applications = totalApps;
  const asOf = parseIstAmPm(stripTags(html.match(/subscribed[^<]{0,400}?by\s+([A-Z][a-z]+ \d{1,2}, \d{4} \d{1,2}:\d{2}:\d{2} [AP]M)/i)?.[1] ?? ""));
  sub.updatedAt = asOf ?? parseIstAmPm(top);
  return sub;
}

/** Stage C: subscription pages of issues that are open or closed within the last 4 days (+ listed ones lacking final numbers). */
export async function runChsub(ctx: SourceCtx): Promise<SourceResult> {
  const fetchedAt = ctx.now.toISOString();
  const today = istDate(ctx.now);
  const wantUrls = ctx.known.filter((r) => r.source === "chittorgarh" && r.ref?.url);
  const near = (r: SourceRecord): boolean => {
    // The detail page often lacks dates, so take them from whichever source knows this issue.
    const same = [r, ...ctx.known.filter((k) => k !== r && namesMatch(k.name, r.name))];
    const f = {
      openDate: same.find((k) => k.fields.openDate)?.fields.openDate,
      closeDate: same.find((k) => k.fields.closeDate)?.fields.closeDate,
      listingDate: same.find((k) => k.fields.listingDate)?.fields.listingDate,
    };
    const o = f.openDate ?? null, c = f.closeDate ?? null;
    if (o && c && o <= today && today <= addDays(c, 4)) return true;
    return !!f.listingDate && f.listingDate <= today && f.listingDate >= addDays(today, -3);
  };
  const isOpen = (r: SourceRecord): boolean => [r, ...ctx.known.filter((k) => namesMatch(k.name, r.name))]
    .some((k) => !!k.fields.openDate && !!k.fields.closeDate && k.fields.openDate <= today && today <= k.fields.closeDate);
  const targets = wantUrls.filter(near).sort((a, b) => Number(isOpen(b)) - Number(isOpen(a))).slice(0, 10);
  const warnings: string[] = [];
  const records: SourceRecord[] = [];
  for (const t of targets) {
    const url = t.ref!.url.replace("/ipo/", "/ipo_subscription/");
    try {
      const html = await getText(ctx.fetch, url, { headers: { "User-Agent": BROWSER_UA, Accept: "text/html,*/*" } });
      const sub = parseChittorgarhSubscription(html, ctx.now);
      if (sub) records.push({ source: "chsub", name: t.name, fetchedAt, fields: { subscription: { ...sub, updatedAt: sub.updatedAt ?? fetchedAt } } satisfies Fields, ref: { url } });
    } catch (e) {
      warnings.push(`${t.name}: ${(e as Error).message}`);
      if (e instanceof BudgetExceeded) break;
    }
  }
  if (!records.length && warnings.length) throw new Error(warnings.join("; "));
  return { records, warnings };
}
