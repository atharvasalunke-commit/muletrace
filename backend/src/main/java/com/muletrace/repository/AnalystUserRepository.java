package com.muletrace.repository;

import com.muletrace.entity.AnalystUser;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AnalystUserRepository extends JpaRepository<AnalystUser, String> {
}
