package com.muletrace.repository;

import com.muletrace.dto.AuditEntry;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AuditRepository {

    private final JdbcClient jdbc;

    public AuditRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void add(String actor, String action, String detail) {
        jdbc.sql("INSERT INTO audit_log (at, actor, action, detail) VALUES (?, ?, ?, ?)")
                .params(LocalDateTime.now(ZoneOffset.UTC), actor, action, detail)
                .update();
    }

    /** Newest first. */
    public List<AuditEntry> latest() {
        return jdbc.sql("SELECT id, at, actor, action, detail FROM audit_log ORDER BY id DESC LIMIT 200")
                .query((rs, n) -> new AuditEntry(rs.getLong("id"),
                        rs.getObject("at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                        rs.getString("actor"), rs.getString("action"), rs.getString("detail")))
                .list();
    }
}
