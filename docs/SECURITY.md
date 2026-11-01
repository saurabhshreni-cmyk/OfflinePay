# Simulator security boundary

OfflinePay is an educational local simulator, not a banking service. Demo accounts, sender keys, the server encryption key and the H2 database are ephemeral. Anyone using the local compose endpoint can operate the demo accounts. Demo PINs do not establish real identity.

## Authentication finding and correction

The inherited design encrypted instructions using a public RSA key and AES-GCM. This detects modification of existing encrypted data, but anyone with the public key can construct a new encrypted instruction naming Alice as sender. Encryption alone does not prove that Alice authorized it.

The simulator now requires an Ed25519 signature on decoded ciphertext bytes, prefixed with the UTF-8 domain separator `OfflinePay packet v1\0`. The simulated sender has its own ephemeral signing key; the bridge verifies against the key registered for the sender inside the decrypted instruction. Unknown senders, missing signatures, invalid signatures and signatures copied from another packet fail closed. Gossip preserves the signature. No signing private key is exposed through REST or stored in source files.

This authenticates packets issued by the simulated sender component. It does **not** authenticate the human calling `/api/demo/send`, make the demonstration production-ready, or provide real PIN verification. Default loopback binding and disabling the H2 console reduce accidental exposure. Do not expose the simulator to a network. The intentional wire-format change rejects legacy unsigned packets; regenerate demo packets after restart.

Verification occurs before claiming the deduplication key, so an invalid signature cannot reserve a legitimate ciphertext and prevent later valid delivery. SHA-256 hashes decoded ciphertext bytes, preventing Base64 spelling variants from creating different idempotency identities. Persisted ledger hashes supplement the in-memory cache. Database uniqueness, optimistic account locking and transactional debit/credit remain independent safeguards.

Ledger list, page and detail API responses use explicit display DTOs and omit the internal packet hash. The 2026-10-27 local review reproduced that the earlier list/page responses serialized this hash, then verified exact response fields after the correction. The bridge-ingestion response still identifies a submitted packet by hash for simulator diagnostics; this endpoint and all demo controls remain local-only and unauthenticated for human users.

References: [Java Signature API](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/security/Signature.html), [Java standard algorithm names](https://docs.oracle.com/en/java/javase/21/docs/specs/security/standard-names.html).

## Remaining boundaries

- Outer routing fields are untrusted simulator metadata; signatures protect the encrypted instruction, not relay-reported hop counts.
- Keys and ledger do not survive restart. This is not persistent offline storage or a multi-server deployment.
- Freshness is time-window validation, not a trusted external timestamp. Real identity provisioning, key rotation/revocation and device compromise are outside this simulator.
- Fault controls are local demonstrations. ML risk is advisory and cannot authorize or settle a payment.
- Browser rendering and accessibility require a connected browser for visual verification.
- **Hosting:** a hosted copy would be a shared, unauthenticated sandbox of fake data with no per-visitor isolation. The optional rate limit, body-size cap and periodic reset reduce abuse but are not security boundaries. See [DEPLOYMENT.md](DEPLOYMENT.md).
- **Settlement failures:** a settlement that does not commit releases its duplicate-claim so a redelivery can succeed; settlement runs one at a time per process.
