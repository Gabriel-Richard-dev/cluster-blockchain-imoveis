package br.edu.ifce.sd.blockchain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Operações sobre a cadeia: bloco gênese, criação de blocos e validação. */
public final class Blockchain {

    public static final String ZERO_HASH = "0".repeat(64);

    /** Bloco gênese: conteúdo fixo, portanto idêntico em todos os nós. */
    public static final Block GENESIS = createGenesis();

    private Blockchain() {
    }

    private static Block createGenesis() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("operacao", "GENESIS");
        data.put("descricao", "Bloco gênese - Registro distribuído de imóveis");
        String timestamp = "2026-01-01T00:00:00Z";
        return new Block(0, timestamp, Map.copyOf(data), ZERO_HASH,
                BlockHasher.calculateHash(0, timestamp, data, ZERO_HASH));
    }

    public static List<Block> genesisChain() {
        List<Block> chain = new ArrayList<>();
        chain.add(GENESIS);
        return chain;
    }

    public static Block createBlock(Block previous, Map<String, Object> data, String timestamp) {
        long index = previous.index() + 1;
        String hash = BlockHasher.calculateHash(index, timestamp, data, previous.hash());
        return new Block(index, timestamp, data, previous.hash(), hash);
    }

    public static Block createBlock(Block previous, Map<String, Object> data) {
        return createBlock(previous, data, Instant.now().toString());
    }

    public static Block last(List<Block> chain) {
        return chain == null || chain.isEmpty() ? null : chain.get(chain.size() - 1);
    }

    public static String lastHash(List<Block> chain) {
        Block last = last(chain);
        return last == null ? null : last.hash();
    }

    /**
     * Valida a cadeia completa e devolve todos os problemas encontrados:
     * <ul>
     *   <li>se o hash de cada bloco corresponde ao seu conteúdo;</li>
     *   <li>se o previousHash corresponde ao hash do bloco precedente;</li>
     *   <li>se a sequência dos blocos (index) está correta;</li>
     *   <li>se o bloco gênese é o bloco gênese oficial.</li>
     * </ul>
     */
    public static ValidationResult validate(List<Block> chain) {
        if (chain == null || chain.isEmpty()) {
            return ValidationResult.invalid("Cadeia vazia ou em formato inválido");
        }
        List<ValidationIssue> errors = new ArrayList<>();
        for (int i = 0; i < chain.size(); i++) {
            Block block = chain.get(i);
            long idx = i;
            if (block == null) {
                errors.add(ValidationIssue.of(idx, "Bloco em formato inválido"));
                continue;
            }
            if (block.index() != i) {
                errors.add(ValidationIssue.of(idx, "Sequência incorreta: esperado index " + i + ", encontrado " + block.index()));
            }
            String recalculated = BlockHasher.calculateHash(block);
            if (!recalculated.equals(block.hash())) {
                errors.add(new ValidationIssue(idx,
                        "O hash armazenado não corresponde ao conteúdo do bloco (bloco alterado)",
                        block.hash(), recalculated));
            }
            if (i == 0) {
                if (!GENESIS.hash().equals(block.hash()) || !GENESIS.hash().equals(recalculated)) {
                    errors.add(ValidationIssue.of(0L, "Bloco gênese diferente do bloco gênese oficial"));
                }
            } else {
                Block previous = chain.get(i - 1);
                if (previous != null && !Objects.equals(block.previousHash(), previous.hash())) {
                    errors.add(ValidationIssue.of(idx, "previousHash não corresponde ao hash do bloco " + (i - 1)));
                }
            }
        }
        return new ValidationResult(errors.isEmpty(), chain.size(), errors);
    }

    /** Indica se o bloco recebido pode ser anexado ao final da cadeia local. */
    public static boolean fitsAtEnd(List<Block> chain, Block block) {
        Block last = last(chain);
        return last != null && block != null
                && block.index() == chain.size()
                && Objects.equals(block.previousHash(), last.hash())
                && BlockHasher.calculateHash(block).equals(block.hash());
    }
}
