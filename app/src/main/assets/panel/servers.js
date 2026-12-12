'use strict';
const STATES = { NOT_INSTALLED: ['Não instalado', ''], INSTALLING: ['Instalando', 'warn'], STOPPED: ['Parado', ''], STARTING: ['Iniciando', 'warn'], RUNNING: ['No ar', 'ok'], STOPPING: ['Parando', 'warn'], ERROR: ['Erro', 'bad'] };
const NUM = ['Pacífico', 'Fácil', 'Normal', 'Difícil'];
const MODES = ['Sobrevivência', 'Criativo', 'Aventura', 'Espectador'];
const choices = (values, labels) => values.map((v, i) => [v, labels[i]]);

const DIFFS_J = choices(['peaceful', 'easy', 'normal', 'hard'], NUM);
const MODES_J = choices(['survival', 'creative', 'adventure', 'spectator'], MODES);
const SECTIONS_BEDROCK = [
  ['Servidor', [['motd', 'Nome do servidor'], ['max-players', 'Máximo de jogadores (0 = sem limite)', 'number'], ['server-port', 'Porta (TCP e UDP)', 'number'],
    ['xbox-auth', 'Exigir conta Xbox', 'check']]],
  ['Mundo', [['level-name', 'Nome da pasta do mundo'], ['level-seed', 'Semente (vazia = sorteada uma vez)'],
    ['level-type', 'Tipo de mundo', [['terrain', 'Terreno com relevo, oceanos e praias'], ['flat', 'Plano'], ['void', 'Vazio']]],
    ['do-daylight-cycle', 'Ciclo de dia e noite', 'check'], ['time-of-day', 'Hora ao iniciar', [['', 'Não mexer'], ['day', 'Dia'], ['noon', 'Meio-dia'], ['night', 'Noite'], ['midnight', 'Meia-noite']]],
    ['do-weather-cycle', 'Clima (chuva e tempestade)', 'check']]],
  ['Jogo', [['gamemode', 'Modo de jogo', choices(['0', '1', '2', '3'], MODES)], ['difficulty', 'Dificuldade', choices(['0', '1', '2', '3'], NUM)],
    ['pvp', 'PvP (jogador contra jogador)', 'check'], ['hardcore', 'Hardcore (morreu, vira espectador)', 'check'], ['keep-inventory', 'Manter inventário ao morrer', 'check'],
    ['hunger', 'Fome', 'check'], ['natural-regeneration', 'Regeneração natural de vida', 'check'],
    ['fall-damage', 'Dano de queda', 'check'], ['fire-damage', 'Dano de fogo e lava', 'check'], ['drowning-damage', 'Dano de afogamento', 'check'],
    ['explosion-damage', 'Dano de explosão', 'check'], ['mute-emotes', 'Silenciar o chat de emotes', 'check'], ['no-join-messages', 'Sem avisos de entrada e saída', 'check']]],
  ['Desempenho', [['view-distance', 'Distância de visão máxima (chunks)', 'number'], ['tick-distance', 'Distância de simulação (4 a 12 chunks)', 'number']]],
  ['Acesso', [['white-list', 'Lista de permissão', 'check'], ['whitelist-names', 'Nomes permitidos (separe por vírgula)']]],
  ['Dados', [['save-world', 'Salvar o mundo', 'check'], ['save-players', 'Salvar os dados dos jogadores', 'check'],
    ['resources-required', 'Exigir pacote de recursos', 'check']]]
];
const SECTIONS_JAVA = [
  ['Servidor', [['motd', 'Nome do servidor (MOTD)'], ['max-players', 'Máximo de jogadores', 'number'], ['server-ip', 'Endereço de escuta (vazio = todos)'],
    ['server-port', 'Porta TCP', 'number'], ['online-mode', 'Só contas originais', 'check'], ['enforce-secure-profile', 'Exigir perfil seguro (chat assinado)', 'check'],
    ['accepts-transfers', 'Aceitar transferências', 'check'], ['enable-status', 'Aparecer na lista de servidores', 'check'], ['hide-online-players', 'Esconder lista de jogadores', 'check'],
    ['log-ips', 'Registrar IPs no log', 'check'], ['prevent-proxy-connections', 'Bloquear proxies', 'check']]],
  ['Mundo', [['level-name', 'Nome da pasta do mundo'], ['level-seed', 'Semente (seed)'], ['level-type', 'Tipo de mundo'], ['generator-settings', 'Ajustes do gerador'],
    ['generate-structures', 'Gerar estruturas', 'check'], ['allow-nether', 'Permitir o Nether', 'check'], ['max-world-size', 'Tamanho máximo do mundo', 'number'],
    ['spawn-protection', 'Proteção do spawn (blocos)', 'number']]],
  ['Jogo', [['gamemode', 'Modo de jogo', MODES_J], ['force-gamemode', 'Forçar o modo de jogo ao entrar', 'check'], ['difficulty', 'Dificuldade', DIFFS_J],
    ['hardcore', 'Hardcore', 'check'], ['pvp', 'PvP', 'check'], ['allow-flight', 'Permitir voo', 'check'], ['spawn-monsters', 'Gerar monstros', 'check'],
    ['enable-command-block', 'Blocos de comando', 'check'], ['player-idle-timeout', 'Expulsar após inatividade (min, 0 = nunca)', 'number'],
    ['op-permission-level', 'Nível de permissão dos operadores (1 a 4)', 'number'], ['function-permission-level', 'Nível de permissão de funções (1 a 4)', 'number']]],
  ['Desempenho', [['view-distance', 'Distância de visão', 'number'], ['simulation-distance', 'Distância de simulação', 'number'],
    ['entity-broadcast-range-percentage', 'Alcance de entidades (%)', 'number'], ['max-tick-time', 'Tempo máx. de tick (ms, -1 = sem limite)', 'number'],
    ['network-compression-threshold', 'Compressão de rede (bytes)', 'number'], ['sync-chunk-writes', 'Gravação síncrona de chunks', 'check'],
    ['region-file-compression', 'Compressão dos arquivos de região'], ['pause-when-empty-seconds', 'Pausar sem jogadores (s)', 'number'],
    ['max-chained-neighbor-updates', 'Atualizações encadeadas máx.', 'number'], ['use-native-transport', 'Transporte nativo (Linux)', 'check'], ['rate-limit', 'Limite de pacotes por segundo', 'number']]],
  ['Acesso', [['white-list', 'Lista de permissão', 'check'], ['enforce-whitelist', 'Expulsar quem não está na lista', 'check']]],
  ['Pacote de recursos', [['resource-pack', 'Link do pacote'], ['resource-pack-sha1', 'SHA-1 do pacote'], ['resource-pack-id', 'ID do pacote'],
    ['resource-pack-prompt', 'Mensagem ao jogador'], ['require-resource-pack', 'Exigir o pacote', 'check'],
    ['initial-enabled-packs', 'Pacotes de dados ativos'], ['initial-disabled-packs', 'Pacotes de dados desativados']]],
  ['Consulta e RCON', [['enable-query', 'Ligar consulta (query)', 'check'], ['query.port', 'Porta da consulta', 'number'], ['enable-rcon', 'Ligar RCON', 'check'],
    ['rcon.port', 'Porta do RCON', 'number'], ['rcon.password', 'Senha do RCON', 'password'], ['broadcast-console-to-ops', 'Mostrar console aos operadores', 'check'],
    ['broadcast-rcon-to-ops', 'Mostrar RCON aos operadores', 'check'], ['enable-jmx-monitoring', 'Monitoramento JMX', 'check']]]
];
const SECTIONS_NUKKIT = [
  ['Servidor', [['motd', 'Nome do servidor'], ['max-players', 'Máximo de jogadores', 'number'], ['server-port', 'Porta (UDP e TCP)', 'number'],
    ['xbox-auth', 'Exigir conta Xbox', 'check']]],
  ['Jogo', [['gamemode', 'Modo de jogo', choices(['0', '1', '2', '3'], MODES)], ['difficulty', 'Dificuldade', choices(['0', '1', '2', '3'], NUM)],
    ['hardcore', 'Hardcore', 'check'], ['pvp', 'PvP', 'check'], ['allow-flight', 'Permitir voo', 'check'],
    ['spawn-protection', 'Proteção do spawn (blocos)', 'number'], ['view-distance', 'Distância de visão', 'number']]],
  ['Acesso', [['white-list', 'Lista de permissão', 'check']]]
];
function props(bedrock, engine) { return !bedrock ? SECTIONS_JAVA : engine === 'dragonfly' ? SECTIONS_BEDROCK : SECTIONS_NUKKIT; }

class ServerPage {
  constructor(id, bedrock) {
    this.id = id;
    this.bedrock = bedrock;
    this.base = '/api/' + id + '/';
    this.after = 0;
    this.tab = 'console';
    this.state = '';
    this.root = $('#srv-' + id);
    this.build();
  }

  call(action, body) {
    return act(this.base + action, body).then(() => this.load()).catch(() => {});
  }

  build() {
    const ui = this.ui = {};
    const btn = (text, cls, onclick) => el('button', { className: 'btn ' + cls, textContent: text, onclick });
    ui.state = el('span', { className: 'tag' });
    ui.msg = el('p', { className: 'muted' });
    ui.version = el('select', { hidden: this.bedrock });
    ui.install = btn('Instalar servidor', 'primary', () => this.call('install', { version: ui.version.value }));
    ui.installBox = el('div', { className: 'panel' },
      el('h2', { textContent: this.bedrock ? 'Instalar o servidor Bedrock' : 'Instalar o PaperMC' }),
      el('p', { className: 'muted', textContent: this.bedrock
        ? 'Servidor Bedrock próprio, sem Geyser. Escolha o motor em Configurações: Nukkit (mais completo, usa Java) ou Dragonfly (leve, já incluído no app). Não é o servidor oficial da Mojang, que não roda em processadores de celular.'
        : 'Baixa o Java e o PaperMC. Em aparelhos antigos, prefira 1.20 ou 1.21.' }),
      el('div', { className: 'row' }, ui.version, ui.install));

    ui.address = el('code');
    ui.public = el('p', { className: 'muted' });
    ui.start = btn('Iniciar', 'primary', () => this.call('start'));
    ui.restart = btn('Reiniciar', '', () => this.call('restart'));
    ui.stop = btn('Parar', 'danger', () => this.call('stop'));
    ui.eula = el('input', { type: 'checkbox', onchange: () => this.call('eula', { accept: true }) });
    ui.eulaBox = el('label', { className: 'switch' }, ui.eula, 'Aceito o EULA da Mojang (aka.ms/MinecraftEULA)');

    ui.log = el('pre', { className: 'console' });
    ui.cmd = el('input', { className: 'grow', placeholder: 'Comando (ex.: op NomeDoJogador)' });
    const form = el('form', { className: 'row', onsubmit: e => { e.preventDefault(); if (ui.cmd.value) this.call('command', { cmd: ui.cmd.value }); ui.cmd.value = ''; } },
      ui.cmd, el('button', { className: 'btn primary', textContent: 'Enviar' }));
    const lines = (re) => [...ui.log.children].map(n => n.textContent).filter(t => !re || re.test(t)).join('\n');
    ui.copyBar = el('div', { className: 'row' },
      btn('Copiar tudo', '', () => copy(lines())),
      btn('Copiar erros e avisos', '', () => copy(lines(/ERROR|SEVERE|WARN|Exception|Error|\tat /))),
      btn('Limpar tela', '', () => ui.log.replaceChildren()),
      el('span', { className: 'muted', textContent: 'Toque numa linha para copiar só ela.' }));
    ui.log.onclick = e => { const n = e.target.closest('.console > div'); if (n && !getSelection().toString()) copy(n.textContent); };
    ui.players = el('div', { className: 'records' });
    ui.plugins = el('div', { className: 'records' });
    const jar = el('input', { type: 'file', accept: '.jar', multiple: true, hidden: true, onchange: async () => {
      for (const f of jar.files) await put(this.base + 'plugins/upload?name=' + encodeURIComponent(f.name), f).catch(e => toast(e.message));
      jar.value = '';
      this.loadPlugins();
    } });
    ui.backups = el('div', { className: 'records' });
    ui.props = el('div', { className: 'columns' });
    const repair = btn('Reinstalar Java e servidor', '', () => this.call('repair'));
    ui.update = btn(this.bedrock ? 'Atualizar para o mais recente' : 'Trocar para a versão', 'primary', () => this.call('install', { version: ui.version2.value }));
    ui.version2 = el('select', { hidden: this.bedrock });

    const panes = {
      console: el('div', null, ui.log, ui.copyBar, form),
      players: el('div', null, ui.players),
      plugins: el('div', null, el('div', { className: 'row' }, btn('Enviar plugin .jar', 'primary', () => jar.click()), jar), ui.plugins),
      backups: el('div', null, el('div', { className: 'row' }, btn('Criar backup agora', 'primary', () => this.call('backup').then(() => setTimeout(() => this.loadBackups(), 3000)))), ui.backups),
      config: el('div', null, ui.props, el('div', { className: 'row end' }, btn('Salvar configurações', 'primary', () => this.saveProps()))),
      version: el('div', { className: 'panel' }, el('div', { className: 'row' }, ui.version2, ui.update, repair))
    };
    const names = { console: 'Console', players: 'Jogadores', plugins: 'Plugins', backups: 'Backups', config: 'Configurações', version: 'Versão' };
    const tabs = el('div', { className: 'tabs' }, ...Object.keys(panes).map(k => {
      const b = el('button', { textContent: names[k], onclick: () => this.select(k) });
      b.dataset.tab = k;
      return b;
    }));
    ui.panes = panes;
    ui.tabs = tabs;
    ui.main = el('div', null,
      el('div', { className: 'panel' },
        el('div', { className: 'address' }, ui.address, btn('Copiar endereço', '', () => copy(ui.address.textContent))),
        ui.public, ui.eulaBox, el('div', { className: 'row' }, ui.start, ui.restart, ui.stop)),
      tabs, ...Object.values(panes));
    this.root.replaceChildren(
      el('div', { className: 'page-head' }, ui.msg, ui.state),
      ui.installBox, ui.main);
    ui.main.hidden = ui.installBox.hidden = true;
    this.select('console');
  }

  select(tab) {
    this.tab = tab;
    Object.entries(this.ui.panes).forEach(([k, p]) => { p.hidden = k !== tab; });
    Array.from(this.ui.tabs.children).forEach(b => b.setAttribute('aria-selected', b.dataset.tab === tab));
    if (!this.state) return;
    if (tab === 'plugins') this.loadPlugins();
    if (tab === 'backups') this.loadBackups();
    if (tab === 'config') this.loadProps();
  }

  async load() {
    let s;
    try { s = await api(this.base + 'status'); } catch (e) { return; }
    const ui = this.ui;
    this.state = s.state;
    tag(ui.state, STATES[s.state][0], STATES[s.state][1]);
    ui.msg.textContent = (s.message || '') + (s.restartNeeded ? ' Reinicie o servidor para aplicar as mudanças.' : '');
    ui.msg.className = s.state === 'ERROR' ? 'error' : 'muted';
    const has = !!s.version;
    ui.installBox.hidden = has;
    ui.main.hidden = !has;
    const installing = s.state === 'INSTALLING';
    ui.install.disabled = ui.update.disabled = installing;
    ui.install.textContent = installing ? 'Instalando…' : 'Instalar servidor';
    ui.address.textContent = s.ip + ':' + s.port;
    ui.public.textContent = (s.remoteAddr ? 'Pela internet: ' + s.remoteAddr + ' · ' : '') +
      'Versão ' + s.version + ' · ' + s.ramMb + ' MB · ' + s.cores + ' núcleo(s)' +
      (s.startedAt ? ' · no ar há ' + Math.floor((Date.now() - s.startedAt) / 60000) + ' min' : '');
    ui.eulaBox.hidden = s.eula;
    ui.eula.checked = s.eula;
    ui.start.disabled = !(s.state === 'STOPPED' || s.state === 'ERROR') || !s.eula;
    ui.stop.disabled = !(s.state === 'RUNNING' || s.state === 'STARTING');
    ui.restart.disabled = s.state !== 'RUNNING';
    const command = name => this.call('command', { cmd: name });
    ui.players.replaceChildren(...(s.players.length ? s.players.map(p => el('div', null,
      el('span', { className: 'grow', textContent: p }),
      el('button', { className: 'btn', textContent: 'Dar OP', onclick: () => command('op ' + p) }),
      el('button', { className: 'btn danger', textContent: 'Expulsar', onclick: () => command('kick ' + p) })))
      : [el('p', { className: 'muted', textContent: 'Ninguém conectado.' })]));
    if (!this.versionsAsked && !this.bedrock) {
      this.versionsAsked = true;
      api(this.base + 'versions').then(j => [ui.version, ui.version2].forEach(sel => {
        sel.replaceChildren(...j.versions.map(v => el('option', { value: v, textContent: v })));
        const preferred = j.versions.find(v => v.startsWith('1.21.'));
        if (preferred) sel.value = preferred;
      })).catch(() => { this.versionsAsked = false; });
    }
  }

  async log() {
    if (this.ui.main.hidden || this.tab !== 'console') return;
    let j;
    try { j = await api(this.base + 'log?after=' + this.after); } catch (e) { return; }
    const p = this.ui.log;
    if (j.seq < this.after) p.replaceChildren();
    this.after = j.seq;
    if (!j.lines.length) return;
    const bottom = p.scrollTop + p.clientHeight >= p.scrollHeight - 30;
    p.append(...j.lines.map(l => el('div', { textContent: l.t, className: l.t.includes('[CellHost]') ? 'host' : /ERROR|SEVERE/.test(l.t) ? 'err' : l.t.includes('WARN') ? 'warn' : '' })));
    while (p.childElementCount > 400) p.firstChild.remove();
    if (bottom) p.scrollTop = p.scrollHeight;
  }

  records(box, items, empty, buttons) {
    box.replaceChildren(...(items.length ? items.map(x => el('div', null,
      el('span', { className: 'grow', textContent: x.name }),
      el('span', { className: 'muted', textContent: size(x.size) + ' · ' + date(x.modified) }),
      ...buttons(x))) : [el('p', { className: 'muted', textContent: empty })]));
  }

  deleter(kindName, name, reload) {
    return el('button', { className: 'btn danger', textContent: 'Excluir', onclick: async () => {
      if (await sure('Excluir ' + name + '?')) act(this.base + kindName + '/delete', { name }).then(reload);
    } });
  }

  async loadPlugins() {
    const j = await api(this.base + 'plugins');
    this.records(this.ui.plugins, j.plugins, this.bedrock ? 'Nenhum plugin instalado.' : 'Nenhum plugin Paper instalado.',
      x => [this.deleter('plugins', x.name, () => this.loadPlugins())]);
  }

  async loadBackups() {
    const j = await api(this.base + 'backups');
    this.records(this.ui.backups, j.backups, 'Nenhum backup ainda.', x => [
      el('button', { className: 'btn', textContent: 'Baixar', onclick: () => { location.href = this.base + 'backups/download?name=' + encodeURIComponent(x.name) + '&t=' + encodeURIComponent(token); } }),
      this.deleter('backups', x.name, () => this.loadBackups())]);
  }

  async loadProps() {
    const p = await api(this.base + 'props');
    const known = new Set();
    const field = ([key, label, type]) => {
      known.add(key);
      const v = p[key] === undefined ? '' : p[key];
      let input;
      if (Array.isArray(type)) {
        input = el('select', null, ...type.map(([val, t]) => el('option', { value: val, textContent: t })));
        input.value = v;
      } else if (type === 'check') input = el('input', { type: 'checkbox', checked: v === 'true' });
      else input = el('input', { type: type || 'text', value: v });
      input.dataset.key = key;
      return type === 'check' ? el('label', { className: 'switch' }, input, label) : el('label', null, label, input);
    };
    const out = [];
    if (this.bedrock) {
      known.add('engine');
      const sel = el('select', null, el('option', { value: 'dragonfly', textContent: 'Dragonfly: aceita o jogo atual (recomendado)' }), el('option', { value: 'nukkit', textContent: 'Nukkit: mais recursos, mas só aceita o jogo antigo (sem NetherNet no Android)' }));
      sel.value = p.engine;
      sel.dataset.key = 'engine';
      out.push(el('h3', { textContent: 'Motor do servidor', style: 'grid-column:1/-1;margin:0' }), el('label', null, 'Motor (só troca com o servidor parado)', sel));
    }
    props(this.bedrock, p.engine).forEach(([title, fields]) => {
      out.push(el('h3', { textContent: title, style: 'grid-column:1/-1;margin:14px 0 0' }));
      fields.forEach(f => out.push(field(f)));
    });
    const extra = Object.keys(p).filter(k => !known.has(k)).sort();
    if (extra.length) {
      out.push(el('h3', { textContent: 'Outras propriedades', style: 'grid-column:1/-1;margin:14px 0 0' }));
      extra.forEach(k => out.push(field([k, k])));
    }
    this.ui.props.replaceChildren(...out);
  }

  saveProps() {
    const o = {};
    this.ui.props.querySelectorAll('[data-key]').forEach(i => { o[i.dataset.key] = i.type === 'checkbox' ? String(i.checked) : i.value; });
    act(this.base + 'props', o).then(() => { toast('Configurações salvas'); this.loadProps(); this.load(); });
  }
}

const servers = {};
const RUNNING = ['STARTING', 'RUNNING', 'STOPPING'];
let edition = 'java';
const current = () => servers[edition === 'bedrock' ? 'bedrock' : 'mc'];

/** Mostra só a edição escolhida. Se um servidor estiver ligado, é sempre ele. */
function showEdition(s) {
  const on = RUNNING.includes(s.services.bedrock.state) ? 'bedrock' : RUNNING.includes(s.services.mc.state) ? 'java' : '';
  const next = on || s.config.mcEdition;
  const changed = next !== edition;
  edition = next;
  $$('#mcEdition button').forEach(b => {
    b.setAttribute('aria-pressed', b.dataset.edition === edition);
    b.disabled = !!on && b.dataset.edition !== on;
    b.title = b.disabled ? 'Pare o servidor para trocar de edição' : '';
  });
  $('#srv-mc').hidden = edition !== 'java';
  $('#srv-bedrock').hidden = edition !== 'bedrock';
  if (changed && view === 'mc') openServer();
}

function openServer() {
  const s = current();
  s.load().then(() => { s.select(s.tab); s.log(); });
}

function serversInit() {
  servers.mc = new ServerPage('mc', false);
  servers.bedrock = new ServerPage('bedrock', true);
  views.mc = () => { refresh().catch(() => {}); openServer(); };
  $$('#mcEdition button').forEach(b => { b.onclick = () => save({ mcEdition: b.dataset.edition }); });
}
function serversTick(tick) {
  if (view !== 'mc') return;
  if (tick % 2 === 0) refresh().catch(() => {});
  current().load();
  current().log();
}
