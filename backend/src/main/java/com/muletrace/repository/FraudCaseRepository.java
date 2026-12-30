package com.muletrace.repository;

import com.muletrace.entity.CaseRole;
import com.muletrace.entity.CaseStatus;
import com.muletrace.entity.FraudCase;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FraudCaseRepository extends JpaRepository<FraudCase, Long> {

    List<FraudCase> findAllByOrderByIdDesc();

    List<FraudCase> findBySuspectAccountIdAndStatus(Long suspectAccountId, CaseStatus status);

    /** Cases in which the account has one of these roles. */
    @Query("""
            select c from FraudCase c, CaseAccount a
            where a.caseId = c.id and a.accountId = :account and a.role in :roles and c.status = :status
            order by c.id
            """)
    List<FraudCase> findByMember(@Param("account") Long account, @Param("roles") List<CaseRole> roles,
            @Param("status") CaseStatus status);
}
