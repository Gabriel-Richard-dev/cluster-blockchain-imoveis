package br.edu.ifce.sd.web;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;
import java.util.List;

/**
 * Configuração da instância web.
 *
 * @param serverName     nome exibido na interface (WEB-01 / WEB-02)
 * @param nodes          URLs dos nós da blockchain
 * @param coordinatorUrl URL do nó coordenador (destino das escritas)
 */
@ConfigurationProperties(prefix = "web")
public record WebProperties(String serverName, List<String> nodes, String coordinatorUrl,
                            Duration readTimeout, Duration writeTimeout) {

    /** Referência a um nó da blockchain. */
    public record NodeRef(String id, String url, boolean coordinator) {
    }

    public List<NodeRef> nodeRefs() {
        String coord = strip(coordinatorUrl);
        return nodes.stream().map(String::trim).filter(s -> !s.isEmpty()).map(WebProperties::strip)
                .map(url -> new NodeRef(URI.create(url).getHost(), url, url.equals(coord)))
                .toList();
    }

    public String coordinator() {
        return strip(coordinatorUrl);
    }

    private static String strip(String url) {
        String u = url == null ? "" : url.trim();
        return u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
    }
}
