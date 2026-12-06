package br.edu.ifce.sd.blockchain;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Cálculo do hash dos blocos (SHA-256) sobre uma representação determinística:
 * JSON canônico, sem espaços e com as chaves de todos os objetos em ordem alfabética.
 * O próprio atributo "hash" não entra no cálculo.
 */
public final class BlockHasher {

    private static final ObjectMapper CANONICAL = JsonMapper.builder()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
            .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .configure(SerializationFeature.INDENT_OUTPUT, false)
            .build();

    private BlockHasher() {
    }

    public static String canonicalJson(Object value) {
        try {
            return CANONICAL.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Falha ao serializar bloco", e);
        }
    }

    public static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponível", e);
        }
    }

    /** Hash do bloco considerando index, timestamp, data e previousHash. */
    public static String calculateHash(long index, String timestamp, Map<String, Object> data, String previousHash) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("index", index);
        content.put("timestamp", timestamp);
        content.put("data", data);
        content.put("previousHash", previousHash);
        return sha256(canonicalJson(content));
    }

    public static String calculateHash(Block block) {
        return calculateHash(block.index(), block.timestamp(), block.data(), block.previousHash());
    }
}
