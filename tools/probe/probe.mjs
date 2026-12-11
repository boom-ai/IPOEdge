#!/usr/bin/env node
// IPOEdge registrar probe (Node >= 20, no dependencies).
//
// Purpose: verify, from an Indian-reachable network (GitHub Actions self-hosted / India runner), that every registrar
// endpoint used by android/.../data/allotment/*Client.kt still answers in the format our parsers expect.
//
//   node tools/probe/probe.mjs                      # issue-list probes only
//   PROBE_PAN=ABCDE1234F node tools/probe/probe.mjs # + one PAN check per registrar (use a PAN you own)
//
// Optional env: PROBE_ISSUE="substring of IPO name to prefer", PROBE_ONLY="KFINTECH,MUFG", PROBE_TIMEOUT_MS=20000,
//               PROBE_JSON=probe-results.json (default), PROBE_STRICT=1 (exit 1 if any listing probe fails).
//
// Privacy: the PAN is only sent to each registrar's own endpoint. It is masked everywhere in output, response bodies
// are never printed (they contain names), and only HTTP status + JSON key names + our classification are reported.
// No captcha is ever solved or bypassed: a registrar that demands one is reported as NEEDS_CAPTCHA.

import { writeFileSync, mkdirSync } from 'node:fs';
import { createCipheriv } from 'node:crypto';
import { spawnSync } from 'node:child_process';

const PAN = (process.env.PROBE_PAN || '').trim().toUpperCase();
const PAN_OK = /^[A-Z]{5}[0-9]{4}[A-Z]$/.test(PAN);
const PREFER = (process.env.PROBE_ISSUE || '').toLowerCase();
const ONLY = (process.env.PROBE_ONLY || '').split(',').map((s) => s.trim().toUpperCase()).filter(Boolean);
const TIMEOUT = Number(process.env.PROBE_TIMEOUT_MS || 20000);
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36';

if (process.env.PROBE_PAN && !PAN_OK) {
  console.error('PROBE_PAN is set but is not a valid PAN (^[A-Z]{5}[0-9]{4}[A-Z]$); ignoring PAN checks.');
}

// PROBE_DUMP=1: save raw bodies + status of issue-list/page/bundle requests (public data only) into probe-dump/.
// Only requests made while `phase === 'list'` are dumped; PAN checks are never dumped.
const DUMP = process.env.PROBE_DUMP === '1';
const DUMP_DIR = process.env.PROBE_DUMP_DIR || 'probe-dump';
let phase = 'list';
let dumpSeq = 0;
let dumpCode = 'X';
if (DUMP) mkdirSync(DUMP_DIR, { recursive: true });
function dumpReq(url, method, reqBody, status, headers, text) {
  if (!DUMP || phase !== 'list') return;
  try {
    const n = String(++dumpSeq).padStart(2, '0');
    const slug = url.replace(/^https?:\/\//, '').replace(/[^A-Za-z0-9._-]+/g, '_').slice(0, 70);
    const hdrs = {}; headers.forEach((v, k) => { if (k !== 'set-cookie') hdrs[k] = v; });
    const meta = `${method} ${url}\nreq-body: ${reqBody ? String(reqBody).slice(0, 300) : '-'}\nstatus: ${status}\nresp-headers: ${JSON.stringify(hdrs)}\nlength: ${text.length}\n-----\n`;
    writeFileSync(`${DUMP_DIR}/${dumpCode}-${n}-${slug}.txt`, meta + text.slice(0, 1500000));
  } catch { /* ignore */ }
}

const mask = (p) => (p && p.length === 10 ? `${p.slice(0, 5)}****${p.slice(9)}` : '**********');
const redact = (s) => (PAN_OK ? String(s).split(PAN).join(mask(PAN)) : String(s));

async function http(url, { method = 'GET', headers = {}, body, redirect = 'follow', timeout = TIMEOUT } = {}) {
  const res = await fetch(url, {
    method,
    redirect,
    body,
    headers: { 'user-agent': UA, 'accept-language': 'en-IN,en;q=0.9', accept: '*/*', ...headers },
    signal: AbortSignal.timeout(timeout),
  });
  const text = await res.text();
  dumpReq(url, method, body, res.status, res.headers, text);
  const cookies = (res.headers.getSetCookie?.() || []).map((c) => c.split(';')[0]);
  return { status: res.status, text, cookies, headers: res.headers };
}

const cookieHeader = (...lists) => {
  const jar = new Map();
  for (const l of lists) for (const c of l || []) { const i = c.indexOf('='); if (i > 0) jar.set(c.slice(0, i), c.slice(i + 1)); }
  return [...jar].map(([k, v]) => `${k}=${v}`).join('; ');
};
const decodeHtml = (s) => String(s).replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&nbsp;/g, ' ').trim();
const stripComments = (s) => String(s).replace(/<!--[\s\S]*?-->/g, '');
const tag = (xml, t) => { const m = new RegExp(`<${t}>([\\s\\S]*?)</${t}>`, 'i').exec(xml); return m ? decodeHtml(m[1]) : ''; };
const norm = (s) => String(s).toLowerCase().replace(/&/g, ' ').replace(/\b(limited|ltd|ipo|sme)\b/g, ' ').replace(/[^a-z0-9]+/g, ' ').trim();
const pick = (issues) => issues.find((i) => PREFER && norm(i.name).includes(norm(PREFER))) || issues[0];
const qty = (v) => { const s = String(v ?? '').trim().toUpperCase(); if (!s) return null; if (s.includes('NON') || s === 'NIL' || s === '-') return 0; return /^[\d,]+$/.test(s) ? Number(s.replace(/,/g, '')) : null; };
const keysOf = (txt) => { try { const j = JSON.parse(txt); const o = Array.isArray(j) ? j[0] : j; return o && typeof o === 'object' ? Object.keys(o).slice(0, 14).join(',') : typeof j; } catch { return 'non-json'; } };

// Outcome vocabulary mirrors AllotmentState.
function classifyQty(applied, allotted) {
  if (allotted == null) return 'ERROR(unreadable quantity)';
  return allotted > 0 ? 'ALLOTTED' : 'NOT_ALLOTTED';
}

const BROWSER_HDRS = { accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8', 'sec-fetch-dest': 'document', 'sec-fetch-mode': 'navigate', 'sec-fetch-site': 'none', 'sec-fetch-user': '?1', 'upgrade-insecure-requests': '1', 'sec-ch-ua': '"Chromium";v="138", "Not)A;Brand";v="8"', 'sec-ch-ua-mobile': '?0', 'sec-ch-ua-platform': '"Windows"' };
// Debug-only (PROBE_DUMP): fetch extra public URLs so their bodies land in probe-dump/. Never throws.
async function tryGet(url, opts) {
  try { const r = await http(url, opts); return r; } catch (e) {
    if (DUMP) { try { writeFileSync(`${DUMP_DIR}/${dumpCode}-ERR-${String(++dumpSeq).padStart(2, '0')}.txt`, `${url}\n${e.cause?.code || ''} ${e.message}`); } catch { /* */ } }
    return null;
  }
}

const R = {};

R.KFINTECH = {
  site: 'https://ipostatus.kfintech.com/',
  async list() {
    const idx = await http(this.site);
    const m = /src=["']([^"']*main[^"']*\.js)["']/i.exec(idx.text);
    if (!m) throw new Error(`no main bundle in index (HTTP ${idx.status})`);
    const js = await http(new URL(m[1], this.site).toString(), { headers: { referer: this.site } });
    const lit = /\[\s*\{\s*\\?"clientId\\?"\s*:[\s\S]*?\}\s*\]/.exec(js.text);
    if (!lit) throw new Error('issue list literal not found in bundle');
    const arr = JSON.parse(lit[0].replace(/\\"/g, '"'));
    return arr.map((o) => ({ id: String(o.clientId), name: String(o.name) }));
  },
  async explore() {
    const cb = `cb=${Date.now()}`;
    for (const u of [`${this.site}?${cb}`, `${this.site}index.html?${cb}`]) {
      const r = await tryGet(u, { headers: { ...BROWSER_HDRS, 'cache-control': 'no-cache', pragma: 'no-cache' } });
      const m = r && /src=["']([^"']*main[^"']*\.js)["']/i.exec(r.text);
      if (m) {
        await tryGet(`${new URL(m[1], this.site).toString()}?${cb}`, { headers: { referer: this.site, 'cache-control': 'no-cache', pragma: 'no-cache' } });
        await tryGet(new URL(m[1], this.site).toString(), { headers: { referer: this.site, 'cache-control': 'no-cache', pragma: 'no-cache', 'accept-encoding': 'identity' } });
      }
    }
    if (DUMP) {
      const c = spawnSync('curl', ['-sS', '-D', '-', '--max-time', '40', '-A', UA, `${this.site}static/js/main.0a2196b1.js?${cb}`, '-o', '/dev/null'], { encoding: 'utf8' });
      writeFileSync(`${DUMP_DIR}/KFINTECH-curl-headers.txt`, `${c.stdout}\n${c.stderr}`);
    }
  },
  async check(issue) {
    const r = await http('https://0uz601ms56.execute-api.ap-south-1.amazonaws.com/prod/api/query?type=pan', {
      headers: { origin: 'https://ipostatus.kfintech.com', referer: this.site, reqparam: PAN, client_id: issue.id, accept: 'application/json, text/plain, */*' },
    });
    if (r.status === 401 || r.status === 403) return { result: 'NEEDS_CAPTCHA', note: `HTTP ${r.status}` };
    let j; try { j = JSON.parse(r.text); } catch { return { result: 'ERROR(non-json)', note: `HTTP ${r.status}` }; }
    if (j.error) return { result: /not found|bad req/i.test(j.error) ? 'NOT_APPLIED' : 'ERROR', note: `HTTP ${r.status} error="${redact(j.error).slice(0, 40)}"` };
    const rows = Array.isArray(j.data) ? j.data : [];
    if (!rows.length) return { result: 'NOT_APPLIED', note: 'empty data[]' };
    const all = rows.map((x) => qty(x.All_Shares));
    if (all.some((v) => v == null)) return { result: 'ERROR(unreadable quantity)', note: `keys=${Object.keys(rows[0]).join(',')}` };
    return { result: classifyQty(null, all.reduce((a, b) => a + b, 0)), note: `rows=${rows.length} keys=${Object.keys(rows[0]).join(',')}` };
  },
};

R.MUFG = {
  site: 'https://in.mpms.mufg.com/Initial_Offer/public-issues.html',
  base: 'https://in.mpms.mufg.com/Initial_Offer/IPO.aspx',
  hdr(extra = {}) {
    return { 'content-type': 'application/json; charset=UTF-8', 'x-requested-with': 'XMLHttpRequest', origin: 'https://in.mpms.mufg.com', referer: this.site, accept: 'application/json, text/javascript, */*; q=0.01', ...extra };
  },
  async list() {
    for (const body of ['{"MODE":"1"}', '{}']) {
      const r = await http(`${this.base}/GetDetails`, { method: 'POST', headers: this.hdr(), body });
      let xml = ''; try { xml = JSON.parse(r.text).d || ''; } catch { /* next */ }
      const rows = [...xml.matchAll(/<Table>([\s\S]*?)<\/Table>/gi)].map((m) => ({ id: tag(m[1], 'company_id'), name: tag(m[1], 'companyname') })).filter((x) => x.id && x.name);
      if (rows.length) return rows;
    }
    throw new Error('GetDetails returned no issues (either body variant)');
  },
  async explore() {
    const page = 'https://in.mpms.mufg.com/Investor/PublicIssues';
    // 1) undici with a long timeout.
    const t0 = Date.now();
    const r = await tryGet(page, { headers: BROWSER_HDRS, timeout: 100000 });
    if (DUMP) writeFileSync(`${DUMP_DIR}/MUFG-timing.txt`, `undici ${page} -> ${r ? r.status : 'fail'} after ${Date.now() - t0}ms\n`);
    // 2) curl (HTTP/2, different TLS fingerprint).
    if (DUMP) {
      for (const [i, args] of [['h2', ['--http2']], ['h11', ['--http1.1']]]) {
        const c = spawnSync('curl', ['-sS', '-L', '--max-time', '90', ...args, '-A', UA, '-H', 'Accept: text/html,application/xhtml+xml,*/*;q=0.8', '-H', 'Accept-Language: en-IN,en;q=0.9', '-D', '-', page], { encoding: 'utf8', maxBuffer: 20e6 });
        writeFileSync(`${DUMP_DIR}/MUFG-curl-${i}.txt`, `exit=${c.status} ${c.stderr || ''}\n${(c.stdout || '').slice(0, 400000)}`);
      }
    }
  },
  enc(token) { const k = Buffer.from('8080808080808080'); const c = createCipheriv('aes-128-cbc', k, k); return Buffer.concat([c.update(token, 'utf8'), c.final()]).toString('base64'); },
  async check(issue) {
    const notes = [];
    for (const variant of ['aes', 'raw']) {
      const page = await http(this.site);
      const t = await http(`${this.base}/generateToken`, { method: 'POST', headers: this.hdr({ cookie: cookieHeader(page.cookies) }), body: '{}' });
      const raw = JSON.parse(t.text).d;
      const token = variant === 'aes' ? this.enc(raw) : raw;
      const r = await http(`${this.base}/SearchOnPan`, {
        method: 'POST', headers: this.hdr({ cookie: cookieHeader(page.cookies, t.cookies) }),
        body: JSON.stringify({ clientid: issue.id, PAN: PAN, IFSC: '', CHKVAL: '1', token }),
      });
      let xml = ''; try { xml = JSON.parse(r.text).d || ''; } catch { notes.push(`${variant}:non-json HTTP ${r.status}`); continue; }
      if (/<Table1>/i.test(xml)) { notes.push(`${variant}:token rejected`); continue; }
      const rows = [...xml.matchAll(/<Table>([\s\S]*?)<\/Table>/gi)].map((m) => m[1]);
      notes.push(`token=${variant}`);
      if (!rows.length) return { result: 'NOT_APPLIED', note: notes.join('; ') };
      const allot = rows.map((x) => qty(tag(x, 'ALLOT')));
      if (allot.some((v) => v == null)) return { result: 'ERROR(unreadable quantity)', note: notes.join('; ') };
      return { result: classifyQty(null, allot.reduce((a, b) => a + b, 0)), note: notes.join('; ') };
    }
    return { result: 'ERROR(token rejected both variants)', note: notes.join('; ') };
  },
};

R.BIGSHARE = {
  mirrors: ['https://ipo.bigshareonline.com', 'https://ipo1.bigshareonline.com', 'https://ipo2.bigshareonline.com'],
  site: 'https://ipo.bigshareonline.com/ipo_status.html',
  async list() {
    for (const m of this.mirrors) {
      try {
        const r = await http(`${m}/ipo_status.html`);
        const sel = /<select[^>]*id=["']ddlCompany["'][^>]*>([\s\S]*?)<\/select>/i.exec(stripComments(r.text));
        if (!sel) continue;
        const rows = [...sel[1].matchAll(/<option[^>]*value=["'](\d+)["'][^>]*>([^<]+)<\/option>/gi)].map((x) => ({ id: x[1], name: decodeHtml(x[2]) }));
        if (rows.length) return rows;
      } catch { /* next mirror */ }
    }
    throw new Error('ddlCompany not found on any mirror');
  },
  async explore() {
    for (const u of ['https://ipo.bigshareonline.com/', 'https://ipo.bigshareonline.com/IPO_Status.html', 'https://www.bigshareonline.com/ipo_status.html', 'https://www.bigshareonline.com/', 'https://bigshareonline.com/ipo_status.html', 'https://ipo.bigshareonline.com/ipo_status.aspx', 'https://ipo1.bigshareonline.com/', 'https://ipo2.bigshareonline.com/']) {
      const r = await tryGet(u, { headers: BROWSER_HDRS });
      if (!r) continue;
      const srcs = [...r.text.matchAll(/<script[^>]+src=["']([^"']+)["']/gi)].map((m) => m[1]).filter((x) => !/jquery|bootstrap|google|cdn/i.test(x));
      for (const s of srcs.slice(0, 6)) await tryGet(new URL(s, u).toString(), { headers: { referer: u } });
    }
  },
  async check(issue) {
    const m = this.mirrors[0];
    const r = await http(`${m}/Data.aspx/FetchIpodetails`, {
      method: 'POST',
      headers: { 'content-type': 'application/json; charset=UTF-8', 'x-requested-with': 'XMLHttpRequest', origin: m, referer: `${m}/ipo_status.html` },
      body: JSON.stringify({ Applicationno: '', Company: issue.id, SelectionType: 'PN', PanNo: PAN, txtcsdl: '', txtDPID: '', txtClId: '', ddlType: '0', lang: 'en', CaptchaToken: '', CaptchaAnswer: '', ResultToken: '' }),
    });
    if (r.status === 429) return { result: 'ERROR(rate limited)', note: 'HTTP 429' };
    let d; try { d = JSON.parse(r.text).d; } catch { return { result: 'ERROR(non-json)', note: `HTTP ${r.status}` }; }
    if (!d || typeof d !== 'object') return { result: 'ERROR(no d)', note: `HTTP ${r.status}` };
    const st = String(d.Status || '').toUpperCase();
    const note = `HTTP ${r.status} Status=${st || '(none)'} keys=${Object.keys(d).join(',')}`;
    if (st === 'CAPTCHA') return { result: 'NEEDS_CAPTCHA', note };
    if (st === 'WARMING') return { result: 'NOT_YET_PUBLISHED', note };
    if (st === 'NOTFOUND') return { result: 'NOT_APPLIED', note };
    if (st === 'RATELIMIT') return { result: 'ERROR(rate limited)', note };
    const rows = Array.isArray(d.Records) && d.Records.length && !d.DPID ? d.Records : [d];
    if (rows.every((x) => !x.DPID && !x.ALLOTED && !x.APPLIED)) return { result: 'NOT_APPLIED', note };
    if (/^please enter valid/i.test(String(rows[0].DPID || ''))) return { result: 'ERROR(validation sentinel)', note };
    const all = rows.map((x) => qty(x.ALLOTED));
    if (all.some((v) => v == null)) return { result: 'ERROR(unreadable quantity)', note };
    return { result: classifyQty(null, all.reduce((a, b) => a + b, 0)), note };
  },
};

R.MAASHITLA = {
  api: 'https://api.maashitla.com/api/public-issue',
  async list() {
    const r = await http(`${this.api}/companies`, { headers: { origin: 'https://www.maashitla.com', referer: 'https://www.maashitla.com/' } });
    const j = JSON.parse(r.text);
    const arr = Array.isArray(j) ? j : j.companies || j.data || [];
    const rows = arr.map((o) => ({ id: String(o.company_id ?? o.company_slug ?? o.id ?? ''), name: String(o.company_name ?? o.name ?? '') })).filter((x) => x.id && x.name);
    if (!rows.length) throw new Error(`no companies (HTTP ${r.status})`);
    return rows;
  },
  async check(issue) {
    const u = new URL(`${this.api}/search`); u.searchParams.set('company_name', issue.name); u.searchParams.set('pan', PAN);
    const r = await http(u.toString(), { headers: { origin: 'https://www.maashitla.com', referer: 'https://www.maashitla.com/', accept: 'application/json' } });
    if (r.status === 404) return { result: 'NOT_APPLIED', note: 'HTTP 404' };
    if (r.status === 401 || r.status === 403) return { result: 'NEEDS_CAPTCHA', note: `HTTP ${r.status}` };
    let j; try { j = JSON.parse(r.text); } catch { return { result: 'ERROR(non-json)', note: `HTTP ${r.status}` }; }
    return { result: classifyQty(qty(j.shares_applied), qty(j.shares_alloted ?? j.shares_allotted)), note: `HTTP ${r.status} keys=${keysOf(r.text)}` };
  },
};

R.SKYLINE = {
  base: 'https://www.skylinerta.com',
  async list() {
    const r = await http(`${this.base}/ipo.php`);
    const sel = /<select[^>]*name=["']company["'][^>]*>([\s\S]*?)<\/select>/i.exec(stripComments(r.text));
    if (!sel) throw new Error(`company <select> not found (HTTP ${r.status})`);
    const rows = [...sel[1].matchAll(/<option value="(\d+)"\s*>([^<]+)<\/option>/gi)].map((x) => ({ id: x[1], name: decodeHtml(x[2]).replace(/\s*\(Inactive\)\s*$/i, '') })).filter((x) => x.id !== '0');
    if (!rows.length) throw new Error('empty list');
    return rows;
  },
  async check(issue) {
    const form = (o) => new URLSearchParams(o).toString();
    const h = (c) => ({ 'content-type': 'application/x-www-form-urlencoded', origin: this.base, referer: `${this.base}/display_application.php`, cookie: cookieHeader(...c) });
    const l = await http(`${this.base}/ipo.php`);
    const s1 = await http(`${this.base}/display_application.php`, { method: 'POST', headers: h([l.cookies]), body: form({ company: issue.id }) });
    const tok = /name="csrf_token"[^>]*value="([^"]+)"/.exec(s1.text)?.[1];
    if (!tok) return { result: 'ERROR(no csrf)', note: `HTTP ${s1.status}` };
    const r = await http(`${this.base}/display_application.php`, { method: 'POST', headers: h([l.cookies, s1.cookies]), body: form({ client_id: '', application_no: '', pan: PAN, csrf_token: tok, company: issue.id, action: 'search' }) });
    if (/no record found/i.test(r.text)) return { result: 'NOT_APPLIED', note: `HTTP ${r.status}` };
    if (/captcha/i.test(r.text) && !/resultsec/i.test(r.text)) return { result: 'NEEDS_CAPTCHA?', note: 'page mentions captcha' };
    return { result: /resultsec/i.test(r.text) ? 'FOUND(see parser)' : 'ERROR(unrecognised page)', note: `HTTP ${r.status}` };
  },
};

R.PURVA = {
  page: 'https://www.purvashare.com/investor-service/ipo-query',
  async list() {
    const r = await http(this.page);
    if (r.status !== 200) throw new Error(`HTTP ${r.status}`);
    const html = stripComments(r.text);
    if (!/<select[^>]*name=["']company_id["']/i.test(html) || !/csrfmiddlewaretoken/.test(html)) throw new Error('query form not found (HTTP 200)');
    // An empty <select> is legitimate: Purva lists only currently active issues.
    return [...html.matchAll(/<option value="(\d+)"\s*>\s*([^<]+?)\s*<\/option>/g)].map((x) => ({ id: x[1], name: decodeHtml(x[2]) }));
  },
  async explore() {
    const alt = ['https://www.purvashare.com/', 'https://purvashare.com/investor-service/ipo-query', 'https://www.purvashare.com/investor-service/ipo-query/', 'http://www.purvashare.com/investor-service/ipo-query', 'https://www.purvashare.com/investor-service/ipo-query-status', 'https://www.purvashare.com/investor-services/ipo-query'];
    for (const u of alt) await tryGet(u, { headers: BROWSER_HDRS });
    await tryGet(this.page, { headers: { ...BROWSER_HDRS, referer: 'https://www.purvashare.com/', 'accept-language': 'en-US,en;q=0.9' } });
    if (DUMP) {
      const c = spawnSync('curl', ['-sS', '-D', '-', '--max-time', '40', '-A', UA, this.page, '-o', '/dev/null'], { encoding: 'utf8' });
      writeFileSync(`${DUMP_DIR}/PURVA-curl-headers.txt`, `${c.stdout}\n${c.stderr}`);
      const ip = spawnSync('curl', ['-sS', '--max-time', '15', 'https://api.ipify.org'], { encoding: 'utf8' });
      writeFileSync(`${DUMP_DIR}/runner-egress.txt`, `${(ip.stdout || '').split('.').slice(0, 2).join('.')}.x.x (first two octets only)\n`);
    }
    await tryGet(this.page, { headers: { 'user-agent': 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36', ...BROWSER_HDRS } });
  },
  async check(issue) {
    const p = await http(this.page);
    const tok = /name="csrfmiddlewaretoken" value="([^"]+)"/.exec(p.text)?.[1];
    if (!tok) return { result: 'ERROR(no csrf)', note: `HTTP ${p.status}` };
    const r = await http(this.page, {
      method: 'POST', redirect: 'manual',
      headers: { 'content-type': 'application/x-www-form-urlencoded', origin: 'https://www.purvashare.com', referer: this.page, cookie: cookieHeader(p.cookies) },
      body: new URLSearchParams({ csrfmiddlewaretoken: tok, company_id: issue.id, applicationNumber: '', panNumber: PAN }).toString(),
    });
    if (r.status >= 300 && r.status < 400) return { result: 'REDIRECT(flash message; see parser)', note: `HTTP ${r.status} cookies=${r.cookies.map((c) => c.split('=')[0]).join(',')}` };
    return { result: /results-table/i.test(r.text) ? 'FOUND(see parser)' : 'ERROR(unrecognised page)', note: `HTTP ${r.status}` };
  },
};

R.INTEGRATED = {
  base: 'https://ipostatus.integratedregistry.in',
  async list() {
    const r = await http(`${this.base}/RegistrarsToAjax.aspx`, { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded; charset=UTF-8', 'x-requested-with': 'XMLHttpRequest', origin: this.base, referer: `${this.base}/` }, body: 'Req=1&Comp=IPO' });
    const rows = [...stripComments(r.text).matchAll(/<option value='?([^'\s>]+)'?>([^<]+)/g)].filter((m) => m[1] !== '0').map((m) => ({ id: m[1], name: decodeHtml(m[2]) }));
    if (!rows.length) throw new Error(`no options (HTTP ${r.status})`);
    return rows;
  },
  // The app does NOT call the lookup natively (captcha enforcement unconfirmed). Probe only reports whether the page shows a captcha widget.
  async check() {
    const r = await http(`${this.base}/`);
    return { result: 'SKIPPED(app uses WebView)', note: `landing HTTP ${r.status}; captcha-markup=${/captcha/i.test(r.text)}` };
  },
};

R.CAMEO = {
  page: 'https://ipostatus1.cameoindia.com/',
  async list() {
    const r = await http(this.page);
    const sel = /<select[^>]*id=["']drpCompany["'][^>]*>([\s\S]*?)<\/select>/i.exec(stripComments(r.text));
    if (!sel) throw new Error(`drpCompany not found (HTTP ${r.status})`);
    const rows = [...sel[1].matchAll(/<option[^>]*value=["']([^"']*)["'][^>]*>([^<]+)<\/option>/gi)].map((x) => ({ id: x[1], name: decodeHtml(x[2]) })).filter((x) => x.id && x.id !== '0' && !x.name.startsWith('--'));
    if (!rows.length) throw new Error('empty list');
    return rows;
  },
  async check() {
    const r = await http(this.page);
    return { result: 'NEEDS_CAPTCHA (by design)', note: `captcha-image-markup=${/GenerateCaptcha/i.test(r.text)}` };
  },
};

R.ALANKIT = {
  base: 'https://ipo.alankit.com',
  hdr: { origin: 'https://ipo.alankit.com', referer: 'https://ipo.alankit.com/', 'x-requested-with': 'XMLHttpRequest', accept: 'application/json, text/javascript, */*; q=0.01' },
  async list() {
    const r = await http(`${this.base}/Query/companylist`, { headers: this.hdr });
    const arr = JSON.parse(r.text);
    if (!Array.isArray(arr) || !arr.length) throw new Error(`unexpected list (HTTP ${r.status})`);
    const k = Object.keys(arr[0]);
    const idK = k.find((x) => /code|^id$/i.test(x)) || k[0];
    const nmK = k.find((x) => /name/i.test(x)) || k[1];
    console.error(`  [ALANKIT] list keys: ${k.join(',')}`);
    return arr.map((o) => ({ id: String(o[idK]), name: String(o[nmK]) })).filter((x) => x.id && x.id !== '0' && !/^please select/i.test(x.name));
  },
  async check(issue) {
    const r = await http(`${this.base}/Query/GetQueryResult`, { method: 'POST', headers: { ...this.hdr, 'content-type': 'application/json; charset=UTF-8' }, body: JSON.stringify({ CompCode: issue.id, SearchParam: 'PANNO', SearchValue: PAN, ASBAType: '' }) });
    let j; try { j = JSON.parse(r.text); } catch { return { result: 'ERROR(non-json)', note: `HTTP ${r.status}` }; }
    if (!Array.isArray(j)) return { result: 'ERROR(not array)', note: `HTTP ${r.status}` };
    if (!j.length) return { result: 'NOT_APPLIED', note: '[]' };
    const all = j.map((x) => qty(x.ALLOTED));
    if (all.some((v) => v == null)) return { result: 'ERROR(unreadable quantity)', note: `keys=${keysOf(r.text)}` };
    return { result: classifyQty(null, all.reduce((a, b) => a + b, 0)), note: `rows=${j.length} keys=${keysOf(r.text)}` };
  },
};

// Web-only registrars: reachability of the page the WebView opens.
for (const [code, url] of [['BEETAL', 'https://beetal.in/investor-services/'], ['MAHESHWARI', 'https://www.mdpl.in/'], ['CIL', 'https://www.cilsecurities.com/']]) {
  R[code] = {
    async list() { const r = await http(url); if (r.status >= 400) throw new Error(`HTTP ${r.status}`); return [{ id: '-', name: `(web only) ${url}` }]; },
    async check() { return { result: 'WEB_ONLY', note: 'no native check' }; },
  };
}

async function runOne(code, reg) {
  const row = { registrar: code, list: 'FAIL', issues: 0, check: PAN_OK ? 'n/a' : '-', note: '' };
  let issues = [];
  phase = 'list'; dumpCode = code;
  try {
    issues = await reg.list();
    row.list = issues.length ? 'PASS' : 'PASS(empty list)';
    row.issues = issues.length;
  } catch (e) {
    row.note = redact(`list: ${e.cause?.code || e.message}`).slice(0, 90);
    if (DUMP && reg.explore) { try { await reg.explore(); } catch (x) { console.error(`  [${code}] explore failed: ${x.message}`); } }
    phase = 'check';
    return row;
  }
  phase = 'check';
  if (PAN_OK && issues.length) {
    try {
      const out = await reg.check(pick(issues));
      row.check = out.result;
      row.note = redact(out.note || '').slice(0, 110);
    } catch (e) {
      row.check = 'ERROR';
      row.note = redact(`check: ${e.cause?.code || e.message}`).slice(0, 90);
    }
  }
  return row;
}

const codes = Object.keys(R).filter((c) => !ONLY.length || ONLY.includes(c));
const rows = [];
for (const c of codes) { rows.push(await runOne(c, R[c])); await new Promise((r) => setTimeout(r, 1500)); }

const cols = ['registrar', 'list', 'issues', 'check', 'note'];
const w = cols.map((c) => Math.max(c.length, ...rows.map((r) => String(r[c]).length)));
const line = (r) => cols.map((c, i) => String(r[c]).padEnd(w[i])).join(' | ');
console.log(`IPOEdge registrar probe  ${new Date().toISOString()}  PAN=${PAN_OK ? mask(PAN) : '(none)'}`);
console.log(line(Object.fromEntries(cols.map((c) => [c, c]))));
console.log(w.map((n) => '-'.repeat(n)).join('-+-'));
rows.forEach((r) => console.log(line(r)));
try { writeFileSync(process.env.PROBE_JSON || 'probe-results.json', JSON.stringify({ at: new Date().toISOString(), pan: PAN_OK ? mask(PAN) : null, rows }, null, 2)); } catch { /* read-only fs */ }
const listFails = rows.filter((r) => !r.list.startsWith('PASS')).length;
if (process.env.PROBE_STRICT && listFails) process.exit(1);
