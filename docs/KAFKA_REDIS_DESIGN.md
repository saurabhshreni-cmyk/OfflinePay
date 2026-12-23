# Kafka and Redis design

**Status:** the Kafka producer, topic, consumer, 202/503 answers and dashboard text are **built and tested**, and so are the retries, the dead-letter topic, Redis and the status API. The tests pass on Windows and on Linux (GitHub Actions). The `kafka` profile has been run by hand only on one Windows laptop, never on Render.

## Profiles

Kafka and Redis run only with the Spring profile `kafka`, on a laptop with Docker. The default profile settles directly, without a queue, because Render has no Kafka or Redis. The Kafka library is in the JAR, so the default settings turn off Spring's Kafka auto-configuration. The same goes for Redis.

## Flow

```text
bridge upload -> gateway (size, hop, Base64 checks, hash) -> topic offlinepay.packets -> 202 QUEUED
topic -> consumer (decrypt, signature, age, ledger check, Redis claim) -> settlement -> commit offset
```

| Item | Choice |
| --- | --- |
| Message | JSON: packetId, ciphertext, signature, createdAt, ttl, hopCount, bridgeNodeId, receivedAt. Payment details stay encrypted. |
| Key | Packet hash. All copies of a packet go to one partition and are handled one by one. The sender is encrypted, so the gateway cannot use it as the key. |
| Partitions | 3, one local broker. Dead-letter topic `offlinepay.packets.dlt`: also 3. |
| Consumer group | `offlinepay-settlement`, 3 threads in the same app. The existing settlement lock still protects accounts. |
| Offset | Auto-commit off, `AckMode.RECORD`: committed after the database commit. |

If we crash after the database commit but before the offset commit, Kafka sends the message again and the ledger check drops it. This is at-least-once delivery with one settlement, not "exactly-once Kafka".

## API and dashboard

- **202** with `QUEUED` and the packet hash, sent only **after Kafka confirms it stored the message**. Bad basic input: **400**. No confirmation: **503**.
- `GET /api/bridge/status/{packetHash}` (operator only): reads the ledger, then `INVALID` or `FAILED` from Redis, else says `PENDING`.
- The dashboard says "1 queued"; its 3-second refresh then shows the result.

## Errors

In the default profile `process()` in `BridgeIngestionService` turns unexpected errors into `INVALID`. Kafka would see that as success and never retry, so the consumer calls `ingestQueued()`, which throws them.

| Case | Action |
| --- | --- |
| Database error, version conflict, claim held with no ledger row, any unexpected error | Retry after 1, 2, 4, 8, 16, 16 s (47 s), then dead-letter topic as `FAILED`. This blocks the partition meanwhile. |
| Unreadable message, bad decryption or signature, too old, future-dated, invalid instruction | Straight to the dead-letter topic, recorded once as `INVALID` |
| Settled, rejected (no funds), duplicate | Normal results, not errors |

A dead letter is the original message plus two headers, `offlinepay-reason` and `offlinepay-origin`, and no error text. The offset is committed only after Kafka confirms it. **There is no automatic replay:** nothing reads that topic. Uploading the same packet again settles it if the cause is gone. To look (PowerShell, read only):

```powershell
java -cp "$HOME\.m2\repository\org\apache\kafka\kafka-clients\3.7.1\kafka-clients-3.7.1.jar;$HOME\.m2\repository\org\slf4j\slf4j-api\2.0.16\slf4j-api-2.0.16.jar" scripts/ReadDeadLetters.java
```

A database constraint error counts as a duplicate only if the ledger has that hash. The direct path works the same way.

## Redis

| Key | Value | TTL |
| --- | --- | --- |
| `offlinepay:claim:{hash}` | Owner token, set with `SET NX EX`; only the owner deletes it | 30 s |
| `offlinepay:outcome:{hash}` | Last outcome, only for the status API | 24 h |
| `offlinepay:rate:{client}:{minute}` | Request count, limit from `RATE_LIMIT_PER_MINUTE`; count and expiry in one step | 2 min |

The database unique index stays the final guard.

**Crash between claim and commit:** there is a claim but no ledger row and no offset commit, so Kafka sends the message again. "Claim held, no ledger row" means **retry, never drop**. The claim ends after 30 s, inside the 47 s of retries, so the payment then settles. If the first worker was only slow, the unique index stops a second settlement.

## If something is down

- **Kafka:** no confirmation within a few seconds, so 503. The phone still holds the packet and can upload again. If the message was saved after all, the second copy is a duplicate.
- **Redis:** each call gives up after 0.5 s, and only one request at a time tries again. Settlement goes on, guarded by the ledger check and unique index. Rate limiting stays on, using the in-memory counter of the default profile. Counts start from zero when it switches, so a client may briefly get extra calls.

## Limits

H2 and the keys are in memory. We claim recovery only after **stopping and starting the consumer**, not after an app restart. After a restart the keys are new, so old messages cannot be decrypted: they go **straight to the dead-letter topic** as `INVALID`, with no retry and no money moved. Run only one app: a second one has other keys and would mark the first one's packets `INVALID`. Age is checked when a packet is settled, so one that waits past 24 h is refused. One broker.

## Docker

"On disk" is compressed plus unpacked.

| Image | Download | On disk |
| --- | --- | --- |
| `apache/kafka-native:3.9.2` (for development and testing) | 51 MB | 190 MB |
| `redis:7.4-alpine` | 16 MB | 59 MB |
| `testcontainers/ryuk:0.12.0` (test cleanup) | 12 MB | 29 MB |
| **Total** | **about 79 MB** | **about 279 MB** |

**Testcontainers (checked on Docker 29.8.2):** 1.19.8, the Spring Boot 3.3.5 default, **cannot connect**. **1.21.4** connects, so we use it.

## Tests

Automated, with real Kafka and Redis in Docker, except where noted.

1. The older tests still pass; the default profile creates no Kafka or Redis beans.
2. One packet goes through the topic and makes one ledger row.
3. The same packet 100 times gives one settlement.
4. Stop the consumer, queue packets, start it: each settles once, none lost.
5. Database error a few times, then success: settles once (the test makes the error). Error every time: dead-letter topic, no money moved.
6. Bad signature: dead-letter topic, no retry.
7. Leftover claim with no ledger row: settles after the claim ends.
8. Ledger written but the offset commit fails: delivered again and dropped (the test makes the commit fail).
9. Redis stopped: still settles once. No Kafka: 503. A later upload of the same packet settles (checked by hand).
10. Rate limit: 429 over the limit, and it resets the next minute (with a test clock).
