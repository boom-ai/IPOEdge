// Tunables. Subrequest budgets matter: Workers free plan = 50/invocation, paid = 1000.
export const FETCH_TIMEOUT_MS = 12_000;
export const RETENTION_DAYS = 60;

export const MAX_NSE_DETAIL = 8;           // ipo-detail (+bid) lookups per stage-C run (<= 1 + 2*8 calls)
export const MAX_CHITTORGARH_DETAIL = 15;  // detail pages per stage-B run (+2 discovery calls)
export const CHITTORGARH_REFRESH_HOURS = 6;
export const MAX_QUOTES = 6;               // listed-price lookups per run
export const MAX_HIST_LOOKUPS = 4;
export const MAX_BHAV_LISTING_DAYS = 3;    // listing-day bhavcopy files per stage-C run
export const HISTORY_FIRST_YEAR = 2020;
export const HISTORY_BASE_REFRESH_HOURS = 24 * 7;  // NSE past-issues list re-read weekly
export const HISTORY_MAX_BHAV_PER_TICK = 8;        // bhavcopy files per stage-D tick (well under the 40-call cap)
export const HISTORY_PRICE_REFRESH_HOURS = 20;     // current prices re-read about daily

export const BROWSER_UA =
  "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

/**
 * Hard cap on outbound subrequests per Worker invocation. Free plan allows 50; we stop at 40 so redirect hops
 * (each counts as a subrequest) can never push us over. KV calls are "internal" and not counted against the 50.
 */
export const SUBREQUEST_LIMIT = 40;
