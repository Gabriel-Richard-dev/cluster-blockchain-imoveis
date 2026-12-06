package br.edu.ifce.sd.node;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * Configuração do nó (preenchida pelas variáveis de ambiente do docker-compose).
 *
 * @param id             identificador do nó (ex.: blockchain1)
 * @param name           nome de exibição
 * @param role           "coordinator" ou "replica"
 * @param dataDir        diretório do volume onde fica o chain.json
 * @param coordinatorUrl URL do coordenador (usada pelas réplicas)
 * @param peers          URLs das réplicas (usadas pelo coordenador)
 */
@ConfigurationProperties(prefix = "node")
public record NodeProperties(String id, String name, String role, String dataDir, String coordinatorUrl,
                             List<String> peers, Duration replicationTimeout, Duration syncTimeout) {

    public boolean isCoordinator() {
        return "coordinator".equalsIgnoreCase(role);
    }

    public String papel() {
        return isCoordinator() ? "coordenador" : "replica";
    }

    public List<String> peerUrls() {
        return peers == null ? List.of() : peers.stream().map(String::trim).filter(s -> !s.isEmpty())
                .map(NodeProperties::stripSlash).toList();
    }

    public String coordinator() {
        return coordinatorUrl == null ? "" : stripSlash(coordinatorUrl.trim());
    }

    private static String stripSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
