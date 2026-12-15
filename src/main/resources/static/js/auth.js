// Login / signup page.
(() => {
  const { api, setToken, getToken, showAlert } = PayRail;
  const $ = (id) => document.getElementById(id);
  const errorBox = $('auth-error');

  if (getToken() && !location.hash.includes('stay')) {
    location.href = '/dashboard.html';
    return;
  }

  function switchTab(signup) {
    $('tab-login').classList.toggle('active', !signup);
    $('tab-signup').classList.toggle('active', signup);
    $('login-form').classList.toggle('hidden', signup);
    $('signup-form').classList.toggle('hidden', !signup);
    errorBox.classList.add('hidden');
  }
  $('tab-login').onclick = () => switchTab(false);
  $('tab-signup').onclick = () => switchTab(true);

  async function submit(form, action) {
    const button = form.querySelector('button[type=submit]');
    button.disabled = true;
    errorBox.classList.add('hidden');
    try {
      await action();
    } catch (e) {
      showAlert(errorBox, 'error', e.message);
    } finally {
      button.disabled = false;
    }
  }

  $('login-form').onsubmit = (ev) => {
    ev.preventDefault();
    submit(ev.target, async () => {
      const res = await api('/auth/login', {
        method: 'POST', auth: false,
        body: { email: $('login-email').value, password: $('login-password').value },
      });
      setToken(res.token);
      location.href = '/dashboard.html';
    });
  };

  $('signup-form').onsubmit = (ev) => {
    ev.preventDefault();
    submit(ev.target, async () => {
      const res = await api('/auth/signup', {
        method: 'POST', auth: false,
        body: { name: $('su-name').value, email: $('su-email').value, password: $('su-password').value },
      });
      setToken(res.token);
      ev.target.closest('.card').classList.add('hidden');
      $('api-key').textContent = res.apiKey;
      $('key-card').classList.remove('hidden');
    });
  };

  $('copy-key').onclick = async () => {
    await navigator.clipboard.writeText($('api-key').textContent);
    $('copy-key').textContent = 'Copied ✓';
  };
})();
