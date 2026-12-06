package br.edu.ifce.sd.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.LinkedHashMap;
import java.util.Map;

/** Converte exceções em respostas JSON {servidor, erro, ...}. */
@RestControllerAdvice
public class ErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(ErrorHandler.class);

    private final WebProperties props;

    public ErrorHandler(WebProperties props) {
        this.props = props;
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> api(ApiException e) {
        return body(e.status(), e.getMessage(), e.extra());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> badJson(HttpMessageNotReadableException e) {
        return body(400, "JSON inválido", Map.of());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> notFound(NoResourceFoundException e) {
        return body(404, "Recurso não encontrado: /" + e.getResourcePath(), Map.of());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> other(Exception e) {
        log.error("Erro inesperado", e);
        return body(500, e.getMessage(), Map.of());
    }

    private ResponseEntity<Map<String, Object>> body(int status, String message, Map<String, Object> extra) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("servidor", props.serverName());
        b.put("erro", message);
        b.putAll(extra);
        return ResponseEntity.status(status).body(b);
    }
}
