package com.muletrace.repository;

import com.muletrace.entity.Widget;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class DashboardRepository {

    private final JdbcClient jdbc;

    public DashboardRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Does nothing if the user already has one. */
    public void createFor(String username, String title, List<Widget> widgets) {
        if (jdbc.sql("SELECT COUNT(*) FROM dashboards WHERE username = ?").param(username)
                .query(Integer.class).single() > 0) {
            return;
        }
        jdbc.sql("INSERT INTO dashboards (username, title) VALUES (?, ?)").params(username, title).update();
        setWidgets(username, widgets);
    }

    /** One number per user, never reused. It also decides where their data is. */
    public long id(String username) {
        return jdbc.sql("SELECT id FROM dashboards WHERE username = ?").param(username)
                .query(Long.class).single();
    }

    public List<String> usernames() {
        return jdbc.sql("SELECT username FROM dashboards").query(String.class).list();
    }

    public String title(String username) {
        return jdbc.sql("SELECT title FROM dashboards WHERE username = ?").param(username)
                .query(String.class).single();
    }

    public List<Widget> widgets(String username) {
        return jdbc.sql("""
                        SELECT w.widget FROM dashboard_widgets w JOIN dashboards d ON d.id = w.dashboard_id
                        WHERE d.username = ? ORDER BY w.position
                        """)
                .param(username)
                .query((rs, n) -> Widget.valueOf(rs.getString(1)))
                .list();
    }

    public void rename(String username, String title) {
        jdbc.sql("UPDATE dashboards SET title = ? WHERE username = ?").params(title, username).update();
    }

    public void setWidgets(String username, List<Widget> widgets) {
        long id = id(username);
        jdbc.sql("DELETE FROM dashboard_widgets WHERE dashboard_id = ?").param(id).update();
        for (int i = 0; i < widgets.size(); i++) {
            jdbc.sql("INSERT INTO dashboard_widgets (dashboard_id, widget, position) VALUES (?, ?, ?)")
                    .params(id, widgets.get(i).name(), i)
                    .update();
        }
    }
}
