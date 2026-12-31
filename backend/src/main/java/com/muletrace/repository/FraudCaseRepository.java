package com.muletrace.repository;

import com.muletrace.entity.CaseRole;
import com.muletrace.entity.CaseStatus;
import com.muletrace.entity.FraudCase;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FraudCaseRepository extends JpaRepository<FraudCase, Long> {

    List<FraudCase> findByIdBetweenOrderByIdDesc(long start, long end);

    long countByIdBetween(long start, long end);

    /** The last case number used in a space, or its start if there is none. */
    @Query("select coalesce(max(c.id), :start) from FraudCase c where c.id between :start and :end")
    long lastId(@Param("start") long start, @Param("end") long end);

    List<FraudCase> findBySuspectAccountIdAndStatus(Long suspectAccountId, CaseStatus status);

    /**
     * Cases a new alert on this account belongs to: an open case where it has one of these
     * roles, or any recent case that released it, even a closed one.
     */
    @Query("""
            select c from FraudCase c, CaseAccount a
            where a.caseId = c.id and a.accountId = :account
              and ((c.status = :status and a.role in :roles)
                   or (a.released = true and c.createdAt >= :since))
            order by c.id desc
            """)
    List<FraudCase> findForAlert(@Param("account") Long account, @Param("roles") List<CaseRole> roles,
            @Param("status") CaseStatus status, @Param("since") LocalDateTime since);
}
