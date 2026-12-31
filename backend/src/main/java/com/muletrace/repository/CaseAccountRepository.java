package com.muletrace.repository;

import com.muletrace.entity.CaseAccount;
import com.muletrace.entity.CaseAccountId;
import com.muletrace.entity.CaseStatus;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CaseAccountRepository extends JpaRepository<CaseAccount, CaseAccountId> {

    List<CaseAccount> findByCaseIdOrderByAccountId(Long caseId);

    @Query("select distinct a.accountId from CaseAccount a where a.caseId between :start and :end")
    Set<Long> accountsInCases(@Param("start") long start, @Param("end") long end);

    /** Everything held on one account across cases with this status. */
    @Query("""
            select coalesce(sum(a.heldAmount), 0) from CaseAccount a, FraudCase c
            where c.id = a.caseId and a.accountId = :account and c.status = :status
            """)
    BigDecimal totalHeld(@Param("account") Long account, @Param("status") CaseStatus status);
}
