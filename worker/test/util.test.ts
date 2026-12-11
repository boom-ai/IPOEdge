import { describe, expect, it } from "vitest";
import { normalizeRegistrar } from "../src/util/registrar";
import { cleanDisplayName, namesMatch, normalizeName, slugify } from "../src/util/names";
import { deriveStatus, istDate, parseDate, parseDateRange, parseIstDateTime } from "../src/util/dates";
import { parseCrore, parseNumber, parsePriceBand } from "../src/util/num";
import { NOW } from "./helpers";

describe("registrar normalizer", () => {
  const cases: [string, string][] = [
    ["Link Intime India Pvt Ltd", "MUFG"], ["MUFG Intime India Pvt.Ltd.", "MUFG"],
    ["KFin Technologies Limited", "KFINTECH"], ["Karvy Fintech Pvt Ltd", "KFINTECH"],
    ["Bigshare Services Pvt Ltd", "BIGSHARE"], ["Cameo Corporate Services Ltd", "CAMEO"],
    ["Skyline Financial Services Pvt Ltd", "SKYLINE"], ["Purva Sharegistry (India) Pvt Ltd", "PURVA"],
    ["Maashitla Securities Pvt Ltd", "MAASHITLA"], ["Integrated Registry Management Services", "INTEGRATED"],
    ["Beetal Financial & Computer Services", "BEETAL"], ["Alankit Assignments Ltd", "ALANKIT"],
    ["Maheshwari Datamatics Pvt Ltd", "MAHESHWARI"], ["Some Unknown Registrars", "OTHER"],
  ];
  for (const [input, code] of cases) it(`${input} -> ${code}`, () => expect(normalizeRegistrar(input)?.code).toBe(code));
  it("keeps the display name and returns null for empty", () => {
    expect(normalizeRegistrar("  Link   Intime ")).toEqual({ code: "MUFG", name: "Link Intime" });
    expect(normalizeRegistrar(null)).toBeNull();
    expect(normalizeRegistrar("  ")).toBeNull();
  });
});

describe("name matching", () => {
  it("normalizes", () => expect(normalizeName("Atomberg Technologies Ltd. IPO")).toBe("atomberg technologies"));
  it("matches across decorations", () => {
    expect(namesMatch("Atomberg Technologies Limited", "Atomberg Technologies IPO")).toBe(true);
    expect(namesMatch("Govindah Nutrition BSE SME", "Govindah Nutrition Limited")).toBe(true);
    expect(namesMatch("Shree Ram Infra Projects Ltd", "Shree Ram Infra")).toBe(true);
  });
  it("does not conflate different companies", () => {
    expect(namesMatch("Shree Ram Foods Ltd", "Shree Ram Infra Ltd")).toBe(false);
    expect(namesMatch("Acme Solar", "Acme Foods")).toBe(false);
  });
  it("override map forces a match", () => {
    const ov = { aliases: { "oravel stays": "oyo group" }, symbols: {} };
    expect(namesMatch("Oravel Stays", "OYO Group Ltd", ov)).toBe(true);
    expect(namesMatch("Oravel Stays", "OYO Group Ltd", { aliases: {}, symbols: {} })).toBe(false);
  });
  it("cleans display names", () => {
    expect(cleanDisplayName("Govindah Nutrition BSE SME")).toEqual({ name: "Govindah Nutrition", sme: true, exchange: "BSE_SME" });
    expect(cleanDisplayName("Hyundai Motor IPO").name).toBe("Hyundai Motor");
    expect(cleanDisplayName("Hyundai Motor IPO (Upcoming)").name).toBe("Hyundai Motor");
    expect(slugify("Atomberg Technologies Ltd.")).toBe("atomberg-technologies");
  });
});

describe("dates", () => {
  it("parses many formats", () => {
    expect(parseDate("11-Dec-2026")).toBe("2026-12-11");
    expect(parseDate("11 Dec 2026")).toBe("2026-12-11");
    expect(parseDate("2026-12-11T09:00:00")).toBe("2026-12-11");
    expect(parseDate("Fri, Dec 18, 2026")).toBe("2026-12-18");
    expect(parseDate("18/12/2026")).toBe("2026-12-18");
    expect(parseDate("31-02-2026")).toBeNull();
    expect(parseDate("TBD")).toBeNull();
    expect(parseDate(null)).toBeNull();
  });
  it("infers year for year-less dates and handles new-year crossing", () => {
    expect(parseDate("8-Oct", NOW)).toBe("2026-10-08");
    expect(parseDate("5-Jan", NOW)).toBe("2027-01-05");
  });
  it("parses ranges", () => {
    expect(parseDateRange("11 Dec - 15 Dec", NOW)).toEqual(["2026-12-11", "2026-12-15"]);
    expect(parseDateRange("11 Dec 2026 to 15 Dec 2026", NOW)).toEqual(["2026-12-11", "2026-12-15"]);
    expect(parseDateRange("29 Dec - 2 Jan", NOW)).toEqual(["2026-12-29", "2027-01-02"]);
  });
  it("IST wall clock to UTC instant", () => {
    expect(parseIstDateTime("11-Dec 10:15", NOW)).toBe("2026-12-11T04:45:00Z");
  });
  it("istDate rolls over at 18:30 UTC", () => {
    expect(istDate(new Date("2026-12-11T18:29:59Z"))).toBe("2026-12-11");
    expect(istDate(new Date("2026-12-11T18:30:00Z"))).toBe("2026-12-12");
    expect(istDate(new Date("2026-12-31T19:00:00Z"))).toBe("2027-01-01");
  });
});

describe("status derivation across IST date boundaries", () => {
  const base = { openDate: "2026-12-11", closeDate: "2026-12-15", allotmentDate: "2026-12-17", listingDate: "2026-12-21" };
  const at = (iso: string) => deriveStatus(base, new Date(iso));
  it("UPCOMING until IST midnight of open date", () => {
    expect(at("2026-12-10T18:29:59Z")).toBe("UPCOMING");   // 23:59:59 IST on 10th
    expect(at("2026-12-10T18:30:00Z")).toBe("OPEN");       // 00:00 IST on 11th
  });
  it("OPEN through the whole close date, CLOSED after IST midnight", () => {
    expect(at("2026-12-15T18:29:59Z")).toBe("OPEN");
    expect(at("2026-12-15T18:30:00Z")).toBe("CLOSED");
  });
  it("ALLOTTED from allotment date", () => {
    expect(at("2026-12-15T18:30:00Z")).toBe("CLOSED");
    expect(at("2026-12-16T18:29:59Z")).toBe("CLOSED");
    expect(at("2026-12-16T18:30:00Z")).toBe("ALLOTTED");
    expect(at("2026-12-18T10:00:00Z")).toBe("ALLOTTED");
  });
  it("LISTED from listing date (IST)", () => {
    expect(at("2026-12-20T18:29:59Z")).toBe("ALLOTTED");
    expect(at("2026-12-20T18:30:00Z")).toBe("LISTED");
  });
  it("no dates -> UPCOMING; listing price forces LISTED", () => {
    expect(deriveStatus({ openDate: null, closeDate: null, allotmentDate: null, listingDate: null }, NOW)).toBe("UPCOMING");
    expect(deriveStatus({ openDate: null, closeDate: null, allotmentDate: null, listingDate: null, hasListingPrice: true }, NOW)).toBe("LISTED");
  });
  it("closed with no allotment date stays CLOSED", () => {
    expect(deriveStatus({ ...base, allotmentDate: null, listingDate: null }, new Date("2026-12-20T00:00:00Z"))).toBe("CLOSED");
  });
});

describe("number parsing", () => {
  it("handles currency, commas, signs", () => {
    expect(parseNumber("₹1,234.50 Cr")).toBe(1234.5);
    expect(parseNumber("+₹40")).toBe(40);
    expect(parseNumber("-5 (3%)")).toBe(-5);
    expect(parseNumber("TBD")).toBeNull();
  });
  it("price band", () => {
    expect(parsePriceBand("Rs.140 to Rs.147")).toEqual({ low: 140, high: 147 });
    expect(parsePriceBand("₹127")).toEqual({ low: 127, high: 127 });
    expect(parsePriceBand("")).toEqual({ low: null, high: null });
  });
  it("crore only when stated", () => {
    expect(parseCrore("₹101.35 Cr")).toBe(101.35);
    expect(parseCrore("14.22 Cr Shares")).toBeNull();
    expect(parseCrore("9,448,819 shares (aggregating up to ₹1,200.00 Cr)")).toBe(1200);
  });
});
