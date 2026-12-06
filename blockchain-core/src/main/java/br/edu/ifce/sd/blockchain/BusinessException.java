package br.edu.ifce.sd.blockchain;

/** Violação de regra de negócio (ex.: imóvel inexistente). Carrega o status HTTP sugerido. */
public class BusinessException extends RuntimeException {

    private final int status;

    public BusinessException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
