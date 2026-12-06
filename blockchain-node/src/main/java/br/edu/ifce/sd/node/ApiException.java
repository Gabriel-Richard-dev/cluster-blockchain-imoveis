package br.edu.ifce.sd.node;

import java.util.Map;

/** Erro com status HTTP e dados extras incluídos na resposta JSON. */
public class ApiException extends RuntimeException {

    private final int status;
    private final Map<String, Object> extra;

    public ApiException(int status, String message) {
        this(status, message, Map.of());
    }

    public ApiException(int status, String message, Map<String, Object> extra) {
        super(message);
        this.status = status;
        this.extra = extra;
    }

    public int status() {
        return status;
    }

    public Map<String, Object> extra() {
        return extra;
    }
}
