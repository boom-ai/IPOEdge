// Contract types (see /CONTRACT.md). Field names/types are binding.
export type IpoStatus = "UPCOMING" | "OPEN" | "CLOSED" | "ALLOTTED" | "LISTED";
export type IpoType = "MAINBOARD" | "SME";
export type Exchange = "NSE" | "BSE" | "NSE_EMERGE" | "BSE_SME";
export type RegistrarCode =
  | "KFINTECH" | "MUFG" | "BIGSHARE" | "CAMEO" | "SKYLINE" | "PURVA" | "MAASHITLA"
  | "INTEGRATED" | "BEETAL" | "ALANKIT" | "MAHESHWARI" | "CIL" | "OTHER";

export interface Registrar { code: RegistrarCode; name: string }

export interface IpoSummary {
  id: string;
  name: string;
  symbol: string | null;
  logoUrl: string | null;
  type: IpoType;
  exchanges: Exchange[];
  status: IpoStatus;
  openDate: string | null; closeDate: string | null;
  allotmentDate: string | null; refundDate: string | null;
  creditDate: string | null; listingDate: string | null;
  priceBandLow: number | null; priceBandHigh: number | null;
  lotSize: number | null;
  issueSizeCr: number | null;
  gmp: number | null;
  gmpUpdatedAt: string | null;
  /** Lowest / highest current quote across GMP sources (equal when they agree). */
  gmpLow: number | null;
  gmpHigh: number | null;
  estListingPrice: number | null;
  gmpPercent: number | null;
  subscriptionTotal: number | null;
  subscriptionUpdatedAt: string | null;
  listingPrice: number | null;
  currentPrice: number | null;
  listingGainPercent: number | null;
  registrar: Registrar | null;
}

export type LotCategory = "RETAIL" | "S_HNI" | "B_HNI";
export interface LotRow { category: LotCategory; minLots: number; maxLots: number; shares: number; amount: number }
export interface ReservationRow { category: string; percent: number }
export interface SubscriptionByDay {
  date: string; total: number | null; qib: number | null; nii: number | null; bnii: number | null; snii: number | null;
  retail: number | null; employee: number | null; shareholder: number | null;
}
export type SubCategoryCode =
  | "QIB" | "QIB_EX_ANCHOR" | "NII" | "BNII" | "SNII" | "RETAIL" | "EMPLOYEE" | "SHAREHOLDER" | "POLICYHOLDER" | "ANCHOR" | "TOTAL";
export interface SubscriptionCategory {
  category: SubCategoryCode;
  times: number | null; sharesOffered: number | null; sharesBid: number | null;
  applications: number | null; amountCr: number | null;
}
export type SubscriptionSource = "NSE" | "BSE" | "COMBINED" | "AGGREGATOR";
export interface Subscription {
  updatedAt: string | null;
  total: number | null; qib: number | null; nii: number | null; bnii: number | null; snii: number | null;
  retail: number | null; employee: number | null; shareholder: number | null; policyholder: number | null;
  categories: SubscriptionCategory[];
  byDay: SubscriptionByDay[];
  applications: number | null;
  source: SubscriptionSource | null;
}

/** One past IPO (contract v2 GET /v1/history). */
export interface HistoryIpo {
  id: string; name: string; type: IpoType; exchanges: string[]; symbol: string | null; logoUrl: string | null;
  openDate: string | null; closeDate: string | null; listingDate: string | null;
  issuePrice: number | null; issueSizeCr: number | null; lotSize: number | null;
  subscriptionTotal: number | null; qib: number | null; nii: number | null; retail: number | null;
  gmpAtListing: number | null;
  listingOpen: number | null; listingClose: number | null; listingGainPercent: number | null;
  currentPrice: number | null; currentGainPercent: number | null;
  registrar: Registrar | null;
}
export interface FinancialRow {
  period: string; revenueCr: number | null; patCr: number | null; assetsCr: number | null;
  netWorthCr: number | null; borrowingCr: number | null;
}
export interface Kpis {
  roePercent: number | null; rocePercent: number | null; debtToEquity: number | null; pePost: number | null;
  patMarginPercent: number | null;
}
export interface Provenance { field: string; source: string; fetchedAt: string }

export interface IpoDetail extends IpoSummary {
  about: string | null;
  faceValue: number | null;
  freshIssueCr: number | null; ofsCr: number | null;
  marketCapCr: number | null;
  lots: LotRow[];
  reservation: ReservationRow[];
  subscription: Subscription;
  gmpHistory: { date: string; gmp: number | null }[];
  financials: FinancialRow[];
  kpis: Kpis;
  anchor: { date: string | null; amountCr: number | null } | null;
  leadManagers: string[];
  promoters: string[];
  objectsOfIssue: string[];
  website: string | null; rhpUrl: string | null; drhpUrl: string | null;
  sources: Provenance[];
}

export interface HealthSource { name: string; lastSuccessAt: string | null; lastError: string | null }
export interface Health { ok: true; sources: HealthSource[] }

// ---------------------------------------------------------------------------
// Internal (not part of the HTTP contract)
// ---------------------------------------------------------------------------
export type SourceName = "nse" | "nsedetail" | "bse" | "investorgain" | "ipowatch" | "chittorgarh" | "chsub" | "nsequote" | "gmpwala" | "ipomaster";

/** Partial, source-level facts about one IPO. Absent / null = this source does not know. */
export interface Fields {
  symbol?: string | null;
  logoUrl?: string | null;
  type?: IpoType | null;
  exchanges?: Exchange[] | null;
  openDate?: string | null; closeDate?: string | null;
  allotmentDate?: string | null; refundDate?: string | null;
  creditDate?: string | null; listingDate?: string | null;
  priceBandLow?: number | null; priceBandHigh?: number | null;
  lotSize?: number | null;
  issueSizeCr?: number | null;
  gmp?: number | null;
  gmpUpdatedAt?: string | null;
  subscription?: Partial<Subscription> | null;
  /** GMP on listing day as shown by an aggregator (history only). */
  gmpAtListing?: number | null;
  listingClose?: number | null;
  listingPrice?: number | null;
  currentPrice?: number | null;
  registrarName?: string | null;
  about?: string | null;
  faceValue?: number | null;
  freshIssueCr?: number | null; ofsCr?: number | null;
  marketCapCr?: number | null;
  lots?: LotRow[] | null;
  reservation?: ReservationRow[] | null;
  financials?: FinancialRow[] | null;
  kpis?: Partial<Kpis> | null;
  anchor?: { date: string | null; amountCr: number | null } | null;
  leadManagers?: string[] | null;
  promoters?: string[] | null;
  objectsOfIssue?: string[] | null;
  website?: string | null; rhpUrl?: string | null; drhpUrl?: string | null;
}
export type FieldKey = keyof Fields;

export interface SourceRecord {
  source: SourceName;
  name: string;
  fetchedAt: string;            // ISO instant
  fields: Fields;
  /** Source-specific handles (nse series, chittorgarh url, ...). Not exposed over HTTP. */
  ref?: Record<string, string>;
}

export interface SourceResult { records: SourceRecord[]; warnings: string[] }

export interface Env {
  IPO_KV: KVNamespace;
  ADMIN_TOKEN?: string;
}
