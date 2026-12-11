# Fixtures

Web access from the build environment returned rendered text / markdown (not raw HTML or JSON), and the exchange
APIs are blocked, so NO fixture is a byte-for-byte capture. Provenance:

| File | Status |
| --- | --- |
| ipowatch_gmp.html | SEMI-REAL: header names and the 3 data rows (names, GMP, price band, dates, type, status, updated) are real values observed on ipowatch.in on 2026-12-11; the surrounding HTML markup is reconstructed. |
| investorgain_report.html | SEMI-REAL: column headers are real (observed on the investorgain.com live GMP report, incl. the "3-Oct 14:54" style timestamps and "TBD" lot); the data rows are illustrative values in that style; markup reconstructed. |
| chittorgarh_atomberg.html | SEMI-REAL: the field labels, registrar name, lead managers, logo URL and financial row labels are real (Atomberg Technologies IPO page); markup and numeric values are reconstructed. |
| chittorgarh_dashboard.html | SEMI-REAL: link pattern `/ipo/<slug>-ipo/<id>/` and `title` attribute are real; rows reconstructed. |
| investorgain_api.json | RECONSTRUCTED from memory of the `reportTableData` JSON. |
| nse_*.json | RECONSTRUCTED from memory of NSE's JSON; field names are best-effort and parsers are deliberately tolerant. |
| bse_issues.html | RECONSTRUCTED (BSE public-issue table). |

Replace with real captures as soon as a machine that can reach the sites is available (see docs/DATA_SOURCES.md).
