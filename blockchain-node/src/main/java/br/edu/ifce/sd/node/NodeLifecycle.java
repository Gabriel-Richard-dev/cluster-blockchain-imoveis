package br.edu.ifce.sd.node;

import br.edu.ifce.sd.blockchain.Blockchain;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Inicialização do nó e tarefa periódica de sincronização das réplicas. */
@Component
public class NodeLifecycle implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(NodeLifecycle.class);

    private final NodeService service;
    private final ChainStorage storage;

    public NodeLifecycle(NodeService service, ChainStorage storage) {
        this.service = service;
        this.storage = storage;
    }

    @Override
    public void run(ApplicationArguments args) {
        NodeProperties p = service.props();
        log.info("Nó {} iniciado como {} (dados em {})", p.id(), p.papel(), storage.file());

        ChainStorage.LoadedChain loaded = storage.load();
        if (!loaded.exists() && loaded.problem() == null) {
            storage.save(Blockchain.genesisChain());
            log.info("Cadeia criada com o bloco gênese {}", Blockchain.GENESIS.hash());
        }

        try {
            if (p.isCoordinator()) {
                // Coordenador sem cópia válida (volume perdido/corrompido): tenta recuperar das réplicas.
                if (!service.validate().valid()) {
                    log.info("Recuperação do coordenador: {}", service.syncNow());
                }
            } else {
                // RD06: ao (re)iniciar, a réplica solicita ao coordenador a cadeia confirmada.
                Map<String, Object> r = service.syncReplicaFromCoordinator();
                log.info("Sincronização inicial com o coordenador: {} -> {} blocos (substituída: {})",
                        r.get("alturaAnterior"), r.get("alturaAtual"), r.get("substituida"));
            }
        } catch (Exception e) {
            log.warn("Sincronização inicial não realizada: {} (nova tentativa periódica)", e.getMessage());
        }
    }

    @Scheduled(initialDelayString = "${node.sync-interval:5s}", fixedDelayString = "${node.sync-interval:5s}")
    public void periodic() {
        service.periodicCheck();
    }
}
