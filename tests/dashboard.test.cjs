const test = require('node:test');
const assert = require('node:assert/strict');
const { summary, request, nodeUpdate } = require('../src/main/resources/static/dashboard.js');
const { createRiskPreview } = require('../src/main/resources/static/dashboard.js');
const { ledgerQuery, ledgerPageView, ledgerFocusTarget } = require('../src/main/resources/static/dashboard.js');
const { createDeviceRenderer } = require('../src/main/resources/static/dashboard.js');
const { transactionDetailFields } = require('../src/main/resources/static/dashboard.js');
const { topologyModel } = require('../src/main/resources/static/dashboard.js');

function fakeElement(tag) {
    return { tag, children: [], attributes: {},
        append(...nodes) { this.children.push(...nodes); },
        replaceChildren(...nodes) { this.children = nodes; },
        setAttribute(name, value) { this.attributes[name] = value; },
        remove() { this.removed = true; }
    };
}
test('node refresh retains button identity and updates actions to the latest device state', () => {
    const host = fakeElement('div'); const actions = [];
    const render = createDeviceRenderer({ createElement: fakeElement }, host, (...args) => actions.push(args));
    const device = { deviceId: 'phone-a', connected: true, hasInternet: false, packetCount: 0, packetIds: [] };
    render([device]); const button = host.children[0].children[2];
    render([{ ...device }]);
    assert.equal(host.children[0].children[2], button, 'Polling must not replace the focused button');
    render([{ ...device, connected: false, packetCount: 1, packetIds: ['abc'] }]);
    assert.equal(host.children.length, 1);
    assert.equal(host.children[0].children[2], button);
    assert.equal(button.attributes['aria-label'], 'Reconnect: phone-a');
    button.onclick();
    assert.equal(actions[0][0].connected, false);
    assert.equal(actions[0][1], 'connected');
    assert.equal(host.children[0].children[4].children[0].textContent, 'abc');
});
test('removing a node does not replace the surviving node controls', () => {
    const host = fakeElement('div');
    const render = createDeviceRenderer({ createElement: fakeElement }, host, () => {});
    const device = { connected: true, hasInternet: false, packetCount: 0, packetIds: [] };
    render([{ ...device, deviceId: 'a' }, { ...device, deviceId: 'b' }]);
    const surviving = host.children[1];
    render([{ ...device, deviceId: 'b' }]);
    assert.equal(host.children[0].removed, true);
    assert.equal(host.children[1], surviving);
});
test('active button colors have at least 4.5:1 contrast against their white text', () => {
    const fs = require('node:fs');
    const html = fs.readFileSync(require('node:path').join(__dirname, '../src/main/resources/templates/dashboard.html'), 'utf8');
    const luminance = hex => {
        const c = hex.match(/../g).map(n => parseInt(n, 16) / 255)
            .map(n => n <= 0.04045 ? n / 12.92 : ((n + 0.055) / 1.055) ** 2.4);
        return c[0] * 0.2126 + c[1] * 0.7152 + c[2] * 0.0722;
    };
    const rules = [...html.matchAll(/button(?:\.(?:danger|secondary))?(?::hover)?\s*\{\s*background:\s*#([0-9a-f]{6})/g)];
    assert.equal(rules.length, 6);
    for (const rule of rules) assert.ok(1.05 / (luminance(rule[1]) + 0.05) >= 4.5, rule[0]);
});

test('ledger requests encode status and trimmed account across all pages', () => {
    assert.equal(ledgerQuery(2, 'REJECTED', '  alice+1@demo  '),
        '/api/transactions/page?page=2&status=REJECTED&account=alice%2B1%40demo');
    assert.equal(ledgerQuery(0), '/api/transactions/page?page=0&status=ALL&account=');
});
test('ledger page labels use server-wide matching count and enforce navigation bounds', () => {
    const first = ledgerPageView(0, 3, 20, 45);
    assert.equal(first.label, 'Page 1 of 3');
    assert.match(first.count, /Showing 20 of 45 matching ledger records across all pages/);
    assert.equal(first.canPrevious, false);
    assert.equal(first.canNext, true);
    const last = ledgerPageView(2, 3, 5, 45);
    assert.equal(last.label, 'Page 3 of 3');
    assert.equal(last.canPrevious, true);
    assert.equal(last.canNext, false);
    const empty = ledgerPageView(0, 0, 0, 0);
    assert.equal(empty.label, 'Page 1 of 1');
    assert.equal(empty.canPrevious, false);
    assert.equal(empty.canNext, false);
});
test('ledger navigation restores focus to an available button at either page boundary', () => {
    const previous = { isConnected: true, disabled: false };
    const next = { isConnected: true, disabled: true };
    assert.equal(ledgerFocusTarget(next, previous, next), previous);
    previous.disabled = true; next.disabled = false;
    assert.equal(ledgerFocusTarget(previous, previous, next), next);
    assert.equal(ledgerFocusTarget(next, previous, next), next);
    next.disabled = true;
    assert.equal(ledgerFocusTarget(previous, previous, next), null);
});
test('transaction detail maps only display fields and marks missing optional metadata unavailable', () => {
    const fields = transactionDetailFields({ id: 7, senderVpa: 'alice@demo', receiverVpa: 'bob@demo',
        amount: 12.34, status: 'REJECTED', signedAt: null, processedAt: null,
        bridgeNodeId: null, hopCount: null, packetHash: 'secret-replay-hash', signature: 'secret' }, 7);
    const shown = Object.fromEntries(fields);
    assert.equal(shown['Transaction ID'], '7');
    assert.equal(shown.Status, 'REJECTED');
    assert.equal(shown['Simulated amount'], '₹12.34');
    assert.equal(shown['Signed at'], 'Unavailable');
    assert.equal(shown['Processed at'], 'Unavailable');
    assert.equal(shown['Delivery bridge'], 'Unavailable');
    assert.equal(shown['Hop count'], 'Unavailable');
    assert.equal(fields.length, 9);
    assert.doesNotMatch(JSON.stringify(fields), /packetHash|signature|secret/);
});
test('transaction detail rejects a mismatched or malformed successful response', () => {
    const valid = { id: 7, senderVpa: 'alice@demo', receiverVpa: 'bob@demo',
        amount: 1, status: 'SETTLED' };
    assert.throws(() => transactionDetailFields({ ...valid, id: 8 }, 7), /mismatched/);
    assert.throws(() => transactionDetailFields({ ...valid, amount: null }, 7), /mismatched/);
    assert.throws(() => transactionDetailFields({ ...valid, status: 'UNKNOWN' }, 7), /mismatched/);
});

test('topology model draws only observed transfers between known nodes', () => {
    const nodes = [{ deviceId: 'alice', connected: true, hasInternet: false, packetCount: 1 },
        { deviceId: 'bridge', connected: true, hasInternet: true, packetCount: 1 },
        { deviceId: 'offline', connected: false, hasInternet: false, packetCount: 0 }];
    const model = topologyModel({ devices: nodes, hasObservedRound: true,
        lastRoundTransfers: [{ from: 'alice', to: 'bridge', packetId: 'abc12345' }],
        lastRoundTransferCount: 1 });
    assert.deepEqual(model.links, [{ from: 'alice', to: 'bridge', count: 1 }]);
    assert.equal(model.nodes.find(n => n.deviceId === 'offline').connected, false);
    assert.match(model.message, /Complete packet routes are unavailable/);
    assert.equal(nodes[0].deviceId, 'alice');
});
test('topology distinguishes no nodes, no round and a round without transfers', () => {
    assert.match(topologyModel({ devices: [] }).message, /No simulator nodes/);
    const devices = [{ deviceId: 'alice', connected: true, hasInternet: false, packetCount: 0 }];
    assert.match(topologyModel({ devices }).message, /No gossip round observed/);
    assert.match(topologyModel({ devices, hasObservedRound: true,
        lastRoundTransfers: [], lastRoundTransferCount: 0 }).message, /no transfers/);
});
test('topology rejects missing or inconsistent observations instead of inventing links', () => {
    const devices = [{ deviceId: 'alice', connected: true, hasInternet: false, packetCount: 1 }];
    assert.deepEqual(topologyModel(null).links, []);
    assert.match(topologyModel({ devices, hasObservedRound: true }).message, /unavailable/);
    const bad = topologyModel({ devices, hasObservedRound: true,
        lastRoundTransfers: [{ from: 'alice', to: 'missing', packetId: 'abc' }], lastRoundTransferCount: 1 });
    assert.deepEqual(bad.links, []);
    assert.match(bad.message, /unavailable/);
    assert.match(topologyModel({ devices, hasObservedRound: true,
        lastRoundTransfers: [{ from: 'alice', to: 'alice', packetId: 'abc' }],
        lastRoundTransferCount: 0 }).message, /unavailable/);
});

const riskResult = (score = 0.2) => ({ assessment: { status: 'available', score,
    category: score >= 0.5 ? 'ELEVATED' : 'BELOW_THRESHOLD', advisoryOnly: true,
    modelVersion: 'synthetic-logistic-v1' }, features: { amount: 100, balanceRatio: 0.02, recentCount: 0 },
    balanceAtPreview: 5000, previewedAt: '2026-10-18T00:00:00Z' });
const response = data => ({ ok: true, json: async () => data });
function riskHarness(fetcher, draft = { senderVpa: 'alice@demo', receiverVpa: 'bob@demo', amount: '100', pin: '1234' }) {
    const states = [];
    return { states, ...createRiskPreview({ readDraft: () => draft, render: state => states.push(state), fetcher }) };
}

test('risk preview sends only the draft inputs to the read-only API and shows loading then advisory score', async () => {
    const calls = [];
    const h = riskHarness(async (path, options) => { calls.push({ path, options }); return response(riskResult()); });
    await h.preview();
    assert.equal(calls.length, 1);
    assert.equal(calls[0].path, '/api/risk/preview');
    assert.equal(calls[0].options.method, 'POST');
    assert.deepEqual(JSON.parse(calls[0].options.body), { senderVpa: 'alice@demo', receiverVpa: 'bob@demo', amount: 100 });
    assert.deepEqual(h.states.map(s => s.status), ['loading', 'available']);
    assert.equal(h.states[1].assessment.score, 0.2);
    assert.match(h.states[1].message, /does not authorize or submit/);
});

test('invalid or missing risk inputs never make a request', async () => {
    for (const changes of [{ amount: '' }, { amount: '-1' }, { amount: '1.001' }, { amount: 'NaN' },
        { amount: '1000001' }, { senderVpa: '' }, { receiverVpa: 'alice@demo' }]) {
        const h = riskHarness(() => assert.fail('invalid draft reached API'),
            { senderVpa: 'alice@demo', receiverVpa: 'bob@demo', amount: '100', ...changes });
        await h.preview();
        assert.deepEqual(h.states.map(s => s.status), ['validation']);
    }
});

test('model unavailable replaces an earlier score without assigning low risk', async () => {
    let available = true;
    const h = riskHarness(async () => response(available ? riskResult() : { assessment: { status: 'unavailable', score: null } }));
    await h.preview(); available = false; await h.preview();
    assert.equal(h.states.at(-1).status, 'unavailable');
    assert.equal(h.states.at(-1).assessment, undefined);
    assert.match(h.states.at(-1).message, /No risk score assigned/);
});

test('risk preview displays HTTP, network and non-JSON failures', async () => {
    for (const fetcher of [async () => ({ ok: false, status: 400, json: async () => ({ message: 'Invalid amount' }) }),
        async () => { throw new Error('offline'); },
        async () => ({ ok: false, status: 503, json: async () => { throw new Error('HTML'); } })]) {
        const h = riskHarness(fetcher); await h.preview();
        assert.equal(h.states.at(-1).status, 'error');
        assert.match(h.states.at(-1).message, /Risk request failed/);
        assert.equal(h.states.at(-1).assessment, undefined);
    }
});

test('malformed successful risk responses are errors instead of fabricated scores', async () => {
    for (const assessment of [{ status: 'available', score: null },
        { ...riskResult().assessment, score: -1 }, { ...riskResult().assessment, advisoryOnly: false }]) {
        const h = riskHarness(async () => response({ assessment })); await h.preview();
        assert.equal(h.states.at(-1).status, 'error');
    }
});

test('changing the draft invalidates and discards an in-flight preview', async () => {
    let finish;
    const h = riskHarness(() => new Promise(resolve => { finish = resolve; }));
    const pending = h.preview(); h.invalidate(); finish(response(riskResult())); await pending;
    assert.deepEqual(h.states.map(s => s.status), ['loading', 'idle']);
});

test('overlapping previews keep only the latest response', async () => {
    const finish = [];
    const h = riskHarness(() => new Promise(resolve => finish.push(resolve)));
    const first = h.preview(); const second = h.preview();
    finish[1](response(riskResult(0.8))); await second;
    finish[0](response(riskResult(0.1))); await first;
    assert.equal(h.states.at(-1).assessment.score, 0.8);
    assert.equal(h.states.filter(s => s.status === 'available').length, 1);
});

test('summary separates ledger outcomes from repeated delivery attempts', () => {
    const cards = Object.fromEntries(summary({ settled: 1, rejected: 1, settledValue: 100,
        activeNodes: 4, offlineNodes: 1, journal: { pending: 2, attempts: { DUPLICATE_DROPPED: 7, INVALID: 3 } } }));
    assert.equal(cards['Settled transactions'], 1);
    assert.equal(cards['Rejected transactions'], 1);
    assert.equal(cards['Duplicate attempts'], 7);
    assert.equal(cards['Awaiting valid delivery'], 2);
    assert.equal(cards['Simulated settled value'], '₹100.00');
});

test('empty attempt history displays zero without inventing transactions', () => {
    const cards = Object.fromEntries(summary({ settled: 0, rejected: 0, settledValue: 0,
        activeNodes: 5, offlineNodes: 0, journal: { pending: 0, attempts: {} } }));
    assert.equal(cards['Duplicate attempts'], 0);
    assert.equal(cards['Invalid attempts'], 0);
});

test('node toggles preserve the independent internet or connectivity flag', () => {
    const device = { connected: true, hasInternet: true };
    assert.deepEqual(nodeUpdate(device, 'connected'), { connected: false, hasInternet: true });
    assert.deepEqual(nodeUpdate(device, 'hasInternet'), { connected: true, hasInternet: false });
    assert.deepEqual(device, { connected: true, hasInternet: true });
});

test('request surfaces server rejection instead of reporting success', async () => {
    await assert.rejects(request('/test', {}, async () => ({ ok: false, status: 422,
        json: async () => ({ reason: 'insufficient_funds' }) })), /insufficient_funds/);
});

test('request handles non-JSON server errors', async () => {
    await assert.rejects(request('/test', {}, async () => ({ ok: false, status: 500,
        json: async () => { throw new Error('HTML'); } })), /Invalid server response.*500/);
});

test('request preserves network failure and returns successful payloads', async () => {
    await assert.rejects(request('/test', {}, async () => { throw new Error('offline'); }), /offline/);
    assert.deepEqual(await request('/test', {}, async () => ({ ok: true, json: async () => ({ pending: 2 }) })), { pending: 2 });
});

test('operator credential is sent only as an Authorization header, never in the URL or body', async () => {
    const OfflinePay = require('../src/main/resources/static/dashboard.js');
    const seen = [];
    const fetcher = async (path, options) => { seen.push({ path, options }); return { ok: true, status: 200, json: async () => ({}) }; };
    await OfflinePay.request('/api/accounts', {}, fetcher);
    assert.equal(seen[0].options.headers.Authorization, undefined, 'anonymous reads send no credential');
    OfflinePay.setOperator('pässword-with-ünicode');
    assert.equal(OfflinePay.hasOperator(), true);
    await OfflinePay.request('/api/mesh/gossip', { method: 'POST', body: '{}' }, fetcher);
    const sent = seen[1];
    const expected = Buffer.from('operator:pässword-with-ünicode', 'utf8').toString('base64');
    assert.equal(sent.options.headers.Authorization, `Basic ${expected}`);
    assert.ok(!sent.path.includes('pässword') && !sent.options.body.includes('pässword'));
    OfflinePay.clearOperator();
    assert.equal(OfflinePay.hasOperator(), false);
    await OfflinePay.request('/api/accounts', {}, fetcher);
    assert.equal(seen[2].options.headers.Authorization, undefined);
});
test('request exposes the HTTP status of an unauthorized response without leaking details', async () => {
    const OfflinePay = require('../src/main/resources/static/dashboard.js');
    const fetcher = async () => ({ ok: false, status: 401, json: async () => ({ message: 'Operator sign-in required.' }) });
    await assert.rejects(() => OfflinePay.request('/api/mesh/gossip', { method: 'POST' }, fetcher),
        error => error.status === 401 && error.message === 'Operator sign-in required.');
});

test('bridge upload outcome is summarized with a tone for the notification', () => {
    const { flushOutcome } = require('../src/main/resources/static/dashboard.js');
    assert.deepEqual(flushOutcome({ uploadsAttempted: 0, results: [] }).tone, 'info');
    assert.match(flushOutcome({ uploadsAttempted: 0, results: [] }).message, /Nothing to upload/);
    const settled = flushOutcome({ uploadsAttempted: 3, results: [
        { outcome: 'SETTLED' }, { outcome: 'DUPLICATE_DROPPED' }, { outcome: 'DUPLICATE_DROPPED' }] });
    assert.equal(settled.tone, 'ok');
    assert.equal(settled.message, 'Bridge upload: 1 settled, 2 duplicates dropped.');
    const rejected = flushOutcome({ uploadsAttempted: 2, results: [{ outcome: 'REJECTED' }, { outcome: 'SETTLED' }] });
    assert.equal(rejected.tone, 'bad');
    assert.equal(flushOutcome({ uploadsAttempted: 1, results: [{ outcome: 'DUPLICATE_DROPPED' }] }).message,
        'Bridge upload: 1 duplicate dropped.');
    assert.equal(flushOutcome(undefined).tone, 'info');
});
test('queued uploads are shown as queued, never as settled', () => {
    const { flushOutcome } = require('../src/main/resources/static/dashboard.js');
    const queued = flushOutcome({ uploadsAttempted: 2, results: [{ outcome: 'QUEUED' }, { outcome: 'QUEUED' }] });
    assert.equal(queued.tone, 'info');
    assert.equal(queued.queued, true);
    assert.equal(queued.message,
        'Bridge upload: 2 queued. The result will appear in the ledger and delivery history.');
    assert.equal(flushOutcome({ uploadsAttempted: 1, results: [{ outcome: 'SETTLED' }] }).queued, undefined);
});
test('an unavailable queue is reported as an error with the server message', async () => {
    const OfflinePay = require('../src/main/resources/static/dashboard.js');
    const fetcher = async () => ({ ok: false, status: 503, json: async () => ({ message: 'upload again later' }) });
    await assert.rejects(() => OfflinePay.request('/api/mesh/flush', { method: 'POST' }, fetcher),
        error => error.status === 503 && error.message === 'upload again later');
});
test('summary metrics are toned only when a meaningful count is non-zero', () => {
    const { metricTone } = require('../src/main/resources/static/dashboard.js');
    assert.equal(metricTone('Settled transactions', 3), 'ok');
    assert.equal(metricTone('Settled transactions', 0), '');
    assert.equal(metricTone('Rejected transactions', 1), 'bad');
    assert.equal(metricTone('Awaiting valid delivery', 2), 'warn');
    assert.equal(metricTone('Connected nodes', 5), '');
    assert.equal(metricTone('Simulated settled value', '₹10.00'), '');
});
