const ENT: Record<string, string> = {
  amp: "&", lt: "<", gt: ">", quot: '"', apos: "'", nbsp: " ", rupee: "₹",
  lsquo: "‘", rsquo: "’", ldquo: "“", rdquo: "”", ndash: "–", minus: "−", mdash: "—", hellip: "…", bull: "•", middot: "·",
  eacute: "é", egrave: "è", agrave: "à", aacute: "á", uacute: "ú", iacute: "í", oacute: "ó", ouml: "ö", uuml: "ü", auml: "ä", ntilde: "ñ", ccedil: "ç",
  reg: "®", copy: "©", trade: "™", deg: "°", times: "×", plusmn: "±", laquo: "«", raquo: "»",
};

export function decodeEntities(s: string): string {
  return s
    .replace(/&#x([0-9a-f]+);/gi, (_, h) => String.fromCodePoint(parseInt(h, 16)))
    .replace(/&#(\d+);/g, (_, d) => String.fromCodePoint(Number(d)))
    .replace(/&([a-z]+);/gi, (m, n) => ENT[n.toLowerCase()] ?? m);
}

export function stripTags(html: string): string {
  return decodeEntities(
    html.replace(/<(script|style)[\s\S]*?<\/\1>/gi, " ").replace(/<br\s*\/?>/gi, " ").replace(/<[^>]+>/g, " "),
  ).replace(/\s+/g, " ").trim();
}

export interface Cell { text: string; html: string }
export type Row = Cell[];

export function parseTables(html: string): Row[][] {
  const tables: Row[][] = [];
  for (const t of html.matchAll(/<table[\s\S]*?<\/table>/gi)) {
    const rows: Row[] = [];
    for (const r of t[0].matchAll(/<tr[\s\S]*?<\/tr>/gi)) {
      const cells: Row = [];
      for (const c of r[0].matchAll(/<t[dh][^>]*>([\s\S]*?)<\/t[dh]>/gi)) {
        cells.push({ html: c[1], text: stripTags(c[1]) });
      }
      if (cells.length) rows.push(cells);
    }
    tables.push(rows);
  }
  return tables;
}

/** Rows keyed by lowercased header text, using the first row of the table as header. */
export function tableToRecords(rows: Row[]): { headers: string[]; records: Record<string, Cell>[] } {
  if (rows.length < 2) return { headers: [], records: [] };
  const headers = rows[0].map((c) => c.text.toLowerCase());
  const records = rows.slice(1).map((r) => {
    const rec: Record<string, Cell> = {};
    headers.forEach((h, i) => { if (r[i]) rec[h] = r[i]; });
    return rec;
  });
  return { headers, records };
}

export function attr(tag: string, name: string): string | null {
  const m = tag.match(new RegExp(`${name}\\s*=\\s*(?:"([^"]*)"|'([^']*)')`, "i"));
  return m ? decodeEntities(m[1] ?? m[2]) : null;
}

export function absUrl(href: string | null, base: string): string | null {
  if (!href) return null;
  try { return new URL(href, base).toString(); } catch { return null; }
}
