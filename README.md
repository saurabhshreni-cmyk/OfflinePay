# OfflinePay — Offline Payment Network Simulator

[![CI](https://github.com/saurabhshreni-cmyk/OfflinePay/actions/workflows/ci.yml/badge.svg)](https://github.com/saurabhshreni-cmyk/OfflinePay/actions/workflows/ci.yml)
![Java 17+](https://img.shields.io/badge/Java-17%2B-2f4b6e)
![Spring Boot 3.3](https://img.shields.io/badge/Spring%20Boot-3.3-0b5d56)
![Educational simulator](https://img.shields.io/badge/scope-educational%20simulator-6b4f00)

**Live demo: [offlinepay-a3pc.onrender.com](https://offlinepay-a3pc.onrender.com)** (read-only for visitors; a free instance, so the first load after an idle period can take about a minute)

> **OfflinePay is an educational network and payment simulator. It does not connect to UPI, banks, real payment rails, or financial institutions. It cannot transfer real money and must not be used for actual financial transactions.**

![OfflinePay dashboard](docs/images/dashboard-overview.png)

OfflinePay simulates how a payment instruction could travel from a sender with no internet, through nearby phones, to a phone that does have connectivity (a *bridge*), and finally be settled **exactly once** by a backend. By default it runs entirely in one Spring Boot process with an in-memory database and a browser dashboard, so the whole flow can be demonstrated on a laptop. An optional `kafka` profile settles payments through Kafka and uses Redis. **It runs locally only; the live demo does not use Kafka or Redis.**

- **Repository:** [github.com/saurabhshreni-cmyk/OfflinePay](https://github.com/saurabhshreni-cmyk/OfflinePay)
- **Demo video:** [OfflinePay_Demo.mp4](https://github.com/saurabhshreni-cmyk/OfflinePay/releases/download/demo-video/OfflinePay_Demo.mp4) (3:22, 1280×720, captions, no audio; also on the [release page](https://github.com/saurabhshreni-cmyk/OfflinePay/releases/tag/demo-video)). Regenerate it with `scripts/record-demo.cjs` (see [docs/DEMO.md](docs/DEMO.md)).
- **Hosted application:** [https://offlinepay-a3pc.onrender.com](https://offlinepay-a3pc.onrender.com) on Render's free plan. Anyone can view it; simulation actions need the operator password. It sleeps when idle and resets to the seeded state on wake. Setup notes: [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md)

## Problem statement

If a sender is offline, the payment has to be carried by untrusted intermediaries and may arrive late, repeatedly, or through several bridges at the same moment. The backend must keep the instruction confidential, check that it really came from the sender, reject stale or forged copies, and never debit twice. The sender's available funds cannot be proven while offline, so a payment may later be `REJECTED`. OfflinePay demonstrates these mechanics in a safe simulation.

## Goals

- Show a complete offline-to-settled payment lifecycle end to end
- Demonstrate duplicate, replay, tamper, stale and insufficient-funds handling with tests, not just prose
- Keep the ML component honest: advisory only, clearly labelled, evidence limited to synthetic data
- Be runnable and verifiable by a stranger from a clean clone

## Key features

- Hybrid encryption (RSA-OAEP + AES-GCM) with mandatory Ed25519 sender signatures
- Freshness window, canonical-ciphertext replay protection, persisted packet-hash lookup, optimistic account locking
- Serialized settlement: concurrent payments from one account all settle exactly once; a settlement that fails to commit releases its duplicate claim so redelivery can retry
- Insufficient funds produce a `REJECTED` ledger row with unchanged balances
- Five virtual phones with gossip propagation, node connect/disconnect and per-node internet controls
- Dashboard with summary metrics, payment flow, account balances, bridge delivery history, newest-first ledger pages of 20 with server-side status/account filters, and a read-only transaction detail dialog
- Observed-topology panel (arrows = packet copies made in the latest gossip round) with a text equivalent
- Advisory fraud-risk preview from a small model trained on synthetic data
- Guided dashboard: a one-click "Run a demo payment" that walks the three steps, stage highlighting, on-screen result notifications, a clear read-only view for visitors, and light and dark themes (follows the system, with a toggle)
- Hosting: operator authentication for mutating calls, `/health`, optional rate limit and request-size cap, optional periodic sandbox reset, Dockerfile, Render and Railway config
- Optional, local only: queued settlement with Kafka, retries, a dead-letter topic, and Redis (see [Kafka and Redis](#kafka-and-redis-local-only))

## Architecture

```mermaid
flowchart TB
    UI["Dashboard<br/>dashboard.html + dashboard.js"] -->|REST| API["ApiController<br/>RiskPreviewController<br/>HealthController"]
    API --> DEMO["DemoService<br/>(simulated sender phone)"]
    DEMO --> MESH["MeshSimulatorService<br/>5 virtual devices"]
    MESH -->|bridge uploads| IN["PacketIntake"]
    IN -->|default profile| ING["BridgeIngestionService"]
    ING --> CRYPTO["Decrypt + Ed25519 verify<br/>+ freshness"]
    CRYPTO --> DUP["Persisted-hash check<br/>+ idempotency claim"]
    DUP --> SET["SettlementService<br/>(one transaction)"]
    SET --> DB[("H2 in-memory<br/>accounts + ledger")]
    API -.advisory only.-> RISK["RiskModelService<br/>ml/model.json"]
    subgraph LOCAL["kafka profile only: local, with Docker"]
        TOPIC[["Kafka topic<br/>offlinepay.packets"]] --> CONS["SettlementConsumer"]
        CONS -->|bad or still failing| DLT[["Dead-letter topic<br/>offlinepay.packets.dlt"]]
        REDIS[("Redis<br/>claims, outcomes, rate limit")]
    end
    IN -->|kafka profile| TOPIC
    CONS --> ING
    DUP -.->|claims in kafka profile| REDIS
```

The live demo runs only the part outside the box.

More detail: [docs/PROJECT_ARCHITECTURE.md](docs/PROJECT_ARCHITECTURE.md).

## Technology stack

Java 17 source level (tested on JDK 21), Spring Boot 3.3.5 (Web, Thymeleaf, Data JPA, Security, Validation), H2, Maven Wrapper 3.9.9, plain browser JavaScript and CSS (no framework, system fonts), Node.js for frontend tests and scripts (no npm dependencies), Python with scikit-learn for offline model training and tests only (Java performs inference from the exported JSON), JUnit 5, Docker for hosting, GitHub Actions for the checks.

Only in the local `kafka` profile: Apache Kafka 3.9.2 with Spring Kafka, and Redis 7.4 with Spring Data Redis, both started with Docker Compose. Their tests use Testcontainers 1.21.4.

## Payment workflow

```mermaid
sequenceDiagram
    participant S as Sender phone (simulated)
    participant M as Mesh (virtual phones)
    participant B as Bridge phone (has internet)
    participant X as Backend
    S->>S: build instruction, encrypt (RSA-OAEP + AES-GCM), sign (Ed25519)
    S->>M: inject packet
    M->>M: gossip rounds copy the packet to other phones
    B->>X: upload held packets (in parallel)
    X->>X: decrypt, verify signature, check freshness
    X->>X: claim packet hash (duplicates dropped)
    X->>X: one DB transaction: debit, credit, ledger row
    X-->>B: SETTLED / REJECTED / DUPLICATE_DROPPED / INVALID
```

This is the default profile. In the `kafka` profile the bridge first gets `QUEUED`, and the steps in the backend happen a moment later.

## Security mechanisms

| Mechanism | What it does |
| --- | --- |
| RSA-OAEP + AES-256-GCM | Relays see opaque ciphertext; any bit flip fails authentication |
| Ed25519 sender signature | Proves a packet came from the simulated sender's key; checked **before** the duplicate key is claimed, so a forged packet cannot block a real one |
| Freshness window | Packets older than 24 h or more than 5 min in the future are rejected |
| Replay / duplicate protection | SHA-256 over decoded ciphertext, a claim (in memory, or in Redis with the `kafka` profile), and a unique database index on the packet hash |
| Atomic settlement | Debit, credit and ledger row in one transaction; optimistic locking on accounts; settlements are serialized per process |
| Failure policy | If a settlement does not commit, its claim is released so a redelivery can succeed |
| Safe defaults | Binds to `127.0.0.1`, H2 console off, ledger responses omit the internal packet hash, error messages carry no stack traces |

**Limits:** the simulator does not authenticate the human using the dashboard, the demo PIN is not a real credential, and keys and data are ephemeral. See [docs/SECURITY.md](docs/SECURITY.md). Do not expose a copy you care about to the internet.

## Mesh and gossip simulation

Five in-process virtual phones (`phone-alice`, `phone-stranger1–3`, `phone-bridge`) form an all-to-all network. Each gossip round copies packets held by connected phones to the other connected phones and decrements TTL. Only the bridge has internet by default; nodes can be disconnected and internet toggled from the dashboard. The **topology panel shows observed gossip copies from the latest round, not complete payment routes or physical links.**

## Dashboard features

Summary metrics · three-step payment flow · account balances · mesh device controls · observed topology with text equivalent · ledger with server-wide filters, pagination and detail dialog · bridge delivery history · activity log · loading, empty and error states · keyboard-operable controls with visible focus · responsive from phone to desktop.

| Ledger and detail | Observed topology |
| --- | --- |
| ![Ledger](docs/images/ledger-and-detail.png) | ![Topology](docs/images/topology.png) |

Dark theme:

![OfflinePay dashboard, dark theme](docs/images/dashboard-dark.png)

Mobile layout: [docs/images/mobile.png](docs/images/mobile.png)

## ML component and its limitations

A logistic-regression model over three features (`amount`, `balance_ratio`, `recent_count`) is trained in Python on **synthetic** data and exported to `ml/model.json`. **Preview advisory AI risk** shows a score and category; it never sends a payment and has no path into settlement. On the held-out **synthetic** set recall is **28.6%** (64 of 224 positives), so a low score is not a safety guarantee. There is only synthetic-data evidence; nothing here demonstrates real-world fraud-detection effectiveness. See [ml/README.md](ml/README.md).

## Installation requirements

- JDK 17 or newer (tested with 21)
- Node.js, any recent LTS (frontend tests and scripts; tested with 24)
- Python only for the ML experiment (tested with 3.12.7; pinned in `ml/requirements.txt`; newer interpreters such as 3.14 may lack wheels for the pinned versions — not tested)
- Maven is provided by the wrapper (first run downloads Maven and dependencies)
- Docker only for the `kafka` profile and its tests (tested with Docker Engine 29.8.2)

## Setup

```powershell
git clone https://github.com/saurabhshreni-cmyk/OfflinePay.git
cd OfflinePay
# optional, ML tests only
python -m venv .venv-ml
.\.venv-ml\Scripts\python.exe -m pip install -r ml/requirements.txt
```

On macOS/Linux use `sh ./mvnw` and `.venv-ml/bin/python`. GitHub Actions runs `sh ./mvnw` on Linux; macOS has not been tested.

## Running the simulator

Run from the repository root so `ml/model.json` is found:

```powershell
.\mvnw.cmd spring-boot:run
# open http://127.0.0.1:8080
```

Packaged run (build first; Windows locks a running JAR):

```powershell
.\mvnw.cmd -B -ntp package
java -jar target/upi-offline-mesh-0.0.1-SNAPSHOT.jar
```

A rehearsed 4-minute walkthrough and a seed script that creates a second ledger page are in [docs/DEMO.md](docs/DEMO.md). Hosting notes: [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md).

## Kafka and Redis (local only)

This part is optional. It runs on your own computer with Docker. **The live demo does not use Kafka or Redis.** A project this small does not need them; they are here to learn how queued payments behave when something fails.

**What Kafka does:** an uploaded packet is stored in a Kafka topic, and a consumer settles it a moment later.

- The upload gets `202 QUEUED` only after Kafka confirms it stored the packet. Without Kafka it gets `503`, and the phone still has the packet.
- The same packet can arrive many times but settles once.
- If settlement fails, it is tried again for about 47 seconds. Then the message moves to a dead-letter topic. Bad packets go there at once.

**What Redis does:** it holds a 30-second claim so two workers do not settle the same packet at once, the last outcome of each packet, and the rate-limit counter. The unique index in the database stays the final guard. If Redis stops, payments still settle.

**How to run it:** build the JAR first, then start both servers and the app.

```powershell
.\mvnw.cmd -B -ntp package
docker compose -f docker-compose.kafka.yml up -d
java -jar target/upi-offline-mesh-0.0.1-SNAPSHOT.jar --spring.profiles.active=kafka
```

Stop the servers afterwards:

```powershell
docker compose -f docker-compose.kafka.yml stop
```

How it works, its limits, and how to read the dead-letter topic: [docs/KAFKA_REDIS_DESIGN.md](docs/KAFKA_REDIS_DESIGN.md).

## Running tests

```powershell
.\mvnw.cmd -B -ntp test
node --test tests/dashboard.test.cjs
.\.venv-ml\Scripts\python.exe -m unittest discover -s ml -p 'test_*.py' -v
# against a running local app:
node tests/runtime-smoke.cjs http://127.0.0.1:8080
```

Last run, on Linux in GitHub Actions for commit `ec6b7c4` (23 December 2026). The same counts passed on Windows before the merge.

| Suite | Passed | Failed | Skipped |
| --- | --- | --- | --- |
| Backend (Java) | 100 | 0 | 0 |
| Dashboard (Node.js) | 30 | 0 | 0 |
| ML (Python) | 10 | 0 | 0 |

The Kafka and Redis tests are part of the backend tests. They start real servers in Docker (about 79 MB of images on the first run) and remove them afterwards. Without Docker, most of them are skipped, so check the skipped count. To run only these tests:

```powershell
.\mvnw.cmd -B -ntp "-Dtest=Kafka*Test,Redis*Test,DefaultProfile*Test" test
```

What is and is not covered: [docs/PHASE7_RELIABILITY_MATRIX.md](docs/PHASE7_RELIABILITY_MATRIX.md) (written before Kafka and Redis) and the test list in [docs/KAFKA_REDIS_DESIGN.md](docs/KAFKA_REDIS_DESIGN.md). Browser checks: [docs/UI_VALIDATION.md](docs/UI_VALIDATION.md).

## Original project and attribution

OfflinePay builds upon the educational demo [perryvegehan/UPI_Without_Internet](https://github.com/perryvegehan/UPI_Without_Internet) (Git author Pratyush Narain). The original already had a 24-hour freshness check, a duplicate check and a unique packet hash. OfflinePay substantially extends it — signed packets, stronger replay protection, failure handling, a redesigned dashboard, the ML preview, tests and tooling. The original README is preserved in [docs/ORIGINAL_README.md](docs/ORIGINAL_README.md); the split between inherited and new work is in [docs/ATTRIBUTION.md](docs/ATTRIBUTION.md).

## License

The material authored for OfflinePay is licensed under the **MIT License**, copyright © 2026 Saurabh Dwadash Shreni. **The 22 source files inherited from the original project are not relicensed**; the original has no formal license and says only "Demo code, no license. Use it however you want for learning." So this repository is **not** wholly MIT. The exact scope is in [LICENSE](LICENSE).

## Hosted demonstration (operator-protected)

Live at **https://offlinepay-a3pc.onrender.com** (Render free plan). Render builds the Docker image from this repository. It runs the default profile, without Kafka or Redis. After the Kafka and Redis code was merged, one demo payment of ₹500 settled there (23 December 2026).

OfflinePay is an **educational simulator**. It does not process real payments and never connects to UPI, banks or any financial system; every account, key and rupee is simulated.

A hosted copy is designed as a **protected single-operator demo**:

- Anyone with the link can **view** the dashboard and the read-only data. Only the **operator** (who knows `OPERATOR_PASSWORD`) can send payments, relay, flush bridges, change nodes or reset the mesh. The application refuses to start on a public address without that password.
- Everyone who is authorised shares **one** simulator instance. There is **no per-visitor isolation**.
- Data lives in in-memory H2 and **resets whenever the application restarts**; there is no persistent financial record.
- The ML risk model is trained on **synthetic data**; its output is **advisory only** and never decides a payment.
- Topology links show **observed gossip copies**, not complete packet routes.

Setup, variables and the Render (free) and Railway steps: [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md); security model: [docs/SECURITY.md](docs/SECURITY.md). Running locally on `127.0.0.1` needs no password.

## Known limitations

- Simulation only: no real UPI, bank, human authentication or Bluetooth; the mesh is in-process and all-to-all
- Keys, accounts, ledger and replay protection are in memory and reset on restart
- Locally (loopback, no password) the dashboard controls are open; hosted mode requires one shared operator password. The demo PIN is not a real credential
- ML evidence is synthetic only (28.6% held-out recall); output is advisory
- No complete packet routes; the topology shows observed gossip copies only
- Windows Narrator announcements remain **unverified** (no screen-reader session was observed)
- Run only one copy of the application, also with Kafka and Redis: each copy has its own ledger, keys and settlement lock
- Kafka and Redis run locally only, with one Kafka broker. Dead letters are not replayed automatically. After an application restart, packets still waiting in Kafka cannot be decrypted and go to the dead-letter topic
- While a failing payment is retried, other packets in the same Kafka partition wait for up to about 47 seconds
- No load tests, and no measured test coverage
- The hosted copy is one shared sandbox with no per-visitor isolation and a single shared operator password; on the free plan it sleeps when idle and every wake resets the simulator

## Future scope

Per-visitor sandbox sessions; persisted keys and ledger with an explicit recovery policy; real gossip protocol over a transport abstraction; richer, validated fraud features and real evaluation data; observable screen-reader testing; replaying dead letters.
