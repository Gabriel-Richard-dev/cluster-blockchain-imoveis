package br.edu.ifce.sd.node;

import br.edu.ifce.sd.blockchain.Block;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Cliente HTTP/REST usado na comunicação entre os nós da blockchain. */
@Component
public class PeerClient {

    public record Response(int status, JsonNode body) {
        public boolean ok() {
            return status >= 200 && status < 300;
        }

        public String text(String field) {
            JsonNode n = body.get(field);
            return n == null || n.isNull() ? null : n.asText();
        }
    }

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .version(HttpClient.Version.HTTP_1_1)
            .build();
    private final ObjectMapper mapper;

    public PeerClient(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public Response get(String url, Duration timeout) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(url)).timeout(timeout).GET().build());
    }

    public Response post(String url, Object body, Duration timeout) throws Exception {
        return postAsync(url, body, timeout).get();
    }

    public CompletableFuture<Response> postAsync(String url, Object body, Duration timeout) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();
            return http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenApply(this::toResponse);
        } catch (Exception e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    public List<Block> chainOf(Response response) {
        return mapper.convertValue(response.body().get("chain"), new TypeReference<List<Block>>() { });
    }

    private Response send(HttpRequest req) throws Exception {
        return toResponse(http.send(req, HttpResponse.BodyHandlers.ofString()));
    }

    private Response toResponse(HttpResponse<String> res) {
        JsonNode body;
        try {
            body = mapper.readTree(res.body());
        } catch (Exception e) {
            body = JsonNodeFactory.instance.objectNode().put("erro", res.body());
        }
        if (body == null || body.isMissingNode()) {
            body = JsonNodeFactory.instance.objectNode();
        }
        return new Response(res.statusCode(), body);
    }
}
