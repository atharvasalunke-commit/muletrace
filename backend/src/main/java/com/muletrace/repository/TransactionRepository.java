package com.muletrace.repository;

import com.muletrace.entity.Transaction;
import com.muletrace.entity.TransactionStatus;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransactionRepository extends JpaRepository<Transaction, Long> {

    List<Transaction> findTop500ByIdGreaterThanAndFromAccountIdBetweenOrderByIdAsc(
            long afterId, long start, long end);

    long countByFromAccountIdBetween(long start, long end);

    List<Transaction> findByStatusAndCreatedAtGreaterThanEqualAndFromAccountIdBetweenOrderByIdAsc(
            TransactionStatus status, LocalDateTime from, long start, long end);

    List<Transaction> findByFromAccountIdBetweenAndRiskScoreGreaterThanEqualOrderByIdAsc(
            long start, long end, double score);

    List<Transaction> findByFromAccountIdAndStatusAndIdGreaterThan(long from, TransactionStatus status, long id);

    boolean existsByFromAccountIdAndToAccountId(Long from, Long to);
}
