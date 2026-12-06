package br.edu.ifce.sd.web;

import br.edu.ifce.sd.blockchain.HistoryEvent;
import br.edu.ifce.sd.blockchain.Property;
import br.edu.ifce.sd.blockchain.PropertyRegistry;
import br.edu.ifce.sd.web.BlockchainGateway.ChainRead;
import br.edu.ifce.sd.web.BlockchainGateway.RawResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.InetAddress;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * API usada pela interface. Toda resposta informa qual instância web a atendeu (RF07):
 * no campo "servidor" do JSON e no cabeçalho HTTP X-Servidor.
 */
@RestController
@RequestMapping("/api")
public class ApiController {

    private final WebProperties props;
    private final BlockchainGateway gateway;

    public ApiController(WebProperties props, BlockchainGateway gateway) {
        this.props = props;
        this.gateway = gateway;
    }

    private Map<String, Object> body() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("servidor", props.serverName());
        return m;
    }

    private Map<String, Object> readInfo(ChainRead read) {
        Map<String, Object> m = body();
        m.put("fonte", read.fonte());
        m.put("fonteIntegra", read.integra());
        m.put("tentativas", read.tentativas());
        return m;
    }

    /** RF07 - Identificação do servidor. */
    @GetMapping("/info")
    public Map<String, Object> info() throws Exception {
        Map<String, Object> m = body();
        m.put("mensagem", "Requisição atendida pelo servidor " + props.serverName());
        m.put("host", InetAddress.getLocalHost().getHostName());
        m.put("horario", Instant.now().toString());
        return m;
    }

    /** RF02 - Listagem de imóveis com seus proprietários atuais. */
    @GetMapping("/imoveis")
    public Map<String, Object> list() {
        ChainRead read = gateway.readChain(null);
        List<Property> imoveis = PropertyRegistry.currentProperties(read.chain());
        Map<String, Object> m = readInfo(read);
        m.put("total", imoveis.size());
        m.put("imoveis", imoveis);
        return m;
    }

    /** RF01 - Cadastro de imóvel (gera um novo bloco). */
    @PostMapping("/imoveis")
    public ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, Object> form) {
        Map<String, Object> tx = new LinkedHashMap<>();
        tx.put("operacao", PropertyRegistry.CADASTRO);
        tx.put("imovelId", form.get("imovelId"));
        tx.put("endereco", form.get("endereco"));
        tx.put("proprietario", form.get("proprietario"));
        return forward(gateway.write(tx));
    }

    /** RF03 - Transferência de propriedade (gera um novo bloco, preservando os anteriores). */
    @PostMapping("/imoveis/{id}/transferencias")
    public ResponseEntity<Map<String, Object>> transfer(@PathVariable String id, @RequestBody Map<String, Object> form) {
        Map<String, Object> tx = new LinkedHashMap<>();
        tx.put("operacao", PropertyRegistry.TRANSFERENCIA);
        tx.put("imovelId", id);
        tx.put("novoProprietario", form.get("novoProprietario"));
        return forward(gateway.write(tx));
    }

    /** RF04 - Histórico de proprietários, obtido dos blocos. */
    @GetMapping("/imoveis/{id}/historico")
    public Map<String, Object> history(@PathVariable String id) {
        ChainRead read = gateway.readChain(null);
        String imovelId = id.trim().toUpperCase(Locale.ROOT);
        List<HistoryEvent> eventos = PropertyRegistry.history(read.chain(), imovelId);
        if (eventos.isEmpty()) {
            throw new ApiException(404, "Imóvel " + imovelId + " não encontrado na blockchain");
        }
        Map<String, Object> m = readInfo(read);
        m.put("imovelId", imovelId);
        m.put("eventos", eventos);
        return m;
    }

    /** RF05 - Visualização da blockchain (de um nó específico ou do primeiro disponível). */
    @GetMapping("/blockchain")
    public Map<String, Object> chain(@RequestParam(name = "no", required = false) String no) {
        ChainRead read = gateway.readChain(no);
        Map<String, Object> m = readInfo(read);
        m.put("altura", read.chain().size());
        m.put("blocos", read.chain());
        return m;
    }

    /** RF06 - Verificação de integridade da cópia de cada nó. */
    @GetMapping("/integridade")
    public Map<String, Object> integrity() {
        List<Map<String, Object>> nos = gateway.integrityPerNode();
        List<Map<String, Object>> disponiveis = nos.stream().filter(n -> Boolean.TRUE.equals(n.get("disponivel"))).toList();
        boolean todasValidas = !disponiveis.isEmpty() && disponiveis.stream().allMatch(n -> Boolean.TRUE.equals(n.get("valida")));
        Map<String, Object> m = body();
        m.put("cadeiaValida", todasValidas);
        m.put("mensagem", disponiveis.isEmpty() ? "Nenhum nó disponível para verificação"
                : todasValidas ? "Blockchain íntegra em todos os nós disponíveis"
                : "Cadeia INVÁLIDA: integridade violada em pelo menos um nó");
        m.put("nos", nos);
        return m;
    }

    /** RF08 - Monitoramento dos nós + situação das operações (tabela do RD05). */
    @GetMapping("/nos")
    public Map<String, Object> nodes() {
        List<Map<String, Object>> nos = gateway.nodesStatus();
        boolean coordUp = nos.stream().anyMatch(n -> Boolean.TRUE.equals(n.get("coordenador")) && Boolean.TRUE.equals(n.get("disponivel")));
        long replicasUp = nos.stream().filter(n -> !Boolean.TRUE.equals(n.get("coordenador")) && Boolean.TRUE.equals(n.get("disponivel"))).count();
        Map<String, Object> m = body();
        m.put("nos", nos);
        m.put("consultaPermitida", coordUp || replicasUp > 0);
        m.put("escritaPermitida", coordUp && replicasUp >= 1);
        return m;
    }

    /** Força a sincronização/recuperação de um nó (útil na demonstração do RD06). */
    @PostMapping("/nos/{id}/sincronizar")
    public ResponseEntity<Map<String, Object>> sync(@PathVariable String id) {
        return forward(gateway.sync(id));
    }

    private ResponseEntity<Map<String, Object>> forward(RawResponse res) {
        Map<String, Object> m = body();
        m.putAll(res.body());
        m.put("servidor", props.serverName());
        return ResponseEntity.status(res.status()).body(m);
    }
}
