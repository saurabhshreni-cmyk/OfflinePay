# Reliability matrix

Updated 2026-11-01. `verified` means the named automated check passed in the run recorded below; it does not mean
production-grade fault tolerance. Local run (Windows, JDK 21): `.\mvnw.cmd -B -ntp test` ran **44 tests, 0 failures, 0 errors,
0 skipped**. Browser results are in [UI_VALIDATION.md](UI_VALIDATION.md).

| Scenario | Expected behavior | Evidence | Status |
| --- | --- | --- | --- |
| Valid signed payment | One `SETTLED` row; sender debit equals receiver credit | `SimulatorApiTest.dashboardTracksPendingSettlementAndDuplicateAttemptsWithoutDoubleCountingValue` | verified |
| Concurrent duplicate delivery of one packet | Exactly one settlement | `IdempotencyConcurrencyTest.singlePacketDeliveredByThreeBridgesSettlesExactlyOnce` | verified |
| Replay after cache clear / Base64 variation | No second ledger row or balance movement | `PacketAuthenticationTest.replayAfterCacheClearAndBase64ReencodingDoesNotMoveBalances` | verified |
| Tampered ciphertext | `INVALID`, no settlement | `IdempotencyConcurrencyTest.tamperedCiphertextIsRejected` | verified |
| Forged, wrong, copied or malformed signature | `INVALID/invalid_signature`; cannot block a later valid packet | `PacketAuthenticationTest` (4 tests) | verified |
| Correctly signed but expired packet | `INVALID/stale_packet`; no claim, row or balance change | `PacketAuthenticationTest.correctlySignedExpiredPacketDoesNotClaimOrSettle` | verified |
| Correctly signed but >5 min future-dated | `INVALID/future_dated`; no claim, row or balance change | `PacketAuthenticationTest.correctlySignedFutureDatedPacketDoesNotClaimOrSettle` | verified |
| Insufficient funds | API and ledger both `REJECTED`; balances unchanged | `IdempotencyConcurrencyTest.insufficientFundsIsRejectedWithoutMovingBalances`, `SimulatorApiTest.rejectionResponseMatchesLedgerAndBalances` | verified |
| **Distinct concurrent payments, one sender** | All settle once; exact totals | `SettlementReliabilityTest.distinctConcurrentPaymentsFromOneSenderAllSettleWithExactTotals` (12 threads). **Before the fix this test failed**: optimistic-lock collisions surfaced as `INVALID/internal_error` and the failed packet kept its claim, so a redelivery would have been dropped as a duplicate. Fixed by serializing settlement and releasing the claim on failure. | verified |
| Concurrent payments, different senders | Total value conserved; exact per-account balances | `SettlementReliabilityTest.concurrentPaymentsFromDifferentSendersConserveTotalValue` | verified |
| Insufficient-funds race | Never overdraws; exactly the affordable payments settle | `SettlementReliabilityTest.concurrentInsufficientFundsRaceNeverOverdrawsTheSender` (100 balance, six ₹30 payments → 3 settled, 3 rejected, ₹10 left) | verified |
| Settlement failure after the claim | Claim released so redelivery can settle | `BridgeIngestionFailurePolicyTest.failedSettlementReleasesTheClaimSoRedeliverySettles` — uses an **injected** exception on a mocked settlement service, not a real database outage | verified (injected failure) |
| Unique packet-hash collision | Reported as duplicate; claim kept | `BridgeIngestionFailurePolicyTest.uniqueHashCollisionIsReportedAsDuplicateAndKeepsTheClaim` (mocked) | verified (injected failure) |
| Disconnected bridge / internet disabled | No delivery until an eligible bridge exists | `SimulatorApiTest.disconnectedBridgeAndInternetToggleControlDelivery` | verified |
| Zero TTL at source | Cannot reach the bridge | `SimulatorApiTest.zeroTtlCannotReachBridgeAndDashboardIsServed` | verified |
| Node failure during propagation | Disconnected nodes neither send nor receive copies | `SimulatorApiTest.meshStateReportsOnlyObservedLastRoundTransfersAndResetClearsThem` (disconnected exclusion) | verified |
| Invalid compose / preview input | HTTP 400, nothing queued | `SimulatorApiTest.invalidComposeReturns400AndDoesNotInject`, `RiskPreviewApiTest` | verified |
| Risk model missing or invalid | Explicit `unavailable`, null score; payments unaffected | `RiskModelServiceTest`, `RiskPreviewUnavailableTest` | verified |
| ML/Java prediction parity | Java matches Python within 1e-12 on shared fixtures | `RiskModelServiceTest.predictionsMatchPythonIncludingExtremeValues`; `ml/test_risk.py` | verified |
| Ledger read paths | Bounded, read-only, no packet hash | `TransactionPaginationApiTest`, `TransactionFilteringApiTest`, `TransactionDetailApiTest` | verified |
| Health, rate limit, body-size cap | `/health` coarse status; 429 after the limit; 413 for oversized bodies | `HostedGuardsTest` (3 tests) | verified |
| Sandbox reset | Seeded state restored; simulator works afterwards | `HostedResetTest` | verified |
| Detail-view / page request failure in the browser | Prior rows stay visible with an error | Frontend tests plus an injected-failure browser harness (not a backend outage) | verified (browser, injected) |
| Pagination and filters while records are being added | Page content may shift as newer rows arrive; ordering stays newest-id-first | No concurrent-insert test | not tested |
| Process restart | All state resets (accounts, ledger, keys, mesh) | By design; `DatabaseLifetimeTest` covers connection recycling only. Restart is not automated | by design / not automated |
| Failure of a real database during commit | Not simulated beyond the mocked cases above | — | not tested |
| Multiple instances | Not supported (process-local settlement lock, replay cache, mesh) | — | not applicable |
| Complete packet routes / physical BLE | Not implemented; only last-round copies are observed | Documentation and topology tests | not applicable |
| Narrator spoken announcements | Audible heading/control/status/table speech | No observable screen-reader session | not tested |

Retry semantics are deliberately minimal: a failed settlement is **not** retried automatically; its claim is released so a later
redelivery (for example the next bridge upload) is processed. This is not a production banking design.
