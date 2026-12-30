package com.muletrace.repository;

import com.muletrace.entity.Transaction;
import com.muletrace.entity.TransactionStatus;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransactionRepository extends JpaRepository<Transaction, Long> {

    List<Transaction> findTop500ByIdGreaterThanOrderByIdAsc(Long afterId);

    List<Transaction> findByStatusAndCreatedAtGreaterThanEqualOrderByIdAsc(TransactionStatus status, LocalDateTime from);

    boolean existsByFromAccountIdAndToAccountId(Long from, Long to);
}
