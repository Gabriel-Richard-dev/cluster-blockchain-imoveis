package br.edu.ifce.sd.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Endpoint usado pelo health check periódico do HAProxy (RD02). */
@RestController
public class HealthController {

    private final WebProperties props;

    public HealthController(WebProperties props) {
        this.props = props;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of("status", "UP", "servidor", props.serverName());
    }
}
