/**
 * Serverless-free backend: runs the same refresh pipeline as the Worker, but on a GitHub runner, and writes static JSON
 * that the app reads from the repo's `data` branch. No Cloudflare account, secrets or variables are needed.
 *
 * Usage: tsx scripts/publish.ts <dir> [--full]
 *   <dir>/state/  pipeline state (what KV held)      <dir>/v1/  files the app reads
 */
import { existsSync, mkdirSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { historyToDetail, historyView, readDocs } from "../src/history";
import { emptyDetail } from "../src/merge";
import { runRefresh, type Stage } from "../src/pipeline";
import * as store from "../src/store";
import { fileKv } from "./fileKv";
import { gmpTrend } from "./gmpTrend";
import type { Env } from "../src/types";

const dir = process.argv[2];
if (!dir) throw new Error("usage: publish.ts <dir> [--full]");
const full = process.argv.includes("--full");
const stateDir = join(dir, "state"), out = join(dir, "v1");

const kv = fileKv(stateDir);
const env = { IPO_KV: kv } as Env;
const first = !existsSync(join(out, "ipos.json"));
const started = Date.now();
const MAX_BACKFILL_MS = 12 * 60_000;

async function stage(s: Stage) {
  const r = await runRefresh(env, { stage: s, now: new Date() });
  console.log(`stage ${s}: ${r.ipos} ipos, ${r.subrequests} requests`);
}

await stage("A");
for (let i = 0; i < (first || full ? 5 : 1); i++) await stage("B");
await stage("C");
if (first) await stage("C");

// History: one step normally; keep stepping while there is listing-day backfill left.
let prev = "";
for (let i = 0; i < 150 && Date.now() - started < MAX_BACKFILL_MS; i++) {
  await stage("D");
  const docs = await readDocs(kv, new Date());
  const sig = JSON.stringify([...docs.values()].map((d) => [d.year, d.tried.length, d.baseAt, d.chAt, d.priceAt]));
  if (sig === prev) break;
  prev = sig;
}

const now = new Date();
const idx = await store.readIndex(kv);
if (!idx || !idx.ipos.length) throw new Error("no IPO data was produced; keeping the previously published files");
const list = idx.ipos;

const write = (p: string, v: unknown) => writeFileSync(join(out, p), JSON.stringify(v));
rmSync(join(out, "ipos"), { recursive: true, force: true });
mkdirSync(join(out, "ipos"), { recursive: true });
mkdirSync(join(out, "history"), { recursive: true });

const docs = await readDocs(kv, now);
const hist = new Map([...docs.values()].flatMap((d) => d.ipos.map((h) => [h.id, h] as const)));
const summaries = [];
for (const s0 of list) {
  // Listed prices of issues without a live NSE symbol are known only to the history (bhavcopy + performance tracker).
  const h = s0.status === "LISTED" ? hist.get(s0.id) : undefined;
  const fill = h ? {
    symbol: s0.symbol ?? h.symbol,
    listingPrice: s0.listingPrice ?? h.listingOpen,
    currentPrice: s0.currentPrice ?? h.currentPrice,
    listingGainPercent: s0.listingGainPercent ?? h.listingGainPercent,
  } : {};
  const d = await store.readIpo(kv, s0.id);
  if (d) write(`ipos/${s0.id}.json`, { ...d, ...fill });
  summaries.push({ ...s0, ...fill, ...gmpTrend(d?.gmpHistory ?? []) });
}
write("ipos.json", { updatedAt: now.toISOString(), ipos: summaries });

const live = new Set(list.map((i) => i.id));
for (const [year, doc] of docs) {
  write(`history/${year}.json`, historyView(new Map([[year, doc]]), now, { year }));
  for (const h of doc.ipos) if (!live.has(h.id)) write(`ipos/${h.id}.json`, historyToDetail(h, emptyDetail));
}
write("history/all.json", historyView(docs, now, {}));
const health = await store.readHealth(kv);
write("health.json", { ...store.toHealth(health), updatedAt: now.toISOString() });

const has = (f: (i: (typeof list)[number]) => unknown) => list.filter((i) => f(i) !== null).length;
console.log(`published ${list.length} IPOs (gmp ${has((i) => i.gmp)}, upcoming ${list.filter((i) => i.status === "UPCOMING").length}, subscription ${has((i) => i.subscriptionTotal)}, logo ${has((i) => i.logoUrl)}), history ${[...docs.values()].reduce((n, d) => n + d.ipos.length, 0)}, files ${readdirSync(join(out, "ipos")).length}`);
for (const h of health) console.log(`  ${h.name}: ok=${h.lastSuccessAt ?? "never"}${h.lastError ? ` err=${h.lastError}` : ""}`);
