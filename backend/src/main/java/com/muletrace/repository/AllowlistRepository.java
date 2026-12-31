package com.muletrace.repository;

import com.muletrace.dto.AllowlistEntry;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AllowlistRepository {

    private final JdbcClient jdbc;

    public AllowlistRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean contains(long accountId) {
        return jdbc.sql("SELECT COUNT(*) FROM allowlist WHERE account_id = ?")
                .param(accountId).query(Integer.class).single() > 0;
    }

    public void save(long accountId, String reason, String by) {
        jdbc.sql("REPLACE INTO allowlist (account_id, reason, added_by, added_at) VALUES (?, ?, ?, ?)")
                .params(accountId, reason, by, LocalDateTime.now(ZoneOffset.UTC))
                .update();
    }

    public boolean delete(long accountId) {
        return jdbc.sql("DELETE FROM allowlist WHERE account_id = ?").param(accountId).update() > 0;
    }

    public List<AllowlistEntry> all(long start, long end) {
        return jdbc.sql("""
                        SELECT w.account_id, a.holder_name, w.reason, w.added_by, w.added_at
                        FROM allowlist w JOIN accounts a ON a.id = w.account_id
                        WHERE w.account_id BETWEEN ? AND ?
                        ORDER BY w.account_id
                        """)
                .params(start, end)
                .query((rs, n) -> new AllowlistEntry(rs.getLong("account_id"), rs.getString("holder_name"),
                        rs.getString("reason"), rs.getString("added_by"),
                        rs.getObject("added_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)))
                .list();
    }
}
