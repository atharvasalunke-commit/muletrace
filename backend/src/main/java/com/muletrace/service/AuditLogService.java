package com.muletrace.service;

import com.muletrace.entity.AuditLog;
import com.muletrace.repository.AuditLogRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Append-only immutable audit trail (protected by MySQL BEFORE UPDATE / DELETE triggers). */
@Service
public class AuditLogService {

    private final AuditLogRepository logs;

    public AuditLogService(AuditLogRepository logs) {
        this.logs = logs;
    }

    @Transactional
    public void record(String eventType, String actor, Long caseId, Long accountId, String details) {
        logs.save(new AuditLog(eventType, actor, caseId, accountId, details));
    }

    @Transactional(readOnly = true)
    public List<AuditLog> recent() {
        return logs.findTop100ByOrderByIdDesc();
    }
}
