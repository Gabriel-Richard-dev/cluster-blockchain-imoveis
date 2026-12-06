# Roteiro de entrega e apresentação

## O que entregar

1. **Código-fonte no GitHub.** A especificação recomenda Git e GitHub (seção 8). Suba este repositório e entregue o link na atividade "Especificação do trabalho final" do Classroom.
2. **Apresentação com demonstração prática** (seção 10). O foco é mostrar o sistema funcionando e os mecanismos distribuídos. Todos os integrantes (equipe de até 2) precisam saber explicar a arquitetura.
3. **Prazo:** o professor pediu a entrega **até terça-feira (08/12/2026)**.

> A especificação não pede relatório escrito. O README e os diagramas em `docs/arquitetura/` já servem de documentação.

## Antes da apresentação (checklist)

- [ ] `docker compose down -v && docker compose up -d --build`, para começar com a blockchain vazia
- [ ] Abrir http://localhost:8080 (aplicação) e http://localhost:8404 (estatísticas do HAProxy)
- [ ] Deixar um terminal aberto na pasta do projeto, com fonte grande
- [ ] Abrir `docs/arquitetura/arquitetura.excalidraw` (Excalidraw do Orca) ou os PNGs
- [ ] Rodar `scripts/demo.sh --auto` uma vez para conferir 15/15 e depois `docker compose down -v && docker compose up -d` de novo

## Sugestão de roteiro (cerca de 15 min)

### 1. Arquitetura (3 min), diagrama `01-arquitetura-geral.png`
- 6 contêineres: HAProxy, 2 aplicações web idênticas e 3 nós de blockchain (1 coordenador e 2 réplicas).
- Fluxo: usuário → HAProxy (Round Robin + health check) → WEB-01/WEB-02 → coordenador. As réplicas são caminhos alternativos de consulta.
- Cada nó tem seu volume com `chain.json`. A web não guarda nada (RD08).

### 2. Blockchain (2 min), diagrama `03-estrutura-dos-blocos.png`
- Bloco = index, timestamp, data, previousHash e hash. O hash é SHA-256 do JSON canônico.
- Gênese fixo, igual em todos os nós. Mostrar a aba **Blockchain**.

### 3. Escrita com maioria (2 min), diagrama `02-fluxo-de-escrita.png`
- Coordenador fixo, fila sequencial, replicação em paralelo e confirmação com coordenador + 1 réplica.

### 4. Demonstração T01–T10 (8 min)
Pela interface ou com `scripts/demo.sh`, que pausa entre os cenários:

| Cenário | Ação | O que mostrar |
|---|---|---|
| T01 | cadastrar imóvel | mensagem "Bloco #N confirmado por blockchain1 + blockchain2 + blockchain3" |
| T02 | transferir e abrir o Histórico | Maria → Pedro, com os 2 blocos preservados |
| T03 | aba Balanceamento | WEB-01 e WEB-02 alternando; o topo da página muda |
| T04 | `docker compose stop web1` | o site continua no ar (só WEB-02); painel :8404 com web1 em vermelho |
| T05 | `docker compose stop blockchain2` | cadastro funciona, confirmado por blockchain1 + blockchain3 |
| T06 | `docker compose stop blockchain3` | cadastro falha: "Escrita bloqueada"; a lista continua carregando |
| T07 | `docker compose start blockchain2 blockchain3` | aba Nós: todos "Sincronizado: sim" e com a mesma altura |
| T08 | `scripts/adulterar-bloco.sh blockchain2 1 "Fraudador"` | aba Integridade: blockchain2 INVÁLIDA, com hash armazenado ≠ recalculado. Depois, "Sincronizar com coordenador" corrige |
| T09 | `docker compose restart` | mesmos imóveis e mesmos blocos depois de reiniciar |
| T10 | `docker compose stop blockchain1` | lista lida de blockchain2 (caminho alternativo); cadastro bloqueado |

Ao final: `docker compose start blockchain1`.

## Perguntas prováveis do professor

**Por que é preciso ter coordenador + 1 réplica?**
Com 3 nós, 2 é maioria. Se o bloco está em pelo menos 2 nós, ainda existe uma cópia confirmada mesmo que um deles falhe.

**Como vocês evitam dois blocos com o mesmo índice?**
Só o coordenador cria blocos, e as escritas passam por um lock justo (`ReentrantLock(true)`), uma por vez. É a "ordenação sequencial" pedida no RD04.

**O que acontece se uma réplica estava desligada e recebe um bloco novo?**
O bloco não encaixa no fim da cadeia dela (índice ou `previousHash` diferente). A réplica então baixa a cadeia completa do coordenador, valida, substitui a cópia local e só depois armazena o bloco.

**E se o bloco não conseguir maioria?**
O coordenador não grava o bloco e pede às réplicas que o removam (`/blocks/abort`). A resposta é 503, e o bloco nunca aparece como confirmado.

**Como a alteração de um bloco é detectada?**
O hash é recalculado a partir do conteúdo e comparado com o armazenado. Se o atacante também recalcular o hash, o `previousHash` do bloco seguinte deixa de bater. Teria que refazer a cadeia inteira, e mesmo assim ela divergiria das outras réplicas.

**Por que o JSON é "canônico"?**
O mesmo conteúdo precisa sempre gerar o mesmo hash, em qualquer nó. Por isso as chaves ficam em ordem alfabética e sem espaços.

**Como o HAProxy percebe que uma instância caiu?**
Faz `GET /health` a cada 2 s. Depois de 2 falhas a instância sai do pool, e depois de 2 sucessos ela volta. Com `option redispatch` e `retries`, a requisição que caiu numa instância morta é reenviada à outra.

**Onde ficam os dados? A aplicação web tem banco?**
Não tem banco. Cada nó guarda `/data/chain.json` no próprio volume Docker. A web reconstrói a lista de imóveis e o histórico percorrendo os blocos.

**O que acontece se o coordenador cair?**
As leituras continuam pelas réplicas e as escritas ficam bloqueadas, conforme a tabela do RD05. É um coordenador fixo e não há eleição de líder, como a especificação permite.

**Como a réplica valida a cadeia recebida?**
Usa a mesma validação da integridade: gênese oficial, sequência, hash de cada bloco e encadeamento. Uma cadeia inválida é rejeitada e a cópia local é mantida.
