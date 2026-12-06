package br.edu.ifce.sd.blockchain;

/** Situação atual de um imóvel, derivada dos blocos da cadeia. */
public record Property(String imovelId, String endereco, String proprietario, String dataRegistro,
                       String ultimaAtualizacao, int transferencias, long blocoCadastro, long ultimoBloco) {
}
