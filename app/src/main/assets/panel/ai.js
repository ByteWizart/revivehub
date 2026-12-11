'use strict';
const ai = { state: '', history: [], abort: null, after: 0, tab: 'chat', api: null, modelsKey: '' };

async function aiLoad() {
  let s, m;
  try { [s, m] = await Promise.all([api('/api/ai/status'), api('/api/ai/models')]); } catch (e) { return; }
  ai.state = s.state;
  ai.api = s.api;
  tag($('#aiState'), STATES[s.state][0] + (s.state === 'RUNNING' ? ' · ' + s.model : ''), STATES[s.state][1]);
  $('#aiMsg').textContent = s.state === 'STARTING' ? 'Carregando o modelo. Isso pode levar alguns minutos. ' + s.message : s.message;
  $('#aiMsg').className = s.state === 'ERROR' ? 'error' : 'muted';
  $('#aiInstall').hidden = s.runtime;
  $('#aiMain').hidden = !s.runtime;
  $('#aiInstallBtn').disabled = !s.supported || s.busy;
  if (!s.supported) $('#aiSupport').textContent = 'Não dá para usar neste aparelho: ' + s.reason + '.';
  const active = s.state === 'RUNNING' || s.state === 'STARTING';
  $('#aiStart').disabled = active || !m.installed.length;
  $('#aiStop').disabled = !active;
  $('#aiSend').disabled = s.state !== 'RUNNING' || !!ai.abort;
  $('#aiGet').disabled = $('#aiGetUrl').disabled = s.busy;
  $('#aiApiUrl').textContent = s.api.url;
  $('#aiApiKey').textContent = s.api.key;
  $('#aiApi').checked = s.api.enabled;

  // Só redesenha as listas quando algo muda, para não fechar o menu aberto pela pessoa.
  const key = JSON.stringify([m.installed, active, s.model]);
  if (key !== ai.modelsKey) {
    ai.modelsKey = key;
    $('#aiPick').replaceChildren(...(m.installed.length ? m.installed.map(x => el('option', { value: x.file, textContent: x.file + ' (' + x.mb + ' MB)' }))
      : [el('option', { value: '', textContent: 'Baixe um modelo na aba Modelos' })]));
    if (m.installed.some(x => x.file === s.model)) $('#aiPick').value = s.model;
    $('#aiModels').replaceChildren(...(m.installed.length ? m.installed.map(x => el('div', null,
      el('span', { className: 'grow', textContent: x.file }),
      el('span', { className: 'muted', textContent: x.mb + ' MB' }),
      el('button', { className: 'btn danger', textContent: 'Excluir', disabled: active && x.file === s.model, onclick: async () => {
        if (await sure('Excluir ' + x.file + '?')) act('/api/ai/delete', { file: x.file }).then(aiLoad);
      } }))) : [el('p', { className: 'muted', textContent: 'Nenhum modelo baixado.' })]));
  }
  if (!$('#aiCatalog').options.length) {
    $('#aiCatalog').replaceChildren(...m.catalog.map(x => el('option', { value: x.id, textContent: x.name + ' · ' + x.mb + ' MB' })));
  }
}

async function aiLog() {
  let j;
  try { j = await api('/api/ai/log?after=' + ai.after); } catch (e) { return; }
  const p = $('#aiLog');
  if (j.seq < ai.after) p.textContent = '';
  ai.after = j.seq;
  if (!j.lines.length) return;
  p.append(j.lines.map(l => l.t + '\n').join(''));
  if (p.textContent.length > 20000) p.textContent = p.textContent.slice(-15000);
  p.scrollTop = p.scrollHeight;
}

/** Texto com blocos de código, sem interpretar HTML vindo do modelo. */
function rich(node, text) {
  node.replaceChildren(...text.split('```').map((part, i) => i % 2
    ? el('pre', { textContent: part.replace(/^[\w+-]*\n/, '').trimEnd() })
    : document.createTextNode(part)));
}

async function send(text) {
  const box = $('#aiChat');
  if (!ai.history.length) box.replaceChildren();
  ai.history.push({ role: 'user', content: text });
  const think = el('div', { className: 'think', textContent: 'Lendo a mensagem…' });
  const body = el('div');
  const info = el('small');
  const bubble = el('div', { className: 'msg bot' }, think, body, info);
  box.append(el('div', { className: 'msg user', textContent: text }), bubble);
  box.scrollTop = box.scrollHeight;

  const messages = [];
  const system = $('#aiSystem').value.trim();
  if (system) messages.push({ role: 'system', content: system });
  messages.push(...ai.history);
  ai.abort = new AbortController();
  $('#aiSend').hidden = true;
  $('#aiAbort').hidden = false;
  const t0 = performance.now();
  let answer = '', tokens = 0, frame = 0, error = '';
  const paint = () => {
    frame = 0;
    const bottom = box.scrollTop + box.clientHeight >= box.scrollHeight - 60;
    rich(body, answer);
    if (bottom) box.scrollTop = box.scrollHeight;
  };
  try {
    const res = await fetch('/api/ai/chat', {
      method: 'POST', signal: ai.abort.signal,
      headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
      body: JSON.stringify({
        messages, stream: true, temperature: +$('#aiTemp').value, max_tokens: +$('#aiMax').value,
        // Respostas diretas: sem a etapa de "pensamento", lenta demais num celular.
        chat_template_kwargs: { enable_thinking: false }
      })
    });
    if (!res.ok) {
      const j = await res.json().catch(() => ({}));
      throw new Error(j.erro || (j.error && j.error.message) || 'Erro ' + res.status);
    }
    const reader = res.body.getReader();
    const decoder = new TextDecoder();
    let buffer = '';
    for (;;) {
      const { value, done } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      const lines = buffer.split('\n');
      buffer = lines.pop();
      for (const line of lines) {
        if (!line.startsWith('data:') || line.includes('[DONE]')) continue;
        let j;
        try { j = JSON.parse(line.slice(5)); } catch (e) { continue; }
        if (j.error) throw new Error(j.error.message || 'erro do modelo');
        const delta = j.choices && j.choices[0] && j.choices[0].delta;
        if (!delta) continue;
        if (delta.reasoning_content) think.textContent = 'Pensando…';
        if (delta.content) {
          think.textContent = '';
          answer += delta.content;
          tokens++;
          if (!frame) frame = requestAnimationFrame(paint);
        }
      }
    }
  } catch (e) {
    if (e.name !== 'AbortError') error = e.message;
  }
  cancelAnimationFrame(frame);
  paint();
  think.textContent = '';
  ai.abort = null;
  $('#aiSend').hidden = false;
  $('#aiAbort').hidden = true;
  const sec = (performance.now() - t0) / 1000;
  if (answer) {
    ai.history.push({ role: 'assistant', content: answer });
    info.textContent = (error ? error + ' · ' : '') + tokens + ' tokens em ' + sec.toFixed(1) + ' s';
  } else {
    ai.history.pop();
    body.textContent = error || 'Sem resposta.';
  }
}

function aiInit() {
  views.ai = () => { aiLoad(); aiLog(); };
  $$('#aiTabs button').forEach(b => {
    b.onclick = () => {
      ai.tab = b.dataset.tab;
      $$('#aiTabs button').forEach(x => x.setAttribute('aria-selected', x === b));
      $$('[data-aitab]').forEach(x => { x.hidden = x.dataset.aitab !== ai.tab; });
    };
  });
  const run = (action, body) => act('/api/ai/' + action, body).then(aiLoad).catch(() => {});
  $('#aiInstallBtn').onclick = () => run('install');
  $('#aiStart').onclick = () => run('start', { file: $('#aiPick').value, ctx: +$('#aiCtx').value });
  $('#aiStop').onclick = () => run('stop');
  $('#aiGet').onclick = () => run('download', { id: $('#aiCatalog').value, url: '' });
  $('#aiGetUrl').onclick = () => { const url = $('#aiUrl').value.trim(); if (url) { run('download', { id: '', url }); $('#aiUrl').value = ''; } };
  $('#aiApi').onchange = e => save({ aiApi: e.target.checked }).then(aiLoad);
  $('#aiNewKey').onclick = () => run('key');
  $('#aiCopyUrl').onclick = () => copy($('#aiApiUrl').textContent);
  $('#aiCopyKey').onclick = () => copy($('#aiApiKey').textContent);
  $('#aiForm').onsubmit = e => {
    e.preventDefault();
    const text = $('#aiInput').value.trim();
    if (!text || ai.abort || ai.state !== 'RUNNING') return;
    $('#aiInput').value = '';
    send(text);
  };
  $('#aiInput').onkeydown = e => { if (e.key === 'Enter' && !e.shiftKey && !touch()) { e.preventDefault(); $('#aiForm').requestSubmit(); } };
  $('#aiAbort').onclick = () => ai.abort && ai.abort.abort();
  $('#aiClear').onclick = () => { if (ai.abort) return; ai.history = []; $('#aiChat').replaceChildren(el('p', { className: 'empty', textContent: 'Conversa limpa.' })); };
  $('#aiExport').onclick = () => {
    if (!ai.history.length) return toast('Nada para exportar');
    const md = ai.history.map(m => '### ' + (m.role === 'user' ? 'Você' : 'IA') + '\n\n' + m.content).join('\n\n');
    el('a', { href: URL.createObjectURL(new Blob([md], { type: 'text/markdown' })), download: 'conversa.md' }).click();
  };
}
function aiTick() {
  if (view !== 'ai') return;
  aiLoad();
  if (ai.tab === 'api') aiLog();
}
