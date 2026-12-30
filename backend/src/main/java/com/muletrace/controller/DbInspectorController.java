package com.muletrace.controller;

import com.muletrace.dto.ExternalDbTestRequest;
import com.muletrace.service.BadRequestException;
import jakarta.validation.Valid;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Live read-only SQL database inspector, external MySQL tester, and trigger immutability verifier. */
@RestController
@RequestMapping("/api/db")
public class DbInspectorController {

    private static final List<String> KNOWN_TABLES = List.of(
            "accounts", "transactions", "fraud_cases", "case_accounts",
            "allowlisted_accounts", "release_requests", "audit_logs",
            "idempotency_keys", "system_settings");

    private static final Set<String> PREVIEWABLE = Set.of(
            "accounts", "transactions", "fraud_cases", "case_accounts",
            "audit_logs", "allowlisted_accounts", "release_requests");

    private final JdbcClient jdbc;
    private final String dbUrl;

    public DbInspectorController(JdbcClient jdbc, @Value("${spring.datasource.url}") String dbUrl) {
        this.jdbc = jdbc;
        this.dbUrl = dbUrl;
    }

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : KNOWN_TABLES) {
            Long count = jdbc.sql("SELECT COUNT(*) FROM " + table).query(Long.class).single();
            counts.put(table, count);
        }
        String version = jdbc.sql("SELECT VERSION()").query(String.class).single();
        // Never expose credentials — return sanitized JDBC URL only
        String safeUrl = dbUrl.replaceAll("password=[^&]*", "password=***");
        return Map.of(
                "engine", "MySQL " + version,
                "url", safeUrl,
                "counts", counts);
    }

    @GetMapping("/table/{table}")
    public List<Map<String, Object>> previewTable(@PathVariable String table) {
        if (!PREVIEWABLE.contains(table)) {
            throw new BadRequestException("Unsupported table preview: " + table);
        }
        String sql = switch (table) {
            case "accounts" -> "SELECT id, holder_name, balance, held_amount, status FROM accounts ORDER BY id LIMIT 35";
            case "transactions" -> "SELECT id, from_account_id, to_account_id, amount, type, status, risk_score, created_at FROM transactions ORDER BY id DESC LIMIT 30";
            case "fraud_cases" -> "SELECT id, suspect_account_id, risk_score, source_amount, held_amount, withdrawn_amount, status, created_at FROM fraud_cases ORDER BY id DESC LIMIT 20";
            case "case_accounts" -> "SELECT case_id, account_id, role, tainted_amount, held_amount, released FROM case_accounts ORDER BY case_id DESC, account_id LIMIT 40";
            case "audit_logs" -> "SELECT id, event_type, actor, case_id, account_id, details, created_at FROM audit_logs ORDER BY id DESC LIMIT 30";
            case "allowlisted_accounts" -> "SELECT account_id, reason, added_by, created_at FROM allowlisted_accounts ORDER BY account_id";
            case "release_requests" -> "SELECT id, case_id, account_id, requested_by, approved_by, status, reason FROM release_requests ORDER BY id DESC LIMIT 20";
            default -> throw new BadRequestException("Unsupported table preview: " + table);
        };
        return jdbc.sql(sql).query().listOfRows();
    }

    @PostMapping("/verify-immutability")
    @Transactional(noRollbackFor = DataAccessException.class)
    public Map<String, Object> verifyImmutability() {
        List<Long> ids = jdbc.sql("SELECT id FROM audit_logs ORDER BY id DESC LIMIT 1").query(Long.class).list();
        if (ids.isEmpty()) {
            return Map.of("immutable", false, "message", "No audit_logs rows exist yet to test trigger.");
        }
        long id = ids.getFirst();
        try {
            jdbc.sql("UPDATE audit_logs SET details = details WHERE id = ?").param(id).update();
            return Map.of("immutable", false, "message", "Warning: UPDATE succeeded (trigger missing).");
        } catch (DataAccessException e) {
            String msg = e.getMostSpecificCause().getMessage();
            return Map.of("immutable", true, "testedRowId", id, "message", msg);
        }
    }

    @PostMapping("/test-connection")
    public Map<String, Object> testExternalConnection(@Valid @RequestBody ExternalDbTestRequest request) {
        String url = request.url().trim();
        if (!url.startsWith("jdbc:mysql://")) {
            throw new BadRequestException("Only jdbc:mysql:// URLs are supported by this driver.");
        }
        String sep = url.contains("?") ? "&" : "?";
        String timedUrl = url.contains("connectTimeout") ? url : url + sep + "connectTimeout=3000&socketTimeout=3000";
        String pass = request.password() == null ? "" : request.password();
        try {
            DriverManager.setLoginTimeout(4);
            try (Connection conn = DriverManager.getConnection(timedUrl, request.username().trim(), pass)) {
                conn.setReadOnly(true);
                List<String> tables = new ArrayList<>();
                try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SHOW TABLES")) {
                    while (rs.next() && tables.size() < 50) {
                        tables.add(rs.getString(1));
                    }
                }
                String version = conn.getMetaData().getDatabaseProductName() + " "
                        + conn.getMetaData().getDatabaseProductVersion();
                return Map.of(
                        "connected", true,
                        "engine", version,
                        "tableCount", tables.size(),
                        "tables", tables);
            }
        } catch (Exception e) {
            return Map.of(
                    "connected", false,
                    "error", e.getMessage() == null ? "Connection failed" : e.getMessage());
        }
    }
}
