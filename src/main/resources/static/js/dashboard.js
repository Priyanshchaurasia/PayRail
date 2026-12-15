// Merchant dashboard. Every API call uses the JWT saved at login.
(() => {
  const { api, getToken, clearToken, money, toPaise, dateTime, esc, badge, showAlert } = PayRail;
  const $ = (id) => document.getElementById(id);

  if (!getToken()) {
    location.href = '/';
    return;
  }

  let me = null;
  let page = 0;

  // ---------- navigation ----------
  const loaders = { overview: loadOverview, payments: loadPayments, webhooks: loadWebhooks,
                    routing: () => PayRailRouting.startRouting(), loadtest: async () => {},
                    reconciliation: loadRuns, developers: loadDevelopers,
                    guide: PayRailGuide.loadGuide };

  function show(view) {
    document.querySelectorAll('[data-view]').forEach((b) => b.classList.toggle('active', b.dataset.view === view));
    document.querySelectorAll('[data-panel]').forEach((p) => p.classList.toggle('hidden', p.dataset.panel !== view));
    $('global-alert').classList.add('hidden');
    PayRailGuide.hideExplain();
    if (view !== 'routing') PayRailRouting.stopRouting();
    loaders[view]().catch(fail);
  }
  document.querySelectorAll('[data-view]').forEach((b) => (b.onclick = () => show(b.dataset.view)));

  const fail = (e) => showAlert($('global-alert'), 'error', e.message);
  const ok = (msg) => showAlert($('global-alert'), 'success', msg);

  $('logout').onclick = () => {
    clearToken();
    location.href = '/';
  };

  // ---------- payments table (shared by Overview and Payments) ----------
  function paymentsTable(items) {
    if (!items.length) return '<p class="muted">No payments yet. Create a test payment on the Overview page.</p>';
    return `<div class="table-wrap"><table>
      <thead><tr><th>Created</th><th>Description</th><th>Status</th><th>Method</th>
        <th class="num">Amount</th><th class="num">Fee</th><th class="num">Refunded</th><th></th></tr></thead>
      <tbody>${items.map((p) => `<tr>
        <td class="small">${esc(dateTime(p.createdAt))}</td>
        <td>${esc(p.description || '')}<div class="muted small mono">${esc(p.id.slice(0, 8))}…</div></td>
        <td>${badge(p.status)}${p.failureReason ? `<div class="muted small">${esc(p.failureReason)}</div>` : ''}</td>
        <td class="small">${esc(p.method || '—')}${p.acquirer ? `<div class="muted small">via Bank ${esc(p.acquirer)}</div>` : ''}</td>
        <td class="num">${esc(money(p.amount))}</td>
        <td class="num muted">${esc(money(p.feeAmount))}</td>
        <td class="num">${p.refundedAmount ? esc(money(p.refundedAmount)) : '—'}</td>
        <td><div class="actions">${actions(p)}
          <button class="btn secondary small" type="button" data-inspect="${esc(p.id)}">Inspect</button></div></td>
      </tr>`).join('')}</tbody></table></div>`;
  }

  function actions(p) {
    if (p.status === 'CREATED') {
      return `<a class="btn secondary small" href="${esc(p.checkoutUrl)}" target="_blank" rel="noopener">Checkout</a>`;
    }
    if (p.status === 'SUCCEEDED' || p.status === 'PARTIALLY_REFUNDED') {
      return `<button class="btn secondary small" data-refund="${esc(p.id)}"
                data-left="${p.amount - p.refundedAmount}">Refund</button>`;
    }
    return '';
  }

  // One click handler for every Refund button on the page.
  document.addEventListener('click', async (ev) => {
    const btn = ev.target.closest('[data-refund]');
    if (!btn) return;
    const left = Number(btn.dataset.left);
    const input = prompt(`Refund amount in ₹ (up to ${money(left)}). Leave empty to refund everything left.`, '');
    if (input === null) return;
    const body = input.trim() === '' ? {} : { amount: toPaise(input) };
    btn.disabled = true;
    try {
      const refund = await api(`/payments/${btn.dataset.refund}/refunds`, {
        method: 'POST', body, headers: { 'Idempotency-Key': crypto.randomUUID() },
      });
      PayRailGuide.explainRefund(refund);
      const visible = document.querySelector('[data-panel]:not(.hidden)').dataset.panel;
      loaders[visible]();
    } catch (e) {
      fail(e);
      btn.disabled = false;
    }
  });

  // ---------- overview ----------
  async function loadOverview() {
    const count = (status) => api(`/payments?status=${status}&size=1`).then((r) => r.totalItems);
    const [balance, recent, succeeded, partial, refunded, failed] = await Promise.all([
      api('/ledger/balance'),
      api('/payments?size=5'),
      count('SUCCEEDED'), count('PARTIALLY_REFUNDED'), count('REFUNDED'),
      api('/payments?status=FAILED&size=1'),
    ]);
    $('stat-balance').textContent = money(balance.balance);
    $('stat-succeeded').textContent = succeeded + partial + refunded; // every captured payment, even if later refunded
    $('stat-failed').textContent = failed.totalItems;
    $('recent-table').innerHTML = paymentsTable(recent.items);
    $('new-here').classList.toggle('hidden', recent.totalItems > 0);
  }

  $('create-form').onsubmit = async (ev) => {
    ev.preventDefault();
    const btn = ev.target.querySelector('button');
    btn.disabled = true;
    // Open the tab now (browsers block popups opened after an await).
    const tab = window.open('about:blank', '_blank');
    try {
      const payment = await api('/payments', {
        method: 'POST',
        headers: { 'Idempotency-Key': crypto.randomUUID() },
        body: { amount: toPaise($('amount').value), description: $('desc').value },
      });
      if (tab) tab.location.href = payment.checkoutUrl;
      else location.href = payment.checkoutUrl;
      PayRailGuide.explainNewPayment(payment, () => loadOverview().catch(fail));
      loadOverview();
    } catch (e) {
      if (tab) tab.close();
      fail(e);
    } finally {
      btn.disabled = false;
    }
  };

  // ---------- payments ----------
  async function loadPayments() {
    const status = $('status-filter').value;
    const res = await api(`/payments?page=${page}&size=20${status ? '&status=' + status : ''}`);
    $('payments-table').innerHTML = paymentsTable(res.items);
    $('page-info').textContent = `Page ${res.page + 1} of ${Math.max(res.totalPages, 1)} · ${res.totalItems} payments`;
    $('prev-page').disabled = res.page === 0;
    $('next-page').disabled = res.page + 1 >= res.totalPages;
  }
  $('status-filter').onchange = () => { page = 0; loadPayments().catch(fail); };
  $('prev-page').onclick = () => { page = Math.max(0, page - 1); loadPayments().catch(fail); };
  $('next-page').onclick = () => { page += 1; loadPayments().catch(fail); };

  // ---------- webhooks ----------
  async function loadWebhooks() {
    me = await api('/merchant/me');
    $('webhook-url').value = me.webhookUrl || '';
    $('webhook-secret').textContent = me.webhookSecret;
    await loadEvents();
  }

  async function loadEvents() {
    const events = await api('/webhooks/events');
    $('events-table').innerHTML = !events.length
      ? '<p class="muted">No events yet. They appear here when payments succeed, fail or are refunded.</p>'
      : `<div class="table-wrap"><table><thead><tr><th>Created</th><th>Event</th><th>Status</th><th class="num">Attempts</th><th>Last error</th><th></th></tr></thead>
         <tbody>${events.map((e) => `<tr>
           <td class="small">${esc(dateTime(e.createdAt))}</td>
           <td class="mono">${esc(e.type)}</td>
           <td>${badge(e.status)}</td>
           <td class="num">${e.attempts}</td>
           <td class="small muted">${esc(e.lastError || '')}</td>
           <td class="num">${e.status !== 'DELIVERED' ? `<button class="btn secondary small" data-retry="${esc(e.id)}">Retry now</button>` : ''}</td>
         </tr>`).join('')}</tbody></table></div>`;
  }

  $('refresh-events').onclick = () => loadEvents().catch(fail);
  $('events-table').addEventListener('click', async (ev) => {
    const btn = ev.target.closest('[data-retry]');
    if (!btn) return;
    try {
      await api(`/webhooks/events/${btn.dataset.retry}/retry`, { method: 'POST' });
      ok('Queued for delivery. It will be sent within a few seconds.');
      setTimeout(() => loadEvents().catch(fail), 3000);
    } catch (e) { fail(e); }
  });

  $('webhook-form').onsubmit = async (ev) => {
    ev.preventDefault();
    try {
      me = await api('/merchant/webhook', { method: 'PUT', body: { url: $('webhook-url').value } });
      ok(me.webhookUrl ? 'Webhook URL saved. New payments and refunds will be announced there. Nothing else changed.'
        : 'Webhook removed. PayRail will no longer send messages.');
    } catch (e) { fail(e); }
  };

  // ---------- reconciliation ----------
  $('recon-date').value = new Date().toISOString().slice(0, 10);

  async function loadRuns() {
    const runs = await api('/reconciliation/runs');
    $('runs-table').innerHTML = !runs.length
      ? '<p class="muted">No runs yet.</p>'
      : `<div class="table-wrap"><table><thead><tr><th>Run at</th><th>Settlement date</th><th>File</th><th class="num">Matched</th><th class="num">Problems</th><th></th></tr></thead>
         <tbody>${runs.map((r) => `<tr>
           <td class="small">${esc(dateTime(r.createdAt))}</td><td>${esc(r.settlementDate)}</td>
           <td class="small mono">${esc(r.fileName)}</td>
           <td class="num">${r.matchedCount}</td>
           <td class="num">${r.mismatchedCount ? `<strong style="color:var(--bad)">${r.mismatchedCount}</strong>` : '0'}</td>
           <td class="num"><button class="btn secondary small" data-run="${esc(r.id)}">View</button></td>
         </tr>`).join('')}</tbody></table></div>`;
  }

  function showRun(run) {
    const box = $('recon-result');
    box.innerHTML = `
      <div class="row" style="justify-content:space-between;align-items:center">
        <h2>Result for ${esc(run.settlementDate)}</h2>
        <span>${badge(run.mismatchedCount ? 'NEEDS_REVIEW' : 'ALL_MATCHED')}</span>
      </div>
      <p class="muted small">${run.totalRecords} records · ${run.matchedCount} matched · ${run.mismatchedCount} need attention</p>
      ${run.items.length ? `<div class="table-wrap"><table><thead><tr><th>Bank reference</th><th>Result</th>
        <th class="num">Bank amount</th><th class="num">Our amount</th><th class="num">Difference</th></tr></thead>
        <tbody>${run.items.map((i) => `<tr>
          <td class="mono">${esc(i.bankReference)}</td><td>${badge(i.result)}</td>
          <td class="num">${esc(money(i.bankAmount))}</td><td class="num">${esc(money(i.ledgerAmount))}</td>
          <td class="num">${i.bankAmount != null && i.ledgerAmount != null && i.bankAmount !== i.ledgerAmount
              ? esc(money(i.bankAmount - i.ledgerAmount)) : '—'}</td>
        </tr>`).join('')}</tbody></table></div>` : '<p class="muted">The file had no rows and nothing was captured that day.</p>'}`;
    box.classList.remove('hidden');
  }

  $('runs-table').addEventListener('click', async (ev) => {
    const btn = ev.target.closest('[data-run]');
    if (btn) showRun(await api(`/reconciliation/runs/${btn.dataset.run}`).catch(fail));
  });

  $('recon-form').onsubmit = async (ev) => {
    ev.preventDefault();
    const form = new FormData();
    form.append('file', $('recon-file').files[0]);
    try {
      const run = await api(`/reconciliation/runs?date=${$('recon-date').value}`, { method: 'POST', body: form });
      showRun(run);
      loadRuns();
    } catch (e) { fail(e); }
  };

  $('sample-link').onclick = async (ev) => {
    ev.preventDefault();
    try {
      const date = $('recon-date').value;
      const res = await api(`/reconciliation/sample-settlement?date=${date}`, { raw: true });
      const url = URL.createObjectURL(await res.blob());
      const a = Object.assign(document.createElement('a'), { href: url, download: `settlement-${date}.csv` });
      a.click();
      URL.revokeObjectURL(url);
    } catch (e) { fail(e); }
  };

  // ---------- developers ----------
  async function loadDevelopers() {
    me = me || await api('/merchant/me');
    $('key-prefix').textContent = me.apiKeyPrefix + '_••••••••••••••••••••••••••••••••';
    $('curl-example').textContent =
`curl -X POST ${location.origin}/api/v1/payments \\
  -H "Authorization: Bearer ${me.apiKeyPrefix}_<your secret>" \\
  -H "Idempotency-Key: order-1001" \\
  -H "Content-Type: application/json" \\
  -d '{"amount": 49900, "description": "Order #1001"}'`;
  }

  // ---------- start ----------
  api('/merchant/me').then((m) => {
    me = m;
    PayRailGuide.setMerchant(m);
    $('merchant-label').textContent = `${m.name} · ${m.email}`;
  }).catch(fail);
  show('overview');
})();
