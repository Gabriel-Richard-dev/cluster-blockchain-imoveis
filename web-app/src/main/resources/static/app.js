'use strict';

/* =====================================================================
   Registro de Imóveis distribuído: interface (JS puro, sem dependências)
   Todo texto vindo da API passa por esc() antes de entrar no HTML.
   ===================================================================== */

// ------------------------------------------------------------------ utilidades

const $ = (sel, raiz = document) => raiz.querySelector(sel);
const $$ = (sel, raiz = document) => [...raiz.querySelectorAll(sel)];
const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const num = (v) => (Number.isFinite(Number(v)) ? Number(v) : '?');
const fmtData = (iso) => {
  if (!iso) return '—';
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? esc(iso) : d.toLocaleString('pt-BR', { dateStyle: 'short', timeStyle: 'medium' });
};
const fmtDia = (iso) => {
  const d = new Date(iso);
  if (!iso || Number.isNaN(d.getTime())) return '—';
  return `${d.toLocaleDateString('pt-BR')}<small>${d.toLocaleTimeString('pt-BR')}</small>`;
};
const hora = () => new Date().toLocaleTimeString('pt-BR');
const curto = (h) => (h ? `${h.slice(0, 8)}…${h.slice(-6)}` : '—');

/** "a", "a e b", "a, b e c" */
function listaPt(itens) {
  const xs = itens.map(esc);
  if (xs.length <= 1) return xs.join('');
  return `${xs.slice(0, -1).join(', ')} e ${xs[xs.length - 1]}`;
}

/** Selo (hash) em mono, com os 8 primeiros caracteres em destaque. */
function selo(hash, classe = '') {
  const h = String(hash ?? '');
  if (!h) return '<span class="hash">—</span>';
  if (/^0+$/.test(h)) return `<span class="hash zeros ${classe}">${esc(h)}</span>`;
  return `<span class="hash ${classe}" data-hash="${esc(h)}"><b>${esc(h.slice(0, 8))}</b>${esc(h.slice(8))}</span>`;
}

/** Desenho do selo: íntegro (verde) ou rompido (vermelho). */
function seloSvg(estado) {
  if (estado === 'rompido') {
    const zig = 'L3 15 L-3 7 L3 -1 L-3 -9 L3 -17 Z';
    return `<svg class="selo-svg rompido" viewBox="-30 -30 60 60" aria-hidden="true">
      <g transform="translate(-4 2) rotate(-8)"><path d="M0 -24 A24 24 0 0 0 0 24 ${zig}"/></g>
      <g transform="translate(4 -1) rotate(7)"><path d="M0 -24 A24 24 0 0 1 0 24 ${zig}"/></g>
    </svg>`;
  }
  if (estado === 'ausente') {
    return `<svg class="selo-svg ausente" viewBox="-30 -30 60 60" aria-hidden="true">
      <circle r="24"/><path d="M-9 0 H9"/></svg>`;
  }
  return `<svg class="selo-svg integro" viewBox="-30 -30 60 60" aria-hidden="true">
    <circle r="24"/><circle class="anel" r="18.5"/><path class="visto" d="M-9 1 L-3 7 L10 -7"/></svg>`;
}

const OPERACOES = {
  GENESIS: { nome: 'Gênese', classe: 'op-abertura' },
  CADASTRO: { nome: 'Cadastro', classe: 'op-registro' },
  TRANSFERENCIA: { nome: 'Transferência', classe: 'op-transferencia' },
};
const etiquetaOp = (op) => {
  const o = OPERACOES[op] || { nome: op || '?', classe: '' };
  return `<span class="etiqueta ${o.classe}">${esc(o.nome)}</span>`;
};

// ------------------------------------------------------------------ servidor que atendeu (RF07) e protocolo

const SERVIDOR_CLASSE = { 'WEB-01': 'web1', 'WEB-02': 'web2' };
let protocolo = 0;

function marcarServidor(servidor, metodo, rota, status) {
  protocolo += 1;
  const classe = SERVIDOR_CLASSE[servidor] || 'nenhum';
  const nome = servidor || 'sem servidor';
  const el = $('#atendimento');
  el.className = `atendimento ${classe}`;
  $('#servidor-nome').textContent = nome;
  $('#servidor-protocolo').innerHTML = servidor
    ? `${esc(hora())} <code>${esc(metodo)} ${esc(rota)}</code>`
    : 'O HAProxy não encontrou servidor web no ar.';

  const log = $('#request-log');
  $('.vazio', log)?.remove();
  const li = document.createElement('li');
  li.className = classe;
  const ok = status > 0 && status < 400;
  li.innerHTML = `<span class="p-servidor">${esc(nome)}</span>
    <span class="p-status ${ok ? 'ok' : 'erro'}">${status || 'falhou'}</span>
    <span class="p-hora">${esc(hora())}</span>
    <code class="p-rota">${esc(metodo)} ${esc(rota)}</code>`;
  log.prepend(li);
  while (log.children.length > 8) log.lastChild.remove();
}

/** Chamada à API via HAProxy. `silent` não atualiza o indicador do servidor nem o protocolo (atualização automática). */
async function api(path, { method = 'GET', body, silent = false } = {}) {
  let res;
  try {
    res = await fetch(path, {
      method,
      cache: 'no-store',
      headers: body ? { 'Content-Type': 'application/json' } : {},
      body: body ? JSON.stringify(body) : undefined,
    });
  } catch {
    if (!silent) marcarServidor(null, method, path, 0);
    const err = new Error('O balanceador não respondeu.');
    err.status = 0;
    throw err;
  }
  let data = null;
  try { data = await res.json(); } catch { /* sem JSON (ex.: 503 do próprio HAProxy) */ }
  const servidor = res.headers.get('X-Servidor') || data?.servidor || null;
  if (!silent) marcarServidor(servidor, method, path, res.status);
  if (!res.ok) {
    const err = new Error(data?.erro || `HTTP ${res.status}`);
    err.status = res.status;
    err.servidor = servidor;
    err.data = data;
    throw err;
  }
  return data;
}

// ------------------------------------------------------------------ mensagens de erro

/** Traduz o erro em: o que aconteceu (titulo) e o que fazer (dica). */
function explicarErro(err) {
  const msg = err.message || '';
  const reps = err.data?.replicas;
  if (err.status === 0) {
    return { titulo: 'O balanceador não respondeu.', dica: 'Confira se o HAProxy está no ar (docker compose ps).' };
  }
  if (err.status === 503 && !err.servidor) {
    return { titulo: 'Nenhum servidor web respondeu.', dica: 'Ligue o web1 ou o web2 e tente de novo.', original: msg };
  }
  if (err.status === 503 && Array.isArray(reps) && reps.length && reps.every((r) => !r.armazenado)) {
    return { titulo: 'Escrita bloqueada: só o coordenador está no ar.', dica: 'Ligue uma réplica para voltar a gravar.', original: msg };
  }
  if (err.status === 503 && /coordenador está indisponível/i.test(msg)) {
    return { titulo: 'Escrita bloqueada: o coordenador está fora do ar.', dica: 'As consultas seguem pelas réplicas. Ligue o blockchain1 para voltar a gravar.', original: msg };
  }
  if (err.status === 409 && /coordenador está inválida/i.test(msg)) {
    return { titulo: 'Escrita recusada: a cadeia do coordenador foi adulterada.', dica: 'Em Nós, use “Recuperar das réplicas” no blockchain1 e tente de novo.', original: msg };
  }
  if (err.status === 404 && /não encontrado/i.test(msg)) {
    return { titulo: msg, dica: 'Confira o identificador na lista de imóveis.' };
  }
  if (/nenhum nó|nenhuma réplica|indisponíve/i.test(msg)) {
    return { titulo: msg, dica: 'Ligue pelo menos um nó para voltar a consultar.' };
  }
  return { titulo: msg };
}

function htmlReplicas(replicas) {
  if (!replicas?.length) return '';
  return `<ul class="replicas">${replicas.map((r) => `<li class="${r.armazenado ? 'ok' : 'erro'}">
    <span class="marca" aria-hidden="true">${r.armazenado ? '✓' : '✕'}</span>
    <b>${esc(r.no)}</b> <span>${esc(r.detalhe)}</span></li>`).join('')}</ul>`;
}

function htmlErro(err) {
  const e = explicarErro(err);
  return `<p class="res-titulo">${esc(e.titulo)}</p>
    ${e.dica ? `<p class="res-dica">${esc(e.dica)}</p>` : ''}
    ${htmlReplicas(err.data?.replicas)}
    ${e.original && e.original !== e.titulo ? `<p class="res-original">Resposta do servidor: ${esc(e.original)}</p>` : ''}`;
}

function erroInline(err) {
  const e = explicarErro(err);
  return `<p class="erro-inline"><b>${esc(e.titulo)}</b>${e.dica ? ` ${esc(e.dica)}` : ''}</p>`;
}

function htmlConfirmacao(data, frase) {
  const b = data.bloco;
  const total = (data.replicas?.length ?? 0) + 1;
  return `${seloSvg('integro')}
    <p class="res-titulo">Bloco #${num(b.index)} confirmado.</p>
    <p>${frase}</p>
    <p>Confirmado por ${num(data.confirmacoes.length)} de ${num(total)} nós: ${listaPt(data.confirmacoes)}.</p>
    <p class="res-selo"><span>Hash</span> ${selo(b.hash)}</p>
    ${htmlReplicas(data.replicas)}`;
}

function mostrarResultado(el, ok, html) {
  el.className = `resultado ${ok ? 'ok' : 'erro'}`;
  el.innerHTML = html;
  void el.offsetWidth;
  el.classList.add('chegou');
  el.scrollIntoView({ block: 'nearest', behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' });
}

function textoFonte(data) {
  const falhas = (data.tentativas || []).filter((t) => !t.endsWith(': ok'));
  let txt = `Dados lidos de <b>${esc(data.fonte)}</b>.`;
  if (data.fonteIntegra === false) txt += ' <span class="alerta-lacre">Cadeia com integridade violada.</span>';
  if (falhas.length) txt += ` <span class="alternativo">Caminho alternativo: ${esc(falhas.join('; '))}.</span>`;
  return txt;
}

// ------------------------------------------------------------------ navegação (índice)

const SECOES = ['imoveis', 'transferencia', 'historico', 'blockchain', 'integridade', 'nos', 'balanceamento'];
const CARREGAR = {
  imoveis: () => loadProperties(),
  transferencia: () => loadProperties(),
  historico: () => loadProperties(),
  blockchain: () => loadChain(),
  nos: () => loadNodes(),
};
let atalho = null; // { secao, imovelId } vindo dos botões da tabela

function mostrarSecao() {
  const nome = SECOES.includes(location.hash.slice(1)) ? location.hash.slice(1) : 'imoveis';
  $$('.secao').forEach((s) => s.classList.toggle('ativa', s.id === `secao-${nome}`));
  $$('.indice a').forEach((a) => {
    const ativo = a.dataset.secao === nome;
    a.classList.toggle('ativo', ativo);
    if (ativo) a.setAttribute('aria-current', 'page'); else a.removeAttribute('aria-current');
  });
  $('.indice a.ativo')?.scrollIntoView({ block: 'nearest', inline: 'nearest' });

  if (atalho && atalho.secao === nome) {
    const { imovelId } = atalho;
    atalho = null;
    const sel = $(nome === 'transferencia' ? '#select-transferencia' : '#select-historico');
    sel.value = imovelId;
    updateCurrentOwner();
    if (nome === 'historico') consultarHistorico(imovelId);
    if (nome === 'transferencia') $('#form-transferencia input[name="novoProprietario"]').focus();
  }
  CARREGAR[nome]?.();
}
window.addEventListener('hashchange', () => { mostrarSecao(); window.scrollTo({ top: 0 }); });

function irPara(secao, imovelId) {
  atalho = { secao, imovelId };
  if (location.hash === `#${secao}`) mostrarSecao(); else location.hash = secao;
}

// altura do cabeçalho fixo (para o índice e o protocolo grudarem logo abaixo)
new ResizeObserver(([e]) => {
  document.documentElement.style.setProperty('--cabecalho-h', `${Math.floor(e.target.getBoundingClientRect().height)}px`);
}).observe($('#cabecalho'));

// ------------------------------------------------------------------ imóveis (RF01, RF02)

let properties = [];
let destacar = null; // imóvel recém-gravado, para destacar na tabela

async function loadProperties() {
  const tbody = $('#tbody-imoveis');
  try {
    const data = await api('/api/imoveis');
    properties = data.imoveis || [];
    $('#source-imoveis').innerHTML = textoFonte(data);
    tbody.innerHTML = properties.length ? properties.map((p) => `<tr class="${p.imovelId === destacar ? 'novo' : ''}">
      <td><span class="matricula">${esc(p.imovelId)}</span></td>
      <td>${esc(p.endereco)}</td>
      <td class="dono">${esc(p.proprietario)}</td>
      <td class="data">${fmtDia(p.dataRegistro)}</td>
      <td class="num">${num(p.transferencias)}</td>
      <td class="acoes">
        <button type="button" class="botao-link" data-act="transferencia" data-id="${esc(p.imovelId)}">Transferir</button>
        <button type="button" class="botao-link" data-act="historico" data-id="${esc(p.imovelId)}">Histórico</button>
      </td></tr>`).join('') : '<tr><td colspan="6" class="vazio">Nenhum imóvel cadastrado. Cadastre o primeiro no formulário.</td></tr>';
    destacar = null;
    const maior = Math.max(0, ...properties.map((p) => Number(/^IMV(\d+)$/.exec(p.imovelId)?.[1] || 0)));
    $('#form-cadastro input[name="imovelId"]').placeholder = `IMV${String(maior + 1).padStart(3, '0')}`;
  } catch (err) {
    $('#source-imoveis').innerHTML = '';
    tbody.innerHTML = `<tr><td colspan="6">${erroInline(err)}</td></tr>`;
    properties = [];
  }
  fillSelects();
}

function fillSelects() {
  for (const id of ['#select-transferencia', '#select-historico']) {
    const sel = $(id);
    const atual = sel.value;
    sel.innerHTML = properties.length
      ? properties.map((p) => `<option value="${esc(p.imovelId)}">${esc(p.imovelId)}, ${esc(p.endereco)}</option>`).join('')
      : '<option value="">Nenhum imóvel cadastrado</option>';
    if (properties.some((p) => p.imovelId === atual)) sel.value = atual;
  }
  updateCurrentOwner();
}

function updateCurrentOwner() {
  const p = properties.find((x) => x.imovelId === $('#select-transferencia').value);
  $('#atual-transferencia').innerHTML = p
    ? `<span>Proprietário atual</span><strong>${esc(p.proprietario)}</strong>
       <small>${({ 0: 'Nenhuma transferência até agora.', 1: '1 transferência anterior.' })[p.transferencias] ?? `${num(p.transferencias)} transferências anteriores.`}</small>`
    : '';
}
$('#select-transferencia').addEventListener('change', updateCurrentOwner);

$('#tbody-imoveis').addEventListener('click', (e) => {
  const btn = e.target.closest('button[data-act]');
  if (btn) irPara(btn.dataset.act, btn.dataset.id);
});

$('#form-cadastro').addEventListener('submit', async (e) => {
  e.preventDefault();
  const form = e.target;
  const btn = $('button', form);
  btn.disabled = true;
  btn.textContent = 'Cadastrando…';
  const body = Object.fromEntries(new FormData(form));
  try {
    const data = await api('/api/imoveis', { method: 'POST', body });
    const d = data.bloco.data;
    mostrarResultado($('#result-cadastro'), true, htmlConfirmacao(data,
      `Imóvel <span class="matricula">${esc(d.imovelId)}</span> cadastrado em nome de <b>${esc(d.proprietario)}</b>.`));
    destacar = d.imovelId;
    form.reset();
    loadProperties();
  } catch (err) {
    mostrarResultado($('#result-cadastro'), false, htmlErro(err));
  } finally {
    btn.disabled = false;
    btn.textContent = 'Cadastrar imóvel';
  }
});

$('#btn-refresh-imoveis').addEventListener('click', loadProperties);

// ------------------------------------------------------------------ transferência (RF03)

$('#form-transferencia').addEventListener('submit', async (e) => {
  e.preventDefault();
  const form = e.target;
  const btn = $('button', form);
  const { imovelId, novoProprietario } = Object.fromEntries(new FormData(form));
  if (!imovelId) return;
  btn.disabled = true;
  btn.textContent = 'Transferindo…';
  try {
    const data = await api(`/api/imoveis/${encodeURIComponent(imovelId)}/transferencias`, { method: 'POST', body: { novoProprietario } });
    const d = data.bloco.data;
    mostrarResultado($('#result-transferencia'), true, htmlConfirmacao(data,
      `<span class="matricula">${esc(d.imovelId)}</span> passou de ${esc(d.proprietarioAnterior)} para <b>${esc(d.novoProprietario)}</b>.`));
    $('input', form).value = '';
    loadProperties();
  } catch (err) {
    mostrarResultado($('#result-transferencia'), false, htmlErro(err));
  } finally {
    btn.disabled = false;
    btn.textContent = 'Transferir propriedade';
  }
});

// ------------------------------------------------------------------ histórico (RF04)

async function consultarHistorico(id) {
  if (!id) return;
  const tl = $('#timeline');
  try {
    const data = await api(`/api/imoveis/${encodeURIComponent(id)}/historico`);
    $('#source-historico').innerHTML = textoFonte(data);
    const ultimo = data.eventos.length - 1;
    tl.innerHTML = data.eventos.map((ev, i) => {
      const transf = ev.operacao === 'TRANSFERENCIA';
      return `<li class="${transf ? 'transf' : 'registro'} ${i === ultimo ? 'atual' : ''}">
        <div class="lt-cabeca">${etiquetaOp(ev.operacao)}
          <span class="lt-ato">Bloco #${num(ev.bloco)}</span>
          <span class="lt-data">${fmtData(ev.timestamp)}</span>
          ${i === ultimo ? '<span class="etiqueta op-atual">Proprietário atual</span>' : ''}</div>
        <p class="lt-nomes">${transf
          ? `<span class="anterior">${esc(ev.proprietarioAnterior)}</span> <span class="para">para</span> <b>${esc(ev.proprietario)}</b>`
          : `<b>${esc(ev.proprietario)}</b> <span class="para">cadastra o imóvel</span>`}</p>
        <p class="lt-selo"><span>Hash</span> ${selo(ev.hash)}</p></li>`;
    }).join('');
  } catch (err) {
    $('#source-historico').innerHTML = '';
    tl.innerHTML = `<li class="sem-marca">${erroInline(err)}</li>`;
  }
}

$('#form-historico').addEventListener('submit', (e) => {
  e.preventDefault();
  consultarHistorico($('#select-historico').value);
});

// ------------------------------------------------------------------ blockchain (RF05)

function corpoAto(b) {
  const d = b.data || {};
  switch (d.operacao) {
    case 'CADASTRO':
      return `<p class="ato-frase"><span class="matricula">${esc(d.imovelId)}</span> cadastrado em nome de <b>${esc(d.proprietario)}</b>.</p>
        <p class="ato-detalhe">${esc(d.endereco)}</p>`;
    case 'TRANSFERENCIA':
      return `<p class="ato-frase"><span class="matricula">${esc(d.imovelId)}</span> passa de ${esc(d.proprietarioAnterior)} para <b>${esc(d.novoProprietario)}</b>.</p>`;
    default:
      return `<p class="ato-frase">${esc(d.descricao || JSON.stringify(d))}</p>`;
  }
}

function htmlAto(b, falhas = []) {
  const genese = b.data?.operacao === 'GENESIS';
  const rompido = falhas.length > 0;
  return `<article class="ato ${genese ? 'genese' : ''} ${rompido ? 'rompido' : ''}" aria-label="Bloco ${num(b.index)}">
    <div class="ato-numero"><span>${genese ? 'Gênese' : 'Bloco'}</span><strong>#${num(b.index)}</strong></div>
    <div class="ato-corpo">
      <div class="ato-cabeca">${genese ? '<h3 class="ato-titulo">Bloco gênese</h3>' : etiquetaOp(b.data?.operacao)}
        <span class="ato-data">${fmtData(b.timestamp)}</span></div>
      ${corpoAto(b)}
      ${rompido ? `<div class="ato-alerta">${seloSvg('rompido')}<div>
        <p><b>Hash inválido neste bloco.</b> ${falhas.map((f) => esc(f.motivo)).join(' ')}</p>
        ${falhas.filter((f) => f.hashRecalculado).map((f) => `<p class="ato-recalc"><span>Hash recalculado</span> ${selo(f.hashRecalculado, 'recalculado')}</p>`).join('')}
      </div></div>` : ''}
      <dl class="ato-selos">
        <dt>previousHash</dt><dd>${genese ? `${selo(b.previousHash, 'zeros')} <span class="obs">nenhum: é o primeiro bloco</span>` : selo(b.previousHash, 'anterior')}</dd>
        <dt>hash</dt><dd>${selo(b.hash, 'proprio')}</dd>
      </dl>
      <details class="ato-bruto"><summary>Ver o bloco em JSON</summary><pre>${esc(JSON.stringify(b, null, 2))}</pre></details>
    </div>
  </article>`;
}

function htmlElo(anterior, atual) {
  const ok = atual.previousHash === anterior.hash;
  return `<div class="elo ${ok ? 'ok' : 'quebrado'}" role="note">
    <span class="elo-linha" aria-hidden="true"></span>
    <span class="elo-texto">${ok
      ? `previousHash do bloco #${num(atual.index)} = hash do bloco #${num(anterior.index)} (<b class="elo-hash">${esc(String(anterior.hash).slice(0, 8))}</b>)`
      : `Encadeamento quebrado: o previousHash do bloco #${num(atual.index)} não é o hash do bloco #${num(anterior.index)}.`}</span>
  </div>`;
}

async function loadChain() {
  const box = $('#chain');
  const no = $('#select-no-blockchain').value;
  try {
    const data = await api(`/api/blockchain${no ? `?no=${encodeURIComponent(no)}` : ''}`);
    $('#source-chain').innerHTML = `${textoFonte(data)} <b>${num(data.altura)}</b> blocos, contando o gênese.`;
    const blocos = data.blocos || [];
    // cadeia adulterada: busca a verificação desse nó para marcar os blocos com hash inválido
    const falhas = {};
    if (data.fonteIntegra === false) {
      try {
        const integ = await api('/api/integridade', { silent: true });
        const n = (integ.nos || []).find((x) => x.id === data.fonte);
        (n?.erros || []).forEach((e) => { if (e.index != null) (falhas[e.index] ||= []).push(e); });
      } catch { /* a marcação por bloco é um extra; o aviso no topo já basta */ }
    }
    box.innerHTML = blocos.map((b, i) => (i ? htmlElo(blocos[i - 1], b) : '') + htmlAto(b, falhas[b.index])).join('');
  } catch (err) {
    $('#source-chain').innerHTML = '';
    box.innerHTML = erroInline(err);
  }
}
$('#btn-refresh-chain').addEventListener('click', loadChain);
$('#select-no-blockchain').addEventListener('change', loadChain);

// passar o mouse num hash destaca o mesmo hash no bloco vizinho
function parearSelos(e) {
  const alvo = e.target.closest?.('.hash[data-hash]');
  $$('.hash.par', $('#chain')).forEach((h) => h.classList.remove('par'));
  if (!alvo || alvo.classList.contains('zeros')) return;
  $$('.hash[data-hash]', $('#chain')).filter((h) => h.dataset.hash === alvo.dataset.hash).forEach((h) => h.classList.add('par'));
}
$('#chain').addEventListener('mouseover', parearSelos);
$('#chain').addEventListener('mouseleave', parearSelos);

// ------------------------------------------------------------------ integridade (RF06)

function htmlIntegridadeNo(n) {
  const papel = n.papel === 'coordenador' ? 'Coordenador' : 'Réplica';
  if (!n.disponivel) {
    return `<article class="conferencia fora">
      ${seloSvg('ausente')}
      <h3>${esc(n.id)} <small>${papel}</small></h3>
      <p class="conf-estado">Indisponível. Não foi verificado.</p>
      <p class="obs">${esc(n.erro)}</p></article>`;
  }
  if (n.valida) {
    return `<article class="conferencia integra">
      ${seloSvg('integro')}
      <h3>${esc(n.id)} <small>${papel}</small></h3>
      <p class="conf-estado">Cadeia válida. ${num(n.altura)} blocos verificados.</p>
      <p class="obs">Último hash <span class="hash" title="${esc(n.ultimoHash)}">${esc(curto(n.ultimoHash))}</span></p></article>`;
  }
  return `<article class="conferencia rompida">
    ${seloSvg('rompido')}
    <h3>${esc(n.id)} <small>${papel}</small></h3>
    <p class="conf-estado">Cadeia inválida: integridade violada.</p>
    <ul class="falhas">${(n.erros || []).map((e) => `<li>
      ${e.index != null ? `<span class="falha-ato">Bloco #${num(e.index)}</span>` : ''}
      <span class="falha-motivo">${esc(e.motivo)}</span>
      ${e.hashRecalculado ? `<div class="comparacao">
        <span class="cmp-rot">Hash armazenado</span>${selo(e.hashArmazenado)}
        <span class="cmp-dif" aria-label="diferente de">≠</span>
        <span class="cmp-rot">Hash recalculado</span>${selo(e.hashRecalculado, 'recalculado')}
      </div>` : ''}</li>`).join('')}</ul>
    <button type="button" class="botao discreto" data-sync="${esc(n.id)}" data-depois="verificar">${n.papel === 'coordenador' ? 'Recuperar das réplicas' : 'Sincronizar com o coordenador'}</button>
  </article>`;
}

async function verificarIntegridade() {
  const box = $('#integridade');
  const btn = $('#btn-integridade');
  btn.disabled = true;
  btn.textContent = 'Verificando…';
  box.innerHTML = '<p class="obs">Recalculando os hashes de cada nó…</p>';
  try {
    const data = await api('/api/integridade');
    box.innerHTML = `<div class="veredito ${data.cadeiaValida ? 'ok' : 'erro'}">
        <p>${data.cadeiaValida ? 'Blockchain íntegra em todos os nós disponíveis.' : 'Integridade violada em pelo menos um nó.'}</p>
        <small>Resposta do servidor: ${esc(data.mensagem)}</small></div>
      <div class="conferencias">${(data.nos || []).map(htmlIntegridadeNo).join('')}</div>`;
    void box.offsetWidth;
    box.classList.add('chegou');
  } catch (err) {
    box.innerHTML = erroInline(err);
  } finally {
    btn.disabled = false;
    btn.textContent = 'Verificar integridade';
  }
}
$('#btn-integridade').addEventListener('click', verificarIntegridade);

// ------------------------------------------------------------------ nós (RF08) e RD05

const RD05 = [
  { label: 'Coordenador e duas réplicas', test: (c, r) => c && r === 2, q: true, w: true },
  { label: 'Coordenador e uma réplica', test: (c, r) => c && r === 1, q: true, w: true },
  { label: 'Apenas o coordenador', test: (c, r) => c && r === 0, q: true, w: false },
  { label: 'Duas réplicas, sem coordenador', test: (c, r) => !c && r === 2, q: true, w: false },
  { label: 'Uma réplica, sem coordenador', test: (c, r) => !c && r === 1, q: true, w: false },
  { label: 'Nenhum nó', test: (c, r) => !c && r === 0, q: false, w: false },
];

const estadoNo = (n) => (!n.disponivel ? 'fora' : n.valida === false ? 'violado' : 'no-ar');

function trocarHtml(el, html) {
  if (el.dataset.ultimo !== html) { el.innerHTML = html; el.dataset.ultimo = html; }
}

function renderNodeBar(data) {
  const chips = data.nos.map((n) => {
    const est = estadoNo(n);
    const info = !n.disponivel ? 'fora do ar'
      : n.valida === false ? 'cadeia adulterada'
      : n.sincronizado === false ? `${num(n.altura)} blocos, fora de sincronia`
      : `${num(n.altura)} blocos`;
    return `<span class="cartorio-chip ${est} ${n.sincronizado === false && n.disponivel ? 'dessinc' : ''}">
      <i class="luz" aria-hidden="true"></i>
      <span><b>${esc(n.id)}</b><small>${n.coordenador ? 'coordenador' : 'réplica'}, ${esc(info)}</small></span></span>`;
  }).join('');
  const escrita = data.escritaPermitida
    ? '<span class="operacoes ok">Escrita liberada</span>'
    : data.consultaPermitida ? '<span class="operacoes erro">Escrita bloqueada<small>só consultas</small></span>'
      : '<span class="operacoes erro">Tudo bloqueado</span>';
  trocarHtml($('#nodebar'), chips + escrita);
}

function htmlNo(n) {
  const est = estadoNo(n);
  const estado = { fora: 'Indisponível', violado: 'Disponível, com a cadeia adulterada', 'no-ar': 'Disponível' }[est];
  return `<article class="no ${est} ${n.coordenador ? 'coord' : ''}">
    <header><h3>${esc(n.id)}</h3><span class="no-papel">${n.coordenador ? 'Coordenador' : 'Réplica'}</span></header>
    <p class="no-estado"><i class="luz" aria-hidden="true"></i>${estado}</p>
    ${n.disponivel ? `<dl>
      <dt>Blocos</dt><dd>${num(n.altura)}</dd>
      <dt>Último hash</dt><dd><span class="hash" title="${esc(n.ultimoHash)}">${esc(curto(n.ultimoHash))}</span></dd>
      <dt>Integridade</dt><dd>${n.valida ? 'válida' : '<b class="txt-lacre">violada</b>'}</dd>
      <dt>Sincronizado</dt><dd>${n.sincronizado === undefined ? '—' : n.sincronizado ? 'sim' : '<b class="txt-lacre">não</b>'}</dd>
      <dt>Latência</dt><dd>${num(n.latenciaMs)} ms</dd></dl>
      <button type="button" class="botao discreto" data-sync="${esc(n.id)}">${n.coordenador ? 'Recuperar das réplicas' : 'Sincronizar com o coordenador'}</button>`
    : `<p class="obs">${esc(n.erro || 'Sem resposta.')}</p>`}
  </article>`;
}

async function loadNodes({ silent = false } = {}) {
  try {
    const data = await api('/api/nos', { silent });
    renderNodeBar(data);
    const sel = $('#select-no-blockchain');
    if (sel.options.length === 1) {
      data.nos.forEach((n) => sel.add(new Option(`${n.id} (${n.coordenador ? 'coordenador' : 'réplica'})`, n.id)));
    }
    if (!$('#nodes [data-sync][disabled]')) trocarHtml($('#nodes'), data.nos.map(htmlNo).join(''));

    const c = data.nos.some((n) => n.coordenador && n.disponivel);
    const r = data.nos.filter((n) => !n.coordenador && n.disponivel).length;
    const cel = (v) => `<td class="${v ? 'permitida' : 'bloqueada'}">${v ? 'Permitida' : 'Bloqueada'}</td>`;
    trocarHtml($('#ops'), `<div class="tabela-rolavel"><table class="tabela rd05"><thead><tr><th>Nós disponíveis</th><th>Consulta</th><th>Escrita</th></tr></thead><tbody>
      ${RD05.map((row) => {
        const agora = row.test(c, r);
        return `<tr class="${agora ? 'agora' : ''}"><td>${row.label}${agora ? ' <span class="etiqueta op-agora">situação atual</span>' : ''}</td>${cel(row.q)}${cel(row.w)}</tr>`;
      }).join('')}
      </tbody></table></div>
      <p class="resumo-ops">Agora: consultas <b class="${data.consultaPermitida ? 'txt-selo' : 'txt-lacre'}">${data.consultaPermitida ? 'permitidas' : 'bloqueadas'}</b>,
        escritas <b class="${data.escritaPermitida ? 'txt-selo' : 'txt-lacre'}">${data.escritaPermitida ? 'permitidas' : 'bloqueadas'}</b>.</p>`);
  } catch (err) {
    trocarHtml($('#nodebar'), `<span class="cartorio-chip fora"><i class="luz" aria-hidden="true"></i><span><b>Sem resposta dos nós</b><small>${esc(explicarErro(err).titulo)}</small></span></span>`);
  }
}

async function sincronizar(btn) {
  btn.disabled = true;
  btn.textContent = 'Sincronizando…';
  try {
    const r = await api(`/api/nos/${encodeURIComponent(btn.dataset.sync)}/sincronizar`, { method: 'POST' });
    btn.textContent = r.substituida
      ? `Cadeia substituída: ${r.alturaAnterior ?? '?'} para ${r.alturaAtual} blocos`
      : 'Já estava em dia';
    btn.classList.add('feito');
  } catch (err) {
    btn.textContent = explicarErro(err).titulo;
    btn.classList.add('falhou');
  }
  setTimeout(() => {
    btn.disabled = false;
    delete $('#nodes').dataset.ultimo; // força redesenhar os cartões com o estado novo
    loadNodes();
    if (btn.dataset.depois === 'verificar') verificarIntegridade();
  }, 1500);
}
$('#nodes').addEventListener('click', (e) => { const b = e.target.closest('button[data-sync]'); if (b) sincronizar(b); });
$('#integridade').addEventListener('click', (e) => { const b = e.target.closest('button[data-sync]'); if (b) sincronizar(b); });

// ------------------------------------------------------------------ balanceamento (RD01)

$('#btn-balance').addEventListener('click', async () => {
  const btn = $('#btn-balance');
  const lista = $('#balance-list');
  const contagem = {};
  btn.disabled = true;
  btn.textContent = 'Enviando…';
  lista.innerHTML = Array.from({ length: 10 }, (_, i) => `<li class="pendente"><span class="r-num">${i + 1}</span><span class="r-servidor">…</span></li>`).join('');
  $('#balance-summary').innerHTML = '';
  for (let i = 0; i < 10; i += 1) {
    let nome;
    try {
      nome = (await api('/api/info')).servidor;
    } catch {
      nome = 'falha';
    }
    contagem[nome] = (contagem[nome] || 0) + 1;
    const li = lista.children[i];
    li.className = `${SERVIDOR_CLASSE[nome] || 'nenhum'} chegou`;
    $('.r-servidor', li).textContent = nome;
  }
  $('#balance-summary').innerHTML = Object.entries(contagem).sort(([a], [b]) => a.localeCompare(b)).map(([k, v]) => `
    <div class="placar-linha ${SERVIDOR_CLASSE[k] || 'nenhum'}">
      <span class="placar-nome">${esc(k)}</span>
      <span class="placar-barra"><i style="width:${v * 10}%"></i></span>
      <span class="placar-total">${v} de 10</span>
    </div>`).join('');
  btn.disabled = false;
  btn.textContent = 'Enviar 10 requisições';
});

// ------------------------------------------------------------------ início

mostrarSecao();
if (!['imoveis', 'transferencia', 'historico'].includes(location.hash.slice(1))) loadProperties();
loadNodes();
setInterval(() => loadNodes({ silent: true }), 3000);
