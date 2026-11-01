# Simulator security boundary

OfflinePay is an educational local simulator, not a banking service. Demo accounts, sender keys, the server encryption key and the H2 database are ephemeral. Anyone using the local compose endpoint can operate the demo accounts. Demo PINs do not establish real identity.

## Authentication finding and correction

The inherited design encrypted instructions using a public RSA key and AES-GCM. This detects modification of existing encrypted data, but anyone with the public key can construct a new encrypted instruction naming Alice as sender. Encryption alone does not prove that Alice authorized it.

The simulator now requires an Ed25519 signature on decoded ciphertext bytes, prefixed with the UTF-8 domain separator `OfflinePay packet v1\0`. The simulated sender has its own ephemeral signing key; the bridge verifies against the key registered for the sender inside the decrypted instruction. Unknown senders, missing signatures, invalid signatures and signatures copied from another packet fail closed. Gossip preserves the signature. No signing private key is exposed through REST or stored in source files.

This authenticates packets issued by the simulated sender component. It does **not** authenticate the human calling `/api/demo/send`, make the demonstration production-ready, or provide real PIN verification. Default loopback binding and disabling the H2 console reduce accidental exposure. Do not expose the simulator to a network without operator protection (see "Hosted operator access" below). The intentional wire-format change rejects legacy unsigned packets; regenerate demo packets after restart.

Verification occurs before claiming the deduplication key, so an invalid signature cannot reserve a legitimate ciphertext and prevent later valid delivery. SHA-256 hashes decoded ciphertext bytes, preventing Base64 spelling variants from creating different idempotency identities. Persisted ledger hashes supplement the in-memory cache. Database uniqueness, optimistic account locking and transactional debit/credit remain independent safeguards.

Ledger list, page and detail API responses use explicit display DTOs and omit the internal packet hash. The 2026-10-27 local review reproduced that the earlier list/page responses serialized this hash, then verified exact response fields after the correction. The bridge-ingestion response still identifies a submitted packet by hash for simulator diagnostics; this endpoint is operator-only in hosted mode, and the demo controls are open only on a loopback-only local run.

References: [Java Signature API](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/security/Signature.html), [Java standard algorithm names](https://docs.oracle.com/en/java/javase/21/docs/specs/security/standard-names.html).

## Remaining boundaries

- Outer routing fields are untrusted simulator metadata; signatures protect the encrypted instruction, not relay-reported hop counts.
- Keys and ledger do not survive restart. This is not persistent offline storage or a multi-server deployment.
- Freshness is time-window validation, not a trusted external timestamp. Real identity provisioning, key rotation/revocation and device compromise are outside this simulator.
- Fault controls are local demonstrations. ML risk is advisory and cannot authorize or settle a payment.
- Browser rendering and accessibility require a connected browser for visual verification.
- **Hosting:** a hosted copy is a shared sandbox of fake data with one operator password and no per-visitor isolation. The rate limit, body-size cap and periodic reset reduce abuse but are not security boundaries. See "Hosted operator access" below and [DEPLOYMENT.md](DEPLOYMENT.md).
- **Settlement failures:** a settlement that does not commit releases its duplicate-claim so a redelivery can succeed; settlement runs one at a time per process.

## Hosted operator access

Added 2026-11-01. The simulator is still educational and has **no production-grade banking security**.

| Surface | Policy |
| --- | --- |
| Static dashboard, `/health`, `GET /api/server-key`, `/api/accounts`, `/api/transactions`, `/api/transactions/page`, `/api/transactions/{id}`, `/api/mesh/state`, `/api/dashboard`, `/api/auth/status`, `POST /api/risk/preview` | Public (read-only; the preview computes an advisory score and changes nothing) |
| `POST /api/demo/send`, `/api/mesh/gossip`, `/api/mesh/flush`, `/api/mesh/reset`, `PUT /api/mesh/nodes/{id}`, `POST /api/bridge/ingest`, `GET /api/auth/session`, and any other `/api/**` route | Operator only (HTTP 401 otherwise) |
| Non-API paths other than GET/HEAD; unknown paths | Denied (401) |
| H2 console, actuator, debug endpoints | Not enabled (404) |

- **Fail closed:** authentication is on whenever `OPERATOR_PASSWORD` is set, and the application will not start if the bind address is not loopback and the password is missing or under 16 characters. The error never echoes the value.
- **Mechanism:** Spring Security HTTP Basic, one in-memory user, BCrypt-hashed at startup, stateless (no cookies, no session, no CSRF surface), no CORS. The 401 omits `WWW-Authenticate` so browsers neither prompt nor cache. Credentials travel only in the `Authorization` header over HTTPS; a proxy-reported `X-Forwarded-Proto: http` is refused (403), and with `OPERATOR_REQUIRE_HTTPS=true` any credentialed request lacking `X-Forwarded-Proto: https` is refused too.
- **Brute force:** 5 failures per client address lock the address out for 15 minutes (429), in memory per process. The address is the TCP peer address by default. Behind a trusted edge proxy, `CLIENT_IP_HEADER` (Railway: `X-Real-IP`) names the single header to use; `X-Forwarded-For` is never read, a malformed value falls back to the peer address, and the header must only be enabled when every request passes through that proxy, because otherwise a client could forge it. Without it, all visitors behind a proxy share one bucket (see DEPLOYMENT.md).
- **No secret exposure:** the credential is never in HTML, JavaScript, API responses, error messages, logs or the image; the dashboard keeps it in memory only. Regression tests assert the public responses and headers do not contain it.
- **Error messages:** controller errors use fixed messages (no stack traces, SQL or paths); Spring's default error body leaks nothing for malformed JSON.
- **Headers:** `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Content-Security-Policy: frame-ancestors 'none'; base-uri 'self'; object-src 'none'`.
- **Sensitive fields:** ledger responses omit packet hashes; account responses expose VPA, holder name, balance and a row version, all fake. `/api/server-key` returns only a public key. Bridge-ingest diagnostics may include the submitted packet's hash but require the operator.
- **Logging:** no request bodies, packets or credentials are logged; startup logs only whether authentication is enabled.

Remaining risks: one shared password with no MFA, per-user identity or audit trail; the credential lives in page memory while signed in (an XSS bug would expose it; the dashboard uses `textContent`, but no penetration test was done); lockout and rate limits are per-process and not a WAF; public reads expose fake balances by design; all operators share one simulator; there is no persistence or backup. Not independently audited.
