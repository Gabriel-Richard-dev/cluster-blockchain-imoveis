package br.edu.ifce.sd.node;

import br.edu.ifce.sd.blockchain.Block;
import br.edu.ifce.sd.blockchain.BlockHasher;
import br.edu.ifce.sd.blockchain.Blockchain;
import br.edu.ifce.sd.blockchain.PropertyRegistry;
import br.edu.ifce.sd.blockchain.ValidationResult;
import br.edu.ifce.sd.node.ChainStorage.LoadedChain;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.http.HttpTimeoutException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Lógica do nó da blockchain.
 *
 * <p><b>Coordenador</b>: processa as escritas uma por vez (fila/lock justo), cria o bloco,
 * envia às réplicas e só o confirma quando pelo menos uma réplica o armazenar
 * (coordenador + 1 réplica = maioria de 3 nós). Sem maioria, o bloco é descartado.</p>
 *
 * <p><b>Réplica</b>: armazena os blocos recebidos do coordenador e, quando estiver
 * desatualizada, solicita a cadeia completa ao coordenador, valida e substitui a local.</p>
 */
@Service
public class NodeService {

    private static final Logger log = LoggerFactory.getLogger(NodeService.class);

    /** Resultado do envio de um bloco a uma réplica. */
    public record ReplicaResult(String no, String url, boolean armazenado, String detalhe) {
    }

    private final NodeProperties props;
    private final ChainStorage storage;
    private final PeerClient peers;

    /** Garante que escritas, recebimento de blocos e sincronizações ocorram uma de cada vez, em ordem. */
    private final ReentrantLock lock = new ReentrantLock(true);

    public NodeService(NodeProperties props, ChainStorage storage, PeerClient peers) {
        this.props = props;
        this.storage = storage;
        this.peers = peers;
    }

    public NodeProperties props() {
        return props;
    }

    private <T> T exclusive(Supplier<T> task) {
        lock.lock();
        try {
            return task.get();
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------ consultas

    public LoadedChain load() {
        return storage.load();
    }

    public ValidationResult validate() {
        return storage.validate(storage.load());
    }

    public Map<String, Object> health() {
        LoadedChain loaded = storage.load();
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("status", "UP");
        h.put("nodeId", props.id());
        h.put("nome", props.name());
        h.put("papel", props.papel());
        h.put("altura", loaded.blocks().size());
        h.put("ultimoHash", Blockchain.lastHash(loaded.blocks()));
        h.put("valida", storage.validate(loaded).valid());
        return h;
    }

    // --------------------------------------------------------- escrita (coordenador)

    public Map<String, Object> processTransaction(Map<String, Object> tx) {
        if (!props.isCoordinator()) {
            throw new ApiException(421, props.id() + " é uma réplica; as escritas devem ser enviadas ao coordenador");
        }
        return exclusive(() -> {
            LoadedChain loaded = storage.load();
            ValidationResult check = storage.validate(loaded);
            if (!check.valid()) {
                throw new ApiException(409, "Escrita recusada: a cópia da blockchain do coordenador está inválida "
                        + "(integridade violada). Execute a sincronização do coordenador.", Map.of("problemas", check.errors()));
            }
            List<Block> chain = new ArrayList<>(loaded.chain());
            String timestamp = Instant.now().toString();
            Map<String, Object> data = PropertyRegistry.prepareTransaction(chain, tx, timestamp);
            Block block = Blockchain.createBlock(Blockchain.last(chain), data, timestamp);

            // Replicação em paralelo para as réplicas.
            List<ReplicaResult> replicas = replicate(block);
            List<String> confirmadas = replicas.stream().filter(ReplicaResult::armazenado).map(ReplicaResult::no).toList();

            if (confirmadas.isEmpty()) {
                abortOnPeers(block);
                log.warn("Bloco {} NÃO confirmado: nenhuma réplica disponível", block.index());
                throw new ApiException(503, "Escrita bloqueada: não há maioria disponível. O bloco precisa ser "
                        + "armazenado pelo coordenador e por pelo menos uma réplica.", Map.of("replicas", replicas));
            }

            chain.add(block);
            storage.save(chain);
            log.info("Bloco {} confirmado ({} {}) por {} + {}", block.index(), data.get("operacao"),
                    data.get("imovelId"), props.id(), confirmadas);

            List<String> confirmacoes = new ArrayList<>();
            confirmacoes.add(props.id());
            confirmacoes.addAll(confirmadas);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("confirmado", true);
            result.put("bloco", block);
            result.put("confirmacoes", confirmacoes);
            result.put("replicas", replicas);
            return result;
        });
    }

    private List<ReplicaResult> replicate(Block block) {
        List<CompletableFuture<ReplicaResult>> futures = props.peerUrls().stream()
                .map(url -> peers.postAsync(url + "/blocks", Map.of("block", block), props.replicationTimeout())
                        .thenApply(res -> new ReplicaResult(
                                Objects.requireNonNullElse(res.text("nodeId"), url), url, res.ok(),
                                res.ok() ? "bloco armazenado" : Objects.requireNonNullElse(res.text("erro"), "HTTP " + res.status())))
                        .exceptionally(err -> new ReplicaResult(hostOf(url), url, false, "indisponível (" + describe(err) + ")")))
                .toList();
        return futures.stream().map(CompletableFuture::join).toList();
    }

    /** Pede às réplicas que eventualmente tenham gravado o bloco não confirmado que o removam. */
    private void abortOnPeers(Block block) {
        Map<String, Object> body = Map.of("index", block.index(), "hash", block.hash());
        List<CompletableFuture<?>> calls = props.peerUrls().stream()
                .map(url -> peers.postAsync(url + "/blocks/abort", body, props.syncTimeout()).exceptionally(e -> null))
                .<CompletableFuture<?>>map(f -> f)
                .toList();
        CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new)).join();
    }

    // ---------------------------------------------------------- réplica: recebimento

    public Map<String, Object> receiveBlock(Block block) {
        if (props.isCoordinator()) {
            throw new ApiException(421, "O coordenador não recebe blocos de outros nós");
        }
        if (block == null || block.hash() == null || !BlockHasher.calculateHash(block).equals(block.hash())) {
            throw new ApiException(400, "Bloco inválido: o hash não corresponde ao seu conteúdo");
        }
        return exclusive(() -> {
            LoadedChain loaded = storage.load();
            if (!fits(loaded, block)) {
                // Cópia local defasada, divergente ou adulterada: baixa a cadeia confirmada do coordenador.
                log.info("Bloco {} não encaixa na cópia local (altura {}); sincronizando com o coordenador",
                        block.index(), loaded.blocks().size());
                syncReplicaFromCoordinator();
                loaded = storage.load();
            }
            if (!fits(loaded, block)) {
                throw new ApiException(409, "Bloco " + block.index() + " não encaixa na cadeia local mesmo após a sincronização");
            }
            List<Block> chain = new ArrayList<>(loaded.chain());
            chain.add(block);
            storage.save(chain);
            log.info("Bloco {} armazenado", block.index());
            return Map.of("nodeId", props.id(), "armazenado", true, "altura", chain.size());
        });
    }

    private boolean fits(LoadedChain loaded, Block block) {
        return loaded.exists() && storage.validate(loaded).valid() && Blockchain.fitsAtEnd(loaded.chain(), block);
    }

    public Map<String, Object> abortBlock(long index, String hash) {
        if (props.isCoordinator()) {
            throw new ApiException(421, "Operação exclusiva das réplicas");
        }
        return exclusive(() -> {
            LoadedChain loaded = storage.load();
            List<Block> chain = loaded.blocks();
            boolean removed = false;
            if (!chain.isEmpty() && chain.size() - 1 == index && Objects.equals(Blockchain.lastHash(chain), hash)) {
                List<Block> copy = new ArrayList<>(chain);
                copy.remove(copy.size() - 1);
                storage.save(copy);
                removed = true;
                log.info("Bloco {} removido (não confirmado pelo coordenador)", index);
            }
            return Map.of("nodeId", props.id(), "removido", removed);
        });
    }

    // ------------------------------------------------------------- sincronização

    /** POST /sync: réplica copia do coordenador; coordenador recupera-se das réplicas. */
    public Map<String, Object> syncNow() {
        return exclusive(() -> props.isCoordinator() ? syncCoordinatorFromPeers() : syncReplicaFromCoordinator());
    }

    /**
     * RD06: a réplica solicita ao coordenador a cópia completa da cadeia confirmada,
     * valida e só então substitui a cópia local.
     */
    public Map<String, Object> syncReplicaFromCoordinator() {
        return exclusive(() -> {
            String source = props.coordinator();
            if (source.isEmpty()) {
                throw new ApiException(500, "COORDINATOR_URL não configurada");
            }
            List<Block> remote;
            try {
                PeerClient.Response res = peers.get(source + "/chain", props.syncTimeout());
                if (!res.ok()) {
                    throw new ApiException(502, "Coordenador respondeu HTTP " + res.status() + ": " + res.text("erro"));
                }
                remote = peers.chainOf(res);
            } catch (ApiException e) {
                throw e;
            } catch (Exception e) {
                throw new ApiException(503, "Coordenador indisponível para sincronização (" + describe(e) + ")");
            }
            ValidationResult check = Blockchain.validate(remote);
            if (!check.valid()) {
                throw new ApiException(502, "A cadeia recebida do coordenador é inválida e foi rejeitada",
                        Map.of("problemas", check.errors()));
            }
            return replaceIfDifferent(remote, source);
        });
    }

    /** Coordenador sem cópia válida: adota a maior cadeia válida entre as réplicas. */
    private Map<String, Object> syncCoordinatorFromPeers() {
        LoadedChain local = storage.load();
        int localLen = storage.validate(local).valid() ? local.chain().size() : 0;
        List<Block> best = null;
        String bestPeer = null;
        for (String url : props.peerUrls()) {
            try {
                PeerClient.Response res = peers.get(url + "/chain", props.syncTimeout());
                if (!res.ok()) {
                    continue;
                }
                List<Block> chain = peers.chainOf(res);
                if (Blockchain.validate(chain).valid() && (best == null || chain.size() > best.size())) {
                    best = chain;
                    bestPeer = url;
                }
            } catch (Exception ignored) {
                // réplica indisponível
            }
        }
        if (best != null && best.size() > localLen) {
            return replaceIfDifferent(best, bestPeer);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("substituida", false);
        r.put("motivo", localLen > 0 ? "A cópia local já é válida e atualizada" : "Nenhuma réplica com cadeia válida disponível");
        r.put("alturaAtual", localLen);
        return r;
    }

    private Map<String, Object> replaceIfDifferent(List<Block> remote, String source) {
        LoadedChain local = storage.load();
        boolean localValid = storage.validate(local).valid();
        int before = local.blocks().size();
        boolean differs = !localValid || before != remote.size()
                || !Objects.equals(Blockchain.lastHash(local.blocks()), Blockchain.lastHash(remote));
        if (differs) {
            storage.save(remote);
            log.info("Cadeia local substituída pela cópia de {}: {} -> {} blocos", source, before, remote.size());
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("fonte", source);
        r.put("substituida", differs);
        r.put("alturaAnterior", before);
        r.put("alturaAtual", remote.size());
        return r;
    }

    private int aheadTicks = 0;

    /**
     * Verificação periódica da réplica: se estiver atrás do coordenador (ou divergente), sincroniza.
     * Uma réplica adulterada localmente é mantida assim para que a violação possa ser demonstrada (T08);
     * ela é corrigida no próximo bloco recebido, num POST /sync ou ao reiniciar o contêiner.
     */
    public void periodicCheck() {
        if (props.isCoordinator()) {
            return;
        }
        try {
            PeerClient.Response res = peers.get(props.coordinator() + "/health", props.syncTimeout());
            if (!res.ok() || !res.body().path("valida").asBoolean(false)) {
                return;
            }
            int coordLen = res.body().path("altura").asInt();
            String coordHash = res.text("ultimoHash");
            LoadedChain local = storage.load();
            int localLen = local.blocks().size();
            boolean localValid = storage.validate(local).valid();

            aheadTicks = localLen > coordLen ? aheadTicks + 1 : 0;
            boolean behind = localLen < coordLen;
            boolean forked = localLen == coordLen && !Objects.equals(Blockchain.lastHash(local.blocks()), coordHash);
            boolean missing = !local.exists();

            if (!localValid && !behind && !missing) {
                return; // adulteração local mantida para demonstração (T08)
            }
            if (behind || forked || missing || aheadTicks >= 3) {
                log.info("Réplica desatualizada (local={}, coordenador={}); sincronizando", localLen, coordLen);
                syncReplicaFromCoordinator();
                aheadTicks = 0;
            }
        } catch (Exception e) {
            // coordenador indisponível: mantém a cópia local e tenta no próximo ciclo
        }
    }

    // ------------------------------------------------------------------ utilidades

    private static String describe(Throwable err) {
        Throwable root = err;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        if (root instanceof HttpTimeoutException) {
            return "timeout";
        }
        if (root instanceof java.net.ConnectException || root instanceof java.nio.channels.UnresolvedAddressException
                || root instanceof java.nio.channels.ClosedChannelException || root instanceof java.net.UnknownHostException) {
            return "conexão recusada";
        }
        return root.getClass().getSimpleName() + (root.getMessage() != null ? ": " + root.getMessage() : "");
    }

    private static String hostOf(String url) {
        try {
            return java.net.URI.create(url).getHost();
        } catch (Exception e) {
            return url;
        }
    }
}
