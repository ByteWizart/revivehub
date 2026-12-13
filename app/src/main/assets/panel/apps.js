'use strict';
// Loja de módulos e os apps extras: site, câmera IP, monitor de rede, baixador e notas.
const APPS = {};
let storeList = [];
const appGet = p => api('/api/app/' + p);
const appPost = (p, b) => act('/api/app/' + p, b || {});
const mod = id => storeList.find(m => m.id === id);
const btn = (text, cls, onclick) => el('button', { className: 'btn ' + (cls || ''), textContent: text, onclick });
const section = (id, title, sub) => {
  const s = el('section', { hidden: true }, el('header', { className: 'page-head' }, el('div', null, el('h1', { textContent: title }), el('p', { className: 'muted', textContent: sub }))));
  s.dataset.page = id;
  $('main').append(s);
  return s;
};

function appsInit() {
  // Loja
  const store = section('store', 'Loja', 'Ligue só o que você usa. O que está desligado some do menu.');
  const grid = el('div');
  store.append(grid);
  APPS.storeGrid = grid;
  views.store = () => loadStore();

  // Hospedar site
  const site = section('site', 'Hospedar site', 'Publica a pasta "site" dos seus arquivos numa porta própria da rede.');
  const siteInfo = el('p'), siteErr = el('p', { className: 'error' });
  const sitePort = el('input', { type: 'number', min: 1024, max: 65535 });
  site.append(el('div', { className: 'panel' }, siteInfo, siteErr,
    el('div', { className: 'row' }, btn('Ligar', 'primary', () => appPost('site/start').then(loadSite)), btn('Desligar', '', () => appPost('site/stop').then(loadSite)),
      btn('Abrir pasta no gerenciador', '', () => go('files'))),
    el('div', { className: 'row' }, el('label', null, 'Porta do site', sitePort), btn('Salvar porta', '', () => appPost('site/port', { port: +sitePort.value }).then(() => { toast('Porta salva'); loadSite(); })))),
    el('p', { className: 'muted', textContent: 'Coloque o index.html e os arquivos do site na pasta "site" pelo gerenciador de arquivos. O site fica aberto para quem estiver na sua rede, sem PIN. Só arquivos estáticos (HTML, CSS, JS, imagens).' }));
  APPS.site = { siteInfo, siteErr, sitePort };
  views.site = () => loadSite();

  // Câmera IP
  const cam = section('cam', 'Câmera IP', 'Use o celular velho como câmera de vigilância.');
  const img = el('img', { alt: 'Imagem da câmera', style: 'max-width:100%;border-radius:10px;background:#000;display:block;margin:0 auto' });
  const camMsg = el('p', { className: 'muted' });
  let rot = null;
  const camQ = el('select', null, el('option', { value: 'low', textContent: 'Rápida (640)' }), el('option', { value: 'mid', textContent: 'Média (960)' }), el('option', { value: 'high', textContent: 'Alta (1280)' }));
  const start = front => appPost('cam/start', { front, q: camQ.value }).then(() => { APPS.cam.streaming = false; setTimeout(loadCam, 700); });
  APPS.cam = { img, camMsg, rot: () => rot, setRot: v => { rot = v; } };
  cam.append(el('div', { className: 'panel' }, camMsg,
    el('div', { className: 'row' }, el('label', { style: 'margin:0' }, 'Qualidade', camQ),
      btn('Ligar câmera traseira', 'primary', () => start(false)),
      btn('Ligar câmera frontal', '', () => start(true)),
      btn('Desligar', 'danger', () => appPost('cam/stop').then(loadCam)),
      btn('Girar', '', () => { rot = ((rot || 0) + 90) % 360; applyRot(); }))),
    el('div', { className: 'panel' }, img),
    el('p', { className: 'muted', textContent: 'A câmera só liga quando você manda e a imagem não é gravada. Precisa da permissão da câmera: o app pede na tela do celular. A imagem aparece só para quem entrou com o PIN.' }));
  views.cam = () => { APPS.cam.streaming = false; loadCam(); };

  // Monitor de rede
  const net = section('net', 'Monitor de rede', 'Verifica seus aparelhos e sites a cada 30 segundos e avisa quando caem.');
  const nName = el('input', { placeholder: 'Nome (ex.: Roteador)' });
  const nType = el('select', null, el('option', { value: 'ping', textContent: 'Ping' }), el('option', { value: 'tcp', textContent: 'Porta TCP' }), el('option', { value: 'http', textContent: 'Site (http)' }));
  const nHost = el('input', { placeholder: 'Endereço (IP, nome ou http://…)' });
  const nPort = el('input', { type: 'number', placeholder: 'Porta', style: 'width:90px' });
  const nList = el('div', { className: 'records' });
  const wName = el('input', { placeholder: 'Nome do aparelho' }), wMac = el('input', { placeholder: 'MAC (AA:BB:CC:DD:EE:FF)' });
  const wList = el('div', { className: 'records' });
  net.append(el('div', { className: 'panel' },
    el('div', { className: 'row' }, nName, nType, nHost, nPort,
      btn('Adicionar', 'primary', () => appPost('net/add', { name: nName.value, type: nType.value, host: nHost.value, port: +nPort.value || 0 }).then(() => { nName.value = nHost.value = ''; setTimeout(loadNet, 1500); }))),
    el('p', { className: 'muted', textContent: 'Ping pode não funcionar em alguns aparelhos: nesse caso use Porta TCP.' }), nList, btn('Verificar agora', '', () => appPost('net/check').then(() => setTimeout(loadNet, 2500)))),
    el('div', { className: 'panel' }, el('h2', { textContent: 'Wake-on-LAN (ligar PC)' }),
      el('p', { className: 'muted', textContent: 'Envia o pacote mágico na rede local. O PC precisa ter o Wake-on-LAN ligado na BIOS.' }),
      el('div', { className: 'row' }, wName, wMac, btn('Salvar', '', () => appPost('net/wol/add', { name: wName.value, mac: wMac.value }).then(() => { wName.value = wMac.value = ''; loadNet(); }))), wList));
  APPS.net = { nList, wList };
  views.net = () => loadNet();

  // Baixador remoto
  const dl = section('dl', 'Baixador remoto', 'O celular baixa o link e guarda em Arquivos > Downloads.');
  const dUrl = el('input', { className: 'grow', placeholder: 'Cole o link (http:// ou https://)' });
  const dList = el('div', { className: 'records' });
  dl.append(el('div', { className: 'panel' },
    el('form', { className: 'row', onsubmit: e => { e.preventDefault(); if (dUrl.value.trim()) appPost('dl/add', { url: dUrl.value }).then(() => { dUrl.value = ''; loadDl(); }); } }, dUrl, el('button', { className: 'btn primary', textContent: 'Baixar' })),
    dList, btn('Limpar concluídos', '', () => appPost('dl/clear').then(loadDl))));
  APPS.dl = { dList };
  views.dl = () => loadDl();

  // Notas
  const notes = section('notes', 'Notas', 'Um bloco de texto compartilhado: cole aqui e pegue em outro aparelho.');
  const nt = el('textarea', { style: 'width:100%;min-height:50vh;user-select:text', spellcheck: false });
  notes.append(el('div', { className: 'panel' }, nt, el('div', { className: 'row end' }, btn('Copiar', '', () => copy(nt.value)), btn('Salvar', 'primary', () => appPost('notes', { text: nt.value }).then(() => toast('Notas salvas'))))));
  APPS.notes = { nt };
  appsInit2();
  views.notes = () => appGet('notes').then(j => { if (document.activeElement !== nt) nt.value = j.text; });
}

function applyRot() {
  const c = APPS.cam, r = c.rot() == null ? 0 : c.rot();
  c.img.style.transform = 'rotate(' + r + 'deg)';
  c.img.style.maxHeight = (r % 180 ? '70vw' : 'none');
}

async function appsEnter() { try { await loadStore(); } catch (e) {} }

async function loadStore() {
  storeList = (await appGet('store')).modules;
  renderStore();
}

const HUES = { mc: 140, ai: 280, site: 205, cam: 350, net: 170, dl: 35, notes: 55, share: 195, media: 320, todo: 100, stats: 230, speed: 45, find: 10 };
const CATS = { mc: 'Jogos', ai: 'Inteligência', site: 'Rede', cam: 'Segurança', net: 'Rede', dl: 'Utilidades', notes: 'Utilidades', share: 'Arquivos', media: 'Arquivos', todo: 'Utilidades', stats: 'Sistema', speed: 'Rede', find: 'Sistema' };
let storeQ = '', storeOnly = false;

function renderStore() {
  const list = storeList.filter(m => (!storeOnly || m.enabled) && (m.name + ' ' + m.desc).toLowerCase().includes(storeQ.toLowerCase()));
  const q = el('input', { type: 'search', placeholder: 'Buscar apps…', value: storeQ, className: 'store-q', oninput: e => { storeQ = e.target.value; renderStore(); document.querySelector('.store-q').focus(); } });
  const chips = el('div', { className: 'chips' },
    el('button', { className: 'chip', textContent: 'Todos', 'aria-pressed': String(!storeOnly), onclick: () => { storeOnly = false; renderStore(); } }),
    el('button', { className: 'chip', textContent: 'Instalados (' + storeList.filter(m => m.enabled).length + ')', 'aria-pressed': String(storeOnly), onclick: () => { storeOnly = true; renderStore(); } }));
  const cards = list.map(m => {
    const sw = el('button', { className: 'toggle', role: 'switch', 'aria-checked': String(m.enabled), 'aria-label': (m.enabled ? 'Desativar ' : 'Ativar ') + m.name,
      onclick: () => appPost('store/toggle', { id: m.id, enabled: !m.enabled }).then(j => { storeList = j.modules; renderStore(); }) }, el('i'));
    return el('article', { className: 'app-card', style: '--h:' + (HUES[m.id] || 20) },
      el('div', { className: 'app-top' }, el('div', { className: 'app-ico' }, icon(m.icon)),
        el('div', { className: 'grow' }, el('b', { textContent: m.name }), el('small', { textContent: CATS[m.id] || 'Utilidades' })), sw),
      el('p', { className: 'muted', textContent: m.desc }),
      el('div', { className: 'app-foot' }, el('span', { className: 'tag ' + (m.enabled ? 'ok' : ''), textContent: m.enabled ? 'Ativado' : 'Desativado' }),
        m.enabled ? el('button', { className: 'btn', textContent: 'Abrir', onclick: () => go(m.id) }) : null));
  });
  APPS.storeGrid.replaceChildren(el('div', { className: 'store-bar' }, q, chips),
    el('div', { className: 'app-grid' }, ...(cards.length ? cards : [el('p', { className: 'muted', textContent: 'Nenhum app encontrado.' })])));
  const nav = $('#appNav');
  const extra = storeList.filter(m => !['mc', 'ai'].includes(m.id) && m.enabled);
  nav.replaceChildren(...extra.map(m => {
    const b = el('button', null, icon(m.icon), el('span', { textContent: m.name }));
    b.dataset.view = m.id;
    b.onclick = () => go(m.id);
    if (view === m.id) b.setAttribute('aria-current', 'page');
    return b;
  }));
  ['mc', 'ai'].forEach(id => { const b = document.querySelector('.side [data-view="' + id + '"]'); if (b) b.hidden = !(mod(id) || { enabled: true }).enabled; });
  document.querySelectorAll('.service[data-go]').forEach(b => { const m = mod(b.dataset.go); if (m) b.hidden = !m.enabled; });
}

async function loadSite() {
  const s = await appGet('site/status'), u = APPS.site;
  u.siteInfo.textContent = s.running ? 'No ar: ' + s.url : 'Desligado';
  u.siteErr.textContent = s.error;
  if (document.activeElement !== u.sitePort) u.sitePort.value = s.port;
}

async function loadCam() {
  const s = await appGet('cam/status'), c = APPS.cam;
  c.camMsg.textContent = s.running ? (s.fresh ? 'Ao vivo · ' + s.size + ' · ' + s.fps + ' quadros/s' : 'Ligando…') + (s.error ? ' · ' + s.error : '') : (s.error || (s.granted ? 'Desligada.' : 'Sem permissão da câmera: abra o app CellHost no celular para conceder.'));
  if (c.rot() == null) c.setRot(s.rotation || 0);
  applyRot();
  c.live = s.running;
  if (!s.running) { c.img.removeAttribute('src'); c.streaming = false; }
  else if (!c.streaming && view === 'cam') { c.streaming = true; c.img.src = '/api/app/cam/stream?t=' + encodeURIComponent(token) + '&_=' + Date.now(); }
}

async function loadNet() {
  const s = await appGet('net/status'), n = APPS.net;
  const since = t => t ? ' · desde ' + date(t) : '';
  n.nList.replaceChildren(...(s.targets.length ? s.targets.map(t => el('div', null,
    el('span', { className: 'tag ' + (t.up === true ? 'ok' : t.up === false ? 'bad' : ''), textContent: t.up === true ? 'No ar' : t.up === false ? 'Fora' : '…' }),
    el('span', { className: 'grow' }, el('b', { textContent: t.name }), el('br'), el('span', { className: 'muted', textContent: t.host + (t.type === 'tcp' ? ':' + t.port : '') +
      (t.up === true ? ' · ' + t.ms + ' ms' : '') + (t.uptime >= 0 ? ' · ' + t.uptime + '% disponível' : '') + since(t.since) })),
    el('button', { className: 'btn danger', textContent: 'Remover', onclick: () => appPost('net/remove', { id: t.id }).then(loadNet) })))
    : [el('p', { className: 'muted', textContent: 'Nenhum alvo ainda.' })]));
  n.wList.replaceChildren(...(s.wol.length ? s.wol.map(w => el('div', null,
    el('span', { className: 'grow' }, el('b', { textContent: w.name }), el('br'), el('span', { className: 'muted', textContent: w.mac })),
    el('button', { className: 'btn primary', textContent: 'Ligar', onclick: () => appPost('net/wol', { mac: w.mac }).then(() => toast('Pacote enviado')) }),
    el('button', { className: 'btn danger', textContent: 'Remover', onclick: () => appPost('net/wol/remove', { mac: w.mac }).then(loadNet) })))
    : [el('p', { className: 'muted', textContent: 'Nenhum aparelho salvo.' })]));
}

async function loadDl() {
  const j = await appGet('dl/list');
  APPS.dl.dList.replaceChildren(...(j.items.length ? j.items.map(i => el('div', null,
    el('span', { className: 'grow' }, el('b', { textContent: i.name }), el('br'), el('span', { className: i.state === 'erro' ? 'error' : 'muted',
      textContent: i.state === 'baixando' ? 'Baixando ' + (i.total > 0 ? Math.floor(i.done * 100 / i.total) + '%' : size(i.done)) : i.state === 'erro' ? 'Erro: ' + i.error : i.state === 'pronto' ? 'Pronto · ' + size(i.done) : 'Na fila' }))))
    : [el('p', { className: 'muted', textContent: 'Nenhum download.' })]));
}

function appsTick(tick) {
  // Ao sair da aba da câmera, fecha a conexão do vídeo; ao voltar, abre de novo.
  if (view !== 'cam' && APPS.cam && APPS.cam.streaming) { APPS.cam.streaming = false; APPS.cam.img.removeAttribute('src'); }
  if (view === 'stats' && tick % 5 === 0 && APPS.stats) APPS.stats().catch(() => {});
  if (tick % 2 === 0) {
    if (view === 'cam') loadCam().catch(() => {});
    if (view === 'net') loadNet().catch(() => {});
    if (view === 'dl') loadDl().catch(() => {});
  }
}

// ---------- apps extras ----------
const mediaKind = n => /\.(mp3|m4a|ogg|wav|flac|aac|opus)$/i.test(n) ? 'audio' : /\.(mp4|webm|mkv|mov|m4v|3gp)$/i.test(n) ? 'video' : /\.(jpe?g|png|gif|webp|bmp)$/i.test(n) ? 'image' : '';
const joinPath = (a, b) => a ? a + '/' + b : b;

/** Navegador de pastas simples: mostra pastas e os arquivos que passam em [accept]; [action] cria o botão de cada arquivo. */
function miniBrowser(accept, action) {
  const box = el('div'), crumb = el('p', { className: 'muted' }), list = el('div', { className: 'records' });
  let path = '';
  async function open(p) {
    path = p;
    crumb.textContent = 'Pasta: /' + p;
    const j = await api('/api/files?path=' + encodeURIComponent(p));
    const rows = [];
    if (p) rows.push(el('div', null, el('button', { className: 'btn', textContent: '⬆ Voltar', onclick: () => open(p.split('/').slice(0, -1).join('/')) })));
    j.items.forEach(x => {
      if (x.dir) rows.push(el('div', null, icon('folder'), el('button', { className: 'link grow', textContent: x.name, style: 'text-align:left', onclick: () => open(joinPath(p, x.name)) })));
      else if (accept(x.name)) rows.push(el('div', null, el('span', { className: 'grow', textContent: x.name }), el('span', { className: 'muted', textContent: size(x.size) }), action(joinPath(p, x.name), x)));
    });
    list.replaceChildren(...(rows.length ? rows : [el('p', { className: 'muted', textContent: 'Nada aqui.' })]));
  }
  box.append(crumb, list);
  return { box, open: () => open(path) };
}

function appsInit2() {
  // Compartilhar arquivos
  const share = section('share', 'Compartilhar arquivos', 'Links temporários para baixar um arquivo, sem PIN. Funcionam para quem estiver na mesma rede.');
  const hours = el('select', null, ...[[1, '1 hora'], [24, '1 dia'], [168, '7 dias'], [720, '30 dias']].map(([v, t]) => el('option', { value: v, textContent: t })));
  hours.value = 24;
  const links = el('div', { className: 'records' });
  const picker = miniBrowser(() => true, p => btn('Gerar link', 'primary', () => appPost('share/create', { path: p, hours: +hours.value }).then(j => {
    const url = location.origin + '/s/' + j.token; copy(url); loadLinks();
  })));
  const loadLinks = async () => {
    const j = await appGet('share/list');
    links.replaceChildren(...(j.links.length ? j.links.map(l => el('div', null,
      el('span', { className: 'grow' }, el('b', { textContent: l.name }), el('br'), el('span', { className: 'muted', textContent: 'vale até ' + date(l.exp) })),
      btn('Copiar link', '', () => copy(location.origin + '/s/' + l.token)),
      btn('Cancelar', 'danger', () => appPost('share/delete', { token: l.token }).then(loadLinks))))
      : [el('p', { className: 'muted', textContent: 'Nenhum link ativo.' })]));
  };
  share.append(el('div', { className: 'panel' }, el('h2', { textContent: 'Links ativos' }), links),
    el('div', { className: 'panel' }, el('div', { className: 'row' }, el('label', { style: 'margin:0' }, 'Validade do novo link', hours)), picker.box));
  views.share = () => { loadLinks(); picker.open(); };

  // Mídia
  const media = section('media', 'Mídia', 'Escolha uma música, vídeo ou foto das suas pastas.');
  const stage = el('div', { className: 'panel', hidden: true });
  let queue = [], qi = -1;
  const play = (p, kind) => {
    stage.hidden = false;
    const src = fileUrl('preview', p), title = el('b', { textContent: p.split('/').pop() });
    let node;
    if (kind === 'image') node = el('img', { src, style: 'max-width:100%;border-radius:10px;display:block;margin:8px auto' });
    else { node = el(kind, { src, controls: true, autoplay: true, style: 'width:100%;margin-top:8px' + (kind === 'video' ? ';max-height:70vh;background:#000' : '') });
      node.onended = () => { if (kind === 'audio' && qi + 1 < queue.length) { qi++; play(queue[qi], 'audio'); } }; }
    stage.replaceChildren(title, node);
    stage.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
  };
  const mb = miniBrowser(mediaKind, (p, x) => { const k = mediaKind(x.name); return btn(k === 'image' ? 'Ver' : 'Tocar', 'primary', () => {
    queue = [...document.querySelectorAll('#mediaList .records span.grow')].map(s => joinPath(mbPath(), s.textContent)).filter(q => mediaKind(q) === 'audio');
    qi = queue.indexOf(p); play(p, k); }); });
  const mbPath = () => (mb.box.firstChild.textContent || '').replace('Pasta: /', '');
  mb.box.id = 'mediaList';
  media.append(stage, el('div', { className: 'panel' }, mb.box));
  views.media = () => mb.open();

  // Tarefas
  const todo = section('todo', 'Tarefas', 'Marque o que já foi feito. Tudo é salvo na hora.');
  const tIn = el('input', { className: 'grow', placeholder: 'Nova tarefa…' }), tList = el('div', { className: 'records' });
  let items = [];
  const saveTodo = () => appPost('todo', { items }).then(drawTodo);
  const drawTodo = () => tList.replaceChildren(...(items.length ? items.map((x, i) => el('div', null,
    el('input', { type: 'checkbox', checked: !!x.d, onchange: e => { x.d = e.target.checked; saveTodo(); } }),
    el('span', { className: 'grow', textContent: x.t, style: x.d ? 'text-decoration:line-through;opacity:.55' : '' }),
    btn('Remover', 'danger', () => { items.splice(i, 1); saveTodo(); }))) : [el('p', { className: 'muted', textContent: 'Nenhuma tarefa.' })]));
  todo.append(el('div', { className: 'panel' }, el('form', { className: 'row', onsubmit: e => { e.preventDefault(); const t = tIn.value.trim(); if (t) { items.unshift({ t, d: false }); tIn.value = ''; saveTodo(); } } }, tIn, el('button', { className: 'btn primary', textContent: 'Adicionar' })), tList));
  views.todo = () => appGet('todo').then(j => { items = j.items; drawTodo(); });

  // Estatísticas
  const stats = section('stats', 'Estatísticas', 'Últimas 24 horas, uma medida por minuto (começa a contar quando o módulo é ligado).');
  const charts = el('div', { className: 'app-grid' });
  stats.append(charts);
  const chart = (title, vals, unit, fixedMax) => {
    const W = 300, H = 90, max = fixedMax || Math.max(1, ...vals), min = fixedMax ? 0 : Math.min(...vals, max);
    const pts = vals.map((v, i) => (vals.length > 1 ? i * W / (vals.length - 1) : 0).toFixed(1) + ',' + (H - (v - min) / ((max - min) || 1) * (H - 8) - 4).toFixed(1)).join(' ');
    const last = vals.length ? vals[vals.length - 1] : '—';
    const box = el('div', { className: 'panel', style: 'margin:0' }, el('div', { className: 'row' }, el('b', { className: 'grow', textContent: title }), el('span', { textContent: last + (vals.length ? unit : '') })));
    box.insertAdjacentHTML('beforeend', '<svg viewBox="0 0 ' + W + ' ' + H + '" style="width:100%;height:90px;stroke:var(--accent);fill:none;stroke-width:2"><polyline points="' + pts + '"/></svg>');
    return box;
  };
  views.stats = async () => {
    const d = await appGet('stats');
    charts.replaceChildren(chart('Memória livre', d.ram, ' MB'), chart('Temperatura', d.temp, ' °C'), chart('Bateria', d.bat, '%', 100), chart('CPU do hub', d.cpu, '%', 100));
  };
  APPS.stats = views.stats;

  // Teste de velocidade
  const speed = section('speed', 'Teste de velocidade', 'Mede a conexão entre este aparelho e o celular (Wi-Fi da sua casa), não a internet.');
  const sOut = el('p', { style: 'font-size:22px;font-weight:700' });
  const sBtn = btn('Iniciar teste', 'primary', async () => {
    sBtn.disabled = true;
    try {
      sOut.textContent = 'Baixando…';
      let t0 = performance.now(), got = 0;
      const r = await fetch('/api/app/speed/down?mb=20', { headers: { Authorization: 'Bearer ' + token } });
      const rd = r.body.getReader();
      for (;;) { const { done, value } = await rd.read(); if (done) break; got += value.length; }
      const down = got * 8 / 1e6 / ((performance.now() - t0) / 1000);
      sOut.textContent = 'Download: ' + down.toFixed(1) + ' Mbps · enviando…';
      const blob = new Blob([new Uint8Array(10 * 1048576)]);
      t0 = performance.now();
      await fetch('/api/app/speed/up', { method: 'POST', headers: { Authorization: 'Bearer ' + token }, body: blob });
      const up = blob.size * 8 / 1e6 / ((performance.now() - t0) / 1000);
      sOut.textContent = 'Download: ' + down.toFixed(1) + ' Mbps · Envio: ' + up.toFixed(1) + ' Mbps';
    } catch (e) { sOut.textContent = 'Falhou: ' + e.message; }
    sBtn.disabled = false;
  });
  speed.append(el('div', { className: 'panel' }, sOut, sBtn));

  // Achar meu celular
  const find = section('find', 'Achar meu celular', 'Toca o alarme no volume máximo (o volume volta ao normal depois).');
  const fSec = el('select', null, ...[[15, '15 segundos'], [30, '30 segundos'], [120, '2 minutos']].map(([v, t]) => el('option', { value: v, textContent: t })));
  const fMsg = el('p', { className: 'muted' });
  const loadFind = () => appGet('find/status').then(j => { fMsg.textContent = j.ringing ? 'Tocando agora…' : 'Silencioso.'; });
  find.append(el('div', { className: 'panel' }, fMsg, el('div', { className: 'row' }, fSec, btn('Tocar alarme', 'primary', () => appPost('find/ring', { seconds: +fSec.value }).then(loadFind)), btn('Parar', '', () => appPost('find/stop').then(loadFind)))));
  views.find = loadFind;
}
