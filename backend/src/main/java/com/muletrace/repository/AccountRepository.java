package com.muletrace.repository;

import com.muletrace.entity.Account;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountRepository extends JpaRepository<Account, Long> {

    List<Account> findByIdBetween(long start, long end);

    long countByIdBetween(long start, long end);
}
