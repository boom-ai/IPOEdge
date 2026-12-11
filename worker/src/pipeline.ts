import { RETENTION_DAYS } from "./config";
import { carryHistory, mergeAll, toSummary } from "./merge";
import * as store from "./store";
import type { Env, HealthSource, SourceName, SourceRecord, SourceResult } from "./types";
import { budgeted, createBudget, type Budget, type FetchFn, type SourceCtx } from "./util/http";
import { addDays, istDate } from "./util/dates";
import { canonicalKey } from "./util/names";
import { runBse } from "./sources/bse";
import { runChittorgarh } from "./sources/chittorgarh";
import { runInvestorgain } from "./sources/investorgain";
import { runIpowatch } from "./sources/ipowatch";
import { runNseDetails, runNseLists } from "./sources/nse";
import { runNseQuote } from "./sources/nsequote";

/**
 * Work is split over three stages rotated across cron ticks so that one invocation stays far below the
 * free-plan limit of 50 subrequests:
 *   A: NSE lists + BSE + GMP sources              (<= ~7 calls)
 *   B: chittorgarh discovery + <= 15 detail pages (<= ~17 calls)
 *   C: NSE detail/bid for OPEN issues + quotes    (<= ~30 calls)
 * Every stage ends with a merge of everything stored in KV, so the served data is always complete.
 */
export type Stage = "A" | "B" | "C";
export interface SourceAdapter { name: SourceName; stage: Stage; run: (ctx: SourceCtx) => Promise<SourceResult> }

export const ADAPTERS: SourceAdapter[] = [
  { name: "nse", stage: "A", run: runNseLists },
  { name: "bse", stage: "A", run: runBse },
  { name: "investorgain", stage: "A", run: runInvestorgain },
  { name: "ipowatch", stage: "A", run: runIpowatch },
  { name: "chittorgarh", stage: "B", run: runChittorgarh },
  { name: "nsedetail", stage: "C", run: runNseDetails },
  { name: "nsequote", stage: "C", run: runNseQuote },
];

const STAGES: Stage[] = ["A", "B", "C"];

/** Stage for a cron tick: 10-minute crons rotate per 10-minute slot, hourly crons rotate per hour. */
export function stageFor(now: Date, cron?: string): Stage {
  const slot = cron && !cron.startsWith("*/10") ? Math.floor(now.getTime() / 3_600_000) : Math.floor(now.getTime() / 600_000);
  return STAGES[slot % 3];
}

/** Sources whose lists drop old issues: keep the last good record of issues that vanished (within retention). */
const CARRY: SourceName[] = ["nse", "nsedetail", "bse", "investorgain", "ipowatch", "chittorgarh"];

export function carryForward(prev: SourceRecord[], next: SourceRecord[], now: Date): SourceRecord[] {
  const cutoff = addDays(istDate(now), -RETENTION_DAYS);
  const have = new Set(next.map((r) => canonicalKey(r.name)));
  const kept = prev.filter((r) => {
    if (have.has(canonicalKey(r.name))) return false;
    const f = r.fields;
    const ref = f.listingDate ?? f.allotmentDate ?? f.closeDate ?? f.openDate;
    return !!ref && ref >= cutoff;
  });
  return [...next, ...kept];
}

export interface RefreshDeps {
  fetch: FetchFn; adapters: SourceAdapter[]; now: Date;
  /** Which stage to run. Default: rotate by time (production) / all provided adapters (when `adapters` is injected). */
  stage: Stage | "all";
  cron: string;
  /** Receives the per-invocation budget (exposed for tests/diagnostics). */
  onBudget: (b: Budget) => void;
}

export interface RefreshSummary { stage: Stage | "all"; ipos: number; subrequests: number; sources: HealthSource[] }

export async function runRefresh(env: Env, deps?: Partial<RefreshDeps>): Promise<RefreshSummary> {
  const now = deps?.now ?? new Date();
  const all = deps?.adapters ?? ADAPTERS;
  const stage: Stage | "all" = deps?.stage ?? (deps?.adapters ? "all" : stageFor(now, deps?.cron));
  const budget = createBudget();
  deps?.onBudget?.(budget);
  const f = budgeted(deps?.fetch ?? ((u, i) => fetch(u, i)), budget);
  const kv = env.IPO_KV;
  const nowIso = now.toISOString();

  const health = new Map<string, HealthSource>((await store.readHealth(kv)).map((h) => [h.name, h]));
  const stored = new Map<SourceName, SourceRecord[]>();
  for (const a of all) stored.set(a.name, (await store.readSrc(kv, a.name))?.records ?? []);

  const runOne = async (a: SourceAdapter) => {
    const previous = stored.get(a.name) ?? [];
    const known = all.filter((x) => x.name !== a.name).flatMap((x) => stored.get(x.name) ?? []);
    const h = health.get(a.name) ?? { name: a.name, lastSuccessAt: null, lastError: null };
    try {
      const res = await a.run({ fetch: f, now, previous, known });
      let records = res.records;
      if (CARRY.includes(a.name)) records = carryForward(previous, records, now);
      await store.writeSrc(kv, a.name, { fetchedAt: nowIso, records });
      stored.set(a.name, records);
      health.set(a.name, { name: a.name, lastSuccessAt: nowIso, lastError: res.warnings.length ? `partial: ${res.warnings.slice(0, 3).join(" | ").slice(0, 400)}` : null });
    } catch (e) {
      // keep last good data for this source (already in `stored`)
      health.set(a.name, { ...h, name: a.name, lastError: String((e as Error)?.message ?? e).slice(0, 500) });
    }
  };

  const todo = all.filter((a) => stage === "all" || a.stage === stage);
  // Stage A fans out (few calls each); B and C run sequentially so budget use is deterministic and ordered.
  if (stage === "A") await Promise.all(todo.map(runOne));
  else for (const a of ["A", "B", "C"] as Stage[]) for (const x of todo.filter((t) => t.stage === a)) await runOne(x);

  const allRecords = all.flatMap((a) => stored.get(a.name) ?? []);
  const idMap = await store.readIdMap(kv);
  const merged = mergeAll(allRecords, { now, idMap });

  const details = [];
  for (const d of merged) details.push(carryHistory(await store.readIpo(kv, d.id), d, now));

  const sources = all.map((a) => health.get(a.name)).filter((h): h is HealthSource => !!h);
  // Safety: never wipe good data because every source failed.
  if (details.length === 0 && allRecords.length === 0) {
    await store.writeHealth(kv, [...health.values()], now);
    return { stage, ipos: 0, subrequests: budget.used, sources };
  }
  for (const d of details) await store.writeIpo(kv, d);
  const oldIds = await store.readIds(kv);
  const ids = details.map((d) => d.id);
  for (const id of oldIds) if (!ids.includes(id)) await store.deleteIpo(kv, id);
  await store.writeIds(kv, ids);
  await store.writeIdMap(kv, idMap);
  await store.writeIndex(kv, { updatedAt: nowIso, ipos: details.map(toSummary) }, now);
  await store.writeHealth(kv, [...health.values()], now);
  return { stage, ipos: details.length, subrequests: budget.used, sources };
}
