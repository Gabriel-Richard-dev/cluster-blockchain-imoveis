package br.edu.ifce.sd.blockchain;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.Map;

/**
 * Bloco da blockchain.
 *
 * @param index        posição do bloco na cadeia
 * @param timestamp    data e hora de criação (ISO-8601, UTC)
 * @param data         dados da operação realizada (CADASTRO, TRANSFERENCIA ou GENESIS)
 * @param previousHash hash do bloco anterior
 * @param hash         hash SHA-256 deste bloco
 */
@JsonPropertyOrder({"index", "timestamp", "data", "previousHash", "hash"})
public record Block(long index, String timestamp, Map<String, Object> data, String previousHash, String hash) {

    /** Valor de um campo do "data" como texto (ou null). */
    public String field(String name) {
        Object value = data == null ? null : data.get(name);
        return value == null ? null : value.toString();
    }

    public String operacao() {
        return field("operacao");
    }
}
