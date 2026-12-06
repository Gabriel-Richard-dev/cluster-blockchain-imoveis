#!/usr/bin/env bash
# Cenário T08: altera MANUALMENTE o conteúdo de um bloco no arquivo de um nó,
# sem recalcular os hashes. A verificação de integridade deve acusar a violação.
#
# Uso: scripts/adulterar-bloco.sh [servico] [indice-do-bloco] [novo-proprietario]
#  ex: scripts/adulterar-bloco.sh blockchain2 1 "Fraudador da Silva"
set -euo pipefail
cd "$(dirname "$0")/.."

SVC="${1:-blockchain2}"
IDX="${2:-1}"
NOVO="${3:-Fraudador da Silva}"

echo ">> Alterando o bloco #$IDX de $SVC (/data/chain.json) para proprietário = \"$NOVO\""
docker compose exec -T "$SVC" cat /data/chain.json > /tmp/chain-$SVC.json

python3 - "$IDX" "$NOVO" /tmp/chain-$SVC.json <<'PY'
import json, sys
idx, novo, path = int(sys.argv[1]), sys.argv[2], sys.argv[3]
chain = json.load(open(path))
if idx <= 0 or idx >= len(chain):
    sys.exit(f"Bloco {idx} não existe (a cadeia tem {len(chain)} blocos; o gênese é o 0)")
data = chain[idx]["data"]
campo = "novoProprietario" if "novoProprietario" in data else "proprietario"
print(f"   antes : {campo} = {data.get(campo)!r}")
data[campo] = novo          # o hash armazenado NÃO é recalculado
print(f"   depois: {campo} = {data[campo]!r}")
json.dump(chain, open(path, "w"), indent=2, ensure_ascii=False)
PY

docker compose exec -T "$SVC" sh -c 'cat > /data/chain.json' < /tmp/chain-$SVC.json
rm -f /tmp/chain-$SVC.json
echo ">> Pronto. Abra a aba 'Integridade' e clique em 'Verificar integridade'."
