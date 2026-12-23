'use strict';
if (!Element.prototype.replaceChildren) {
  Element.prototype.replaceChildren = function () {
    while (this.firstChild) this.removeChild(this.firstChild);
    this.append.apply(this, arguments);
  };
}
const $ = s => document.querySelector(s);
const $$ = s => Array.from(document.querySelectorAll(s));
let token = null;
try { token = sessionStorage.getItem('t'); } catch (e) {}
let status = null;
let view = 'home';

const el = (tag, props, ...kids) => {
  const e = document.createElement(tag);
  Object.assign(e, props || {});
  e.append(...kids.filter(k => k != null && k !== false));
  return e;
};
const icon = id => {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  const u = document.createElementNS('http://www.w3.org/2000/svg', 'use');
  u.setAttribute('href', '#i-' + id);
  s.append(u);
  return s;
};
const size = n => {
  if (n < 1024) return n + ' B';
  const u = ['KB', 'MB', 'GB', 'TB'];
  let i = -1;
  do { n /= 1024; i++; } while (n >= 1024 && i < u.length - 1);
  return n.toFixed(n < 10 ? 1 : 0).replace('.', ',') + ' ' + u[i];
};
const gb = mb => (mb / 1024).toFixed(1).replace('.', ',') + ' GB';
const date = ms => ms ? new Date(ms).toLocaleString('pt-BR', { day: '2-digit', month: '2-digit', year: '2-digit', hour: '2-digit', minute: '2-digit' }) : '';

function toast(text) {
  const t = $('#toast');
  t.textContent = text;
  t.hidden = false;
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => { t.hidden = true; }, 3500);
}

function logout() {
  token = null;
  try { sessionStorage.removeItem('t'); } catch (e) {}
  $('#app').hidden = true;
  $('#login').hidden = false;
}

async function api(path, body, method) {
  const r = await fetch(path, {
    method: method || (body ? 'POST' : 'GET'),
    headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
    body: body ? JSON.stringify(body) : undefined
  });
  if (r.status === 401) { logout(); throw new Error('Sessão encerrada'); }
  const j = await r.json();
  if (!r.ok) throw new Error(j.erro || 'Erro ' + r.status);
  return j;
}
/** Ação disparada por botão: mostra o erro em vez de falhar em silêncio. */
const act = (path, body) => api(path, body || {}).catch(e => { toast(e.message); throw e; });

/** Envio do arquivo cru, com progresso. */
function put(path, file, onProgress) {
  return new Promise((resolve, reject) => {
    const x = new XMLHttpRequest();
    x.open('PUT', path);
    x.setRequestHeader('Authorization', 'Bearer ' + token);
    x.upload.onprogress = e => { if (e.lengthComputable && onProgress) onProgress(Math.round(e.loaded * 100 / e.total)); };
    x.onload = () => {
      if (x.status === 200) return resolve();
      let m = 'Falha no envio';
      try { m = JSON.parse(x.responseText).erro || m; } catch (e) {}
      reject(new Error(m));
    };
    x.onerror = () => reject(new Error('Conexão perdida durante o envio'));
    x.send(file);
  });
}

function dialog(title, content, buttons) {
  return new Promise(resolve => {
    const d = $('#dlg');
    $('#dlgTitle').textContent = title;
    $('#dlgBody').replaceChildren(content);
    $('#dlgButtons').replaceChildren(...buttons.map(([label, value, cls]) =>
      el('button', { className: 'btn ' + (cls || ''), value, textContent: label })));
    d.returnValue = '';
    d.onclose = () => { $('#dlgBody').replaceChildren(); resolve(d.returnValue); };
    d.showModal();
  });
}
async function ask(title, value) {
  const input = el('input', { type: 'text', value: value || '', autocomplete: 'off' });
  input.onkeydown = e => { if (e.key === 'Enter') { e.preventDefault(); $('#dlg').close('ok'); } };
  const p = dialog(title, input, [['Cancelar', ''], ['OK', 'ok', 'primary']]);
  input.focus();
  const dot = input.value.lastIndexOf('.');
  input.setSelectionRange(0, dot > 0 ? dot : input.value.length);
  return (await p) === 'ok' ? input.value.trim() : '';
}
const sure = async (text, label) => (await dialog(text, el('p', { className: 'muted', textContent: 'Essa ação não pode ser desfeita.' }),
  [['Cancelar', ''], [label || 'Excluir', 'ok', 'danger']])) === 'ok';

function copy(text) {
  const fallback = () => {
    const t = el('textarea', { value: text });
    document.body.append(t);
    t.select();
    const ok = document.execCommand('copy');
    t.remove();
    toast(ok ? 'Copiado' : 'Copie manualmente: ' + text);
  };
  if (navigator.clipboard && window.isSecureContext) navigator.clipboard.writeText(text).then(() => toast('Copiado'), fallback);
  else fallback();
}

function tag(node, text, cls) {
  node.textContent = text;
  node.className = 'tag ' + (cls || '');
}

const views = {};
function go(name) {
  view = name;
  $$('[data-page]').forEach(s => { s.hidden = s.dataset.page !== name; });
  $$('.side [data-view]').forEach(b => {
    if (b.dataset.view === name) b.setAttribute('aria-current', 'page');
    else b.removeAttribute('aria-current');
  });
  if (views[name]) views[name]();
}

function renderStatus(s) {
  status = s;
  tag($('#hubState'), s.paused ? 'Pausado' : 'Online', s.paused ? 'warn' : 'ok');
  $('#device').textContent = s.device + ' · Android ' + s.android + ' · ' + s.ip;
  const meter = (id, pct) => { $(id).style.width = Math.max(0, Math.min(100, pct)) + '%'; };
  const stat = (id, main, sub) => { $(id).replaceChildren(main, sub ? el('small', { textContent: sub }) : ''); };
  stat('#sRam', gb(s.ramFreeMb), 'de ' + gb(s.ramTotalMb));
  meter('#mRam', s.ramFreeMb * 100 / s.ramTotalMb);
  stat('#sDisk', gb(s.diskFreeMb), 'de ' + gb(s.diskTotalMb));
  meter('#mDisk', s.diskFreeMb * 100 / s.diskTotalMb);
  stat('#sBat', s.battery.level + '%', s.battery.charging ? 'carregando' : 'na bateria');
  meter('#mBat', s.battery.level);
  stat('#sTemp', s.battery.tempC + ' °C', 'limite ' + s.config.tempLimitC + ' °C');
  meter('#mTemp', s.battery.tempC * 100 / s.config.tempLimitC);
  $('#svMc').textContent = 'Java · ' + s.services.mc.label;

  const c = s.config;
  const ram = $('#cRam'), cores = $('#cCores');
  ram.min = 256; ram.max = s.ramTotalMb; cores.max = s.cores;
  [[ram, c.ramMb], [cores, c.cores], [$('#cTemp'), c.tempLimitC], [$('#cBat'), c.minBatteryPct]]
    .forEach(([i, v]) => { if (document.activeElement !== i) i.value = v; });
  sliderLabels();
  $$('#cMode button').forEach(b => b.setAttribute('aria-pressed', b.dataset.mode === c.mode));
  $$('[data-cfg]').forEach(i => { i.checked = c[i.dataset.cfg]; });
  const r = s.remote;
  $('#rOn').checked = r.enabled;
  $('#rUrl').textContent = r.publicUrl || (r.enabled ? r.statusText : 'Desativado');
  $('#rCopy').disabled = !r.publicUrl;
  const site = (r.publicUrl || location.origin) + '/simples';
  $('#sUrl').textContent = site;
  $('#rMsg').textContent = r.enabled ? r.statusText : '';
  const g = s.cloud, p = s.playit;
  $('#gMsg').textContent = (g.connected ? 'Conectado. ' : 'Desconectado. ') + g.status;
  $('#gCode').hidden = !g.userCode;
  $('#gUser').textContent = g.userCode;
  $('#gLink').href = $('#gLink').textContent = g.verifyUrl;
  $('#gKeys').hidden = g.connected || g.configured;
  $('#gOn').hidden = g.connected;
  $('#gSync').hidden = $('#gOff').hidden = !g.connected;
  $('#pAddr').textContent = p.address || (p.configured ? 'Vinculado. O endereço aparece com o servidor ligado.' : 'Não vinculado');
  $('#pMsg').textContent = p.status;
  $('#pClaim').hidden = !p.claimUrl;
  $('#pLink').href = p.claimUrl;
  $('#pOff').hidden = !p.configured;
}

function sliderLabels() {
  $('#lRam').textContent = 'Memória do servidor: ' + gb(+$('#cRam').value);
  $('#lCores').textContent = 'Núcleos: ' + $('#cCores').value + ' de ' + $('#cCores').max;
  $('#lTemp').textContent = 'Pausar acima de ' + $('#cTemp').value + ' °C';
  const b = +$('#cBat').value;
  $('#lBat').textContent = b ? 'Pausar com bateria abaixo de ' + b + '%' : 'Sem pausa por bateria fraca';
}

const refresh = () => api('/api/status').then(renderStatus);
const save = o => api('/api/config', o).then(renderStatus).catch(e => toast(e.message));

function wireCommon() {
  $$('.side [data-view]').forEach(b => { b.onclick = () => go(b.dataset.view); });
  $$('[data-go]').forEach(b => { b.onclick = () => go(b.dataset.go); });
  $('#logout').onclick = logout;
  [['#cRam', 'ramMb'], ['#cCores', 'cores'], ['#cTemp', 'tempLimitC'], ['#cBat', 'minBatteryPct']].forEach(([id, key]) => {
    $(id).oninput = sliderLabels;
    $(id).onchange = e => { e.target.blur(); save({ [key]: +e.target.value }); };
  });
  $$('#cMode button').forEach(b => { b.onclick = () => save({ mode: b.dataset.mode }); });
  $$('[data-cfg]').forEach(i => { i.onchange = () => save({ [i.dataset.cfg]: i.checked }); });
  $('#rOn').onchange = e => save({ remoteEnabled: e.target.checked });
  $('#rCopy').onclick = () => copy($('#rUrl').textContent);
  $('#sCopy').onclick = () => copy($('#sUrl').textContent);
  const cloud = (path, body) => api('/api/cloud/' + path, body || {}).then(renderStatus).catch(e => toast(e.message));
  $('#gOn').onclick = () => cloud('connect', { clientId: $('#gId').value, clientSecret: $('#gSecret').value });
  $('#gOff').onclick = () => cloud('disconnect');
  $('#gSync').onclick = () => cloud('sync');
  $('#pOn').onclick = () => cloud('playit');
  $('#pOff').onclick = () => cloud('playit/forget');
}

async function login(pin) {
  const r = await fetch('/api/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ pin }) });
  const j = await r.json();
  if (!j.token) throw new Error(j.erro || 'PIN incorreto');
  token = j.token;
  try { sessionStorage.setItem('t', token); } catch (e) {}
}

function enter() {
  $('#login').hidden = true;
  $('#app').hidden = false;
  $('#pin').value = '';
  $('#loginErr').textContent = '';
  refresh().catch(() => {});
  go(view);
}

async function start() {
  wireCommon();
  serversInit();
  $('#loginForm').onsubmit = e => {
    e.preventDefault();
    login($('#pin').value).then(enter, err => { $('#loginErr').textContent = err.message; });
  };
  // O aplicativo abre o painel com #pin=… para entrar direto.
  const m = location.hash.match(/pin=(\d{6})/);
  if (m) {
    history.replaceState(null, '', location.pathname);
    try { await login(m[1]); } catch (e) {}
  }
  if (token) enter(); else logout();
  // Só consulta o aparelho enquanto a aba está visível: poupa bateria.
  let tick = 0;
  setInterval(() => {
    if (!token || document.hidden) return;
    tick++;
    if (tick % 2 === 0 && (view === 'home' || view === 'settings')) refresh().catch(() => {});
    serversTick(tick);
  }, 2000);
}
