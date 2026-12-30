package com.muletrace.repository;

import com.muletrace.entity.ReleaseApprovalRequest;
import com.muletrace.entity.ReleaseRequestStatus;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReleaseApprovalRequestRepository extends JpaRepository<ReleaseApprovalRequest, Long> {
    List<ReleaseApprovalRequest> findAllByOrderByIdDesc();
    boolean existsByCaseIdAndAccountIdAndStatus(Long caseId, Long accountId, ReleaseRequestStatus status);
}
