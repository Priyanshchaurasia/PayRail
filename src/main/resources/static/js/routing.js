// Smart routing tab + load test tab. Loaded after dashboard.js; uses the same PayRail helpers.
const PayRailRouting = (() => {
  const { api, esc, money } = PayRail;
  const $ = (id) => document.getElementById(id);
  const COLORS = { ALPHA: '#3b5bdb', BETA: '#0e9f6e', GAMMA: '#d97706' };
  const ERROR_COLOR = '#c81e1e';
  let timer = null;
  let loadTestTimer = null;

  const pct = (x) => (x * 100).toFixed(0) + '%';

  // ---------- acquirer cards ----------
  async function loadAcquirers() {
    const list = await api('/routing/acquirers');
    $('acquirer-cards').innerHTML = list.map((a) => {
      const circuit = a.circuit === 'CLOSED' ? '' :
        `<span class="badge ${a.circuit === 'OPEN' ? 'FAILED' : 'PENDING'}">circuit ${esc(a.circuit.replace('_', '-').toLowerCase())}</span>`;
      return `<div class="card stack acq-card ${a.enabled ? '' : 'down'}">
        <div class="head">
          <h2><span class="acq-dot" style="background:${COLORS[a.name] || '#888'}"></span>Bank ${esc(a.name)}</h2>
          <span>${a.enabled ? '<span class="badge SUCCEEDED">up</span>' : '<span class="badge FAILED">outage</span>'} ${circuit}</span>
        </div>
        <div class="muted small">${esc(a.description)} · ~${a.latencyMs} ms</div>
        <div>
          <div class="muted small">Observed success rate (last ${a.recentAttempts} tries)</div>
          <div class="rate">${a.recentAttempts ? pct(a.observedSuccessRate) : '—'}</div>
        </div>
        <div>
          <label>Real reliability: <span>${pct(a.configuredSuccessRate)}</span></label>
          <input type="range" min="0" max="100" value="${Math.round(a.configuredSuccessRate * 100)}" data-rate="${esc(a.name)}">
        </div>
        <button class="btn ${a.enabled ? 'secondary' : ''} small" data-toggle="${esc(a.name)}" data-enabled="${a.enabled}">
          ${a.enabled ? '⚡ Simulate outage' : '✓ Bring back online'}</button>
      </div>`;
    }).join('');
  }

  document.addEventListener('click', async (ev) => {
    const btn = ev.target.closest('[data-toggle]');
    if (!btn) return;
    await api('/routing/acquirers/' + btn.dataset.toggle, { method: 'PUT', body: { enabled: btn.dataset.enabled !== 'true' } });
    loadAcquirers();
  });
  document.addEventListener('change', async (ev) => {
    const slider = ev.target.closest('[data-rate]');
    if (!slider) return;
    await api('/routing/acquirers/' + slider.dataset.rate, { method: 'PUT', body: { successRate: slider.value / 100 } });
    loadAcquirers();
  });
  $('routing-reset').onclick = async () => { await api('/routing/reset', { method: 'POST' }); refresh(); };

  // ---------- live chart (plain SVG, no library) ----------
  async function loadChart() {
    const bucketSec = 5;
    const points = await api(`/routing/timeline?minutes=3&bucketSeconds=${bucketSec}`);
    const now = Math.floor(Date.now() / 1000 / bucketSec) * bucketSec;
    const buckets = [];
    for (let t = now - 180 + bucketSec; t <= now; t += bucketSec) buckets.push(t);
    const banks = ['ALPHA', 'BETA', 'GAMMA'];
    const data = new Map(buckets.map((t) => [t, { ok: { ALPHA: 0, BETA: 0, GAMMA: 0 }, err: 0 }]));
    for (const p of points) {
      const t = Math.floor(new Date(p.bucket).getTime() / 1000);
      const d = data.get(t);
      if (!d) continue;
      d.ok[p.acquirer] = (d.ok[p.acquirer] || 0) + p.approved + p.declined;
      d.err += p.technicalErrors;
    }
    const max = Math.max(5, ...[...data.values()].map((d) => banks.reduce((s, b) => s + d.ok[b], 0) + d.err));
    const W = Math.max(300, $('routing-chart').clientWidth || 900), H = 240, pad = 28, bw = (W - pad) / buckets.length;
    let bars = '';
    buckets.forEach((t, i) => {
      const d = data.get(t);
      let y = H - 20;
      const x = pad + i * bw + 1;
      for (const b of banks) {
        const h = (d.ok[b] / max) * (H - 30);
        if (h > 0) { y -= h; bars += `<rect x="${x}" y="${y}" width="${bw - 2}" height="${h}" fill="${COLORS[b]}" rx="1"><title>Bank ${b}: ${d.ok[b]}</title></rect>`; }
      }
      const he = (d.err / max) * (H - 30);
      if (he > 0) { y -= he; bars += `<rect x="${x}" y="${y}" width="${bw - 2}" height="${he}" fill="${ERROR_COLOR}" rx="1"><title>Timeouts / outages: ${d.err}</title></rect>`; }
    });
    const grid = [0, 0.5, 1].map((f) => {
      const y = H - 20 - f * (H - 30);
      return `<line x1="${pad}" x2="${W}" y1="${y}" y2="${y}" stroke="#e3e8ee"/><text x="0" y="${y + 4}" font-size="11" fill="#697386">${Math.round(f * max)}</text>`;
    }).join('');
    const labels = `<text x="${pad}" y="${H - 4}" font-size="11" fill="#697386">3 min ago</text><text x="${W - 26}" y="${H - 4}" font-size="11" fill="#697386">now</text>`;
    $('routing-chart').innerHTML = `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="Payment attempts per bank over time">${grid}${bars}${labels}</svg>`;
    $('chart-legend').innerHTML = banks.map((b) => `<span><span class="acq-dot" style="background:${COLORS[b]}"></span>Bank ${b}</span>`).join('') +
      `<span><span class="acq-dot" style="background:${ERROR_COLOR}"></span>Timeout / outage</span>`;
  }

  async function refresh() {
    await Promise.all([loadAcquirers(), loadChart()]);
  }

  function startRouting() {
    stopRouting();
    timer = setInterval(() => refresh().catch(() => {}), 2000);
    return refresh();
  }
  function stopRouting() { if (timer) clearInterval(timer); timer = null; }

  // ---------- load test ----------
  $('loadtest-form').onsubmit = async (ev) => {
    ev.preventDefault();
    $('lt-run').disabled = true;
    $('lt-result').classList.add('hidden');
    try {
      const job = await api('/simulations', {
        method: 'POST',
        body: {
          payments: Number($('lt-payments').value), concurrency: Number($('lt-concurrency').value),
          duplicateRate: Number($('lt-dup').value), declineRate: Number($('lt-decline').value),
          refundRate: Number($('lt-refund').value),
        },
      });
      $('lt-progress').classList.remove('hidden');
      pollLoadTest(job.id);
    } catch (e) {
      $('lt-run').disabled = false;
      PayRail.showAlert($('global-alert'), 'error', e.message);
    }
  };

  function pollLoadTest(id) {
    clearInterval(loadTestTimer);
    loadTestTimer = setInterval(async () => {
      const job = await api('/simulations/' + id).catch(() => null);
      if (!job) return;
      const total = job.settings.payments;
      $('lt-bar').style.width = (job.completed / total) * 100 + '%';
      $('lt-progress-text').textContent =
        `${job.completed} / ${total} payments · ${job.requestsSent} requests sent (${job.duplicateRequests} of them duplicates) · ${job.paymentsPerSecond}/s`;
      if (job.status !== 'RUNNING') {
        clearInterval(loadTestTimer);
        $('lt-run').disabled = false;
        showLoadTest(job);
      }
    }, 500);
  }

  function showLoadTest(job) {
    const acq = Object.entries(job.paymentsByAcquirer)
      .map(([k, v]) => `<span style="margin-right:1rem"><span class="acq-dot" style="background:${COLORS[k] || '#888'}"></span>Bank ${esc(k)}: <strong>${v}</strong></span>`).join('');
    $('lt-result').innerHTML = `
      <div class="card stack">
        <div class="verdict ${job.allChecksPassed ? 'ok' : 'bad'}">
          ${job.status === 'FAILED' ? '❌ Load test failed: ' + esc(job.error)
            : job.allChecksPassed ? '✅ All checks passed: no money was lost, duplicated or created out of thin air'
            : '❌ Some checks failed'}
        </div>
        <div class="grid-3">
          <div class="card stat"><div class="label">Payments</div><div class="value">${job.completed}</div>
            <div class="muted small">${job.approved} approved · ${job.declined} declined · ${job.technicalFailures} all-banks-down</div></div>
          <div class="card stat"><div class="label">Duplicate requests absorbed</div><div class="value">${job.duplicatesAbsorbed}</div>
            <div class="muted small">of ${job.duplicateRequests} duplicate requests sent</div></div>
          <div class="card stat"><div class="label">Throughput</div><div class="value">${job.paymentsPerSecond}/s</div>
            <div class="muted small">pay latency p50 ${job.p50PayLatencyMs} ms · p95 ${job.p95PayLatencyMs} ms</div></div>
        </div>
        <div class="small">${acq}</div>
      </div>
      <div class="card">
        <h2>Invariants checked in the database</h2>
        ${job.checks.map((c) => `<div class="check"><span class="icon">${c.passed ? '✅' : '❌'}</span>
          <div><strong>${esc(c.name)}</strong><div class="muted small">expected ${esc(c.expected)} · actual ${esc(c.actual)}</div></div></div>`).join('')}
      </div>`;
    $('lt-result').classList.remove('hidden');
  }

  return { startRouting, stopRouting };
})();
