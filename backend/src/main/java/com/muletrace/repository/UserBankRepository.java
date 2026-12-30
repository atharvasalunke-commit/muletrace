package com.muletrace.repository;

import com.muletrace.dto.UserBank;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Every query is limited to one user. */
@Repository
public class UserBankRepository {

    private final JdbcClient jdbc;

    public UserBankRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<UserBank> of(String username) {
        return jdbc.sql("SELECT id, bank, city FROM user_banks WHERE username = ? ORDER BY id")
                .param(username).query(UserBank.class).list();
    }

    public void add(String username, String bank, String city) {
        jdbc.sql("INSERT INTO user_banks (username, bank, city) VALUES (?, ?, ?)")
                .params(username, bank, city).update();
    }

    public void clear(String username) {
        jdbc.sql("DELETE FROM user_banks WHERE username = ?").param(username).update();
    }
}
