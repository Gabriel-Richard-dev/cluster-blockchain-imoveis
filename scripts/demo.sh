#!/usr/bin/env bash
# Roteiro automatizado dos cenários obrigatórios de teste (T01 a T10).
#
# Uso: scripts/demo.sh           -> pausa entre os cenários (para a apresentação)
#      scripts/demo.sh --auto    -> executa tudo direto
#
# Requer: docker compose, curl e jq. O cluster deve estar no ar (docker compose up -d).
set -uo pipefail
cd "$(dirname "$0")/.."

URL="${URL:-http://localhost:8080}"
AUTO=0; [[ "${1:-}" == "--auto" ]] && AUTO=1
PASS=0; FAIL=0

B=$'\e[1m'; G=$'\e[32m'; R=$'\e[31m'; Y=$'\e[33m'; C=$'\e[36m'; N=$'\e[0m'

title() { echo; echo "${B}${C}==================== $1 ====================${N}"; echo "${B}$2${N}"; }
step()  { echo "${Y}\$ $*${N}"; }
ok()    { echo "${G}✔ PASSOU:${N} $1"; PASS=$((PASS+1)); }
bad()   { echo "${R}✖ FALHOU:${N} $1"; FAIL=$((FAIL+1)); }
check() { if eval "$1"; then ok "$2"; else bad "$2"; fi; }
pause() { [[ $AUTO -eq 1 ]] || read -rp "   [ENTER para continuar] " _; }
dc()    { step "docker compose $*"; docker compose "$@" >/dev/null 2>&1; }

get()  { curl -s -m 15 "$URL$1"; }
post() { curl -s -m 15 -o /tmp/demo-body -w '%{http_code}' -H 'Content-Type: application/json' -X POST "$URL$1" -d "$2"; }

wait_web() {
  for _ in $(seq 1 60); do curl -sf -m 2 "$URL/api/info" >/dev/null && return 0; sleep 1; done; return 1
}
wait_node() { # porta do nó no host (5001..5003)
  for _ in $(seq 1 60); do curl -sf -m 2 "http://localhost:$1/health" >/dev/null && return 0; sleep 1; done; return 1
}
wait_haproxy_both() {
  for _ in $(seq 1 30); do
    s=$(for i in 1 2 3 4; do get /api/info | jq -r .servidor 2>/dev/null; done | sort -u | wc -l)
    [[ "$s" == 2 ]] && return 0; sleep 1
  done; return 1
}
heights() { for p in 5001 5002 5003; do curl -s -m 2 "http://localhost:$p/health" | jq -r '"\(.nodeId)=\(.altura)"' 2>/dev/null || echo "porta $p=indisponível"; done | paste -sd' '; }

echo "${B}Cluster de Alta Disponibilidade com Armazenamento em Blockchain - cenários T01..T10${N}"
step "aguardando a aplicação em $URL"
wait_web || { echo "${R}Aplicação indisponível. Rode: docker compose up -d --build${N}"; exit 1; }
wait_haproxy_both

# ---------------------------------------------------------------- T01
title T01 "Cadastrar um imóvel -> novo bloco confirmado"
ID="IMV$(date +%H%M%S)"
step "POST /api/imoveis {imovelId: $ID, endereco: 'Rua A, 100', proprietario: 'Maria Silva'}"
code=$(post /api/imoveis "{\"imovelId\":\"$ID\",\"endereco\":\"Rua A, 100 - Maracanaú\",\"proprietario\":\"Maria Silva\"}")
jq -C '{servidor, confirmado, bloco: {index: .bloco.index, hash: .bloco.hash}, confirmacoes}' /tmp/demo-body
check '[[ $code == 201 ]] && [[ $(jq -r .confirmado /tmp/demo-body) == true ]]' "bloco #$(jq -r .bloco.index /tmp/demo-body) confirmado por $(jq -r '(.confirmacoes // [])|join(" + ")' /tmp/demo-body)"
pause

# ---------------------------------------------------------------- T02
title T02 "Transferir a propriedade -> histórico preservado"
step "POST /api/imoveis/$ID/transferencias {novoProprietario: 'Pedro Lima'}"
code=$(post "/api/imoveis/$ID/transferencias" '{"novoProprietario":"Pedro Lima"}')
jq -C '{servidor, confirmado, bloco: .bloco.data}' /tmp/demo-body
step "GET /api/imoveis/$ID/historico"
get "/api/imoveis/$ID/historico" | tee /tmp/demo-hist | jq -C '{servidor, fonte, eventos: [.eventos[]? | {operacao, bloco, proprietarioAnterior, proprietario}]}'
check '[[ $code == 201 ]] && [[ $(jq ".eventos|length // 0" /tmp/demo-hist) == 2 ]] && [[ $(jq -r ".eventos[0].proprietario" /tmp/demo-hist) == "Maria Silva" ]]' \
  "histórico com cadastro (Maria Silva) e transferência (Pedro Lima) preservados"
pause

# ---------------------------------------------------------------- T03
title T03 "Sucessivas requisições -> balanceamento entre as instâncias web (Round Robin)"
step "10 x GET /api/info"
for i in $(seq 1 10); do get /api/info | jq -r '"  requisição '"$i"': \(.mensagem)"'; done | tee /tmp/demo-rr
check 'grep -q WEB-01 /tmp/demo-rr && grep -q WEB-02 /tmp/demo-rr' "requisições distribuídas entre WEB-01 e WEB-02"
pause

# ---------------------------------------------------------------- T04
title T04 "Desligar uma instância web -> aplicação permanece disponível"
dc stop web1
for i in $(seq 1 6); do get /api/info | jq -r '"  requisição '"$i"': \(.mensagem)"' 2>/dev/null || echo "  requisição $i: ERRO"; done | tee /tmp/demo-ha
check '[[ $(grep -c "WEB-02" /tmp/demo-ha) == 6 ]]' "todas as requisições atendidas por WEB-02 com web1 parado"
dc start web1
step "aguardando o health check do HAProxy reintegrar o web1"
wait_haproxy_both && ok "web1 reintegrado ao balanceamento" || bad "web1 não voltou ao balanceamento"
pause

# ---------------------------------------------------------------- T05
title T05 "Desligar um nó não coordenador -> consultas e escritas continuam"
dc stop blockchain2
step "POST /api/imoveis (com blockchain2 parado)"
code=$(post /api/imoveis '{"endereco":"Av. Central, 500","proprietario":"Ana Costa"}')
jq -C '{servidor, confirmado, confirmacoes, replicas: [.replicas[] | {no, armazenado, detalhe}]}' /tmp/demo-body
check '[[ $code == 201 ]]' "escrita confirmada por coordenador + blockchain3"
check '[[ $(get /api/imoveis | jq ".total // 0") -ge 2 ]]' "consulta disponível"
echo "  alturas: $(heights)"
pause

# ---------------------------------------------------------------- T06
title T06 "Manter apenas um nó disponível -> novas escritas bloqueadas"
dc stop blockchain3
step "POST /api/imoveis (só o coordenador no ar)"
code=$(post /api/imoveis '{"endereco":"Rua Sem Maioria, 1","proprietario":"Teste"}')
jq -C '{servidor, erro, replicas: [.replicas[]? | {no, armazenado, detalhe}]}' /tmp/demo-body
check '[[ $code == 503 ]]' "escrita bloqueada (HTTP $code) - sem maioria"
check '[[ $(get /api/imoveis | jq ".total // 0") -ge 2 ]]' "consulta continua permitida"
pause

# ---------------------------------------------------------------- T07
title T07 "Restaurar um nó desatualizado -> blockchain sincronizada"
echo "  blockchain2 ficou fora durante a escrita do T05 (está desatualizado)."
dc start blockchain2
dc start blockchain3
wait_node 5002; wait_node 5003; sleep 2
echo "  alturas: $(heights)"
get /api/nos | jq -C '[.nos[] | {id, disponivel, altura, sincronizado}]'
check '[[ $(get /api/nos | jq "[.nos[] | select(.sincronizado == true)] | length") == 3 ]]' "os 3 nós com a mesma cadeia (réplica copiou a cadeia validada do coordenador)"
pause

# ---------------------------------------------------------------- T08
title T08 "Alterar manualmente o conteúdo de um bloco (sem recalcular hashes) -> violação detectada"
step "scripts/adulterar-bloco.sh blockchain2 1 'Fraudador da Silva'"
scripts/adulterar-bloco.sh blockchain2 1 "Fraudador da Silva"
step "GET /api/integridade"
get /api/integridade | tee /tmp/demo-int | jq -C '{cadeiaValida, mensagem, nos: [.nos[] | {id, valida, erros: [.erros[]?.motivo]}]}'
check '[[ $(jq .cadeiaValida /tmp/demo-int) == false ]] && [[ $(jq -r ".nos[] | select(.id==\"blockchain2\") | .valida" /tmp/demo-int) == false ]]' "integridade violada detectada no blockchain2"
step "POST /api/nos/blockchain2/sincronizar  (recuperação: copia a cadeia válida do coordenador)"
post /api/nos/blockchain2/sincronizar '{}' >/dev/null; jq -C '{substituida, alturaAtual}' /tmp/demo-body
check '[[ $(get /api/integridade | jq .cadeiaValida) == true ]]' "blockchain2 recuperado, cadeia íntegra novamente"
pause

# ---------------------------------------------------------------- T09
title T09 "Reiniciar os contêineres -> dados confirmados preservados"
before_total=$(get /api/imoveis | jq ".total // 0"); before_h=$(heights)
echo "  antes:  $before_total imóveis | $before_h"
dc restart
wait_web; wait_node 5001; wait_node 5002; wait_node 5003; wait_haproxy_both; sleep 1
after_total=$(get /api/imoveis | jq ".total // 0"); after_h=$(heights)
echo "  depois: $after_total imóveis | $after_h"
check '[[ "$before_total" == "$after_total" && "$before_h" == "$after_h" ]]' "dados preservados nos volumes Docker"
pause

# ---------------------------------------------------------------- T10
title T10 "Desligar o coordenador -> consultas disponíveis e escritas bloqueadas"
dc stop blockchain1
step "GET /api/imoveis"
get /api/imoveis | tee /tmp/demo-q | jq -C '{servidor, fonte, tentativas, total}'
check '[[ $(jq ".total // 0" /tmp/demo-q) -ge 2 ]]' "consulta atendida por uma réplica ($(jq -r .fonte /tmp/demo-q))"
step "POST /api/imoveis"
code=$(post /api/imoveis '{"endereco":"Rua Sem Coordenador, 2","proprietario":"Teste"}')
jq -C '{servidor, erro}' /tmp/demo-body
check '[[ $code == 503 ]]' "escrita bloqueada (HTTP $code)"
dc start blockchain1
wait_node 5001

echo
echo "${B}Resultado: ${G}$PASS verificações passaram${N}${B}, ${R}$FAIL falharam${N}"
[[ $FAIL -eq 0 ]]
