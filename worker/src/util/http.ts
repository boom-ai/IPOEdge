import { FETCH_TIMEOUT_MS } from "../config";

export type FetchFn = (input: string, init?: RequestInit) => Promise<Response>;

export interface SourceCtx {
  fetch: FetchFn;
  now: Date;
  /** Records this source produced on its last successful run (for caching / partial failure). */
  previous: SourceRecord[];
  /** Records from the earlier-phase sources (exchange + GMP), used to decide what to look up. */
  known: SourceRecord[];
}
import type { SourceRecord } from "../types";
import { SUBREQUEST_LIMIT } from "../config";

export async function fetchWithTimeout(
  f: FetchFn, url: string, init: RequestInit = {}, ms = FETCH_TIMEOUT_MS,
): Promise<Response> {
  const ctl = new AbortController();
  const timer = setTimeout(() => ctl.abort(), ms);
  try {
    return await f(url, { ...init, signal: ctl.signal });
  } catch (e) {
    if (ctl.signal.aborted) throw new Error(`timeout after ${ms}ms: ${url}`);
    throw e;
  } finally {
    clearTimeout(timer);
  }
}

export async function getText(f: FetchFn, url: string, init: RequestInit = {}, ms = FETCH_TIMEOUT_MS): Promise<string> {
  const r = await fetchWithTimeout(f, url, init, ms);
  if (!r.ok) throw new Error(`HTTP ${r.status} for ${url}`);
  return r.text();
}

export async function getJson(f: FetchFn, url: string, init: RequestInit = {}, ms = FETCH_TIMEOUT_MS): Promise<unknown> {
  const txt = await getText(f, url, init, ms);
  try { return JSON.parse(txt); } catch { throw new Error(`non-JSON response (${txt.slice(0, 60).replace(/\s+/g, " ")}) from ${url}`); }
}

export function setCookies(r: Response): string[] {
  const h = r.headers as Headers & { getSetCookie?: () => string[] };
  const list = typeof h.getSetCookie === "function" ? h.getSetCookie() : (h.get("set-cookie") ?? "").split(/,(?=\s*[A-Za-z0-9_\-]+=)/);
  return list.map((c) => c.split(";")[0].trim()).filter((c) => c.includes("="));
}

// ---------------------------------------------------------------------------
// Per-invocation subrequest budget
// ---------------------------------------------------------------------------
export class BudgetExceeded extends Error {
  constructor(limit: number) { super(`subrequest budget exhausted (${limit})`); this.name = "BudgetExceeded"; }
}
export interface Budget { limit: number; used: number }
export const createBudget = (limit = SUBREQUEST_LIMIT): Budget => ({ limit, used: 0 });

/** Wrap a fetch so that it refuses (without touching the network) once `budget.limit` calls were made. */
export function budgeted(f: FetchFn, budget: Budget): FetchFn {
  return (input, init) => {
    if (budget.used >= budget.limit) return Promise.reject(new BudgetExceeded(budget.limit));
    budget.used++;
    return f(input, init);
  };
}
