package br.edu.ifce.sd.blockchain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Regras de negócio do registro de imóveis. Todo o estado é derivado da blockchain:
 * não existe nenhum banco de dados adicional.
 */
public final class PropertyRegistry {

    public static final String CADASTRO = "CADASTRO";
    public static final String TRANSFERENCIA = "TRANSFERENCIA";

    private static final Pattern VALID_ID = Pattern.compile("^[A-Z0-9_-]{1,40}$");

    private PropertyRegistry() {
    }

    /** Lista os imóveis com seus proprietários atuais, percorrendo a cadeia do início ao fim. */
    public static List<Property> currentProperties(List<Block> chain) {
        Map<String, Property> imoveis = new LinkedHashMap<>();
        for (Block block : chain) {
            String op = block.operacao();
            String id = block.field("imovelId");
            if (CADASTRO.equals(op)) {
                String registro = block.field("dataRegistro") != null ? block.field("dataRegistro") : block.timestamp();
                imoveis.put(id, new Property(id, block.field("endereco"), block.field("proprietario"),
                        registro, block.timestamp(), 0, block.index(), block.index()));
            } else if (TRANSFERENCIA.equals(op) && imoveis.containsKey(id)) {
                Property p = imoveis.get(id);
                imoveis.put(id, new Property(id, p.endereco(), block.field("novoProprietario"), p.dataRegistro(),
                        block.timestamp(), p.transferencias() + 1, p.blocoCadastro(), block.index()));
            }
        }
        return new ArrayList<>(imoveis.values());
    }

    /** Histórico de proprietários de um imóvel, em ordem cronológica. */
    public static List<HistoryEvent> history(List<Block> chain, String imovelId) {
        List<HistoryEvent> events = new ArrayList<>();
        for (Block block : chain) {
            if (!imovelId.equals(block.field("imovelId"))) {
                continue;
            }
            if (CADASTRO.equals(block.operacao())) {
                events.add(new HistoryEvent(CADASTRO, block.index(), block.timestamp(), block.hash(),
                        null, block.field("proprietario")));
            } else if (TRANSFERENCIA.equals(block.operacao())) {
                events.add(new HistoryEvent(TRANSFERENCIA, block.index(), block.timestamp(), block.hash(),
                        block.field("proprietarioAnterior"), block.field("novoProprietario")));
            }
        }
        return events;
    }

    /** Próximo identificador livre no formato IMV001, IMV002, ... */
    public static String nextPropertyId(List<Block> chain) {
        Set<String> ids = new HashSet<>();
        currentProperties(chain).forEach(p -> ids.add(p.imovelId()));
        int n = ids.size() + 1;
        String id;
        do {
            id = String.format("IMV%03d", n++);
        } while (ids.contains(id));
        return id;
    }

    /**
     * Valida uma transação contra o estado atual da cadeia e devolve o conteúdo ("data")
     * do novo bloco. Lança {@link BusinessException} quando a operação não é permitida.
     */
    public static Map<String, Object> prepareTransaction(List<Block> chain, Map<String, Object> tx, String timestamp) {
        if (tx == null) {
            throw new BusinessException(400, "Transação inválida");
        }
        Map<String, Property> imoveis = new LinkedHashMap<>();
        currentProperties(chain).forEach(p -> imoveis.put(p.imovelId(), p));
        String operacao = clean(tx.get("operacao")).toUpperCase(Locale.ROOT);

        Map<String, Object> data = new LinkedHashMap<>();
        switch (operacao) {
            case CADASTRO -> {
                String endereco = clean(tx.get("endereco"));
                String proprietario = clean(tx.get("proprietario"));
                String imovelId = clean(tx.get("imovelId")).toUpperCase(Locale.ROOT);
                if (endereco.isEmpty()) {
                    throw new BusinessException(400, "O endereço é obrigatório");
                }
                if (proprietario.isEmpty()) {
                    throw new BusinessException(400, "O nome do proprietário é obrigatório");
                }
                if (imovelId.isEmpty()) {
                    imovelId = nextPropertyId(chain);
                }
                if (!VALID_ID.matcher(imovelId).matches()) {
                    throw new BusinessException(400, "Identificador inválido (use letras, números, \"-\" ou \"_\")");
                }
                if (imoveis.containsKey(imovelId)) {
                    throw new BusinessException(409, "Já existe um imóvel com o identificador " + imovelId);
                }
                data.put("operacao", CADASTRO);
                data.put("imovelId", imovelId);
                data.put("endereco", endereco);
                data.put("proprietario", proprietario);
                data.put("dataRegistro", timestamp);
            }
            case TRANSFERENCIA -> {
                String imovelId = clean(tx.get("imovelId")).toUpperCase(Locale.ROOT);
                String novoProprietario = clean(tx.get("novoProprietario"));
                Property imovel = imoveis.get(imovelId);
                if (imovel == null) {
                    throw new BusinessException(404, "Imóvel " + (imovelId.isEmpty() ? "(vazio)" : imovelId) + " não encontrado");
                }
                if (novoProprietario.isEmpty()) {
                    throw new BusinessException(400, "O nome do novo proprietário é obrigatório");
                }
                if (novoProprietario.equalsIgnoreCase(imovel.proprietario())) {
                    throw new BusinessException(409, "O novo proprietário deve ser diferente do proprietário atual");
                }
                data.put("operacao", TRANSFERENCIA);
                data.put("imovelId", imovelId);
                data.put("proprietarioAnterior", imovel.proprietario());
                data.put("novoProprietario", novoProprietario);
            }
            default -> throw new BusinessException(400, "Operação desconhecida (use CADASTRO ou TRANSFERENCIA)");
        }
        return data;
    }

    private static String clean(Object value) {
        return value == null ? "" : value.toString().trim().replaceAll("\\s+", " ");
    }
}
