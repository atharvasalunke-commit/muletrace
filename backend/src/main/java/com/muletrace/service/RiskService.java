package com.muletrace.service;

import com.muletrace.dto.Features;
import com.muletrace.dto.ScoreRequest;
import com.muletrace.repository.FeatureRepository;
import com.muletrace.repository.ModelScoreRepository;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The rule decides what is flagged. The model is still called, but its score is only logged:
 * trained on public data, it did not flag our scam pattern (see docs/challenges.md).
 */
@Service
public class RiskService {

    private static final Logger log = LoggerFactory.getLogger(RiskService.class);

    private final FeatureRepository features;
    private final ModelClient model;

    private final ModelScoreRepository scores;

    // if the model cannot keep up, the newest scores are skipped rather than filling the memory
    private final ExecutorService modelCalls = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1000), r -> new Thread(r, "model-calls"),
            new ThreadPoolExecutor.DiscardPolicy());

    public RiskService(FeatureRepository features, ModelClient model, ModelScoreRepository scores) {
        this.scores = scores;
        this.features = features;
        this.model = model;
    }

    public Risk assess(long transactionId) {
        Features f = features.compute(transactionId);
        Risk risk = rule(f);
        askModel(transactionId, f, risk);
        return risk;
    }

    /** In the background: the score is only shown, so no payment has to wait for it. */
    private void askModel(long transactionId, Features f, Risk risk) {
        modelCalls.execute(() -> {
            try {
                model.score(new ScoreRequest(transactionId, f)).ifPresent(m -> {
                    log.info("Transaction {}: rule {}, model {} ({})",
                            transactionId, risk.score(), m.riskScore(), m.modelVersion());
                    scores.save(transactionId, m.riskScore(), m.modelVersion());
                });
            } catch (RuntimeException e) {
                log.warn("The model score of transaction {} was not saved", transactionId, e);
            }
        });
    }

    @PreDestroy
    void stop() {
        modelCalls.shutdownNow();
    }

    static Risk rule(Features f) {
        if (f.fanOut() >= 4 && f.outInRatio() >= 0.6) {
            return new Risk(0.90, List.of(
                    "Sent out " + Math.round(f.outInRatio() * 100) + "% of the money received in 24 hours",
                    "Paid " + f.fanOut() + " different accounts in 24 hours"));
        }
        return new Risk(0.10, List.of());
    }
}
