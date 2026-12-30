package com.muletrace.controller;

import com.muletrace.dto.AccountSummary;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The simulated bank's accounts, for the bank page. Only account data, never users. */
@RestController
public class AccountController {

    private final JdbcClient jdbc;

    public AccountController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/accounts")
    public List<AccountSummary> accounts() {
        return jdbc.sql("SELECT id, holder_name, balance, held_amount, status FROM accounts ORDER BY id")
                .query((rs, n) -> new AccountSummary(rs.getLong("id"), rs.getString("holder_name"),
                        rs.getBigDecimal("balance"), rs.getBigDecimal("held_amount"), rs.getString("status")))
                .list();
    }
}
