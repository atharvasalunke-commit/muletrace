-- the banks each user chose to compare
CREATE TABLE user_banks (
    id       BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(50) NOT NULL,
    bank     VARCHAR(60) NOT NULL,
    city     VARCHAR(40) NOT NULL,
    UNIQUE (username, bank, city),
    FOREIGN KEY (username) REFERENCES users (username)
);
