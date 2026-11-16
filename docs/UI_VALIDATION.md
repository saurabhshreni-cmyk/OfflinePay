# Dashboard UI validation

## Dark theme checks (2026-11-16)

The dashboard follows the system colour scheme and has a masthead toggle whose choice is stored in the browser. Packaged JAR in hosted mode, Chrome 157 and Edge 157 (Playwright, headless), with the system preference emulated as dark and as light: the correct theme loads; the toggle flips it and the choice survives a reload; no horizontal overflow at 1280 px or (dark) 390 px. An automated audit of every visible text element against its nearest opaque background, taken after a guided demo, a risk preview and a rejected payment, found a lowest contrast of 6.61:1 in dark and 5.19:1 in light, including the transaction detail dialog. The audit skips SVG topology labels and disabled or dimmed controls, and focus rings were not measured. The full hosted-mode flow and the 200% zoom checks from the previous section were re-run and passed. Screen-reader behaviour was not observed.

## Guided dashboard checks (2026-11-15)

Changes: a "How it works" strip with a one-click guided demo payment, stage highlighting in the strip and the three-step panel, on-screen notifications for sign-in, uploads and failures, toned summary counts, a read-only banner with its own sign-in button for visitors, and an animated flow on topology arrows (disabled under reduced motion).

Packaged JAR in hosted mode with a temporary password, Chrome 157 and Edge 157 (Playwright, headless): read-only banner; guided demo and a manual action both open sign-in without mutating while anonymous; wrong then correct password; guided demo settles one payment, marks four stages done and shows a "1 settled" notification; manual inject, gossip and upload highlight the next step; a repeat upload reports duplicates; ledger detail; node disconnect and reconnect; an unaffordable payment shows a rejection notification; sign-out; no credential in the page, URL, cookies or storage; no horizontal overflow at 1280, 820, 390 and 320 px. Genuine 200% browser zoom at 1280 and 390 px windows: no horizontal overflow. Not checked: screen-reader announcements of the new notifications, and contrast was not re-measured for the new elements.

## Operator sign-in check (2026-11-01)

Hosted mode (packaged JAR on loopback with a temporary password) in the built-in browser: the dashboard loads with a "Read-only view" label; clicking an action opens the sign-in dialog; a wrong password shows "Incorrect operator credentials." and clears the field; the correct password closes the dialog, shows "Operator signed in", and a relay round succeeds; no credential appears in the page source, URL, cookies, localStorage or sessionStorage. At a 375 px viewport the dialog fits (18-357 px) with no horizontal page scroll. Local open mode (no password): Chrome 156 and Edge 156 harness PASS (paged ledger, filters, detail, preview, topology, reset, duplicate, mobile). Not rechecked in this pass: 200% zoom and screen-reader behaviour of the new dialog.

## Hosted-mode browser re-check (2026-11-01, second pass)

Packaged JAR with a temporary operator password, Chrome 156 and Edge 156 (Playwright, headless): read-only label, unauthorized action opens the sign-in dialog without mutating, wrong then correct password, a payment through inject, relay and bridge upload into the ledger, transaction detail dialog, node disconnect and reconnect, sign-out blocking actions again, no credential in the page, URL, cookies or storage, 390 px mobile viewport (dialog fits, no horizontal scroll). Genuine 200% browser zoom (profile default zoom level, device pixel ratio 2.5) at 1280 px and 390 px windows: no horizontal overflow and the dialog fits (Chrome CSS widths 633 and 251; Edge 629 and 247). Windows Narrator announcements were not observed and remain unverified.

## Dashboard redesign checks — 2026-11-01

The dashboard was redesigned (light "ledger paper" palette, dark masthead, system fonts, stepper-style payment flow, status
pills with shape and text — not color alone, redesigned topology with arrows, packet counts and a text equivalent, structured
delivery history). Payment logic, API contracts and element IDs were not changed. Checked against the redesigned page:

- **Browser regression harness** (local Playwright script, not part of the repository): real paged ledger, filters, detail dialog
  and focus return, advisory preview, observed topology with injected unavailable/error states, duplicate delivery, reset and a
  390px layout all reported PASS in Chrome 156.0.8078.76 and Edge 156.0.4314.50. Its unavailable/error states use injected
  browser routes; backend failure behavior is covered by the Java tests. The script's button-label patterns were updated for
  the new capitalization; no assertion about behavior was weakened.
- **Genuine 200% browser zoom** (browser zoom preference in disposable profiles) at 1280 and 390 px physical width: CSS widths
  640 and 195, no horizontal page overflow in Chrome or Edge. **This check caught a real defect in the first redesign** — device
  cards and the pager overflowed at 195 CSS px (page 241 px wide). Both were fixed (wrapping flex rows) and the check was rerun.
- **Overflow probe** (no element extends past the viewport) at 1440, 820 and 390 px, and at 195 and 170 CSS px: none.
- **Screenshots** at 1440, 820 and 390 px were inspected by eye; the Chrome console showed no errors or failed requests
  (an initial missing-favicon 404 was fixed with an inline icon).
- **Contrast:** 16 text/background pairs used by the design were computed; all are at least 5.19:1 (WCAG AA body text needs
  4.5:1). The existing unit test still verifies the six button colors against white text.
- **Not done:** Windows Narrator speech was not observed — **announcements remain unverified**. No physical-device testing and
  no full WCAG audit.

---

## Handover browser recheck — 2026-10-30

Against a freshly packaged app on OS-assigned loopback port 50273, `scripts/prepare-demo.cjs` created 21 real settled transactions and verified conserved balances. The existing local Playwright `target/browser-tools/release-review.cjs` reported PASS separately in Chrome **156.0.8078.73** and Edge **156.0.4314.50** for real ledger pagination/filtering/detail focus, advisory preview, observed topology/reset, duplicate delivery and 390px mobile layout. Its unavailable/error browser states use injected routes; backend behavior is separately covered by Java and HTTP tests. `target/browser-tools/release-zoom.cjs` passed genuine 200% zoom in both browsers at physical widths 1280 and 390: CSS viewport/scroll widths were 640/640 and 195/195, DPR 2. No page-level overflow was observed in those checks. This was not a full WCAG audit or physical-device test. **Narrator spoken announcements remain unverified** because no audible/transcribed speech session was used. No video was recorded. See `docs/DEMO.md` for recording prerequisites.

## Integrated release-review browser checks — 2026-10-27

The packaged app ran on loopback with **21 real settled database records** prepared through existing send/gossip/flush endpoints. Chrome **156.0.8078.48** and Edge **155.0.4283.62** each passed a rendered integrated check: real ledger page 2, server-wide status/account filters and empty results, a detail dialog opened by keyboard and closed with Escape with focus returned to the same row/page, advisory preview with unchanged account/ledger snapshots, real four-copy gossip observation with diagram/text parity, reset, duplicate delivery, 390px layout and no JavaScript exceptions. The test deliberately aborted one ledger request to verify previous rows remained with an error, and supplied one malformed mesh-state response to verify the explicit unavailable state; these two browser routes are **mocked failure states**, not backend failures. A subsequent aborted mesh-state request retained the prior topology with a stale-data error. The new ledger DTO's hash omission was separately confirmed by real packaged HTTP responses and exact-field backend tests. `target/browser-tools/release-chrome-mobile.png` was visually inspected.

Genuine 200% Chrome/Edge browser zoom was set in **new isolated profiles**, not by resizing alone. At physical widths 1280 and 390, both measured DPR **2** and CSS viewport widths **640** and **195**, respectively; document scroll width equaled the CSS viewport in all four cases. This checks page-level overflow at those sizes, not all devices or a full WCAG audit. Narrator speech still could not be observed and remains **unverified**. No native screen recorder was detected, and a Playwright video probe failed for missing FFmpeg; no video was recorded. The recording handoff is in `docs/DEMO.md`.

## Observed topology browser follow-up — 2026-10-26

The packaged dashboard was rendered in Chrome **156.0.8078.47** and Edge **155.0.4283.62** at a 390×844 mobile viewport. Both showed five current nodes, no invented lines before gossip, zero-transfer text after an empty round, and four lines/text entries matching real `/api/mesh/state` transfer observations after a demo packet was injected and gossiped. Clearing mesh packets removed those observations. An aborted mesh-state request left the previous diagram visible and showed a stale-data error. Real account/ledger snapshots were unchanged by initial visualization reads. Both browsers also passed a separate mocked 45-row ledger filter/pagination/detail regression harness. `target/browser-tools/topology-{chrome,msedge}-mobile.png` captures were made; the Chrome capture was visually inspected. The first Edge detail-focus harness attempt timed out because its selector changed rows during polling; a stable ID selector passed on rerun. No complete route, physical topology, or Narrator speech was verified. The Narrator announcement matrix below remains **unverified**.

## Server-wide ledger filtering browser follow-up — 2026-10-25

The packaged dashboard rendered in Chrome **156.0.8078.47** and Edge **155.0.4283.62**. A temporary local Playwright route supplied **mocked 45-row paged responses** to verify status and account filters across pages, combined filters, counts, page reset, older filtered page, detail dialog close/focus retention, empty results, aborted filter request with previous rows retained, clear controls and no JavaScript exceptions. Real backend account and latest-ledger API snapshots were unchanged. This browser run verifies UI behavior against mocked multi-page data; the 50-row backend integration test separately verifies actual persisted database filtering. The browser test did not verify Narrator speech; its announcement matrix below remains **unverified**.

## Transaction detail browser follow-up — 2026-10-25

The packaged dashboard was rendered in installed Chrome **156.0.8078.47** and Edge **155.0.4283.62**. A real demo transaction was settled through send/gossip/flush, then its detail was opened with Enter and closed with Escape; focus returned to its ledger button, page 1 and the row remained, and account/ledger API snapshots were unchanged. Both browsers also showed explicit errors for an aborted detail request and mocked 404, rejected a deliberately mismatched successful response without displaying the wrong sender, and retained page 2 after closing an older-record detail using mocked page data. The dialog remained within a 390px viewport in both engines; `target/browser-tools/detail-chrome-mobile.png` was visually inspected. The mocked page/response cases are UI isolation checks, not evidence of real older persisted records or a real 404 from the browser path; the backend integration test separately covers real identifier lookup and HTTP codes. No Narrator announcement was heard or verified; the screen-reader matrix below remains unverified.

## Ledger pagination browser follow-up — 2026-10-22

The new pager was rendered in installed Chrome 156.0.8078.47 and Edge 155.0.4283.62 against the packaged app. A temporary Playwright route supplied **mocked 21-record page responses** to exercise first/last page, page-local filters, clearing filters, a failed page request, stale-data warning and focus retention when the activated boundary control becomes disabled. Both browser runs passed. Separately, the backend integration test verified real database pagination with 23 records; the packaged HTTP smoke verified the empty first page from the real endpoint. The browser route mock is not evidence of 21 actual persisted runtime transactions. No Narrator speech was observable; all announcement checks below remain unverified.

## Narrator announcement continuation — 2026-10-22

**Repeat request, same environment:** after rereading the plan and progress files, one fresh `cua.getState()` call again returned `{"apps":[],"browsers":[]}`. No interactive Windows desktop or observable speech channel appeared. The dashboard and Narrator were not launched in this repeat; no spoken words, browser version for a Narrator session, focus path or pass/fail result can be recorded. Every row below remains unverified. The manual action below is still required; no unavailable interaction was retried.

**Result: blocked before an announcement check could begin.** This agent session runs in the local Windows project folder, but exposes no interactive Windows desktop, browser tab, native application, or audible/captured speech output. The single desktop-control inventory call, `cua.getState()`, returned `{"apps":[],"browsers":[]}`. The installed Narrator version from the prior inventory is 10.0.26100.8972; Narrator was **not launched or observed** in this continuation. No browser was used in this continuation, so Chrome 156/Edge 155 results below remain prior browser evidence, not Narrator/browser combinations tested here. No unavailable desktop interaction was retried.

| Required check | Content that should be checked in an observable session | Narrator observation this continuation |
| --- | --- | --- |
| Page title, headings, major regions | Page title “OfflinePay — Network Simulator”; main landmark; Demo Flow, Mesh Devices, Account Balances, Transaction Ledger, Bridge delivery history and Activity Log headings/regions | **Unverified:** no speech output or desktop focus |
| Summary, controls, node actions, filters | Eight summary metric labels and values; sender/receiver/amount/PIN labels; node action names and changed state; Status and Sender or receiver filters and Clear filters | **Unverified:** no speech output or desktop focus |
| Available risk result | Advisory risk heading; score, category, synthetic-model warning, and statement that preview does not submit a payment | **Unverified:** no speech output or desktop focus |
| Risk transitional/error states | Loading announcement; invalid amount; request error; actual unavailable-model result with no score | **Unverified:** no speech output or desktop focus |
| Ledger table and empty result | Ledger table name, row/column structure and headers; “No loaded records match these filters” and match count | **Unverified:** no speech output or desktop focus |
| Focus visibility and retention | Visible focus during Tab navigation, after polling and after node action; Narrator's focused item remains the intended control | **Unverified for Narrator:** prior Playwright focus/visual checks remain separate evidence |

To unblock: provide an interactive Windows desktop session whose browser and Narrator can be controlled **and whose spoken output can be heard or captured**, or have a human tester record a transcript/screen recording with system audio. Run the local dashboard on loopback, start Narrator in that desktop, record Windows/browser/Narrator versions, navigate by keyboard through the table above, and write down the **actual spoken words** alongside focus location and expected content. Exercise the existing available-model dashboard first; then use an invalid amount, a deliberately delayed preview request, a failed preview request, and a separate app run with `--offlinepay.risk.model=classpath:no-such-model.json`. For ledger empty state, apply a no-match filter. Observe at least one automatic refresh and a keyboard-triggered node action. Do not treat DOM accessibility names or automated browser snapshots as spoken-announcement evidence.

No defect was observed because no Narrator interaction occurred. No application code, test, dependency or payment behavior was changed; the prior Chrome/Edge and test results below were not rerun. `git diff --check` passed, and all **42** untracked `bin/` files matched the pre-work SHA-256 baseline. No commit, push, publication or deployment.

## Chrome/Edge browser-control milestone — 2026-10-22

The installed **Chrome 156.0.8078.47** and **Edge 155.0.4283.62** were each launched and controlled directly with local `playwright-core` (installed only below ignored `target/browser-tools/`; no repository dependency or browser download). Playwright used isolated temporary profiles/debug pipes; no network-accessible debugging listener was enabled. The packaged app ran on an ephemeral loopback port. This supersedes the browser-control blocker reported in the historical follow-up below.

The rendered browser harness `target/browser-tools/validate.cjs` completed **72 assertions, 0 failures** (36 per browser). At 1280×800 and 390×844 it checked load without JavaScript exceptions, eight summary cards, five node controls, four account rows, keyboard disconnect/reconnect, focus persistence through a polling interval, visible focus outline, no page-level horizontal overflow or off-screen controls, real model score/category, invalid draft, deliberately delayed loading, aborted-request error, read-only preview, ledger status/account filters/clear/no-match, send/gossip/settle, repeat delivery, delivery history and unchanged balances/ledger after duplicate. Settlement created exactly one SETTLED row per new payment and conserved total account balance. Preview/filter comparisons found no account or ledger changes. The API-error state was induced by aborting only the browser's preview request; it was not a backend outage. Initial harness runs failed on two test assumptions (empty-ledger wording and an old history entry satisfying a wait); both harness waits were corrected, then the complete run passed. No application bug was reproduced.

A separate packaged run with `--offlinepay.risk.model=classpath:no-such-model.json` displayed **unavailable with no score in both browsers** (`target/browser-tools/final-states.cjs`). Genuine **200% browser page zoom** was established by setting Chromium's default zoom preference in disposable, isolated Chrome/Edge profiles before launch. Both browsers measured DPR ≈2 and CSS viewport widths of 640 at 1280px and 195 at 390px. At both sizes, DOM geometry found no page-level horizontal overflow, off-screen button/input/select or overlapping controls. Screenshots were captured in `target/browser-tools/*-prefzoom-{desktop,narrow}.png` and visually reviewed; tables retain their intentionally scrollable regions. A Playwright keyboard shortcut and a temporary sideloaded extension did not change zoom in branded browsers and were **not** counted as validation. Chromium's zoom preference is described in [its source](https://chromium.googlesource.com/chromium/src/+/lkgr/chrome/browser/ui/zoom/chrome_zoom_level_prefs.cc); the zoom level/factor conversion follows [Chromium's page zoom formula](https://chromium.googlesource.com/chromium/src/+/787f41564/content/common/page_zoom.cc). This is actual browser zoom, not viewport-only emulation.

Windows Narrator **10.0.26100.8972** is installed, but no native application or speech-output surface is exposed in this session (`cua.getState()` returned `apps: [], browsers: []`). We could neither direct Narrator's keyboard focus nor observe its spoken announcements. **No Narrator announcement check passed or failed.** Playwright checked semantic labels and visible focus, which does not substitute for a screen-reader session. Smallest remaining manual action: attach a controllable Windows desktop/Narrator session with observable speech or have a human run Narrator over the local dashboard and record the exact announcements for headings, controls, loading, risk result/error and ledger table.

Final repository verification: `.\mvnw.cmd -B -ntp package` **29 tests passed, 0 failures/errors/skips, BUILD SUCCESS** (`target/browser-tools/final-package.log`); `node --test tests/dashboard.test.cjs` **20 passed**; `.\.venv-ml\Scripts\python.exe -m unittest discover -s ml -p 'test_*.py' -v` **10 passed**. `git diff --check` passed. All **42 untracked `bin/` files** matched their pre-work SHA-256 hashes. No application source, dependency manifest, payment logic, model, or tests were changed for this milestone. No commit, push, publication or deployment.

**Remaining validation:** Narrator announcements in an observable Windows desktop session. Cross-browser checks cover these installed versions and the listed scenarios, not physical devices or a full WCAG audit.

## Cross-browser and accessibility follow-up — 2026-10-22

This follow-up did not establish cross-browser, 200% zoom, or screen-reader coverage. Chrome 156.0.8078.47, Edge 155.0.4283.62 and Windows Narrator 10.0.26100.8972 were found installed on the host, but no Chrome/Edge tabs or native apps were exposed to computer-use control. Direct attempts to bind Chrome and Edge returned “Browser is not available.” Firefox, NVDA, a project Playwright/Puppeteer dependency and axe-core were not found. Installed versions are **inventory only**, not tested browser versions.

The in-app browser rendered the packaged dashboard at its default 1280px viewport. Its accessibility tree showed the main landmark, H1→H2/H3 heading order, named account and ledger table regions, labeled sender/receiver/amount/PIN inputs, named node buttons, and text for ledger/risk status. DOM inspection found polite live status regions for connection state, risk preview and ledger match count. This confirms markup exposed to that browser's accessibility tree; it does not confirm what Narrator announces. A browser zoom shortcut was attempted, but screenshot/inspection could not complete and the browser connection later disappeared. No 200% zoom or text-resize outcome is claimed. The prior milestone's 1440/768/390/320px viewport checks are preserved below as historical evidence, not repeated here.

No code defect was reproduced in this partial accessibility pass, so application code and tests were left unchanged. The existing frontend contrast and focus tests remain green. Final checks for this follow-up:

- `.\mvnw.cmd -B -ntp test`: 29 passed, 0 failures/errors/skips, BUILD SUCCESS (`target/cross-baseline-test.log`).
- `.\mvnw.cmd -B -ntp package`: 29 passed, 0 failures/errors/skips, BUILD SUCCESS (`target/cross-baseline-package.log`).
- `node --test tests/dashboard.test.cjs`: 20 passed, 0 failures/skips.
- `.\.venv-ml\Scripts\python.exe -m unittest discover -s ml -p 'test_*.py' -v`: 10 passed.
- `node tests/runtime-smoke.cjs http://127.0.0.1:<ephemeral-port>`: 5 passed against a fresh packaged local run. An earlier smoke attempt against a server that had exited returned ECONNREFUSED; rerunning with a fresh server passed. This remains HTTP verification, not browser rendering.
- `git diff --check`: passed. All 42 files in untracked `bin/` matched their pre-work SHA-256 hashes. No source/dependency change, commit, publication or deployment.

**Remaining single task:** establish controllable Chrome and Edge browser sessions and a Narrator session, then run the requested per-browser scenario matrix, real 200% browser zoom/text-resize inspection, and announcement checks. Record versions from the sessions actually used. Physical devices and full WCAG certification remain outside the verified scope.

Completed 2026-10-21 (Asia/Calcutta). Tested the packaged Spring Boot app on loopback using the connected in-app browser through its Playwright/DOM and screenshot APIs. No project Playwright, @playwright/test or Puppeteer dependency was installed or added. These were interactive browser checks, not a committed Playwright test suite.

## Browser coverage

| Check | Observed result |
| --- | --- |
| Initial load, summary and node controls | Five nodes, four accounts, zero initial ledger rows, correct summary and no browser console errors in healthy sessions |
| Risk preview | Loading text observed, then real model score/category and advisory/synthetic limitations; Alice-to-Bob 500 with balance 5000 and zero recent sends produced 2.8% |
| Invalid draft and edits | Negative amount showed validation; editing amount invalidated the previous assessment |
| Missing model | Separate launch with `--offlinepay.risk.model=classpath:no-such-model.json` displayed unavailable with no assigned score |
| API outage | Stopping the test server produced risk-request failure and stale-dashboard warning; no fallback score |
| Read-only behavior | Comparing displayed account and ledger tables before/after preview and filters showed no changes; HTTP smoke and backend tests independently verify persisted invariants |
| Connectivity and keyboard controls | Disconnect/reconnect changed connected count 5→4→5; internet toggle worked by Enter; Tab focus has a visible outline |
| Valid delivery and duplicate | Send 500, gossip, flush: Alice 5000→4500, Bob 1000→1500, one SETTLED row; repeat flush: DUPLICATE_DROPPED with unchanged balances/row and delivery history updated |
| Insufficient funds on final build | Send 100000, gossip, flush: REJECTED with insufficient_funds history and unchanged balances |
| Ledger filters | Settled/rejected filters, case-insensitive sender/receiver matching, no-match state, clear action and filter persistence across refresh verified |
| Keyboard refresh regression | Before fix, automatic polling replaced the focused node button and focus moved to BODY. After fix, button focus survives polling and returns after action; current control label/action updates correctly |
| Narrow tables | Focusable named scroll regions; at 390px, ledger region width 318px/content 420px (empty table), ArrowRight moved scrollLeft to 40 with a visible outline |

## Responsive and accessibility review

Rendered screenshots and DOM geometry checked at 1440×1000, 768×1024, 390×844 and 320×720. Page scroll widths were respectively 1425, 753, 375 and 305px (vertical scrollbar excluded), with no page-level horizontal overflow. At 320px no button/input/select extended beyond the viewport. Reviewed top summary/payment/risk controls and lower node/table/history sections across the browser session. Tables intentionally scroll horizontally rather than clipping or wrapping headers into fragments.

Fixed hover text contrast: old white-on-hover green/red/blue ratios were approximately 3.37/3.35/3.34:1. All six active normal/hover button colors now meet 4.5:1; an automated test calculates these ratios. Step numbers now use dark text on blue. Added a main landmark, corrected Demo Flow from h3 to h2, preserved explicit control labels, and applied visible focus to scroll regions as well as controls. Risk/category/status remain textual.

Screenshots are local generated evidence, not tracked assets: `target/ui-desktop.jpg`, `target/ui-tablet.jpg`, `target/ui-mobile.jpg`.

## Automated verification

- Pre-edit baseline: Maven 29 passed, frontend 17 passed, ML 10 passed.
- Final `mvnw.cmd -B -ntp package`: 29 passed, 0 failures/errors/skips, BUILD SUCCESS (`target/ui-final-package.log`). This ran the full backend suite.
- Final `node --test tests/dashboard.test.cjs`: 20 passed, 0 failures/skips. New coverage checks retained node/button identity, latest-state actions, node removal and active button contrast.
- Final `.venv-ml\Scripts\python.exe -m unittest discover -s ml -p 'test_*.py' -v`: 10 passed.
- `node tests/runtime-smoke.cjs http://127.0.0.1:53655`: 5 passed against the final packaged app.
- JavaScript syntax and `git diff --check`: passed.
- One initial new test failed because its test fixture used child index 5 instead of 4 for the packet container; corrected the index without removing any assertion. A mobile screenshot also caught excessive table word wrapping during implementation; nowrap cells fixed it and browser scrolling was rechecked.

## Limits and next task

Coverage is one connected browser engine with viewport emulation, not physical mobile hardware or cross-browser certification. No screen-reader session or full WCAG audit was performed. Expected network errors occurred during the deliberate outage; healthy browser sessions had no captured error logs. Synthetic recall remains 28.6%; no real-world fraud detection or production UPI verification.

Next recommended task: add repeatable cross-browser UI coverage with screen-reader/zoom checks before broadening the dashboard. Transaction detail/full-history pagination remains a separate future feature. No publication or deployment is authorized.
