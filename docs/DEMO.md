# OfflinePay local demo (about 4 minutes)

This is a local educational simulator. It does not connect to UPI, a bank, Bluetooth, or a real fraud-detection service. Use only the seeded `@demo` accounts and the simulator's four-digit demo PIN; never type a personal PIN or real account information.

## Prepare before presenting

From the repository root, build **before** starting the server (Windows keeps a running JAR locked):

```powershell
.\mvnw.cmd -B -ntp package
java -jar target/upi-offline-mesh-0.0.1-SNAPSHOT.jar
```

In a second terminal, against a **freshly started** in-memory simulator, prepare a real second ledger page:

```powershell
node scripts/prepare-demo.cjs http://127.0.0.1:8080
```

The script requires an empty ledger. It sends, gossips and settles 21 distinct simulated ₹1 Alice-to-Bob payments through the existing API, checking every outcome, filtered page count and balances. It clears queued packets between payments; ledger entries and balances are retained. If it fails, restart the simulator and rerun it; restart resets this in-memory demo. Open [http://127.0.0.1:8080](http://127.0.0.1:8080) in Chrome or Edge. Keep the terminal on the local machine and stop the server with Ctrl+C after the demo.

## Walkthrough

| Time | Show and say |
| --- | --- |
| 0:00–0:30 | Show the simulation notice, summary, five node states and account balances. Explain that packet delivery is simulated in-process, with one internet-enabled bridge by default. |
| 0:30–1:00 | Keep Alice → Bob, enter **₹5**, click **Preview advisory AI risk**. Read the actual score and category shown. Explain that the model was trained on synthetic data (held-out recall **28.6%**) and that previewing neither sends nor authorizes a payment. |
| 1:00–1:45 | Click **Inject into Mesh**, then **Run Gossip Round**. Show four observed packet-copy links and their text list. These are last-round observations, not physical links or a complete route. Click **Bridges Upload to Backend**. Show the **SETTLED** ledger row, Alice's ₹5 debit and Bob's ₹5 credit. A second upload produces a duplicate attempt without another transfer. |
| 1:45–2:25 | Click **Clear queued mesh packets** to remove old packets without changing the ledger. Enter **₹6000** from Alice to Bob, inject, gossip and upload. Show **REJECTED** in delivery history and ledger: the initial Alice balance was ₹5000, and preparation plus the ₹5 payment only reduced it. Point out unchanged balances after this rejected attempt. |
| 2:25–3:15 | In the ledger, filter **Rejected** to show the failure, then **Clear filters**. Choose **Settled** and enter `alice` in **Sender or receiver**. The count covers the full ledger. Click **Next page** to show older persisted records; click a transaction ID, read its limited details, then close with Escape and note focus returns to that row on the same filtered page. |
| 3:15–4:00 | Return to the topology panel and node controls. State that connected/disconnected is simulator state; lines describe copies from the most recent gossip round, regardless of eventual settlement. Summarize packet signatures, replay/duplicate protection, atomic debit/credit and advisory-only risk. End with limits: no human authentication or real UPI integration, ephemeral keys/database, no complete routes, synthetic model performance and unverified Narrator speech. |

If the risk model is unavailable, show its explicit unavailable message and continue: settlement rules remain independent. If the demo preparation was omitted, the ledger pager has no second page until at least 21 transactions exist.

## Recording

An automated recording script is provided: `scripts/record-demo.cjs`. It drives the real dashboard in Chrome with Playwright, adds on-screen captions, and writes a WebM that is then converted to MP4. It needs `playwright-core` and an FFmpeg binary, which are **not** project dependencies (install them in a temporary folder outside the repository). Usage and prerequisites are in the header comment of the script. Recordings go to `demo-recordings/`, which is ignored by Git. Always play the result back before sharing it.
