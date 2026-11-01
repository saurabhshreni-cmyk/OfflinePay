# OfflinePay development plan

Updated: 2026-10-30 (Asia/Calcutta). This is a staged plan; the status below distinguishes implemented increments from remaining work. See the [actual architecture](docs/PROJECT_ARCHITECTURE.md) and [Phase 7 reliability matrix](docs/PHASE7_RELIABILITY_MATRIX.md).

## Current implementation status

- 2026-10-30 bounded handover checkpoint: no new product feature or production payment change. Added two tests proving correctly signed expired/future-dated packets are rejected without a cache claim, ledger mutation or balance movement. Targeted suite 6/6 before and 8/8 after; full Maven test/package each **35/35**, frontend **24/24**, ML **10/10**, packaged HTTP smoke **9/9**. A fresh local demo seed created 21 settled records with conserved balances. Chrome 156.0.8078.73 and Edge 156.0.4314.50 integrated checks passed; both passed genuine 200% zoom at tested widths. Port 56669 could not bind; an OS-assigned loopback port worked without terminating another process. Feature development remains closed for the present simulator scope. Publication/licensing and untracked-file manifest are the next handover gate; public hosting, automated video and Narrator speech remain unverified. See handover/matrix for evidence and remaining gaps.

- 2026-10-27 final local-demo review: **feature development closed for the current educational simulator scope**. A packaged HTTP audit exposed the internal packet hash in legacy/paged ledger results; explicit summary DTOs removed it without changing dashboard fields or payment behavior, and an exact-field regression test passed. Final Maven `test`/`package` **33 passed**, frontend **24 passed**, ML **10 passed**, packaged smoke **9 passed**. Chrome 156.0.8078.48 and Edge 155.0.4283.62 passed real seeded-ledger and topology UI checks plus genuine 200% zoom; Narrator remains unverified. A repeatable 21-payment local preparation script and [demo walkthrough](docs/DEMO.md) were verified. The project is ready for **local simulated demonstration**, not public distribution or production UPI. Phase 7 reliability gaps, accessibility speech, real-network/real-fraud evidence and redistribution licensing remain outstanding. Next step, if distribution is wanted: a separate reliability/licensing review, with no automatic feature work or publication.

- 2026-10-26 observed topology visualization increment: Phase 5 now shows current nodes and bounded last-round transfer links from actual simulator copies, with text equivalents and truthful empty/unavailable/complete-route limitations. Backend `test`/`package` **33 passed**, frontend **24 passed**, ML **10 passed**, packaged smoke **9 passed**; Chrome/Edge real-gossip/mobile checks passed, with separate ledger regression checks. **Next task:** final release-readiness review and demo preparation. Phase 7 reliability matrix and observable Narrator announcements remain incomplete; no complete routing history, physical mesh or real-world fraud validation is claimed.

- 2026-10-25 server-wide ledger filtering increment: Phase 5 status and account filters now run as bounded database queries before pagination, with filtered totals and page clamping. Dashboard filter changes request the server, show loading/error without erasing prior records, and preserve filtered-page detail/focus behavior. Backend `test`/`package` **32 passed**, frontend **21 passed**, ML **10 passed**, packaged smoke **8 passed**; Chrome/Edge rendered filter checks passed with mocked 45-row pages, and backend tests used 50 persisted rows. **Next Phase 5 task:** topology/routing visualization in a small, testable increment. Phase 7 reliability expansion and observable Narrator announcements remain open; Narrator speech is **unverified**.

- 2026-10-25 read-only transaction detail increment: Phase 5 now includes an identifier-scoped safe detail DTO and accessible ledger dialog. It preserves page/rows, handles unavailable metadata and request/mismatched-ID errors, and returns keyboard focus on close. Backend `test`/`package` **31 passed**, frontend **24 passed**, ML **10 passed**, packaged smoke **7 passed**; Chrome/Edge detail interactions verified with a real transaction plus isolated mocked failure/older-page cases. No internal packet hash in the detail response. **Next Phase 5 task:** server-wide status/account filtering rather than only current-page filtering. Topology animation, Phase 7 reliability expansion and observable Narrator announcements remain open; Narrator speech is still **unverified**.

- 2026-10-22 full-ledger pagination increment: Phase 5 now includes a read-only 20-record paged ledger API and dashboard Previous/Next controls. Pages are newest-first, display total/page counts and preserve page-local filters during refresh; focus is restored at page boundaries. Existing latest-20 API remains compatible. Full backend test/package **30 passed**, frontend **22 passed**, ML **10 passed**, packaged HTTP smoke **6 passed**; Chrome/Edge UI pager checks passed with mocked 21-record page data, while the backend test used 23 actual database rows. Next small Phase 5 task: read-only detail view for a selected transaction. Server-wide status/account search, animation and the broader Phase 7 reliability matrix remain open. Narrator announcements remain **unverified** until an observable desktop/speech session exists.

- Repeat Narrator request on 2026-10-22: a fresh session inventory still exposed no desktop apps or browsers and no observable speech. Announcement validation cannot proceed in this environment; the manual desktop/audio handoff in `docs/UI_VALIDATION.md` remains the exact next step. No checks were reclassified as passed.

- 2026-10-22 Narrator continuation: **blocked before announcement testing**. The current agent session exposes no interactive Windows desktop or speech observation (`cua.getState()` returned empty apps/browsers). The six requested Narrator announcement groups remain unverified. No application change or test rerun occurred; `docs/UI_VALIDATION.md` has the manual test matrix. Next action is to provide observable Narrator speech in an interactive Windows desktop, or a human-recorded transcript with system audio. Preserve the completed Chrome/Edge and zoom evidence below; do not start another feature in this milestone.

- 2026-10-22 cross-browser continuation: installed Chrome 156.0.8078.47 and Edge 155.0.4283.62 were controlled directly with temporary local Playwright; the rendered dashboard matrix passed 72/72 assertions across both browsers. Real 200% page zoom was measured in isolated profiles and checked at desktop/narrow sizes, including overflow and control overlap. Actual missing-model runs displayed unavailable with no score. Maven package 29 tests, frontend 20 and ML 10 all passed. See `docs/UI_VALIDATION.md`. **Remaining accessibility check:** Narrator announcements require an observable Windows desktop/speech session; no Narrator result is claimed. Stop after this milestone; do not begin new features.

- Recovery and original baseline: verified; no Maven/JUnit version changes required. Current regression suite verifies signatures, rejection status, duplicates and balance invariants.
- Settlement/authentication: REJECTED response mapping, simulated-sender Ed25519 signatures, canonical ciphertext replay hashes, persisted replay lookup, input checks and loopback defaults implemented. Demo controls still do not authenticate human identity.
- Simulator: connectivity/internet controls, actual forwarding counts, bounded delivery history and summary API implemented. Network remains all-to-all; topology animation/routing detail is pending.
- Dashboard: summary cards, node controls, delivery history, latest-20 filtering and advisory preview implemented. Connected-browser validation completed for desktop/tablet/mobile, risk states, filters, delivery and keyboard controls. Fixed polling focus loss, hover contrast and table scrolling/semantics. See docs/UI_VALIDATION.md for coverage limits. Transaction detail/full-history pagination and animated topology remain pending.
- ML: rule baseline and logistic classifier trained on grouped synthetic data; read-only advisory preview API and dashboard display now use the existing JSON scaler/model. Cross-language parity, invalid inputs, model outage, stale responses and settlement independence are tested. Synthetic recall remains 28.6%; no real-world effectiveness claim. See `ml/README.md` and `ml/evaluation.json`.
- Advisory-preview phase implemented; verification is described by the tests and documents linked above. No risk-service dependency was added to settlement and no dependencies were added.
- Current verification (2026-10-21 UI milestone): Maven package ran 29 tests and built the executable JAR; frontend 20 passed; ML 10 passed; packaged HTTP smoke 5 passed. Zero failures/errors/skips in final runs. Healthy browser sessions had no captured console errors; desktop 1440px, tablet 768px and mobile 390/320px layouts rendered and inspected.
- Exact next recommended task after this browser milestone: observe Narrator announcements in a controllable Windows desktop session. Chrome/Edge and genuine 200% zoom checks are now recorded in `docs/UI_VALIDATION.md`; transaction detail/full-history pagination, animated topology and richer model features remain separate future increments.
- Historical 2026-10-22 follow-up: Chrome 156, Edge 155 and Narrator were installed but unavailable to the connected computer-use surface at that time; the in-app browser's default-viewport accessibility tree was inspected. Cross-browser and zoom gaps were closed in the continuation above. Narrator announcements remain open. No code change was justified; details in `docs/UI_VALIDATION.md`.

## Scope and baseline

Educational simulation — not connected to real UPI or banking infrastructure.

Preserve Spring Boot 3.3.5, Java 17 source compatibility, Maven Wrapper 3.9.9, Thymeleaf, plain browser JavaScript, JPA/H2, the RSA-OAEP/AES-GCM packet format, transactional settlement, account optimistic locking, database packet-hash uniqueness, and all three existing tests. No frontend framework is needed for the initial dashboard. Preserve the existing untracked `bin/` directory.

Current architecture: dashboard -> REST controllers -> virtual mesh -> bridge ingestion -> decryption/freshness -> transactional ledger. The mesh is entirely in-process; there is no implemented Bluetooth networking or bank connection. Accounts, keys, mesh and deduplication cache are ephemeral.

## Implementation sequence

| Phase | Changes and likely files | Dependencies / complexity | Acceptance criteria |
| --- | --- | --- | --- |
| 0–1: recovery | Diagnose Surefire dumps, compiler output and classpath; change build only with evidence | Existing Maven/JDK; small unless environment issue persists | Existing 3 tests discovered and pass, full suite and package pass without skipping tests; retain failure evidence |
| 2: baseline | Start locally on loopback, exercise dashboard and existing APIs; record results in progress | Phase 1 resolved or blocker documented; small | Dashboard HTTP and rendered UI checked; send/gossip/flush/repeat verified against balances and ledger |
| 3: settlement correctness | `BridgeIngestionService`, `SettlementService`, request DTOs, exception handling, model/repository tests | Existing validation/JPA; medium | Insufficient funds returns REJECTED consistently; invalid requests have safe 4xx responses; amount scale/range and account rules enforced; balances conserved on errors |
| 4: simulator state | `MeshSimulatorService`, `VirtualDevice`, packet metadata, simulation DTOs/controllers; add event history | Phase 3; medium | Independent relay connectivity and bridge internet controls; deterministic rounds, routes, true hop counts, TTL semantics, pending/invalid/duplicate counters from backend events |
| 5: dashboard | Extend `templates/dashboard.html`; extract CSS/JS under `static/`; summary/history/detail endpoints | Phase 4; medium | Responsive dark layout, accessible controls, topology and relay animation, real counts/value/latency, filters/detail view, loading/empty/error states, simulation notice; no fabricated metrics |
| 6: risk component | New `ml/` Python package, synthetic generator, baseline, classifier, training/evaluation/inference; Java risk adapter | Python/scikit-learn; medium-high; agree interface before adding a separate running service | Reproducible seed; saved model + preprocessing + version; held-out precision/recall/F1/confusion matrix/ROC-AUC where defined; malformed input/failure tests; risk shown as advisory only |
| 7: reliability | Expand service/API integration tests and repeatable local scenario runner | Phases 3–6; medium | Valid, duplicate, concurrent duplicate, tampered, invalid, expired, insufficient funds, disconnected nodes, no bridge, TTL exhaustion and ML outage scenarios assert expected outcomes and ledger invariants |
| 8–9: documentation and verification | README, `docs/` architecture/lifecycle diagrams, Windows setup/API/ML/security/demo guides, real screenshots, progress | All implemented phases; medium | Documented commands work; all suites/builds executed; actual counts/evaluation reported; browser workflows checked; diff/secrets/generated-file review complete |
| 10: publication proposal only | Attribution/licensing review, proposed commits/files/remote/visibility | Explicit user approval before any publication | No commit, push, public deployment or repository creation automatically |

## Proposed architecture

```mermaid
flowchart LR
    UI[Thymeleaf + browser JavaScript] --> API[Spring REST API]
    API --> SIM[Virtual nodes + routes + event history]
    SIM --> ING[Bridge validation + deduplication]
    ING --> CRYPTO[Decrypt + freshness + instruction validation]
    CRYPTO --> LEDGER[Transactional settlement + H2]
    ING -. observed features .-> RISK[Advisory risk adapter]
    RISK -. optional inference .-> ML[Python baseline + classifier]
    RISK --> UI
```

There must be no risk-service path that authorizes settlement or bypasses mandatory checks. A timeout, unavailable model or malformed prediction produces an unavailable assessment. Settlement remains governed exclusively by validation, idempotency and balance checks.

## Original audit findings (historical; current status above)

1. `BridgeIngestionService` currently returns SETTLED for any returned transaction, including `Transaction.Status.REJECTED` on insufficient funds.
2. Encryption protects confidentiality and detects modifications to an existing ciphertext. It does not authenticate the sender: anyone with the public key can encrypt new instructions. `pinHash` is never verified, `signedAt` is not a signature, and nonce uniqueness is not enforced. Adding sender signatures or a new authorization protocol is a major architecture decision requiring approval; do not claim this protection exists.
3. Ciphertext hashes use the Base64 text, not canonical decoded bytes. Replay handling should consider equivalent encodings and payment intent identity. Preserve database uniqueness and transactional rollback during improvements.
4. Request validation annotations are not activated by `@Valid`; request size, amount precision/range, nulls, hop count and TTL need explicit handling.
5. Reset clears the deduplication cache while keeping transactions and balances. Database uniqueness remains a safeguard, but later duplicates can become internal errors. Define reset scope explicitly; never delete unrelated data.
6. Failed ingestion claims remain cached; no retry/reconciliation policy exists. Concurrent different payments can encounter optimistic locking errors. Do not equate duplicate receipt with successful settlement.
7. Hop count uses `5 - ttl`, incorrect for non-default initial TTL. Nodes have immutable internet flags, no disconnection controls, and all-to-all connectivity. TTL currently limits forwarding, not bridge ingestion or elapsed lifetime.
8. UI inserts server fields using `innerHTML`, lacks robust HTTP/error handling, mobile layout and backend summary metrics. Escape or use DOM text nodes for untrusted data.
9. API is unauthenticated, H2 console enabled, server binding not restricted in default configuration, internal exception text returned, and financial demo details logged. Keep runtime verification loopback-only; review these before any sharing.

## Test and evaluation design

Retain the original concurrency, tampering and crypto round-trip tests. Add deterministic tests around observed bugs before fixes. Assert both responses and persisted state: total balance conservation, exactly one ledger row for duplicate delivery, no debit/credit for invalid instructions, rollback on persistence failure. Test separate concurrent transfers as well as duplicate packets. Isolate state per test and shut down executors even when assertions fail.

For topology, use deterministic rounds and record actual routes/hops rather than infer from the UI. Verify disconnected and bridge-disabled scenarios with no unintended ledger change. Test API status codes and browser error handling.

Synthetic ML data should be grouped by simulated account/session before train/validation/test splitting; fit preprocessing only on training data. Keep target labels and post-decision settlement outcomes out of prediction features. Distinguish pre-validation and post-validation assessments, document noisy synthetic label rules, class imbalance, threshold choice and the overlap with the rule baseline. Freeze the held-out set before tuning. Report synthetic evaluation only, without real-world fraud-effectiveness claims. Keep datasets and generated model artifacts scoped to `ml/` and document regeneration.

## Attribution and publication gate

Inherited repository: https://github.com/perryvegehan/UPI_Without_Internet, local starting commit `7fb81c0` (`UPI localised decentralised`). Local README's License section states: “Demo code, no license. Use it however you want for learning.” No tracked LICENSE or NOTICE file was found. The upstream repository was inspected on 2026-10-16 and also showed no standalone license in its root listing.

Retain original attribution and distinguish inherited code from new work; see [docs/ATTRIBUTION.md](docs/ATTRIBUTION.md). The original README states "Demo code, no license. Use it however you want for learning."; the project owner has decided to publish on that basis. This is a permission note, not a formal open-source license, and no license file is claimed. Any later license choice for new work is the owner's explicit decision.
