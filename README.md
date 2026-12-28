# IPOEdge

IPOEdge is an Android app for tracking Indian IPOs. It shows open, upcoming, allotment and listed issues in one place, with grey market premium (GMP), estimated listing price, subscription numbers and key dates, and it can check your IPO allotment status across registrars.


> **No setup needed.** The "IPO data" workflow in this repo collects the data and publishes it to the `data` branch; the app reads it from there.
> Install the APK from [Releases](https://github.com/boom-ai/IPOEdge/releases/tag/latest). The Cloudflare Worker is optional and unused by the app.

## Features

- **Home**: tabs for Open, Upcoming, Allotment (closed and allotted) and Listed issues, with Mainboard/SME filter and search.
- **Tiles**: logo, name, type, price band, GMP in rupees and percent, estimated listing price, subscription multiple, market price for listed issues, and status.
- **Detail**: subscription by category and by day, GMP trend chart, financials, lot table, timeline, document links, share and watchlist.
- **My PANs**: save PAN numbers with nicknames. Stored encrypted on the device, shown masked.
- **Allotment check**: checks every saved PAN against the registrar for an IPO. Where a registrar requires a captcha, the app opens the registrar page in an in-app WebView with the IPO and PAN pre-filled, and you type only the captcha.
- **Extras**: watchlist, notifications (IPO opens, allotment out, listing day), listing-gain calculator, dark and light themes, offline cache with "updated x min ago".

## Architecture

```
+----------------------+        HTTPS (JSON, cached 60s)        +-----------------------------+
|  Android app         | -------------------------------------> |  Cloudflare Worker          |
|  (Kotlin, Compose)   |   GET /v1/ipos, /v1/ipos/{id}, /v1/health |  TypeScript, wrangler       |
|                      |                                        |  - scrapes market sources   |
|  - Room cache        |                                        |  - derives IPO status (IST) |
|  - DataStore         |                                        |  - KV namespace IPO_KV      |
|  - encrypted PANs    |                                        +-----------------------------+
|                      |
|                      |   PAN + IPO (device only)              +-----------------------------+
|  - Registrar clients | -------------------------------------> |  Registrar websites         |
|  - WebView fallback  |   direct from phone, never via Worker  |  (KFintech, MUFG, Bigshare, |
+----------------------+                                        |   Skyline, Cameo, ...)      |
                                                                +-----------------------------+

GitHub Actions
  android.yml  -> unit tests, release APK, publish to GitHub Release "latest"
  worker.yml   -> typecheck, tests, deploy Worker to Cloudflare
  probe.yml    -> daily check of registrar endpoints (tools/probe/probe.mjs)
```

Repository layout:

```
IPOEdge/
  CONTRACT.md      shared API contract and rules for all departments
  android/         Android app (Gradle KTS, applicationId com.boomai.ipoedge)
  worker/          Cloudflare Worker (TypeScript, wrangler, vitest)
  tools/probe/     registrar endpoint probe
  docs/SETUP.md    step-by-step setup guide
  .github/         CI workflows
```

## Privacy

- PAN numbers stay on your phone. They are kept in encrypted storage backed by the Android Keystore.
- Allotment requests go directly from your phone to the registrar's website. They never pass through the IPOEdge Worker.
- PANs are never sent to the Worker, written to logs, or included in analytics or crash reports.
- The Worker only serves public market data (IPO details, GMP, subscription figures). It does not need to know who you are.
- The optional registrar probe in GitHub Actions uses a secret you configure yourself. Use a PAN you own for testing.

## Screenshots

<!-- Add screenshots here once the UI is stable. Suggested: Home, IPO detail, My PANs, Allotment result. -->

_Screenshots coming soon._

## Install

The latest build is always available from one link:

**https://github.com/boom-ai/IPOEdge/releases/tag/latest**

1. On your Android phone (Android 8.0 or newer), open the link above.
2. Tap `IPOEdge.apk` to download it.
3. Open the downloaded file. If Android asks, allow installs from your browser or file manager.
4. Tap Install, then Open.

To build it yourself or set up your own Worker, see [docs/SETUP.md](docs/SETUP.md).

## Data sources and disclaimer

IPOEdge shows figures from public sources. Grey market premium is unofficial and may be inaccurate. Nothing in the app is investment advice.
