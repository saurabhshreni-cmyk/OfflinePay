# Reliability matrix

Updated 2026-11-01. `verified` means the named automated check passed in the run recorded below; it does not mean
production-grade fault tolerance. Local run (Windows, JDK 21): `.\mvnw.cmd -B -ntp test` ran **66 tests, 0 failures, 0 errors,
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
| Anonymous mutation in hosted mode | Payment, gossip, flush, reset, node control, bridge ingest and unknown `/api` routes return 401; balances and ledger unchanged; no browser prompt header | `OperatorAuthenticationTest.anonymousMutationsAreRejectedAndChangeNothing` | verified |
| Wrong or unknown operator credentials | 401 | `OperatorAuthenticationTest.incorrectCredentialsAreRejected` | verified |
| Authorized operator actions | send, gossip, node control and reset succeed | `OperatorAuthenticationTest.authorizedOperatorCanOperateTheSimulator` | verified |
| Public read policy and `/health` | Dashboard, health, read-only GETs and risk preview return 200 without credentials | `OperatorAuthenticationTest.readOnlyEndpointsAndHealthStayPublic`, `unknownPathsAndNonApiWritesAreNotOpen` | verified |
| Secret exposure | The operator password is absent from public bodies and headers | `OperatorAuthenticationTest.secretNeverAppearsInPublicResponses` (logs, image and page source also checked manually, see DEPLOYMENT.md) | verified |
| Brute-force lockout | 5 failures, then 429 even for the correct password; `/health` unaffected | `OperatorLockoutTest` | verified |
| Fail-closed startup | Public bind without a (16+ character) password refuses to start; message never echoes the value | `OperatorAccessPolicyTest` (4 tests); packaged JAR and container start-up refusal checked manually | verified |
| Plain-HTTP credentials behind a proxy | `X-Forwarded-Proto: http` with credentials is refused (403) | `OperatorAuthenticationTest.httpsOnlyProxyHeaderBlocksCredentialsOverPlainHttp` | verified |
| Malformed authorized input | 400 without internals | `OperatorAuthenticationTest.authorizedMalformedInputIsAClientErrorWithoutInternals` | verified |
| Per-client lockout behind a trusted proxy header | One address locked after 5 failures (also against the correct password); a second address and the peer address are unaffected | `ProxyClientAddressTest.oneClientsFailuresNeverLockAnotherClient` (simulated `X-Real-IP`, not a real Railway edge) | verified (simulated proxy) |
| Spoofed client-address headers | Ignored by default; with a trusted header, `X-Forwarded-For` and malformed values cannot evade the lock | `DefaultClientAddressTest`, `ProxyClientAddressTest.spoofedForwardedForAndMalformedRealIpDoNotEvadeTheLock` | verified |
| Lockout expiry and recovery | Locked 15 minutes, then recovered; counter restarts; success clears; stale failures age out | `LoginThrottleTest` (controllable clock) | verified |
| Per-address rate limit | Limit applies per address; `/health` and reads never limited | `ProxyClientAddressTest.rateLimitIsPerClientAddressAndNeverAppliesToHealthOrReads` | verified |
| HTTPS enforcement | `http` or (when required) a missing proto header is refused for credentials; `/health` unaffected | `ProxyClientAddressTest.credentialsRequireTheEdgesHttpsHeader` | verified (simulated proxy) |
| Detail-view / page request failure in the browser | Prior rows stay visible with an error | Frontend tests plus an injected-failure browser harness (not a backend outage) | verified (browser, injected) |
| Pagination and filters while records are being added | Page content may shift as newer rows arrive; ordering stays newest-id-first | No concurrent-insert test | not tested |
| Process restart | All state resets (accounts, ledger, keys, mesh) | By design; `DatabaseLifetimeTest` covers connection recycling only. Restart is not automated | by design / not automated |
| Failure of a real database during commit | Not simulated beyond the mocked cases above | — | not tested |
| Behaviour on a real Railway edge (actual `X-Real-IP` value, TLS header) | Not run on any platform | — | not tested |
| Multiple instances | Not supported (process-local settlement lock, replay cache, mesh) | — | not applicable |
| Complete packet routes / physical BLE | Not implemented; only last-round copies are observed | Documentation and topology tests | not applicable |
| Narrator spoken announcements | Audible heading/control/status/table speech | No observable screen-reader session | not tested |

Retry semantics are deliberately minimal: a failed settlement is **not** retried automatically; its claim is released so a later
redelivery (for example the next bridge upload) is processed. This is not a production banking design.
