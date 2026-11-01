#!/usr/bin/env node
'use strict';
/**
 * Automated demo recording for the OfflinePay dashboard.
 *
 * It drives the REAL dashboard in Chrome (Playwright), overlays captions and a visible cursor,
 * records a WebM, and converts it to MP4 with FFmpeg. Nothing here is a mock: every number on
 * screen comes from the running simulator. Captions only quote values read from the page.
 *
 * Prerequisites (NOT project dependencies; install them somewhere outside the repository):
 *   - `playwright-core`   -> set PLAYWRIGHT_CORE to its folder, or run with it resolvable
 *   - Google Chrome       -> or set CHROME_EXE to a Chromium-based browser executable
 *   - FFmpeg with libx264 -> set FFMPEG to the binary (e.g. the one shipped by `ffmpeg-static`)
 *
 * Preparation (fresh in-memory simulator on loopback, see docs/DEMO.md):
 *   node scripts/prepare-demo.cjs http://127.0.0.1:8080     # creates 21 settled records
 *   node scripts/record-demo.cjs  http://127.0.0.1:8080 demo-recordings          # full demo
 *   node scripts/record-demo.cjs  http://127.0.0.1:8080 demo-recordings --sample # ~10 s test clip
 *
 * The recorder waits until the sender's one-minute send history is empty so the advisory risk
 * preview is not skewed by the seeding burst. Use only a loopback, throw-away simulator.
 * Set SPEED=0.25 for a fast dry run of the flow (the output is not suitable for sharing).
 */
const fs = require('node:fs');
const path = require('node:path');
const { spawnSync } = require('node:child_process');

const [baseUrl, outDir = 'demo-recordings'] = process.argv.slice(2).filter(a => !a.startsWith('--'));
const sampleOnly = process.argv.includes('--sample');
const speed = Number(process.env.SPEED || 1);
if (!baseUrl) { console.error('Usage: node scripts/record-demo.cjs <baseUrl> [outDir] [--sample]'); process.exit(2); }
const host = new URL(baseUrl).hostname;
if (!['127.0.0.1', 'localhost', '[::1]'].includes(host)) { console.error('Use a loopback simulator.'); process.exit(2); }

const { chromium } = require(process.env.PLAYWRIGHT_CORE || 'playwright-core');
const T = ms => Math.max(30, Math.round(ms * speed));
const WIDTH = 1280, HEIGHT = 720;

const OVERLAY_CSS = `
#demo-caption{position:fixed;left:0;right:0;bottom:22px;margin:0 auto;width:max-content;max-width:min(1040px,calc(100% - 48px));
  background:rgba(20,26,30,.94);color:#f6f3ea;font:600 19px/1.4 "Segoe UI",system-ui,sans-serif;padding:12px 20px;
  border-radius:8px;border:1px solid #4b565d;z-index:2147483000;text-align:center;opacity:0;transition:opacity .3s;pointer-events:none}
#demo-caption.on{opacity:1}
#demo-card{position:fixed;inset:0;background:#1c2226;color:#f1eee6;z-index:2147483500;display:flex;flex-direction:column;
  align-items:center;justify-content:center;gap:18px;font-family:"Segoe UI",system-ui,sans-serif;opacity:0;transition:opacity .5s;
  pointer-events:none;padding:40px;text-align:center}
#demo-card.on{opacity:1;pointer-events:auto}
#demo-card h1{margin:0;font-size:46px;letter-spacing:.01em}
#demo-card h2{margin:0;font-size:22px;font-weight:500;color:#c3beb0}
#demo-card ul{margin:6px 0 0;padding:0;list-style:none;display:grid;gap:12px;font-size:22px;text-align:left;max-width:900px}
#demo-card li::before{content:"";display:inline-block;width:9px;height:9px;border-radius:50%;background:#9fe0c9;margin-right:14px}
#demo-card .demo-tag{font-size:15px;color:#9fe0c9;letter-spacing:.12em;text-transform:uppercase}
#demo-cursor{position:fixed;left:0;top:0;width:22px;height:22px;z-index:2147483200;pointer-events:none;
  transition:transform .7s cubic-bezier(.4,0,.2,1);transform:translate(-100px,-100px)}
#demo-cursor svg{filter:drop-shadow(0 1px 2px rgba(0,0,0,.45))}
.demo-ripple{position:fixed;width:34px;height:34px;margin:-17px 0 0 -17px;border:3px solid #0b5d56;border-radius:50%;
  z-index:2147483100;pointer-events:none;animation:demoRipple .55s ease-out forwards}
@keyframes demoRipple{from{transform:scale(.3);opacity:.9}to{transform:scale(1.4);opacity:0}}
`;

async function installOverlay(page) {
  await page.addStyleTag({ content: OVERLAY_CSS });
  await page.evaluate(() => {
    for (const [id, html] of [['demo-caption', ''], ['demo-card', ''], ['demo-cursor',
      '<svg width="22" height="22" viewBox="0 0 22 22"><path d="M3 2 L3 17 L7 13.5 L10 20 L12.5 19 L9.5 12.5 L15 12.5 Z" fill="#fff" stroke="#111" stroke-width="1.3" stroke-linejoin="round"/></svg>']]) {
      const el = document.createElement('div'); el.id = id; el.innerHTML = html; document.body.append(el);
    }
  });
}
const caption = (page, text) => page.evaluate(t => {
  const el = document.getElementById('demo-caption');
  if (!t) { el.classList.remove('on'); return; }
  el.textContent = t; el.classList.add('on');
}, text);
async function card(page, { tag, title, subtitle, bullets }, holdMs) {
  await page.evaluate(({ tag, title, subtitle, bullets }) => {
    const el = document.getElementById('demo-card');
    el.replaceChildren();
    const add = (name, text) => { const n = document.createElement(name); n.textContent = text; el.append(n); return n; };
    if (tag) add('div', tag).className = 'demo-tag';
    add('h1', title);
    if (subtitle) add('h2', subtitle);
    if (bullets) { const ul = document.createElement('ul'); bullets.forEach(b => { const li = document.createElement('li'); li.textContent = b; ul.append(li); }); el.append(ul); }
    el.classList.add('on');
  }, { tag, title, subtitle, bullets });
  await page.waitForTimeout(T(holdMs));
  await page.evaluate(() => document.getElementById('demo-card').classList.remove('on'));
  await page.waitForTimeout(T(600));
}
const say = async (page, text, ms) => { await caption(page, text); await page.waitForTimeout(T(ms)); };

async function smoothScrollTo(page, locator, block = 'start') {
  await locator.evaluate((el, b) => {
    const rect = el.getBoundingClientRect();
    const target = window.scrollY + rect.top - (b === 'start' ? 90 : window.innerHeight / 2 - rect.height / 2);
    window.scrollTo({ top: Math.max(0, target), behavior: 'smooth' });
  }, block);
  await page.waitForTimeout(T(1100));
}
async function moveCursorTo(page, locator) {
  const box = await locator.boundingBox();
  if (!box) return;
  await page.evaluate(({ x, y }) => { document.getElementById('demo-cursor').style.transform = `translate(${x}px,${y}px)`; },
    { x: box.x + Math.min(box.width / 2, 60), y: box.y + box.height / 2 });
  await page.waitForTimeout(T(800));
}
async function showClick(page, locator) {
  const box = await locator.boundingBox();
  if (!box) return;
  await page.evaluate(({ x, y }) => {
    const r = document.createElement('div'); r.className = 'demo-ripple'; r.style.left = x + 'px'; r.style.top = y + 'px';
    document.body.append(r); setTimeout(() => r.remove(), 700);
  }, { x: box.x + Math.min(box.width / 2, 60), y: box.y + box.height / 2 });
}
async function press(page, locator, { scroll = true } = {}) {
  if (scroll) await smoothScrollTo(page, locator, 'center');
  await moveCursorTo(page, locator);
  await showClick(page, locator);
  await locator.click();
  await page.waitForTimeout(T(500));
}
async function typeInto(page, locator, text) {
  await smoothScrollTo(page, locator, 'center');
  await moveCursorTo(page, locator);
  await showClick(page, locator);
  await locator.click();
  await locator.fill('');
  await locator.pressSequentially(text, { delay: T(150) });
  await page.waitForTimeout(T(400));
}
async function choose(page, locator, value) {
  await smoothScrollTo(page, locator, 'center');
  await moveCursorTo(page, locator);
  await showClick(page, locator);
  await locator.selectOption(value);
  await page.waitForTimeout(T(700));
}
async function balances(page) {
  return page.$$eval('#accounts-table tbody tr', rows => Object.fromEntries(rows.map(r => {
    const c = [...r.children].map(td => td.textContent.trim()); return [c[0], c[2]];
  })));
}
async function logHas(page, pattern) {
  await page.locator('#log').getByText(pattern).first().waitFor({ timeout: 15000 });
}

async function waitForQuietSender() {
  // The advisory preview counts the sender's sends in the last 60 s. Wait out the seeding burst.
  for (let i = 0; i < 100; i++) {
    const r = await (await fetch(`${baseUrl}/api/risk/preview`, { method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ senderVpa: 'alice@demo', receiverVpa: 'bob@demo', amount: 1 }) })).json();
    if (r.features && r.features.recentCount === 0) return;
    await new Promise(res => setTimeout(res, 2000));
  }
  throw new Error('Sender history did not clear; restart the simulator and re-run prepare-demo.');
}

function findFfmpeg() {
  if (process.env.FFMPEG && fs.existsSync(process.env.FFMPEG)) return process.env.FFMPEG;
  return null;
}
function probe(ffmpeg, file) {
  const out = spawnSync(ffmpeg, ['-hide_banner', '-i', file], { encoding: 'utf8' }).stderr || '';
  const duration = /Duration: (\d+):(\d+):([\d.]+)/.exec(out);
  const video = /Video: .*?, (\d{3,5})x(\d{3,5})/.exec(out);
  return { seconds: duration ? (+duration[1]) * 3600 + (+duration[2]) * 60 + parseFloat(duration[3]) : null,
    size: video ? `${video[1]}x${video[2]}` : null };
}

(async () => {
  fs.mkdirSync(outDir, { recursive: true });
  // Do this before recording starts so the video has no idle lead-in.
  if (!sampleOnly) await waitForQuietSender();
  const rawDir = path.join(outDir, '_raw');
  fs.rmSync(rawDir, { recursive: true, force: true });
  const browser = await chromium.launch({ channel: process.env.CHROME_EXE ? undefined : 'chrome',
    executablePath: process.env.CHROME_EXE, headless: true });
  const context = await browser.newContext({ viewport: { width: WIDTH, height: HEIGHT },
    recordVideo: { dir: rawDir, size: { width: WIDTH, height: HEIGHT } } });
  const page = await context.newPage();
  const problems = [];
  page.on('pageerror', e => problems.push(`pageerror: ${e.message}`));
  page.on('console', m => { if (m.type() === 'error') problems.push(`console: ${m.text()}`); });
  page.on('requestfailed', r => problems.push(`requestfailed: ${r.url()}`));

  await page.goto(baseUrl);
  await page.locator('#summary .metric').first().waitFor();
  await installOverlay(page);
  await page.evaluate(() => window.scrollTo(0, 0));

  // ---- Scene 1: introduction ----
  await card(page, { tag: 'Educational simulator', title: 'OfflinePay',
    subtitle: 'An offline payment network simulator: encrypted, signed packets hop between phones until a bridge uploads them for settlement.' }, 5500);
  await say(page, 'Educational simulator: no real UPI, banks, payment rails or money are involved.', 3800);

  // ---- Scene 2: dashboard ----
  await say(page, 'Five simulated phones; only the bridge has internet. These metrics come from the running backend.', 4200);
  await smoothScrollTo(page, page.locator('#devices'), 'start');
  await say(page, 'Each node can be disconnected, or have its internet toggled, to change what can be delivered.', 4800);
  if (sampleOnly) {
    await caption(page, '');
  } else {
    await smoothScrollTo(page, page.locator('#attempts'), 'start');
    await say(page, 'Bridge delivery history will show every upload attempt and its outcome.', 3500);
    await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'smooth' }));
    await page.waitForTimeout(T(1200));
  }

  if (!sampleOnly) {
    // ---- Scene 3: successful payment ----
    const before = await balances(page);
    await caption(page, 'Step 1 - Compose: the sender phone builds an encrypted, signed payment. Alice pays Bob a simulated ₹25.');
    await typeInto(page, page.locator('#amount'), '25');
    await press(page, page.getByRole('button', { name: 'Inject into mesh' }));
    await logHas(page, /injected at phone-alice/);
    await say(page, 'Alice\'s phone now holds the packet. Nobody else has it yet.', 2800);
    await say(page, 'Step 2 - Gossip: connected phones copy the packet to each other.', 2000);
    await press(page, page.getByRole('button', { name: 'Run gossip round' }));
    await logHas(page, /Relay round: \d+ transfers/);
    await say(page, 'Step 3 - Bridge upload: the phone with internet sends the packet to the backend.', 2200);
    await press(page, page.getByRole('button', { name: 'Bridges upload to backend' }));
    await logHas(page, /: SETTLED/);
    await page.waitForTimeout(T(3200));
    const after = await balances(page);
    await smoothScrollTo(page, page.locator('#accounts-table'), 'center');
    await say(page, `Settled once. Alice ${before['alice@demo']} → ${after['alice@demo']}, Bob ${before['bob@demo']} → ${after['bob@demo']}.`, 5200);
    await smoothScrollTo(page, page.locator('#tx-table'), 'start');
    await say(page, 'The ledger records the transaction as SETTLED, newest first.', 4200);

    // ---- Scene 5 (part): duplicate delivery ----
    await smoothScrollTo(page, page.getByRole('button', { name: 'Bridges upload to backend' }), 'center');
    await say(page, 'Security check: the bridge still holds the packet. If it uploads again...', 3000);
    const settledBefore = (await balances(page))['alice@demo'];
    await press(page, page.getByRole('button', { name: 'Bridges upload to backend' }));
    await logHas(page, /DUPLICATE_DROPPED/);
    await page.waitForTimeout(T(3200));
    await smoothScrollTo(page, page.locator('#attempts'), 'start');
    const settledAfter = (await balances(page))['alice@demo'];
    await say(page, `...it is dropped as a duplicate. Alice stays at ${settledAfter} (${settledBefore === settledAfter ? 'unchanged' : 'CHANGED'}).`, 5200);

    // ---- Scene 4: rejected payment ----
    await smoothScrollTo(page, page.getByRole('button', { name: 'Clear queued mesh packets' }), 'center');
    await say(page, 'Now an impossible payment. First clear the queued packets (balances and ledger are kept).', 3600);
    await press(page, page.getByRole('button', { name: 'Clear queued mesh packets' }));
    const beforeReject = await balances(page);
    await caption(page, 'Alice tries to send ₹6000, more than she has.');
    await typeInto(page, page.locator('#amount'), '6000');
    await press(page, page.getByRole('button', { name: 'Inject into mesh' }));
    await press(page, page.getByRole('button', { name: 'Run gossip round' }));
    await press(page, page.getByRole('button', { name: 'Bridges upload to backend' }));
    await logHas(page, /insufficient_funds/);
    await page.waitForTimeout(T(3200));
    const afterReject = await balances(page);
    await smoothScrollTo(page, page.locator('#attempts'), 'start');
    await say(page, 'The backend records REJECTED (insufficient_funds).', 3600);
    await smoothScrollTo(page, page.locator('#accounts-table'), 'center');
    await say(page, `Balances did not move: Alice ${beforeReject['alice@demo']} → ${afterReject['alice@demo']}, Bob ${beforeReject['bob@demo']} → ${afterReject['bob@demo']}.`, 5200);

    // ---- Scene 5: security ----
    await card(page, { tag: 'How packets are protected', title: 'Security mechanisms',
      bullets: ['Encryption: RSA-OAEP wraps an AES-256-GCM key; relays see only ciphertext',
        'Ed25519 signatures: a packet must be signed by the sender\'s key, checked before any duplicate claim',
        'Freshness: packets older than 24 h, or more than 5 min in the future, are rejected',
        'Replay and duplicates: hashed ciphertext, an in-memory claim and a unique database index',
        'Settlement is atomic, and runs one payment at a time per process'] }, 15000);

    // ---- Scene 6: ML ----
    await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'smooth' }));
    await page.waitForTimeout(T(1200));
    await say(page, 'Advisory fraud-risk preview. This experimental model was trained and evaluated on synthetic data only.', 4500);
    await typeInto(page, page.locator('#amount'), '25');
    await press(page, page.getByRole('button', { name: 'Preview advisory AI risk' }));
    await page.locator('#risk-result[data-state="available"]').waitFor();
    await smoothScrollTo(page, page.locator('#risk-panel'), 'center');
    const score1 = await page.locator('#risk-result strong').innerText();
    await say(page, `A ₹25 payment: ${score1}. Advisory only: it never approves, blocks or settles a payment.`, 6000);
    await typeInto(page, page.locator('#amount'), '4000');
    await press(page, page.getByRole('button', { name: 'Preview advisory AI risk' }));
    await page.locator('#risk-result[data-state="available"]').waitFor();
    const score2 = await page.locator('#risk-result strong').innerText();
    await say(page, `A ₹4000 payment: ${score2}. Held-out recall on synthetic data is only 28.6%; this is not real fraud detection.`, 6500);

    // ---- Scene 7: ledger ----
    await smoothScrollTo(page, page.locator('#tx-status'), 'start');
    await say(page, 'The ledger: 20 records per page, newest first. Filters run on the server across every page.', 4200);
    await choose(page, page.locator('#tx-status'), 'REJECTED');
    await logOrWait(page, 1800);
    await say(page, 'Status filter: only the REJECTED payment.', 3200);
    await press(page, page.locator('#tx-clear'), { scroll: false });
    await choose(page, page.locator('#tx-status'), 'SETTLED');
    await typeInto(page, page.locator('#tx-account'), 'alice');
    await logOrWait(page, 1500);
    await say(page, 'Settled payments involving "alice" — across all pages.', 3400);
    await press(page, page.locator('#tx-next'), { scroll: false });
    await say(page, 'Next page: older persisted records.', 2800);
    await press(page, page.locator('#tx-table tbody button').first());
    await page.locator('#tx-detail-content dl').waitFor();
    await say(page, 'A transaction opens in a read-only detail dialog. It never shows the internal packet hash.', 5200);
    await page.keyboard.press('Escape');
    await page.waitForTimeout(T(600));
    await say(page, 'Escape closes it and focus returns to the same ledger row.', 3600);
    await press(page, page.locator('#tx-clear'), { scroll: false });

    // ---- Scene 8: topology ----
    await smoothScrollTo(page, page.getByRole('button', { name: 'Clear queued mesh packets' }), 'center');
    await press(page, page.getByRole('button', { name: 'Clear queued mesh packets' }), { scroll: false });
    await typeInto(page, page.locator('#amount'), '1');
    await press(page, page.getByRole('button', { name: 'Inject into mesh' }));
    await press(page, page.getByRole('button', { name: 'Run gossip round' }));
    await smoothScrollTo(page, page.locator('#topology-graph'), 'center');
    await say(page, 'Observed topology: each arrow is a packet copy made in the most recent gossip round.', 5200);
    await say(page, 'These are observed copies, not complete payment routes and not physical network links.', 5800);
    await say(page, 'A text list below carries the same information for keyboard and screen-reader users.', 4200);
  }

  // ---- Scene 9: closing ----
  await caption(page, '');
  if (!sampleOnly) {
    await card(page, { tag: 'OfflinePay', title: 'What it is, and what it is not',
      bullets: ['Spring Boot · Java · H2 · plain JavaScript · scikit-learn (training only)',
        'RSA-OAEP + AES-GCM encryption, Ed25519 signatures, replay and duplicate protection',
        'Simulated mesh and observed gossip copies; synthetic-data risk model (advisory)',
        'Educational only: no real UPI, bank, Bluetooth or money. github.com/saurabhshreni-cmyk/OfflinePay'] }, 12000);
  }

  await context.close();
  const rawVideo = await page.video().path();
  await browser.close();

  const base = sampleOnly ? 'OfflinePay_Demo_sample' : 'OfflinePay_Demo';
  const webm = path.join(outDir, `${base}.webm`);
  fs.copyFileSync(rawVideo, webm);
  fs.rmSync(rawDir, { recursive: true, force: true });
  console.log('Browser problems captured:', problems.length ? problems : 'none');
  console.log('WebM:', webm);
  const ffmpeg = findFfmpeg();
  if (ffmpeg) {
    const mp4 = path.join(outDir, `${base}.mp4`);
    const r = spawnSync(ffmpeg, ['-y', '-hide_banner', '-loglevel', 'error', '-i', webm, '-c:v', 'libx264', '-crf', '18',
      '-preset', 'medium', '-pix_fmt', 'yuv420p', '-r', '30', '-movflags', '+faststart', mp4], { encoding: 'utf8' });
    if (r.status !== 0) { console.error('FFmpeg failed:', r.stderr); process.exit(1); }
    console.log('MP4:', mp4, JSON.stringify(probe(ffmpeg, mp4)));
  } else {
    console.log('FFMPEG not set; skipped MP4 conversion.');
  }
  if (problems.length) process.exitCode = 3;
})().catch(error => { console.error(error); process.exit(1); });

async function logOrWait(page, ms) { await page.waitForTimeout(T(ms)); }
