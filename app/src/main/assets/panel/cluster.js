'use strict';
// Rede de celulares: um celular principal (Velocity) e ajudantes (cada um com o seu Paper).
const CL = { st: null, after: 0, showLog: false, joinOpen: false };

function clusterInit() {
  CL.root = $('#clusterRoot');
  CL.log = el('pre', { className: 'console', style: 'max-height:240px' });
  views.net = () => clusterLoad();
}

async function clusterLoad() {
  try { CL.st = await api('/api/cluster/status'); clusterRender(); } catch (e) {}
}

function clusterTick(tick) {
  if (view !== 'net') return;
  if (document.activeElement && ['INPUT', 'TEXTAREA'].includes(document.activeElement.tagName)) return;
  clusterLoad();
  if (CL.st && CL.st.role === 'proxy' && CL.showLog) clusterLog();
}

async function clusterLog() {
  const j = await api('/api/cluster/log?after=' + CL.after);
  if (j.seq < CL.after) { CL.after = 0; CL.log.textContent = ''; }
  for (const l of j.lines) CL.log.append(document.createTextNode(l.t + '\n'));
  CL.after = j.seq;
  if (j.lines.length) CL.log.scrollTop = CL.log.scrollHeight;
}

const clBtn = (text, cls, onclick) => el('button', { className: 'btn ' + (cls || ''), textContent: text, onclick });
const clAct = (path, body) => act('/api/cluster/' + path, body).then(s => { CL.st = s; clusterRender(); }).catch(() => {});

function clusterRender() {
  const s = CL.st;
  if (!s) return;
  const seg = (label, on, onclick) => el('button', { className: 'seg' + (on ? ' on' : ''), textContent: label, onclick });
  const parts = [];

  parts.push(el('div', { className: 'panel' },
    el('h2', { textContent: 'O que este celular faz?' }),
    el('div', { className: 'segmented' },
      seg('Sozinho', s.role === 'none' && !CL.joinOpen, () => { CL.joinOpen = false; if (s.role !== 'none') sure('Sair da rede e voltar a rodar sozinho?', 'Sair').then(ok => ok && clAct('leave', {})); else clusterRender(); }),
      seg('Principal', s.role === 'proxy', () => { CL.joinOpen = false; if (s.role !== 'proxy') clAct('proxy/enable', {}); }),
      seg('Ajudante', s.role === 'worker' || CL.joinOpen, () => { if (s.role === 'none') { CL.joinOpen = true; clusterRender(); } }))));

  if (s.role === 'none' && !CL.joinOpen) {
    parts.push(el('div', { className: 'panel' },
      el('h2', { textContent: 'Como funciona' }),
      el('p', { textContent: '1. Escolha um celular como Principal. Ele recebe os jogadores e mostra um código.' }),
      el('p', { textContent: '2. Nos outros celulares, escolha Ajudante, digite o endereço e o código do principal.' }),
      el('p', { textContent: '3. Cada celular roda o seu próprio servidor (o seu próprio mundo). Os jogadores entram pelo principal e trocam de servidor com /server nome.' }),
      el('p', { className: 'muted', textContent: 'O processamento é dividido por servidor, não dentro de um mesmo mundo: um mundo continua rodando em um celular só. Os celulares precisam estar na mesma rede Wi-Fi.' })));
  }

  if (s.role === 'proxy') {
    const p = s.proxy;
    const [label, cls] = STATES[p.state] || [p.label, ''];
    const addrForPlayers = s.remoteAddr || (s.lanIp + ':' + s.proxyPort);
    parts.push(el('div', { className: 'panel' },
      el('div', { className: 'row' }, el('h2', { className: 'grow', style: 'margin:0', textContent: 'Entrada dos jogadores' }), el('span', { className: 'tag ' + cls, textContent: label })),
      p.message ? el('p', { className: 'muted', textContent: p.message }) : null,
      el('p', null, 'Endereço: ', el('code', { textContent: addrForPlayers })),
      el('p', { className: 'muted', textContent: s.remoteAddr ? 'Endereço de fora da rede.' : 'Na sua rede. Para jogar de fora, ligue o acesso de fora da rede no app.' }),
      el('div', { className: 'row' },
        p.installed ? clBtn('Iniciar', 'primary', () => clAct('proxy/start', {})) : el('span', { className: 'muted', textContent: p.state === 'INSTALLING' ? 'Instalando o Velocity…' : 'Instalando…' }),
        clBtn('Parar', 'danger', () => clAct('proxy/stop', {})),
        clBtn(CL.showLog ? 'Esconder registro' : 'Ver registro', '', () => { CL.showLog = !CL.showLog; clusterRender(); }))));
    if (CL.showLog) parts.push(CL.log);
    parts.push(el('div', { className: 'panel' },
      el('h2', { textContent: 'Para adicionar um ajudante' }),
      el('p', { textContent: 'No outro celular, abra Rede → Ajudante e digite:' }),
      el('p', null, 'Endereço: ', el('code', { textContent: location.host })),
      el('div', { className: 'row' }, el('span', null, 'Código: '), el('code', { style: 'font-size:18px', textContent: s.code }), clBtn('Copiar código', '', () => copy(s.code)))));
    const rows = [];
    if (s.local.installed) rows.push(el('div', null, el('span', { className: 'dot ' + (s.local.state === 'RUNNING' ? 'on' : '') }), el('span', { className: 'grow' }, el('b', { textContent: 'principal' }), el('br'), el('span', { className: 'muted', textContent: 'este celular · ' + s.local.label }))));
    (s.workers || []).forEach(w => rows.push(el('div', null, el('span', { className: 'dot ' + (w.up ? 'on' : '') }),
      el('span', { className: 'grow' }, el('b', { textContent: w.name }), el('br'), el('span', { className: 'muted', textContent: w.ip + ':' + w.port + (w.up ? ' · no ar' : ' · sem resposta') })),
      clBtn('Remover', 'danger', () => clAct('worker/remove', { name: w.name })))));
    parts.push(el('div', { className: 'panel' }, el('h2', { textContent: 'Servidores da rede' }),
      el('div', { className: 'records' }, ...(rows.length ? rows : [el('p', { className: 'muted', textContent: 'Nenhum servidor ainda. Instale o Minecraft aqui ou adicione um ajudante.' })])),
      el('p', { className: 'muted', textContent: 'Quando você adiciona ou remove um servidor, a entrada reinicia sozinha.' })));
  }

  if (s.role === 'none' && CL.joinOpen) {
    const addr = el('input', { placeholder: 'Endereço do principal (ex.: 192.168.0.10:8080)' });
    const code = el('input', { placeholder: 'Código do principal' });
    const name = el('input', { placeholder: 'Nome deste servidor (ex.: nether)' });
    parts.push(el('div', { className: 'panel' }, el('h2', { textContent: 'Entrar na rede de outro celular' }),
      !s.mcInstalled ? el('p', { className: 'error', textContent: 'Instale o servidor Minecraft neste celular antes (aba Minecraft).' }) : null,
      el('div', { className: 'columns', style: 'margin-bottom:12px' }, el('label', null, 'Endereço', addr), el('label', null, 'Código', code), el('label', null, 'Nome', name)),
      clBtn('Conectar', 'primary', () => clAct('join', { addr: addr.value.trim(), code: code.value.trim(), name: name.value.trim() }))));
  }

  if (s.role === 'worker') {
    parts.push(el('div', { className: 'panel' }, el('h2', { textContent: 'Ajudante conectado' }),
      el('p', null, 'Rede de ', el('code', { textContent: s.proxyAddr }), ' · servidor ', el('b', { textContent: s.myName })),
      el('p', { className: 'muted', textContent: 'Os jogadores entram pelo celular principal. Entrar direto aqui não funciona. Inicie o Minecraft neste celular normalmente.' }),
      clBtn('Sair da rede', 'danger', () => sure('Sair da rede?', 'Sair').then(ok => ok && clAct('leave', {})))));
  }
  CL.root.replaceChildren(...parts.filter(Boolean));
}
