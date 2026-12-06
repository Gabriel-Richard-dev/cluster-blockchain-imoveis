package br.edu.ifce.sd.node;

import br.edu.ifce.sd.blockchain.Block;
import br.edu.ifce.sd.blockchain.Blockchain;
import br.edu.ifce.sd.blockchain.ValidationResult;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Persistência da cópia local da blockchain em DATA_DIR/chain.json (volume Docker do nó).
 *
 * O arquivo é relido a cada consulta: assim, uma alteração manual do arquivo
 * (cenário de teste T08) é percebida imediatamente pela verificação de integridade.
 * A gravação é atômica (arquivo temporário + rename).
 */
@Component
public class ChainStorage {

    /** Cadeia lida do disco; {@code problem} preenchido se o arquivo estiver corrompido. */
    public record LoadedChain(List<Block> chain, String problem) {
        public boolean exists() {
            return chain != null;
        }

        public List<Block> blocks() {
            return chain == null ? List.of() : chain;
        }
    }

    private static final TypeReference<List<Block>> CHAIN_TYPE = new TypeReference<>() { };

    private final Path file;
    private final ObjectMapper mapper;

    public ChainStorage(NodeProperties props, ObjectMapper springMapper) {
        this.file = Path.of(props.dataDir()).resolve("chain.json");
        this.mapper = springMapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
    }

    public Path file() {
        return file;
    }

    public synchronized LoadedChain load() {
        try {
            byte[] bytes = Files.readAllBytes(file);
            return new LoadedChain(new ArrayList<>(mapper.readValue(bytes, CHAIN_TYPE)), null);
        } catch (NoSuchFileException e) {
            return new LoadedChain(null, null);
        } catch (IOException e) {
            return new LoadedChain(null, "Arquivo da blockchain corrompido (JSON inválido): " + e.getMessage());
        }
    }

    public synchronized void save(List<Block> chain) {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling("chain.json.tmp");
            mapper.writeValue(tmp.toFile(), chain);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("Falha ao gravar a blockchain", e);
        }
    }

    public ValidationResult validate(LoadedChain loaded) {
        if (loaded.problem() != null) {
            return ValidationResult.invalid(loaded.problem());
        }
        if (!loaded.exists()) {
            return ValidationResult.invalid("Cadeia inexistente");
        }
        return Blockchain.validate(loaded.chain());
    }
}
