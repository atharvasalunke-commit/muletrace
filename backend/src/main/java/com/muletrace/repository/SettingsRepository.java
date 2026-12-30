package com.muletrace.repository;

import com.muletrace.entity.Mode;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SettingsRepository {

    private final JdbcClient jdbc;

    public SettingsRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Mode mode() {
        return jdbc.sql("SELECT value FROM settings WHERE name = 'mode'").query(String.class).optional()
                .map(Mode::valueOf)
                .orElse(Mode.AUTO_HOLD);
    }

    public void setMode(Mode mode) {
        jdbc.sql("REPLACE INTO settings (name, value) VALUES ('mode', ?)").param(mode.name()).update();
    }
}
