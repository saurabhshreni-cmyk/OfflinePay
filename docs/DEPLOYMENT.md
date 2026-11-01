# Hosted deployment readiness (educational sandbox)

OfflinePay is an educational simulator. A hosted copy is a **shared public sandbox of fake money**, not a service. This page
describes what the code supports and what it does not. Nothing here has been deployed or tested on a hosting platform.

## Runtime

| Item | Value |
| --- | --- |
| Java | 17 source level; built and tested on JDK 21 (the container image uses Temurin 21) |
| Build | `./mvnw -B -ntp -DskipTests package` produces `target/upi-offline-mesh-0.0.1-SNAPSHOT.jar` |
| Start | `java -jar target/upi-offline-mesh-0.0.1-SNAPSHOT.jar` from a directory that contains `ml/model.json` |
| Health check | `GET /health` → `200 {"status":"UP","database":"UP","riskModel":"available"}`; `503` if the database is unreachable. A missing model reports `riskModel: unavailable` but does not fail readiness. |
| Model file | Read from `ml/model.json` relative to the working directory, or set `--offlinepay.risk.model=file:/abs/path/model.json`. The Docker image copies it to `/app/ml/model.json`. |

## Environment variables

| Variable | Default | Hosted recommendation |
| --- | --- | --- |
| `PORT` | `8080` | Set by the platform |
| `SERVER_ADDRESS` | `127.0.0.1` (local-only) | `0.0.0.0` (the Dockerfile sets this) |
| `RATE_LIMIT_PER_MINUTE` | `0` (off) | `60` — max POST/PUT API calls per client address per minute; reads are not limited |
| `HOSTED_RESET_MINUTES` | `0` (off) | `30` — restore seeded accounts, ledger, replay cache, journal and mesh on that interval |
| `FORWARD_HEADERS_STRATEGY` | `none` | `native` only if you confirm the platform's proxy is trusted; otherwise all visitors look like one client address and share one rate-limit bucket |

The application needs no secrets. Do not add any. The H2 console is disabled and there is no CORS configuration.

## Database and state

- H2 **in memory** (`jdbc:h2:mem:upimesh`, `create-drop`). All state — accounts, ledger, sender keys, server key, replay cache, mesh —
  is lost on every restart or redeploy, and the seeded demo state returns. This is intentional for a sandbox.
- A file-backed H2 or external database was **not** added: persisted balances would also need persisted keys and replay state to
  stay consistent, and nothing about an educational sandbox needs that. Revisit only if you want visitors' data to outlive restarts.
- Run **one replica only** (`numReplicas: 1`). Settlement serialization, the replay cache and the mesh are process-local.

## Public-safety review

| Topic | Status |
| --- | --- |
| Unauthenticated mutation endpoints (`/api/demo/send`, `/api/mesh/*`, `/api/bridge/ingest`) | **Present.** Anyone who can reach the site can operate it. Acceptable only because the data is fake. |
| Visitor isolation | **Not implemented.** All visitors share one ledger, mesh and node settings; one visitor's actions appear to others and can disrupt a demo in progress. |
| Mitigations implemented | Optional per-address rate limit (429), 64 KB request-body cap on `/api` (413), periodic automatic reset, graceful shutdown, safe error messages without stack traces, ledger responses without internal packet hashes. |
| Reset | There is **no public reset endpoint**. The `/api/mesh/reset` endpoint clears only queued packets (ledger and balances are kept). A full reset happens only on the timer or restart. |
| Rate-limit caveat | In-memory fixed window, per client address; chunked requests without a declared length are not size-checked by the filter. It is not a WAF. |
| Debug surfaces | H2 console off; no actuator; `/health` exposes only coarse status. |
| Real money / real data | None. The demo PIN is not a credential. Do not invite visitors to enter personal information. |

**Recommendation:** a public link is reasonable for a portfolio demo **if** you accept shared, resettable state and show the
disclaimer (the page already does). If you need each visitor to have a private sandbox, that requires per-session state and is
future work.

## Railway assessment

A Spring Boot JAR with no external services fits Railway's model: one container, one `PORT`, one health-check path.

Prepared (not deployed): `Dockerfile`, `.dockerignore`, `railway.json` (Dockerfile builder, health check `/health`, one replica).

Verified locally with Docker Desktop (2026-11-01): `docker build` succeeds, the container runs as a non-root user, `GET /health` returns
`UP` with the risk model available, and the API and advisory preview respond. The first build attempt failed because a Windows
(CRLF) copy of `mvnw` is not runnable under Linux `sh`; the Dockerfile now strips carriage returns before using it. This was **not** run on Railway.

Suggested steps for the owner:

1. Create a Railway project from the GitHub repository; Railway will use `railway.json`.
2. Confirm variables: `RATE_LIMIT_PER_MINUTE=60`, `HOSTED_RESET_MINUTES=30` (the image already defaults to these).
3. Generate a public domain, open it, and check `/health`.
4. Click through: preview risk, inject, gossip, upload, ledger filter.

Unverified assumptions (check on first deploy): the `railway.json` keys against Railway's current schema; whether the platform
proxy's address ranges are trusted by `FORWARD_HEADERS_STRATEGY=native`; memory limits (the image caps heap at 70% of container
RAM); sleep/cold-start behavior and pricing for your plan.

## Troubleshooting

| Symptom | Likely cause |
| --- | --- |
| Deploy never becomes healthy | `SERVER_ADDRESS` is not `0.0.0.0` or the app ignored `PORT`; check logs for `Tomcat started on port`. |
| `riskModel: unavailable` | `ml/model.json` missing from the working directory; the preview will say unavailable and payments still work. |
| Everyone gets HTTP 429 quickly | Proxy not trusted, so all visitors share one address. Raise `RATE_LIMIT_PER_MINUTE` or set `FORWARD_HEADERS_STRATEGY` after verifying the proxy. |
| Balances reset unexpectedly | Restart, redeploy, or `HOSTED_RESET_MINUTES` firing. Set it to `0` to disable the timer. |
| `mvnw: not found` / `^M` errors in the Docker build | A Windows line-ending copy of `mvnw`; the repository's `.gitattributes` forces LF. |
