# OfflinePay architecture (current simulator)

OfflinePay is a single Spring Boot process with a Thymeleaf page, plain browser JavaScript, five in-process virtual mesh devices, and an in-memory H2 ledger. There is no Bluetooth transport, bank/UPI connection, real account identity, or persistent multi-device network. Start and test commands are in `README.md`; the local presentation is in `docs/DEMO.md`.

```text
dashboard.html + dashboard.js
    | REST (same loopback process)
ApiController ── DemoService → MeshSimulatorService / VirtualDevice
    |                                | last-round copy observations
    |                         BridgeIngestionService
    |                         → decrypt + sender signature + freshness
    |                         → persisted-hash check + idempotency claim
    |                         → SettlementService → Account/Transaction JPA → H2
    └── RiskPreviewController → RiskModelService → ml/model.json
                                  (advisory response only)
```

`DemoService` creates encrypted, signed example packets using ephemeral simulated sender keys. `/api/demo/send` injects a packet into a virtual device; `/api/mesh/gossip` copies it through the in-process, all-to-all network; `/api/mesh/flush` offers bridge-held packets to ingestion. The mesh journal supplies summary and delivery history. `/api/mesh/state` exposes current node state and a bounded list of copies recorded in the most recent gossip round. A displayed line is an observed copy, never a physical connection or complete payment route.

`BridgeIngestionService` decrypts, verifies the registered sender's Ed25519 signature and timestamp, then checks the persisted packet hash and in-memory claim before invoking `SettlementService`. `SettlementService` validates the instruction and performs debit, credit and ledger write transactionally. Insufficient funds records a `REJECTED` transaction without transferring value; the bridge response reports `REJECTED`. `Account` uses optimistic locking, and transaction packet hashes are unique in the database. See `docs/SECURITY.md` for trust limits and `docs/PHASE7_RELIABILITY_MATRIX.md` for tested cases.

The dashboard reads `/api/accounts`, `/api/transactions/page`, `/api/transactions/{id}`, `/api/mesh/state` and simulator summary/history endpoints. The ledger page is queried after database filtering, with a filtered count; detail is read-only. UI request failures retain previously valid rows/observations with an error message. `RiskPreviewController` maps amount, amount/current balance and prior recent sends to the checked JSON model schema. Its score/category never enters the settlement path. The model was trained on synthetic labels; held-out recall is 28.6% at the current threshold, with no real-world fraud claim.

H2 uses `jdbc:h2:mem:upimesh;DB_CLOSE_DELAY=-1` and `create-drop`: data survives pool refreshes inside one JVM but disappears on restart. Keys, mesh packets, recent-send journal and deduplication cache are likewise process-local. `/api/mesh/reset` clears queued packets and related pending state while retaining ledger, balances and replay protection; a process restart resets the demo accounts and ledger. `scripts/prepare-demo.cjs` requires a fresh empty ledger and creates 21 settled sample transactions for the second page.

The default binding is `127.0.0.1:8080`, with H2 console disabled. Locally the demo endpoints are open. When an operator password is configured (mandatory on any non-loopback bind), `SecurityConfig` protects every mutating `/api` call with stateless HTTP Basic while leaving the dashboard, `/health` and read-only endpoints public. Hosting remains a single shared simulator with no per-visitor isolation or persistence; see [SECURITY.md](SECURITY.md) and [DEPLOYMENT.md](DEPLOYMENT.md).

## Hosting additions

`HealthController` serves `GET /health` (coarse status only). `RequestGuardFilter` caps `/api` request bodies and, when `RATE_LIMIT_PER_MINUTE` is above zero, rate-limits POST/PUT calls per client address. `SecurityConfig`, `OperatorAuthFilter` and `LoginThrottle` implement operator authentication, HTTPS-header enforcement and brute-force lockout. `HostedResetService` can restore the seeded state on a timer (`HOSTED_RESET_MINUTES`). `BridgeIngestionService` serializes settlement within the process and releases the duplicate claim if a settlement does not commit. All of these are inert or local-only by default; see [DEPLOYMENT.md](DEPLOYMENT.md).
