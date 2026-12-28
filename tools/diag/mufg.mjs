// Diagnostic: what does MUFG's site serve right now? Public pages and issue lists only; no PAN is ever sent.
import { mkdirSync, writeFileSync } from "node:fs";
mkdirSync("diag-out", { recursive: true });
const UA = "Mozilla/5.0 (Linux; Android 14; Pixel 6) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
let n = 0;
async function hit(method, url, body, headers = {}) {
  const id = String(++n).padStart(2, "0");
  try {
    const r = await fetch(url, { method, body, headers: { "User-Agent": UA, "Accept-Language": "en-IN,en;q=0.9", ...headers }, signal: AbortSignal.timeout(40000) });
    const t = await r.text();
    writeFileSync(`diag-out/${id}.txt`, `${method} ${url}\nbody: ${body ?? "-"}\nstatus: ${r.status} -> ${r.url}\ntype: ${r.headers.get("content-type")}\ncookies: ${(r.headers.getSetCookie?.() ?? []).map((c) => c.split("=")[0])}\n-----\n${t}`);
    console.log(id, r.status, t.length, method, url); return t;
  } catch (e) { console.log(id, "ERR", method, url, e.message); writeFileSync(`diag-out/${id}.txt`, `${method} ${url}\nERR ${e.message}`); return ""; }
}
for (const h of ["https://in.mpms.mufg.com", "https://linkintime.co.in", "https://www.linkintime.co.in", "https://webnew.in.mpms.mufg.com"]) {
  const js = { "Content-Type": "application/json; charset=utf-8", Accept: "application/json, text/javascript, */*; q=0.01", "X-Requested-With": "XMLHttpRequest", Origin: h };
  if (!h.includes("webnew")) await hit("GET", h + "/");
  for (const d of ["Initial_Offer", "initial_offer"]) {
    const page = await hit("GET", `${h}/${d}/public-issues.html`);
    for (const s of new Set([...page.matchAll(/<script[^>]+src="([^"]+)"/gi)].map((m) => m[1]).filter((s) => !/jquery|bootstrap|google|cdn|recaptcha\/api/i.test(s)))) await hit("GET", new URL(s, `${h}/${d}/public-issues.html`).href);
    for (const b of ["{}", undefined]) await hit("POST", `${h}/${d}/IPO.aspx/GetDetails`, b ?? "", { ...js, Referer: `${h}/${d}/public-issues.html` });
    await hit("POST", `${h}/${d}/IPO.aspx/generateToken`, "{}", { ...js, Referer: `${h}/${d}/public-issues.html` });
  }
}
// Full check exactly as the page does it, with a PAN that cannot exist (serial 0000 is never issued).
import { createCipheriv } from "node:crypto";
{
  const h = "https://in.mpms.mufg.com", b = h + "/Initial_Offer";
  const js = { "Content-Type": "application/json; charset=utf-8", Accept: "application/json, text/javascript, */*; q=0.01", "X-Requested-With": "XMLHttpRequest", Origin: h, Referer: b + "/public-issues.html" };
  const enc = (t) => { const c = createCipheriv("aes-128-cbc", "8080808080808080", "8080808080808080"); return c.update(t, "utf8", "base64") + c.final("base64"); };
  const ids = [...(await hit("POST", b + "/IPO.aspx/GetDetails", "{}", js)).matchAll(/company_id\\u003e(\d+)/g)].map((m) => m[1]);
  for (const mode of ["encrypted", "raw", "none"]) {
    const t = JSON.parse(await hit("POST", b + "/IPO.aspx/generateToken", "{}", js)).d;
    const token = mode === "encrypted" ? enc(t) : mode === "raw" ? t : "";
    console.log("check mode", mode);
    console.log(await hit("POST", b + "/IPO.aspx/SearchOnPan", JSON.stringify({ clientid: ids[1], PAN: "AAAPA0000A", IFSC: "", CHKVAL: "1", token }), js));
  }
}
