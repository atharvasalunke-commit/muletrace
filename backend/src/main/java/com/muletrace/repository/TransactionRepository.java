package com.muletrace.repository;

import com.muletrace.entity.Transaction;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransactionRepository extends JpaRepository<Transaction, Long> {

    List<Transaction> findTop500ByIdGreaterThanOrderByIdAsc(Long afterId);

    boolean existsByFromAccountIdAndToAccountId(Long from, Long to);
}
