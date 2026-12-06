package br.edu.ifce.sd.blockchain;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockchainTest {

    private static Map<String, Object> tx(String... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static List<Block> append(List<Block> chain, Map<String, Object> transaction) {
        String ts = "2026-11-25T14:00:0" + chain.size() + "Z";
        Map<String, Object> data = PropertyRegistry.prepareTransaction(chain, transaction, ts);
        chain.add(Blockchain.createBlock(Blockchain.last(chain), data, ts));
        return chain;
    }

    private static List<Block> sampleChain() {
        List<Block> chain = Blockchain.genesisChain();
        append(chain, tx("operacao", "CADASTRO", "imovelId", "IMV001", "endereco", "Rua A, 100", "proprietario", "Maria Silva"));
        append(chain, tx("operacao", "CADASTRO", "endereco", "Av. B, 200", "proprietario", "João Souza"));
        append(chain, tx("operacao", "TRANSFERENCIA", "imovelId", "IMV001", "novoProprietario", "Pedro Lima"));
        return chain;
    }

    @Test
    void genesisIsDeterministicAndValid() {
        assertEquals(Blockchain.GENESIS.hash(), BlockHasher.calculateHash(Blockchain.GENESIS));
        assertEquals(Blockchain.ZERO_HASH, Blockchain.GENESIS.previousHash());
        assertTrue(Blockchain.validate(Blockchain.genesisChain()).valid());
    }

    @Test
    void hashIgnoresKeyOrder() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("x", "1");
        a.put("y", "2");
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("y", "2");
        b.put("x", "1");
        assertEquals(BlockHasher.calculateHash(1, "t", a, "p"), BlockHasher.calculateHash(1, "t", b, "p"));
    }

    @Test
    void validChainIsAccepted() {
        List<Block> chain = sampleChain();
        ValidationResult result = Blockchain.validate(chain);
        assertTrue(result.valid(), result.errors().toString());
        assertEquals(4, result.length());
        assertEquals(chain.get(2).hash(), chain.get(3).previousHash());
    }

    @Test
    void tamperedDataIsDetected() {
        List<Block> chain = sampleChain();
        Block b = chain.get(1);
        Map<String, Object> forged = new LinkedHashMap<>(b.data());
        forged.put("proprietario", "Fraudador");
        chain.set(1, new Block(b.index(), b.timestamp(), forged, b.previousHash(), b.hash()));

        ValidationResult result = Blockchain.validate(chain);
        assertFalse(result.valid());
        assertEquals(1L, result.errors().get(0).index());
    }

    @Test
    void recalculatedHashBreaksTheLink() {
        List<Block> chain = sampleChain();
        Block b = chain.get(1);
        Map<String, Object> forged = new LinkedHashMap<>(b.data());
        forged.put("proprietario", "Fraudador");
        String newHash = BlockHasher.calculateHash(b.index(), b.timestamp(), forged, b.previousHash());
        chain.set(1, new Block(b.index(), b.timestamp(), forged, b.previousHash(), newHash));

        ValidationResult result = Blockchain.validate(chain);
        assertFalse(result.valid());
        assertTrue(result.errors().stream().anyMatch(e -> e.index() == 2L && e.motivo().contains("previousHash")));
    }

    @Test
    void wrongSequenceIsDetected() {
        List<Block> chain = sampleChain();
        Block b = chain.remove(2);
        chain.add(b);
        assertFalse(Blockchain.validate(chain).valid());
    }

    @Test
    void propertiesAndHistoryAreDerivedFromChain() {
        List<Block> chain = sampleChain();
        List<Property> props = PropertyRegistry.currentProperties(chain);
        assertEquals(2, props.size());
        assertEquals("Pedro Lima", props.get(0).proprietario());
        assertEquals("IMV002", props.get(1).imovelId());

        List<HistoryEvent> history = PropertyRegistry.history(chain, "IMV001");
        assertEquals(2, history.size());
        assertEquals("Maria Silva", history.get(0).proprietario());
        assertEquals("Maria Silva", history.get(1).proprietarioAnterior());
        assertEquals("Pedro Lima", history.get(1).proprietario());
    }

    @Test
    void businessRulesAreEnforced() {
        List<Block> chain = sampleChain();
        BusinessException dup = assertThrows(BusinessException.class, () -> PropertyRegistry.prepareTransaction(chain,
                tx("operacao", "CADASTRO", "imovelId", "imv001", "endereco", "X", "proprietario", "Y"), "t"));
        assertEquals(409, dup.status());
        BusinessException missing = assertThrows(BusinessException.class, () -> PropertyRegistry.prepareTransaction(chain,
                tx("operacao", "TRANSFERENCIA", "imovelId", "IMV999", "novoProprietario", "Z"), "t"));
        assertEquals(404, missing.status());
        assertThrows(BusinessException.class, () -> PropertyRegistry.prepareTransaction(chain,
                tx("operacao", "TRANSFERENCIA", "imovelId", "IMV001", "novoProprietario", "pedro lima"), "t"));
    }

    @Test
    void chainSurvivesJsonRoundTrip() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        List<Block> chain = sampleChain();
        String json = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(chain);
        List<Block> back = mapper.readValue(json, new TypeReference<List<Block>>() { });
        assertTrue(Blockchain.validate(back).valid());
        assertEquals(chain.get(3).hash(), back.get(3).hash());
        assertNotEquals(back.get(2).hash(), back.get(3).hash());
    }

    @Test
    void fitsAtEndChecksIndexAndLink() {
        List<Block> chain = sampleChain();
        Block next = Blockchain.createBlock(Blockchain.last(chain), tx("operacao", "X"), "t");
        assertTrue(Blockchain.fitsAtEnd(chain, next));
        assertFalse(Blockchain.fitsAtEnd(chain.subList(0, 3), next));
    }
}
