import type { HistDoc } from "./history";
import type { Health, HealthSource, IpoDetail, IpoSummary, SourceName, SourceRecord } from "./types";

export const KEYS = {
  index: "ipos:index",
  ipo: (id: string) => `ipo:${id}`,
  health: "health",
  src: (n: SourceName) => `src:${n}`,
  idMap: "idmap",
  ids: "ipos:ids",
  history: (year: number) => `history:${year}`,
} as const;

export interface IndexDoc { updatedAt: string; ipos: IpoSummary[] }
export interface SrcDoc { fetchedAt: string; records: SourceRecord[] }

async function getJson<T>(kv: KVNamespace, key: string): Promise<T | null> {
  return (await kv.get(key, "json")) as T | null;
}
const put = (kv: KVNamespace, key: string, v: unknown) => kv.put(key, JSON.stringify(v));

/** Keys whose values change every run without the data changing; ignored when deciding whether to write. */
const VOLATILE = new Set(["fetchedAt", "updatedAt", "lastSuccessAt"]);
function stable(v: unknown): string {
  return JSON.stringify(v, (k, x) => (VOLATILE.has(k) ? undefined : x));
}
function stampOf(doc: unknown): string | null {
  if (Array.isArray(doc)) return doc.map((d) => (d as { lastSuccessAt?: string })?.lastSuccessAt ?? "").sort().pop() || null;
  const o = doc as { updatedAt?: string; fetchedAt?: string } | null;
  return o?.updatedAt ?? o?.fetchedAt ?? null;
}

/**
 * Free-plan KV allows only 1000 writes/day, so skip a write when nothing but timestamps changed.
 * A write is still forced when the stored top-level stamp is older than `refreshMs` (keeps "updatedAt" honest).
 */
export async function putIfChanged(kv: KVNamespace, key: string, value: unknown, refreshMs = 0, now = new Date()): Promise<boolean> {
  const existing = (await kv.get(key, "json")) as unknown;
  if (existing !== null && stable(existing) === stable(value)) {
    const st = stampOf(existing);
    if (!refreshMs || (st && now.getTime() - Date.parse(st) < refreshMs)) return false;
  }
  await put(kv, key, value);
  return true;
}

export const readIndex = (kv: KVNamespace) => getJson<IndexDoc>(kv, KEYS.index);
export const readIpo = (kv: KVNamespace, id: string) => getJson<IpoDetail>(kv, KEYS.ipo(id));
export const readSrc = (kv: KVNamespace, n: SourceName) => getJson<SrcDoc>(kv, KEYS.src(n));
export const readHealth = async (kv: KVNamespace): Promise<HealthSource[]> => (await getJson<HealthSource[]>(kv, KEYS.health)) ?? [];
export const readIdMap = async (kv: KVNamespace) => (await getJson<Record<string, string>>(kv, KEYS.idMap)) ?? {};

export const writeIndex = (kv: KVNamespace, d: IndexDoc, now = new Date()) => putIfChanged(kv, KEYS.index, d, 30 * 60_000, now);
export const writeIpo = (kv: KVNamespace, d: IpoDetail) => putIfChanged(kv, KEYS.ipo(d.id), d);
export const writeSrc = (kv: KVNamespace, n: SourceName, d: SrcDoc) => putIfChanged(kv, KEYS.src(n), d);
export const writeHealth = (kv: KVNamespace, h: HealthSource[], now = new Date()) => putIfChanged(kv, KEYS.health, h, 30 * 60_000, now);
export const writeIdMap = (kv: KVNamespace, m: Record<string, string>) => putIfChanged(kv, KEYS.idMap, m);
export const readHistory = (kv: KVNamespace, year: number) => getJson<HistDoc>(kv, KEYS.history(year));
/** One KV write per changed year doc (timestamp-only changes are skipped). */
export const writeHistory = (kv: KVNamespace, d: HistDoc) => putIfChanged(kv, KEYS.history(d.year), d);
export const readIds = async (kv: KVNamespace) => (await getJson<string[]>(kv, KEYS.ids)) ?? [];
export const writeIds = (kv: KVNamespace, ids: string[]) => putIfChanged(kv, KEYS.ids, ids);
export const deleteIpo = (kv: KVNamespace, id: string) => kv.delete(KEYS.ipo(id));

export function toHealth(sources: HealthSource[]): Health {
  return { ok: true, sources };
}
