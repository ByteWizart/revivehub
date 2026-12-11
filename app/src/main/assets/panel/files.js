'use strict';
const fm = { path: '', items: [], sel: new Set(), anchor: null, back: [], fwd: [], clip: null, sort: 'name', desc: false, grid: false, req: 0 };
const IMG = ['png', 'jpg', 'jpeg', 'gif', 'webp', 'bmp'];
const VIDEO = ['mp4', 'webm', 'mov', 'm4v'];
const AUDIO = ['mp3', 'wav', 'ogg', 'm4a', 'flac'];
const TEXT = ['txt', 'md', 'json', 'yml', 'yaml', 'properties', 'log', 'conf', 'ini', 'xml', 'csv', 'sh', 'kt', 'java', 'js', 'css', 'html', 'py'];

const ext = n => n.includes('.') ? n.slice(n.lastIndexOf('.') + 1).toLowerCase() : '';
const join = (a, b) => a ? a + '/' + b : b;
const parent = p => p.includes('/') ? p.slice(0, p.lastIndexOf('/')) : '';
const fileUrl = (kind, path) => '/api/files/' + kind + '?path=' + encodeURIComponent(path) + '&t=' + encodeURIComponent(token);
const kind = x => x.dir ? 'Pasta' : IMG.includes(ext(x.name)) ? 'Imagem' : VIDEO.includes(ext(x.name)) ? 'Vídeo'
  : AUDIO.includes(ext(x.name)) ? 'Áudio' : ext(x.name) ? 'Arquivo ' + ext(x.name).toUpperCase() : 'Arquivo';

async function openDir(path, fromHistory) {
  const req = ++fm.req;
  let j;
  try {
    j = await api('/api/files?path=' + encodeURIComponent(path));
  } catch (e) {
    $('#fList').replaceChildren();
    $('#fEmpty').hidden = false;
    $('#fEmpty').textContent = e.message;
    return;
  }
  if (req !== fm.req) return;
  const changed = j.path !== fm.path;
  if (changed && !fromHistory) { fm.back.push(fm.path); fm.fwd = []; }
  fm.path = j.path;
  fm.items = j.items;
  if (changed) { fm.sel.clear(); fm.anchor = null; $('#fSearch').value = ''; $('#fPane').scrollTop = 0; }
  else fm.sel.forEach(n => { if (!j.items.some(x => x.name === n)) fm.sel.delete(n); });
  $('#fFree').textContent = gb(j.freeMb) + ' livres';
  drawPath();
  drawTree();
  drawItems();
}

function drawPath() {
  const nodes = [el('button', { textContent: 'Armazenamento', onclick: () => openDir('') })];
  let acc = '';
  fm.path.split('/').filter(Boolean).forEach(seg => {
    acc = join(acc, seg);
    const target = acc;
    nodes.push(el('span', { textContent: '›' }), el('button', { textContent: seg, onclick: () => openDir(target) }));
  });
  $('#fPath').replaceChildren(...nodes);
  $('#fPath').scrollLeft = 1e6;
}

// Painel lateral: a raiz, o caminho até a pasta atual e as subpastas dela.
const roots = { list: [] };
function drawTree() {
  if (!fm.path) roots.list = fm.items.filter(x => x.dir).map(x => x.name);
  const parts = fm.path.split('/').filter(Boolean);
  const rows = [];
  const row = (label, path, depth) => {
    const b = el('button', { onclick: () => openDir(path) }, icon('folder'), label);
    b.style.paddingLeft = (8 + depth * 14) + 'px';
    if (path === fm.path) b.setAttribute('aria-current', 'true');
    dropTarget(b, path);
    rows.push(b);
  };
  row('Armazenamento', '', 0);
  const branch = depth => {
    const path = parts.slice(0, depth).join('/');
    if (depth === parts.length) fm.items.filter(x => x.dir).forEach(x => row(x.name, join(path, x.name), depth + 1));
  };
  const walk = depth => {
    if (!parts.length) return branch(0);
    const names = depth === 0 && roots.list.length ? roots.list : [parts[depth]];
    names.forEach(n => {
      const path = join(parts.slice(0, depth).join('/'), n);
      row(n, path, depth + 1);
      if (n === parts[depth]) { if (depth + 1 === parts.length) branch(depth + 1); else walk(depth + 1); }
    });
  };
  walk(0);
  $('#fTree').replaceChildren(...rows);
}

function visible() {
  const q = $('#fSearch').value.trim().toLowerCase();
  const key = {
    name: x => x.name.toLowerCase(), date: x => x.modified, size: x => x.size, type: x => kind(x)
  }[fm.sort];
  return fm.items.filter(x => !q || x.name.toLowerCase().includes(q)).sort((a, b) => {
    if (a.dir !== b.dir) return a.dir ? -1 : 1;
    const ka = key(a), kb = key(b);
    const c = typeof ka === 'string' ? ka.localeCompare(kb, 'pt-BR', { numeric: true }) : ka - kb;
    return fm.desc ? -c : c;
  });
}

function fileIcon(x) {
  const s = el('i', { className: 'ficon' });
  if (x.dir) { s.classList.add('folder'); s.append(icon('folder')); return s; }
  if (IMG.includes(ext(x.name))) {
    const img = el('img', { loading: 'lazy', alt: '', src: fileUrl('thumb', join(fm.path, x.name)) });
    img.onerror = () => { s.classList.add('file'); s.textContent = 'IMG'; };
    s.append(img);
  } else {
    s.classList.add('file');
    s.textContent = ext(x.name).slice(0, 4).toUpperCase();
  }
  return s;
}

function drawItems() {
  const list = visible();
  const box = $('#fList');
  box.className = 'items ' + (fm.grid ? 'grid' : 'list');
  $('#fCols').hidden = fm.grid;
  box.replaceChildren(...list.map(x => {
    const row = el('div', { className: 'item', tabIndex: 0, title: x.name, draggable: true },
      el('div', { className: 'name' }, fileIcon(x), el('b', { textContent: x.name })),
      el('span', { textContent: date(x.modified) }),
      el('span', { textContent: kind(x) }),
      el('span', { textContent: x.dir ? '' : size(x.size) }));
    row.setAttribute('role', 'option');
    row.dataset.name = x.name;
    wireItem(row, x, list);
    return row;
  }));
  $('#fEmpty').hidden = list.length > 0;
  $('#fEmpty').textContent = $('#fSearch').value ? 'Nada encontrado nesta pasta.' : 'Pasta vazia. Arraste arquivos para cá ou use Enviar.';
  $('#fCount').textContent = list.length + (list.length === 1 ? ' item' : ' itens');
  paintSelection();
}

function paintSelection() {
  const cut = fm.clip && fm.clip.move ? new Set(fm.clip.paths) : null;
  $$('#fList .item').forEach(r => {
    r.setAttribute('aria-selected', fm.sel.has(r.dataset.name));
    r.classList.toggle('cut', !!cut && cut.has(join(fm.path, r.dataset.name)));
  });
  const n = fm.sel.size;
  const bytes = fm.items.filter(x => fm.sel.has(x.name)).reduce((t, x) => t + x.size, 0);
  $('#fSel').textContent = n ? n + (n === 1 ? ' selecionado' : ' selecionados') + (bytes ? ' · ' + size(bytes) : '') : '';
  $$('#fm [data-act]').forEach(b => {
    const a = b.dataset.act;
    b.disabled = a === 'paste' ? !fm.clip : a === 'rename' ? n !== 1 : n === 0;
  });
  $('#fBack').disabled = !fm.back.length;
  $('#fFwd').disabled = !fm.fwd.length;
  $('#fUpDir').disabled = !fm.path;
}

const selected = () => fm.items.filter(x => fm.sel.has(x.name));
const touch = () => window.matchMedia('(pointer: coarse)').matches;

function wireItem(row, x, list) {
  let held = false, timer;
  const only = () => { fm.sel = new Set([x.name]); fm.anchor = x.name; };
  row.onclick = e => {
    if (held) { held = false; return; }
    if (e.shiftKey && fm.anchor) {
      const a = list.findIndex(i => i.name === fm.anchor), b = list.indexOf(x);
      fm.sel = new Set(list.slice(Math.min(a, b), Math.max(a, b) + 1).map(i => i.name));
    } else if (e.ctrlKey || e.metaKey || (touch() && fm.sel.size)) {
      // No toque, depois do primeiro item selecionado, tocar marca ou desmarca.
      if (fm.sel.has(x.name)) fm.sel.delete(x.name); else fm.sel.add(x.name);
      fm.anchor = x.name;
    } else if (touch()) {
      return open(x);
    } else only();
    paintSelection();
  };
  row.ondblclick = () => open(x);
  row.ontouchstart = () => {
    held = false;
    timer = setTimeout(() => { held = true; fm.sel.add(x.name); fm.anchor = x.name; paintSelection(); }, 500);
  };
  row.ontouchend = row.ontouchmove = () => clearTimeout(timer);
  row.oncontextmenu = e => {
    e.preventDefault();
    e.stopPropagation();
    if (!fm.sel.has(x.name)) only();
    paintSelection();
    showMenu(e.clientX, e.clientY);
  };
  row.ondragstart = e => {
    if (!fm.sel.has(x.name)) { only(); paintSelection(); }
    e.dataTransfer.setData('text/cellhost', JSON.stringify(selected().map(i => join(fm.path, i.name))));
    e.dataTransfer.effectAllowed = 'move';
  };
  if (x.dir) dropTarget(row, join(fm.path, x.name));
}

function dropTarget(node, path) {
  node.ondragover = e => { e.preventDefault(); e.stopPropagation(); node.classList.add('drop'); };
  node.ondragleave = () => node.classList.remove('drop');
  node.ondrop = e => {
    e.preventDefault();
    e.stopPropagation();
    node.classList.remove('drop');
    const data = e.dataTransfer.getData('text/cellhost');
    if (data) transfer(JSON.parse(data), path, true);
    else upload(e.dataTransfer.files, path);
  };
}

function showMenu(x, y) {
  const n = fm.sel.size;
  const one = n === 1 ? selected()[0] : null;
  const entries = n ? [
    one && ['Abrir', () => open(one)],
    ['Baixar', download],
    ['Recortar', () => clip(true)],
    ['Copiar', () => clip(false)],
    one && one.dir && fm.clip && ['Colar dentro', () => paste(join(fm.path, one.name))],
    one && ['Renomear', rename],
    ['Excluir', remove],
    one && ['Propriedades', () => properties(one)]
  ] : [
    ['Nova pasta', newFolder],
    ['Enviar arquivos', () => $('#fInput').click()],
    fm.clip && ['Colar', () => paste(fm.path)],
    ['Selecionar tudo', selectAll],
    ['Atualizar', () => openDir(fm.path, true)]
  ];
  const menu = $('#menu');
  menu.replaceChildren(...entries.filter(Boolean).map(([label, fn]) =>
    el('button', { textContent: label, onclick: () => { menu.hidden = true; fn(); } })));
  menu.hidden = false;
  menu.style.left = Math.max(4, Math.min(x, innerWidth - menu.offsetWidth - 4)) + 'px';
  menu.style.top = Math.max(4, Math.min(y, innerHeight - menu.offsetHeight - 4)) + 'px';
}

async function open(x) {
  const path = join(fm.path, x.name);
  if (x.dir) return openDir(path);
  const e = ext(x.name);
  const src = fileUrl('preview', path);
  let body;
  if (IMG.includes(e)) body = el('img', { src, alt: x.name });
  else if (VIDEO.includes(e)) body = el('video', { src, controls: true, autoplay: true });
  else if (AUDIO.includes(e)) body = el('audio', { src, controls: true, autoplay: true });
  else if (TEXT.includes(e)) {
    body = el('pre', { textContent: 'Carregando…' });
    api('/api/files/text?path=' + encodeURIComponent(path))
      .then(j => { body.textContent = j.text || '(vazio)'; }, err => { body.textContent = err.message; });
  } else body = el('p', { className: 'muted', textContent: 'Sem visualização para este tipo (' + size(x.size) + ').' });
  if (await dialog(x.name, body, [['Baixar', 'dl'], ['Fechar', '', 'primary']]) === 'dl') location.href = fileUrl('download', path);
}

function download() {
  selected().forEach((x, i) => setTimeout(() => {
    const a = el('a', { href: fileUrl(x.dir ? 'zip' : 'download', join(fm.path, x.name)), download: '' });
    document.body.append(a);
    a.click();
    a.remove();
  }, i * 400));
}
function clip(move) {
  fm.clip = { move, paths: selected().map(x => join(fm.path, x.name)) };
  paintSelection();
  toast(fm.clip.paths.length + (move ? ' item(ns) recortado(s)' : ' item(ns) copiado(s)'));
}
async function transfer(paths, to, move) {
  let failed = 0;
  for (const path of paths) {
    try { await api('/api/files/' + (move ? 'move' : 'copy'), { path, to }); } catch (e) { failed++; }
  }
  if (failed) toast(failed + ' item(ns) não puderam ser ' + (move ? 'movidos' : 'copiados'));
  openDir(fm.path, true);
}
async function paste(to) {
  if (!fm.clip) return;
  const { paths, move } = fm.clip;
  if (move) fm.clip = null;
  await transfer(paths, to, move);
}
async function rename() {
  const x = selected()[0];
  if (!x) return;
  const name = await ask('Renomear', x.name);
  if (!name || name === x.name) return;
  await act('/api/files/rename', { path: join(fm.path, x.name), name });
  fm.sel = new Set([name]);
  openDir(fm.path, true);
}
async function remove() {
  const items = selected();
  if (!items.length || !await sure(items.length === 1 ? 'Excluir “' + items[0].name + '”?' : 'Excluir ' + items.length + ' itens?')) return;
  for (const x of items) await act('/api/files/delete', { path: join(fm.path, x.name) }).catch(() => {});
  fm.sel.clear();
  openDir(fm.path, true);
}
async function newFolder() {
  const name = await ask('Nova pasta', 'Nova pasta');
  if (!name) return;
  await act('/api/files/mkdir', { path: fm.path, name });
  openDir(fm.path, true);
}
function properties(x) {
  const rows = [['Tipo', kind(x)], ['Local', '/' + fm.path], ['Tamanho', x.dir ? '—' : size(x.size)], ['Modificado', date(x.modified)]];
  dialog(x.name, el('div', null, ...rows.map(([k, v]) => el('p', null, el('span', { className: 'muted', textContent: k + ': ' }), v))), [['Fechar', '', 'primary']]);
}
function selectAll() {
  fm.sel = new Set(visible().map(x => x.name));
  paintSelection();
}

let queue = Promise.resolve();
function upload(files, to) {
  Array.from(files || []).forEach((f, i, all) => {
    queue = queue.then(async () => {
      try {
        await put('/api/files/upload?path=' + encodeURIComponent(to) + '&name=' + encodeURIComponent(f.name), f,
          pct => { $('#fProg').textContent = 'Enviando ' + (i + 1) + '/' + all.length + ': ' + pct + '%'; });
      } catch (e) { toast(f.name + ': ' + e.message); }
      $('#fProg').textContent = '';
      if (i === all.length - 1) openDir(fm.path, true);
    });
  });
}

function filesInit() {
  try { fm.grid = localStorage.getItem('grid') === '1'; } catch (e) {}
  views.files = () => openDir(fm.path, true);
  $('#fBack').onclick = () => { fm.fwd.push(fm.path); openDir(fm.back.pop(), true); };
  $('#fFwd').onclick = () => { fm.back.push(fm.path); openDir(fm.fwd.pop(), true); };
  $('#fUpDir').onclick = () => openDir(parent(fm.path));
  $('#fSearch').oninput = drawItems;
  $('#fView').onclick = () => {
    fm.grid = !fm.grid;
    try { localStorage.setItem('grid', fm.grid ? '1' : '0'); } catch (e) {}
    drawItems();
  };
  $$('#fCols [data-sort]').forEach(b => {
    b.onclick = () => {
      fm.desc = fm.sort === b.dataset.sort ? !fm.desc : false;
      fm.sort = b.dataset.sort;
      drawItems();
    };
  });
  $('#fNew').onclick = newFolder;
  $('#fUpload').onclick = () => $('#fInput').click();
  $('#fInput').onchange = e => { upload(e.target.files, fm.path); e.target.value = ''; };
  const actions = { download, cut: () => clip(true), copy: () => clip(false), paste: () => paste(fm.path), rename, delete: remove };
  $$('#fm [data-act]').forEach(b => { b.onclick = actions[b.dataset.act]; });
  const pane = $('#fPane');
  pane.onclick = e => { if (!e.target.closest('.item,.cols')) { fm.sel.clear(); paintSelection(); } };
  pane.oncontextmenu = e => { e.preventDefault(); fm.sel.clear(); paintSelection(); showMenu(e.clientX, e.clientY); };
  pane.ondragover = e => { e.preventDefault(); if (e.dataTransfer.types.includes('Files')) pane.classList.add('over'); };
  pane.ondragleave = e => { if (!pane.contains(e.relatedTarget)) pane.classList.remove('over'); };
  pane.ondrop = e => { e.preventDefault(); pane.classList.remove('over'); upload(e.dataTransfer.files, fm.path); };
  document.addEventListener('click', e => { if (!e.target.closest('#menu')) $('#menu').hidden = true; });
  document.addEventListener('keydown', e => {
    if (e.key === 'Escape') $('#menu').hidden = true;
    if (view !== 'files' || $('#dlg').open || /INPUT|TEXTAREA|SELECT/.test(e.target.tagName)) return;
    const mod = e.ctrlKey || e.metaKey;
    if (e.key === 'Delete') remove();
    else if (e.key === 'F2') rename();
    else if (e.key === 'Enter' && fm.sel.size === 1) { e.preventDefault(); open(selected()[0]); }
    else if (e.key === 'Backspace') { e.preventDefault(); if (fm.path) openDir(parent(fm.path)); }
    else if (mod && e.key === 'a') { e.preventDefault(); selectAll(); }
    else if (mod && e.key === 'c' && fm.sel.size) clip(false);
    else if (mod && e.key === 'x' && fm.sel.size) clip(true);
    else if (mod && e.key === 'v') paste(fm.path);
  });
}
