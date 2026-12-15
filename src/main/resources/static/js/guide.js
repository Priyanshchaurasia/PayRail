// Everything that explains PayRail to the person using it: the Guide tab, the
// "What just happened" card, and the Inspect drawer. Loaded before dashboard.js.
const PayRailGuide = (() => {
  const { api, money, toPaise, dateTime, esc, badge } = PayRail;
  const $ = (id) => document.getElementById(id);
  let feeBps = null;

  // ---------- "What just happened" card ----------
  let watchTimer = null;

  /** points are HTML strings, so callers must esc() any data they put in them. */
  function explain({ title, points, inspectId }) {
    $('explain').innerHTML = `
      <div class="explain-head"><h2>${esc(title)}</h2>
        <button class="btn secondary small" type="button" data-explain-close>Got it</button></div>
      <ol>${points.map((p) => `<li>${p}</li>`).join('')}</ol>
      ${inspectId ? `<button class="btn secondary small" type="button" data-inspect="${esc(inspectId)}">See the actual records</button>` : ''}`;
    $('explain').classList.remove('hidden');
    $('explain').scrollIntoView({ behavior: 'smooth', block: 'nearest' });
  }

  function hideExplain() {
    clearInterval(watchTimer);
    $('explain').classList.add('hidden');
  }

  /** Explains a new payment, then updates the card by itself once the customer has paid. */
  function explainNewPayment(payment, onChange) {
    clearInterval(watchTimer);
    explain({
      title: `What just happened: you created a ${money(payment.amount)} payment`,
      inspectId: payment.id,
      points: [
        `PayRail saved one new payment with status ${badge('CREATED')}.`,
        'Your balance has <strong>not</strong> changed. Creating a payment only asks for money.',
        'The checkout page opened in a new tab. That is what your customer would see.',
        '<strong>Next:</strong> pay there with the test card <code>4111 1111 1111 1111</code>. This card will update by itself.',
      ],
    });
    const started = Date.now();
    const timer = setInterval(async () => {
      if (Date.now() - started > 10 * 60 * 1000) {
        clearInterval(timer);
        return;
      }
      const now = await api('/payments/' + payment.id).catch(() => null);
      if (timer !== watchTimer || $('explain').classList.contains('hidden')) return;
      if (!now || now.status === 'CREATED' || now.status === 'PROCESSING') return;
      clearInterval(timer);
      watchTimer = null;
      explainPaid(now);
      onChange();
    }, 2000);
    watchTimer = timer;
  }

  function explainPaid(p) {
    const bank = p.acquirer ? `Bank ${esc(p.acquirer)}` : 'the bank';
    explain(p.capturedAt ? {
      title: `What just happened: the customer paid ${money(p.amount)}`,
      inspectId: p.id,
      points: [
        `PayRail sent the payment to ${bank}, which approved it.`,
        `The status changed from ${badge('CREATED')} to ${badge('SUCCEEDED')}.`,
        `Your balance went up by <strong>${esc(money(p.amount - p.feeAmount))}</strong>: ${esc(money(p.amount))} minus PayRail's ${esc(money(p.feeAmount))} fee.`,
        'A <code>payment.succeeded</code> message was queued for your server (see the Webhooks tab).',
      ],
    } : {
      title: `What just happened: the ${money(p.amount)} payment failed`,
      inspectId: p.id,
      points: [
        `The payment did not go through: ${esc(p.failureReason || 'no reason given')}.`,
        `The status changed from ${badge('CREATED')} to ${badge('FAILED')}. That is final; to try again, create a new payment.`,
        'No money moved, so your balance did not change.',
        'A <code>payment.failed</code> message was queued for your server (see the Webhooks tab).',
      ],
    });
  }

  function explainRefund(refund) {
    clearInterval(watchTimer);
    explain({
      title: `What just happened: you refunded ${money(refund.amount)}`,
      inspectId: refund.paymentId,
      points: [
        `${esc(money(refund.amount))} goes back to the customer, and your balance went down by the same amount.`,
        'PayRail keeps its original fee, as most payment gateways do.',
        `The payment is now ${badge('PARTIALLY_REFUNDED')} or, if nothing is left to refund, ${badge('REFUNDED')}.`,
        'A <code>refund.succeeded</code> message was queued for your server.',
      ],
    });
  }

  // ---------- fee preview under the "Create a test payment" form ----------
  function updateFeePreview() {
    const amount = toPaise($('amount').value);
    if (feeBps === null || !(amount > 0)) {
      $('fee-preview').textContent = '';
      return;
    }
    const fee = Math.floor((amount * feeBps) / 10000); // same rounding as PaymentService.feeFor
    $('fee-preview').textContent = `If the customer pays ${money(amount)}: ${money(amount - fee)} is added to your balance and ${money(fee)} is PayRail's ${feeBps / 100}% fee.`;
  }

  function setMerchant(merchant) {
    feeBps = merchant.feeBps;
    updateFeePreview();
  }

  // ---------- Inspect drawer ----------
  let traceId = null;
  let traceTimer = null;
  let openedFrom = null;

  function accountName(code) {
    if (code === 'PLATFORM_BANK') return "PayRail's bank account";
    if (code === 'PLATFORM_FEES') return "PayRail's fee income";
    return 'Your balance';
  }

  function ledgerTable(posting) {
    const cell = (e, side) => (e.direction === side ? esc(money(e.amount)) : '');
    return `<div class="table-wrap"><table class="ledger">
      <thead><tr><th>Account</th><th class="num">Debit</th><th class="num">Credit</th></tr></thead>
      <tbody>${posting.entries.map((e) => `<tr><td>${esc(accountName(e.account))}<div class="muted mono">${esc(e.account.split(':')[0])}</div></td>
        <td class="num">${cell(e, 'DEBIT')}</td><td class="num">${cell(e, 'CREDIT')}</td></tr>`).join('')}</tbody>
      <tfoot><tr><td>Total ${posting.totalDebits === posting.totalCredits ? '(balanced)' : '(NOT balanced)'}</td>
        <td class="num">${esc(money(posting.totalDebits))}</td><td class="num">${esc(money(posting.totalCredits))}</td></tr></tfoot>
    </table></div>`;
  }

  function webhookStep(event) {
    if (!event) return null;
    const noUrl = event.lastError === 'No webhook URL configured';
    const text = {
      DELIVERED: `Your server received it on attempt ${event.attempts}.`,
      PENDING: event.attempts
        ? `Attempt ${event.attempts} failed (${esc(event.lastError)}). PayRail will try again by itself.`
        : 'Queued. It is sent within a few seconds.',
      FAILED: noUrl
        ? 'Not sent, because you have not set a webhook URL yet. That is fine for a demo; add one in the Webhooks tab.'
        : `PayRail gave up after ${event.attempts} attempts (${esc(event.lastError)}).`,
    }[event.status];
    const bad = event.status === 'FAILED' && !noUrl;
    return {
      title: 'Message for your server', tone: bad ? 'bad' : '', table: 'webhook_events', at: event.createdAt,
      html: `<p><code>${esc(event.type)}</code> ${noUrl ? '' : badge(event.status)}</p><p>${text}</p>`,
    };
  }

  function attemptText(a, isLast) {
    if (a.outcome === 'APPROVED') return 'approved it';
    if (a.outcome === 'DECLINED') return `declined it (${esc(a.error)}). That is a final answer, so no other bank was tried`;
    return `did not answer (${esc(a.error || 'technical error')})${isLast ? '' : ', so PayRail moved on to the next bank'}`;
  }

  function traceSteps(t) {
    const p = t.payment;
    const posting = (id) => t.ledger.find((l) => l.referenceId === id);
    const event = (id) => t.webhooks.find((w) => w.subjectId === id);
    const steps = [{
      title: 'Payment created', table: 'payments, idempotency_keys', at: p.createdAt,
      html: `<p>A ${esc(money(p.amount))} payment was saved with status ${badge('CREATED')}. No money moved.</p>
        ${t.idempotencyKey ? `<p>Idempotency key: <code class="break">${esc(t.idempotencyKey)}</code><br>If the same request is sent again with this key, PayRail returns this payment instead of making a second one.</p>` : ''}`,
    }];
    if (p.status === 'CREATED') {
      steps.push({
        title: 'Waiting for the customer', tone: 'wait',
        html: `<p>Nothing else has changed yet. <a href="${esc(p.checkoutUrl)}" target="_blank" rel="noopener">Open the checkout page</a> and pay to see the next steps appear here.</p>`,
      });
      return steps;
    }
    if (t.attempts.length) {
      const last = t.attempts.length - 1;
      steps.push({
        title: last > 0 ? `Sent to ${t.attempts.length} banks` : 'Sent to a bank',
        table: 'payment_attempts', at: t.attempts[0].createdAt,
        html: `<ul>${t.attempts.map((a, i) => `<li><strong>Bank ${esc(a.acquirer)}</strong> ${attemptText(a, i === last)} <span class="muted">(${a.latencyMs} ms)</span></li>`).join('')}</ul>`,
      });
    }
    const paid = Boolean(p.capturedAt);
    steps.push({
      title: paid ? 'Payment succeeded' : 'Payment failed', tone: paid ? 'ok' : 'bad', table: 'payments',
      at: p.capturedAt || (t.attempts.length ? t.attempts[t.attempts.length - 1].createdAt : null),
      html: `<p>${badge('CREATED')} → ${badge('PROCESSING')} → ${badge(paid ? 'SUCCEEDED' : 'FAILED')}</p>
        ${paid
          ? `<p>Paid by ${esc(p.method)}. Bank reference: <code class="break">${esc(p.bankReference)}</code><br>Reconciliation uses this reference to find the payment in the bank's file.</p>`
          : `<p>${esc(p.failureReason)}</p>`}`,
    });
    const capture = posting(p.id);
    steps.push(capture
      ? { title: 'Money recorded in the ledger', table: 'ledger_transactions, ledger_entries', at: capture.createdAt,
          html: `<p>Every movement is written twice, and both columns must add up to the same total.</p>${ledgerTable(capture)}` }
      : { title: 'Ledger not touched',
          html: '<p>No money moved, so there is nothing to record and your balance is unchanged.</p>' });
    steps.push(webhookStep(event(p.id)));

    for (const r of t.refunds) {
      const back = posting(r.id);
      steps.push({
        title: `Refunded ${money(r.amount)}`, table: 'refunds, payments, ledger_entries', at: r.createdAt,
        html: `<p>The money goes back to the customer and comes out of your balance.</p>${back ? ledgerTable(back) : ''}`,
      });
      steps.push(webhookStep(event(r.id)));
    }
    return steps.filter(Boolean);
  }

  async function refreshTrace() {
    const id = traceId;
    const t = await api(`/payments/${id}/trace`);
    if (id !== traceId) return; // closed, or another payment was opened meanwhile
    $('trace-title').textContent = t.payment.description || 'Payment';
    $('trace-sub').innerHTML = `${esc(money(t.payment.amount))} ${badge(t.payment.status)} <span class="muted mono break">${esc(t.payment.id)}</span>`;
    $('trace-body').innerHTML = `<ol class="timeline">${traceSteps(t).map((s) => `<li class="${s.tone || ''}">
      <h3>${esc(s.title)}</h3>
      ${s.at ? `<div class="muted small">${esc(dateTime(s.at))}</div>` : ''}
      ${s.html}
      ${s.table ? `<div class="muted small">Saved in: <code>${esc(s.table)}</code></div>` : ''}
    </li>`).join('')}</ol>`;
    const unfinished = t.payment.status === 'CREATED' || t.webhooks.some((w) => w.status === 'PENDING');
    clearTimeout(traceTimer);
    if (unfinished) traceTimer = setTimeout(() => refreshTrace().catch(() => {}), 3000);
  }

  async function openTrace(id) {
    openedFrom = document.activeElement;
    traceId = id;
    $('trace-title').textContent = 'Loading…';
    $('trace-sub').textContent = '';
    $('trace-body').innerHTML = '';
    $('trace').classList.remove('hidden');
    $('trace-close').focus();
    try {
      await refreshTrace();
    } catch (e) {
      $('trace-title').textContent = 'Could not load this payment';
      $('trace-body').textContent = e.message;
    }
  }

  function closeTrace() {
    clearTimeout(traceTimer);
    traceId = null;
    $('trace').classList.add('hidden');
    if (openedFrom) openedFrom.focus();
  }

  $('trace-close').onclick = closeTrace;
  $('trace').addEventListener('click', (ev) => { if (ev.target === $('trace')) closeTrace(); });
  document.addEventListener('keydown', (ev) => {
    if (!traceId) return;
    if (ev.key === 'Escape') closeTrace();
    if (ev.key === 'Tab') { // keep keyboard focus inside the open drawer
      const items = [...$('trace').querySelectorAll('button, a[href]')];
      const first = items[0];
      const last = items[items.length - 1];
      if (document.activeElement === (ev.shiftKey ? first : last)) {
        ev.preventDefault();
        (ev.shiftKey ? last : first).focus();
      }
    }
  });
  document.addEventListener('click', (ev) => {
    const inspect = ev.target.closest('[data-inspect]');
    if (inspect) openTrace(inspect.dataset.inspect);
    if (ev.target.closest('[data-explain-close]')) hideExplain();
    const go = ev.target.closest('[data-go]');
    if (go) document.querySelector(`.sidebar [data-view="${go.dataset.go}"]`).click();
  });
  $('amount').addEventListener('input', updateFeePreview);

  // ---------- Guide tab ----------
  // done(facts) ticks a step from real data. Steps without it can't be detected, so they never show a tick.
  const TOUR = [
    { title: 'Take a payment', go: 'overview', done: (f) => f.succeeded > 0,
      text: 'On Overview, press <strong>Create &amp; open checkout</strong>, then pay with <code>4111 1111 1111 1111</code>. Your balance goes up by the amount minus the fee.' },
    { title: 'See a payment fail', go: 'overview', done: (f) => f.failed > 0,
      text: 'Create another one and pay with <code>4000 0000 0000 0002</code>. The bank declines it and your balance stays the same.' },
    { title: 'Inspect what changed', go: 'payments',
      text: 'On Payments, press <strong>Inspect</strong> on any row. You see each step with the real records it saved, including the ledger.' },
    { title: 'Refund part of a payment', go: 'payments', done: (f) => f.refunded > 0,
      text: 'Press <strong>Refund</strong> and enter <code>100</code>. Your balance goes down by ₹100 and the payment shows as partially refunded.' },
    { title: 'Get notified on your server', go: 'webhooks', done: (f) => f.webhookSet,
      text: 'Copy your unique URL from <a href="https://webhook.site" target="_blank" rel="noopener">webhook.site</a>, save it on Webhooks, then make a payment. The message shows up there within seconds.' },
    { title: 'Check against the bank', go: 'reconciliation', done: (f) => f.reconciled,
      text: 'Make at least 3 successful payments today, download the sample bank file, choose it and press <strong>Reconcile</strong>. The file has three deliberate mistakes, and PayRail finds them.' },
    { title: 'Prove no money is lost', go: 'loadtest',
      text: 'Press <strong>Run load test</strong>. It sends hundreds of payments with deliberate duplicates, then checks the database. These payments are added to your account, so your balance will jump.' },
    { title: 'Break a bank on purpose', go: 'routing',
      text: 'While a load test runs, press <strong>Simulate outage</strong> on the busiest bank and watch payments move to the others. Press <strong>Reset banks</strong> when you finish.' },
  ];

  const BUTTONS = [
    ['Create & open checkout', 'Overview', "Saves a payment as CREATED and opens the customer's page.", 'No change'],
    ['Pay', 'Checkout page', 'Sends the payment to the best bank, then marks it SUCCEEDED or FAILED.', 'Up by the amount minus the fee, if it succeeds'],
    ['Refund', 'Payments', 'Sends some or all of the money back to the customer.', 'Down by the refund'],
    ['Inspect', 'Payments', 'Shows every record the payment created.', 'No change (only reads)'],
    ['Save', 'Webhooks', 'Stores the address PayRail sends messages to.', 'No change'],
    ['Retry now', 'Webhooks', 'Sends a missed message again.', 'No change'],
    ['Simulate outage', 'Smart routing', 'Turns off one pretend bank, for everyone using this server.', 'No change'],
    ['Run load test', 'Load test', 'Creates hundreds of test payments and refunds in your account.', 'Changes a lot'],
    ['Reconcile', 'Reconciliation', "Compares the bank's file with your payments and saves a report.", 'No change (only reports)'],
  ];

  const STATUSES = [
    ['CREATED', 'Waiting for the customer to pay.'],
    ['SUCCEEDED', 'Paid. The money is in your balance.'],
    ['FAILED', 'The bank said no, or no bank answered. No money moved.'],
    ['PARTIALLY_REFUNDED', 'Some of the money went back to the customer.'],
    ['REFUNDED', 'All of the money went back to the customer.'],
  ];

  async function loadGuide() {
    const count = (status) => api(`/payments?status=${status}&size=1`).then((r) => r.totalItems);
    const [paid, partial, full, failed, me, runs] = await Promise.all([
      count('SUCCEEDED'), count('PARTIALLY_REFUNDED'), count('REFUNDED'), count('FAILED'),
      api('/merchant/me'), api('/reconciliation/runs'),
    ]);
    const facts = { succeeded: paid + partial + full, refunded: partial + full, failed,
                    webhookSet: Boolean(me.webhookUrl), reconciled: runs.length > 0 };
    $('guide-tour').innerHTML = TOUR.map((s) => {
      const done = s.done && s.done(facts);
      return `<li class="${done ? 'done' : ''}">
        <div><h3>${esc(s.title)}${done ? ' <span class="badge SUCCEEDED">Done</span>' : ''}</h3><p>${s.text}</p></div>
        <button class="btn secondary small" type="button" data-go="${s.go}" aria-label="Open the page for: ${esc(s.title)}">Open</button></li>`;
    }).join('');
    $('guide-buttons').innerHTML = BUTTONS.map(([name, where, what, balance]) => `<tr>
      <td><strong>${esc(name)}</strong><div class="muted small">${esc(where)}</div></td><td>${esc(what)}</td><td>${esc(balance)}</td></tr>`).join('');
    $('guide-statuses').innerHTML = STATUSES.map(([s, text]) => `<tr><td>${badge(s)}</td><td>${esc(text)}</td></tr>`).join('');
  }

  return { hideExplain, explainNewPayment, explainRefund, setMerchant, loadGuide };
})();
