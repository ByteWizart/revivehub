'use strict';
const STATES = { NOT_INSTALLED: ['Não instalado', ''], INSTALLING: ['Instalando', 'warn'], STOPPED: ['Parado', ''], STARTING: ['Iniciando', 'warn'], RUNNING: ['No ar', 'ok'], STOPPING: ['Parando', 'warn'], ERROR: ['Erro', 'bad'] };
const NUM = ['Pacífico', 'Fácil', 'Normal', 'Difícil'];
const MODES = ['Sobrevivência', 'Criativo', 'Aventura', 'Espectador'];
const choices = (values, labels) => values.map((v, i) => [v, labels[i]]);

function props(bedrock) {
  if (bedrock) {
    return [['motd', 'Nome do servidor'], ['max-players', 'Máximo de jogadores', 'number'], ['server-port', 'Porta (TCP e UDP)', 'number'],
      ['xbox-auth', 'Exigir conta Xbox', 'check']];
  }
  const common = [['motd', 'Nome do servidor'], ['max-players', 'Máximo de jogadores', 'number'], ['server-port', 'Porta TCP', 'number'],
    ['difficulty', 'Dificuldade', choices(['peaceful', 'easy', 'normal', 'hard'], NUM)],
    ['gamemode', 'Modo de jogo', choices(['survival', 'creative', 'adventure', 'spectator'], MODES)],
    ['view-distance', 'Distância de visão', 'number'], ['spawn-protection', 'Proteção do spawn (blocos)', 'number'],
    ['pvp', 'PvP', 'check'], ['hardcore', 'Hardcore', 'check'], ['allow-flight', 'Permitir voo', 'check'], ['white-list', 'Lista de permissão', 'check']];
  return common.concat([['simulation-distance', 'Distância de simulação', 'number'], ['online-mode', 'Só contas originais', 'check'], ['enable-command-block', 'Blocos de comando', 'check']]);
}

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
        ? 'Servidor Bedrock nativo (Dragonfly), já incluído no app. Aceita o jogo mais novo (NetherNet) e o antigo (RakNet). Não usa Java nem Geyser. Não é o servidor oficial da Mojang, que não roda em processadores de celular.'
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
      console: el('div', null, ui.log, form),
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
    this.records(this.ui.plugins, j.plugins, this.bedrock ? 'O servidor Bedrock nativo não usa plugins.' : 'Nenhum plugin Paper instalado.',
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
    this.ui.props.replaceChildren(...props(this.bedrock).map(([key, label, type]) => {
      let input;
      if (Array.isArray(type)) {
        input = el('select', null, ...type.map(([v, t]) => el('option', { value: v, textContent: t })));
        input.value = p[key];
      } else if (type === 'check') input = el('input', { type: 'checkbox', checked: p[key] === 'true' });
      else input = el('input', { type: type || 'text', value: p[key] });
      input.dataset.key = key;
      return type === 'check' ? el('label', { className: 'switch' }, input, label) : el('label', null, label, input);
    }));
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
