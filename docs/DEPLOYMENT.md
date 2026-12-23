# Hosted deployment (protected single-operator educational demo)

OfflinePay is an educational simulator. A hosted copy is a **shared sandbox of fake money, operated by one trusted operator**.
It never connects to UPI, banks or any financial system. The Docker image, local container run and the authentication model
below were tested on a development machine. **The simulator is deployed on Render's free plan at https://offlinepay-a3pc.onrender.com** (see "Render setup"). Nothing has been deployed to or tested on Railway.

Two hosts are prepared: **Render** (free, sleeps when idle) and **Railway** (paid usage, stays awake).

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
| `CLIENT_IP_HEADER` | **Strongly recommended on Railway: `X-Real-IP`** | empty (use the TCP peer address) | Name of the one header your edge proxy sets and overwrites with the real client address. Used for the rate limit and the sign-in lockout. Enable only when the app is reachable solely through that proxy. |
| `OPERATOR_REQUIRE_HTTPS` | **Recommended on Railway: `true`** | `false` | When `true`, a request carrying credentials must have `X-Forwarded-Proto: https`, otherwise 403. Railway always sends `https`. |
| `FORWARD_HEADERS_STRATEGY` | Leave unset on Railway | `none` | Spring's own forwarded-header handling. Not recommended on Railway: its proxy address range is undocumented and unstable, so Tomcat's trusted-proxy check cannot be configured reliably. The application does not need it. |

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
- Keep Railway's optional "App Sleeping" setting off: a sleeping service restarts cold, which resets the simulator exactly like a restart.
- Restart behaviour: the container restarts on failure (up to 3 times per `railway.json`); each restart resets the simulator and signs the operator out (credentials are never retained).

## Render setup (free plan; deployed)

The repository includes `render.yaml`, a Render Blueprint for one free Docker web service. It was applied on 2026-11-16 and the service is live at https://offlinepay-a3pc.onrender.com.

Observed on the live service (2026-11-16): the Blueprint sync created the web service from `render.yaml`; the image built and started on the free instance; `GET /health` returns `UP` with the database up and the risk model available; `/api/auth/status` reports that operator authentication is required; an anonymous `POST /api/mesh/gossip` returns 401; plain HTTP is redirected to HTTPS (301); the security headers are present; and the owner signed in as operator and ran a demo payment that settled. A lockout check from one network on the same day: five requests with a deliberately wrong operator password each returned 401, the sixth and later ones returned 429 with `Retry-After: 900`, anonymous reads kept working during the lock, and requests carrying a forged `CF-Connecting-IP` header were refused by Cloudflare itself (403, error code 1000) before reaching the application. The service log line for that lock named the tester's own public address, not a Render or Cloudflare proxy address, so the application receives each visitor's address through `CF-Connecting-IP` and locks are per visitor address. A sign-in from a second network during a lock was not tried (step 6 below). Pushes after the first deploy did not start a deploy by themselves even though auto-deploy shows "On Commit"; the dark-theme build went live after **Manual Deploy → Deploy latest commit**, and the cause was not found. Not yet checked: wake-up time after sleeping and behaviour under memory pressure.

Deploy of 2026-12-23 (merge commit `ec6b7c4`, which added the optional Kafka and Redis code): the owner started it by hand in Render, and Render built the Docker image. Afterwards `GET /health` returned `UP`, the served `dashboard.js` was the new version, an anonymous `POST /api/mesh/gossip` returned 401, and one demo payment of ₹500 from alice to bob showed `SETTLED` in the public ledger. Start time and memory use on Render were not measured.

**Kafka and Redis are not deployed.** The live service runs the default profile, which does not connect to them. Do not start it with the `kafka` profile: without a Kafka server the application refuses to start. That profile is for local use only (see [KAFKA_REDIS_DESIGN.md](KAFKA_REDIS_DESIGN.md)).

What the free plan means for this simulator (from Render's documentation):

- A free web service **stops after 15 minutes without traffic** and takes about a minute (sometimes longer) to wake on the next request. Waking is a fresh start, so **the ledger, balances and mesh reset** and the operator is signed out.
- The free instance is small (0.1 CPU, 512 MB). The first start of a Spring Boot application on it may be slow; this was not measured.

What `render.yaml` sets:

| Setting | Value |
| --- | --- |
| Service | `type: web`, `runtime: docker`, `plan: free`, `dockerfilePath: ./Dockerfile` |
| Health check | `healthCheckPath: /health` |
| Deploys | `autoDeployTrigger: commit` (redeploys on each push to the linked branch) |
| `OPERATOR_PASSWORD` | `generateValue: true`: Render creates a random 256-bit value on first deploy, so no secret is ever in the repository |
| `CLIENT_IP_HEADER` | `CF-Connecting-IP`. Render traffic passes through Cloudflare, which overwrites this header with the visitor's address; a Render article recommends it over the forgeable left side of `X-Forwarded-For`. |

`PORT` is supplied by Render and the image already binds `0.0.0.0`. `OPERATOR_REQUIRE_HTTPS` is deliberately **not** set: no Render documentation was found confirming that `X-Forwarded-Proto: https` reaches the service, and setting it wrongly would block sign-in. Credentials marked `X-Forwarded-Proto: http` are refused regardless.

Steps for the owner:

1. Sign in at render.com with GitHub (no card is needed for the free plan at the time of writing; check Render's current terms).
2. **New → Blueprint**, pick `saurabhshreni-cmyk/OfflinePay`, branch `main`, and apply. Render reads `render.yaml`.
3. Wait for the first build and deploy to finish, then open `https://<name>.onrender.com/health` and confirm `UP`.
4. Open the service → **Environment**, reveal `OPERATOR_PASSWORD` and copy it. Do not paste it anywhere public.
5. Open the site: it shows "Read-only view". Click **Operator sign-in**, paste the password, then **Run a demo payment**.
6. Optional check after it works: sign in with a wrong password five times, then confirm from another network (for example a phone on mobile data) that sign-in still works. If the other network is locked too, the header carries a shared address; remove `CLIENT_IP_HEADER` and see "Recovery if operator access is locked".
7. Optional: once sign-in works over HTTPS, add `OPERATOR_REQUIRE_HTTPS=true`. If sign-in then fails with "HTTPS required", remove it again.

If a push does not appear under the service's **Events** within a few minutes, use **Manual Deploy → Deploy latest commit**. Still unverified: wake-up time.

Sources: [Render Blueprint specification](https://render.com/docs/blueprint-spec), [Render FAQ](https://render.com/docs/faq) (free instance spin-down), and Render's [PocketBase hosting article](https://render.com/articles/host-pocketbase-on-render) (client address header).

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
2. Open the service → **Variables** and add `OPERATOR_PASSWORD` (generated value, 16+ characters), `CLIENT_IP_HEADER=X-Real-IP` and `OPERATOR_REQUIRE_HTTPS=true`. Leave `PORT` to Railway and leave `FORWARD_HEADERS_STRATEGY` unset. Optionally add `HOSTED_RESET_MINUTES`. `SERVER_ADDRESS` and `RATE_LIMIT_PER_MINUTE` already have image defaults.
3. Confirm **Settings → Deploy**: health-check path `/health`, replicas 1.
4. **Settings → Networking → Generate Domain** (HTTPS). Open it: you should see the dashboard with "Read-only view".
5. Click an action (for example "Inject into mesh"), sign in with the operator password, and run a payment through relay → bridge upload.
6. Check `https://<domain>/health` returns `UP`.
6b. Check the startup log for `Client address source ... trusted header X-Real-IP; credentials require an HTTPS-forwarded request: true`.
7. Share the URL freely for viewing; give the password only to people you trust. Rotate it by changing the variable and redeploying.

Unverified assumptions (check on the first deploy): that Railway's edge really sends a distinct `X-Real-IP` per visitor to your service (see below), memory limits (the image caps heap at 70% of container RAM), and sleep/cold-start behaviour and pricing for your plan.

## Railway facts, forwarded headers and HTTPS

Checked against Railway's documentation on 2026-11-01 (links at the end). What is documented and what is not:

| Topic | Source says | What OfflinePay does |
| --- | --- | --- |
| Config keys | `railway.json` supports `$schema`, `build.builder` (`RAILPACK` or `DOCKERFILE`), `build.dockerfilePath`, `deploy.healthcheckPath`, `deploy.healthcheckTimeout`, `deploy.restartPolicyType` (`ON_FAILURE`, `ALWAYS`, `NEVER`), `deploy.restartPolicyMaxRetries` and `deploy.numReplicas` (integer 1-200; checked in Railway's published JSON schema, since the docs page only shows it under `multiRegionConfig`) | The file uses only valid keys with valid values. Railway also builds with a Dockerfile whenever one exists. |
| Health checks | Railway requests your path from hostname `healthcheck.railway.app`, treats any `2xx` as healthy, default timeout 300 s, and uses the injected `PORT`. Apps that restrict hosts must allow that hostname. | `/health` accepts any Host, is public, needs no credentials, is never rate-limited or locked out and ignores `X-Forwarded-Proto`. Timeout is set to 120 s. |
| TLS | All traffic must be HTTPS (TLS 1.2+); plain HTTP GET is redirected to HTTPS with 301 and plain HTTP POST is converted to GET | Credentials are only accepted with `X-Forwarded-Proto: https` when `OPERATOR_REQUIRE_HTTPS=true`. |
| `X-Forwarded-Proto` | Documented as always `https` | A value of `http` is always refused for credentialed requests; with `OPERATOR_REQUIRE_HTTPS=true` anything other than `https` (including a missing header) is refused. The app never treats a request as secure on its own. |
| Client address | Documented: `X-Real-IP` identifies the client's remote IP. Railway staff (community forum) say the edge overwrites `X-Real-IP`, `X-Forwarded-For`, `X-Forwarded-Proto` and `X-Forwarded-Host`, and that proxy address ranges are **not documented and not stable**. Other forum threads report cases where `X-Real-IP` showed an edge or CDN address. | With `CLIENT_IP_HEADER=X-Real-IP` the lockout and rate limit use that header. `X-Forwarded-For` is never read. Without the variable the app uses the TCP peer address, which a client cannot forge but which would be the proxy's address on Railway. |

Why not `server.forward-headers-strategy=native`: Tomcat only honours forwarded headers from proxies in a configured address range, and Railway publishes no stable range. `framework` would trust headers from anyone. Both were rejected. `CLIENT_IP_HEADER` trusts exactly one header whose value must look like an IP address; anything else falls back to the peer address.

Spoofing: the header is trustworthy only if every request reaches the app through Railway's edge. Do not enable `CLIENT_IP_HEADER` anywhere else (for example a plain `docker run -p`), because a client could then forge it and sidestep the lockout. On Railway the service is reachable only through its public domain (and private networking from your own project, which you are not using).

Still unverified on a real Railway deploy: that `X-Real-IP` carries the visitor's address (and not an edge address) for your domain. Tests send simulated headers; they cannot prove Railway's behaviour. After deploying, sign in with a wrong password five times from your own connection, then confirm from a different network (for example a phone on mobile data) that sign-in still works. If it is locked, the header carries a shared address; see recovery below.

## Lockout and rate limits

- **Lockout:** 5 failed sign-ins from one client address lock that address for 15 minutes (429, `Retry-After`), even for the correct password. The counter resets on a successful sign-in or 15 minutes after the last failure. A visitor on a different address is unaffected (tested with two simulated addresses). The log line `Operator sign-in locked for client address <ip>` shows which address was locked.
- **Rate limit:** `RATE_LIMIT_PER_MINUTE` (image default 60) limits POST/PUT/PATCH/DELETE calls to `/api` per client address per minute (429). GETs, the dashboard and `/health` are never limited. Unauthenticated mutations are rejected with 401 before reaching the limiter.
- Both use the same client address, so with `CLIENT_IP_HEADER` unset on Railway every visitor would share one bucket.
- State is in memory: both reset on restart.

## Recovery if operator access is locked

1. Wait for the lockout to expire (`Retry-After`, at most 15 minutes), or
2. In Railway, restart the service (this clears the lockout, the ledger and the mesh), or
3. If the password is lost, change `OPERATOR_PASSWORD` in Variables and redeploy.

Visitors can still view the dashboard and `/health` throughout.

Sources: [Railway config as code](https://docs.railway.com/reference/config-as-code), the [published JSON schema](https://backboard.railway.app/railway.schema.json), [healthchecks](https://docs.railway.com/reference/healthchecks), [public networking specs and limits](https://docs.railway.com/networking/public-networking/specs-and-limits), and Railway Station threads on [edge header handling](https://station.railway.com/questions/which-client-address-headers-does-the-ra-fb9e36d7) and [X-Forwarded-For / X-Real-IP trust](https://station.railway.com/questions/edge-proxy-x-forwarded-for-and-x-real-ip-c5a50049). Forum answers are community/staff statements, not a formal contract.

## Remaining risks (honest list)

- A single shared password; anyone who learns it can operate the simulator. No per-user accounts, MFA or audit trail.
- The Basic credential sits in the dashboard script's memory while signed in; a cross-site-scripting bug would expose it. The dashboard builds DOM with `textContent`, and a restrictive `Content-Security-Policy` for frames is set, but this was not penetration-tested.
- Lockout and rate limits are in memory and per process; they are not a WAF or DDoS defence. Their accuracy on Railway depends on `X-Real-IP` carrying the visitor's address (unverified until you deploy).
- `CLIENT_IP_HEADER` must only be enabled behind the trusted edge; elsewhere the header is forgeable.
- Read endpoints are public by design and reveal the (fake) balances and ledger.
- The advisory ML score is synthetic-data evidence only and never settles or blocks a payment.
- Not a production payment system; see [SECURITY.md](SECURITY.md).

## Verified locally (2026-11-01)

Not on Railway. Docker Desktop: `docker build` succeeds; without `OPERATOR_PASSWORD`, and with a 9-character one, the container exits with code 1 and a refusal message that does not echo the value; with a throwaway password, `PORT=9191`, `CLIENT_IP_HEADER=X-Real-IP` and `OPERATOR_REQUIRE_HTTPS=true` it binds port 9191, runs as uid 10001, finds `/app/ml/model.json`, answers `/health` (also with `Host: healthcheck.railway.app` and without any proxy headers) with 200 and `UP`, returns 401 to an anonymous mutation, 200 to an operator mutation sent with `X-Forwarded-Proto: https` and 403 without it; the password is absent from logs, image history, image environment and page source. The packaged JAR with simulated Railway headers: five wrong passwords from address A gave 401 x5 then 429; correct credentials from A (also with a forged `X-Forwarded-For`) gave 429; correct credentials from address B gave 200; `/health` stayed 200. Automated tests cover two addresses, lockout, expiry and recovery (controllable clock), forged headers, malformed header values, per-address rate limits and HTTPS enforcement. Browsers: Chrome 156 and Edge 156 completed read-only, unauthorized-action, wrong and correct password, payment, ledger, detail, node-control, sign-out, mobile (390 px) and genuine 200% zoom (1280 and 390 px) checks.

## Troubleshooting

| Symptom | Likely cause |
| --- | --- |
| Container exits immediately; log says `OPERATOR_PASSWORD must be set…` or `…at least 16 characters` | The variable is missing or too short. Set it in Railway Variables and redeploy. |
| Deploy never becomes healthy | App ignored `PORT` or bind is wrong; look for `Tomcat started on port` in the logs. |
| Dashboard actions open the sign-in dialog repeatedly | Wrong password, or the credential expired after a restart. |
| Sign-in says too many attempts (429) | Lockout is active; wait for `Retry-After` or restart. If strangers or other networks are also locked, `CLIENT_IP_HEADER` is missing or the header carries a shared address. |
| Sign-in says HTTPS required (403) | You used the plain-HTTP URL, or `OPERATOR_REQUIRE_HTTPS=true` is set but the request did not come through Railway's HTTPS edge (for example a direct request). Use the HTTPS Railway domain. |
| Health check fails with status 400 or "service unavailable" | The app must listen on the injected `PORT` and bind `0.0.0.0`; check for `Tomcat started on port`. The app does not restrict hosts. |
| `riskModel: unavailable` | `ml/model.json` missing from the working directory; the preview says unavailable and payments still work. |
| Balances reset unexpectedly | Restart or redeploy, or `HOSTED_RESET_MINUTES` firing. Set it to `0` or remove it. |
| `mvnw: not found` / `^M` errors in the Docker build | A Windows line-ending copy of `mvnw`; `.gitattributes` forces LF and the Dockerfile strips `\r`. |
