# Hosted deployment (protected single-operator educational demo)

OfflinePay is an educational simulator. A hosted copy is a **shared sandbox of fake money, operated by one trusted operator**.
It never connects to UPI, banks or any financial system. The Docker image, local container run and the authentication model
below were tested on a development machine; **nothing has been deployed to or tested on Railway**.

## Access model

| Who | What they can do |
| --- | --- |
| Anyone with the URL | View the dashboard, the read-only API (`GET /api/accounts`, `/api/transactions`, `/api/transactions/page`, `/api/transactions/{id}`, `/api/mesh/state`, `/api/dashboard`, `/api/server-key`, `/api/auth/status`), the advisory risk preview (`POST /api/risk/preview`, computes a score, changes nothing) and `GET /health` |
| Operator (knows `OPERATOR_PASSWORD`) | Everything else: send a simulated payment, gossip, flush bridges, node controls, mesh reset, bridge ingest |

- All authorised operators share **one** simulator: one ledger, one mesh, one set of node settings. There is **no per-visitor isolation**,
  and visitors who only watch will see the operator's actions.
- Local runs bound to `127.0.0.1` with no password keep the open development experience (no sign-in).
- The dashboard shows a "Read-only view" / "Operator sign-in" control only when authentication is on.

## Runtime

| Item | Value |
| --- | --- |
| Java | 17 source level; built and tested on JDK 21 (the image uses Temurin 21) |
| Build | `./mvnw -B -ntp -DskipTests package` produces `target/upi-offline-mesh-0.0.1-SNAPSHOT.jar` |
| Start | `java -jar target/upi-offline-mesh-0.0.1-SNAPSHOT.jar` from a directory that contains `ml/model.json` (the image does this) |
| Health check | `GET /health` → `200 {"status":"UP","database":"UP","riskModel":"available"}`; `503` if the database is unreachable. A missing model reports `riskModel: unavailable` but does not fail readiness. It is always public and never rate-limited or locked out. |
| Container user | Non-root (uid 10001) |

## Environment variables

These are exactly the variables the code reads.

| Variable | Required? | Default (code / image) | Purpose |
| --- | --- | --- | --- |
| `OPERATOR_PASSWORD` | **Mandatory whenever `SERVER_ADDRESS` is not loopback (always true in the image)** | none | Operator credential, at least 16 characters. The application **refuses to start** if it is missing or shorter. Set it only in the host's variable settings; it is never baked into the image. |
| `PORT` | Provided by the platform | `8080` | Listening port |
| `SERVER_ADDRESS` | Set to `0.0.0.0` (the image already does) | `127.0.0.1` | Bind address. Any non-loopback value forces operator authentication on. |
| `RATE_LIMIT_PER_MINUTE` | Optional | code `0` (off); image `60` | Max POST/PUT/PATCH/DELETE calls to `/api` per client address per minute (429 after). Reads and `/health` are never limited. |
| `HOSTED_RESET_MINUTES` | Optional | `0` (off) in both code and image | Restore seeded accounts, ledger, replay cache, journal and mesh every N minutes. **Off by default so demo state is never destroyed by surprise.** Set only if you want an unattended sandbox to self-clean. |
| `FORWARD_HEADERS_STRATEGY` | Recommended `native` on Railway | `none` | Lets the app see the real client address behind the platform proxy. See "Client address caveat". |

`.env.example` lists these names with empty values. Never commit a real `.env` file (it is git-ignored).

Generate a strong credential locally and paste it into the host's variable form (do not put it in chat, issues or the repository):

```powershell
[Convert]::ToBase64String((1..32 | ForEach-Object { Get-Random -Maximum 256 }) -as [byte[]])
```

## How operator authentication works

- Spring Security HTTP Basic with a single in-memory user `operator`; the password is hashed with BCrypt at startup, compared in constant-time library code and never logged.
- Stateless: no cookies, no server session. The dashboard sends the credential only in an `Authorization` header from in-memory JavaScript state; it is not stored in `localStorage`, cookies or URLs, and is gone on reload or "Sign out". Because the browser never attaches it automatically, CSRF does not apply. No CORS is configured, so other websites cannot call the API from a browser.
- The 401 response has no `WWW-Authenticate` header, so browsers never show a native password prompt or cache the credential.
- Failed attempts are throttled: 5 failures from one client address lock that address out for 15 minutes (429 with `Retry-After`), even for the correct password. A successful sign-in clears the counter.
- If a TLS-terminating proxy reports `X-Forwarded-Proto: http`, requests that carry credentials are refused (403 `https_required`). Use the HTTPS domain only.
- Unauthorised requests are rejected before they reach any controller, so they cannot change balances, the ledger, the mesh or node state (covered by tests).

## Database and state

- H2 **in memory** (`jdbc:h2:mem:upimesh`, `create-drop`). Accounts, ledger, sender keys, the server key, the replay cache and the mesh are lost on every restart or redeploy and the seeded demo state returns. There is no persistent financial record and no external database is needed.
- Run **one replica only**. Settlement serialization, the replay cache, the login throttle and the mesh are process-local.
- Restart behaviour: the container restarts on failure (up to 3 times per `railway.json`); each restart resets the simulator and signs the operator out (credentials are never retained).

## Railway setup (prepared, not deployed)

`railway.json` (already in the repository):

```json
{
  "build": { "builder": "DOCKERFILE", "dockerfilePath": "Dockerfile" },
  "deploy": { "healthcheckPath": "/health", "healthcheckTimeout": 120,
              "restartPolicyType": "ON_FAILURE", "restartPolicyMaxRetries": 3, "numReplicas": 1 }
}
```

Steps for the owner:

1. In Railway: **New Project → Deploy from GitHub repo →** `saurabhshreni-cmyk/OfflinePay` (branch `main`). Railway detects the `Dockerfile` and `railway.json`; no custom build or start command is needed (the image's `ENTRYPOINT` is `java -jar app.jar`).
2. Open the service → **Variables** and add `OPERATOR_PASSWORD` (generated value, 16+ characters) and `FORWARD_HEADERS_STRATEGY=native`. Leave `PORT` to Railway. Optionally add `HOSTED_RESET_MINUTES`. `SERVER_ADDRESS`, `RATE_LIMIT_PER_MINUTE` already have image defaults.
3. Confirm **Settings → Deploy**: health-check path `/health`, replicas 1.
4. **Settings → Networking → Generate Domain** (HTTPS). Open it: you should see the dashboard with "Read-only view".
5. Click an action (for example "Inject into mesh"), sign in with the operator password, and run a payment through relay → bridge upload.
6. Check `https://<domain>/health` returns `UP`.
7. Share the URL freely for viewing; give the password only to people you trust. Rotate it by changing the variable and redeploying.

Unverified assumptions (check on the first deploy): the `railway.json` keys against Railway's current schema; whether `FORWARD_HEADERS_STRATEGY=native` trusts Railway's proxy address ranges; memory limits (the image caps heap at 70% of container RAM); sleep/cold-start behaviour and pricing for your plan. Railway-specific behaviour described here comes from documentation, not from a test.

## Client address caveat

The rate limit and the sign-in lockout are keyed by the client address the application sees. If the platform proxy is not trusted by `FORWARD_HEADERS_STRATEGY=native`, every visitor appears as the proxy's address and shares one bucket: a handful of wrong passwords from anyone could then lock **everyone, including you,** out of operator actions for 15 minutes (reads and `/health` keep working), and 60 mutating calls per minute is shared. If that happens, wait 15 minutes or restart the service, and consider raising `RATE_LIMIT_PER_MINUTE`.

## Remaining risks (honest list)

- A single shared password; anyone who learns it can operate the simulator. No per-user accounts, MFA or audit trail.
- The Basic credential sits in the dashboard script's memory while signed in; a cross-site-scripting bug would expose it. The dashboard builds DOM with `textContent`, and a restrictive `Content-Security-Policy` for frames is set, but this was not penetration-tested.
- Lockout and rate limits are in memory and per process; they are not a WAF or DDoS defence.
- Read endpoints are public by design and reveal the (fake) balances and ledger.
- The advisory ML score is synthetic-data evidence only and never settles or blocks a payment.
- Not a production payment system; see [SECURITY.md](SECURITY.md).

## Verified locally (2026-11-01)

Docker Desktop: `docker build` succeeds; without `OPERATOR_PASSWORD` the container exits with code 1 and a refusal message; with a throwaway password it runs as uid 10001, `/health` returns `UP` with the model available, anonymous `POST /api/mesh/gossip` returns 401 and the operator call returns 200; the password does not appear in the logs, the image history or the image environment. The same checks passed against the packaged JAR. None of this was run on Railway.

## Troubleshooting

| Symptom | Likely cause |
| --- | --- |
| Container exits immediately; log says `OPERATOR_PASSWORD must be set…` or `…at least 16 characters` | The variable is missing or too short. Set it in Railway Variables and redeploy. |
| Deploy never becomes healthy | App ignored `PORT` or bind is wrong; look for `Tomcat started on port` in the logs. |
| Dashboard actions open the sign-in dialog repeatedly | Wrong password, or the credential expired after a restart. |
| Sign-in says too many attempts (429) | Lockout is active; wait for `Retry-After` or restart. Check the proxy-trust caveat above. |
| Sign-in says HTTPS required (403) | You used the plain-HTTP URL; use the HTTPS Railway domain. |
| `riskModel: unavailable` | `ml/model.json` missing from the working directory; the preview says unavailable and payments still work. |
| Balances reset unexpectedly | Restart or redeploy, or `HOSTED_RESET_MINUTES` firing. Set it to `0` or remove it. |
| `mvnw: not found` / `^M` errors in the Docker build | A Windows line-ending copy of `mvnw`; `.gitattributes` forces LF and the Dockerfile strips `\r`. |
