package com.muletrace.repository;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ModelScoreRepository {

    private final JdbcClient jdbc;

    public ModelScoreRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void save(long transactionId, double score, String version) {
        jdbc.sql("REPLACE INTO model_scores (transaction_id, score, model_version) VALUES (?, ?, ?)")
                .params(transactionId, score, version).update();
    }

    /** The newest scores, by transaction id. */
    public Map<Long, Double> latest() {
        Map<Long, Double> scores = new LinkedHashMap<>();
        jdbc.sql("SELECT transaction_id, score FROM model_scores ORDER BY transaction_id DESC LIMIT 500")
                .query(rs -> {
                    scores.put(rs.getLong(1), rs.getDouble(2));
                });
        return scores;
    }
}
