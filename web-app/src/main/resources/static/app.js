'use strict';

// ------------------------------------------------------------------ utilidades

const $ = (sel) => document.querySelector(sel);
const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const fmtDate = (iso) => (iso ? new Date(iso).toLocaleString('pt-BR') : '—');
const short = (h) => (h ? `${h.slice(0, 10)}…${h.slice(-6)}` : '—');

const SERVER_CLASS = { 'WEB-01': 's1', 'WEB-02': 's2' };

/** Registra no topo e no log qual servidor atendeu a requisição (RF07). */
function registerServer(servidor, method, path, status) {
  const name = servidor || 'HAProxy (nenhuma instância web disponível)';
  const el = $('#served-name');
  el.textContent = name;
  el.className = `served-name ${SERVER_CLASS[servidor] || 'none'}`;
  const li = document.createElement('li');
  li.innerHTML = `<span class="pill ${SERVER_CLASS[servidor] || 'none'}">${esc(name)}</span>
    <code>${esc(method)} ${esc(path)}</code> <span class="status ${status < 400 ? 'ok' : 'err'}">${status}</span>
    <span class="muted">${new Date().toLocaleTimeString('pt-BR')}</span>`;
  const log = $('#request-log');
  log.prepend(li);
  while (log.children.length > 8) log.lastChild.remove();
}

/** Chamada à API via HAProxy. `silent` não atualiza o indicador (usado nas atualizações automáticas). */
async function api(path, { method = 'GET', body, silent = false } = {}) {
  let res;
  try {
    res = await fetch(path, {
      method,
      cache: 'no-store',
      headers: body ? { 'Content-Type': 'application/json' } : {},
      body: body ? JSON.stringify(body) : undefined,
    });
  } catch (err) {
    if (!silent) registerServer(null, method, path, 0);
    throw new Error('Sem resposta do balanceador (HAProxy indisponível?)');
  }
  let data = null;
  try { data = await res.json(); } catch { /* resposta sem JSON (ex.: 503 do HAProxy) */ }
  const servidor = res.headers.get('X-Servidor') || data?.servidor || null;
  if (!silent) registerServer(servidor, method, path, res.status);
  if (!res.ok) {
    const err = new Error(data?.erro || (res.status === 503 && !servidor
      ? 'Nenhuma instância web disponível (HAProxy respondeu 503)' : `HTTP ${res.status}`));
    err.status = res.status;
    err.data = data;
    throw err;
  }
  return data;
}

function showResult(el, ok, html) {
  el.className = `result ${ok ? 'ok' : 'err'}`;
  el.innerHTML = html;
}

function replicaDetails(replicas) {
  if (!replicas?.length) return '';
  return `<ul class="replicas">${replicas.map((r) => `<li class="${r.armazenado ? 'ok' : 'err'}">
    ${r.armazenado ? '✔' : '✖'} <b>${esc(r.no)}</b>: ${esc(r.detalhe)}</li>`).join('')}</ul>`;
}

function blockSummary(data) {
  const b = data.bloco;
  return `<b>Bloco #${b.index} confirmado</b> por ${esc(data.confirmacoes.join(' + '))}<br>
    <span class="hash">hash ${esc(b.hash)}</span>${replicaDetails(data.replicas)}`;
}

function errorSummary(err) {
  return `<b>${esc(err.message)}</b>${replicaDetails(err.data?.replicas)}`;
}

function sourceText(data) {
  const trail = (data.tentativas || []).filter((t) => !t.endsWith(': ok'));
  let txt = `Dados lidos de <b>${esc(data.fonte)}</b>`;
  if (data.fonteIntegra === false) txt += ' <span class="badge err">cadeia com integridade violada</span>';
  if (trail.length) txt += ` <span class="muted">(caminho alternativo: ${esc(trail.join('; '))})</span>`;
  return txt;
}

// ------------------------------------------------------------------ abas

document.querySelectorAll('.tab').forEach((btn) => btn.addEventListener('click', () => {
  document.querySelectorAll('.tab').forEach((b) => b.classList.toggle('active', b === btn));
  document.querySelectorAll('.panel').forEach((p) => p.classList.toggle('active', p.id === `tab-${btn.dataset.tab}`));
  const loaders = { imoveis: loadProperties, transferencia: loadProperties, historico: loadProperties, blockchain: loadChain, nos: loadNodes };
  loaders[btn.dataset.tab]?.();
}));

// ------------------------------------------------------------------ imóveis (RF01, RF02)

let properties = [];

async function loadProperties() {
  const tbody = $('#tbody-imoveis');
  try {
    const data = await api('/api/imoveis');
    properties = data.imoveis;
    $('#source-imoveis').innerHTML = sourceText(data);
    tbody.innerHTML = properties.length ? properties.map((p) => `<tr>
      <td><code>${esc(p.imovelId)}</code></td>
      <td>${esc(p.endereco)}</td>
      <td><b>${esc(p.proprietario)}</b></td>
      <td>${fmtDate(p.dataRegistro)}</td>
      <td class="num">${p.transferencias}</td>
      <td class="actions">
        <button class="link" data-act="transferir" data-id="${esc(p.imovelId)}">Transferir</button>
        <button class="link" data-act="historico" data-id="${esc(p.imovelId)}">Histórico</button>
      </td></tr>`).join('') : '<tr><td colspan="6" class="muted">Nenhum imóvel cadastrado.</td></tr>';
  } catch (err) {
    $('#source-imoveis').innerHTML = '';
    tbody.innerHTML = `<tr><td colspan="6" class="err-text">${esc(err.message)}</td></tr>`;
    properties = [];
  }
  fillSelects();
}

function fillSelects() {
  for (const id of ['#select-transferencia', '#select-historico']) {
    const sel = $(id);
    const current = sel.value;
    sel.innerHTML = properties.length
      ? properties.map((p) => `<option value="${esc(p.imovelId)}">${esc(p.imovelId)} · ${esc(p.endereco)}</option>`).join('')
      : '<option value="">(nenhum imóvel)</option>';
    if (properties.some((p) => p.imovelId === current)) sel.value = current;
  }
  updateCurrentOwner();
}

function updateCurrentOwner() {
  const p = properties.find((x) => x.imovelId === $('#select-transferencia').value);
  $('#atual-transferencia').innerHTML = p ? `Proprietário atual: <b>${esc(p.proprietario)}</b>` : '';
}
$('#select-transferencia').addEventListener('change', updateCurrentOwner);

$('#tbody-imoveis').addEventListener('click', (e) => {
  const btn = e.target.closest('button[data-act]');
  if (!btn) return;
  const tab = btn.dataset.act === 'transferir' ? 'transferencia' : 'historico';
  document.querySelector(`.tab[data-tab="${tab}"]`).click();
  setTimeout(() => {
    $(`#select-${tab}`).value = btn.dataset.id;
    updateCurrentOwner();
    if (tab === 'historico') $('#form-historico').requestSubmit();
  }, 300);
});

$('#form-cadastro').addEventListener('submit', async (e) => {
  e.preventDefault();
  const form = e.target;
  const btn = form.querySelector('button');
  btn.disabled = true;
  const body = Object.fromEntries(new FormData(form));
  try {
    const data = await api('/api/imoveis', { method: 'POST', body });
    showResult($('#result-cadastro'), true, `Imóvel <b>${esc(data.bloco.data.imovelId)}</b> cadastrado. ${blockSummary(data)}`);
    form.reset();
    loadProperties();
  } catch (err) {
    showResult($('#result-cadastro'), false, errorSummary(err));
  } finally {
    btn.disabled = false;
  }
});

$('#btn-refresh-imoveis').addEventListener('click', loadProperties);

// ------------------------------------------------------------------ transferência (RF03)

$('#form-transferencia').addEventListener('submit', async (e) => {
  e.preventDefault();
  const form = e.target;
  const btn = form.querySelector('button');
  const { imovelId, novoProprietario } = Object.fromEntries(new FormData(form));
  if (!imovelId) return;
  btn.disabled = true;
  try {
    const data = await api(`/api/imoveis/${encodeURIComponent(imovelId)}/transferencias`, { method: 'POST', body: { novoProprietario } });
    const d = data.bloco.data;
    showResult($('#result-transferencia'), true,
      `<b>${esc(d.imovelId)}</b>: ${esc(d.proprietarioAnterior)} → <b>${esc(d.novoProprietario)}</b>. ${blockSummary(data)}`);
    form.querySelector('input').value = '';
    loadProperties();
  } catch (err) {
    showResult($('#result-transferencia'), false, errorSummary(err));
  } finally {
    btn.disabled = false;
  }
});

// ------------------------------------------------------------------ histórico (RF04)

$('#form-historico').addEventListener('submit', async (e) => {
  e.preventDefault();
  const id = $('#select-historico').value;
  if (!id) return;
  const tl = $('#timeline');
  try {
    const data = await api(`/api/imoveis/${encodeURIComponent(id)}/historico`);
    $('#source-historico').innerHTML = sourceText(data);
    tl.innerHTML = data.eventos.map((ev, i) => `<li class="${i === data.eventos.length - 1 ? 'current' : ''}">
      <div class="tl-head"><span class="badge ${ev.operacao === 'CADASTRO' ? 'info' : 'warn'}">${ev.operacao}</span>
        <span class="muted">bloco #${ev.bloco} · ${fmtDate(ev.timestamp)}</span></div>
      <div>${ev.proprietarioAnterior ? `${esc(ev.proprietarioAnterior)} → ` : ''}<b>${esc(ev.proprietario)}</b>
        ${i === data.eventos.length - 1 ? '<span class="badge ok">proprietário atual</span>' : ''}</div>
      <div class="hash">${esc(ev.hash)}</div></li>`).join('');
  } catch (err) {
    $('#source-historico').innerHTML = '';
    tl.innerHTML = `<li class="err-text">${esc(err.message)}</li>`;
  }
});

// ------------------------------------------------------------------ blockchain (RF05)

async function loadChain() {
  const box = $('#chain');
  const no = $('#select-no-blockchain').value;
  try {
    const data = await api(`/api/blockchain${no ? `?no=${encodeURIComponent(no)}` : ''}`);
    $('#source-chain').innerHTML = `${sourceText(data)} · <b>${data.altura}</b> blocos`;
    box.innerHTML = data.blocos.map((b) => {
      const op = b.data?.operacao || '?';
      return `<article class="block op-${esc(op.toLowerCase())}">
        <header><span class="idx">#${b.index}</span><span class="badge ${op === 'GENESIS' ? 'muted-badge' : op === 'CADASTRO' ? 'info' : 'warn'}">${esc(op)}</span></header>
        <dl>
          <dt>timestamp</dt><dd>${esc(b.timestamp)}</dd>
          <dt>previousHash</dt><dd class="hash">${esc(b.previousHash)}</dd>
          <dt>hash</dt><dd class="hash strong">${esc(b.hash)}</dd>
        </dl>
        <pre>${esc(JSON.stringify(b.data, null, 2))}</pre>
      </article>`;
    }).join('<div class="link-arrow">↓ previousHash</div>');
  } catch (err) {
    $('#source-chain').innerHTML = '';
    box.innerHTML = `<p class="err-text">${esc(err.message)}</p>`;
  }
}
$('#btn-refresh-chain').addEventListener('click', loadChain);
$('#select-no-blockchain').addEventListener('change', loadChain);

// ------------------------------------------------------------------ integridade (RF06)

$('#btn-integridade').addEventListener('click', async () => {
  const box = $('#integridade');
  box.innerHTML = '<p class="muted">Verificando…</p>';
  try {
    const data = await api('/api/integridade');
    box.innerHTML = `<div class="verdict ${data.cadeiaValida ? 'ok' : 'err'}">${data.cadeiaValida ? '✔' : '✖'} ${esc(data.mensagem)}</div>
      <div class="nodes">${data.nos.map((n) => `<div class="node-card ${!n.disponivel ? 'down' : n.valida ? 'up' : 'bad'}">
        <h4>${esc(n.id)} <small>${esc(n.papel)}</small></h4>
        ${!n.disponivel ? `<p>Indisponível (${esc(n.erro)})</p>`
          : n.valida ? `<p>✔ Cadeia válida · ${n.altura} blocos</p>`
          : `<p>✖ Cadeia INVÁLIDA</p><ul class="errors">${n.erros.map((e) => `<li>${e.index != null ? `Bloco #${e.index}: ` : ''}${esc(e.motivo)}
              ${e.hashRecalculado ? `<div class="hash">armazenado: ${esc(e.hashArmazenado)}<br>recalculado: ${esc(e.hashRecalculado)}</div>` : ''}</li>`).join('')}</ul>`}
      </div>`).join('')}</div>`;
  } catch (err) {
    box.innerHTML = `<p class="err-text">${esc(err.message)}</p>`;
  }
});

// ------------------------------------------------------------------ nós (RF08)

const RD05 = [
  { label: 'Coordenador e dois nós', test: (c, r) => c && r === 2, q: true, w: true },
  { label: 'Coordenador e um nó', test: (c, r) => c && r === 1, q: true, w: true },
  { label: 'Apenas coordenador', test: (c, r) => c && r === 0, q: true, w: false },
  { label: 'Dois nós sem coordenador', test: (c, r) => !c && r === 2, q: true, w: false },
  { label: 'Um nó sem coordenador', test: (c, r) => !c && r === 1, q: true, w: false },
  { label: 'Nenhum nó', test: (c, r) => !c && r === 0, q: false, w: false },
];

function renderNodeBar(nos) {
  $('#nodebar').innerHTML = nos.map((n) => `<span class="nb ${n.disponivel ? (n.valida === false ? 'bad' : 'up') : 'down'}">
    <i></i>${esc(n.id)} <small>${n.coordenador ? 'coordenador' : 'réplica'}${n.disponivel ? ` · ${n.altura} blocos` : ' · indisponível'}</small></span>`).join('');
}

async function loadNodes({ silent = false } = {}) {
  try {
    const data = await api('/api/nos', { silent });
    renderNodeBar(data.nos);
    const sel = $('#select-no-blockchain');
    if (sel.options.length === 1) {
      data.nos.forEach((n) => sel.add(new Option(`${n.id} (${n.coordenador ? 'coordenador' : 'réplica'})`, n.id)));
    }
    $('#nodes').innerHTML = data.nos.map((n) => `<div class="node-card ${n.disponivel ? (n.valida === false ? 'bad' : 'up') : 'down'}">
      <h4>${esc(n.id)} <small>${n.coordenador ? 'Coordenador' : 'Réplica'}</small></h4>
      <p class="state">${n.disponivel ? '● Disponível' : '● Indisponível'}</p>
      ${n.disponivel ? `<dl>
        <dt>Blocos</dt><dd>${n.altura}</dd>
        <dt>Último hash</dt><dd class="hash">${esc(short(n.ultimoHash))}</dd>
        <dt>Integridade</dt><dd>${n.valida ? 'válida' : '<b class="err-text">violada</b>'}</dd>
        <dt>Sincronizado</dt><dd>${n.sincronizado === undefined ? '—' : n.sincronizado ? 'sim' : '<b class="err-text">não</b>'}</dd>
        <dt>Latência</dt><dd>${n.latenciaMs} ms</dd></dl>
        <button class="ghost small" data-sync="${esc(n.id)}">${n.coordenador ? 'Recuperar das réplicas' : 'Sincronizar com coordenador'}</button>`
        : `<p class="muted">${esc(n.erro || '')}</p>`}
    </div>`).join('');
    const c = data.nos.some((n) => n.coordenador && n.disponivel);
    const r = data.nos.filter((n) => !n.coordenador && n.disponivel).length;
    $('#ops').innerHTML = `<table class="ops"><thead><tr><th>Nós disponíveis</th><th>Consulta</th><th>Escrita</th></tr></thead><tbody>
      ${RD05.map((row) => `<tr class="${row.test(c, r) ? 'current' : ''}"><td>${row.label}</td>
        <td>${row.q ? 'Permitida' : 'Bloqueada'}</td><td>${row.w ? 'Permitida' : 'Bloqueada'}</td></tr>`).join('')}
      </tbody></table>
      <p>Situação atual: consultas <b>${data.consultaPermitida ? 'permitidas' : 'bloqueadas'}</b>, escritas <b>${data.escritaPermitida ? 'permitidas' : 'bloqueadas'}</b>.</p>`;
  } catch (err) {
    $('#nodebar').innerHTML = `<span class="nb down"><i></i>${esc(err.message)}</span>`;
  }
}

$('#nodes').addEventListener('click', async (e) => {
  const btn = e.target.closest('button[data-sync]');
  if (!btn) return;
  btn.disabled = true;
  try {
    const r = await api(`/api/nos/${encodeURIComponent(btn.dataset.sync)}/sincronizar`, { method: 'POST' });
    btn.textContent = r.substituida ? `Sincronizado (${r.alturaAnterior ?? '?'} → ${r.alturaAtual})` : 'Já estava atualizado';
  } catch (err) {
    btn.textContent = err.message;
  }
  setTimeout(() => loadNodes(), 1500);
});

// ------------------------------------------------------------------ balanceamento (RD01)

$('#btn-balance').addEventListener('click', async () => {
  const list = $('#balance-list');
  const counts = {};
  list.innerHTML = '';
  for (let i = 1; i <= 10; i += 1) {
    let name;
    try {
      name = (await api('/api/info')).servidor;
    } catch (err) {
      name = 'falha';
    }
    counts[name] = (counts[name] || 0) + 1;
    const li = document.createElement('li');
    li.innerHTML = `Requisição ${i}: <span class="pill ${SERVER_CLASS[name] || 'none'}">${esc(name)}</span>`;
    list.append(li);
  }
  $('#balance-summary').innerHTML = Object.entries(counts)
    .map(([k, v]) => `<span class="pill big ${SERVER_CLASS[k] || 'none'}">${esc(k)}: ${v}</span>`).join(' ');
});

// ------------------------------------------------------------------ inicialização

loadProperties();
loadNodes();
setInterval(() => loadNodes({ silent: true }), 3000);
