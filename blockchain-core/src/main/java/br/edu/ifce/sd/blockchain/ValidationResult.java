package br.edu.ifce.sd.blockchain;

import java.util.List;

/** Resultado da validação de uma cadeia. */
public record ValidationResult(boolean valid, int length, List<ValidationIssue> errors) {

    public static ValidationResult invalid(String motivo) {
        return new ValidationResult(false, 0, List.of(ValidationIssue.of(null, motivo)));
    }
}
