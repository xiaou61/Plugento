package io.github.xiaou61.plugento.knowledge.parse;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class EmbeddingClientTest {

    @Test
    void usesOpenAiEmbeddingsEndpointForStandardProviders() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/embeddings", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = "{\"data\":[{\"embedding\":[0.5,0.25]}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
        try {
            float[] vector = EmbeddingClient.embed(
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/",
                    "text-embedding-3-small", "test-key", "你好");
            assertThat(vector).containsExactly(0.5f, 0.25f);
            assertThat(path.get()).isEqualTo("/v1/embeddings");
            assertThat(body.get()).contains("\"model\":\"text-embedding-3-small\"").contains("\"input\":\"你好\"");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void usesArkMultimodalEmbeddingsEndpointForDoubaoVisionModel() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/embeddings/multimodal", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = "{\"data\":{\"embedding\":[0.1,0.2,0.3]}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
        try {
            float[] vector = EmbeddingClient.embed(
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v3",
                    "doubao-embedding-vision-251215", "test-key", "你好", 1024);
            assertThat(vector).containsExactly(0.1f, 0.2f, 0.3f);
            assertThat(path.get()).isEqualTo("/api/v3/embeddings/multimodal");
            assertThat(body.get()).contains("\"type\":\"text\"").contains("\"text\":\"你好\"")
                    .contains("\"dimensions\":1024");
        } finally {
            server.stop(0);
        }
    }
}
