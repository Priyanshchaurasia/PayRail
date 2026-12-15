// Shared helpers for every page: API calls, money formatting, safe HTML.
const PayRail = (() => {
  const TOKEN_KEY = 'payrail.token';

  const getToken = () => localStorage.getItem(TOKEN_KEY);
  const setToken = (t) => localStorage.setItem(TOKEN_KEY, t);
  const clearToken = () => localStorage.removeItem(TOKEN_KEY);

  /**
   * fetch() wrapper: sends JSON, adds the JWT if we have one, and throws an Error
   * with the API's message when the response is not 2xx.
   */
  async function api(path, { method = 'GET', body, headers = {}, auth = true, raw = false } = {}) {
    const h = { ...headers };
    if (body !== undefined && !(body instanceof FormData)) h['Content-Type'] = 'application/json';
    if (auth && getToken()) h['Authorization'] = 'Bearer ' + getToken();
    const res = await fetch('/api/v1' + path, {
      method,
      headers: h,
      body: body === undefined ? undefined : body instanceof FormData ? body : JSON.stringify(body),
    });
    if (res.status === 401 && auth) {
      clearToken();
      window.location.href = '/';
      throw new Error('Session expired');
    }
    if (!res.ok) {
      let message = 'Request failed (' + res.status + ')';
      try {
        const err = await res.json();
        message = err.message || message;
        if (err.fields && Object.keys(err.fields).length) {
          message += ': ' + Object.entries(err.fields).map(([k, v]) => k + ' ' + v).join(', ');
        }
      } catch (_) { /* not JSON */ }
      throw new Error(message);
    }
    if (raw) return res;
    return res.status === 204 ? null : res.json();
  }

  const inr = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' });
  /** 49900 paise -> "₹499.00" */
  const money = (paise) => (paise === null || paise === undefined ? '—' : inr.format(paise / 100));
  /** "499.50" rupees typed by a user -> 49950 paise (integer). */
  const toPaise = (rupees) => Math.round(parseFloat(rupees) * 100);

  const dateTime = (iso) => (iso ? new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' }) : '—');

  /** Escape text before putting it into innerHTML, so data can never inject HTML or scripts. */
  const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

  const badge = (status) => `<span class="badge ${esc(status)}">${esc(String(status).replaceAll('_', ' '))}</span>`;

  function showAlert(el, kind, text) {
    el.className = 'alert ' + kind;
    el.textContent = text;
    el.classList.remove('hidden');
  }

  return { api, getToken, setToken, clearToken, money, toPaise, dateTime, esc, badge, showAlert };
})();
