/** Recent recorded GMPs (oldest first) and the change against the previous recorded day. Null when there is nothing to compare. */
export function gmpTrend(history: { date: string; gmp: number | null }[]): { gmpTrend: { date: string; gmp: number }[]; gmpChange: number | null } {
  const pts = history.filter((h): h is { date: string; gmp: number } => h.gmp !== null)
    .sort((a, b) => a.date.localeCompare(b.date)).slice(-10);
  const n = pts.length;
  return { gmpTrend: pts, gmpChange: n >= 2 ? Math.round((pts[n - 1].gmp - pts[n - 2].gmp) * 100) / 100 : null };
}
