package br.edu.ifce.sd.blockchain;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Problema encontrado durante a validação de um bloco. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ValidationIssue(Long index, String motivo, String hashArmazenado, String hashRecalculado) {

    public static ValidationIssue of(Long index, String motivo) {
        return new ValidationIssue(index, motivo, null, null);
    }
}
