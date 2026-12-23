# Original Project and Attribution

## Original project

OfflinePay builds upon the educational simulator **UPI Offline Mesh — Demo**, published at
<https://github.com/perryvegehan/UPI_Without_Internet> (GitHub account `perryvegehan`).
The original repository's single commit, `7fb81c0` ("UPI localised decentralised", 2026-04-25), is authored in Git as
**Pratyush Narain**. This document states only what the commit metadata shows.

The original README is preserved verbatim in [ORIGINAL_README.md](ORIGINAL_README.md).

## The original author's permission statement

The original README's "License" section says:

> Demo code, no license. Use it however you want for learning.

The original project has no LICENSE file. That sentence is a plain-language permission note aimed at learning use. It is
**not** a formal open-source license, and it does not by itself clearly authorize sublicensing the original code under
another license. OfflinePay therefore does **not** relicense the inherited files (see below).

## How this repository is licensed

See the root [LICENSE](../LICENSE):

- **MIT License** (copyright 2026 Saurabh Dwadash Shreni) covers the material authored for OfflinePay — every file that
  is not listed in Part 2 of the LICENSE file.
- **Not covered by MIT:** the 22 source/config files inherited from the original project and later modified (listed in
  the LICENSE file), `docs/ORIGINAL_README.md`, and third-party files (Maven Wrapper scripts).

GitHub may display this repository's license as "Other" rather than "MIT" because the license text is deliberately scoped.

## What is inherited and what is new

**Inherited from the original project, then modified:** the Spring Boot application skeleton and build configuration, the
domain model and repositories, the hybrid RSA-OAEP/AES-GCM crypto service, the idempotency service, the basic mesh
simulator and virtual-device concept, the settlement service structure, the original dashboard template, and the original
`IdempotencyConcurrencyTest`. The original replay protection is inherited too: the 24-hour freshness check (with its limit
for packets dated in the future), the in-memory duplicate check, and the unique packet hash in the database. The extent of change per inherited file is visible in this repository's Git history.

**Added or substantially reworked for OfflinePay:**

- Sender Ed25519 signatures
- Stronger replay protection on top of the inherited checks: the signature and freshness are checked before a packet is
  remembered, so a forged copy cannot block the real one; the hash covers the decoded bytes, so a re-encoded copy counts
  as the same packet; and the ledger is asked for the packet hash before settling
- Correct `REJECTED` handling for insufficient funds; input validation and safe error responses
- Serialized settlement, release of the duplicate claim when a settlement fails to commit, concurrency tests
- Independent node connectivity/internet controls, delivery history and summary metrics
- Redesigned dashboard: server-side ledger pagination and filtering, read-only transaction detail dialog,
  observed-topology panel
- Synthetic-data risk model (`ml/`) with Java inference and an advisory preview endpoint
- Health endpoint, operator sign-in, request guards and optional sandbox reset for hosting; Docker, Render and Railway
  configuration; GitHub Actions checks
- Fix for database errors that were wrongly reported as duplicates, which could lose a payment
- Optional local `kafka` profile: Kafka producer and consumer, retries, dead-letter topic, Redis claims, outcomes and
  rate-limit counter, packet status endpoint, Docker Compose file and a dead-letter reader script
- Tests of that profile against real Kafka and Redis servers
- Additional backend, frontend, ML and integration tests; demo-preparation, smoke-test and recording scripts
- Documentation and validation records in `docs/`

This split is a good-faith summary based on the repository history, not a line-by-line audit.

## Third-party components

Permission for the original repository does not automatically cover third-party components.

| Component | Use | License (as understood) | Notes |
| --- | --- | --- | --- |
| Spring Boot 3.3.5 starters (web, Thymeleaf, data-jpa, security, validation, test) and Jackson | Java runtime dependencies, resolved by Maven | Apache-2.0 | Not copied into this repository; downloaded by Maven. Transitive notices not individually audited. |
| H2 Database 2.2.x | In-memory database (runtime) | MPL-2.0 or EPL-1.0 | Not copied into this repository. Included inside a built executable JAR. |
| Spring Kafka, Apache Kafka client, Spring Data Redis, Lettuce, Netty | Java runtime dependencies, used only with the `kafka` profile, resolved by Maven | Apache-2.0 (per package metadata) | Included inside a built executable JAR, also when the profile is off. Transitive notices not individually audited. |
| Testcontainers 1.21.4 | Backend tests only | MIT | Not included in the JAR. |
| Docker images `apache/kafka-native`, `redis:7.4-alpine`, `testcontainers/ryuk` | Local runs and tests only | Kafka: Apache-2.0; Redis 7.4: RSALv2 or SSPLv1 (not an open-source license); Ryuk: MIT | Downloaded by the user from Docker Hub. Not distributed here. |
| Apache Maven Wrapper scripts (`mvnw`, `mvnw.cmd`, wrapper properties) | Build bootstrap | Apache-2.0 | Included in this repository unmodified in purpose; not covered by MIT. |
| NumPy 2.1.3, SciPy 1.14.1, scikit-learn 1.5.2, joblib 1.4.2, threadpoolctl 3.5.0 | Offline model training and tests only (`ml/requirements.txt`) | BSD-3-Clause family (per package metadata) | Not copied into this repository; installed by pip. |
| `ml/model.json`, `ml/evaluation.json` | Model parameters and metrics | Generated by this project from **synthetic** data | No external dataset is used. |
| Fonts, images, external CSS/JS | None | n/a | The dashboard uses system fonts and has no external asset URLs. |
| Playwright / Chromium-based browsers / FFmpeg | Local browser checks and demo recording, kept out of the repository | Apache-2.0 (Playwright); FFmpeg builds vary | Development tools only; not distributed here. |

A full transitive dependency license inventory has not been produced. Anyone distributing a built JAR should generate one.
