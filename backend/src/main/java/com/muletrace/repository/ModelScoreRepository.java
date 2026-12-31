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
        // saved in the background, so a reset may have removed the transfer by now
        jdbc.sql("""
                        REPLACE INTO model_scores (transaction_id, score, model_version)
                        SELECT id, ?, ? FROM transactions WHERE id = ?
                        """)
                .params(score, version, transactionId).update();
    }

    /** The newest scores, by transaction id. */
    public Map<Long, Double> latest(long start, long end) {
        Map<Long, Double> scores = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT m.transaction_id, m.score
                        FROM model_scores m JOIN transactions t ON t.id = m.transaction_id
                        WHERE t.from_account_id BETWEEN ? AND ?
                        ORDER BY m.transaction_id DESC LIMIT 500
                        """)
                .params(start, end)
                .query(rs -> {
                    scores.put(rs.getLong(1), rs.getDouble(2));
                });
        return scores;
    }
}
