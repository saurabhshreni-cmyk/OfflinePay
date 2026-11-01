'use strict';

// Optional, local-only demo preparation. Run against a freshly started simulator.
const assert = require('node:assert/strict');
const base = new URL(process.argv[2] || 'http://127.0.0.1:8080');
assert.equal(base.protocol, 'http:');
assert.ok(['127.0.0.1', 'localhost', '[::1]'].includes(base.hostname), 'Use a loopback server');

async function request(path, method = 'GET', body) {
    const response = await fetch(new URL(path, base), { method,
        headers: body ? { 'Content-Type': 'application/json' } : {},
        body: body ? JSON.stringify(body) : undefined, signal: AbortSignal.timeout(10000) });
    const result = await response.json();
    assert.equal(response.status, 200, `${method} ${path}: ${JSON.stringify(result)}`);
    return result;
}

async function main() {
    const before = await request('/api/transactions/page?page=0');
    assert.equal(before.totalItems, 0, 'Start a fresh simulator; existing ledger records are preserved');
    const accounts = await request('/api/accounts');
    const alice = accounts.find(a => a.vpa === 'alice@demo');
    const bob = accounts.find(a => a.vpa === 'bob@demo');
    assert.ok(alice && bob && Number(alice.balance) >= 21);

    for (let i = 0; i < 21; i++) {
        await request('/api/demo/send', 'POST', { senderVpa: 'alice@demo',
            receiverVpa: 'bob@demo', amount: 1, pin: '1234', ttl: 5, startDevice: 'phone-alice' });
        const round = await request('/api/mesh/gossip', 'POST');
        assert.equal(round.transfers, 4);
        const delivery = await request('/api/mesh/flush', 'POST');
        assert.equal(delivery.uploadsAttempted, 1);
        assert.deepEqual(delivery.results.map(r => r.outcome), ['SETTLED']);
        await request('/api/mesh/reset', 'POST');
    }

    const page = await request('/api/transactions/page?page=1&status=SETTLED&account=alice');
    assert.equal(page.totalItems, 21);
    assert.equal(page.totalPages, 2);
    assert.equal(page.items.length, 1);
    const after = await request('/api/accounts');
    assert.equal(Number(after.find(a => a.vpa === 'alice@demo').balance), Number(alice.balance) - 21);
    assert.equal(Number(after.find(a => a.vpa === 'bob@demo').balance), Number(bob.balance) + 21);
    console.log('Prepared 21 settled ₹1 demo transactions. Filtered ledger has two pages; balances conserved.');
}

main().catch(error => { console.error(error); process.exitCode = 1; });
