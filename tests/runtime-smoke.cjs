'use strict';

// Read-only smoke checks against an already running local application.
// Usage: node tests/runtime-smoke.cjs http://127.0.0.1:8080
const assert = require('node:assert/strict');
const base = new URL(process.argv[2] || 'http://127.0.0.1:8080');
assert.equal(base.protocol, 'http:');
assert.ok(['127.0.0.1', 'localhost', '[::1]'].includes(base.hostname), 'Use a loopback server');

async function get(path) {
    const response = await fetch(new URL(path, base), { signal: AbortSignal.timeout(10000) });
    assert.equal(response.status, 200, path);
    return response;
}
async function main() {
    const html = await (await get('/')).text();
    assert.match(html, /id="risk-result"/);
    assert.match(html, /Preview advisory AI risk/);
    assert.match(html, /28\.6%/);
    assert.match(html, /src="\/dashboard\.js"/);
    for (const id of ['tx-status', 'tx-account', 'tx-clear', 'tx-count', 'tx-prev', 'tx-page', 'tx-next']) {
        assert.ok(html.includes(`id="${id}"`), `Missing ledger control: ${id}`);
    }
    for (const id of ['tx-detail', 'tx-detail-content', 'tx-detail-close']) {
        assert.ok(html.includes(`id="${id}"`), `Missing detail control: ${id}`);
    }
    assert.match(html, /id="topology"/);
    console.log('PASS: packaged dashboard serves preview/ledger controls and limitations');
    const script = await (await get('/dashboard.js')).text();
    assert.match(script, /\/api\/risk\/preview/);
    assert.match(script, /createRiskPreview/);
    assert.match(script, /ledgerQuery/);
    assert.match(script, /topologyModel/);
    console.log('PASS: packaged JavaScript serves risk-preview integration');

    const mesh = await (await get('/api/mesh/state')).json();
    assert.ok(Array.isArray(mesh.devices));
    assert.equal(typeof mesh.hasObservedRound, 'boolean');
    assert.ok(Array.isArray(mesh.lastRoundTransfers));
    assert.ok(Number.isInteger(mesh.lastRoundTransferCount));
    console.log('PASS: packaged mesh state exposes bounded observed-transfer fields');

    const accounts = await (await get('/api/accounts')).json();
    const ledger = await (await get('/api/transactions')).json();
    const page = await (await get('/api/transactions/page?page=0')).json();
    assert.equal(page.page, 0);
    assert.equal(page.pageSize, 20);
    assert.deepEqual(page.items, ledger);
    assert.ok(page.totalItems >= ledger.length);
    console.log('PASS: first full-ledger page preserves legacy newest-20 order without mutation');
    const filtered = await (await get('/api/transactions/page?page=0&status=REJECTED&account=no-such-vpa')).json();
    assert.equal(filtered.totalItems, 0);
    assert.equal(filtered.totalPages, 0);
    assert.deepEqual(filtered.items, []);
    console.log('PASS: server-wide status/account filters return explicit empty page');
    const missingDetail = await fetch(new URL('/api/transactions/999999', base));
    assert.equal(missingDetail.status, 404);
    assert.match((await missingDetail.json()).message, /not found/i);
    console.log('PASS: missing transaction detail is explicit and read-only');
    const sender = accounts.find(a => a.vpa === 'alice@demo');
    assert.ok(sender && Number(sender.balance) > 0, 'Use a demo session with positive Alice balance');
    const response = await fetch(new URL('/api/risk/preview', base), {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ senderVpa: 'alice@demo', receiverVpa: 'bob@demo', amount: 100 }),
        signal: AbortSignal.timeout(10000)
    });
    assert.equal(response.status, 200);
    assert.equal(response.headers.get('cache-control'), 'no-store');
    const result = await response.json();
    assert.equal(result.assessment.status, 'available');
    assert.equal(result.assessment.advisoryOnly, true);
    assert.ok(Number.isFinite(result.assessment.score));
    assert.ok(result.assessment.score >= 0 && result.assessment.score <= 1);
    assert.equal(result.assessment.category, result.assessment.score >= 0.5 ? 'ELEVATED' : 'BELOW_THRESHOLD');
    assert.equal(result.features.amount, 100);
    assert.ok(Math.abs(result.features.balanceRatio - 100 / Number(sender.balance)) < 1e-12);
    console.log('PASS: packaged preview loads model and returns advisory score with actual balance mapping');

    const invalid = await fetch(new URL('/api/risk/preview', base), {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}',
        signal: AbortSignal.timeout(10000)
    });
    assert.equal(invalid.status, 400);
    console.log('PASS: missing input returns HTTP 400');
    assert.deepEqual(await (await get('/api/accounts')).json(), accounts);
    assert.deepEqual(await (await get('/api/transactions')).json(), ledger);
    console.log('PASS: valid and invalid previews preserve accounts and ledger');
    console.log('9 smoke checks passed. Browser rendering was not tested.');
}
main().catch(error => { console.error(error); process.exitCode = 1; });
