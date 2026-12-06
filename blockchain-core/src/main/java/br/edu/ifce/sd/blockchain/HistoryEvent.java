package br.edu.ifce.sd.blockchain;

/** Evento do histórico de propriedade de um imóvel (um bloco da cadeia). */
public record HistoryEvent(String operacao, long bloco, String timestamp, String hash,
                           String proprietarioAnterior, String proprietario) {
}
