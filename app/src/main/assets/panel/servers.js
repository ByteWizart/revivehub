'use strict';
const STATES = { NOT_INSTALLED: ['Não instalado', ''], INSTALLING: ['Instalando', 'warn'], STOPPED: ['Parado', ''], STARTING: ['Iniciando', 'warn'], RUNNING: ['No ar', 'ok'], STOPPING: ['Parando', 'warn'], ERROR: ['Erro', 'bad'] };
const NUM = ['Pacífico', 'Fácil', 'Normal', 'Difícil'];
const MODES = ['Sobrevivência', 'Criativo', 'Aventura', 'Espectador'];
const choices = (values, labels) => values.map((v, i) => [v, labels[i]]);

const DIFFS_J = choices(['peaceful', 'easy', 'normal', 'hard'], NUM);
const MODES_J = choices(['survival', 'creative', 'adventure', 'spectator'], MODES);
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
class ServerPage {
  constructor(id) {
    this.id = id;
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
    ui.version = el('select');
    ui.install = btn('Instalar servidor', 'primary', () => this.call('install', { version: ui.version.value }));
    ui.installBox = el('div', { className: 'panel' },
      el('h2', { textContent: 'Instalar o PaperMC' }),
      el('p', { className: 'muted', textContent: 'Baixa o Java e o PaperMC. Em aparelhos antigos, prefira 1.20 ou 1.21.' }),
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
    const quick = [['Salvar mundo', 'save-all'], ['Dia', 'time set day'], ['Noite', 'time set night'], ['Sem chuva', 'weather clear'], ['Lista de jogadores', 'list'], ['TPS', 'tps']];
    ui.quick = el('div', { className: 'row' }, ...quick.map(([t, c]) => btn(t, '', () => this.call('command', { cmd: c }))));
    ui.log.onclick = e => { const n = e.target.closest('.console > div'); if (n && !getSelection().toString()) copy(n.textContent); };
    ui.players = el('div', { className: 'records' });
    ui.lists = el('div', null);
    ui.plugins = el('div', { className: 'records' });
    ui.found = el('div', { className: 'records' });
    ui.q = el('input', { className: 'grow', placeholder: 'Buscar plugins no Modrinth (ex.: EssentialsX, WorldEdit)' });
    const jar = el('input', { type: 'file', accept: '.jar', multiple: true, hidden: true, onchange: async () => {
      for (const f of jar.files) await put(this.base + 'plugins/upload?name=' + encodeURIComponent(f.name), f).catch(e => toast(e.message));
      jar.value = '';
      this.loadPlugins();
    } });
    ui.cfgList = el('select', { className: 'grow' });
    ui.cfgText = el('textarea', { className: 'console', spellcheck: false, style: 'width:100%;min-height:320px;user-select:text;white-space:pre;overflow:auto' });
    ui.adv = el('div', { className: 'columns' });
    ui.perfMsg = el('p', { className: 'muted' });
    ui.players2 = el('div', { className: 'row' });
    ui.backups = el('div', { className: 'records' });
    ui.props = el('div', { className: 'columns' });
    const repair = btn('Reinstalar Java e servidor', '', () => this.call('repair'));
    const reset = btn('Apagar o mundo', 'danger', async () => {
      if (await sure('Apagar o mundo atual? Faça um backup antes. O servidor precisa estar parado.', 'Apagar')) act(this.base + 'world/reset', {}).then(r => { toast(r.msg); this.load(); });
    });
    ui.update = btn('Trocar para a versão', 'primary', () => this.call('install', { version: ui.version2.value }));
    ui.version2 = el('select');

    const panes = {
      console: el('div', null, ui.log, ui.copyBar, ui.quick, form),
      players: el('div', null, ui.players, ui.lists),
      plugins: el('div', null,
        el('h3', { textContent: 'Instalados' }),
        el('div', { className: 'row' }, btn('Enviar plugin .jar', 'primary', () => jar.click()), jar), ui.plugins,
        el('h3', { textContent: 'Buscar e instalar (Modrinth)' }),
        el('form', { className: 'row', onsubmit: e => { e.preventDefault(); this.searchPlugins(); } }, ui.q, el('button', { className: 'btn primary', textContent: 'Buscar' })),
        ui.found),
      files: el('div', null,
        el('p', { className: 'muted', textContent: 'Edite os arquivos de configuração do servidor e dos plugins (yml, json, properties, toml…). Salvar exige reiniciar o servidor.' }),
        el('div', { className: 'row' }, ui.cfgList, btn('Abrir', '', () => this.openConfig()), btn('Salvar arquivo', 'primary', () => this.saveConfig())),
        ui.cfgText),
      backups: el('div', null, el('div', { className: 'row' }, btn('Criar backup agora', 'primary', () => this.call('backup').then(() => setTimeout(() => this.loadBackups(), 3000)))), ui.backups),
      config: el('div', null, ui.props, el('div', { className: 'row end' }, btn('Salvar configurações', 'primary', () => this.saveProps()))),
      perf: el('div', null,
        el('div', { className: 'panel' }, el('h2', { textContent: 'Deixar o servidor mais leve' }),
          el('p', { className: 'muted', textContent: 'Aplica de uma vez: distância de visão e simulação menores, menos mobs e menos entidades processadas, redstone e funis mais baratos e carregamento de chunks mais lento. O servidor roda mais fluido, com menos bichos e um mundo "menor" em volta de cada jogador.' }),
          el('div', { className: 'row' }, btn('Modo leve', 'primary', () => this.optimize('leve')), btn('Modo ultra leve', '', () => this.optimize('ultra'))),
          ui.perfMsg,
          el('p', { className: 'muted', textContent: 'Os arquivos de configuração do Paper só existem depois da primeira partida. Se algo ficar de fora, inicie o servidor uma vez, pare e aplique de novo. Depois é só reiniciar.' })),
        el('div', { className: 'panel' }, el('h2', { textContent: 'Plugins que ajudam' }),
          el('p', { className: 'muted', textContent: 'Chunky pré-gera o mundo: é o que mais alivia o celular, porque ele deixa de criar terreno novo enquanto vocês jogam. Use também um limite de borda (por exemplo /worldborder set 4000). O spark mostra o TPS e o que está pesando.' }),
          el('div', { className: 'row' }, btn('Instalar Chunky', '', () => this.installPlugin('chunky')), btn('Instalar spark', '', () => this.installPlugin('spark')))),
        el('div', { className: 'panel' }, el('h2', { textContent: 'Dicas que fazem diferença' }),
          el('p', { textContent: '• Em Ajustes do hub, ponha mais núcleos para o servidor: o Minecraft usa mais de um para chunks e rede.' }),
          el('p', { textContent: '• Deixe o celular carregando, com o modo desempenho e sem economia de bateria para o CellHost.' }),
          el('p', { textContent: '• Menos plugins é mais leve. Deixe só os que vocês realmente usam.' }),
          el('p', { textContent: '• Com 4 a 6 pessoas, view-distance 4 e simulation-distance 3 costumam bastar.' }))),
      advanced: el('div', null, ui.adv, el('div', { className: 'row end' }, btn('Salvar opções avançadas', 'primary', () => this.saveAdvanced()))),
      version: el('div', { className: 'panel' }, el('div', { className: 'row' }, ui.version2, ui.update, repair, reset))
    };
    const names = { console: 'Console', players: 'Jogadores', plugins: 'Plugins', files: 'Arquivos de config', backups: 'Backups', config: 'Configurações', perf: 'Desempenho', advanced: 'Avançado', version: 'Versão' };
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
    if (tab === 'players') this.loadLists();
    if (tab === 'config') this.loadProps();
    if (tab === 'files') this.loadConfigList();
    if (tab === 'advanced') this.loadAdvanced();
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
      el('button', { className: 'btn', textContent: 'Tirar OP', onclick: () => command('deop ' + p) }),
      el('button', { className: 'btn', textContent: 'Permitir (whitelist)', onclick: () => command('whitelist add ' + p) }),
      el('button', { className: 'btn danger', textContent: 'Expulsar', onclick: () => command('kick ' + p) }),
      el('button', { className: 'btn danger', textContent: 'Banir', onclick: async () => { if (await sure('Banir ' + p + '?')) command('ban ' + p); } })))
      : [el('p', { className: 'muted', textContent: 'Ninguém conectado.' })]));
    if (!this.versionsAsked) {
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
    const box = this.ui.plugins;
    box.replaceChildren(...(j.plugins.length ? j.plugins.map(x => el('div', null,
      el('span', { className: 'grow', textContent: x.name + (x.enabled ? '' : ' (desativado)') }),
      el('span', { className: 'muted', textContent: size(x.size) }),
      el('button', { className: 'btn', textContent: x.enabled ? 'Desativar' : 'Ativar', onclick: () => act(this.base + 'plugins/toggle', { name: x.name, enabled: !x.enabled }).then(() => this.loadPlugins()) }),
      this.deleter('plugins', x.name, () => this.loadPlugins())))
      : [el('p', { className: 'muted', textContent: 'Nenhum plugin instalado.' })]));
  }

  async searchPlugins() {
    const box = this.ui.found;
    box.replaceChildren(el('p', { className: 'muted', textContent: 'Buscando…' }));
    try {
      const j = await api(this.base + 'plugins/search?q=' + encodeURIComponent(this.ui.q.value));
      box.replaceChildren(...(j.results.length ? j.results.map(r => {
        const b = el('button', { className: 'btn primary', textContent: 'Instalar' });
        b.onclick = async () => {
          b.disabled = true; b.textContent = 'Baixando…';
          try { const k = await act(this.base + 'plugins/install', { id: r.id }); toast('Instalado: ' + k.name); b.textContent = 'Instalado'; this.loadPlugins(); }
          catch (e) { b.disabled = false; b.textContent = 'Instalar'; }
        };
        return el('div', null,
          el('span', { className: 'grow' }, el('strong', { textContent: r.title }), el('br'), el('span', { className: 'muted', textContent: r.description + ' · ' + r.downloads.toLocaleString('pt-BR') + ' downloads' })), b);
      }) : [el('p', { className: 'muted', textContent: 'Nada compatível com esta versão do servidor.' })]));
    } catch (e) { box.replaceChildren(el('p', { className: 'error', textContent: e.message })); }
  }

  async loadConfigList() {
    const j = await api(this.base + 'config/files');
    const keep = this.ui.cfgList.value;
    this.ui.cfgList.replaceChildren(...j.files.map(f => el('option', { value: f, textContent: f })));
    if (keep) this.ui.cfgList.value = keep;
    if (!j.files.length) this.ui.cfgText.value = '';
  }

  async openConfig() {
    const path = this.ui.cfgList.value;
    if (!path) return;
    try { this.ui.cfgText.value = (await api(this.base + 'config/read?path=' + encodeURIComponent(path))).text; this.cfgOpen = path; }
    catch (e) { toast(e.message); }
  }

  saveConfig() {
    if (!this.cfgOpen) return toast('Abra um arquivo primeiro');
    act(this.base + 'config/write', { path: this.cfgOpen, text: this.ui.cfgText.value }).then(() => { toast('Arquivo salvo. Reinicie o servidor.'); this.load(); });
  }

  async optimize(level) {
    this.ui.perfMsg.textContent = 'Aplicando…';
    try {
      const r = await act(this.base + 'optimize', { level });
      this.ui.perfMsg.textContent = r.applied + ' ajustes aplicados' + (r.skipped ? ', ' + r.skipped + ' ficaram de fora' : '') +
        (r.missing.length ? ' (faltam: ' + r.missing.join(', ') + ')' : '') + '. Reinicie o servidor.';
      this.load();
    } catch (e) { this.ui.perfMsg.textContent = e.message; }
  }

  installPlugin(id) {
    toast('Baixando…');
    return act(this.base + 'plugins/install', { id }).then(r => { toast('Instalado: ' + r.name); this.loadPlugins(); });
  }

  async loadAdvanced() {
    const a = await api(this.base + 'settings');
    const keyed = (k, input) => { input.dataset.key = k; return input; };
    const num = (k, label, min, max) => el('label', null, label, keyed(k, el('input', { type: 'number', min, max, value: a[k] })));
    this.ui.adv.replaceChildren(
      el('h3', { textContent: 'Java', style: 'grid-column:1/-1;margin:0' }),
      el('label', { style: 'grid-column:1/-1' }, 'Opções extras da JVM (uma linha, ex.: -XX:+UseG1GC -XX:MaxGCPauseMillis=100)', keyed('jvmArgs', el('input', { value: a.jvmArgs }))),
      el('h3', { textContent: 'Rotinas automáticas', style: 'grid-column:1/-1;margin:14px 0 0' }),
      num('autoBackupHours', 'Backup automático a cada N horas (0 = desligado)', 0, 168),
      num('maxBackups', 'Quantos backups guardar (0 = todos)', 0, 100),
      num('autoRestartHours', 'Reiniciar a cada N horas (0 = desligado)', 0, 168));
  }

  saveAdvanced() {
    const o = {};
    this.ui.adv.querySelectorAll('[data-key]').forEach(i => { o[i.dataset.key] = i.type === 'number' ? Number(i.value || 0) : i.value; });
    act(this.base + 'settings', o).then(() => { toast('Opções salvas'); this.load(); });
  }

  async loadLists() {
    const l = await api(this.base + 'lists');
    const running = this.state === 'RUNNING';
    const cmd = c => act(this.base + 'command', { cmd: c }).then(() => setTimeout(() => this.loadLists(), 1200));
    const group = (title, names, add, remove) => el('div', { className: 'panel' },
      el('h3', { textContent: title }),
      ...(names.length ? names.map(n => el('div', { className: 'row' }, el('span', { className: 'grow', textContent: n }),
        el('button', { className: 'btn danger', textContent: 'Remover', disabled: !running, onclick: () => cmd(remove + ' ' + n) }))) : [el('p', { className: 'muted', textContent: 'Vazio.' })]),
      (() => {
        const i = el('input', { className: 'grow', placeholder: 'Nome do jogador', disabled: !running });
        return el('form', { className: 'row', onsubmit: e => { e.preventDefault(); if (i.value.trim()) cmd(add + ' ' + i.value.trim()); i.value = ''; } },
          i, el('button', { className: 'btn primary', textContent: 'Adicionar', disabled: !running }));
      })());
    this.ui.lists.replaceChildren(
      el('p', { className: 'muted', textContent: running ? '' : 'Ligue o servidor para adicionar ou remover.' }),
      group('Operadores (OP)', l.ops, 'op', 'deop'), group('Lista de permissão (whitelist)', l.whitelist, 'whitelist add', 'whitelist remove'),
      group('Banidos', l.banned, 'ban', 'pardon'));
  }

  async loadBackups() {
    const j = await api(this.base + 'backups');
    this.records(this.ui.backups, j.backups, 'Nenhum backup ainda.', x => [
      el('button', { className: 'btn', textContent: 'Baixar', onclick: () => { location.href = this.base + 'backups/download?name=' + encodeURIComponent(x.name) + '&t=' + encodeURIComponent(token); } }),
      el('button', { className: 'btn', textContent: 'Restaurar', onclick: async () => {
        if (await sure('Trocar o mundo atual por ' + x.name + '? O mundo de agora será apagado.', 'Restaurar')) act(this.base + 'backups/restore', { name: x.name }).then(r => { toast(r.msg); this.load(); });
      } }),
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
    SECTIONS_JAVA.forEach(([title, fields]) => {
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

function openServer() {
  const s = servers.mc;
  s.load().then(() => { s.select(s.tab); s.log(); });
}

function serversInit() {
  servers.mc = new ServerPage('mc');
  views.mc = () => { refresh().catch(() => {}); openServer(); };
}
function serversTick(tick) {
  if (view !== 'mc') return;
  if (tick % 2 === 0) refresh().catch(() => {});
  servers.mc.load();
  servers.mc.log();
}
