package com.muletrace.repository;

import com.muletrace.dto.Features;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The 6 features, in plain SQL. The rules are written in contracts/README.md. */
@Repository
public class FeatureRepository {

    private static final BigDecimal CAP = BigDecimal.TEN;

    private static final String SENDER = """
            SELECT
              COALESCE(SUM(CASE WHEN from_account_id = :sender THEN amount END), 0) AS money_out,
              COALESCE(SUM(CASE WHEN to_account_id = :sender THEN amount END), 0) AS money_in,
              COUNT(DISTINCT CASE WHEN from_account_id = :sender AND type = 'TRANSFER' THEN to_account_id END) AS fan_out,
              COUNT(DISTINCT CASE WHEN to_account_id = :sender THEN from_account_id END) AS fan_in,
              COUNT(CASE WHEN from_account_id = :sender AND type = 'TRANSFER' THEN 1 END) AS out_count
            FROM transactions
            WHERE (from_account_id = :sender OR to_account_id = :sender)
              AND status = 'COMPLETED' AND id <= :id AND created_at BETWEEN :start AND :end
            """;

    private static final String RECEIVER = """
            SELECT COUNT(DISTINCT from_account_id)
            FROM transactions
            WHERE to_account_id = :receiver
              AND status = 'COMPLETED' AND id <= :id AND created_at BETWEEN :start AND :end
            """;

    private final JdbcClient jdbc;

    public FeatureRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Features compute(long transactionId) {
        Scored tx = jdbc.sql("SELECT from_account_id, to_account_id, amount, created_at FROM transactions WHERE id = ?")
                .param(transactionId)
                .query((rs, n) -> new Scored(rs.getLong(1), rs.getLong(2), rs.getBigDecimal(3),
                        rs.getObject(4, LocalDateTime.class)))
                .single();
        LocalDateTime start = tx.at().minusHours(24);
        int receiverFanIn = jdbc.sql(RECEIVER)
                .param("receiver", tx.receiver()).param("id", transactionId)
                .param("start", start).param("end", tx.at())
                .query(Integer.class).single();
        return jdbc.sql(SENDER)
                .param("sender", tx.sender()).param("id", transactionId)
                .param("start", start).param("end", tx.at())
                .query((rs, n) -> {
                    BigDecimal moneyIn = rs.getBigDecimal("money_in");
                    return new Features(
                            ratio(rs.getBigDecimal("money_out"), moneyIn),
                            ratio(tx.amount(), moneyIn),
                            rs.getInt("fan_out"),
                            rs.getInt("fan_in"),
                            rs.getInt("out_count"),
                            receiverFanIn);
                })
                .single();
    }

    private static double ratio(BigDecimal value, BigDecimal moneyIn) {
        if (moneyIn.signum() == 0) {
            return 0;
        }
        return value.divide(moneyIn, MathContext.DECIMAL64).min(CAP).doubleValue();
    }

    private record Scored(long sender, long receiver, BigDecimal amount, LocalDateTime at) {
    }
}
