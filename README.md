# Cluster de Alta Disponibilidade com Armazenamento em Blockchain

Trabalho prático de **Sistemas Distribuídos** (IFCE, Campus Maracanaú, Bacharelado em Ciência da Computação).

O sistema registra **imóveis** e o **histórico de transferências** de propriedade em uma **blockchain privada simplificada**. Ele roda em um ambiente distribuído com balanceamento de carga, replicação, confirmação por maioria, tolerância a falhas e recuperação de nós.

- **Linguagem:** Java 21 e Spring Boot 3.5 (sem frameworks de blockchain; a cadeia foi implementada do zero)
- **Infraestrutura:** Docker, Docker Compose, HAProxy 3.0 e volumes Docker
- **Comunicação:** APIs REST sobre HTTP com JSON. Os hashes são SHA-256.

![Arquitetura](docs/arquitetura/01-arquitetura-geral.png)

## Como executar

Pré-requisitos: Docker com Docker Compose. Java e Maven não são necessários, porque o build é feito dentro do Docker.

```bash
docker compose up -d --build      # sobe os 6 contêineres (o 1º build baixa as dependências e leva alguns minutos)
```

| Endereço | O que é |
|---|---|
| http://localhost:8080 | Aplicação, acessada pelo HAProxy |
| http://localhost:8404 | Painel de estatísticas do HAProxy (estado de web1 e web2) |
| http://localhost:5001/health, :5002, :5003 | API REST de cada nó da blockchain (para depuração) |

Para parar: `docker compose down`. Para apagar também os dados: `docker compose down -v`.

## Arquitetura

| Componente | Contêiner | Qtd. | Responsabilidade |
|---|---|---|---|
| Balanceador de carga | `haproxy` | 1 | Round Robin entre as instâncias web, com health check `GET /health` a cada 2 s |
| Servidor de aplicação web | `web1` (WEB-01), `web2` (WEB-02) | 2 | Interface e API `/api/*`. Não guarda estado: tudo vem da blockchain |
| Nó da blockchain | `blockchain1` (coordenador), `blockchain2` e `blockchain3` (réplicas) | 3 | Armazenar e replicar os blocos, cada um com seu próprio volume (`chain1..3`) |

Os diagramas completos ficam em [`docs/arquitetura/`](docs/arquitetura/). O arquivo editável é `arquitetura.excalidraw`, e há PNG/SVG para os slides. São cinco diagramas:

1. Arquitetura geral
2. Fluxo de escrita com confirmação por maioria
3. Estrutura e encadeamento dos blocos
4. Tolerância a falhas e recuperação
5. Componentes de software

### Módulos (projeto Maven)

```
blockchain-core/   biblioteca: Block, BlockHasher (SHA-256), Blockchain (gênese, validação),
                   PropertyRegistry (regras de cadastro/transferência, histórico) + testes JUnit
blockchain-node/   Spring Boot: nó da blockchain (ROLE=coordinator | replica)
web-app/           Spring Boot: interface web (static/) + API que consulta os nós
haproxy/           haproxy.cfg
scripts/           demo.sh (cenários T01–T10) e adulterar-bloco.sh (cenário T08)
docs/arquitetura/  diagramas (Excalidraw, PNG, SVG)
```

### Blockchain

- **Bloco:** `index`, `timestamp`, `data`, `previousHash` e `hash`.
- **Hash:** `SHA-256(JSON canônico de {index, timestamp, data, previousHash})`. As chaves ficam em ordem alfabética e sem espaços, para que a representação seja determinística.
- **Bloco gênese:** conteúdo fixo, idêntico em todos os nós.
- **Validação:** confere se o hash de cada bloco corresponde ao conteúdo, se o `previousHash` é igual ao hash do bloco anterior, se a sequência de `index` está correta e se o bloco gênese é o oficial.
- **Armazenamento:** `/data/chain.json`, um volume Docker por nó. A gravação é atômica (arquivo temporário seguido de rename). O arquivo é relido a cada consulta, então uma edição manual aparece na hora.

### Escrita: replicação e confirmação por maioria (RD04 e RD05)

1. A aplicação web envia a operação ao **coordenador** (`POST /transactions`).
2. O coordenador processa as escritas **uma de cada vez** (lock justo), valida as regras de negócio e cria o bloco.
3. Ele envia o bloco às réplicas em paralelo (`POST /blocks`).
4. Se **pelo menos uma réplica** armazenar o bloco, o coordenador grava e o bloco fica **confirmado** (2 de 3 nós).
5. Se nenhuma réplica confirmar, o bloco é descartado (`POST /blocks/abort`) e a resposta é **503 (escrita bloqueada)**.

| Nós disponíveis | Consulta | Escrita |
|---|---|---|
| Coordenador e dois nós | Permitida | Permitida |
| Coordenador e um nó | Permitida | Permitida |
| Apenas coordenador | Permitida | Bloqueada |
| Dois nós sem coordenador | Permitida | Bloqueada |
| Um nó sem coordenador | Permitida | Bloqueada |
| Nenhum nó | Bloqueada | Bloqueada |

**Consultas:** vão primeiro ao coordenador. Se ele falhar, ou se a cópia dele estiver com a integridade violada, a leitura é feita em uma réplica (os caminhos alternativos tracejados da Figura 1).

### Recuperação de nós (RD06)

Ao iniciar, a réplica pede ao coordenador a **cadeia completa confirmada** (`GET /chain`), **valida** e só então substitui a cópia local. Ela também se sincroniza nestes casos:

- a cada 5 s, se estiver atrás do coordenador;
- quando recebe um bloco que não encaixa na cópia local;
- sob demanda, pelo botão "Sincronizar" da aba **Nós** (`POST /sync`).

Se o coordenador ficar sem uma cópia válida, ele adota a maior cadeia válida entre as réplicas.

## Requisitos atendidos

| Requisito | Onde |
|---|---|
| RF01 Cadastro (gera bloco) | aba **Imóveis** → `POST /api/imoveis` |
| RF02 Listagem com proprietário atual | aba **Imóveis** → `GET /api/imoveis` |
| RF03 Transferência (novo bloco, sem alterar os antigos) | aba **Transferência** → `POST /api/imoveis/{id}/transferencias` |
| RF04 Histórico | aba **Histórico** → `GET /api/imoveis/{id}/historico` |
| RF05 Visualização da blockchain (dados e hashes, por nó) | aba **Blockchain** → `GET /api/blockchain?no=` |
| RF06 Verificação de integridade | aba **Integridade** → `GET /api/integridade` |
| RF07 Identificação do servidor | topo da página ("Requisição atendida pelo servidor WEB-0X"), campo `servidor` e cabeçalho `X-Servidor` |
| RF08 Monitoramento dos nós | barra de status e aba **Nós** → `GET /api/nos` |
| RD01 Round Robin / RD02 health checks | `haproxy/haproxy.cfg` e aba **Balanceamento** |
| RD03 REST/HTTP | `NodeController`, `PeerClient` e `BlockchainGateway` |
| RD04/RD05 Replicação e maioria | `NodeService.processTransaction` |
| RD06 Recuperação | `NodeService.syncReplicaFromCoordinator` e `NodeLifecycle` |
| RD07 Persistência | volumes `chain1`, `chain2`, `chain3` |
| RD08 Web sem estado | a web-app não tem banco nem arquivo de dados |

## Cenários de teste (T01–T10)

Com o cluster no ar, rode:

```bash
scripts/demo.sh          # pausa entre os cenários (bom para apresentar)
scripts/demo.sh --auto   # executa direto e mostra PASSOU/FALHOU
```

| ID | Como simular | Resultado esperado |
|---|---|---|
| T01 | cadastrar na aba Imóveis | novo bloco confirmado |
| T02 | transferir e abrir o Histórico | histórico preservado |
| T03 | aba Balanceamento → "Enviar 10 requisições" | alterna WEB-01 / WEB-02 |
| T04 | `docker compose stop web1` | aplicação continua (WEB-02) |
| T05 | `docker compose stop blockchain2` | consultas e escritas continuam |
| T06 | `docker compose stop blockchain2 blockchain3` | escritas bloqueadas (503) |
| T07 | `docker compose start blockchain2` | réplica sincroniza com o coordenador |
| T08 | `scripts/adulterar-bloco.sh blockchain2 1 "Fulano"` e depois "Verificar integridade" | violação detectada |
| T09 | `docker compose restart` | dados preservados |
| T10 | `docker compose stop blockchain1` | consultas OK, escritas bloqueadas |

Para o T08 também dá para editar o arquivo à mão: `docker compose exec blockchain2 vi /data/chain.json`.

Testes unitários da blockchain: `mvn test` (requer Java 21 e Maven).
