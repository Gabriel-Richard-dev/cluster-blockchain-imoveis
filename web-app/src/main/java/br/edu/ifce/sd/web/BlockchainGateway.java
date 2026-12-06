package br.edu.ifce.sd.web;

import br.edu.ifce.sd.blockchain.Block;
import br.edu.ifce.sd.blockchain.Blockchain;
import br.edu.ifce.sd.blockchain.ValidationResult;
import br.edu.ifce.sd.web.WebProperties.NodeRef;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Acesso aos nós da blockchain via REST/HTTP.
 *
 * <ul>
 *   <li>Escritas: sempre para o nó coordenador.</li>
 *   <li>Consultas: no primeiro nó disponível (coordenador e, se ele falhar, as réplicas:
 *       os "caminhos alternativos" tracejados da Figura 1 do enunciado).</li>
 * </ul>
 */
@Component
public class BlockchainGateway {

    /** Resultado de uma leitura da cadeia. */
    public record ChainRead(List<Block> chain, String fonte, boolean integra, List<String> tentativas) {
    }

    record RawResponse(int status, Map<String, Object> body) {
        boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() { };
    private static final TypeReference<List<Block>> CHAIN = new TypeReference<>() { };

    private final WebProperties props;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(1500))
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    public BlockchainGateway(WebProperties props, ObjectMapper mapper) {
        this.props = props;
        this.mapper = mapper;
    }

    public List<NodeRef> nodes() {
        return props.nodeRefs();
    }

    // ------------------------------------------------------------------ leitura

    /** Lê a cadeia do nó indicado ou, se {@code nodeId} for nulo, do primeiro nó disponível com cadeia íntegra. */
    public ChainRead readChain(String nodeId) {
        List<NodeRef> order = new ArrayList<>();
        if (nodeId != null && !nodeId.isBlank()) {
            order.add(nodes().stream().filter(n -> n.id().equals(nodeId)).findFirst()
                    .orElseThrow(() -> new ApiException(404, "Nó desconhecido: " + nodeId)));
        } else {
            nodes().stream().filter(NodeRef::coordinator).forEach(order::add);
            nodes().stream().filter(n -> !n.coordinator()).forEach(order::add);
        }
        List<String> tentativas = new ArrayList<>();
        ChainRead corrupted = null;
        for (NodeRef node : order) {
            try {
                RawResponse res = get(node.url() + "/chain", props.readTimeout());
                if (!res.ok()) {
                    tentativas.add(node.id() + ": HTTP " + res.status() + " " + res.body().getOrDefault("erro", ""));
                    continue;
                }
                List<Block> chain = mapper.convertValue(res.body().get("chain"), CHAIN);
                boolean valid = Blockchain.validate(chain).valid();
                if (valid || nodeId != null) {
                    tentativas.add(node.id() + ": ok");
                    return new ChainRead(chain, node.id(), valid, tentativas);
                }
                tentativas.add(node.id() + ": cadeia com integridade violada (ignorada)");
                if (corrupted == null) {
                    corrupted = new ChainRead(chain, node.id(), false, tentativas);
                }
            } catch (Exception e) {
                tentativas.add(node.id() + ": indisponível (" + describe(e) + ")");
            }
        }
        if (corrupted != null) {
            return corrupted;
        }
        throw new ApiException(503, "Consulta bloqueada: nenhum nó da blockchain está disponível",
                Map.of("tentativas", tentativas));
    }

    /** Situação de cada nó (consultas em paralelo). */
    public List<Map<String, Object>> nodesStatus() {
        List<CompletableFuture<Map<String, Object>>> futures = nodes().stream()
                .map(node -> CompletableFuture.supplyAsync(() -> status(node))).toList();
        List<Map<String, Object>> list = futures.stream().map(CompletableFuture::join).toList();

        // Marca quais nós estão sincronizados com o coordenador (mesma altura e último hash).
        Map<String, Object> coord = list.stream().filter(m -> Boolean.TRUE.equals(m.get("coordenador"))
                && Boolean.TRUE.equals(m.get("disponivel"))).findFirst().orElse(null);
        for (Map<String, Object> m : list) {
            if (coord != null && Boolean.TRUE.equals(m.get("disponivel"))) {
                m.put("sincronizado", java.util.Objects.equals(m.get("altura"), coord.get("altura"))
                        && java.util.Objects.equals(m.get("ultimoHash"), coord.get("ultimoHash")));
            }
        }
        return list;
    }

    private Map<String, Object> status(NodeRef node) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", node.id());
        m.put("url", node.url());
        m.put("coordenador", node.coordinator());
        m.put("papel", node.coordinator() ? "coordenador" : "replica");
        long start = System.nanoTime();
        try {
            RawResponse res = get(node.url() + "/health", props.readTimeout());
            m.put("disponivel", res.ok());
            m.put("latenciaMs", (System.nanoTime() - start) / 1_000_000);
            m.put("nome", res.body().get("nome"));
            m.put("altura", res.body().get("altura"));
            m.put("ultimoHash", res.body().get("ultimoHash"));
            m.put("valida", res.body().get("valida"));
        } catch (Exception e) {
            m.put("disponivel", false);
            m.put("erro", describe(e));
        }
        return m;
    }

    /** Verifica a integridade da cópia de cada nó, validando a cadeia aqui mesmo (sem confiar no nó). */
    public List<Map<String, Object>> integrityPerNode() {
        return nodes().stream().map(node -> CompletableFuture.supplyAsync(() -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", node.id());
            m.put("papel", node.coordinator() ? "coordenador" : "replica");
            try {
                RawResponse res = get(node.url() + "/chain", props.readTimeout());
                if (!res.ok()) {
                    m.put("disponivel", true);
                    m.put("valida", false);
                    m.put("altura", 0);
                    m.put("erros", List.of(Map.of("motivo", String.valueOf(res.body().getOrDefault("erro", "HTTP " + res.status())))));
                    return m;
                }
                List<Block> chain = mapper.convertValue(res.body().get("chain"), CHAIN);
                ValidationResult r = Blockchain.validate(chain);
                m.put("disponivel", true);
                m.put("valida", r.valid());
                m.put("altura", r.length());
                m.put("ultimoHash", Blockchain.lastHash(chain));
                m.put("erros", r.errors());
            } catch (Exception e) {
                m.put("disponivel", false);
                m.put("erro", describe(e));
            }
            return m;
        })).toList().stream().map(CompletableFuture::join).toList();
    }

    // ------------------------------------------------------------------ escrita

    /** Envia uma operação ao coordenador. Repassa o status e o corpo da resposta dele. */
    public RawResponse write(Map<String, Object> tx) {
        try {
            return post(props.coordinator() + "/transactions", tx, props.writeTimeout());
        } catch (Exception e) {
            throw new ApiException(503, "Escrita bloqueada: o nó coordenador está indisponível ("
                    + describe(e) + "). Consultas continuam disponíveis nas réplicas.");
        }
    }

    public RawResponse sync(String nodeId) {
        NodeRef node = nodes().stream().filter(n -> n.id().equals(nodeId)).findFirst()
                .orElseThrow(() -> new ApiException(404, "Nó desconhecido: " + nodeId));
        try {
            return post(node.url() + "/sync", Map.of(), props.writeTimeout());
        } catch (Exception e) {
            throw new ApiException(503, "Nó " + nodeId + " indisponível (" + describe(e) + ")");
        }
    }

    // ------------------------------------------------------------------ HTTP

    private RawResponse get(String url, Duration timeout) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(timeout).GET().build();
        return toRaw(http.send(req, HttpResponse.BodyHandlers.ofString()));
    }

    private RawResponse post(String url, Object body, Duration timeout) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build();
        return toRaw(http.send(req, HttpResponse.BodyHandlers.ofString()));
    }

    private RawResponse toRaw(HttpResponse<String> res) {
        Map<String, Object> body;
        try {
            body = mapper.readValue(res.body(), MAP);
        } catch (Exception e) {
            body = new LinkedHashMap<>(Map.of("erro", res.body()));
        }
        return new RawResponse(res.statusCode(), body);
    }

    static String describe(Throwable err) {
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
        return root.getClass().getSimpleName();
    }
}
