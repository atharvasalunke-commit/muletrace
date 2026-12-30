package com.muletrace.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.muletrace.dto.Features;
import com.muletrace.dto.ScoreRequest;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class ModelClientTest {

    private static final ScoreRequest REQUEST = new ScoreRequest(7, new Features(0.64, 0.16, 4, 1, 4, 1));

    /** A fake model that answers after the given delay. */
    private static HttpServer model(long delayMillis) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/score", exchange -> {
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "{\"transactionId\":7,\"riskScore\":0.5,\"reasons\":[],\"modelVersion\":\"fake\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static ModelClient client(HttpServer server) {
        return new ModelClient("http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofMillis(500));
    }

    @Test
    void readsTheModelScore() throws IOException {
        HttpServer server = model(0);
        try {
            assertThat(client(server).score(REQUEST)).hasValueSatisfying(r -> assertThat(r.riskScore()).isEqualTo(0.5));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void givesUpOnASlowModel() throws IOException {
        HttpServer server = model(2000);
        try {
            assertThat(client(server).score(REQUEST)).isEmpty();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void ruleNeedsBothFourReceiversAndSixtyPercent() {
        assertThat(RiskService.rule(new Features(0.6, 0.1, 4, 1, 4, 1)).flagged()).isTrue();
        assertThat(RiskService.rule(new Features(0.59, 0.1, 4, 1, 4, 1)).flagged()).isFalse();
        assertThat(RiskService.rule(new Features(0.9, 0.1, 3, 1, 3, 1)).flagged()).isFalse();
    }
}
