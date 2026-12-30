package com.muletrace.repository;

import com.muletrace.entity.AllowlistedAccount;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AllowlistedAccountRepository extends JpaRepository<AllowlistedAccount, Long> {
    List<AllowlistedAccount> findAllByOrderByAccountIdAsc();
}
