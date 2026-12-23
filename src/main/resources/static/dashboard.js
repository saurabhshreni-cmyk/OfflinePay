'use strict';

// Shared by the browser and dependency-free Node tests.
const OfflinePay = (() => {
    // Operator credential: held in memory only (never in a URL, cookie or storage), sent in a header.
    let operatorToken = null;
    function setOperator(password) {
        const bytes = new TextEncoder().encode(`operator:${password}`);
        let binary = '';
        bytes.forEach(b => { binary += String.fromCharCode(b); });
        operatorToken = btoa(binary);
    }
    function clearOperator() { operatorToken = null; }
    function hasOperator() { return operatorToken !== null; }
    async function request(path, options = {}, fetcher = globalThis.fetch) {
        const headers = { ...(options.headers || {}) };
        if (operatorToken) headers.Authorization = `Basic ${operatorToken}`;
        const response = await fetcher(path, { ...options, headers, signal: options.signal || AbortSignal.timeout(10000) });
        let data;
        try { data = await response.json(); }
        catch { throw new Error(`Invalid server response (HTTP ${response.status})`); }
        if (!response.ok) {
            const failure = new Error(data.message || data.reason || `Request failed (HTTP ${response.status})`);
            failure.status = response.status;
            throw failure;
        }
        return data;
    }
    function summary(data) {
        const attempts = data.journal.attempts;
        return [
            ['Settled transactions', data.settled], ['Rejected transactions', data.rejected],
            ['Awaiting valid delivery', data.journal.pending],
            ['Duplicate attempts', attempts.DUPLICATE_DROPPED || 0],
            ['Invalid attempts', attempts.INVALID || 0],
            ['Simulated settled value', money(data.settledValue)],
            ['Connected nodes', data.activeNodes], ['Disconnected nodes', data.offlineNodes]
        ];
    }
    // Colour cue for a summary metric: only non-zero counts that matter get a tone.
    function metricTone(label, value) {
        if (!(Number(value) > 0)) return '';
        if (label === 'Settled transactions') return 'ok';
        if (label === 'Rejected transactions' || label === 'Invalid attempts') return 'bad';
        if (label === 'Awaiting valid delivery' || label === 'Duplicate attempts') return 'warn';
        return '';
    }
    // One-line result of a bridge upload for the on-screen notification.
    function flushOutcome(result) {
        const results = Array.isArray(result?.results) ? result.results : [];
        if (!result?.uploadsAttempted || !results.length) {
            return { tone: 'info', message: 'Nothing to upload: no connected bridge with internet is holding a packet.' };
        }
        const count = name => results.filter(r => r.outcome === name).length;
        const settled = count('SETTLED'), rejected = count('REJECTED');
        const duplicates = count('DUPLICATE_DROPPED'), invalid = count('INVALID'), queued = count('QUEUED');
        const parts = [];
        if (queued) parts.push(`${queued} queued`);
        if (settled) parts.push(`${settled} settled`);
        if (rejected) parts.push(`${rejected} rejected`);
        if (duplicates) parts.push(`${duplicates} duplicate${duplicates === 1 ? '' : 's'} dropped`);
        if (invalid) parts.push(`${invalid} invalid`);
        return { tone: rejected || invalid ? 'bad' : settled ? 'ok' : 'info',
            message: `Bridge upload: ${parts.join(', ')}.${queued ? ' The result will appear in the ledger and delivery history.' : ''}`,
            ...(queued ? { queued: true } : {}) };
    }
    function money(value) { return '₹' + Number(value).toFixed(2); }
    function createDeviceRenderer(doc, host, onToggle) {
        const cards = new Map();
        const make = (tag, className) => {
            const node = doc.createElement(tag);
            if (className) node.className = className;
            return node;
        };
        return devices => {
            for (const [id, entry] of cards) {
                if (!devices.some(d => d.deviceId === id)) { entry.card.remove(); cards.delete(id); }
            }
            devices.forEach(device => {
                let entry = cards.get(device.deviceId);
                if (!entry) {
                    entry = { card: make('div'), title: make('strong'), state: make('p'),
                        buttons: [make('button', 'secondary'), make('button', 'secondary')], packets: make('div') };
                    entry.card.append(entry.title, entry.state, ...entry.buttons, entry.packets);
                    host.append(entry.card); cards.set(device.deviceId, entry);
                }
                entry.card.className = `device ${device.connected ? 'bridge' : 'offline'}`;
                entry.title.textContent = device.deviceId;
                entry.state.textContent = `${device.connected ? 'Connected to mesh' : 'Disconnected'} · ${device.hasInternet ? 'Bridge internet enabled' : 'No bridge internet'} · ${device.packetCount} packet(s)`;
                const controls = [['connected', device.connected ? 'Disconnect' : 'Reconnect'],
                    ['hasInternet', device.hasInternet ? 'Disable internet' : 'Enable internet']];
                controls.forEach(([field, title], index) => {
                    const button = entry.buttons[index];
                    button.textContent = title;
                    button.setAttribute('aria-label', `${title}: ${device.deviceId}`);
                    button.onclick = () => onToggle(device, field, title);
                });
                entry.packets.replaceChildren(...device.packetIds.map(id => {
                    const node = make('span', 'packet-id'); node.textContent = id; return node;
                }));
            });
        };
    }
    function ledgerQuery(page, status = 'ALL', account = '') {
        const params = new URLSearchParams({ page: String(page), status, account: account.trim() });
        return `/api/transactions/page?${params}`;
    }
    function ledgerPageView(page, totalPages, pageCount, totalItems) {
        return {
            count: `Showing ${pageCount} of ${totalItems} matching ledger records across all pages.`,
            label: `Page ${page + 1} of ${Math.max(1, totalPages)}`,
            canPrevious: page > 0,
            canNext: page + 1 < totalPages
        };
    }
    function ledgerFocusTarget(initiator, previous, next) {
        if (initiator?.isConnected && !initiator.disabled) return initiator;
        if (!previous.disabled) return previous;
        if (!next.disabled) return next;
        return null;
    }
    function topologyModel(mesh) {
        if (!Array.isArray(mesh?.devices)) return { nodes: [], links: [],
            message: 'Topology unavailable: node state could not be read.' };
        const nodes = mesh.devices.filter(d => typeof d?.deviceId === 'string'
            && typeof d.connected === 'boolean' && typeof d.hasInternet === 'boolean'
            && Number.isInteger(d.packetCount) && d.packetCount >= 0)
            .sort((a, b) => a.deviceId.localeCompare(b.deviceId));
        if (!nodes.length) return { nodes: [], links: [], message: 'No simulator nodes available.' };
        if (nodes.length !== mesh.devices.length) return { nodes: [], links: [],
            message: 'Topology unavailable: invalid node state.' };
        if (mesh.hasObservedRound !== true) return { nodes, links: [],
            message: 'No gossip round observed yet. Complete packet routes are unavailable.' };
        if (!Array.isArray(mesh.lastRoundTransfers) || !Number.isInteger(mesh.lastRoundTransferCount)
            || mesh.lastRoundTransferCount < mesh.lastRoundTransfers.length)
            return { nodes, links: [], message: 'Transfer observations unavailable.' };
        const ids = new Set(nodes.map(d => d.deviceId));
        const links = new Map();
        for (const transfer of mesh.lastRoundTransfers) {
            if (!ids.has(transfer.from) || !ids.has(transfer.to) || transfer.from === transfer.to
                || typeof transfer.packetId !== 'string')
                return { nodes, links: [], message: 'Transfer observations unavailable.' };
            const key = `${transfer.from}\0${transfer.to}`;
            const link = links.get(key) || { from: transfer.from, to: transfer.to, count: 0 };
            link.count++;
            links.set(key, link);
        }
        return { nodes, links: [...links.values()],
            message: mesh.lastRoundTransferCount === 0
                ? 'The most recent gossip round made no transfers. Complete packet routes are unavailable.'
                : `${mesh.lastRoundTransferCount} observed packet transfer(s) in the most recent round${mesh.lastRoundTransferCount > mesh.lastRoundTransfers.length ? `; showing the first ${mesh.lastRoundTransfers.length}` : ''}. Complete packet routes are unavailable.` };
    }
    function transactionDetailFields(detail, requestedId) {
        if (detail?.id !== requestedId || !Number.isSafeInteger(requestedId)
            || !['SETTLED', 'REJECTED'].includes(detail.status)
            || !detail.senderVpa || !detail.receiverVpa
            || detail.amount == null || detail.amount === ''
            || !Number.isFinite(Number(detail.amount))) {
            throw new Error('Invalid or mismatched transaction details');
        }
        const time = value => value && !Number.isNaN(Date.parse(value))
            ? new Date(value).toLocaleString() : 'Unavailable';
        return [
            ['Transaction ID', String(detail.id)],
            ['Status', detail.status],
            ['Sender', detail.senderVpa],
            ['Receiver', detail.receiverVpa],
            ['Simulated amount', money(detail.amount)],
            ['Signed at', time(detail.signedAt)],
            ['Processed at', time(detail.processedAt)],
            ['Delivery bridge', detail.bridgeNodeId || 'Unavailable'],
            ['Hop count', Number.isInteger(detail.hopCount) && detail.hopCount >= 0
                ? String(detail.hopCount) : 'Unavailable']
        ];
    }
    function nodeUpdate(device, field) {
        if (!['connected', 'hasInternet'].includes(field)) throw new Error('Unknown node control');
        return { connected: device.connected, hasInternet: device.hasInternet, [field]: !device[field] };
    }
    function createRiskPreview({ readDraft, render, fetcher = globalThis.fetch }) {
        let generation = 0;
        const invalidate = () => {
            generation++;
            render({ status: 'idle', message: 'Preview is out of date. Request a new assessment for the current payment.' });
        };
        async function preview() {
            const current = ++generation;
            const draft = readDraft();
            const amount = Number(draft.amount);
            if (!draft.senderVpa || !draft.receiverVpa || draft.senderVpa === draft.receiverVpa
                || !Number.isFinite(amount) || amount <= 0 || amount > 1000000
                || Math.abs(amount * 100 - Math.round(amount * 100)) > 0.000001) {
                render({ status: 'validation', message: 'Select distinct demo accounts and an amount from 0.01 to 1000000 with at most two decimals.' });
                return;
            }
            render({ status: 'loading', message: 'Calculating advisory risk…' });
            try {
                const result = await request('/api/risk/preview', {
                    method: 'POST', headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ senderVpa: draft.senderVpa, receiverVpa: draft.receiverVpa, amount })
                }, fetcher);
                if (current !== generation) return;
                const assessment = result.assessment;
                if (assessment?.status === 'unavailable') {
                    render({ status: 'unavailable', message: 'Risk preview unavailable. No risk score assigned; payment rules still apply.' });
                    return;
                }
                if (assessment?.status !== 'available' || assessment.advisoryOnly !== true
                    || typeof assessment.score !== 'number' || !Number.isFinite(assessment.score)
                    || assessment.score < 0 || assessment.score > 1
                    || !['ELEVATED', 'BELOW_THRESHOLD'].includes(assessment.category)) {
                    throw new Error('Invalid risk response; no score can be displayed');
                }
                render({ status: 'available', ...result, message: 'Advisory synthetic-model prediction only. This does not authorize or submit a payment.' });
            } catch (error) {
                if (current === generation) render({ status: 'error', message: `Risk request failed: ${error.message}` });
            }
        }
        return { preview, invalidate };
    }
    return { request, setOperator, clearOperator, hasOperator, metricTone, flushOutcome, summary, money, nodeUpdate, createRiskPreview, ledgerQuery,
        ledgerPageView, ledgerFocusTarget, topologyModel, transactionDetailFields, createDeviceRenderer };
})();
if (typeof module !== 'undefined') module.exports = OfflinePay;

if (typeof document !== 'undefined') {
    const $ = id => document.getElementById(id);
    const element = (tag, text, className) => {
        const node = document.createElement(tag);
        if (text !== undefined) node.textContent = String(text);
        if (className) node.className = className;
        return node;
    };
    const STATUS_LABELS = new Set(['SETTLED', 'REJECTED', 'INVALID', 'DUPLICATE_DROPPED', 'FAILED']);
    let refreshing = null;
    let acting = false;
    let latestTransactions = null;
    let ledgerPage = 0;
    let ledgerTotalPages = 0;
    let ledgerTotalItems = 0;
    let ledgerNavigating = false;
    let filterTimer = null;
    let filterPending = false;
    let filterGeneration = 0;
    let detailRequest = 0;
    let detailOpener = null;
    let detailId = null;
    async function openTransactionDetail(id, opener) {
        detailOpener = opener; detailId = id;
        const current = ++detailRequest;
        const dialog = $('tx-detail');
        const output = $('tx-detail-content');
        output.setAttribute('aria-busy', 'true');
        output.replaceChildren(element('p', `Loading transaction ${id} details…`));
        dialog.showModal();
        $('tx-detail-close').focus();
        try {
            const detail = await OfflinePay.request(`/api/transactions/${id}`);
            if (current !== detailRequest || !dialog.open) return;
            const fields = OfflinePay.transactionDetailFields(detail, id);
            const list = element('dl');
            fields.forEach(([label, value]) => {
                const term = element('dd');
                if (label === 'Status') term.append(element('span', value, `status status-${value}`));
                else term.textContent = value;
                list.append(element('dt', label), term);
            });
            output.replaceChildren(list);
        } catch (error) {
            if (current === detailRequest && dialog.open)
                output.replaceChildren(element('p', `Could not load transaction ${id}: ${error.message}`, 'error'));
        } finally {
            if (current === detailRequest) output.setAttribute('aria-busy', 'false');
        }
    }
    $('tx-detail-close').addEventListener('click', () => $('tx-detail').close());
    $('tx-detail').addEventListener('close', () => {
        detailRequest++;
        const replacement = detailOpener?.isConnected ? detailOpener
            : [...document.querySelectorAll('[data-transaction-id]')]
                .find(button => button.dataset.transactionId === String(detailId));
        (replacement || document.querySelector('#tx-table').closest('.table-scroll'))
            .focus({ preventScroll: true });
        detailOpener = null; detailId = null;
    });
    function renderTransactions() {
        if (latestTransactions === null) return;
        const view = OfflinePay.ledgerPageView(ledgerPage, ledgerTotalPages,
            latestTransactions.length, ledgerTotalItems);
        if (!filterPending) $('tx-count').textContent = view.count;
        $('tx-page').textContent = view.label;
        $('tx-prev').disabled = ledgerNavigating || filterPending || !view.canPrevious;
        $('tx-next').disabled = ledgerNavigating || filterPending || !view.canNext;
        renderTable('#tx-table tbody', latestTransactions.map(t => [t.id, t.senderVpa, t.receiverVpa,
            OfflinePay.money(t.amount), t.status, t.bridgeNodeId, t.hopCount, new Date(t.settledAt).toLocaleString()]),
            [1,2,3,4,5,6,7,8], 'No ledger records match these filters.',
            (index, button) => openTransactionDetail(latestTransactions[index].id, button));
    }
    function scheduleFilter(delay = 0) {
        clearTimeout(filterTimer);
        const generation = ++filterGeneration;
        filterPending = true;
        $('tx-count').textContent = 'Loading matching ledger records… Previous results remain visible.';
        renderTransactions();
        filterTimer = setTimeout(async () => {
            if (refreshing) await refreshing;
            if (generation !== filterGeneration) return;
            await refresh(0);
        }, delay);
    }
    $('tx-status').addEventListener('change', () => scheduleFilter());
    $('tx-account').addEventListener('input', () => scheduleFilter(300));
    $('tx-clear').addEventListener('click', () => {
        $('tx-status').value = 'ALL'; $('tx-account').value = ''; scheduleFilter();
    });
    async function navigateLedger(delta) {
        if (ledgerNavigating || acting) return;
        const initiator = document.activeElement;
        ledgerNavigating = true;
        renderTransactions();
        try {
            if (refreshing) await refreshing;
            const target = ledgerPage + delta;
            if (!filterPending && target >= 0 && target < ledgerTotalPages) await refresh(target);
        } finally {
            ledgerNavigating = false; renderTransactions();
            if (document.activeElement === document.body) {
                OfflinePay.ledgerFocusTarget(initiator, $('tx-prev'), $('tx-next'))?.focus({ preventScroll: true });
            }
        }
    }
    $('tx-prev').addEventListener('click', () => navigateLedger(-1));
    $('tx-next').addEventListener('click', () => navigateLedger(1));
    const riskPreview = OfflinePay.createRiskPreview({
        readDraft: () => ({ senderVpa: $('senderVpa').value, receiverVpa: $('receiverVpa').value, amount: $('amount').value }),
        render: state => {
            const output = $('risk-result');
            output.dataset.state = state.status;
            output.setAttribute('aria-busy', String(state.status === 'loading'));
            output.replaceChildren(element('p', state.message));
            if (state.status === 'available') {
                const a = state.assessment;
                output.append(element('strong', `Model risk score: ${(a.score * 100).toFixed(1)}%`));
                const meter = element('div', undefined, 'meter');
                meter.setAttribute('aria-hidden', 'true');
                const fill = element('i');
                fill.style.width = `${Math.min(100, Math.max(0, a.score * 100))}%`;
                meter.append(fill, element('b'));
                const scale = element('div', undefined, 'meter-scale');
                scale.setAttribute('aria-hidden', 'true');
                scale.append(element('span', '0%'), element('span', 'threshold 50%'), element('span', '100%'));
                output.append(meter, scale);
                output.append(element('p', `Category: ${a.category === 'ELEVATED' ? 'Elevated' : 'Below model threshold (not a safety guarantee)'} · threshold 50%`));
                output.append(element('p', `Preview inputs: amount ${OfflinePay.money(state.features.amount)}, balance ${OfflinePay.money(state.balanceAtPreview)}, amount/balance ratio ${Number(state.features.balanceRatio).toFixed(4)}, prior sends in 60 seconds ${state.features.recentCount}.`));
                output.append(element('p', `Model ${a.modelVersion} · ${new Date(state.previewedAt).toLocaleTimeString()} · Snapshot only; balances and frequency can change.`, 'small'));
            }
        }
    });
    window.previewRisk = () => { if (!acting) return riskPreview.preview(); };
    ['senderVpa', 'receiverVpa', 'amount'].forEach(id => $(id).addEventListener('input', riskPreview.invalidate));
    function log(message) {
        $('log').textContent = (`[${new Date().toLocaleTimeString()}] ${message}\n` + $('log').textContent).slice(0, 12000);
    }
    function toast(message, tone = 'info') {
        const host = $('toasts');
        const note = element('div', message, `toast toast-${tone}`);
        host.append(note);
        while (host.children.length > 4) host.firstElementChild.remove();
        setTimeout(() => note.remove(), 6000);
    }
    // Highlights where the payment is in the flow: steps 1-3 in the panel, 1-4 in the guide strip.
    function setStage(next, done = next - 1) {
        document.querySelectorAll('.step[data-stage]').forEach(step =>
            step.classList.toggle('next', Number(step.dataset.stage) === next));
        document.querySelectorAll('#guide-steps li').forEach(item => {
            const stage = Number(item.dataset.stage);
            item.classList.toggle('done', stage <= done);
            item.classList.toggle('active', stage === next);
        });
    }
    const pause = ms => new Promise(resolve => setTimeout(resolve, ms));
    function status(message, error = false) {
        $('connection-status').textContent = message;
        $('connection-status').className = error ? 'error' : 'small';
    }
    function renderTable(selector, rows, columns, emptyMessage = 'No records yet.', onRow = null) {
        const body = document.querySelector(selector);
        body.replaceChildren();
        if (!rows.length) {
            const row = element('tr');
            const cell = element('td', emptyMessage);
            cell.colSpan = columns.length;
            row.append(cell); body.append(row); return;
        }
        rows.forEach((values, index) => {
            const row = element('tr');
            values.forEach((value, column) => {
                const cell = element('td');
                if (typeof value === 'number' && column > 0 || /^₹/.test(String(value))) cell.className = 'num';
                if (STATUS_LABELS.has(value)) {
                    cell.append(element('span', value, `status status-${value}`));
                } else if (column === 0 && onRow) {
                    const button = element('button', value, 'secondary');
                    button.type = 'button';
                    button.dataset.transactionId = String(value);
                    button.setAttribute('aria-label', `View details for transaction ${value}`);
                    button.addEventListener('click', () => onRow(index, button));
                    cell.append(button);
                } else cell.textContent = String(value);
                row.append(cell);
            });
            body.append(row);
        });
    }
    const renderDevices = OfflinePay.createDeviceRenderer(document, $('devices'), (device, field, title) => action(async () => {
        await OfflinePay.request(`/api/mesh/nodes/${encodeURIComponent(device.deviceId)}`, {
            method: 'PUT', headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(OfflinePay.nodeUpdate(device, field))
        });
        log(`${device.deviceId}: ${title}`);
    }));
    let topologyKey = null;
    function renderTopology(mesh) {
        const model = OfflinePay.topologyModel(mesh);
        const key = JSON.stringify(model);
        if (key === topologyKey) return;
        topologyKey = key;
        const host = $('topology');
        const children = [element('p', model.message)];
        if (model.nodes.length) {
            const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
            svg.setAttribute('id', 'topology-graph');
            svg.setAttribute('viewBox', '0 0 640 340');
            svg.setAttribute('aria-hidden', 'true');
            const centerX = 320, centerY = 165, radiusX = 235, radiusY = 100, nodeRadius = 24;
            const point = new Map(model.nodes.map((node, index) => [node.deviceId, {
                x: centerX + radiusX * Math.cos(2 * Math.PI * index / model.nodes.length - Math.PI / 2),
                y: centerY + radiusY * Math.sin(2 * Math.PI * index / model.nodes.length - Math.PI / 2)
            }]));
            const shape = (tag, attributes, parent = svg) => {
                const item = document.createElementNS('http://www.w3.org/2000/svg', tag);
                Object.entries(attributes).forEach(([name, value]) => item.setAttribute(name, String(value)));
                parent.append(item); return item;
            };
            const defs = shape('defs', {});
            const head = shape('marker', { id: 'topo-arrow', viewBox: '0 0 10 10', refX: 9, refY: 5,
                markerWidth: 7, markerHeight: 7, orient: 'auto-start-reverse' }, defs);
            shape('path', { d: 'M0 0 L10 5 L0 10 z', class: 'topo-head' }, head);
            // Each observed copy is drawn from source to destination edge, nudged sideways so that
            // copies in opposite directions between the same pair do not overlap.
            model.links.forEach(link => {
                const from = point.get(link.from), to = point.get(link.to);
                const dx = to.x - from.x, dy = to.y - from.y, length = Math.hypot(dx, dy) || 1;
                const ux = dx / length, uy = dy / length, nx = -uy * 5, ny = ux * 5;
                shape('line', { x1: from.x + ux * nodeRadius + nx, y1: from.y + uy * nodeRadius + ny,
                    x2: to.x - ux * (nodeRadius + 4) + nx, y2: to.y - uy * (nodeRadius + 4) + ny,
                    class: 'topo-link', 'stroke-width': Math.min(1.5 + link.count, 4),
                    'marker-end': 'url(#topo-arrow)' });
            });
            model.nodes.forEach(node => {
                const { x, y } = point.get(node.deviceId);
                shape('circle', { cx: x, cy: y, r: nodeRadius,
                    class: node.connected ? 'topo-node' : 'topo-node down' });
                shape('text', { x, y: y + 5, 'text-anchor': 'middle', class: 'topo-count' }).textContent =
                    String(node.packetCount);
                shape('text', { x, y: y + (y >= centerY ? 44 : -34), 'text-anchor': 'middle' })
                    .textContent = node.deviceId;
                if (node.hasInternet) {
                    const side = x >= centerX ? 1 : -1;
                    const badgeX = side > 0 ? x + nodeRadius + 5 : x - nodeRadius - 35;
                    shape('rect', { x: badgeX, y: y - 8, width: 30, height: 16, rx: 3, class: 'topo-bridge' });
                    shape('text', { x: badgeX + 15, y: y + 4, 'text-anchor': 'middle' }).textContent = 'net';
                }
            });
            children.push(svg);
            const legend = element('p', 'Number in a node: packets it holds. "net": bridge internet enabled. Dashed grey node: disconnected. Arrow: a packet copy made from one node to another in the last round.', 'topo-legend');
            children.push(legend);
            const list = element('ul');
            model.nodes.forEach(node => list.append(element('li', `${node.deviceId}: ${node.connected ? 'Connected' : 'Disconnected from forwarding'}; ${node.hasInternet ? 'bridge internet enabled' : 'no bridge internet'}; ${node.packetCount} packet(s) held.`)));
            children.push(list);
            if (model.links.length) {
                const transfers = element('ul');
                transfers.id = 'topology-transfers';
                model.links.forEach(link => transfers.append(element('li', `${link.from} → ${link.to}: ${link.count} observed packet transfer(s) in the last round.`)));
                children.push(transfers);
            }
        }
        host.replaceChildren(...children);
        host.setAttribute('aria-busy', 'false');
    }
    function refresh(requestedPage = ledgerPage) {
        if (refreshing) return refreshing;
        refreshing = (async () => {
            try {
                const selectedStatus = $('tx-status').value;
                const selectedAccount = $('tx-account').value.trim();
                const [mesh, accounts, transactions, dashboard] = await Promise.all(
                    ['/api/mesh/state', '/api/accounts', OfflinePay.ledgerQuery(requestedPage, selectedStatus, selectedAccount), '/api/dashboard'].map(path => OfflinePay.request(path)));
                const cards = OfflinePay.summary(dashboard).map(([label, value]) => {
                    const card = element('div', undefined, 'card metric');
                    const tone = OfflinePay.metricTone(label, value);
                    if (tone) card.dataset.tone = tone;
                    card.append(element('span', label, 'small'), element('strong', value)); return card;
                });
                $('summary').replaceChildren(...cards);
                renderDevices(mesh.devices);
                renderTopology(mesh);
                $('cacheInfo').textContent = `Replay cache: ${mesh.idempotencyCacheSize} · Relay rounds: ${dashboard.journal.rounds}`;
                renderTable('#accounts-table tbody', accounts.map(a => [a.vpa, a.holderName, OfflinePay.money(a.balance)]), [1, 2, 3]);
                if (selectedStatus === $('tx-status').value && selectedAccount === $('tx-account').value.trim()) {
                    latestTransactions = transactions.items;
                    ledgerPage = transactions.page;
                    ledgerTotalPages = transactions.totalPages;
                    ledgerTotalItems = transactions.totalItems;
                    filterPending = false;
                    renderTransactions();
                }
                $('attempts').replaceChildren(...(dashboard.journal.events.length
                    ? dashboard.journal.events.map(e => {
                        const row = element('div');
                        row.append(element('span', new Date(e.time).toLocaleTimeString()),
                            element('span', e.outcome, `status status-${e.outcome}`),
                            element('span', e.packetId), element('span', e.bridge),
                            element('span', `hops ${e.hops}`));
                        if (e.reason) row.append(element('span', e.reason, 'small'));
                        return row;
                    })
                    : [element('p', 'No bridge delivery attempts yet.', 'small')]));
                status(`Backend updated at ${new Date().toLocaleTimeString()}`);
            } catch (error) {
                status(`Refresh failed: ${error.message}. Displayed data may be stale.`, true);
                if (filterPending) $('tx-count').textContent = `Ledger filter request failed: ${error.message}. Previous results remain visible.`;
            } finally { refreshing = null; }
        })();
        return refreshing;
    }
    // Theme: system setting by default; the toggle stores an explicit choice for this browser.
    const darkQuery = window.matchMedia('(prefers-color-scheme: dark)');
    const isDark = () => (document.documentElement.dataset.theme || (darkQuery.matches ? 'dark' : 'light')) === 'dark';
    function updateThemeToggle() {
        $('theme-toggle').textContent = isDark() ? 'Light mode' : 'Dark mode';
        $('theme-toggle').setAttribute('aria-pressed', String(isDark()));
    }
    $('theme-toggle').addEventListener('click', () => {
        const next = isDark() ? 'light' : 'dark';
        document.documentElement.dataset.theme = next;
        try { localStorage.setItem('offlinepay-theme', next); } catch (error) { /* choice lasts for this page only */ }
        updateThemeToggle();
    });
    darkQuery.addEventListener('change', updateThemeToggle);
    updateThemeToggle();
    let authRequired = false;
    function updateOperatorUi() {
        $('operator-button').hidden = !authRequired;
        $('operator-state').hidden = !authRequired;
        if (!authRequired) { document.body.classList.remove('read-only'); $('readonly-banner').hidden = true; return; }
        const signedIn = OfflinePay.hasOperator();
        document.body.classList.toggle('read-only', !signedIn);
        $('readonly-banner').hidden = signedIn;
        $('operator-state').textContent = signedIn ? 'Operator signed in' : 'Read-only view';
        $('operator-button').textContent = signedIn ? 'Sign out' : 'Operator sign-in';
    }
    function openSignIn(message) {
        $('operator-error').textContent = message || '';
        $('operator-password').value = '';
        if (!$('operator-dialog').open) $('operator-dialog').showModal();
        $('operator-password').focus();
    }
    $('operator-button').addEventListener('click', () => {
        if (OfflinePay.hasOperator()) { OfflinePay.clearOperator(); updateOperatorUi(); status('Signed out of operator mode.'); }
        else openSignIn('');
    });
    $('readonly-signin').addEventListener('click', () => openSignIn(''));
    $('operator-cancel').addEventListener('click', () => $('operator-dialog').close());
    $('operator-form').addEventListener('submit', async event => {
        event.preventDefault();
        const password = $('operator-password').value;
        $('operator-password').value = '';
        if (!password) { $('operator-error').textContent = 'Enter the operator password.'; return; }
        OfflinePay.setOperator(password);
        try {
            await OfflinePay.request('/api/auth/session');
            $('operator-dialog').close();
            updateOperatorUi();
            status('Operator signed in. Simulation actions are enabled.');
            toast('Signed in as operator. Simulation actions are enabled.', 'ok');
        } catch (error) {
            OfflinePay.clearOperator();
            updateOperatorUi();
            $('operator-error').textContent = [401, 403, 429].includes(error.status)
                ? error.message : `Sign-in failed: ${error.message}`;
            $('operator-password').focus();
        }
    });
    async function action(work) {
        if (acting) return;
        if (authRequired && !OfflinePay.hasOperator()) {
            openSignIn('Simulation actions are limited to the operator. Sign in to continue.');
            return;
        }
        const initiator = document.activeElement;
        acting = true;
        riskPreview.invalidate();
        document.querySelectorAll('button').forEach(b => b.disabled = true);
        try {
            if (refreshing) await refreshing;
            document.querySelectorAll('button').forEach(b => b.disabled = true);
            status('Applying simulation action…');
            await work();
            await refresh();
        } catch (error) {
            status(error.message, true); log(`Failed: ${error.message}`);
            if (error.status !== 401) toast(error.message, 'bad');
            if (error.status === 401) {
                OfflinePay.clearOperator(); updateOperatorUi();
                openSignIn('Your operator sign-in was not accepted or has expired. Sign in again.');
            }
        }
        finally {
            acting = false; document.querySelectorAll('button').forEach(b => b.disabled = false);
            if (document.activeElement === document.body && initiator?.isConnected) initiator.focus({ preventScroll: true });
        }
    }
    async function sendStep() {
        const result = await OfflinePay.request('/api/demo/send', {
            method: 'POST', headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ senderVpa: $('senderVpa').value, receiverVpa: $('receiverVpa').value,
                amount: Number($('amount').value), pin: $('pin').value, ttl: 5, startDevice: 'phone-alice' })
        });
        log(`Signed packet ${result.packetId.slice(0, 8)} injected at ${result.injectedAt}. Awaiting delivery.`);
        setStage(2);
        return result;
    }
    async function gossipStep() {
        const result = await OfflinePay.request('/api/mesh/gossip', { method: 'POST' });
        log(`Relay round: ${result.transfers} transfers.`);
        setStage(3);
        return result;
    }
    async function flushStep() {
        const result = await OfflinePay.request('/api/mesh/flush', { method: 'POST' });
        log(`${result.uploadsAttempted} bridge upload attempts.`);
        result.results.forEach(r => log(`${r.packetId}: ${r.outcome}${r.reason ? ' (' + r.reason + ')' : ''}`));
        const outcome = OfflinePay.flushOutcome(result);
        toast(outcome.message, outcome.tone);
        if (outcome.queued) setStage(4); // uploaded, not settled yet
        else setStage(outcome.tone === 'ok' ? 5 : 1, outcome.tone === 'ok' ? 4 : 0);
        return outcome;
    }
    window.sendPacket = () => action(async () => {
        await sendStep();
        toast('Packet signed, encrypted and injected at phone-alice. Next: run a gossip round.');
    });
    window.gossip = () => action(gossipStep);
    window.flushBridges = () => action(flushStep);
    window.resetMesh = () => action(async () => {
        const result = await OfflinePay.request('/api/mesh/reset', { method: 'POST' }); log(result.status);
        setStage(1);
        toast('Queued mesh packets cleared. Balances and the ledger are unchanged.');
    });
    // Guided run: the same three operator actions in order, with the flow highlighted as it goes.
    window.runDemo = () => action(async () => {
        const say = message => { $('demo-status').textContent = message; };
        try {
            setStage(1);
            say('Step 1 of 3: signing and encrypting the payment…');
            await sendStep(); await refresh(); await pause(700);
            say('Step 2 of 3: phones relay the packet…');
            await gossipStep(); await refresh(); await pause(700);
            say('Step 3 of 3: the bridge phone uploads for settlement…');
            const outcome = await flushStep();
            say(outcome.message);
        } catch (error) {
            say('The demo run stopped. See the message above.');
            throw error;
        }
    });
    window.refreshDashboard = () => refresh();
    OfflinePay.request('/api/auth/status').then(result => { authRequired = result.authRequired === true; updateOperatorUi(); })
        .catch(() => { updateOperatorUi(); });
    updateOperatorUi();
    setStage(1);
    refresh();
    setInterval(() => { if (!acting && !ledgerNavigating && !filterPending && !$('tx-detail').open && !$('operator-dialog').open) refresh(); }, 3000);
}
