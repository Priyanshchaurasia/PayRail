// Hosted checkout page: /checkout.html?payment=<id>
(() => {
  const { api, money, esc, showAlert } = PayRail;
  const $ = (id) => document.getElementById(id);
  const paymentId = new URLSearchParams(location.search).get('payment');
  let method = 'CARD';

  function showResult(view) {
    $('pay-section').classList.add('hidden');
    const ok = view.status === 'SUCCEEDED' || view.status === 'PARTIALLY_REFUNDED' || view.status === 'REFUNDED';
    $('result').innerHTML = ok
      ? `<div class="result-icon">✅</div><h2>Payment successful</h2>
         <p class="muted">${esc(money(view.amount))} paid to ${esc(view.merchantName)}.</p>`
      : `<div class="result-icon">❌</div><h2>Payment failed</h2>
         <p class="muted">${esc(view.failureReason || 'The payment could not be completed.')}</p>`;
    $('result').classList.remove('hidden');
    behindTheScenes(view, ok);
  }

  /** This page is public, so it says what happened without showing fees or ledger data. */
  function behindTheScenes(view, ok) {
    const bank = view.acquirer ? 'Bank ' + esc(view.acquirer) : 'a bank';
    const steps = ok
      ? [`PayRail sent the payment to ${bank}, which approved it.`,
         "The payment was recorded in the shop's books.",
         "A message was queued to tell the shop's server."]
      : [`PayRail sent the payment to ${bank}, but it did not go through.`,
         'No money moved.',
         "A message was queued to tell the shop's server."];
    $('behind').innerHTML = `<strong>Behind the scenes</strong>
      <ol style="margin:.4rem 0;padding-left:1.2rem">${steps.map((s) => `<li>${s}</li>`).join('')}</ol>
      <span class="muted">Are you the shop? Press Inspect on <a href="/dashboard.html">your dashboard</a> to see every record.</span>`;
    $('behind').classList.remove('hidden');
  }

  async function load() {
    if (!paymentId) {
      $('result').innerHTML = '<h2>Missing payment</h2><p class="muted">This checkout link is incomplete.</p>';
      $('result').classList.remove('hidden');
      return;
    }
    try {
      const view = await api('/checkout/' + encodeURIComponent(paymentId), { auth: false });
      $('merchant-name').textContent = view.merchantName;
      $('amount').textContent = money(view.amount);
      $('description').textContent = view.description || '';
      $('pay-btn').textContent = 'Pay ' + money(view.amount);
      if (view.status === 'CREATED') {
        $('pay-section').classList.remove('hidden');
      } else {
        showResult(view);
      }
    } catch (e) {
      $('result').innerHTML = `<h2>Payment not found</h2><p class="muted">${esc(e.message)}</p>`;
      $('result').classList.remove('hidden');
    }
  }

  document.querySelectorAll('[data-method]').forEach((tab) => {
    tab.onclick = () => {
      method = tab.dataset.method;
      document.querySelectorAll('[data-method]').forEach((t) => t.classList.toggle('active', t === tab));
      document.querySelectorAll('[data-for]').forEach((p) => p.classList.toggle('hidden', p.dataset.for !== method));
    };
  });

  $('pay-form').onsubmit = async (ev) => {
    ev.preventDefault();
    const body = { method };
    if (method === 'CARD') body.cardNumber = $('card').value.replace(/\s+/g, '');
    if (method === 'UPI') body.vpa = $('vpa').value.trim();
    if (method === 'NETBANKING') body.bankCode = $('bank').value;

    $('pay-btn').disabled = true;
    $('pay-btn').textContent = 'Processing…';
    $('pay-error').classList.add('hidden');
    try {
      showResult(await api('/checkout/' + encodeURIComponent(paymentId) + '/pay', { method: 'POST', body, auth: false }));
    } catch (e) {
      showAlert($('pay-error'), 'error', e.message);
      $('pay-btn').disabled = false;
      load();
    }
  };

  load();
})();
