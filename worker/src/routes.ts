import * as store from "./store";
import type { Env, IpoStatus, IpoType } from "./types";
import { historyToDetail, historyView, readDocs } from "./history";
import { emptyDetail } from "./merge";
import { runRefresh, type RefreshDeps } from "./pipeline";

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Access-Control-Allow-Headers": "Authorization, Content-Type",
};

function json(body: unknown, status = 200, cache = "public, max-age=60"): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": cache, ...CORS },
  });
}
const err = (message: string, status: number, cache?: string) => json({ error: message }, status, cache);

const STATUSES: IpoStatus[] = ["UPCOMING", "OPEN", "CLOSED", "ALLOTTED", "LISTED"];
const TYPES: IpoType[] = ["MAINBOARD", "SME"];

function timingSafeEqual(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let r = 0;
  for (let i = 0; i < a.length; i++) r |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return r === 0;
}

export async function handleRequest(req: Request, env: Env, deps?: Partial<RefreshDeps>): Promise<Response> {
  const url = new URL(req.url);
  const path = url.pathname.replace(/\/+$/, "") || "/";
  if (req.method === "OPTIONS") return new Response(null, { status: 204, headers: CORS });

  try {
    if (path === "/v1/admin/refresh") {
      if (req.method !== "POST") return err("method not allowed", 405, "no-store");
      if (!env.ADMIN_TOKEN) return err("admin endpoint disabled", 503, "no-store");
      const auth = req.headers.get("Authorization") ?? "";
      const token = auth.startsWith("Bearer ") ? auth.slice(7) : "";
      if (!timingSafeEqual(token, env.ADMIN_TOKEN)) return err("unauthorized", 401, "no-store");
      const st = (url.searchParams.get("stage") ?? "A").toUpperCase();
      if (!["A", "B", "C", "D", "ALL"].includes(st)) return err("stage must be A, B, C, D or all", 400, "no-store");
      const res = await runRefresh(env, { stage: st === "ALL" ? "all" : (st as "A" | "B" | "C" | "D"), ...deps });
      return json({ ok: true, ...res }, 200, "no-store");
    }
    if (req.method !== "GET" && req.method !== "HEAD") return err("method not allowed", 405);

    if (path === "/v1/health") {
      return json(store.toHealth(await store.readHealth(env.IPO_KV)));
    }
    if (path === "/v1/ipos") {
      const status = url.searchParams.get("status");
      const type = url.searchParams.get("type");
      if (status && !STATUSES.includes(status.toUpperCase() as IpoStatus)) return err(`invalid status; one of ${STATUSES.join(",")}`, 400);
      if (type && !TYPES.includes(type.toUpperCase() as IpoType)) return err(`invalid type; one of ${TYPES.join(",")}`, 400);
      const idx = await store.readIndex(env.IPO_KV);
      if (!idx) return err("data not ready yet", 503, "no-store");
      let ipos = idx.ipos;
      if (status) ipos = ipos.filter((i) => i.status === status.toUpperCase());
      if (type) ipos = ipos.filter((i) => i.type === type.toUpperCase());
      return json({ updatedAt: idx.updatedAt, ipos });
    }
    const m = path.match(/^\/v1\/ipos\/([^/]+)$/);
    if (m) {
      const id = decodeURIComponent(m[1]);
      const d = await store.readIpo(env.IPO_KV, id);
      if (d) return json(d);
      // not tracked live any more: fall back to the history doc of the year in the id suffix (partial detail)
      const yr = Number(id.match(/-(\d{4})$/)?.[1]);
      if (yr >= 2000) {
        const doc = await store.readHistory(env.IPO_KV, yr);
        const h = doc?.ipos.find((x) => x.id === id);
        if (h) return json(historyToDetail(h, emptyDetail));
      }
      return err("ipo not found", 404);
    }
    if (path === "/v1/history") {
      const now = deps?.now ?? new Date();
      const yp = url.searchParams.get("year"), tp = url.searchParams.get("type");
      const year = yp ? Number(yp) : undefined;
      if (yp && (!Number.isInteger(year) || year! < 2000 || year! > 2100)) return err("invalid year", 400);
      if (tp && !TYPES.includes(tp.toUpperCase() as IpoType)) return err(`invalid type; one of ${TYPES.join(",")}`, 400);
      const docs = await readDocs(env.IPO_KV, now, year);
      return json(historyView(docs, now, { year, type: tp ? (tp.toUpperCase() as IpoType) : undefined, q: url.searchParams.get("q") ?? undefined }), 200, "public, max-age=300");
    }
    return err("not found", 404);
  } catch (e) {
    return err("internal error", 500, "no-store");
  }
}
