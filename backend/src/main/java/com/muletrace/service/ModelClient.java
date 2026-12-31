package com.muletrace.service;

import com.muletrace.dto.ScoreRequest;
import com.muletrace.dto.ScoreResponse;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Calls POST /score. An empty result means the model was slow, down or wrong. */
@Component
public class ModelClient {

    private static final Logger log = LoggerFactory.getLogger(ModelClient.class);

    private final RestClient rest;
    private volatile boolean up;
    private volatile long checkedAt = System.nanoTime() - 6_000_000_000L;

    public ModelClient(@Value("${muletrace.model.url}") String url,
            @Value("${muletrace.model.timeout}") Duration timeout) {
        // HTTP/1.1: the Python server does not speak HTTP/2
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(timeout)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(timeout);
        this.rest = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    /** True if the model service answers. Every open dashboard asks, so the answer is kept 5 seconds. */
    public boolean isUp() {
        if (System.nanoTime() - checkedAt > 5_000_000_000L) {
            checkedAt = System.nanoTime();
            up = answers();
        }
        return up;
    }

    private boolean answers() {
        try {
            rest.get().uri("/openapi.json").retrieve().toBodilessEntity();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public Optional<ScoreResponse> score(ScoreRequest request) {
        try {
            return Optional.ofNullable(
                    rest.post().uri("/score").body(request).retrieve().body(ScoreResponse.class));
        } catch (Exception e) {
            log.warn("Model not available for transaction {}: {}", request.transactionId(), e.getMessage());
            return Optional.empty();
        }
    }
}
