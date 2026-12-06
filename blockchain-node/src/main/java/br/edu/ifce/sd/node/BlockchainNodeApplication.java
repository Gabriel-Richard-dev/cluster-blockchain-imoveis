package br.edu.ifce.sd.node;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Nó da blockchain. O papel (coordenador ou réplica) é definido pela variável ROLE. */
@SpringBootApplication
@EnableScheduling
@ConfigurationPropertiesScan
public class BlockchainNodeApplication {

    public static void main(String[] args) {
        SpringApplication.run(BlockchainNodeApplication.class, args);
    }
}
