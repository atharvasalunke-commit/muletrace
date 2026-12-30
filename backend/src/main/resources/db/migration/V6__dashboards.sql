ALTER TABLE users ADD COLUMN created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3));

-- one dashboard for each user
CREATE TABLE dashboards (
    id       BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(50) NOT NULL UNIQUE,
    title    VARCHAR(80) NOT NULL,
    FOREIGN KEY (username) REFERENCES users (username)
);

-- the panels a user chose to see, in order
CREATE TABLE dashboard_widgets (
    dashboard_id BIGINT      NOT NULL,
    widget       VARCHAR(20) NOT NULL,
    position     INT         NOT NULL,
    PRIMARY KEY (dashboard_id, widget),
    FOREIGN KEY (dashboard_id) REFERENCES dashboards (id)
);
