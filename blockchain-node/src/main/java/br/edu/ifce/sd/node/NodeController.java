package br.edu.ifce.sd.node;

import br.edu.ifce.sd.blockchain.Block;
import br.edu.ifce.sd.blockchain.ValidationResult;
import br.edu.ifce.sd.node.ChainStorage.LoadedChain;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * API REST do nó da blockchain.
 *
 * <pre>
 * GET  /health          situação do nó (papel, altura da cadeia, último hash, validade)
 * GET  /chain           cópia local da blockchain
 * GET  /chain/validate  verificação de integridade da cópia local
 * POST /transactions    nova operação (somente coordenador)
 * POST /blocks          recebe um bloco do coordenador (somente réplicas)
 * POST /blocks/abort    descarta um bloco não confirmado (somente réplicas)
 * POST /sync            força a sincronização/recuperação do nó
 * </pre>
 */
@RestController
public class NodeController {

    public record BlockEnvelope(Block block) {
    }

    public record AbortRequest(long index, String hash) {
    }

    private final NodeService service;

    public NodeController(NodeService service) {
        this.service = service;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return service.health();
    }

    @GetMapping("/chain")
    public Map<String, Object> chain() {
        LoadedChain loaded = service.load();
        if (loaded.problem() != null) {
            throw new ApiException(500, loaded.problem());
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("nodeId", service.props().id());
        body.put("papel", service.props().papel());
        body.put("chain", loaded.blocks());
        return body;
    }

    @GetMapping("/chain/validate")
    public Map<String, Object> validate() {
        ValidationResult r = service.validate();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("nodeId", service.props().id());
        body.put("valid", r.valid());
        body.put("length", r.length());
        body.put("errors", r.errors());
        return body;
    }

    @PostMapping("/transactions")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> transaction(@RequestBody Map<String, Object> tx) {
        return service.processTransaction(tx);
    }

    @PostMapping("/blocks")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> receive(@RequestBody BlockEnvelope envelope) {
        return service.receiveBlock(envelope.block());
    }

    @PostMapping("/blocks/abort")
    public Map<String, Object> abort(@RequestBody AbortRequest req) {
        return service.abortBlock(req.index(), req.hash());
    }

    @PostMapping("/sync")
    public Map<String, Object> sync() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("nodeId", service.props().id());
        body.putAll(service.syncNow());
        return body;
    }
}
