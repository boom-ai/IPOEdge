// Tunables. Subrequest budgets matter: Workers free plan = 50/invocation, paid = 1000.
export const FETCH_TIMEOUT_MS = 12_000;
export const RETENTION_DAYS = 60;

export const MAX_NSE_DETAIL = 8;           // ipo-detail (+bid) lookups per stage-C run (<= 1 + 2*8 calls)
export const MAX_CHITTORGARH_DETAIL = 15;  // detail pages per stage-B run (+2 discovery calls)
export const CHITTORGARH_REFRESH_HOURS = 6;
export const MAX_QUOTES = 6;               // listed-price lookups per run
export const MAX_HIST_LOOKUPS = 4;

export const BROWSER_UA =
  "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

/**
 * Hard cap on outbound subrequests per Worker invocation. Free plan allows 50; we stop at 40 so redirect hops
 * (each counts as a subrequest) can never push us over. KV calls are "internal" and not counted against the 50.
 */
export const SUBREQUEST_LIMIT = 40;
